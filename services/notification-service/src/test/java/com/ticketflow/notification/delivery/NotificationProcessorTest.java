package com.ticketflow.notification.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketflow.notification.AbstractIntegrationTest;
import com.ticketflow.notification.IdentityStandIn;
import com.ticketflow.notification.RecordingMailer;
import com.ticketflow.notification.identity.ContactClient;
import com.ticketflow.notification.identity.ContactUnavailableException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * One event becomes one mail (ADR-0006; PR 26), against a real PostgreSQL: the right text goes to the right address, an
 * event handled twice (also at the same moment) sends one mail, a failure leaves no trace so the retry works, and the
 * result of a refund finds its customer through the booking.
 */
class NotificationProcessorTest extends AbstractIntegrationTest {

    @Autowired
    private NotificationProcessor processor;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ContactClient contacts;

    @BeforeEach
    @AfterEach
    void clean() {
        IdentityStandIn.reset();
        RecordingMailer.reset();
        contacts.forget();
    }

    private static NotificationEvent confirmed(UUID booking, UUID user) {
        return new NotificationEvent(UUID.randomUUID(), EventKind.BOOKING_CONFIRMED, booking, user, 15_000L, "UZS", null);
    }

    private static NotificationEvent refund(UUID booking) {
        return new NotificationEvent(UUID.randomUUID(), EventKind.REFUND_SUCCEEDED, booking, null, 15_000L, "UZS",
                "booking_cancelled");
    }

    private int deliveryRows(UUID eventId) {
        return jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE event_id = ?", Integer.class, eventId);
    }

    @Test
    void aConfirmedBookingSendsOneMailToTheCustomerAndNothingPersonalIsStored() {
        String email = "aziza-" + UUID.randomUUID() + "@example.com";
        UUID user = IdentityStandIn.user(email, "Aziza");
        NotificationEvent event = confirmed(UUID.randomUUID(), user);

        assertThat(processor.process(event)).isTrue();

        assertThat(RecordingMailer.sent()).hasSize(1);
        RecordingMailer.Sent mail = RecordingMailer.sent().get(0);
        assertThat(mail.to()).isEqualTo(email);
        assertThat(mail.text().subject()).isEqualTo("TicketFlow: your booking is confirmed");
        assertThat(mail.text().body()).contains("Hello Aziza,").contains(event.bookingId().toString())
                .contains("150.00 UZS");
        assertThat(deliveryRows(event.eventId())).isEqualTo(1);
        // Identity was asked with a service token, once for the token and once for the contact.
        assertThat(IdentityStandIn.tokenRequests()).hasSize(1);
        assertThat(IdentityStandIn.contactRequests()).hasSize(1);
        assertThat(IdentityStandIn.contactRequests().get(0).authorization())
                .isEqualTo("Bearer " + IdentityStandIn.TOKEN);
        assertThat(IdentityStandIn.contactRequests().get(0).path()).contains(user.toString());
        // No email address and no name in Notification's own database.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deliveries d WHERE d::text LIKE ?", Integer.class,
                "%" + email + "%")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking_owners o WHERE o::text LIKE ?", Integer.class,
                "%Aziza%")).isZero();
    }

    @Test
    void theSameEventAgainSendsNoSecondMailAndDoesNotAskIdentityAgain() {
        UUID user = IdentityStandIn.user("repeat-" + UUID.randomUUID() + "@example.com", "Repeat");
        NotificationEvent event = confirmed(UUID.randomUUID(), user);

        assertThat(processor.process(event)).isTrue();
        assertThat(processor.process(event)).isFalse();

        assertThat(RecordingMailer.sent()).hasSize(1);
        assertThat(IdentityStandIn.contactRequests()).hasSize(1);
        assertThat(deliveryRows(event.eventId())).isEqualTo(1);
    }

    @Test
    void twoDeliveriesAtTheSameMomentSendOneMail() throws Exception {
        for (int round = 0; round < 10; round++) {
            RecordingMailer.reset();
            UUID user = IdentityStandIn.user("race-" + UUID.randomUUID() + "@example.com", "Race");
            NotificationEvent event = confirmed(UUID.randomUUID(), user);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch go = new CountDownLatch(1);
                List<Future<Boolean>> answers = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    answers.add(pool.submit(() -> {
                        ready.countDown();
                        go.await();
                        return processor.process(event);
                    }));
                }
                ready.await();
                go.countDown();
                int sent = 0;
                for (Future<Boolean> answer : answers) {
                    if (answer.get(30, TimeUnit.SECONDS)) {
                        sent++;
                    }
                }
                assertThat(sent).isEqualTo(1);
            } finally {
                pool.shutdownNow();
            }
            assertThat(RecordingMailer.sent()).hasSize(1);
            assertThat(deliveryRows(event.eventId())).isEqualTo(1);
        }
    }

    @Test
    void whenIdentityCannotAnswerNothingIsRecordedAndTheRetryWorks() {
        UUID user = IdentityStandIn.user("retry-" + UUID.randomUUID() + "@example.com", "Retry");
        NotificationEvent event = confirmed(UUID.randomUUID(), user);
        IdentityStandIn.answerContactsWith(503);

        assertThatThrownBy(() -> processor.process(event)).isInstanceOf(ContactUnavailableException.class);

        assertThat(RecordingMailer.sent()).isEmpty();
        assertThat(deliveryRows(event.eventId())).isZero();

        IdentityStandIn.answerContactsWith(0);
        assertThat(processor.process(event)).isTrue();
        assertThat(RecordingMailer.sent()).hasSize(1);
        assertThat(deliveryRows(event.eventId())).isEqualTo(1);
    }

    @Test
    void aRefusedTokenRequestIsAFailureThatMayPassAndTheTokenIsAskedForAgain() {
        UUID user = IdentityStandIn.user("token-" + UUID.randomUUID() + "@example.com", "Token");
        NotificationEvent event = confirmed(UUID.randomUUID(), user);
        IdentityStandIn.answerTokensWith(500);

        assertThatThrownBy(() -> processor.process(event)).isInstanceOf(ContactUnavailableException.class);

        IdentityStandIn.answerTokensWith(200);
        assertThat(processor.process(event)).isTrue();
        assertThat(IdentityStandIn.tokenRequests()).hasSize(2);
    }

    @Test
    void whenTheMailServerIsDownThereIsNoRowAndTheRetrySendsExactlyOneMail() {
        UUID user = IdentityStandIn.user("smtp-" + UUID.randomUUID() + "@example.com", "Smtp");
        NotificationEvent event = confirmed(UUID.randomUUID(), user);
        RecordingMailer.failNext(1);

        assertThatThrownBy(() -> processor.process(event)).isInstanceOf(IllegalStateException.class);
        assertThat(RecordingMailer.sent()).isEmpty();
        assertThat(deliveryRows(event.eventId())).isZero();

        assertThat(processor.process(event)).isTrue();
        assertThat(RecordingMailer.sent()).hasSize(1);
        assertThat(deliveryRows(event.eventId())).isEqualTo(1);
    }

    @Test
    void aCustomerThatIdentityDoesNotKnowIsUndeliverableAndLeavesNoRow() {
        NotificationEvent event = confirmed(UUID.randomUUID(), UUID.randomUUID());

        assertThatThrownBy(() -> processor.process(event)).isInstanceOf(UndeliverableException.class);

        assertThat(RecordingMailer.sent()).isEmpty();
        assertThat(deliveryRows(event.eventId())).isZero();
    }

    @Test
    void theResultOfARefundFindsItsCustomerThroughTheBooking() {
        String email = "refund-" + UUID.randomUUID() + "@example.com";
        UUID user = IdentityStandIn.user(email, "Refund");
        UUID booking = UUID.randomUUID();
        processor.process(new NotificationEvent(UUID.randomUUID(), EventKind.BOOKING_CANCELLED, booking, user, 15_000L,
                "UZS", null));

        assertThat(processor.process(refund(booking))).isTrue();

        assertThat(RecordingMailer.sent()).hasSize(2);
        RecordingMailer.Sent second = RecordingMailer.sent().get(1);
        assertThat(second.to()).isEqualTo(email);
        assertThat(second.text().subject()).isEqualTo("TicketFlow: your money is on its way back");
        assertThat(second.text().body()).contains("150.00 UZS");
    }

    @Test
    void aRefundForABookingNobodyKnowsYetWaitsAndWorksOnceTheBookingIsKnown() {
        String email = "late-" + UUID.randomUUID() + "@example.com";
        UUID user = IdentityStandIn.user(email, "Late");
        UUID booking = UUID.randomUUID();
        NotificationEvent refund = refund(booking);

        assertThatThrownBy(() -> processor.process(refund)).isInstanceOf(RecipientUnknownException.class);
        assertThat(deliveryRows(refund.eventId())).isZero();
        assertThat(RecordingMailer.sent()).isEmpty();

        processor.process(new NotificationEvent(UUID.randomUUID(), EventKind.BOOKING_EXPIRED, booking, user, null, null,
                null));

        assertThat(processor.process(refund)).isTrue();
        assertThat(RecordingMailer.sent()).hasSize(2);
    }

    @Test
    void aPasswordResetSendsAMailWithTheLinkAndRecordsNoBookingOwnership() {
        String email = "reset-" + UUID.randomUUID() + "@example.com";
        UUID user = IdentityStandIn.user(email, "Resetter");
        String resetUrl = "http://localhost:18090/reset-password?token=abc123";
        NotificationEvent event = NotificationEvent.passwordResetRequested(UUID.randomUUID(), user, resetUrl);

        assertThat(processor.process(event)).isTrue();

        assertThat(RecordingMailer.sent()).hasSize(1);
        RecordingMailer.Sent mail = RecordingMailer.sent().get(0);
        assertThat(mail.to()).isEqualTo(email);
        assertThat(mail.text().subject()).isEqualTo("TicketFlow: reset your password");
        assertThat(mail.text().body()).contains("Hello Resetter,").contains(resetUrl)
                .doesNotContain("Booking reference");
        assertThat(deliveryRows(event.eventId())).isEqualTo(1);
        // No booking in this event, so nothing is written to booking_owners for this user.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking_owners WHERE user_id = ?", Integer.class, user))
                .isZero();
    }

    @Test
    void theOwnerIsRememberedEvenWhenTheMailCouldNotBeSent() {
        UUID user = IdentityStandIn.user("owner-" + UUID.randomUUID() + "@example.com", "Owner");
        UUID booking = UUID.randomUUID();
        IdentityStandIn.answerContactsWith(503);

        assertThatThrownBy(() -> processor.process(new NotificationEvent(UUID.randomUUID(), EventKind.BOOKING_CANCELLED,
                booking, user, 15_000L, "UZS", null))).isInstanceOf(ContactUnavailableException.class);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking_owners WHERE booking_id = ? AND user_id = ?",
                Integer.class, booking, user)).isEqualTo(1);
    }
}
