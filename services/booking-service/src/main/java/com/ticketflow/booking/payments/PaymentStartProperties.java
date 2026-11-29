package com.ticketflow.booking.payments;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How Booking starts a payment (ADR-0006 rules R5 and R6, ADR-0002, ADR-0004 part D).
 *
 * @param identityUri    where Booking asks for service tokens (inside the container network)
 * @param paymentUri     where Booking creates payment attempts (inside the container network)
 * @param clientId       the name Booking uses when it asks Identity for a token
 * @param clientSecret   the secret of that name; empty means Booking cannot get tokens and a payment cannot start
 * @param grace          the hold lasts at least this long from the moment the customer pays (R6), so a payment that
 *                       is already running is not cut off by the end of the hold
 * @param maxAttempts    how many times a customer may start a payment for one booking (1 to 99)
 * @param connectTimeout how long to wait for a connection to Identity or Payment
 * @param requestTimeout how long to wait for an answer from Identity or Payment
 */
@ConfigurationProperties("ticketflow.booking.payments")
public record PaymentStartProperties(
        @DefaultValue("http://localhost:18082") String identityUri,
        @DefaultValue("http://localhost:18084") String paymentUri,
        @DefaultValue("booking-service") String clientId,
        @DefaultValue("") String clientSecret,
        @DefaultValue("2m") Duration grace,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("3s") Duration connectTimeout,
        @DefaultValue("5s") Duration requestTimeout) {

    public PaymentStartProperties {
        if (grace.isZero() || grace.isNegative()) {
            throw new IllegalArgumentException("ticketflow.booking.payments.grace must be positive");
        }
        if (maxAttempts < 1 || maxAttempts > 99) {
            throw new IllegalArgumentException("ticketflow.booking.payments.max-attempts must be between 1 and 99");
        }
    }
}
