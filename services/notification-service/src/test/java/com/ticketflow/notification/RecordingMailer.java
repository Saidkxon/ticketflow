package com.ticketflow.notification;

import com.ticketflow.notification.mail.MailText;
import com.ticketflow.notification.mail.Mailer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Takes the place of the SMTP mailer in tests: keeps every mail, and can be told to fail. The real SMTP path is
 * checked by the smoke test against the mail catcher.
 */
public final class RecordingMailer implements Mailer {

    /** One mail that was "sent". */
    public record Sent(String to, MailText text) {
    }

    private static final List<Sent> SENT = new CopyOnWriteArrayList<>();
    private static final AtomicInteger FAILURES = new AtomicInteger(0);

    public static void reset() {
        SENT.clear();
        FAILURES.set(0);
    }

    /** The next {@code count} mails fail, as if the mail server were down. */
    public static void failNext(int count) {
        FAILURES.set(count);
    }

    public static List<Sent> sent() {
        return List.copyOf(SENT);
    }

    @Override
    public void send(String to, MailText text) {
        if (FAILURES.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new IllegalStateException("the mail server is down (test)");
        }
        SENT.add(new Sent(to, text));
    }
}
