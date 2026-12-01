# ADR-0006: Booking and payment flow: a saga coordinated by Booking

| | |
|---|---|
| **Status** | Accepted |
| **Date** | 2026-11-07 |
| **Deciders** | Saidafzal (instructor), Claude (architect) |

## Context

Buying seats spans two services with two databases: **Booking** holds seats and owns the booking, **Payment** charges the customer. No single database transaction can cover both (NFR-2), so the flow is a **saga**: a sequence of local transactions, each with a defined compensation when a later step fails.

Already decided and relied on here:

- **ADR-0012:** seat rows are the source of truth; a hold is one atomic transaction; expired holds count as available (lazy expiry); a short grace period protects a payment in flight; the exact transitions, late payments and refunds are left to this ADR.
- **ADR-0002:** Booking asks Payment to create a payment attempt through one quick, idempotent REST call; the result comes back later as an event.
- **ADR-0003:** events use the outbox and RabbitMQ with at-least-once delivery, so every consumer must tolerate duplicates.
- **Charter:** FR-8 to FR-11 (confirm only after payment, cancel, payment outcomes, idempotent payments), NFR-1 (a seat is never sold twice), NFR-3 (one service's outage must not corrupt another's data). The simulated provider can succeed, fail, time out or send a duplicate callback.

## Decision drivers

1. Never double-sell a seat and never double-charge a customer
2. Every failure path ends in a clear, final state, with money returned when it should be
3. Easy to understand, test and debug for one developer
4. Works with at-least-once delivery and with restarts at any point

## Options considered

### Option A: Choreography (each service reacts to the others' events, no owner of the flow)
- Pros: loosest coupling; no central component
- Cons: the flow is spread across services and is hard to follow; with failure, expiry and refund branches, the logic becomes a web of event handlers that is hard to test and debug

### Option B: A separate orchestrator service
- Pros: the flow is in one place
- Cons: a sixth service to build and run for a flow that involves only two participants; heavy for one developer and one laptop

### Option C: Orchestration inside Booking (Booking owns the booking state machine)
- Pros: the flow lives in one place and one database; Booking already owns seat state and the booking; Payment stays a simple participant; no extra service; easy to test as a state machine
- Cons: Booking carries more logic; it must be disciplined so it does not absorb payment details

### Option D: Distributed transaction (two-phase commit across both databases)
- Pros: familiar idea
- Cons: not supported by our simulated provider or messaging; blocks resources under failure; contradicts our architecture; rejected outright

## Decision

**Option C: Booking coordinates the saga as an explicit state machine. Payment is a participant. Notification only reacts to events.**

### Booking states

```mermaid
stateDiagram-v2
    [*] --> HELD: seats held (ADR-0012)
    HELD --> PAYMENT_PENDING: customer pays; payment attempt created
    PAYMENT_PENDING --> CONFIRMED: PaymentSucceeded and seats still held by this booking
    PAYMENT_PENDING --> HELD: PaymentFailed and attempts remain
    PAYMENT_PENDING --> EXPIRED: payment window ended, or seats lost
    HELD --> EXPIRED: hold expired
    HELD --> CANCELLED: customer abandons
    CONFIRMED --> CANCELLED: customer cancels (refund requested)
    EXPIRED --> [*]
    CANCELLED --> [*]
```

`CONFIRMED`, `EXPIRED` and `CANCELLED` are final for the booking. Money is tracked separately in Payment.

### Payment states (Payment service)

`PENDING` (attempt created, outcome not known yet), `SUCCEEDED`, `FAILED` (the provider definitively did not charge), `REFUND_PENDING`, `REFUNDED`.

### The happy path

1. Customer holds seats (ADR-0012). Booking is `HELD`.
2. Customer pays. In **one Booking transaction**: the booking moves to `PAYMENT_PENDING`, the hold deadline is extended by the **grace period**, and the "create payment attempt" request is recorded. Booking then calls Payment with an **idempotency key** (booking ID plus attempt number). Payment creates the attempt and returns a payment ID immediately.
3. Payment talks to the simulated provider. When the outcome is known it writes `PaymentSucceeded` or `PaymentFailed` to its outbox (same transaction as its own state change).
4. Booking receives the event and runs the **confirmation transaction**: lock the booking's seat rows in a fixed order, check that **every** seat is still `HELD` by this booking, set all seats to `SOLD` and the booking to `CONFIRMED`, and write `BookingConfirmed` to the outbox.
5. Notification reacts to `BookingConfirmed`.

### Rules for the hard cases

**R1. The seat rows are the final arbiter.** Confirmation succeeds only if all seats are still held by this booking. If any seat is gone, nothing is sold, the booking becomes `EXPIRED`, and a refund is requested (R4). This preserves NFR-1 no matter how events are ordered or delayed.

**R2. Duplicates and redelivery are harmless.** Every state change is a conditional update ("only if the booking is currently in state X"). A second `PaymentSucceeded` finds the booking already `CONFIRMED` and does nothing. Consumers also record processed event IDs. Payment's create call is idempotent through the idempotency key, so a retried request returns the same payment and never charges twice (FR-11). A duplicate provider callback is ignored the same way.

**R3. Payment failure.** `PaymentFailed` returns the booking to `HELD` while the hold is still valid and attempts remain (default: up to **3 attempts** per hold), so the customer can retry. Otherwise the booking becomes `EXPIRED` and the seats are released.

**R4. Late or unusable payments are refunded.** If `PaymentSucceeded` arrives and the booking is already `EXPIRED` or `CANCELLED`, or confirmation fails under R1, Booking requests a refund through a `RefundRequested` event. Payment refunds idempotently and reports `RefundSucceeded`. The system never keeps money for seats it cannot give.

**R5. A provider timeout is an unknown outcome, not a failure.** Payment must not report `PaymentFailed` after a timeout until it has confirmed with the provider (by status lookup with the same idempotency key) that no charge occurred. While unknown, the payment stays `PENDING`. If the answer arrives after Booking has expired the booking, R4 applies.

**R6. Time limits.** Entering `PAYMENT_PENDING` extends the hold by a **grace period (default 2 minutes, once per attempt)**. During it, neither lazy expiry nor the sweeper may release those seats. When it ends without a result, Booking expires the booking in one transaction (booking to `EXPIRED`, seats released). All times use the database clock, as in ADR-0012.

**R7. Cancel after confirmation (FR-9).** In one transaction: booking `CONFIRMED` to `CANCELLED`, seats `SOLD` back to available, and `BookingCancelled` written to the outbox. Payment reacts by refunding, idempotently. MVP policy: full refund (see open questions).

**R8. Crash safety.** A crash between receiving an event and finishing the transaction rolls back and the event is redelivered. A crash after commit but before the outbox is relayed delays the event but never loses it (ADR-0003).

### Events used (past tense, ADR-0002)

`PaymentSucceeded`, `PaymentFailed`, `BookingConfirmed`, `BookingExpired`, `BookingCancelled`, `RefundRequested`, `RefundSucceeded`. Their schemas are written to `contracts/` when the first slice that uses them is built.

## Consequences

**Positive**
- Every outcome, including expiry races and late payments, ends in a defined state
- The flow can be tested as a state machine without a running broker
- Payment stays simple and replaceable behind the same interface (later: a real provider)
- No distributed transactions and no extra service

**Negative / risks**
- **A customer can pay and then lose the seats** (for example, a payment completing after the grace period) and gets a refund instead of tickets. Mitigation: the grace period, clear UI states, and a "payment received after expiry" notification.
- **Booking holds more logic.** Mitigation: the state machine is isolated in one module with its own tests; Booking never contains provider-specific code.
- **Refund handling adds states and events** that must be tested thoroughly. Mitigation: required test list below.
- **Eventual consistency in the UI:** a "processing payment" state is visible for a moment. Mitigation: defined with the booking UI and ADR-0011.

## Test obligations (required before Booking and Payment are declared done)

1. Duplicate `PaymentSucceeded` does not confirm twice or change seats twice
2. `PaymentSucceeded` after expiry, with seats taken by another customer: no seat is sold twice and a refund is issued
3. `PaymentFailed` then retry within the hold; the third failure expires the booking and releases seats
4. Confirmation races with expiry (concurrent): exactly one wins and the state is consistent
5. Payment service down during payment: the hold expires cleanly and nothing is left stuck
6. Provider timeout followed by a late success: handled by R4/R5, no double charge
7. Duplicate create-attempt request with the same idempotency key charges once (FR-11)
8. Cancel after confirmation: seats released, refund issued exactly once even if the event is redelivered
9. Service killed between event receipt and commit: after restart the flow completes correctly

## Open questions for the instructor (defaults apply if unchanged)

1. **Refund policy on cancellation:** full refund at any time before the event (default for the MVP), or time-based rules?
2. **Maximum payment attempts per hold:** 3 (default)?
3. **Payment grace period:** 2 minutes per attempt (default)?

## Revisit when

- A real payment provider with different timing or webhook behavior is added
- Partial refunds, multiple payment methods or order edits become requirements
- Booking's coordination logic grows beyond what one module can hold clearly (consider extracting an orchestrator)

## Related decisions

- **ADR-0002, ADR-0003:** how Booking, Payment and events talk
- **ADR-0009:** idempotency key, correlation ID and error conventions
- **ADR-0011:** showing the "payment processing" state in the browser
- **ADR-0012:** seat state, holds, lazy expiry and the grace period

## References

- Charter v1.0: FR-8 to FR-12, NFR-1, NFR-3
- ADR-0012 ("Payment in flight"), ADR-0002 (rule 5), ADR-0003 (rules 1-4)
- **2026-11-22, release as built (Phase 4b, PR 12).** A customer gives up a hold with `POST /api/v1/bookings/{id}/release`. In one transaction, under the same lock order as the sweeper (the booking row, then its seats in order of seat ID), the booking goes from `HELD` to `CANCELLED` and its seats go back to `AVAILABLE`. Releasing a `CANCELLED` booking answers the same booking again (a retry is safe); a hold whose deadline has passed is 409 `BOOKING_NOT_ACTIVE`; somebody else's or an unknown booking is 404. No event is written: nobody needs to react to a customer abandoning their own hold, and no money has moved, so `BookingCancelled` stays reserved for cancelling a confirmed booking (rule R7). Booking now has the statuses `HELD`, `EXPIRED` and `CANCELLED`. A customer reads a booking with `GET /api/v1/bookings/{id}` and the list with `GET /api/v1/bookings`; both show a `HELD` booking past its deadline as `EXPIRED` at once, the same rule as lazy expiry for the seats.
- **2026-11-22, `BookingExpired` as built (Phase 4b, PR 11).** The first of the events listed above is written, with its schema in `contracts/events/booking-expired.v1.schema.json`: it says that a HELD booking ran out of time and its seats are free again. `data` has `bookingId`, `eventId`, `userId` and `expiredAt` (the deadline that passed); there is no personal data beyond identifiers. For now a booking has the statuses HELD and EXPIRED; the payment statuses come with Phase 4c. The sweeper that expires bookings is described in ADR-0012. Expiry from `PAYMENT_PENDING` (the grace period, rule R6) was built later in this phase; see the notes of PR 22 to 25 below.
- **2026-11-26, the create-attempt call as built (PR 18).** `POST /internal/v1/payment-attempts` with the header `Idempotency-Key: <bookingId>:<attemptNumber>` (attempt 1 to 99; the limit of 3 per hold is Booking's rule, Payment does not know holds). The body carries the booking ID (it must match the key), the amount in minor units and the currency. A new key creates the payment in the state `PENDING`; a repeat of the same request returns the same payment; the same key with another amount or currency is a 422 `IDEMPOTENCY_KEY_REUSED`. Both the first call and a repeat answer 202, because the result is not known yet (ADR-0002). What makes a second payment impossible is a unique constraint on (booking, attempt number) in Payment's database, with the insert written as "insert unless it exists", so simultaneous requests cannot both create it. Payment stores no customer and no seats, only the booking ID. Booking will also be able to read an attempt by its payment ID. The call needs a service token with the audience `payment-service` and the scope `payment.attempt.create` (read: `payment.attempt.read`), see ADR-0004.
- **2026-11-27, the simulated provider and the payment events as built (PR 19).** Payment talks to a provider only through the interface `PaymentProvider`, with two calls that are both safe to repeat with the key `bookingId:attempt`: `charge` (it may time out) and `lookup` (it answers succeeded, declined, still processing, or "no charge for this key"). The simulator plays the scenario of the test card given in the create call and keeps its own charge table, so it behaves like a real provider: one charge per key, and a lookup that tells the truth after a timeout. A processor in Payment handles each pending payment in its own transaction (`FOR UPDATE SKIP LOCKED`, so several instances never take the same payment): the first time it charges, afterwards it only looks up. **R5:** a timeout, and an answer of "still processing", leave the payment `PENDING` and it is looked at again later; the payment becomes `FAILED` only when the provider declines it or confirms by a lookup that it holds no charge (reason `provider_no_charge`). **R4:** the answer is written by `UPDATE ... WHERE status = 'PENDING'`, and only the call that changed a row writes the event, in the same transaction, so a provider that reports a result twice, or a late answer that contradicts a decided payment, changes nothing and sends nothing. `PaymentSucceeded` and `PaymentFailed` (routing keys `payment.payment-succeeded` and `payment.payment-failed`, schemas in `contracts/events/`) carry the payment ID, booking ID, attempt number, amount and currency, and for a failure a reason code (`card_declined`, `no_payment_method`, `provider_no_charge`), and no card data. Open in this step: a payment that the provider keeps at "processing" forever is looked at forever; a time limit and the late-success handling belong to PRs 22 and 24, where Booking's grace period and the refund exist.
- **2026-11-27, refunds as built (PR 20).** Payment consumes `RefundRequested` (R4, R7) from its own queue `payment.booking.refund-requested`, with a retry queue and a dead-letter queue like Booking's first consumer (ADR-0003). The event names the payment, the booking and a reason code (`booking_expired`, `seats_unavailable`, `booking_cancelled`); it has no amount because the MVP refunds in full. There is no refund call in Payment's REST API: a refund is asked for by an event only (ADR-0002). A refund is not a second record but a step in the life of the payment: `SUCCEEDED` becomes `REFUND_PENDING` (requested) and then `REFUNDED` (the provider confirmed), and each step is an `UPDATE ... WHERE status = <previous>`. That is what makes a refund happen once: a redelivered or simultaneous request finds the payment already past `SUCCEEDED` and changes nothing (test obligation 8), and only the update that changed a row writes `RefundSucceeded`. A request for a payment that does not exist, belongs to another booking, failed (nothing was charged) or has an unknown reason can never work and is parked in the dead-letter queue at once; a request for a payment that is still `PENDING` is retried, because it may still succeed. The processor refunds through the provider interface (`refund`, `lookupRefund`, idempotent by the key of the charge, kept apart from the charge in the provider), with the same rule as for charges (R5): a timeout or "still processing" leaves the payment `REFUND_PENDING` and it is looked at again; only a provider that confirms it holds no refund for the key is asked to refund again. The simulator plays the scenario of the card for the refund too (the timeout card's refund is slow, the double-report card reports its refund twice) and refuses to refund a charge that did not succeed. Open: a provider that keeps refusing a refund leaves the payment `REFUND_PENDING` and logs an error; there is no state or alert for it yet (ADR-0008, Phase 5). Nothing sends `RefundRequested` before PRs 24 and 25.
- **2026-11-28, Booking consumes the events of Payment (PR 21).** Booking reads `PaymentSucceeded`, `PaymentFailed` and `RefundSucceeded` from three queues of its own, `booking.payment.payment-succeeded`, `booking.payment.payment-failed` and `booking.payment.refund-succeeded`, each with a retry queue and a dead-letter queue and the same attempt rules as Booking's first consumer (ADR-0003). **R2 as built:** the event ID is written to `processed_events` (primary key: consumer and event ID) in the same transaction as the handler's work, so a duplicate is recognized and does nothing, a handler that fails rolls the record back and the broker's redelivery handles the event again, and two copies that arrive at the same moment are handled once (the second insert waits for the first and finds the ID). A message from the wrong queue, of another version, or without the fields of its schema can never work and is parked at once. The migration adds the statuses `PAYMENT_PENDING` and `CONFIRMED` and the counter `bookings.payment_attempts`, but nothing moves a booking there yet: the handler only logs. The steps follow: confirmation and failure in PR 23, late payments in PR 24, the end of a refund in PR 25. A parked payment message is a customer who may have paid without a ticket, so the runbook (`deploy/README.md`) says how to put it back and Phase 5 makes the depth of these dead-letter queues an alert. `processed_events` grows with every event; a cleanup of old rows belongs to Phase 5.
- **2026-11-28, starting a payment as built (PR 22).** `POST /api/v1/bookings/{id}/pay` moves a HELD booking to `PAYMENT_PENDING` in one transaction (the booking row, then its seats in order of seat ID) and then calls Payment with the key `bookingId:attempt`. **Reading of R6:** "extends the hold by the grace period" is built as "the deadline becomes the later of the old deadline and now plus the grace period" (default 2 minutes), for the booking and for its seats. Paying therefore never shortens a hold, and a customer who pays with 9 minutes left does not gain 2 more. Because the deadline is the only thing that keeps the seats, lazy expiry and the sweeper treat `PAYMENT_PENDING` like `HELD` and need no extra rule; when the deadline passes without a result the sweeper expires the booking and releases the seats in one transaction, as for a hold. The attempt number is `payment_attempts` after the increment (limit 3, a setting). If Payment cannot be reached the customer gets 503 and the booking stays `PAYMENT_PENDING` until the deadline runs out (test obligation 5); the call is never made inside the transaction, so no database lock is held while the network is slow. PR 23 moves a booking out of `PAYMENT_PENDING` when the result arrives.
- **2026-11-29, confirmation and failure as built (PR 23).** `PaymentSucceeded` runs the confirmation transaction: the booking row is locked first, then its seats in order of seat ID. The booking is confirmed only if it is `PAYMENT_PENDING`, the amount is the booking's and every seat is still held by it (R1); then the seats become `SOLD` (they keep their booking and lose their deadline), the booking `CONFIRMED`, and `BookingConfirmed` is written to the outbox. **Reading of R1 and the deadline:** a deadline that has passed is not a reason to refuse by itself. The seat rows and the booking row decide: if the sweeper has not expired the booking and nobody took the seats, the customer who paid keeps them; if the sweeper (or another customer) was first, nothing is sold. Both orders end all-or-nothing because both take the booking row lock first. A success that cannot be confirmed changes nothing and raises an error, so the event is retried and then parked in the dead-letter queue instead of being recorded as handled; PR 24 replaces this with the refund of R4. `PaymentFailed` (R3) returns the booking to `HELD` when the failed attempt is the current one, attempts remain (default 3) and the deadline has not passed; otherwise the booking is expired and every seat it still holds is released, with a `BookingExpired` event whose `expiredAt` is then the time of the failure. An event for a booking that Booking does not know is noted and ignored. `BookingConfirmed` carries the seats with their labels and the amount (no personal data), because Notification must not call Booking for them.
- **2026-11-29, late and unusable payments as built (PR 24).** R4 is built in the same step as the confirmation (PR 23): when `PaymentSucceeded` cannot confirm the booking, Booking writes `RefundRequested` to its outbox in the transaction that records the event, so a success is never recorded as handled without the refund being decided. The reason code says why: `booking_expired` (the booking is `EXPIRED`), `booking_cancelled` (it is `CANCELLED`), `seats_unavailable` (it is `PAYMENT_PENDING` but a seat is no longer held by it; then the booking also ends as `EXPIRED`, its remaining seats are released and `BookingExpired` is written). **R5 as built:** a timeout leaves the payment and the booking in their pending states; the grace period (R6) is the time Payment has to learn the real result. If the success is known inside the grace, the booking is confirmed; if it arrives later, the booking has expired and the money goes back. The money is never kept for seats Booking cannot give, and seats that another customer holds are never touched. A success for a booking in `HELD` or for another amount than the booking's cannot happen while the services work (Booking starts one payment at a time and a new attempt only after the last one failed; the amount comes from Booking itself); if it does happen the event is retried and parked for a person. Because of the same rule a second payment for a booking that is already `CONFIRMED` cannot occur either, so a success for a `CONFIRMED` booking is treated as a duplicate and changes nothing.
- **2026-11-29, cancel after confirmation as built (PR 25).** `POST /api/v1/bookings/{id}/cancel` implements R7. In one transaction (booking row first, then its seats in order of seat ID) a `CONFIRMED` booking becomes `CANCELLED`, its `SOLD` seats become `AVAILABLE`, and **two** messages are written to the outbox: `BookingCancelled` (for Notification; seats and amount included, no personal data) and `RefundRequested` with the reason `booking_cancelled`. **Reading of R7:** "Payment reacts by refunding" is built as Booking asking explicitly with `RefundRequested`, the one message Payment consumes (PR 20), so Payment has a single way into a refund and needs to know nothing about bookings being cancelled; `BookingCancelled` is for everybody else. The refund needs the payment ID, so the confirmation step writes `bookings.payment_id` (migration V9, filled for earlier bookings from their `BookingConfirmed` message). The MVP refunds in full and has no cut-off before the event: Booking does not know the event date, so a policy such as "no cancellation within 24 hours of the start" is an open product question, not built. **Repeating is safe by state:** cancelling a booking that is already `CANCELLED` after a payment answers the same booking and writes nothing; a booking that is not confirmed is a 409 `BOOKING_NOT_CONFIRMED` (a hold that is not paid is given up with release, which sends no event); a confirmed booking without a payment ID, or whose seats are not all `SOLD`, is not changed and the request fails with a 500, because cancelling would keep the customer's money or free seats that are not ours. **`RefundSucceeded` in Booking** stays a log line: the booking is already `CANCELLED` or `EXPIRED`, nothing in Booking waits for the refund, and the customer is told by Notification, which reads the same event (PR 26). **R8 and test obligation 9** are covered by the transaction itself: the event ID and the change are one commit, so a service that dies before the commit has changed nothing and receives the event again; one that dies after it has the messages in the outbox. The tests show both (a rolled-back "crash" followed by the redelivery; a stopped consumer while an event arrives) and the smoke test kills the real Booking container while a payment succeeds.
- **2026-11-29, idempotency keys for pay, release and cancel (recorded in PR 25).** ADR-0009 (part C) says the `Idempotency-Key` header is required for create hold, start payment, and confirm or cancel a booking. Only create hold uses it. `pay`, `release` and `cancel` are safe to repeat by the state of the booking instead: pay by the attempt counter and the status (a second pay while one runs is 409), release and cancel because repeating them answers the same booking and writes nothing. That is simpler, has no table to clean, and the effect is the same for a customer who clicks twice or retries after a lost answer. It is a deviation from the text of ADR-0009 and is recorded here so it is a decision and not an accident. If the product owner prefers the header on these calls, it is a small change in a later PR.
- **2026-11-30, Notification as built (PR 26).** Notification reacts to `BookingConfirmed`, `BookingCancelled`, `BookingExpired` and `RefundSucceeded` (one queue each, `notification.<routing key>`). The events carry no personal data, so it asks Identity for the address of the customer when it writes the mail (see ADR-0004, 2026-11-30). `RefundSucceeded` holds only a booking ID, so Notification keeps the owner of each booking (IDs only), learned from the Booking events; if the result of a refund arrives first, it is retried until the booking is known, then parked like any other failure. **At-least-once:** the delivery-log row (event ID) and the sending of the mail are one transaction, so a failed send leaves no row and the retry sends; a duplicate event, also at the same moment, sends one mail. If the service dies after the mail server accepted the mail and before the commit, the retry sends it again; that is accepted, because SMTP has no way to make this exactly-once and a repeated mail is better than a lost one. **Not mailed yet:** `PaymentFailed` (it has no user ID, so Notification cannot find the customer; the customer sees the failure in the app and the hold returns to `HELD`). This is decided in PR 27 together with the templates.
- **2026-11-30, Mail templates and `PaymentFailed` (PR 27).** The mails are a plain text and an HTML with the same content. The refund mail tells why the money goes back (`reason` of `RefundSucceeded`); for `booking_expired` and `seats_unavailable` this is the mail for a payment that arrived after the booking expired, which this ADR asks for, so it needs no extra event. **A failed payment sends no mail.** `PaymentFailed` has no user ID and carries no personal data on purpose; the customer sees the failure at once in the app and the hold returns to `HELD`, so a mail would tell them what they already know. If that changes, the way is a user ID in a new version of `PaymentFailed` or a Booking event for it, not a lookup in Payment. The mails do not name the ticketed event: the events carry only its ID, and asking Catalog for the name would be one more synchronous call (ADR-0002). The seats and the booking reference identify the ticket for now.
- **2026-12-01, the saga as built, summary (Phase 4c close-out).** Rules R1 to R8 and the nine test obligations stand unchanged. What exists: Booking owns the states `HELD`, `PAYMENT_PENDING`, `CONFIRMED`, `CANCELLED` and `EXPIRED`; `POST /pay` answers 202 and the result arrives as `PaymentSucceeded` or `PaymentFailed` from Payment; a payment that cannot be used (late, seats lost) is refunded through `RefundRequested`; cancel of a confirmed booking asks for a refund and frees the seats; Notification mails the customer for `BookingConfirmed`, `BookingCancelled`, `BookingExpired` and `RefundSucceeded` and not for `PaymentFailed`. Three things differ from the first text and are accepted: the client does not send an `Idempotency-Key` to pay, release and cancel (they are idempotent by the state of the booking); the customer's email address is asked of Identity at send time and never stored by Notification; a mail may be sent twice if the service stops between the SMTP answer and the commit of its delivery log. The load check (`docs/runbooks/load-check.md`) measures the whole path.
