package com.ticketflow.booking.expiry;

import com.ticketflow.booking.outbox.OutboxRepository;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The one way a running booking (HELD or PAYMENT_PENDING) ends as EXPIRED (ADR-0006): the seats the booking still holds
 * become AVAILABLE, the booking becomes EXPIRED and a {@code BookingExpired} event is written to the outbox. It runs in
 * the transaction of the caller, which must already hold the lock of the booking row and has chosen the lock timeout.
 * The sweeper uses it when a deadline has passed; the payment steps use it when the last payment attempt failed (R3).
 *
 * <p>Seats are locked in order of seat ID, like every hold request, so none of them can deadlock with this.
 */
@Component
public class BookingExpiry {

    private static final Logger log = LoggerFactory.getLogger(BookingExpiry.class);

    /** Locks the booking's seats in seat-ID order. A seat taken by someone else is not listed. */
    private static final String LOCK_SEATS =
            "SELECT seat_id FROM event_seats WHERE event_id = ? AND booking_id = ? AND state = 'HELD' "
                    + "ORDER BY seat_id FOR UPDATE";
    private static final String LOCK_SEATS_PAST_DEADLINE =
            "SELECT seat_id FROM event_seats WHERE event_id = ? AND booking_id = ? AND state = 'HELD' "
                    + "AND held_until <= now() ORDER BY seat_id FOR UPDATE";
    private static final String RELEASE_SEATS =
            "UPDATE event_seats SET state = 'AVAILABLE', booking_id = NULL, held_until = NULL "
                    + "WHERE event_id = ? AND booking_id = ? AND state = 'HELD'";
    private static final String RELEASE_SEATS_PAST_DEADLINE = RELEASE_SEATS + " AND held_until <= now()";
    private static final String EXPIRE_BOOKING = "UPDATE bookings SET status = 'EXPIRED' WHERE booking_id = ?";

    private final JdbcTemplate jdbc;
    private final OutboxRepository outbox;

    public BookingExpiry(JdbcTemplate jdbc, OutboxRepository outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    /**
     * @param onlyPastDeadline true for the sweeper: only seats whose own deadline has passed are released (a seat that is
     *                         still inside its deadline is never touched). False when the booking ends for another
     *                         reason: every seat this booking still holds is released.
     * @param expiredAt        when the hold ended: the deadline that passed, or the time of the last failed payment
     * @return the number of seats released
     */
    public int expire(UUID bookingId, UUID eventId, UUID userId, Instant expiredAt, Instant now,
            boolean onlyPastDeadline) {
        jdbc.queryForList(onlyPastDeadline ? LOCK_SEATS_PAST_DEADLINE : LOCK_SEATS, UUID.class, eventId, bookingId);
        int released = jdbc.update(onlyPastDeadline ? RELEASE_SEATS_PAST_DEADLINE : RELEASE_SEATS, eventId, bookingId);
        jdbc.update(EXPIRE_BOOKING, bookingId);

        UUID messageId = UUID.randomUUID();
        // Neither the sweeper nor an event of Payment is a request, so the event has no correlation ID.
        outbox.insert(messageId, "Booking", bookingId, BookingExpiredMessage.EVENT_TYPE,
                BookingExpiredMessage.json(messageId, bookingId, eventId, userId, now, expiredAt, null));
        log.info("booking {} expired; {} seats released", bookingId, released);
        return released;
    }
}
