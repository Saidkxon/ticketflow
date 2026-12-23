# Event messages

Every event is one JSON message, described by a JSON Schema file in this folder (`<event-name>.v<major>.schema.json`). The envelope is defined in ADR-0009.

## How a message travels (ADR-0003, ADR-0009)

| Item | Rule |
|---|---|
| Exchange | `ticketflow.events`, a durable **topic** exchange. Producers declare it; the name is fixed. |
| Routing key | `<producer>.<event-name>` in lowercase with hyphens, for example `catalog.layout-published`. Derived from `eventType` (`LayoutPublished`). |
| Message ID | AMQP `messageId` = envelope `eventId` = the outbox row ID. A consumer's duplicate check uses it. |
| Delivery | Persistent, `application/json`, UTF-8. At least once: a consumer must tolerate the same message twice. |
| Queues | Owned by the **consumer**. A consumer declares its own durable queue, binds it to the routing keys it needs, and also owns its dead-letter queue. Producers never declare consumer queues. |
| No queue yet | If no queue is bound to the routing key, the broker returns the message. The producer keeps it in its outbox and retries, so a consumer that starts later still receives it. |

| Event | Producer | Routing key | Schema | Consumer queue |
|---|---|---|---|---|
| LayoutPublished | Catalog | `catalog.layout-published` | [layout-published.v1.schema.json](layout-published.v1.schema.json) | `booking.catalog.layout-published` (Booking), with `.retry` and `.dlq` next to it |
| BookingExpired | Booking | `booking.booking-expired` | [booking-expired.v1.schema.json](booking-expired.v1.schema.json) | `notification.booking.booking-expired` (Notification), with `.retry` and `.dlq` next to it |
| BookingConfirmed | Booking | `booking.booking-confirmed` | [booking-confirmed.v1.schema.json](booking-confirmed.v1.schema.json) | `notification.booking.booking-confirmed` (Notification), with `.retry` and `.dlq` next to it |
| BookingCancelled | Booking | `booking.booking-cancelled` | [booking-cancelled.v1.schema.json](booking-cancelled.v1.schema.json) | `notification.booking.booking-cancelled` (Notification), with `.retry` and `.dlq` next to it. Sent when a customer cancels a confirmed booking (PR 25), together with `RefundRequested` |
| PaymentSucceeded | Payment | `payment.payment-succeeded` | [payment-succeeded.v1.schema.json](payment-succeeded.v1.schema.json) | `booking.payment.payment-succeeded` (Booking), with `.retry` and `.dlq` next to it |
| PaymentFailed | Payment | `payment.payment-failed` | [payment-failed.v1.schema.json](payment-failed.v1.schema.json) | `booking.payment.payment-failed` (Booking), with `.retry` and `.dlq` next to it |
| RefundRequested | Booking | `booking.refund-requested` | [refund-requested.v1.schema.json](refund-requested.v1.schema.json) | `payment.booking.refund-requested` (Payment), with `.retry` and `.dlq` next to it. Booking sends it for a payment that cannot be confirmed (PR 24) and, from PR 25, when a confirmed booking is cancelled |
| RefundSucceeded | Payment | `payment.refund-succeeded` | [refund-succeeded.v1.schema.json](refund-succeeded.v1.schema.json) | `booking.payment.refund-succeeded` (Booking), with `.retry` and `.dlq` next to it; `notification.payment.refund-succeeded` (Notification, PR 26), with `.retry` and `.dlq` next to it |
| PasswordResetRequested | Identity | `identity.password-reset-requested` | [password-reset-requested.v1.schema.json](password-reset-requested.v1.schema.json) | `notification.identity.password-reset-requested` (Notification), with `.retry` and `.dlq` next to it. Identity's first event as a producer (ADR-0016); has no booking ID |

A consumer names its queue `<consumer>.<routing key>`, and its retry and dead-letter queues by adding `.retry` and `.dlq`.

Until a consumer's queue exists, a message waits in its producer's outbox (see "No queue yet" above). That was the case for `BookingExpired`, `BookingConfirmed` and `BookingCancelled` until Notification (PR 26) declared its queues: the rows stayed in Booking's outbox and are published now.

Notification asks no one for the customer's address in these events and they carry none (they hold a user ID only; `RefundSucceeded` holds a booking ID only; `PasswordResetRequested` holds a user ID and a finished reset link, also no address). It asks Identity for the address when it writes the mail, and it learns which customer owns a booking from the Booking events.
