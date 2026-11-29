package com.ticketflow.booking.payments;

/** Payment (or Identity, which gives the token for it) did not take the request. The message never holds addresses. */
public class PaymentUnavailableException extends RuntimeException {

    public PaymentUnavailableException(String message) {
        super(message);
    }
}
