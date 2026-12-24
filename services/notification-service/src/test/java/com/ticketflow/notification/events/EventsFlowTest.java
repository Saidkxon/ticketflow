package com.ticketflow.notification.events;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketflow.notification.AbstractIntegrationTest;
import com.ticketflow.notification.IdentityStandIn;
import com.ticketflow.notification.RecordingMailer;
import com.ticketflow.notification.identity.ContactClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The whole path through the broker (ADR-0003): an event is published to the exchange, Notification's queue receives it,
 * and a mail is written. Messages that cannot work are parked; a failure that passes is retried; a message delivered twice
 * sends one mail.
 */
class EventsFlowTest extends AbstractIntegrationTest {

    private static final List<String> DEAD_LETTER_QUEUES = List.of("notification.booking.booking-confirmed.dlq",
            "notification.booking.booking-cancelled.dlq", "notification.booking.booking-expired.dlq",
            "notification.payment.refund-succeeded.dlq", "notification.identity.password-reset-requested.dlq");

    @Autowired
    private RabbitTemplate rabbit;

    @Autowired
    private AmqpAdmin admin;

    @Autowired
    private ContactClient contacts;

    @BeforeEach
    @AfterEach
    void clean() {
        IdentityStandIn.reset();
        RecordingMailer.reset();
        contacts.forget();
        DEAD_LETTER_QUEUES.forEach(admin::purgeQueue);
    }

    private static boolean eventually(int seconds, BooleanSupplier condition) {
        long end = System.nanoTime() + seconds * 1_000_000_000L;
        while (System.nanoTime() < end) {
            if (condition.getAsBoolean()) {
                return true;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return condition.getAsBoolean();
    }

    private void publish(String routingKey, String json) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        rabbit.send("ticketflow.events", routingKey, new Message(json.getBytes(StandardCharsets.UTF_8), properties));
    }

    private static String bookingEvent(String type, UUID messageId, UUID booking, UUID user) {
        return "{\"eventId\":\"" + messageId + "\",\"eventType\":\"" + type + "\",\"eventVersion\":1,"
                + "\"occurredAt\":\"2026-11-30T10:00:00Z\",\"producer\":\"booking-service\",\"correlationId\":null,"
                + "\"aggregateId\":\"" + booking + "\",\"data\":{\"bookingId\":\"" + booking + "\",\"eventId\":\""
                + UUID.randomUUID() + "\",\"userId\":\"" + user + "\",\"paymentId\":\"" + UUID.randomUUID()
                + "\",\"totalMinor\":15000,\"currency\":\"UZS\",\"seats\":[]}}";
    }

    private static String passwordResetEvent(UUID messageId, UUID user, String resetUrl) {
        return "{\"eventId\":\"" + messageId + "\",\"eventType\":\"PasswordResetRequested\",\"eventVersion\":1,"
                + "\"occurredAt\":\"2026-11-30T10:00:00Z\",\"producer\":\"identity-service\",\"correlationId\":null,"
                + "\"aggregateId\":\"" + user + "\",\"data\":{\"userId\":\"" + user + "\",\"resetUrl\":\"" + resetUrl
                + "\",\"expiresAt\":\"2026-11-30T10:30:00Z\"}}";
    }

    private static String refundEvent(UUID messageId, UUID booking) {
        return "{\"eventId\":\"" + messageId + "\",\"eventType\":\"RefundSucceeded\",\"eventVersion\":1,"
                + "\"occurredAt\":\"2026-11-30T10:00:00Z\",\"producer\":\"payment-service\",\"correlationId\":null,"
                + "\"aggregateId\":\"" + UUID.randomUUID() + "\",\"data\":{\"paymentId\":\"" + UUID.randomUUID()
                + "\",\"bookingId\":\"" + booking + "\",\"attemptNumber\":1,\"amountMinor\":15000,\"currency\":\"UZS\","
                + "\"reason\":\"booking_cancelled\"}}";
    }

    private static boolean mailTo(String email) {
        return RecordingMailer.sent().stream().anyMatch(sent -> sent.to().equals(email));
    }

    private static long mailsTo(String email) {
        return RecordingMailer.sent().stream().filter(sent -> sent.to().equals(email)).count();
    }

    @Test
    void aBookingConfirmedEventBecomesAMailThroughTheBroker() {
        String email = "flow-" + UUID.randomUUID() + "@example.com";
        UUID user = IdentityStandIn.user(email, "Flow");

        publish("booking.booking-confirmed", bookingEvent("BookingConfirmed", UUID.randomUUID(), UUID.randomUUID(), user));

        assertThat(eventually(30, () -> mailTo(email))).isTrue();
    }

    @Test
    void aMessageDeliveredTwiceSendsOneMail() {
        String firstEmail = "twice-" + UUID.randomUUID() + "@example.com";
        String secondEmail = "after-" + UUID.randomUUID() + "@example.com";
        UUID first = IdentityStandIn.user(firstEmail, "Twice");
        UUID second = IdentityStandIn.user(secondEmail, "After");
        String message = bookingEvent("BookingConfirmed", UUID.randomUUID(), UUID.randomUUID(), first);

        publish("booking.booking-confirmed", message);
        publish("booking.booking-confirmed", message);
        // One queue, one consumer, in order: when this mail is there, both copies above have been handled.
        publish("booking.booking-confirmed", bookingEvent("BookingConfirmed", UUID.randomUUID(), UUID.randomUUID(), second));

        assertThat(eventually(30, () -> mailTo(secondEmail))).isTrue();
        assertThat(mailsTo(firstEmail)).isEqualTo(1);
    }

    @Test
    void aMessageThatCanNeverWorkIsParkedAtOnce() {
        publish("booking.booking-confirmed", "this is not json");

        assertThat(eventually(30, () -> deadLetters("notification.booking.booking-confirmed.dlq") == 1)).isTrue();
        assertThat(RecordingMailer.sent()).isEmpty();
    }

    @Test
    void aMessageWithoutACustomerIsParkedAtOnce() {
        publish("booking.booking-expired", "{\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"BookingExpired\","
                + "\"eventVersion\":1,\"correlationId\":null,\"data\":{\"bookingId\":\"" + UUID.randomUUID() + "\"}}");

        assertThat(eventually(30, () -> deadLetters("notification.booking.booking-expired.dlq") == 1)).isTrue();
    }

    @Test
    void aCustomerThatDoesNotExistParksTheMessageWithoutRetrying() {
        publish("booking.booking-confirmed",
                bookingEvent("BookingConfirmed", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));

        assertThat(eventually(30, () -> deadLetters("notification.booking.booking-confirmed.dlq") == 1)).isTrue();
        assertThat(IdentityStandIn.contactRequests()).hasSize(1);
    }

    @Test
    void whenIdentityIsDownTheEventWaitsInTheRetryQueueAndTheMailComesWhenItIsBack() {
        String email = "down-" + UUID.randomUUID() + "@example.com";
        UUID user = IdentityStandIn.user(email, "Down");
        IdentityStandIn.answerContactsWith(503);

        publish("booking.booking-confirmed", bookingEvent("BookingConfirmed", UUID.randomUUID(), UUID.randomUUID(), user));

        assertThat(eventually(30, () -> !IdentityStandIn.contactRequests().isEmpty())).isTrue();
        assertThat(RecordingMailer.sent()).isEmpty();
        IdentityStandIn.answerContactsWith(0);
        assertThat(eventually(30, () -> mailTo(email))).isTrue();
        assertThat(mailsTo(email)).isEqualTo(1);
    }

    @Test
    void aRefundResultThatArrivesBeforeItsBookingEventStillReachesTheCustomer() {
        String email = "order-" + UUID.randomUUID() + "@example.com";
        UUID user = IdentityStandIn.user(email, "Order");
        UUID booking = UUID.randomUUID();

        // The result of the refund first: the owner is not known, so it waits and is tried again.
        publish("payment.refund-succeeded", refundEvent(UUID.randomUUID(), booking));
        assertThat(eventually(10, () -> deadLetters("notification.payment.refund-succeeded.dlq") == 0)).isTrue();
        publish("booking.booking-cancelled", bookingEvent("BookingCancelled", UUID.randomUUID(), booking, user));

        assertThat(eventually(30, () -> mailsTo(email) == 2)).isTrue();
    }

    @Test
    void aPasswordResetRequestedEventBecomesAMailThroughTheBrokerWithNoBooking() {
        String email = "reset-flow-" + UUID.randomUUID() + "@example.com";
        UUID user = IdentityStandIn.user(email, "Reset");
        String resetUrl = "http://localhost:18090/reset-password?token=flow-token";

        publish("identity.password-reset-requested", passwordResetEvent(UUID.randomUUID(), user, resetUrl));

        assertThat(eventually(30, () -> mailTo(email))).isTrue();
        RecordingMailer.Sent mail = RecordingMailer.sent().stream().filter(sent -> sent.to().equals(email)).findFirst()
                .orElseThrow();
        assertThat(mail.text().subject()).isEqualTo("TicketFlow: reset your password");
        assertThat(mail.text().body()).contains(resetUrl).doesNotContain("Booking reference");
    }

    @Test
    void aPasswordResetRequestedEventWithoutALinkIsParkedAtOnce() {
        publish("identity.password-reset-requested", "{\"eventId\":\"" + UUID.randomUUID()
                + "\",\"eventType\":\"PasswordResetRequested\",\"eventVersion\":1,\"correlationId\":null,"
                + "\"data\":{\"userId\":\"" + UUID.randomUUID() + "\"}}");

        assertThat(eventually(30, () -> deadLetters("notification.identity.password-reset-requested.dlq") == 1))
                .isTrue();
        assertThat(RecordingMailer.sent()).isEmpty();
    }

    private long deadLetters(String queue) {
        QueueInformation info = admin.getQueueInfo(queue);
        return info == null ? 0 : info.getMessageCount();
    }

    @Test
    void theSeatsOfTheEventAreInTheMail() {
        String email = "seats-" + UUID.randomUUID() + "@example.com";
        UUID user = IdentityStandIn.user(email, "Seats");
        UUID booking = UUID.randomUUID();
        String seat = "{\"seatId\":\"" + UUID.randomUUID()
                + "\",\"section\":\"Balcony\",\"row\":\"C\",\"number\":7,\"tier\":\"Premium\",\"priceMinor\":8000}";
        String message = bookingEvent("BookingConfirmed", UUID.randomUUID(), booking, user).replace("\"seats\":[]",
                "\"seats\":[" + seat + "]");

        publish("booking.booking-confirmed", message);

        assertThat(eventually(30, () -> mailTo(email))).isTrue();
        RecordingMailer.Sent mail = RecordingMailer.sent().stream().filter(sent -> sent.to().equals(email)).findFirst()
                .orElseThrow();
        assertThat(mail.text().body()).contains("Section Balcony, row C, seat 7 (Premium), 80.00 UZS");
        assertThat(mail.text().html()).contains("<li>Section Balcony, row C, seat 7 (Premium), 80.00 UZS</li>");
    }
}
