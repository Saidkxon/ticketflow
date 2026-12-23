package com.ticketflow.identity.auth;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link PasswordResetProperties} as a bean (ADR-0016), the same way every other feature package in this
 * service wires its own settings record (see {@code tokens.JwtConfig}, {@code sessions.SessionConfig},
 * {@code location.LocationConfig}, {@code users.UsersConfig}).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PasswordResetProperties.class)
class PasswordResetConfig {
}
