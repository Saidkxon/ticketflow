package com.ticketflow.booking.payments;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one synchronous call Booking makes to Payment (ADR-0002): create a payment attempt. The idempotency key is
 * {@code <bookingId>:<attempt>} (ADR-0009), so repeating the call never charges twice. The answer of Payment is not
 * the result of the payment: that arrives later as an event.
 */
@Component
public class PaymentClient {

    static final String SCOPE = "payment.attempt.create";
    static final String AUDIENCE = "payment-service";

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http;
    private final PaymentStartProperties properties;
    private final ServiceTokenClient tokens;
    private final String endpoint;

    PaymentClient(PaymentStartProperties properties, ServiceTokenClient tokens) {
        this.properties = properties;
        this.tokens = tokens;
        this.http = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        String base = properties.paymentUri();
        this.endpoint = (base.endsWith("/") ? base.substring(0, base.length() - 1) : base)
                + "/internal/v1/payment-attempts";
    }

    /**
     * Creates the attempt. Returns when Payment has accepted it (202).
     *
     * @param testCard the test card of the simulated provider, or null when the customer gave none
     * @throws PaymentUnavailableException when Payment could not be reached or did not accept the attempt
     */
    public void createAttempt(UUID bookingId, int attempt, long amountMinor, String currency, String testCard,
            String correlationId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("bookingId", bookingId.toString());
        body.put("amountMinor", amountMinor);
        body.put("currency", currency);
        if (testCard != null) {
            body.put("testCard", testCard);
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(properties.requestTimeout())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + tokens.tokenFor(AUDIENCE, SCOPE))
                .header("Idempotency-Key", bookingId + ":" + attempt)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (correlationId != null) {
            request.header("X-Correlation-ID", correlationId);
        }
        try {
            HttpResponse<Void> response = http.send(request.build(), HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() == 401) {
                tokens.forget();
            }
            if (response.statusCode() != 202) {
                throw new PaymentUnavailableException("Payment answered " + response.statusCode());
            }
        } catch (IOException e) {
            throw new PaymentUnavailableException("Payment is not reachable (" + e.getClass().getSimpleName() + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PaymentUnavailableException("interrupted while waiting for Payment");
        }
    }
}
