# ADR-0016: Forgot password

| | |
|---|---|
| **Status** | Accepted |
| **Date** | 2026-12-17 |
| **Deciders** | Saidafzal (instructor), Claude (architect) |

## Context

A customer who forgets their password currently has no way back into their account except asking an administrator to act directly on the database. The instructor asked for a "Forgot password" function. This is new work, not in the existing UX-pass backlog (`docs/plans/ux-pass.md`).

Three concrete questions had to be settled before writing code, since each changes the design materially:

1. How does Identity send the reset email — directly over SMTP, or through the same event/outbox pattern Booking and Payment already use for customer mail?
2. Does a successful reset sign the account out everywhere else, or only change the password going forward?
3. How long should a reset link stay valid?

The instructor chose, for each: the same event pattern as bookings; yes, revoke all other sessions; 30 minutes.

**Architectural fact that shapes the design.** Identity has never produced an event before. Booking and Payment are the project's existing outbox producers; Notification is purely a consumer. Choosing the event pattern over direct SMTP means Identity becomes a producer for the first time, which needs real infrastructure (a RabbitMQ dependency and connection, an `outbox_events` table, a relay), not just a new method call.

**Existing rule that shapes the design.** `contracts/events/README.md` states plainly that no event carries a customer's email address or name: Notification always asks Identity for the address at send time, over the existing internal `GET /internal/v1/users/{id}/contact` call. This event follows the same rule — it carries `userId`, not an email.

## Decision drivers

1. Reuse existing patterns (ADR-0003 outbox, ADR-0009 event envelope) rather than inventing a parallel mail path
2. Never reveal whether an email address has an account (the same enumeration-safety the login throttle already applies)
3. No event carries an email address or a name (`contracts/events/README.md`)
4. A reset token behaves like the other secrets already in the system (refresh tokens): random, hashed at rest, single-use, time-limited

## Options considered

### Option A: Identity sends mail directly over SMTP
- Pros: no new broker dependency for Identity; fewer moving parts for one feature
- Cons: a second, inconsistent mail path next to the existing outbox-driven one; Identity would need its own SMTP config and failure handling that Notification already has; rejected by the instructor

### Option B: Same outbox/event pattern as bookings and payments (chosen)
- Pros: consistent with every other customer-facing mail in the system; Identity's event is durable (survives a crash between the password-reset request and the mail being sent) the same way a booking confirmation is; Notification's retry/DLQ/idempotency machinery is reused for free
- Cons: Identity needs new infrastructure (RabbitMQ dependency, its own outbox table and relay) since it has never been a producer before; Notification's pipeline, built around bookings, needs generalising to accept an event with no `bookingId`

## Decision

**Option B.** The rules:

**F1. Request endpoint always answers the same way.** `POST /api/v1/auth/password-reset-request` takes an email and always returns `202 Accepted`, with no distinguishable timing or body difference between an email with an account and one without, matching `LoginThrottle`'s existing enumeration-safety philosophy. An unknown email is logged and otherwise ignored. A per-email cooldown (60 seconds, in-memory) absorbs accidental double-submits and simple repeated requests without needing a persisted rate-limit table.

**F2. Token generation and storage mirror refresh tokens.** `PasswordResetTokens` generates 32 random bytes, URL-safe Base64 encoded, the same scheme `sessions.RefreshTokens` already uses for refresh tokens (justified the same way: the token itself is long and random, so a plain SHA-256 hash of it is enough — unlike a human-chosen password). Only the hash is stored, in a new `password_reset_tokens` table (`user_id`, `token_hash` unique, `created_at`, `expires_at`, `used_at`), `ON DELETE CASCADE` from `users`. A token expires after **30 minutes** and is single-use: `used_at` is set the moment it is consumed, inside the same transaction that changes the password, with the row locked (`SELECT ... FOR UPDATE`) to rule out two concurrent confirms racing on the same token.

**F3. Identity becomes an event producer for the first time.** Identity gets its own `outbox_events` table and relay (`com.ticketflow.identity.outbox`, copied from Booking's implementation: `OutboxRelay`, `OutboxRelayScheduler`, `OutboxRepository`, `OutboxConfig`, `PendingMessage`, `OutboxProperties`), its own `TopicExchange` bean bound to the shared `ticketflow.events` exchange, and a new `spring-boot-starter-amqp` dependency plus `testcontainers-rabbitmq` for tests — mirroring Payment, which (like Identity here) only ever produces and never consumes. The token row and the outbox row are written in the same database transaction as each other, so a reset request either leaves both behind or neither (ADR-0003, rule 1).

**F4. The event carries no PII — only `userId`, a finished reset link, and its expiry.** `PasswordResetRequested` (routing key `identity.password-reset-requested`) carries `userId`, `resetUrl`, and `expiresAt`. The link is built by Identity itself (`{webBaseUrl}/reset-password?token={token}`), using a new, dedicated `ticketflow.identity.auth.password-reset.web-base-url` setting — deliberately **not** reusing `IDENTITY_ALLOWED_ORIGINS`, which is a CORS allowlist of possibly several origins, not a single canonical base URL to build a link from. This keeps Notification exactly as ignorant of the web app's address as it already is of everything else (`MailComposer` builds every mail purely from what the event and the `ContactClient` lookup give it).

**F5. Notification is generalised to accept an event with no booking.** This is new ground for the notification pipeline, which was built assuming every event has a `bookingId`:
- `EventKind` gets `PASSWORD_RESET_REQUESTED`; `EventEnvelope.Data` and `NotificationEvent` get a `resetUrl` field.
- `NotificationListener`'s queue list and envelope validation are extended to accept this kind without requiring `bookingId`.
- `NotificationProcessor.process()`'s `booking_owners` bookkeeping (`owners.remember(...)`) is guarded to run only when `event.bookingId() != null`, so a password-reset event — which has none — is never written into a table keyed on booking ownership.
- `deliveries.booking_id` becomes nullable (new migration `V2__nullable_booking_id.sql`); idempotency still works unchanged, since it is keyed on `event_id`, not `booking_id`.
- `MailComposer` gets a new case, and its previously-unconditional "Booking reference: ..." footer line is now only written `if (event.bookingId() != null)`.
- The customer's email is still resolved the existing way: Notification asks Identity's internal `GET /internal/v1/users/{id}/contact` for it, using `userId` from the event. No new lookup path is introduced.

**F6. Confirming a reset revokes every other session.** `POST /api/v1/auth/password-reset-confirm` takes the token and a new password, validated with the same length/byte rules `RegistrationService` already enforces (10–72 characters, at most 72 UTF-8 bytes). On success, in one transaction: the token is marked used, the password hash is replaced (`User.changePassword(...)`), and `SessionService.revokeAll(userId)` revokes every refresh-token family belonging to that user — signing the account out of every other browser and device, on the reasoning that a password reset is very often prompted by a compromised or lost credential, so anything that was logged in under the old password should not be trusted to stay logged in.

**F7. Errors give one answer regardless of cause.** An unknown, already-used, or expired token all produce the same `InvalidOrExpiredResetTokenException` → `400` with code `INVALID_OR_EXPIRED_RESET_TOKEN`, so a caller cannot distinguish "wrong token" from "token already used" from "token expired" — again following the project's existing enumeration-safety posture.

## Consequences

**Positive**
- Reuses the same outbox/event/mail machinery already proven for bookings and payments, instead of a second, inconsistent mail path
- No event anywhere in the system carries an email address or name; the rule in `contracts/events/README.md` holds without exception
- A reset token is handled exactly as carefully as a refresh token: random, hashed at rest, single-use, time-limited, and never logged
- A successful reset immediately closes out any other session, limiting the value of a stolen password that prompted the reset in the first place

**Negative / risks**
- Identity now depends on RabbitMQ being reachable to ever send a reset mail (though, as with Booking and Payment, the request itself still succeeds and the event simply waits in the outbox until the broker is reachable — nothing is lost, only delayed)
- The notification pipeline's "every event has a booking" assumption, true since the project began, is now false; the guard added in F5 is the one place this matters today, and any future non-booking event must remember the same guard
- The per-email request cooldown (F1) is in-memory and per-instance; it is a UX nicety against accidental double-submits, not a security control, and resets on restart — this is intentional and already true of nothing else security-sensitive in Identity, since the real enumeration protection is the identical 202 response, not the cooldown

## Revisit when

- Notification-service gains a second event type with no `bookingId`, which would be a good moment to generalise the guard in F5 into something less ad hoc than one `if`
- The instructor wants reset links to expire sooner or later than 30 minutes, or wants the per-email cooldown enforced across instances (would need a shared store, not `ConcurrentHashMap`)
- Real users are served and a proper abuse-rate-limit (not just the UX cooldown) is needed in front of the request endpoint

## References

- ADR-0003 (message broker, outbox rule), ADR-0004 (authentication, refresh-token/session model), ADR-0005 (one database per service, Flyway), ADR-0009 (event envelope and routing-key conventions)
- `contracts/events/README.md`: no event carries an email address or name; Notification asks Identity for it at send time
- `services/identity-service/.../auth/LoginThrottle.java`: the enumeration-safety precedent (apply to the email as typed, whether or not an account exists)
- `services/booking-service/.../outbox/*`: the outbox implementation copied into Identity
