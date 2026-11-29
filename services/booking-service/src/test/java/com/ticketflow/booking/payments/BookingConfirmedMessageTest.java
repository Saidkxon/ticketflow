package com.ticketflow.booking.payments;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The shape of the BookingConfirmed message (contracts/events/booking-confirmed.v1.schema.json). */
class BookingConfirmedMessageTest {

    @Test
    void theEnvelopeAndTheDataHaveTheFieldsOfTheContract() {
        UUID message = UUID.randomUUID();
        UUID booking = UUID.randomUUID();
        UUID seat = UUID.randomUUID();

        String json = BookingConfirmedMessage.json(message, booking, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), 10_000, "UZS", Instant.parse("2026-11-29T10:00:00.789Z"),
                List.of(new BookingConfirmedMessage.Seat(seat, "Hall", "A", 7, "Standard", 10_000)));

        assertThat(JsonPath.<String>read(json, "$.eventId")).isEqualTo(message.toString());
        assertThat(JsonPath.<String>read(json, "$.eventType")).isEqualTo("BookingConfirmed");
        assertThat(JsonPath.<Integer>read(json, "$.eventVersion")).isEqualTo(1);
        assertThat(JsonPath.<String>read(json, "$.producer")).isEqualTo("booking-service");
        assertThat(JsonPath.<Object>read(json, "$.correlationId")).isNull();
        assertThat(JsonPath.<String>read(json, "$.aggregateId")).isEqualTo(booking.toString());
        assertThat(JsonPath.<String>read(json, "$.occurredAt")).isEqualTo("2026-11-29T10:00:00Z");
        assertThat(JsonPath.<String>read(json, "$.data.bookingId")).isEqualTo(booking.toString());
        assertThat(JsonPath.<String>read(json, "$.data.seats[0].seatId")).isEqualTo(seat.toString());
        assertThat(JsonPath.<Integer>read(json, "$.data.seats[0].number")).isEqualTo(7);
    }

    @Test
    void seatLabelsWithQuotesAndBackslashesStayValidJson() {
        String json = BookingConfirmedMessage.json(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), 5_000, "UZS", Instant.now(),
                List.of(new BookingConfirmedMessage.Seat(UUID.randomUUID(), "VIP \"Gold\" \\ hall", "A\nB", 1,
                        "Tier</script>", 5_000)));

        assertThat(JsonPath.<String>read(json, "$.data.seats[0].section")).isEqualTo("VIP \"Gold\" \\ hall");
        assertThat(JsonPath.<String>read(json, "$.data.seats[0].row")).isEqualTo("A\nB");
        assertThat(JsonPath.<String>read(json, "$.data.seats[0].tier")).isEqualTo("Tier</script>");
    }
}
