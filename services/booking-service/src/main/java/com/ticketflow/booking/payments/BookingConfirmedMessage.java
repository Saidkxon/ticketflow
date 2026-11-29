package com.ticketflow.booking.payments;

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
 * The "booking confirmed" event (ADR-0006 step 4; envelope from ADR-0009, part F; schema in
 * contracts/events/booking-confirmed.v1.schema.json). It carries identifiers, the seats with their labels and the
 * amount, so Notification can write the confirmation without asking Booking: no name, email or card data.
 *
 * <p>Seat labels are text from the event layout, so the JSON is written by a JSON library, not by hand.
 */
final class BookingConfirmedMessage {

    static final String EVENT_TYPE = "BookingConfirmed";
    static final int EVENT_VERSION = 1;
    static final String PRODUCER = "booking-service";

    /** One seat of the booking, with the labels to show and the price it was sold for. */
    record Seat(UUID seatId, String section, String row, int number, String tier, long priceMinor) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private BookingConfirmedMessage() {
    }

    /**
     * @param messageId  the outbox row ID, sent as the envelope's {@code eventId}
     * @param occurredAt when Booking confirmed the booking (database time)
     */
    static String json(UUID messageId, UUID bookingId, UUID eventId, UUID userId, UUID paymentId, long totalMinor,
            String currency, Instant occurredAt, List<Seat> seats) {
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
        envelope.put("occurredAt", DateTimeFormatter.ISO_INSTANT.format(occurredAt.truncatedTo(ChronoUnit.SECONDS)));
        envelope.put("producer", PRODUCER);
        // The payment event may have a correlation ID, but the saga step is not a request of its own: none today.
        envelope.put("correlationId", null);
        envelope.put("aggregateId", bookingId.toString());
        envelope.put("data", data);
        return JSON.writeValueAsString(envelope);
    }
}
