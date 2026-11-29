package com.ticketflow.booking.holds;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/**
 * The "booking cancelled" event (ADR-0006 rule R7; envelope from ADR-0009, part F; schema in
 * contracts/events/booking-cancelled.v1.schema.json). It says that a customer cancelled a booking that was confirmed:
 * the seats are free again and the money goes back. It carries identifiers, the seats with their labels and the amount,
 * so Notification can write the cancellation without asking Booking: no name, email or card data.
 *
 * <p>Seat labels are text from the event layout, so the JSON is written by a JSON library, not by hand.
 */
final class BookingCancelledMessage {

    static final String EVENT_TYPE = "BookingCancelled";
    static final int EVENT_VERSION = 1;
    static final String PRODUCER = "booking-service";

    /** One seat of the cancelled booking, with the labels to show and the price it was sold for. */
    record Seat(UUID seatId, String section, String row, int number, String tier, long priceMinor) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private BookingCancelledMessage() {
    }

    /**
     * @param messageId   the outbox row ID, sent as the envelope's {@code eventId}
     * @param cancelledAt when Booking cancelled the booking (database time)
     */
    static String json(UUID messageId, UUID bookingId, UUID eventId, UUID userId, UUID paymentId, long totalMinor,
            String currency, Instant cancelledAt, List<Seat> seats, String correlationId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("bookingId", bookingId.toString());
        data.put("eventId", eventId.toString());
        data.put("userId", userId.toString());
        data.put("paymentId", paymentId.toString());
        data.put("totalMinor", totalMinor);
        data.put("currency", currency);
        List<Map<String, Object>> seatList = new ArrayList<>();
        for (Seat seat : seats) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("seatId", seat.seatId().toString());
            entry.put("section", seat.section());
            entry.put("row", seat.row());
            entry.put("number", seat.number());
            entry.put("tier", seat.tier());
            entry.put("priceMinor", seat.priceMinor());
            seatList.add(entry);
        }
        data.put("seats", seatList);

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", messageId.toString());
        envelope.put("eventType", EVENT_TYPE);
        envelope.put("eventVersion", EVENT_VERSION);
        envelope.put("occurredAt", DateTimeFormatter.ISO_INSTANT.format(cancelledAt.truncatedTo(ChronoUnit.SECONDS)));
        envelope.put("producer", PRODUCER);
        envelope.put("correlationId", correlationId);
        envelope.put("aggregateId", bookingId.toString());
        envelope.put("data", data);
        return JSON.writeValueAsString(envelope);
    }
}
