-- Cancelling a confirmed booking (ADR-0006, rule R7) asks Payment for the money back, and Payment needs to know which
-- payment. The confirmation step now writes the payment ID on the booking, in the same statement that confirms it.
-- The column stays empty for a booking that was never confirmed. It is not a database rule that a confirmed booking has
-- one: the cancel step checks it and refuses to cancel without it, so money is never kept by mistake.
ALTER TABLE bookings ADD COLUMN payment_id uuid;

-- Bookings confirmed before this migration: the payment ID is in the BookingConfirmed message written at that moment.
UPDATE bookings b
   SET payment_id = (o.payload -> 'data' ->> 'paymentId')::uuid
  FROM outbox_events o
 WHERE o.aggregate_id = b.booking_id
   AND o.event_type = 'BookingConfirmed'
   AND b.payment_id IS NULL;
