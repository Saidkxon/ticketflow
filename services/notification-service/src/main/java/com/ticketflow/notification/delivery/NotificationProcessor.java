package com.ticketflow.notification.delivery;

import com.ticketflow.notification.identity.Contact;
import com.ticketflow.notification.identity.ContactClient;
import com.ticketflow.notification.identity.ContactNotFoundException;
import com.ticketflow.notification.mail.MailText;
import com.ticketflow.notification.mail.Mailer;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Turns one event into one mail (ADR-0006; phase 4c plan, PR 26).
 *
 * <ol>
 *   <li>The owner of the booking is remembered first, in a transaction of its own, so it is kept even if the mail
 *       cannot be sent now (the result of a refund needs it).</li>
 *   <li>Then one transaction: write the delivery row (the event ID is the key, so an event already handled is
 *       recognized and nothing more happens), ask Identity for the address, write the text and send it. If anything
 *       fails the transaction is rolled back, the row is gone, and the event is tried again later; the listener decides
 *       when and when to give up.</li>
 * </ol>
 *
 * <p><b>What this guarantees.</b> An event that is delivered again, or twice at the same moment, sends one mail: the row
 * is the lock. A mail is never recorded as sent when sending failed. The one gap that cannot be closed without help from
 * the mail provider: if the service is killed after the mail server accepted the mail and before the commit, the event
 * comes back and the customer gets the same mail twice. That is chosen on purpose: a mail twice is better than none.
 *
 * <p>A database transaction is open while Identity and the mail server answer; both calls have short timeouts, and this
 * service has few events per second, so the wait is small. No email address is stored, and none is logged.
 */
@Service
public class NotificationProcessor {

    private static final Logger log = LoggerFactory.getLogger(NotificationProcessor.class);

    private final TransactionTemplate transaction;
    private final DeliveryLog deliveries;
    private final BookingOwners owners;
    private final ContactClient contacts;
    private final MailComposer composer;
    private final Mailer mailer;

    NotificationProcessor(PlatformTransactionManager transactions, DeliveryLog deliveries, BookingOwners owners,
            ContactClient contacts, MailComposer composer, Mailer mailer) {
        this.transaction = new TransactionTemplate(transactions);
        this.deliveries = deliveries;
        this.owners = owners;
        this.contacts = contacts;
        this.composer = composer;
        this.mailer = mailer;
    }

    /**
     * @return true when a mail was sent, false when the event was handled before
     * @throws UndeliverableException     the customer does not exist at Identity: parked, not retried
     * @throws RecipientUnknownException  the owner of the booking is not known yet: retried
     * @throws RuntimeException           any other failure (Identity, mail server, database): retried
     */
    public boolean process(NotificationEvent event) {
        if (event.bookingId() != null && event.userId() != null) {
            transaction.executeWithoutResult(status -> owners.remember(event.bookingId(), event.userId()));
        }
        Boolean sent = transaction.execute(status -> deliver(event));
        return Boolean.TRUE.equals(sent);
    }

    private boolean deliver(NotificationEvent event) {
        UUID userId = event.userId() != null ? event.userId() : owners.find(event.bookingId())
                .orElseThrow(() -> new RecipientUnknownException("the owner of booking " + event.bookingId()
                        + " is not known yet"));
        if (!deliveries.claim(event, userId)) {
            log.info("{} {} was handled before, no second mail", event.kind().eventType(), event.eventId());
            return false;
        }
        Contact contact;
        try {
            contact = contacts.lookup(userId);
        } catch (ContactNotFoundException e) {
            throw new UndeliverableException("user " + userId + " does not exist at Identity", e);
        }
        MailText text = composer.compose(event, contact);
        mailer.send(contact.email(), text);
        if (event.bookingId() != null) {
            log.info("{} {}: mail sent for booking {}", event.kind().eventType(), event.eventId(), event.bookingId());
        } else {
            log.info("{} {}: mail sent for user {}", event.kind().eventType(), event.eventId(), userId);
        }
        return true;
    }
}
