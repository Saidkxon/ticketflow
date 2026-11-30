package com.ticketflow.identity.users;

import java.util.UUID;

/**
 * What another service may learn about a user to write to them (contracts/identity.internal.openapi.yaml, schema
 * Contact): the email address and the name to greet. Nothing else about the account, never the password hash.
 */
public record ContactResponse(UUID userId, String email, String displayName) {

    public static ContactResponse from(User user) {
        return new ContactResponse(user.getId(), user.getEmail(), user.getDisplayName());
    }
}
