package com.ticketflow.identity.auth;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/**
 * The "password reset requested" event (ADR-0016; envelope from ADR-0009, part F; schema in
 * contracts/events/password-reset-requested.v1.schema.json). It carries only the user's ID and the finished reset
 * link (which already has the one-time token in its query string) and when that link stops working: no email
 * address and no name, the same rule every other event follows (contracts/events/README.md). Notification asks
 * Identity for the address when it writes the mail, exactly as it does for a booking.
 */
final class PasswordResetRequestedMessage {

    static final String EVENT_TYPE = "PasswordResetRequested";
    static final int EVENT_VERSION = 1;
    static final String PRODUCER = "identity-service";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private PasswordResetRequestedMessage() {
    }

    /** @param messageId the outbox row ID, sent as the envelope's {@code eventId} */
    static String json(UUID messageId, UUID userId, String resetUrl, Instant expiresAt, Instant requestedAt,
            String correlationId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("userId", userId.toString());
        data.put("resetUrl", resetUrl);
        data.put("expiresAt", DateTimeFormatter.ISO_INSTANT.format(expiresAt.truncatedTo(ChronoUnit.SECONDS)));

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", messageId.toString());
        envelope.put("eventType", EVENT_TYPE);
        envelope.put("eventVersion", EVENT_VERSION);
        envelope.put("occurredAt", DateTimeFormatter.ISO_INSTANT.format(requestedAt.truncatedTo(ChronoUnit.SECONDS)));
        envelope.put("producer", PRODUCER);
        envelope.put("correlationId", correlationId);
        envelope.put("aggregateId", userId.toString());
        envelope.put("data", data);
        return JSON.writeValueAsString(envelope);
    }
}
