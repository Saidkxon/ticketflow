package com.ticketflow.notification.events;

import com.ticketflow.notification.delivery.EventKind;
import com.ticketflow.notification.delivery.NotificationEvent;
import com.ticketflow.notification.delivery.NotificationProcessor;
import com.ticketflow.notification.delivery.SeatLine;
import com.ticketflow.notification.delivery.UndeliverableException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Receives the events that become mail (ADR-0006): {@code BookingConfirmed}, {@code BookingCancelled},
 * {@code BookingExpired} from Booking, {@code RefundSucceeded} from Payment, and {@code PasswordResetRequested} from
 * Identity (ADR-0016), each from its own queue, and hands them to {@link NotificationProcessor}.
 *
 * <p>The message is acknowledged only after the handling is committed (ADR-0003 rule 3). A failure that may pass (Identity
 * or the mail server is down, the database is busy) rejects the message into the retry queue, which sends it back after a
 * delay; after {@code maxAttempts} tries, or at once for a message that can never work, it is copied to the dead-letter
 * queue and acknowledged, so it cannot block the queue or disappear (rule 4). Dead-letter queue depth is the alert
 * (ADR-0008). A message delivered again is harmless: one event sends one mail.
 */
@Component
public class NotificationListener {

    static final int EVENT_VERSION = 1;
    static final String MDC_KEY = "correlationId";

    private static final Logger log = LoggerFactory.getLogger(NotificationListener.class);

    private final JsonMapper json = JsonMapper.builder().build();
    private final NotificationProcessor processor;
    private final RabbitTemplate rabbit;
    private final EventsProperties properties;

    NotificationListener(NotificationProcessor processor, RabbitTemplate rabbit, EventsProperties properties) {
        this.processor = processor;
        this.rabbit = rabbit;
        this.properties = properties;
    }

    @RabbitListener(queues = {"notification.booking.booking-confirmed", "notification.booking.booking-cancelled",
            "notification.booking.booking-expired", "notification.payment.refund-succeeded",
            "notification.identity.password-reset-requested"})
    public void onMessage(Message message) {
        String queue = message.getMessageProperties().getConsumerQueue();
        EventKind kind = EventKind.forQueue(queue).orElse(null);
        if (kind == null) {
            // Cannot happen: the listener is bound to the five queues above. Do not loop on it.
            throw new AmqpRejectAndDontRequeueException("message from an unknown queue");
        }
        try {
            handle(kind, message);
        } catch (InvalidMessageException e) {
            log.error("{} message cannot be used, parking it: {}", kind.eventType(), e.getMessage());
            park(message, kind, e.getMessage());
        } catch (UndeliverableException e) {
            log.error("{} message cannot become a mail, parking it: {}", kind.eventType(), e.getMessage());
            park(message, kind, e.getMessage());
        } catch (RuntimeException e) {
            int attempt = attemptOf(message.getMessageProperties(), kind.queue());
            if (attempt >= properties.maxAttempts()) {
                log.error("{} message failed {} times, parking it ({})", kind.eventType(), attempt,
                        e.getClass().getSimpleName());
                park(message, kind, "failed " + attempt + " times: " + e.getClass().getSimpleName());
                return;
            }
            log.warn("{} message failed on attempt {} of {}, will try again in {} ({}: {})", kind.eventType(), attempt,
                    properties.maxAttempts(), properties.retryDelay(), e.getClass().getSimpleName(), e.getMessage());
            // Rejected without requeue: the broker moves it to the retry queue (EventsConfig).
            throw new AmqpRejectAndDontRequeueException("handling failed, retrying later");
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    private void handle(EventKind kind, Message message) {
        EventEnvelope envelope = parse(kind, message);
        String correlationId = validCorrelationId(envelope.correlationId());
        if (correlationId != null) {
            MDC.put(MDC_KEY, correlationId);
        }
        EventEnvelope.Data data = envelope.data();
        if (kind == EventKind.PASSWORD_RESET_REQUESTED) {
            processor.process(NotificationEvent.passwordResetRequested(envelope.eventId(), data.userId(),
                    data.resetUrl()));
            return;
        }
        Long amount = kind == EventKind.REFUND_SUCCEEDED ? data.amountMinor() : data.totalMinor();
        processor.process(new NotificationEvent(envelope.eventId(), kind, data.bookingId(), data.userId(), amount,
                data.currency(), data.reason(), seatsOf(data)));
    }

    /**
     * The seats for the mail. A seat that lacks its place is left out rather than failing the mail: the customer
     * still gets the confirmation and the booking reference, which matter more than a complete list.
     */
    private static List<SeatLine> seatsOf(EventEnvelope.Data data) {
        if (data.seats() == null) {
            return List.of();
        }
        return data.seats().stream()
                .filter(seat -> seat != null && seat.section() != null && seat.row() != null && seat.number() != null)
                .map(seat -> new SeatLine(seat.section(), seat.row(), seat.number(), seat.tier(), seat.priceMinor()))
                .toList();
    }

    private EventEnvelope parse(EventKind kind, Message message) {
        EventEnvelope envelope;
        try {
            envelope = json.readValue(new String(message.getBody(), StandardCharsets.UTF_8), EventEnvelope.class);
        } catch (RuntimeException e) {
            throw new InvalidMessageException("the message is not valid JSON of the expected shape");
        }
        if (envelope == null || !kind.eventType().equals(envelope.eventType()) || envelope.eventVersion() == null
                || envelope.eventVersion() != EVENT_VERSION) {
            throw new InvalidMessageException("the message is not a " + kind.eventType() + " version " + EVENT_VERSION);
        }
        EventEnvelope.Data data = envelope.data();
        if (envelope.eventId() == null || data == null) {
            throw new InvalidMessageException("the message does not name an event");
        }
        if (kind.carriesBooking() && data.bookingId() == null) {
            throw new InvalidMessageException("the message does not name a booking");
        }
        if (kind.carriesUser() && data.userId() == null) {
            throw new InvalidMessageException("the message does not name the customer");
        }
        if (kind == EventKind.REFUND_SUCCEEDED && (data.amountMinor() == null || data.currency() == null)) {
            throw new InvalidMessageException("the refund does not give an amount and a currency");
        }
        if ((kind == EventKind.BOOKING_CONFIRMED || kind == EventKind.BOOKING_CANCELLED)
                && (data.totalMinor() == null || data.currency() == null)) {
            throw new InvalidMessageException("the booking does not give an amount and a currency");
        }
        if (kind == EventKind.PASSWORD_RESET_REQUESTED && (data.resetUrl() == null || data.resetUrl().isBlank())) {
            throw new InvalidMessageException("the password-reset request does not give a link");
        }
        return envelope;
    }

    private static String validCorrelationId(String value) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value).toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Which delivery this is: one more than the number of times the broker has already moved the message from the
     * main queue to the retry queue (the "x-death" header, kept by the broker).
     */
    static int attemptOf(MessageProperties properties, String queue) {
        long rejected = 0;
        if (properties.getHeaders().get("x-death") instanceof List<?> deaths) {
            for (Object entry : deaths) {
                if (entry instanceof Map<?, ?> death
                        && queue.equals(String.valueOf(death.get("queue")))
                        && "rejected".equals(String.valueOf(death.get("reason")))
                        && death.get("count") instanceof Number count) {
                    rejected += count.longValue();
                }
            }
        }
        return (int) Math.min(rejected + 1, Integer.MAX_VALUE - 1);
    }

    /**
     * Copies the message to the dead-letter queue and waits for the broker to confirm it. If that fails, the message is
     * rejected into the retry queue instead, so it is not lost: it comes back and is parked on a later attempt.
     */
    private void park(Message original, EventKind kind, String reason) {
        MessageProperties source = original.getMessageProperties();
        MessageProperties target = new MessageProperties();
        target.setContentType(source.getContentType() != null ? source.getContentType()
                : MessageProperties.CONTENT_TYPE_JSON);
        target.setContentEncoding(StandardCharsets.UTF_8.name());
        target.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        target.setMessageId(source.getMessageId());
        target.setType(source.getType());
        target.setCorrelationId(source.getCorrelationId());
        target.setHeader("failure", reason);
        CorrelationData correlation = new CorrelationData(UUID.randomUUID().toString());
        try {
            // The default exchange delivers by queue name.
            rabbit.send("", kind.deadLetterQueue(), new Message(original.getBody(), target), correlation);
            CorrelationData.Confirm confirm =
                    correlation.getFuture().get(properties.confirmTimeout().toMillis(), TimeUnit.MILLISECONDS);
            if (!confirm.isAck() || correlation.getReturned() != null) {
                throw new AmqpRejectAndDontRequeueException("the dead-letter queue did not accept the message");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AmqpRejectAndDontRequeueException("interrupted while parking the message");
        } catch (ExecutionException | TimeoutException | AmqpException e) {
            throw new AmqpRejectAndDontRequeueException("the dead-letter queue is not reachable ("
                    + e.getClass().getSimpleName() + ")");
        }
    }
}
