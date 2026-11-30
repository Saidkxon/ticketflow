package com.ticketflow.notification.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.UUID;

/**
 * The part of the messages that Notification reads (contracts/events/booking-confirmed.v1.schema.json,
 * booking-cancelled.v1.schema.json, booking-expired.v1.schema.json, refund-succeeded.v1.schema.json). Unknown fields are
 * ignored on purpose (ADR-0009, part F): the seats and other details are for the templates of the next PR.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record EventEnvelope(UUID eventId, String eventType, Integer eventVersion, String correlationId, Data data) {

    /** The booking events carry {@code totalMinor}; the refund carries {@code amountMinor}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Data(UUID bookingId, UUID userId, Long totalMinor, Long amountMinor, String currency, String reason) {
    }
}
