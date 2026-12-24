package com.ticketflow.identity.auth;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reset links waiting to be used (table {@code password_reset_tokens}). Only the hash of the token is kept, the
 * same scheme as refresh tokens (ADR-0016). */
@Repository
class PasswordResetTokenRepository {

    private final JdbcClient jdbc;

    PasswordResetTokenRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID id, UUID userId, String tokenHash, Instant createdAt, Instant expiresAt) {
        jdbc.sql("""
                        INSERT INTO password_reset_tokens (id, user_id, token_hash, created_at, expires_at)
                        VALUES (:id, :userId, :tokenHash, :createdAt, :expiresAt)
                        """)
                .param("id", id)
                .param("userId", userId)
                .param("tokenHash", tokenHash)
                .param("createdAt", utc(createdAt))
                .param("expiresAt", utc(expiresAt))
                .update();
    }

    /**
     * The owner of a token that is not used yet and not expired, locked until the transaction ends so two requests
     * with the same token cannot both succeed. Empty for an unknown, already-used or expired token: callers give the
     * same answer for all three (ADR-0016), so this does not say which.
     */
    Optional<UUID> lockValidUserId(String tokenHash, Instant now) {
        return jdbc.sql("""
                        SELECT user_id FROM password_reset_tokens
                        WHERE token_hash = :tokenHash AND used_at IS NULL AND expires_at > :now
                        FOR UPDATE
                        """)
                .param("tokenHash", tokenHash)
                .param("now", utc(now))
                .query(UUID.class)
                .optional();
    }

    void markUsed(String tokenHash, Instant usedAt) {
        jdbc.sql("UPDATE password_reset_tokens SET used_at = :usedAt WHERE token_hash = :tokenHash")
                .param("usedAt", utc(usedAt))
                .param("tokenHash", tokenHash)
                .update();
    }

    /** pgjdbc cannot infer the SQL type for a bare {@link Instant} parameter (same reason as location.LocationRepository). */
    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
