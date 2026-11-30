package com.ticketflow.notification.mail;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/** Sends plain-text mail through Spring's {@link JavaMailSender} (host and port from {@code spring.mail.*}). */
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
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.from());
        message.setTo(to);
        message.setSubject(text.subject());
        message.setText(text.body());
        sender.send(message);
    }
}
