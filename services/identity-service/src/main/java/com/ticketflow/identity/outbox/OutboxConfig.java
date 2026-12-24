package com.ticketflow.identity.outbox;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Identity's side of the transactional outbox (ADR-0003, rule 1; ADR-0016). Identity had no event producer before
 * forgot-password; this declares the shared exchange the same way Booking and Payment do (each producer declares it
 * once, with the same settings, so the declaration is harmless if the broker already has it). Queues and their
 * bindings belong to the consumers, not to Identity (contracts/events/README.md).
 *
 * <p>{@code @EnableScheduling} switches on the periodic runs of the relay.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OutboxProperties.class)
@EnableScheduling
class OutboxConfig {

    @Bean
    TopicExchange eventsExchange(OutboxProperties properties) {
        return new TopicExchange(properties.exchange(), true, false);
    }
}
