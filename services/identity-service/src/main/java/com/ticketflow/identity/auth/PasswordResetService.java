package com.ticketflow.identity.auth;

import com.ticketflow.identity.outbox.OutboxRepository;
import com.ticketflow.identity.sessions.SessionService;
import com.ticketflow.identity.users.User;
import com.ticketflow.identity.users.UserRepository;
import com.ticketflow.identity.web.FieldProblem;
import com.ticketflow.identity.web.InvalidRequestException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Forgot password (ADR-0016): request a reset link by email, then use the link's one-time token to set a new
 * password.
 *
 * <p>Requesting never says whether the email has an account: an unknown email, a request inside the cooldown and a
 * fresh request all answer the controller the same way (202, no body) and this class does the real work only for
 * the last one, the same rule {@link LoginService} follows for a wrong password (ADR-0004). Using the link's token
 * also signs the account out of every other session (ADR-0016), because the old password may have been known to
 * somebody else.
 */
@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

    private final UserRepository users;
    private final PasswordResetTokenRepository tokens;
    private final OutboxRepository outbox;
    private final SessionService sessions;
    private final PasswordEncoder passwordEncoder;
    private final PasswordResetProperties properties;
    private final Clock clock;
    private final TransactionTemplate transaction;
    /** When each email last triggered a reset mail, so a flood of clicks sends at most one every cooldown. */
    private final ConcurrentHashMap<String, Instant> lastRequestedAt = new ConcurrentHashMap<>();

    public PasswordResetService(UserRepository users, PasswordResetTokenRepository tokens, OutboxRepository outbox,
            SessionService sessions, PasswordEncoder passwordEncoder, PasswordResetProperties properties, Clock clock,
            PlatformTransactionManager transactions) {
        this.users = users;
        this.tokens = tokens;
        this.outbox = outbox;
        this.sessions = sessions;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
    }

    /**
     * Always behaves as if it worked, from the caller's side. An unknown email, and an email asked again before its
     * cooldown has passed, both do nothing further than that.
     */
    public void requestReset(String rawEmail) {
        if (rawEmail == null || rawEmail.isBlank()) {
            return;
        }
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        Instant now = clock.instant();
        if (!coolDownElapsed(email, now)) {
            return;
        }
        Optional<User> user = users.findByEmail(email);
        if (user.isEmpty()) {
            log.info("password reset requested for an email with no account");
            return;
        }
        String token = PasswordResetTokens.newToken();
        Instant expiresAt = now.plus(properties.tokenTtl());
        String resetUrl = properties.webBaseUrl() + "/reset-password?token=" + token;
        UUID messageId = UUID.randomUUID();
        UUID userId = user.get().getId();
        String correlationId = MDC.get("correlationId");
        String payload = PasswordResetRequestedMessage.json(messageId, userId, resetUrl, expiresAt, now, correlationId);
        transaction.executeWithoutResult(status -> {
            tokens.insert(UUID.randomUUID(), userId, PasswordResetTokens.hash(token), now, expiresAt);
            outbox.insert(messageId, "User", userId, PasswordResetRequestedMessage.EVENT_TYPE, payload);
        });
        log.info("password reset requested userId={}", userId);
    }

    /** @throws InvalidOrExpiredResetTokenException the token is unknown, already used, or expired */
    public void confirmReset(PasswordResetConfirmRequest request) {
        validate(request);
        String tokenHash = PasswordResetTokens.hash(request.token());
        Instant now = clock.instant();
        transaction.executeWithoutResult(status -> {
            UUID userId = tokens.lockValidUserId(tokenHash, now).orElseThrow(InvalidOrExpiredResetTokenException::new);
            User user = users.findById(userId).orElseThrow(InvalidOrExpiredResetTokenException::new);
            user.changePassword(passwordEncoder.encode(request.newPassword()));
            tokens.markUsed(tokenHash, now);
            sessions.revokeAll(userId);
            log.info("password reset completed userId={}", userId);
        });
    }

    /** True unless this email already triggered a mail less than {@code requestCooldown} ago. */
    private boolean coolDownElapsed(String email, Instant now) {
        Instant recorded = lastRequestedAt.merge(email, now,
                (previous, candidate) -> previous.plus(properties.requestCooldown()).isAfter(now) ? previous : candidate);
        return recorded.equals(now);
    }

    private static void validate(PasswordResetConfirmRequest request) {
        List<FieldProblem> problems = new ArrayList<>();
        if (request.token() == null || request.token().isBlank()) {
            problems.add(new FieldProblem("token", "is required"));
        }
        String password = request.newPassword();
        if (password == null || password.isEmpty()) {
            problems.add(new FieldProblem("newPassword", "is required"));
        } else if (password.length() < RegistrationService.MIN_PASSWORD_LENGTH
                || password.length() > RegistrationService.MAX_PASSWORD_LENGTH) {
            problems.add(new FieldProblem("newPassword", "must be " + RegistrationService.MIN_PASSWORD_LENGTH
                    + " to " + RegistrationService.MAX_PASSWORD_LENGTH + " characters"));
        } else if (password.getBytes(StandardCharsets.UTF_8).length > RegistrationService.MAX_PASSWORD_BYTES) {
            problems.add(new FieldProblem("newPassword", "must be at most "
                    + RegistrationService.MAX_PASSWORD_BYTES + " bytes"));
        }
        if (!problems.isEmpty()) {
            throw new InvalidRequestException(problems);
        }
    }
}
