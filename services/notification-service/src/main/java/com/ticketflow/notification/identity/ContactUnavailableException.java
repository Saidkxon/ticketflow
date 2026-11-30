package com.ticketflow.notification.identity;

/** Identity could not give the contact right now (down, slow, no token). It may pass: the event is tried again later. */
public class ContactUnavailableException extends RuntimeException {

    public ContactUnavailableException(String message) {
        super(message);
    }
}
