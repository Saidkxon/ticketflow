package com.ticketflow.notification.delivery;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Who a booking belongs to (table {@code booking_owners}), learned from the events of Booking. Only identifiers. The
 * result of a refund names the booking but not the customer, and this table answers who to write to.
 */
@Repository
class BookingOwners {

    private final JdbcClient jdbc;

    BookingOwners(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void remember(UUID bookingId, UUID userId) {
        jdbc.sql("""
                        INSERT INTO booking_owners (booking_id, user_id) VALUES (:bookingId, :userId)
                        ON CONFLICT (booking_id) DO NOTHING""")
                .param("bookingId", bookingId)
                .param("userId", userId)
                .update();
    }

    Optional<UUID> find(UUID bookingId) {
        return jdbc.sql("SELECT user_id FROM booking_owners WHERE booking_id = :bookingId")
                .param("bookingId", bookingId)
                .query(UUID.class)
                .optional();
    }
}
