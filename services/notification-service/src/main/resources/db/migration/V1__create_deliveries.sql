-- Notification's own data (ADR-0005). It stores no email address, name or mail text: those are asked for when a mail is
-- written (the address from Identity) and kept only by the mail server.

-- The delivery log. One row per event that was turned into a mail, with the event ID as the key, so one event never
-- sends two mails (a message that is delivered twice finds its row). The row is written in the transaction that also
-- sends the mail: if sending fails the row is rolled back and the event is tried again later.
CREATE TABLE deliveries (
    event_id   uuid        PRIMARY KEY,
    event_type text        NOT NULL,
    booking_id uuid        NOT NULL,
    user_id    uuid        NOT NULL,
    sent_at    timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX deliveries_booking_idx ON deliveries (booking_id);
CREATE INDEX deliveries_sent_at_idx ON deliveries (sent_at);

-- Who a booking belongs to. The events of Booking carry the customer's ID, but the result of a refund (from Payment) names
-- only the booking, so Notification remembers the owner of every booking it hears about. Identifiers only.
CREATE TABLE booking_owners (
    booking_id uuid        PRIMARY KEY,
    user_id    uuid        NOT NULL,
    first_seen timestamptz NOT NULL DEFAULT clock_timestamp()
);
