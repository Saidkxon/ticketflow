package com.ticketflow.notification.identity;

/** Where and how to write to a customer: the address and the name to greet. Personal data: never logged, never stored. */
public record Contact(String email, String displayName) {

    @Override
    public String toString() {
        return "Contact[hidden]";
    }
}
