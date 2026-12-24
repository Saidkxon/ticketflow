-- ADR-0016: PasswordResetRequested is the first event Notification handles that is not about a booking, so a
-- delivery row for it has no booking to record. booking_owners is unaffected: it is never written for this event
-- (there is no booking to key it on), so it keeps its own NOT NULL columns unchanged.
ALTER TABLE deliveries ALTER COLUMN booking_id DROP NOT NULL;
