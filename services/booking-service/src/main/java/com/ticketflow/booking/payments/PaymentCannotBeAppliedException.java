package com.ticketflow.booking.payments;

/**
 * A payment succeeded but Booking cannot do anything sensible with it: the booking is HELD (no payment is running for it)
 * or the amount differs from the booking's. Neither can happen while the services work as designed. Nothing was changed.
 * The event is retried and then parked in the dead-letter queue, where it waits for a person (see deploy/README.md)
 * instead of being lost or being recorded as handled.
 */
class PaymentCannotBeAppliedException extends RuntimeException {

    PaymentCannotBeAppliedException(String message) {
        super(message);
    }
}
