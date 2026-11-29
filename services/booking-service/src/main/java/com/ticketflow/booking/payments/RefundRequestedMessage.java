package com.ticketflow.booking.payments;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

/**
 * The "refund requested" event (ADR-0006, rules R4 and R7; envelope from ADR-0009, part F; schema in
 * contracts/events/refund-requested.v1.schema.json). It names the payment, the booking and a reason code. There is no
 * amount: the MVP refunds in full.
 *
 * <p>The JSON is written by hand because every value is a UUID, a timestamp or one of the fixed reason codes, never
 * text from a caller, so nothing needs escaping.
 */
public final class RefundRequestedMessage {

    public static final String EVENT_TYPE = "RefundRequested";
    public static final int EVENT_VERSION = 1;
    public static final String PRODUCER = "booking-service";

    /** The reasons of the contract. */
    public static final String BOOKING_EXPIRED = "booking_expired";
    public static final String SEATS_UNAVAILABLE = "seats_unavailable";
    public static final String BOOKING_CANCELLED = "booking_cancelled";

    private static final Set<String> REASONS = Set.of(BOOKING_EXPIRED, SEATS_UNAVAILABLE, BOOKING_CANCELLED);

    private RefundRequestedMessage() {
    }

    /**
     * @param messageId  the outbox row ID, sent as the envelope's {@code eventId}
     * @param occurredAt when Booking decided that the money goes back (database time)
     */
    public static String json(UUID messageId, UUID bookingId, UUID paymentId, String reason, Instant occurredAt) {
        if (!REASONS.contains(reason)) {
            throw new IllegalArgumentException("not a reason of RefundRequested: " + reason);
        }
        return "{\"eventId\":\"" + messageId + "\""
                + ",\"eventType\":\"" + EVENT_TYPE + "\""
                + ",\"eventVersion\":" + EVENT_VERSION
                + ",\"occurredAt\":\"" + DateTimeFormatter.ISO_INSTANT.format(occurredAt.truncatedTo(ChronoUnit.SECONDS))
                + "\""
                + ",\"producer\":\"" + PRODUCER + "\""
                + ",\"correlationId\":null"
                + ",\"aggregateId\":\"" + bookingId + "\""
                + ",\"data\":{\"paymentId\":\"" + paymentId + "\",\"bookingId\":\"" + bookingId + "\""
                + ",\"reason\":\"" + reason + "\"}}";
    }
}
