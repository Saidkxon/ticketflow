package com.ticketflow.notification.delivery;

import java.util.Arrays;
import java.util.Optional;

/**
 * The events that Notification turns into mail (ADR-0006; contracts/events/README.md). Each has its own queue, named
 * "consumer.routing key", with a retry queue and a dead-letter queue next to it (ADR-0003 rule 4).
 */
public enum EventKind {
    BOOKING_CONFIRMED("BookingConfirmed", "booking.booking-confirmed"),
    BOOKING_CANCELLED("BookingCancelled", "booking.booking-cancelled"),
    BOOKING_EXPIRED("BookingExpired", "booking.booking-expired"),
    REFUND_SUCCEEDED("RefundSucceeded", "payment.refund-succeeded"),
    PASSWORD_RESET_REQUESTED("PasswordResetRequested", "identity.password-reset-requested");

    private final String eventType;
    private final String routingKey;

    EventKind(String eventType, String routingKey) {
        this.eventType = eventType;
        this.routingKey = routingKey;
    }

    public String eventType() {
        return eventType;
    }

    public String routingKey() {
        return routingKey;
    }

    public String queue() {
        return "notification." + routingKey;
    }

    public String retryQueue() {
        return queue() + ".retry";
    }

    public String deadLetterQueue() {
        return queue() + ".dlq";
    }

    /** The event names the customer (every event except the result of a refund, which names only the booking). */
    public boolean carriesUser() {
        return this != REFUND_SUCCEEDED;
    }

    /** The event is about a booking (every event except a password-reset request, which is not; ADR-0016). */
    public boolean carriesBooking() {
        return this != PASSWORD_RESET_REQUESTED;
    }

    public static Optional<EventKind> forQueue(String queue) {
        return Arrays.stream(values()).filter(kind -> kind.queue().equals(queue)).findFirst();
    }
}
