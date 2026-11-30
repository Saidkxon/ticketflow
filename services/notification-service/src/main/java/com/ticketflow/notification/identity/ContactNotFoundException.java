package com.ticketflow.notification.identity;

/** Identity says there is no such user. That does not pass by waiting: the event is parked for a person to look at. */
public class ContactNotFoundException extends RuntimeException {

    public ContactNotFoundException(String message) {
        super(message);
    }
}
