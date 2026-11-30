package com.ticketflow.notification.delivery;

/** One seat of a booking as the mail lists it: where it is, its tier and the price it was sold for. */
public record SeatLine(String section, String row, int number, String tier, Long priceMinor) {
}
