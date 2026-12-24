-- ADR-0015, 2026-12-24: location tracking is mandatory for every account, disclosed only in the
-- privacy policy, with no consent screen or account-page control anywhere in the app -- "your
-- choices" (PrivacyPage.tsx) is simply not to use TicketFlow. RegistrationService already grants a
-- FULL row to every new account; this migration backfills every account that predates that change
-- (2026-12-15) to FULL too, including one that answered MINIMUM or OFF through the web app before
-- that answer became unreachable, or has no row at all. LocationLevel keeps MINIMUM and OFF in the
-- enum for any possible future use (per the instructor's decision), but nothing in the running
-- application writes anything but FULL to this table from here on.
--
-- text_version is hardcoded to the value of ticketflow.identity.location.consent-text-version in
-- application.yaml at the time this migration was written (2). If that setting is ever raised again,
-- the same stale-consent gap this migration closes will reopen for every account unless a similar
-- backfill runs again at that time (flagged, not solved here, same as the 2026-12-15 ADR entry).
insert into location_consents (user_id, level, text_version, decided_at)
select id, 'FULL', 2, now() from users
on conflict (user_id) do update
set level = 'FULL', text_version = excluded.text_version, decided_at = excluded.decided_at;
