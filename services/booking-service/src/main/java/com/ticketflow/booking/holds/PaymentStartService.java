package com.ticketflow.booking.holds;

import com.ticketflow.booking.payments.PaymentClient;
import com.ticketflow.booking.payments.PaymentStartProperties;
import com.ticketflow.booking.payments.PaymentUnavailableException;
import com.ticketflow.booking.web.ApiException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Starts a payment for a held booking (ADR-0006: HELD to PAYMENT_PENDING, rules R5 and R6).
 *
 * <p>Two steps, never one transaction around a network call:
 * <ol>
 *   <li><b>One transaction.</b> The booking row is locked (owner only), the booking becomes PAYMENT_PENDING, the
 *       attempt counter goes up by one, and the deadline of the booking and of its seats becomes the later of the
 *       old deadline and "now plus the grace period" (R6). A hold is never shortened by paying.</li>
 *   <li><b>Then the call to Payment</b> with the key {@code bookingId:attempt}. If Payment cannot be reached the
 *       customer is told so (503) and nothing else changes: the deadline already set simply runs out and the normal
 *       expiry releases the seats. Seats never stay locked by a payment that did not start.</li>
 * </ol>
 *
 * <p>The deadline is the only thing that keeps the seats during the grace period, so lazy expiry and the sweeper need
 * no special case: they look at the same deadline.
 *
 * <p>Same lock order as hold, release and sweeper: the booking row first, then its seats in order of seat ID.
 */
@Service
class PaymentStartService {

    private static final Logger log = LoggerFactory.getLogger(PaymentStartService.class);

    private static final String CLAIM =
            "SELECT status, event_id, currency, total_minor, payment_attempts, expires_at <= clock_timestamp() "
                    + "FROM bookings WHERE booking_id = ? AND user_id = ? FOR UPDATE";
    private static final String LOCK_SEATS =
            "SELECT seat_id FROM event_seats WHERE event_id = ? AND booking_id = ? AND state = 'HELD' "
                    + "ORDER BY seat_id FOR UPDATE";
    private static final String START =
            "UPDATE bookings SET status = 'PAYMENT_PENDING', payment_attempts = payment_attempts + 1, "
                    + "expires_at = GREATEST(expires_at, clock_timestamp() + ?::double precision * interval '1 second') "
                    + "WHERE booking_id = ? RETURNING payment_attempts, expires_at";
    private static final String EXTEND_SEATS =
            "UPDATE event_seats SET held_until = ? WHERE event_id = ? AND booking_id = ? AND state = 'HELD'";

    private record Claimed(String status, UUID eventId, String currency, long totalMinor, int attempts,
            boolean deadlinePassed) {
    }

    private record Started(int attempt, long totalMinor, String currency) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final BookingReader reader;
    private final HoldProperties holdProperties;
    private final PaymentStartProperties properties;
    private final PaymentClient payments;

    PaymentStartService(JdbcTemplate jdbc, PlatformTransactionManager transactions, BookingReader reader,
            HoldProperties holdProperties, PaymentStartProperties properties, PaymentClient payments) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.reader = reader;
        this.holdProperties = holdProperties;
        this.properties = properties;
        this.payments = payments;
    }

    BookingResponse start(UUID userId, UUID bookingId, String testCard, String correlationId) {
        Started started;
        try {
            started = transaction.execute(status -> startInTransaction(userId, bookingId));
        } catch (RuntimeException e) {
            if (HoldService.isLockFailure(e)) {
                throw ApiException.seatsBusy();
            }
            throw e;
        }
        try {
            payments.createAttempt(bookingId, started.attempt(), started.totalMinor(), started.currency(), testCard,
                    correlationId);
        } catch (PaymentUnavailableException e) {
            log.warn("booking {}: payment attempt {} was not started: {}; the hold runs out by itself", bookingId,
                    started.attempt(), e.getMessage());
            throw ApiException.paymentUnavailable();
        }
        log.info("booking {}: payment attempt {} started", bookingId, started.attempt());
        return reader.findOwned(bookingId, userId).orElseThrow(ApiException::bookingNotFound);
    }

    private Started startInTransaction(UUID userId, UUID bookingId) {
        // SET LOCAL ends with this transaction. The number is milliseconds and comes from our own settings.
        jdbc.execute("SET LOCAL lock_timeout = " + holdProperties.lockTimeout().toMillis());
        List<Claimed> claimed = jdbc.query(CLAIM, (rs, row) -> new Claimed(rs.getString(1),
                rs.getObject(2, UUID.class), rs.getString(3), rs.getLong(4), rs.getInt(5), rs.getBoolean(6)),
                bookingId, userId);
        if (claimed.isEmpty()) {
            throw ApiException.bookingNotFound();
        }
        Claimed booking = claimed.get(0);
        switch (booking.status()) {
            case "CONFIRMED" -> throw ApiException.bookingAlreadyConfirmed();
            case "HELD", "PAYMENT_PENDING" -> {
                if (booking.deadlinePassed()) {
                    throw ApiException.bookingNotActive();
                }
                if ("PAYMENT_PENDING".equals(booking.status())) {
                    throw ApiException.paymentInProgress();
                }
            }
            default -> throw ApiException.bookingNotActive();
        }
        if (booking.attempts() >= properties.maxAttempts()) {
            throw ApiException.paymentAttemptsExhausted();
        }
        jdbc.queryForList(LOCK_SEATS, UUID.class, booking.eventId(), bookingId);
        record Row(int attempt, OffsetDateTime deadline) {
        }
        Row row = jdbc.queryForObject(START, (rs, n) -> new Row(rs.getInt(1), rs.getObject(2, OffsetDateTime.class)),
                properties.grace().toMillis() / 1000.0, bookingId);
        jdbc.update(EXTEND_SEATS, row.deadline(), booking.eventId(), bookingId);
        return new Started(row.attempt(), booking.totalMinor(), booking.currency());
    }
}
