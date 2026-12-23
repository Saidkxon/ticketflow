package com.ticketflow.identity.security;

import com.ticketflow.identity.tokens.AccessTokenVerifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

/**
 * Security rules of the Identity service (ADR-0004). Everything is closed unless listed here.
 * Public: registration, login, refresh, logout, the password-reset request/confirm endpoints (ADR-0016; each is
 * safe without a token on its own merits — the request is enumeration-safe and the confirm stands on its own
 * one-time token), the public keys and the service token endpoint (internal only). Everything else needs a valid
 * access token.
 * Refresh and logout are open to the security chain because they stand on the refresh cookie, and are guarded separately (BrowserRequestGuard).
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    /**
     * Health endpoints live on their own port, which the gateway never routes (ADR-0008, ADR-0013).
     * They carry no data worth protecting and the container health check calls them without a token.
     */
    @Bean
    @Order(1)
    SecurityFilterChain healthChain(HttpSecurity http) throws Exception {
        http.securityMatcher(request -> request.getRequestURI().startsWith("/actuator"))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .csrf(AbstractHttpConfigurer::disable);
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain apiChain(HttpSecurity http, ProblemAuthenticationEntryPoint entryPoint,
            ProblemAccessDeniedHandler accessDeniedHandler, AccessTokenVerifier verifier) throws Exception {
        http
                // Reads and checks "Authorization: Bearer ..." before the access rules below are applied.
                // The filter is created here, not as a bean, so it only runs inside this chain.
                .addFilterBefore(new BearerTokenFilter(verifier), AuthorizationFilter.class)
                // No sessions and no browser login pages: every request stands on its own.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                // Spring's CSRF token is for session cookies. Here the refresh cookie is protected
                // by a required custom header and an origin check (ADR-0004), see BrowserRequestGuard.
                .csrf(AbstractHttpConfigurer::disable)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/refresh", "/api/v1/auth/logout",
                                "/api/v1/auth/password-reset-request", "/api/v1/auth/password-reset-confirm")
                        .permitAll()
                        // Public keys; the gateway does not route this path (ADR-0004).
                        .requestMatchers(HttpMethod.GET, "/.well-known/jwks.json").permitAll()
                        // Service tokens (ADR-0004, Part D): the secret in the body is the credential. The gateway does not
                        // route /internal, and every other path under it stays closed by the last rule.
                        .requestMatchers(HttpMethod.POST, "/internal/v1/service-tokens").permitAll()
                        // The contact of a user for another service (PR 26): the service token in the header is the credential
                        // and the controller checks it, with its scope, before the database is asked. No other path is open.
                        .requestMatchers(HttpMethod.GET, "/internal/v1/users/*/contact").permitAll()
                        // Admin only, decided here and again by nothing else: a missing role is a plain 403.
                        // Everything under /users except /me is Admin-only, so a future path is closed by default.
                        .requestMatchers(HttpMethod.GET, "/api/v1/users/me").authenticated()
                        .requestMatchers("/api/v1/users", "/api/v1/users/**").hasRole("ADMIN")
                        // Location (ADR-0015): consent and positions belong to the signed-in user; every read of other
                        // people's positions is Admin-only, and everything new under /admin is closed by default.
                        .requestMatchers("/api/v1/location/**").authenticated()
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated());
        return http.build();
    }

    /** Spring's delegating encoder: new hashes use bcrypt and carry a "{bcrypt}" prefix, so the algorithm can be upgraded later. */
    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /**
     * Users are checked by our own login code, not through this interface. Declaring the bean
     * stops Spring Boot from creating a default "user" with a generated password at startup.
     */
    @Bean
    UserDetailsService noDefaultUser() {
        return username -> {
            throw new UsernameNotFoundException("Users are not looked up through this interface.");
        };
    }
}
