package com.ticketflow.notification.mail;

/**
 * Sends one mail. The real one speaks SMTP; tests put a recording one in its place. A failure is an exception, so the
 * caller does not record the mail as sent (see {@code NotificationProcessor}).
 */
public interface Mailer {

    void send(String to, MailText text);
}
