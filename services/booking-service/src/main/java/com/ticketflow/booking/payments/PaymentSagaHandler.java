package com.ticketflow.booking.payments;

import com.ticketflow.booking.expiry.BookingExpiry;
import com.ticketflow.booking.holds.HoldProperties;
import com.ticketflow.booking.outbox.OutboxRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * What Booking does with the results of Payment (ADR-0006). It runs inside the transaction that records the event ID
 * (see {@link PaymentEventProcessor}), so the change to the booking and the record of the event are one unit.
 *
 * <p><b>PaymentSucceeded</b> is the confirmation transaction (steps 4, R1, R2). The booking row is locked first, then the
 * seats in order of seat ID (the order of hold, release and sweeper). The seat rows are the final arbiter (R1): the
 * booking is confirmed only if it is PAYMENT_PENDING and <em>every</em> seat is still held by it; then all seats become
 * SOLD, the booking CONFIRMED, and {@code BookingConfirmed} is written to the outbox. A hold deadline that has passed
 * does not matter by itself: if nobody took the seats and the sweeper has not expired the booking, the customer who paid
 * gets them. The booking row lock decides between this and the sweeper, so the outcome is all or nothing.
 * <p>A success that cannot be confirmed never keeps the money (R4): if the booking is already EXPIRED or CANCELLED (a late
 * payment, for example after a timeout whose success only became known after the hold ended), or the booking is still
 * PAYMENT_PENDING but a seat is gone (R1), nothing is sold and {@code RefundRequested} is written to the outbox; in the
 * second case the booking also becomes EXPIRED and its remaining seats are released. Payment refunds idempotently.
 * Two cases that cannot happen when the services work (a success while the booking is HELD, or for another amount than
 * the booking's) change nothing and throw, so the event is retried and parked for a person to look at, not lost.
 *
 * <p><b>PaymentFailed</b> (R3): while the hold is valid and attempts remain, the booking goes back to HELD so the customer
 * can try again; otherwise it expires and its seats are released. A failure of an attempt that is not the current one, or
 * for a booking that is not waiting for a payment, changes nothing.
 *
 * <p><b>RefundSucceeded</b> is only noted: Booking has no step after the refund. The booking is already CANCELLED or
 * EXPIRED and the customer is told by Notification, which reads the same event. An event for a booking this service does
 * not know is noted and ignored: Payment only creates payments that Booking asked for.
 */
@Component
class PaymentSagaHandler implements PaymentEventHandler {

    private static final Logger log = LoggerFactory.getLogger(PaymentSagaHandler.class);

    private static final String CLAIM =
            "SELECT event_id, user_id, status, currency, total_minor, payment_attempts, "
                    + "expires_at <= clock_timestamp(), expires_at, clock_timestamp() "
                    + "FROM bookings WHERE booking_id = ? FOR UPDATE";
    /** The seats this booking holds, locked in seat-ID order. */
    private static final String LOCK_SEATS =
            "SELECT seat_id FROM event_seats WHERE event_id = ? AND booking_id = ? AND state = 'HELD' "
                    + "ORDER BY seat_id FOR UPDATE";
    private static final String SEAT_COUNT = "SELECT count(*) FROM booking_seats WHERE booking_id = ?";
    private static final String SELL_SEATS =
            "UPDATE event_seats SET state = 'SOLD', held_until = NULL "
                    + "WHERE event_id = ? AND booking_id = ? AND state = 'HELD'";
    /** The payment is remembered on the booking: a later cancellation (R7) needs it to ask for the refund. */
    private static final String CONFIRM = "UPDATE bookings SET status = 'CONFIRMED', payment_id = ? "
            + "WHERE booking_id = ? AND status = 'PAYMENT_PENDING'";
    private static final String RETURN_TO_HELD = "UPDATE bookings SET status = 'HELD' "
            + "WHERE booking_id = ? AND status = 'PAYMENT_PENDING'";
    private static final String SEATS_OF_BOOKING =
            "SELECT bs.seat_id, s.section_name, s.row_label, s.seat_number, s.tier_name, bs.price_minor "
                    + "FROM booking_seats bs JOIN event_seats s ON s.event_id = bs.event_id AND s.seat_id = bs.seat_id "
                    + "WHERE bs.booking_id = ? ORDER BY s.section_name, s.row_label, s.seat_number";

    private record Booking(UUID eventId, UUID userId, String status, String currency, long totalMinor, int attempts,
            boolean deadlinePassed, Instant deadline, Instant now) {
    }

    private final JdbcTemplate jdbc;
    private final OutboxRepository outbox;
    private final BookingExpiry expiry;
    private final HoldProperties holdProperties;
    private final PaymentStartProperties properties;

    PaymentSagaHandler(JdbcTemplate jdbc, OutboxRepository outbox, BookingExpiry expiry,
            HoldProperties holdProperties, PaymentStartProperties properties) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.expiry = expiry;
        this.holdProperties = holdProperties;
        this.properties = properties;
    }

    @Override
    public void handle(PaymentEvent event) {
        switch (event.kind()) {
            case PAYMENT_SUCCEEDED -> succeeded(event);
            case PAYMENT_FAILED -> failed(event);
            case REFUND_SUCCEEDED -> log.info("refund of payment {} for booking {} is done", event.paymentId(),
                    event.bookingId());
        }
    }

    // ---- PaymentSucceeded: the confirmation transaction

    private void succeeded(PaymentEvent event) {
        Booking booking = lock(event.bookingId());
        if (booking == null) {
            log.warn("payment {} succeeded for booking {} that Booking does not know; ignored", event.paymentId(),
                    event.bookingId());
            return;
        }
        if ("CONFIRMED".equals(booking.status())) {
            log.info("booking {} is already confirmed; the success of payment {} changes nothing", event.bookingId(),
                    event.paymentId());
            return;
        }
        if ("EXPIRED".equals(booking.status())) {
            requestRefund(event, booking, RefundRequestedMessage.BOOKING_EXPIRED);
            return;
        }
        if ("CANCELLED".equals(booking.status())) {
            requestRefund(event, booking, RefundRequestedMessage.BOOKING_CANCELLED);
            return;
        }
        if (!"PAYMENT_PENDING".equals(booking.status())) {
            throw new PaymentCannotBeAppliedException("payment " + event.paymentId() + " succeeded for booking "
                    + event.bookingId() + " in state " + booking.status());
        }
        if (booking.totalMinor() != event.amountMinor() || !booking.currency().equals(event.currency())) {
            throw new PaymentCannotBeAppliedException("payment " + event.paymentId() + " for booking "
                    + event.bookingId() + " is for a different amount than the booking");
        }
        List<UUID> held = jdbc.queryForList(LOCK_SEATS, UUID.class, booking.eventId(), event.bookingId());
        Integer expected = jdbc.queryForObject(SEAT_COUNT, Integer.class, event.bookingId());
        if (expected == null || expected == 0 || held.size() != expected) {
            // R1: the seat rows are the final arbiter. Nothing is sold; the booking ends and the money goes back.
            log.warn("payment {} succeeded for booking {} but only {} of {} seats are still held; refunding",
                    event.paymentId(), event.bookingId(), held.size(), expected);
            expiry.expire(event.bookingId(), booking.eventId(), booking.userId(), booking.now(), booking.now(), false);
            requestRefund(event, booking, RefundRequestedMessage.SEATS_UNAVAILABLE);
            return;
        }

        int sold = jdbc.update(SELL_SEATS, booking.eventId(), event.bookingId());
        if (sold != held.size() || jdbc.update(CONFIRM, event.paymentId(), event.bookingId()) != 1) {
            // Cannot happen while the rows are locked; if it does, nothing must be half done.
            throw new IllegalStateException("booking " + event.bookingId() + " changed while it was being confirmed");
        }
        List<BookingConfirmedMessage.Seat> seats = jdbc.query(SEATS_OF_BOOKING,
                (rs, row) -> new BookingConfirmedMessage.Seat(rs.getObject(1, UUID.class), rs.getString(2),
                        rs.getString(3), rs.getInt(4), rs.getString(5), rs.getLong(6)),
                event.bookingId());
        UUID messageId = UUID.randomUUID();
        outbox.insert(messageId, "Booking", event.bookingId(), BookingConfirmedMessage.EVENT_TYPE,
                BookingConfirmedMessage.json(messageId, event.bookingId(), booking.eventId(), booking.userId(),
                        event.paymentId(), booking.totalMinor(), booking.currency(), booking.now(), seats));
        log.info("booking {} confirmed by payment {}; {} seats sold", event.bookingId(), event.paymentId(), sold);
    }

    /** Writes {@code RefundRequested} for the payment, in the transaction of the caller. */
    private void requestRefund(PaymentEvent event, Booking booking, String reason) {
        UUID messageId = UUID.randomUUID();
        outbox.insert(messageId, "Booking", event.bookingId(), RefundRequestedMessage.EVENT_TYPE,
                RefundRequestedMessage.json(messageId, event.bookingId(), event.paymentId(), reason, booking.now()));
        log.info("payment {} succeeded for booking {} that is {}; a refund is requested ({})", event.paymentId(),
                event.bookingId(), booking.status(), reason);
    }

    // ---- PaymentFailed: back to HELD, or the end

    private void failed(PaymentEvent event) {
        Booking booking = lock(event.bookingId());
        if (booking == null) {
            log.warn("payment {} failed for booking {} that Booking does not know; ignored", event.paymentId(),
                    event.bookingId());
            return;
        }
        if (!"PAYMENT_PENDING".equals(booking.status())) {
            log.info("payment {} failed for booking {} in state {}; nothing to do", event.paymentId(),
                    event.bookingId(), booking.status());
            return;
        }
        if (event.attemptNumber() != booking.attempts()) {
            log.info("payment {} failed for attempt {} of booking {}, but attempt {} is the current one; ignored",
                    event.paymentId(), event.attemptNumber(), event.bookingId(), booking.attempts());
            return;
        }
        boolean attemptsLeft = booking.attempts() < properties.maxAttempts();
        if (attemptsLeft && !booking.deadlinePassed()) {
            jdbc.update(RETURN_TO_HELD, event.bookingId());
            log.info("payment {} failed ({}); booking {} is HELD again, attempt {} of {} used", event.paymentId(),
                    event.reason(), event.bookingId(), booking.attempts(), properties.maxAttempts());
            return;
        }
        // The hold ran out or this was the last attempt: the booking ends and every seat it still holds is released.
        Instant expiredAt = booking.deadlinePassed() ? booking.deadline() : booking.now();
        expiry.expire(event.bookingId(), booking.eventId(), booking.userId(), expiredAt, booking.now(), false);
    }

    /** The booking row, locked; null when there is none. The wait for the lock is limited like in the other steps. */
    private Booking lock(UUID bookingId) {
        // SET LOCAL ends with this transaction. The number is milliseconds and comes from our own settings.
        jdbc.execute("SET LOCAL lock_timeout = " + holdProperties.lockTimeout().toMillis());
        List<Booking> rows = jdbc.query(CLAIM, (rs, row) -> new Booking(rs.getObject(1, UUID.class),
                rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getInt(6),
                rs.getBoolean(7), rs.getObject(8, OffsetDateTime.class).toInstant(),
                rs.getObject(9, OffsetDateTime.class).toInstant()), bookingId);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
