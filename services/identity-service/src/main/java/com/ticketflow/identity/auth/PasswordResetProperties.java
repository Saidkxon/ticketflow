package com.ticketflow.identity.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the forgot-password flow (ADR-0016).
 *
 * @param tokenTtl        how long a reset link works after it is requested
 * @param requestCooldown the shortest time between two reset emails for the same address, so refreshing the
 *                        form repeatedly does not flood the account's inbox or the outbox
 * @param webBaseUrl      the web app's own address, used to build the link in the email (no trailing slash)
 */
@ConfigurationProperties("ticketflow.identity.auth.password-reset")
public record PasswordResetProperties(
        @DefaultValue("PT30M") Duration tokenTtl,
        @DefaultValue("PT60S") Duration requestCooldown,
        @DefaultValue("http://localhost:18090") String webBaseUrl) {
}
