package com.ticketflow.notification.delivery;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The log of events that were turned into a mail (table {@code deliveries}). The event ID is the key, so one event is
 * never mailed twice: a message that the broker delivers again, or that was published twice, finds its row here.
 */
@Repository
class DeliveryLog {

    private final JdbcClient jdbc;

    DeliveryLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Writes the row for this event, in the caller's transaction. If another transaction is writing the same row right now,
     * this waits for it to finish (the key is unique).
     *
     * @return true when this is the first time, false when the event was logged before
     */
    boolean claim(NotificationEvent event, java.util.UUID userId) {
        return jdbc.sql("""
                        INSERT INTO deliveries (event_id, event_type, booking_id, user_id)
                        VALUES (:eventId, :eventType, :bookingId, :userId)
                        ON CONFLICT (event_id) DO NOTHING""")
                .param("eventId", event.eventId())
                .param("eventType", event.kind().eventType())
                .param("bookingId", event.bookingId())
                .param("userId", userId)
                .update() == 1;
    }
}
