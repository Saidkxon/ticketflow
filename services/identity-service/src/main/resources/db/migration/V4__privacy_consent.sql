-- When the person agreed to the privacy policy (the registration-form checkbox, FR-1, UX pass PR 35).
-- Not null: every account from this point on was created with the box ticked, so there is always a moment to show.
ALTER TABLE users ADD COLUMN privacy_accepted_at timestamptz NOT NULL DEFAULT now();
ALTER TABLE users ALTER COLUMN privacy_accepted_at DROP DEFAULT;
