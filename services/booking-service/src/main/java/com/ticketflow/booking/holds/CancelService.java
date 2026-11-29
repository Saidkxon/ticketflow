package com.ticketflow.booking.holds;

import com.ticketflow.booking.outbox.OutboxRepository;
import com.ticketflow.booking.payments.RefundRequestedMessage;
import com.ticketflow.booking.web.ApiException;
import java.time.Instant;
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
 * Lets a customer cancel a booking that was already paid and confirmed (ADR-0006 rule R7, FR-9). One transaction:
 * the booking goes from CONFIRMED to CANCELLED, its SOLD seats become AVAILABLE, and two messages are written to the
 * outbox: {@code BookingCancelled} (for Notification, and for anybody who must know) and {@code RefundRequested} with
 * the reason {@code booking_cancelled} (for Payment, which pays the money back). The MVP refunds in full.
 *
 * <ul>
 *   <li><b>Same lock order as everything else.</b> The booking row first, then its seats in order of seat ID.</li>
 *   <li><b>All or nothing.</b> Seats, status and both messages are one transaction. If it fails, nothing changed and
 *       the customer may try again; if it commits, the messages are in the outbox and reach the broker even if this
 *       service stops right after the commit (ADR-0003).</li>
 *   <li><b>Repeating is safe.</b> A booking that is already CANCELLED (after a confirmation) answers the same booking
 *       again and writes nothing, so a retry after a lost answer cannot ask for a second refund. Payment also refunds
 *       a payment only once, whatever arrives (test obligation 8).</li>
 *   <li><b>Only a confirmed booking.</b> A hold is given up with release (no money has moved); an expired, unpaid or
 *       paying booking cannot be cancelled this way (409 BOOKING_NOT_CONFIRMED).</li>
 *   <li><b>No money is kept by mistake.</b> A confirmed booking without a payment ID cannot be refunded, so it is not
 *       cancelled at all: the request fails with an error and the booking stays as it was.</li>
 * </ul>
 */
@Service
class CancelService {

    private static final Logger log = LoggerFactory.getLogger(CancelService.class);

    /** The customer's own booking, locked, with the facts the messages need. */
    private static final String CLAIM =
            "SELECT status, event_id, user_id, currency, total_minor, payment_id, clock_timestamp() FROM bookings "
                    + "WHERE booking_id = ? AND user_id = ? FOR UPDATE";
    private static final String LOCK_SEATS =
            "SELECT seat_id FROM event_seats WHERE event_id = ? AND booking_id = ? AND state = 'SOLD' "
                    + "ORDER BY seat_id FOR UPDATE";
    private static final String SEAT_COUNT = "SELECT count(*) FROM booking_seats WHERE booking_id = ?";
    private static final String RELEASE_SEATS =
            "UPDATE event_seats SET state = 'AVAILABLE', booking_id = NULL, held_until = NULL "
                    + "WHERE event_id = ? AND booking_id = ? AND state = 'SOLD'";
    private static final String CANCEL = "UPDATE bookings SET status = 'CANCELLED' "
            + "WHERE booking_id = ? AND status = 'CONFIRMED'";
    private static final String SEATS_OF_BOOKING =
            "SELECT bs.seat_id, s.section_name, s.row_label, s.seat_number, s.tier_name, bs.price_minor "
                    + "FROM booking_seats bs JOIN event_seats s ON s.event_id = bs.event_id AND s.seat_id = bs.seat_id "
                    + "WHERE bs.booking_id = ? ORDER BY s.section_name, s.row_label, s.seat_number";

    private record Claimed(String status, UUID eventId, UUID userId, String currency, long totalMinor, UUID paymentId,
            Instant now) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final BookingReader reader;
    private final HoldProperties properties;
    private final OutboxRepository outbox;

    CancelService(JdbcTemplate jdbc, PlatformTransactionManager transactions, BookingReader reader,
            HoldProperties properties, OutboxRepository outbox) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.reader = reader;
        this.properties = properties;
        this.outbox = outbox;
    }

    BookingResponse cancel(UUID userId, UUID bookingId, String correlationId) {
        try {
            return transaction.execute(status -> cancelInTransaction(userId, bookingId, correlationId));
        } catch (RuntimeException e) {
            if (HoldService.isLockFailure(e)) {
                throw ApiException.seatsBusy();
            }
            throw e;
        }
    }

    private BookingResponse cancelInTransaction(UUID userId, UUID bookingId, String correlationId) {
        // SET LOCAL ends with this transaction. The number is milliseconds and comes from our own settings.
        jdbc.execute("SET LOCAL lock_timeout = " + properties.lockTimeout().toMillis());
        List<Claimed> claimed = jdbc.query(CLAIM, (rs, row) -> new Claimed(rs.getString(1),
                rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4), rs.getLong(5),
                rs.getObject(6, UUID.class), rs.getObject(7, OffsetDateTime.class).toInstant()), bookingId, userId);
        if (claimed.isEmpty()) {
            throw ApiException.bookingNotFound();
        }
        Claimed booking = claimed.get(0);
        // A booking that was released as a hold is CANCELLED too, but it never had a payment: only a cancelled
        // booking that was paid counts as "cancelled before", so a retry of this request is answered like the first.
        if ("CANCELLED".equals(booking.status()) && booking.paymentId() != null) {
            return answer(bookingId, userId);
        }
        if (!"CONFIRMED".equals(booking.status())) {
            throw ApiException.bookingNotConfirmed();
        }
        if (booking.paymentId() == null) {
            // Cannot happen for a booking confirmed by this service. Cancelling would keep the customer's money.
            log.error("booking {} is CONFIRMED but has no payment ID; it cannot be refunded and is not cancelled",
                    bookingId);
            throw new IllegalStateException("confirmed booking " + bookingId + " has no payment to refund");
        }

        List<UUID> sold = jdbc.queryForList(LOCK_SEATS, UUID.class, booking.eventId(), bookingId);
        Integer expected = jdbc.queryForObject(SEAT_COUNT, Integer.class, bookingId);
        if (expected == null || expected == 0 || sold.size() != expected) {
            // A confirmed booking owns all its seats as SOLD (the confirmation sold them in one transaction).
            throw new IllegalStateException("confirmed booking " + bookingId + " owns " + sold.size() + " of "
                    + expected + " seats; not cancelled");
        }
        int released = jdbc.update(RELEASE_SEATS, booking.eventId(), bookingId);
        if (released != sold.size() || jdbc.update(CANCEL, bookingId) != 1) {
            // Cannot happen while the rows are locked; if it does, nothing must be half done.
            throw new IllegalStateException("booking " + bookingId + " changed while it was being cancelled");
        }

        List<BookingCancelledMessage.Seat> seats = jdbc.query(SEATS_OF_BOOKING,
                (rs, row) -> new BookingCancelledMessage.Seat(rs.getObject(1, UUID.class), rs.getString(2),
                        rs.getString(3), rs.getInt(4), rs.getString(5), rs.getLong(6)),
                bookingId);
        UUID cancelledId = UUID.randomUUID();
        outbox.insert(cancelledId, "Booking", bookingId, BookingCancelledMessage.EVENT_TYPE,
                BookingCancelledMessage.json(cancelledId, bookingId, booking.eventId(), booking.userId(),
                        booking.paymentId(), booking.totalMinor(), booking.currency(), booking.now(), seats,
                        correlationId));
        UUID refundId = UUID.randomUUID();
        outbox.insert(refundId, "Booking", bookingId, RefundRequestedMessage.EVENT_TYPE,
                RefundRequestedMessage.json(refundId, bookingId, booking.paymentId(),
                        RefundRequestedMessage.BOOKING_CANCELLED, booking.now()));
        log.info("booking {} cancelled by its customer; {} seats are free again and a refund of payment {} is requested",
                bookingId, released, booking.paymentId());
        return answer(bookingId, userId);
    }

    private BookingResponse answer(UUID bookingId, UUID userId) {
        return reader.findOwned(bookingId, userId).orElseThrow(ApiException::bookingNotFound);
    }
}
