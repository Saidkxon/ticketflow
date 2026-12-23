package com.ticketflow.identity.auth;

/**
 * The reset token is unknown, already used, or expired (ADR-0016). One answer for all three, so a token
 * cannot be probed to learn which of those it is.
 */
public class InvalidOrExpiredResetTokenException extends RuntimeException {

    public InvalidOrExpiredResetTokenException() {
        super("Invalid or expired reset token");
    }
}
