package com.ticketflow.notification.delivery;

import com.ticketflow.notification.identity.Contact;
import com.ticketflow.notification.mail.MailText;
import java.math.BigDecimal;
import java.util.Currency;
import org.springframework.stereotype.Component;

/**
 * Writes the mail for an event. These are short plain texts, enough to show the whole path from an event to a mailbox;
 * the real templates (seats, event name, layout, languages) replace them in the next PR (phase 4c plan, PR 27).
 * Nothing here is looked up or stored: the text comes from the event and the customer's name.
 */
@Component
class MailComposer {

    MailText compose(NotificationEvent event, Contact contact) {
        String greeting = contact.displayName().isBlank() ? "Hello," : "Hello " + contact.displayName() + ",";
        String booking = "Booking reference: " + event.bookingId();
        return switch (event.kind()) {
            case BOOKING_CONFIRMED -> new MailText("TicketFlow: your booking is confirmed",
                    greeting + "\n\nYour booking is confirmed and paid (" + money(event) + ").\n" + booking
                            + "\nShow this reference at the entrance.\n\nTicketFlow\n");
            case BOOKING_CANCELLED -> new MailText("TicketFlow: your booking is cancelled",
                    greeting + "\n\nYour booking is cancelled and the seats are free again. We are paying back "
                            + money(event) + ". You will get another message when the money is sent.\n" + booking
                            + "\n\nTicketFlow\n");
            case BOOKING_EXPIRED -> new MailText("TicketFlow: your seats were released",
                    greeting + "\n\nThe time to pay for your booking ran out, so the seats were released. "
                            + "If you paid in the last moment, the money is paid back to you.\n" + booking
                            + "\n\nTicketFlow\n");
            case REFUND_SUCCEEDED -> new MailText("TicketFlow: your money is on its way back",
                    greeting + "\n\nWe have sent " + money(event) + " back to your card.\n" + booking
                            + "\n\nTicketFlow\n");
        };
    }

    /** The amount with the digits of its currency (UZS and USD have two; an unknown currency code is shown as it is). */
    static String money(NotificationEvent event) {
        if (event.amountMinor() == null || event.currency() == null) {
            return "no money";
        }
        int digits = 2;
        try {
            digits = Math.max(Currency.getInstance(event.currency()).getDefaultFractionDigits(), 0);
        } catch (IllegalArgumentException e) {
            // Not an ISO code: keep two digits.
        }
        BigDecimal amount = BigDecimal.valueOf(event.amountMinor(), digits);
        return amount.toPlainString() + " " + event.currency();
    }
}
