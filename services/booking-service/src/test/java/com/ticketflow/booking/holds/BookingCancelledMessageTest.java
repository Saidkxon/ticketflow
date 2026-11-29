package com.ticketflow.booking.holds;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The shape of the BookingCancelled message (contracts/events/booking-cancelled.v1.schema.json). */
class BookingCancelledMessageTest {

    @Test
    void theEnvelopeAndTheDataHaveTheFieldsOfTheContract() {
        UUID message = UUID.randomUUID();
        UUID booking = UUID.randomUUID();
        UUID payment = UUID.randomUUID();
        UUID seat = UUID.randomUUID();
        String correlation = UUID.randomUUID().toString();

        String json = BookingCancelledMessage.json(message, booking, UUID.randomUUID(), UUID.randomUUID(), payment,
                10_000, "UZS", Instant.parse("2026-11-29T10:00:00.789Z"),
                List.of(new BookingCancelledMessage.Seat(seat, "Hall", "A", 7, "Standard", 10_000)), correlation);

        assertThat(JsonPath.<String>read(json, "$.eventId")).isEqualTo(message.toString());
        assertThat(JsonPath.<String>read(json, "$.eventType")).isEqualTo("BookingCancelled");
        assertThat(JsonPath.<Integer>read(json, "$.eventVersion")).isEqualTo(1);
        assertThat(JsonPath.<String>read(json, "$.producer")).isEqualTo("booking-service");
        assertThat(JsonPath.<String>read(json, "$.correlationId")).isEqualTo(correlation);
        assertThat(JsonPath.<String>read(json, "$.aggregateId")).isEqualTo(booking.toString());
        assertThat(JsonPath.<String>read(json, "$.occurredAt")).isEqualTo("2026-11-29T10:00:00Z");
        assertThat(JsonPath.<String>read(json, "$.data.bookingId")).isEqualTo(booking.toString());
        assertThat(JsonPath.<String>read(json, "$.data.paymentId")).isEqualTo(payment.toString());
        assertThat(JsonPath.<Integer>read(json, "$.data.totalMinor")).isEqualTo(10_000);
        assertThat(JsonPath.<String>read(json, "$.data.seats[0].seatId")).isEqualTo(seat.toString());
        assertThat(JsonPath.<Integer>read(json, "$.data.seats[0].number")).isEqualTo(7);
    }

    @Test
    void aMissingCorrelationIdIsWrittenAsNullAndSeatLabelsStayValidJson() {
        String json = BookingCancelledMessage.json(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), 5_000, "UZS", Instant.now(),
                List.of(new BookingCancelledMessage.Seat(UUID.randomUUID(), "VIP \"Gold\" \\ hall", "A\nB", 1,
                        "Tier</script>", 5_000)),
                null);

        assertThat(JsonPath.<Object>read(json, "$.correlationId")).isNull();
        assertThat(JsonPath.<String>read(json, "$.data.seats[0].section")).isEqualTo("VIP \"Gold\" \\ hall");
        assertThat(JsonPath.<String>read(json, "$.data.seats[0].row")).isEqualTo("A\nB");
    }
}
