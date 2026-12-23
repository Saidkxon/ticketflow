package com.ticketflow.notification.delivery;

import com.ticketflow.notification.identity.Contact;
import com.ticketflow.notification.mail.MailText;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Writes the mail for an event, as a plain text and as HTML with the same content (PR 27). Everything comes from the
 * event and the customer's name; nothing is looked up or stored. The event's own name and date are not in the events,
 * so the mail names the seats and the booking reference instead. The customer's name is the only text from outside, and
 * it is escaped in the HTML. The subjects are fixed texts, so no customer input reaches a mail header.
 */
@Component
class MailComposer {

    /** The most seats listed one by one; a bigger booking ends with "and N more seats". */
    static final int MAX_SEATS_LISTED = 20;

    /** What a mail says, before it is turned into text and HTML. */
    private record Content(String subject, String title, List<String> paragraphs, String seatsHeading,
            String closing) {
    }

    MailText compose(NotificationEvent event, Contact contact) {
        Content content = contentOf(event);
        String greeting = contact.displayName().isBlank() ? "Hello," : "Hello " + contact.displayName() + ",";
        return new MailText(content.subject(), plain(content, event, greeting), html(content, event, greeting));
    }

    private static Content contentOf(NotificationEvent event) {
        String money = money(event);
        return switch (event.kind()) {
            case BOOKING_CONFIRMED -> new Content("TicketFlow: your booking is confirmed", "Your booking is confirmed",
                    List.of("Your booking is confirmed and paid (" + money + ")."), "Your seats",
                    "Show this reference at the entrance.");
            case BOOKING_CANCELLED -> new Content("TicketFlow: your booking is cancelled", "Your booking is cancelled",
                    List.of("Your booking is cancelled and the seats are free again. We are paying back " + money
                            + ". You will get another message when the money is sent."), "Cancelled seats", null);
            case BOOKING_EXPIRED -> new Content("TicketFlow: your seats were released", "Your seats were released",
                    List.of("The time to pay for your booking ran out, so the seats were released. "
                            + "If you paid in the last moment, the money is paid back to you."), null, null);
            case REFUND_SUCCEEDED -> new Content("TicketFlow: your money is on its way back",
                    "Your money is on its way back", List.of(refundText(event.reason(), money)), null, null);
            case PASSWORD_RESET_REQUESTED -> new Content("TicketFlow: reset your password", "Reset your password",
                    List.of("We received a request to reset the password for your TicketFlow account.",
                            "Use the link below within 30 minutes to choose a new password. "
                                    + "If you did not ask for this, you can ignore this mail: your password stays the same."),
                    null, null);
        };
    }

    /** What the refund was for, in words the customer understands (the reasons are in refund-succeeded.v1). */
    private static String refundText(String reason, String money) {
        String sent = "We have sent " + money + " back to your card";
        if (reason == null) {
            return sent + ".";
        }
        return switch (reason) {
            case "booking_cancelled" -> sent + ", for the booking you cancelled.";
            case "booking_expired" -> sent + ". Your booking was not completed in time, so the payment was not used.";
            case "seats_unavailable" -> sent + ". Your payment came too late and the seats could not be kept for you.";
            default -> sent + ".";
        };
    }

    private static String plain(Content content, NotificationEvent event, String greeting) {
        StringBuilder text = new StringBuilder(greeting).append("\n\n");
        content.paragraphs().forEach(paragraph -> text.append(paragraph).append("\n\n"));
        List<String> seats = seatLines(event);
        if (content.seatsHeading() != null && !seats.isEmpty()) {
            text.append(content.seatsHeading()).append(":\n");
            seats.forEach(seat -> text.append("  - ").append(seat).append('\n'));
            text.append('\n');
        }
        if (event.resetUrl() != null) {
            text.append(event.resetUrl()).append("\n\n");
        }
        if (event.bookingId() != null) {
            text.append("Booking reference: ").append(event.bookingId()).append('\n');
        }
        if (content.closing() != null) {
            text.append(content.closing()).append('\n');
        }
        return text.append("\nTicketFlow\n").toString();
    }

    private static String html(Content content, NotificationEvent event, String greeting) {
        StringBuilder page = new StringBuilder(2048);
        page.append("<!doctype html>\n<html lang=\"en\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
                .append("<title>").append(escape(content.title())).append("</title></head>\n")
                .append("<body style=\"margin:0;padding:0;background:#f4f5f7;color:#1f2933;")
                .append("font-family:-apple-system,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;\">\n")
                .append("<div style=\"max-width:560px;margin:0 auto;padding:24px 16px;\">\n")
                .append("<div style=\"background:#ffffff;border-radius:8px;padding:24px;\">\n")
                .append("<h1 style=\"font-size:20px;line-height:1.3;margin:0 0 16px;\">")
                .append(escape(content.title())).append("</h1>\n")
                .append("<p style=\"margin:0 0 12px;font-size:16px;line-height:1.5;\">").append(escape(greeting))
                .append("</p>\n");
        for (String paragraph : content.paragraphs()) {
            page.append("<p style=\"margin:0 0 12px;font-size:16px;line-height:1.5;\">").append(escape(paragraph))
                    .append("</p>\n");
        }
        List<String> seats = seatLines(event);
        if (content.seatsHeading() != null && !seats.isEmpty()) {
            page.append("<p style=\"margin:16px 0 4px;font-size:14px;font-weight:600;\">")
                    .append(escape(content.seatsHeading())).append("</p>\n")
                    .append("<ul style=\"margin:0 0 12px;padding-left:20px;font-size:15px;line-height:1.6;\">\n");
            seats.forEach(seat -> page.append("<li>").append(escape(seat)).append("</li>\n"));
            page.append("</ul>\n");
        }
        if (event.resetUrl() != null) {
            page.append("<p style=\"margin:0 0 20px;\"><a href=\"").append(escape(event.resetUrl()))
                    .append("\" style=\"display:inline-block;background:#1f2933;color:#ffffff;")
                    .append("text-decoration:none;font-size:15px;padding:10px 20px;border-radius:4px;\">")
                    .append("Reset your password</a></p>\n")
                    .append("<p style=\"margin:0 0 12px;font-size:13px;color:#52606d;word-break:break-all;\">")
                    .append(escape(event.resetUrl())).append("</p>\n");
        }
        if (event.bookingId() != null) {
            page.append("<p style=\"margin:16px 0 4px;font-size:14px;font-weight:600;\">Booking reference</p>\n")
                    .append("<p style=\"margin:0 0 12px;font-size:15px;font-family:Consolas,Menlo,monospace;")
                    .append("background:#f4f5f7;padding:8px 12px;border-radius:4px;word-break:break-all;\">")
                    .append(event.bookingId()).append("</p>\n");
        }
        if (content.closing() != null) {
            page.append("<p style=\"margin:0 0 12px;font-size:15px;line-height:1.5;\">")
                    .append(escape(content.closing())).append("</p>\n");
        }
        return page.append("<p style=\"margin:16px 0 0;font-size:14px;color:#52606d;\">TicketFlow</p>\n")
                .append("</div>\n</div>\n</body></html>\n").toString();
    }

    /** One line for each seat, the first {@link #MAX_SEATS_LISTED}, then a line that says how many are left out. */
    static List<String> seatLines(NotificationEvent event) {
        List<String> lines = new ArrayList<>();
        List<SeatLine> seats = event.seats();
        for (int i = 0; i < seats.size() && i < MAX_SEATS_LISTED; i++) {
            SeatLine seat = seats.get(i);
            StringBuilder line = new StringBuilder("Section ").append(seat.section()).append(", row ")
                    .append(seat.row()).append(", seat ").append(seat.number());
            if (seat.tier() != null && !seat.tier().isBlank()) {
                line.append(" (").append(seat.tier()).append(')');
            }
            if (seat.priceMinor() != null && event.currency() != null) {
                line.append(", ").append(money(seat.priceMinor(), event.currency()));
            }
            lines.add(line.toString());
        }
        if (seats.size() > MAX_SEATS_LISTED) {
            lines.add("and " + (seats.size() - MAX_SEATS_LISTED) + " more seats");
        }
        return lines;
    }

    /** Makes text safe to put between HTML tags and in attribute values. */
    static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /** The amount with the digits of its currency (UZS and USD have two; an unknown currency code is shown as it is). */
    static String money(NotificationEvent event) {
        if (event.amountMinor() == null || event.currency() == null) {
            return "no money";
        }
        return money(event.amountMinor(), event.currency());
    }

    static String money(long minor, String currencyCode) {
        int digits = 2;
        try {
            digits = Math.max(Currency.getInstance(currencyCode).getDefaultFractionDigits(), 0);
        } catch (IllegalArgumentException e) {
            // Not an ISO code: keep two digits.
        }
        return BigDecimal.valueOf(minor, digits).toPlainString() + " " + currencyCode;
    }
}
