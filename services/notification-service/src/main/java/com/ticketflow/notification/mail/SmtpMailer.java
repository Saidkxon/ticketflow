package com.ticketflow.notification.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * Sends mail through Spring's {@link JavaMailSender} (host and port from {@code spring.mail.*}): the plain text, and the
 * HTML next to it when the mail has one. Names and subjects are encoded as UTF-8.
 */
@Component
@EnableConfigurationProperties(MailProperties.class)
class SmtpMailer implements Mailer {

    private final JavaMailSender sender;
    private final MailProperties properties;

    SmtpMailer(JavaMailSender sender, MailProperties properties) {
        this.sender = sender;
        this.properties = properties;
    }

    @Override
    public void send(String to, MailText text) {
        sender.send(build(to, text));
    }

    private MimeMessage build(String to, MailText text) {
        MimeMessage message = sender.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(properties.from());
            helper.setTo(to);
            helper.setSubject(text.subject());
            if (text.hasHtml()) {
                helper.setText(text.body(), text.html());
            } else {
                helper.setText(text.body());
            }
        } catch (MessagingException e) {
            // The text of the exception may contain the address: keep only the kind of failure.
            throw new MailPreparationException("the mail could not be prepared (" + e.getClass().getSimpleName() + ")");
        }
        return message;
    }
}
