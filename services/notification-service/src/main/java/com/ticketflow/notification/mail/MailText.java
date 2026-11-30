package com.ticketflow.notification.mail;

/**
 * One mail: the subject, the plain text and, when there is one, the same message as HTML. A mail with both is sent as
 * "multipart/alternative", so a mail program that shows no HTML still has the text.
 */
public record MailText(String subject, String body, String html) {

    /** A mail with a plain text only. */
    public MailText(String subject, String body) {
        this(subject, body, null);
    }

    public boolean hasHtml() {
        return html != null && !html.isBlank();
    }
}
