package com.ticketflow.notification.delivery;

/** The event can never become a mail (for example, the customer no longer exists). It is parked, not retried. */
public class UndeliverableException extends RuntimeException {

    public UndeliverableException(String message, Throwable cause) {
        super(message, cause);
    }
}
