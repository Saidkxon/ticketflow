package com.ticketflow.notification.identity;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks Identity for the contact of a user (GET /internal/v1/users/{id}/contact, contracts/identity.internal.openapi.yaml).
 * First it gets a short-lived service token with its own secret (POST /internal/v1/service-tokens, audience
 * {@value #AUDIENCE}, scope {@value #SCOPE}) and reuses it until shortly before it expires (ADR-0004, part D).
 *
 * <p>The secret is only sent to Identity and never appears in a log or an exception message. The email address is never
 * logged either. Failures are told apart: Identity says "no such user" ({@link ContactNotFoundException}, will not pass)
 * or it cannot answer now ({@link ContactUnavailableException}, may pass).
 */
@Component
@EnableConfigurationProperties(IdentityProperties.class)
public class ContactClient {

    static final String AUDIENCE = "identity-service";
    static final String SCOPE = "user.contact.read";

    /** A token is replaced this long before it expires, so it never runs out on its way to Identity. */
    static final Duration RENEW_BEFORE_EXPIRY = Duration.ofSeconds(30);

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http;
    private final IdentityProperties properties;
    private final String base;

    private String token;
    private Instant renewAt = Instant.EPOCH;

    ContactClient(IdentityProperties properties) {
        this.properties = properties;
        this.http = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        String uri = properties.identityUri();
        this.base = uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri;
    }

    public Contact lookup(UUID userId) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/internal/v1/users/" + userId + "/contact"))
                .timeout(properties.requestTimeout())
                .header("Authorization", "Bearer " + serviceToken())
                .header("Accept", "application/json")
                .GET().build();
        HttpResponse<String> response = send(request);
        int status = response.statusCode();
        if (status == 200) {
            JsonNode answer = json.readTree(response.body());
            String email = answer.path("email").asString("");
            if (email.isBlank()) {
                throw new ContactUnavailableException("Identity gave a contact without an address");
            }
            return new Contact(email, answer.path("displayName").asString(""));
        }
        if (status == 404) {
            throw new ContactNotFoundException("Identity has no user " + userId);
        }
        if (status == 401 || status == 403) {
            // The token may have been refused because Identity changed its keys: ask for a new one next time.
            forget();
        }
        throw new ContactUnavailableException("Identity answered " + status + " to the contact request");
    }

    private synchronized String serviceToken() {
        if (token != null && Instant.now().isBefore(renewAt)) {
            return token;
        }
        if (properties.clientSecret().isBlank()) {
            throw new ContactUnavailableException("Notification has no service secret to ask Identity for a token");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("clientId", properties.clientId());
        body.put("clientSecret", properties.clientSecret());
        body.put("audience", AUDIENCE);
        body.put("scopes", List.of(SCOPE));
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/internal/v1/service-tokens"))
                .timeout(properties.requestTimeout())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        HttpResponse<String> response = send(request);
        if (response.statusCode() != 200) {
            throw new ContactUnavailableException("Identity answered " + response.statusCode() + " to the token request");
        }
        JsonNode answer = json.readTree(response.body());
        String accessToken = answer.path("accessToken").asString("");
        long seconds = answer.path("expiresIn").asLong(0);
        if (accessToken.isBlank() || seconds <= 0) {
            throw new ContactUnavailableException("Identity gave an unusable token answer");
        }
        token = accessToken;
        renewAt = Instant.now().plusSeconds(seconds).minus(RENEW_BEFORE_EXPIRY);
        return token;
    }

    /** Forget the token, for example after Identity refused it. */
    public synchronized void forget() {
        token = null;
        renewAt = Instant.EPOCH;
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            // Only the kind of failure is kept: the text of the exception may name internal addresses.
            throw new ContactUnavailableException("Identity is not reachable (" + e.getClass().getSimpleName() + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ContactUnavailableException("interrupted while waiting for Identity");
        }
    }
}
