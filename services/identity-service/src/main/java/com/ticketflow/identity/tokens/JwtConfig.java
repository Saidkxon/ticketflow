package com.ticketflow.identity.tokens;

import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({JwtProperties.class, ServiceClientProperties.class})
class JwtConfig {

    @Bean
    SigningKeys signingKeys(JwtProperties properties) {
        return SigningKeys.load(properties.keyDirectory(), properties.signingKeyId());
    }

    @Bean
    JwtEncoder jwtEncoder(SigningKeys keys) {
        return new NimbusJwtEncoder(keys.encoderSource());
    }

    /** Checks the tokens that come in, against the same keys that sign the tokens that go out. */
    @Bean
    AccessTokenVerifier accessTokenVerifier(SigningKeys keys, JwtProperties properties) {
        return new AccessTokenVerifier(keys.verificationSource(), properties.issuer(), properties.audience());
    }

    /** Checks the service tokens that other services send to Identity's internal endpoints (ADR-0004, Part D). */
    @Bean
    ServiceTokenVerifier serviceTokenVerifier(SigningKeys keys, JwtProperties properties) {
        return new ServiceTokenVerifier(keys.verificationSource(), properties.issuer());
    }

    /** One clock for the service, so tests can replace it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
