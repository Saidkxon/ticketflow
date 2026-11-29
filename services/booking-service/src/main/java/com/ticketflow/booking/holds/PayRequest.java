package com.ticketflow.booking.holds;

/** The body of {@code POST /api/v1/bookings/{id}/pay}. The test card is for the simulated provider; it may be absent. */
public record PayRequest(String testCard) {
}
