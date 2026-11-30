package com.ticketflow.notification.delivery;

/**
 * The event names only a booking (the result of a refund) and the owner of that booking is not known yet, because the
 * booking's own events have not been handled. They are on other queues, so this may pass: the event is retried.
 */
public class RecipientUnknownException extends RuntimeException {

    public RecipientUnknownException(String message) {
        super(message);
    }
}
