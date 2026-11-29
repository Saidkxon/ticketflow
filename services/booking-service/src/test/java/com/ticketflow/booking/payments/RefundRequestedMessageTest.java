package com.ticketflow.booking.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The shape of the RefundRequested message (contracts/events/refund-requested.v1.schema.json). */
class RefundRequestedMessageTest {

    @Test
    void theEnvelopeAndTheDataHaveTheFieldsOfTheContract() {
        UUID message = UUID.randomUUID();
        UUID booking = UUID.randomUUID();
        UUID payment = UUID.randomUUID();

        String json = RefundRequestedMessage.json(message, booking, payment, "booking_expired",
                Instant.parse("2026-11-29T10:00:00.789Z"));

        assertThat(JsonPath.<String>read(json, "$.eventId")).isEqualTo(message.toString());
        assertThat(JsonPath.<String>read(json, "$.eventType")).isEqualTo("RefundRequested");
        assertThat(JsonPath.<Integer>read(json, "$.eventVersion")).isEqualTo(1);
        assertThat(JsonPath.<String>read(json, "$.producer")).isEqualTo("booking-service");
        assertThat(JsonPath.<Object>read(json, "$.correlationId")).isNull();
        assertThat(JsonPath.<String>read(json, "$.aggregateId")).isEqualTo(booking.toString());
        assertThat(JsonPath.<String>read(json, "$.occurredAt")).isEqualTo("2026-11-29T10:00:00Z");
        assertThat(JsonPath.<String>read(json, "$.data.paymentId")).isEqualTo(payment.toString());
        assertThat(JsonPath.<String>read(json, "$.data.bookingId")).isEqualTo(booking.toString());
        assertThat(JsonPath.<String>read(json, "$.data.reason")).isEqualTo("booking_expired");
    }

    @Test
    void everyReasonOfTheContractIsAcceptedAndAnyOtherIsNot() {
        for (String reason : new String[] {"booking_expired", "seats_unavailable", "booking_cancelled"}) {
            assertThat(RefundRequestedMessage.json(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), reason,
                    Instant.now())).contains("\"reason\":\"" + reason + "\"");
        }
        assertThatThrownBy(() -> RefundRequestedMessage.json(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "because", Instant.now())).isInstanceOf(IllegalArgumentException.class);
    }
}
