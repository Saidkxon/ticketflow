package com.ticketflow.identity.auth;

/** Body of POST /api/v1/auth/password-reset-confirm. */
public record PasswordResetConfirmRequest(String token, String newPassword) {

    /** The token and the password must never end up in a log line or an error message. */
    @Override
    public String toString() {
        return "PasswordResetConfirmRequest[token=<hidden>, newPassword=<hidden>]";
    }
}
