package com.ticketflow.identity.users;

/** An internal endpoint was called without a valid service token. Becomes 401 UNAUTHENTICATED, a plain answer. */
public class ServiceTokenRequiredException extends RuntimeException {

    public ServiceTokenRequiredException() {
        super("A service token is required");
    }
}
