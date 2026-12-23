package com.ticketflow.notification.delivery;

import java.util.List;
import java.util.UUID;

/**
 * A checked event, as the processor sees it. {@code userId} is null for the result of a refund. {@code bookingId} is
 * null only for a password-reset request (ADR-0016), which is not about a booking. {@code amountMinor} is the booking
 * total for the booking events and the refunded amount for a refund; it is null for an expired hold and for a
 * password-reset request, neither of which has money in it. {@code reason} is set for a refund and null otherwise.
 * {@code seats} are the seats of a confirmed or cancelled booking, and empty for the other events. {@code resetUrl} is
 * set only for a password-reset request: the finished link to the web app's reset-password page.
 */
public record NotificationEvent(UUID eventId, EventKind kind, UUID bookingId, UUID userId, Long amountMinor,
        String currency, String reason, List<SeatLine> seats, String resetUrl) {

    public NotificationEvent {
        seats = seats == null ? List.of() : List.copyOf(seats);
    }

    /** An event without seats or a reset link. */
    public NotificationEvent(UUID eventId, EventKind kind, UUID bookingId, UUID userId, Long amountMinor,
            String currency, String reason) {
        this(eventId, kind, bookingId, userId, amountMinor, currency, reason, List.of(), null);
    }

    /** A booking event with seats but no reset link (every event kind except a password-reset request). */
    public NotificationEvent(UUID eventId, EventKind kind, UUID bookingId, UUID userId, Long amountMinor,
            String currency, String reason, List<SeatLine> seats) {
        this(eventId, kind, bookingId, userId, amountMinor, currency, reason, seats, null);
    }

    /** A password-reset request: no booking, no money, no seats, just who it is for and the link to send. */
    public static NotificationEvent passwordResetRequested(UUID eventId, UUID userId, String resetUrl) {
        return new NotificationEvent(eventId, EventKind.PASSWORD_RESET_REQUESTED, null, userId, null, null, null,
                List.of(), resetUrl);
    }
}
