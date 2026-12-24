-- Transactional outbox (ADR-0003, ADR-0016): Identity gets its own outbox table, the same shape Booking and
-- Payment already use (ADR-0009), so forgot-password can announce PasswordResetRequested the same way their
-- events are announced. An event is written in the same transaction as the business change and published to
-- the broker later by a relay.
CREATE TABLE outbox_events (
    id             uuid        PRIMARY KEY,
    aggregate_type text        NOT NULL,
    aggregate_id   uuid        NOT NULL,
    event_type     text        NOT NULL,
    payload        jsonb       NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    published_at   timestamptz
);

-- The relay reads unpublished rows in order (FOR UPDATE SKIP LOCKED).
CREATE INDEX outbox_events_unpublished_idx ON outbox_events (created_at) WHERE published_at IS NULL;

-- One row per outstanding reset link (ADR-0016). token_hash is a plain SHA-256 of the random token in the
-- link, the same scheme as refresh tokens (sessions.RefreshTokens): the token itself is never stored, so a
-- leak of this table cannot be used to reset anyone's password.
CREATE TABLE password_reset_tokens (
    id         uuid        PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash text        NOT NULL UNIQUE,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    used_at    timestamptz
);
CREATE INDEX password_reset_tokens_user_id_idx ON password_reset_tokens (user_id);
