package com.ticketflow.booking.payments;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gets short-lived service tokens from Identity (ADR-0004, part D) and reuses one until shortly before it expires.
 * The secret is only sent to Identity; it is never logged and never part of an exception message.
 */
@Component
public class ServiceTokenClient {

    /** A token is replaced this long before it expires, so it never runs out on its way to Payment. */
    static final Duration RENEW_BEFORE_EXPIRY = Duration.ofSeconds(30);

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http;
    private final PaymentStartProperties properties;
    private final String endpoint;

    private String token;
    private Instant renewAt = Instant.EPOCH;

    ServiceTokenClient(PaymentStartProperties properties) {
        this.properties = properties;
        this.http = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        this.endpoint = trimmed(properties.identityUri()) + "/internal/v1/service-tokens";
    }

    /** A token for the Payment service with the given scope. Throws {@link PaymentUnavailableException}. */
    public synchronized String tokenFor(String audience, String scope) {
        if (token != null && Instant.now().isBefore(renewAt)) {
            return token;
        }
        if (properties.clientSecret().isBlank()) {
            throw new PaymentUnavailableException("Booking has no service secret to ask Identity for a token");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("clientId", properties.clientId());
        body.put("clientSecret", properties.clientSecret());
        body.put("audience", audience);
        body.put("scopes", List.of(scope));
        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(properties.requestTimeout())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new PaymentUnavailableException("Identity answered " + response.statusCode() + " to the token request");
            }
            JsonNode answer = json.readTree(response.body());
            String accessToken = answer.path("accessToken").asString("");
            long seconds = answer.path("expiresIn").asLong(0);
            if (accessToken.isBlank() || seconds <= 0) {
                throw new PaymentUnavailableException("Identity gave an unusable token answer");
            }
            token = accessToken;
            renewAt = Instant.now().plusSeconds(seconds).minus(RENEW_BEFORE_EXPIRY);
            return token;
        } catch (IOException e) {
            // Only the kind of failure is kept: the text of the exception may name internal addresses.
            throw new PaymentUnavailableException("Identity is not reachable (" + e.getClass().getSimpleName() + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PaymentUnavailableException("interrupted while waiting for Identity");
        }
    }

    /** Forget the token, for example after Payment refused it. */
    public synchronized void forget() {
        token = null;
        renewAt = Instant.EPOCH;
    }

    private static String trimmed(String uri) {
        return uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri;
    }
}
