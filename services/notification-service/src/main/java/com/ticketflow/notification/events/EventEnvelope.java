package com.ticketflow.notification.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.UUID;

/**
 * The part of the messages that Notification reads (contracts/events/booking-confirmed.v1.schema.json,
 * booking-cancelled.v1.schema.json, booking-expired.v1.schema.json, refund-succeeded.v1.schema.json,
 * password-reset-requested.v1.schema.json). Unknown fields are ignored on purpose (ADR-0009, part F). The seats are
 * read for the mail; everything else in the events is not needed.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record EventEnvelope(UUID eventId, String eventType, Integer eventVersion, String correlationId, Data data) {

    /**
     * The booking events carry {@code totalMinor}; the refund carries {@code amountMinor}. {@code bookingId} is absent
     * for {@code PasswordResetRequested}, which carries {@code resetUrl} and {@code expiresAt} instead.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Data(UUID bookingId, UUID userId, Long totalMinor, Long amountMinor, String currency, String reason,
            List<Seat> seats, String resetUrl) {
    }

    /** A seat of a confirmed or cancelled booking. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Seat(String section, String row, Integer number, String tier, Long priceMinor) {
    }
}
