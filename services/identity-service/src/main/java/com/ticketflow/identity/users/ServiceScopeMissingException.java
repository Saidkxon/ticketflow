package com.ticketflow.identity.users;

/** The service token is valid but does not carry the scope this endpoint needs. Becomes 403 FORBIDDEN. */
public class ServiceScopeMissingException extends RuntimeException {

    public ServiceScopeMissingException() {
        super("The service token does not carry the needed scope");
    }
}
