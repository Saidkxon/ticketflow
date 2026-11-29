-- A booking in PAYMENT_PENDING has a deadline too (ADR-0006, rule R6): the sweeper expires it when the grace period ends.
-- The index that finds expired bookings must cover both statuses that are still running.
DROP INDEX bookings_expiry_idx;
CREATE INDEX bookings_expiry_idx ON bookings (expires_at) WHERE status IN ('HELD', 'PAYMENT_PENDING');
