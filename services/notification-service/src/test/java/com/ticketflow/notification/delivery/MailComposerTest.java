package com.ticketflow.notification.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketflow.notification.identity.Contact;
import com.ticketflow.notification.mail.MailText;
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
}
