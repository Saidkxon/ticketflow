package com.ticketflow.notification.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketflow.notification.identity.Contact;
import com.ticketflow.notification.mail.MailText;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The plain texts of the mails (PR 26; the templates of PR 27 replace them). */
class MailComposerTest {

    private final MailComposer composer = new MailComposer();

    private static NotificationEvent event(EventKind kind, Long amount, String currency) {
        return new NotificationEvent(UUID.randomUUID(), kind, UUID.randomUUID(), kind.carriesUser() ? UUID.randomUUID() : null,
                amount, currency, kind == EventKind.REFUND_SUCCEEDED ? "booking_cancelled" : null);
    }

    @Test
    void everyKindHasItsOwnSubjectAndNamesTheBookingAndTheCustomer() {
        for (EventKind kind : EventKind.values()) {
            NotificationEvent event = event(kind, 15_000L, "UZS");

            MailText text = composer.compose(event, new Contact("a@example.com", "Aziza"));

            assertThat(text.subject()).startsWith("TicketFlow:");
            assertThat(text.body()).startsWith("Hello Aziza,");
            assertThat(text.body()).contains(event.bookingId().toString());
        }
        assertThat(composer.compose(event(EventKind.BOOKING_CONFIRMED, 1L, "UZS"), new Contact("a@example.com", "A"))
                .subject()).isNotEqualTo(composer.compose(event(EventKind.BOOKING_CANCELLED, 1L, "UZS"),
                new Contact("a@example.com", "A")).subject());
    }

    @Test
    void aCustomerWithoutANameIsGreetedWithoutOne() {
        MailText text = composer.compose(event(EventKind.BOOKING_EXPIRED, null, null), new Contact("a@example.com", ""));

        assertThat(text.body()).startsWith("Hello,");
    }

    @Test
    void theAmountHasTheDigitsOfItsCurrency() {
        assertThat(MailComposer.money(event(EventKind.BOOKING_CONFIRMED, 15_000L, "UZS"))).isEqualTo("150.00 UZS");
        assertThat(MailComposer.money(event(EventKind.BOOKING_CONFIRMED, 1_500L, "JPY"))).isEqualTo("1500 JPY");
        assertThat(MailComposer.money(event(EventKind.BOOKING_CONFIRMED, 250L, "NOPE"))).isEqualTo("2.50 NOPE");
        assertThat(MailComposer.money(event(EventKind.BOOKING_EXPIRED, null, null))).isEqualTo("no money");
    }

    private static NotificationEvent confirmedWithSeats(int seats) {
        List<SeatLine> lines = new ArrayList<>();
        for (int i = 1; i <= seats; i++) {
            lines.add(new SeatLine("A", "3", i, "Standard", 5_000L));
        }
        return new NotificationEvent(UUID.randomUUID(), EventKind.BOOKING_CONFIRMED, UUID.randomUUID(), UUID.randomUUID(),
                5_000L * seats, "UZS", null, lines);
    }

    @Test
    void aConfirmationListsTheSeatsInTheTextAndInTheHtml() {
        NotificationEvent event = confirmedWithSeats(2);

        MailText text = composer.compose(event, new Contact("a@example.com", "Aziza"));

        assertThat(text.body()).contains("Your seats:").contains("  - Section A, row 3, seat 1 (Standard), 50.00 UZS")
                .contains("  - Section A, row 3, seat 2 (Standard), 50.00 UZS")
                .contains("Booking reference: " + event.bookingId()).contains("Show this reference at the entrance.");
        assertThat(text.hasHtml()).isTrue();
        assertThat(text.html()).startsWith("<!doctype html>").contains("<meta charset=\"utf-8\">")
                .contains("<li>Section A, row 3, seat 1 (Standard), 50.00 UZS</li>")
                .contains("<li>Section A, row 3, seat 2 (Standard), 50.00 UZS</li>").contains(event.bookingId().toString())
                .contains("Your booking is confirmed").contains("</html>");
    }

    @Test
    void theNameOfTheCustomerCannotInjectHtml() {
        MailText text = composer.compose(confirmedWithSeats(1),
                new Contact("a@example.com", "<script>alert(1)</script> & \"Bob\""));

        assertThat(text.html()).doesNotContain("<script>").contains("&lt;script&gt;alert(1)&lt;/script&gt; &amp; &quot;Bob&quot;");
        assertThat(text.body()).contains("Hello <script>alert(1)</script> & \"Bob\",");
    }

    @Test
    void aBigBookingListsTwentySeatsAndSaysHowManyAreLeft() {
        MailText text = composer.compose(confirmedWithSeats(23), new Contact("a@example.com", "Aziza"));

        assertThat(text.body()).contains("seat 20 (Standard)").doesNotContain("seat 21 (Standard)")
                .contains("and 3 more seats");
        assertThat(text.html()).contains("<li>and 3 more seats</li>");
    }

    @Test
    void aBookingWithoutSeatsStillGetsItsConfirmation() {
        MailText text = composer.compose(event(EventKind.BOOKING_CONFIRMED, 15_000L, "UZS"),
                new Contact("a@example.com", "Aziza"));

        assertThat(text.body()).doesNotContain("Your seats:").contains("Booking reference:");
        assertThat(text.html()).doesNotContain("<ul");
    }

    @Test
    void aCancellationListsTheCancelledSeats() {
        NotificationEvent confirmed = confirmedWithSeats(1);
        NotificationEvent event = new NotificationEvent(UUID.randomUUID(), EventKind.BOOKING_CANCELLED,
                confirmed.bookingId(), confirmed.userId(), 5_000L, "UZS", null, confirmed.seats());

        MailText text = composer.compose(event, new Contact("a@example.com", "Aziza"));

        assertThat(text.body()).contains("Cancelled seats:").contains("Section A, row 3, seat 1")
                .contains("We are paying back 50.00 UZS");
    }

    @Test
    void aRefundSaysWhatItWasFor() {
        String[] reasons = {"booking_cancelled", "booking_expired", "seats_unavailable", null};
        String[] words = {"for the booking you cancelled", "not completed in time", "came too late", "back to your card."};
        for (int i = 0; i < reasons.length; i++) {
            NotificationEvent event = new NotificationEvent(UUID.randomUUID(), EventKind.REFUND_SUCCEEDED,
                    UUID.randomUUID(), null, 15_000L, "UZS", reasons[i]);

            MailText text = composer.compose(event, new Contact("a@example.com", "Aziza"));

            assertThat(text.body()).contains("We have sent 150.00 UZS back to your card").contains(words[i]);
            assertThat(text.subject()).isEqualTo("TicketFlow: your money is on its way back");
        }
    }

    @Test
    void aPasswordResetHasTheLinkAndNoBookingReference() {
        String resetUrl = "http://localhost:18090/reset-password?token=abc123";
        NotificationEvent event = NotificationEvent.passwordResetRequested(UUID.randomUUID(), UUID.randomUUID(),
                resetUrl);

        MailText text = composer.compose(event, new Contact("a@example.com", "Aziza"));

        assertThat(text.subject()).isEqualTo("TicketFlow: reset your password");
        assertThat(text.body()).startsWith("Hello Aziza,").contains(resetUrl).doesNotContain("Booking reference");
        assertThat(text.html()).contains("Reset your password</a>").contains(MailComposer.escape(resetUrl))
                .doesNotContain("Booking reference");
    }

    @Test
    void theHtmlEscapesTheFiveSpecialCharacters() {
        assertThat(MailComposer.escape("<a href=\"x\">Tom & 'Jerry'</a>"))
                .isEqualTo("&lt;a href=&quot;x&quot;&gt;Tom &amp; &#39;Jerry&#39;&lt;/a&gt;");
    }
}
