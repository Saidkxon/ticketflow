package com.ticketflow.notification;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/**
 * Base class for tests that start the application: real PostgreSQL and RabbitMQ in throwaway containers, never an
 * in-memory database (ADR-0005). One container of each is started once and shared by all test classes. Keep the image
 * tags equal to deploy/compose.yaml. Identity is a stand-in and the mailer records instead of sending.
 */
@SpringBootTest
@Import(TestMailerConfig.class)
public abstract class AbstractIntegrationTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6");
    private static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.3.8-management");

    static {
        POSTGRES.start();
        RABBIT.start();
    }

    @DynamicPropertySource
    static void testProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        registry.add("ticketflow.notification.identity.identity-uri", IdentityStandIn::uri);
        registry.add("ticketflow.notification.identity.client-secret", () -> "test-secret-not-real");
        // Short waits, so the tests that fail on purpose finish in seconds.
        registry.add("ticketflow.notification.events.max-attempts", () -> "3");
        registry.add("ticketflow.notification.events.retry-delay", () -> "1s");
    }
}
