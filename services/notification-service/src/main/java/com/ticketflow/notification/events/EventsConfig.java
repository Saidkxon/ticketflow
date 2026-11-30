package com.ticketflow.notification.events;

import com.ticketflow.notification.delivery.EventKind;
import java.util.ArrayList;
import java.util.List;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The queues Notification owns (ADR-0003; contracts/events/README.md: consumers own their queues). For each event the
 * same three queues as the other consumers:
 *
 * <pre>
 *   ticketflow.events --booking.booking-confirmed--> [main]
 *   [main]  --rejected--> [retry] (waits retryDelay) --expired--> [main]      (again)
 *   [main]  after the last attempt, or an invalid message  ------> [dlq]       (parked, for a person to look at)
 * </pre>
 *
 * Changing {@code retryDelay} for an existing broker needs the retry queues to be deleted first.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EventsProperties.class)
class EventsConfig {

    static final String EXCHANGE = "ticketflow.events";

    /** The shared exchange. Declared here too, with the same settings as the other services, so the bindings can exist. */
    @Bean
    TopicExchange eventsExchange() {
        return new TopicExchange(EXCHANGE, true, false);
    }

    @Bean
    Declarables notificationQueues(TopicExchange eventsExchange, EventsProperties properties) {
        List<Declarable> declarables = new ArrayList<>();
        for (EventKind kind : EventKind.values()) {
            Queue main = QueueBuilder.durable(kind.queue())
                    .withArgument("x-dead-letter-exchange", "")
                    .withArgument("x-dead-letter-routing-key", kind.retryQueue())
                    .build();
            Queue retry = QueueBuilder.durable(kind.retryQueue())
                    .withArgument("x-message-ttl", properties.retryDelay().toMillis())
                    .withArgument("x-dead-letter-exchange", "")
                    .withArgument("x-dead-letter-routing-key", kind.queue())
                    .build();
            Queue deadLetter = QueueBuilder.durable(kind.deadLetterQueue()).build();
            declarables.add(main);
            declarables.add(retry);
            declarables.add(deadLetter);
            declarables.add(BindingBuilder.bind(main).to(eventsExchange).with(kind.routingKey()));
        }
        return new Declarables(declarables);
    }
}
