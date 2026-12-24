package com.ticketflow.identity.auth;

/** Body of POST /api/v1/auth/password-reset-request. */
public record PasswordResetRequestRequest(String email) {
}
