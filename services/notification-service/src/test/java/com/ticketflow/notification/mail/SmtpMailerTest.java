package com.ticketflow.notification.mail;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** The mail as it is built for the mail server: a text and an HTML next to each other, names in UTF-8. */
class SmtpMailerTest {

    /** Keeps the message instead of speaking SMTP. */
    private static final class CapturingSender extends JavaMailSenderImpl {
        final List<MimeMessage> sent = new ArrayList<>();

        @Override
        public void send(MimeMessage mimeMessage) {
            sent.add(mimeMessage);
        }
    }

    private final CapturingSender sender = new CapturingSender();
    private final SmtpMailer mailer = new SmtpMailer(sender, new MailProperties("TicketFlow <no-reply@ticketflow.local>"));

    private static void collect(Part part, List<Part> leaves) throws Exception {
        if (part.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) part.getContent();
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart child = multipart.getBodyPart(i);
                collect(child, leaves);
            }
        } else {
            leaves.add(part);
        }
    }

    private static String contentOf(List<Part> leaves, String mimeType) throws Exception {
        for (Part leaf : leaves) {
            if (leaf.isMimeType(mimeType)) {
                return (String) leaf.getContent();
            }
        }
        return null;
    }

    @Test
    void aMailWithHtmlIsSentWithBothParts() throws Exception {
        mailer.send("aziza@example.com", new MailText("TicketFlow: your booking is confirmed", "Hello Азиза,\nplain",
                "<html><body><p>Hello Азиза,</p></body></html>"));

        MimeMessage message = sender.sent.get(0);
        message.saveChanges();
        assertThat(message.getSubject()).isEqualTo("TicketFlow: your booking is confirmed");
        assertThat(((InternetAddress) message.getFrom()[0]).getAddress()).isEqualTo("no-reply@ticketflow.local");
        assertThat(((InternetAddress) message.getFrom()[0]).getPersonal()).isEqualTo("TicketFlow");
        assertThat(((InternetAddress) message.getAllRecipients()[0]).getAddress()).isEqualTo("aziza@example.com");
        List<Part> leaves = new ArrayList<>();
        collect(message, leaves);
        assertThat(contentOf(leaves, "text/plain")).isEqualTo("Hello Азиза,\nplain");
        assertThat(contentOf(leaves, "text/html")).contains("<p>Hello Азиза,</p>");
        assertThat(message.getContentType()).startsWith("multipart/");
    }

    @Test
    void aMailWithoutHtmlIsAPlainText() throws Exception {
        mailer.send("aziza@example.com", new MailText("Subject", "just text"));

        MimeMessage message = sender.sent.get(0);
        message.saveChanges();
        List<Part> leaves = new ArrayList<>();
        collect(message, leaves);
        assertThat(contentOf(leaves, "text/plain")).isEqualTo("just text");
        assertThat(contentOf(leaves, "text/html")).isNull();
    }
}
