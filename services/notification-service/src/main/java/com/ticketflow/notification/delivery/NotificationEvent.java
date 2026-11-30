package com.ticketflow.notification.delivery;

import java.util.List;
import java.util.UUID;

/**
 * A checked event, as the processor sees it. {@code userId} is null for the result of a refund. {@code amountMinor} is
 * the booking total for the booking events and the refunded amount for a refund; it is null for an expired hold, which
 * has no money in it. {@code reason} is set for a refund and null otherwise. {@code seats} are the seats of a confirmed
 * or cancelled booking, and empty for the other events.
 */
public record NotificationEvent(UUID eventId, EventKind kind, UUID bookingId, UUID userId, Long amountMinor,
        String currency, String reason, List<SeatLine> seats) {

    public NotificationEvent {
        seats = seats == null ? List.of() : List.copyOf(seats);
    }

    /** An event without seats. */
    public NotificationEvent(UUID eventId, EventKind kind, UUID bookingId, UUID userId, Long amountMinor,
            String currency, String reason) {
        this(eventId, kind, bookingId, userId, amountMinor, currency, reason, List.of());
    }
}
