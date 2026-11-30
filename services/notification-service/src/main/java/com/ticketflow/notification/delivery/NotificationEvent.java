package com.ticketflow.notification.delivery;

import java.util.UUID;

/**
 * A checked event, as the processor sees it. {@code userId} is null for the result of a refund. {@code amountMinor} is
 * the booking total for the booking events and the refunded amount for a refund; it is null for an expired hold, which
 * has no money in it. {@code reason} is set for a refund and null otherwise.
 */
public record NotificationEvent(UUID eventId, EventKind kind, UUID bookingId, UUID userId, Long amountMinor,
        String currency, String reason) {
}
