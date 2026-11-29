package com.ticketflow.booking.payments;

/**
 * A payment succeeded but the booking cannot be confirmed (it is no longer waiting for the payment, a seat is gone, or
 * the amount differs). Nothing was changed. The event is retried and then parked in the dead-letter queue, where it
 * waits instead of being lost; the refund for such a payment is built in the next pull request (ADR-0006, R4).
 */
class PaymentCannotBeAppliedException extends RuntimeException {

    PaymentCannotBeAppliedException(String message) {
        super(message);
    }
}
