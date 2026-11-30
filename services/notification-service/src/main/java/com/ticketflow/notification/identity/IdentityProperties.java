package com.ticketflow.notification.identity;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How Notification asks Identity for a customer's email address (ADR-0004 part D, ADR-0006).
 *
 * @param identityUri    where Identity answers (inside the container network): service tokens and contacts
 * @param clientId       the name Notification uses when it asks Identity for a token
 * @param clientSecret   the secret of that name; empty means no token and so no mail can be written
 * @param connectTimeout how long to wait for a connection to Identity
 * @param requestTimeout how long to wait for an answer from Identity
 */
@ConfigurationProperties("ticketflow.notification.identity")
public record IdentityProperties(
        @DefaultValue("http://localhost:18082") String identityUri,
        @DefaultValue("notification-service") String clientId,
        @DefaultValue("") String clientSecret,
        @DefaultValue("3s") Duration connectTimeout,
        @DefaultValue("5s") Duration requestTimeout) {
}
