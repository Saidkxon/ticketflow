package com.ticketflow.notification.events;

/** The message can never be used (not JSON, wrong type or version, a field missing). It is parked, not retried. */
class InvalidMessageException extends RuntimeException {

    InvalidMessageException(String message) {
        super(message);
    }
}
