# ADR-0015: Location tracking, consent and retention

| | |
|---|---|
| **Status** | Accepted |
| **Date** | 2026-11-18 |
| **Deciders** | Saidafzal (instructor), Claude (architect) |

## Context

The instructor wants TicketFlow to (1) show customers the events nearest to them and (2) let administrators see on a map where consenting users are, with the user's name, and analyse the history of those positions. Positions are personal data: they show where a person lives, works and travels. The decision therefore sets rules for consent, storage, access and deletion before any code is written.

The architect advised against full tracking with history, because "nearest events" needs the position only at the moment of the search. The instructor decided to collect it anyway, because the data is wanted for analytics. This ADR records that decision and the safeguards that go with it.

**Technical limit that shapes the design.** A website can read the device position only while its page is open (Geolocation API, with the browser's permission). A browser gives no location access to service workers or background tasks. So tracking covers only the time the app is open. Tracking after the app is closed needs a native Android or iOS app, which is out of scope.

## Decision drivers

1. Users must know what is collected, for how long and who can see it, and must be able to stop it
2. Collect no more than the instructor's analytics need
3. Personal data stays in one place and never leaks into logs, events or other services
4. Fits the existing services and the plan, with no new database or infrastructure (ADR-0005, ADR-0014)

## Options considered

### Option A: Position per search only, nothing stored
- Pros: no personal data on the server; simplest; nothing to protect or delete
- Cons: no map of users and no history for analytics, which the instructor wants

### Option B: Two levels of consent, stored in Identity (chosen)
- Pros: delivers the map and the history; the data sits with the user account, so one service owns it and deletes it; no new infrastructure
- Cons: Identity now holds sensitive data and needs retention, audit and access rules

### Option C: Continuous tracking over a WebSocket into a separate location service
- Pros: live updates
- Cons: a new service and connection type for data that only needs saving; ADR-0011 already decided against pushing; larger attack surface

## Decision

**Option B.** The rules:

**L1. Two levels, chosen on a consent screen.** The screen appears after registration and after login for every user who has not answered. It states what is collected, how long it is kept, who can see it, and that tracking works only while the app is open.
- **Full:** the app saves a position trail (history), kept **30 days**.
- **Minimum:** the same trail, kept only **5 days**.
- Both levels collect the same way; they differ only in how long the history is kept. The latest position of a user is simply the newest point of the trail.

**L2. "Not now".** A small text link under the two buttons skips the question, so no tracking starts and the screen appears again at the next login. Showing the link is controlled by one switch, `VITE_LOCATION_ALLOW_NOT_NOW` (default `true`). Setting it to `false` removes the link. The architect advises keeping it: consent that cannot be refused is not freely given. If it is removed, that is a product decision against this advice and the risk belongs to the product owner.

**L3. Changing the choice.** A switch in the user's settings changes the level or turns tracking off. Turning off deletes the user's whole history. Switching from Full to Minimum deletes the points older than 5 days. The consent text has a version number, stored with the answer, so a changed text asks again.

**L4. Owner and storage.** Identity owns the data. New tables: the user's consent (level, text version, time of decision), the position history (one row per point, both levels), and an access log for administrators. All rows reference the user with `ON DELETE CASCADE`. A position has latitude, longitude, accuracy in metres and the time it was recorded; latitude and longitude are range checked, the time may not be in the future. No other service receives positions. Catalog's "nearest events" search takes the position as a one-off query parameter and never stores it.

**L5. Sending positions.** The browser sends a position with ordinary HTTP only while the app is open and the user has consented: when the device has moved about 200 metres, and at most once a minute. The server ignores a point less than 30 seconds after the previous one. No WebSocket is used (ADR-0011).

**L6. Administrators.** Users with the `ADMIN` role can read the newest point of every consenting user, with their display name, and the history of any consenting user. Every such read is written to the access log (who, when, whose data or "all"). The map view shows the aggregate and the latest positions; the per-user history is a separate explicit call. The consent text names administrators as readers.

**L7. Retention job.** A scheduled job in Identity deletes points older than the user's retention (5 days for Minimum, 30 days for Full) every hour. It is idempotent.

**L8. No leaks.** Coordinates are never written to logs, metrics, traces or events, in addition to the existing rule for names and emails (ADR-0008). Request logging records the route template, never the body.

**L9. The map.** The administrator map uses the Google Maps JavaScript API behind one small web component, so another provider can replace it. The API key is restricted to the site's address, kept in an environment variable and never committed. A budget alert and a daily quota are set in Google Cloud. The free monthly allowance for map loads was 10,000 on 2026-11-18 (Google Maps Platform pricing page); a billing account may be needed and must be checked when the key is created.

**L10. Gateway.** The location and administrator paths are added to the gateway's protected prefixes.

## Consequences

**Positive**
- Delivers the map and the analytics the instructor wants, with no new service or database
- Deleting an account or turning tracking off removes the data in one service
- Reads by administrators are traceable

**Negative / risks**
- Sensitive data is stored; a leak would reveal people's movements. Mitigations: only Identity has it, nothing is logged, retention is short, reads are audited
- Personal-data law may impose more than this ADR does (consent form, notice, deletion on request, cross-border transfer when Google Maps is used). The architect is not a lawyer; this must be checked before real users are served
- Tracking stops when the browser tab is closed, so history has gaps. The consent text says so
- The browser battery cost of watching the position is small but real; the 200 m and one-minute limits keep it low

## Revisit when

- Real users are served (legal review first)
- The instructor wants tracking with the app closed (native app needed)
- Analytics needs outgrow reading from Identity's tables
- Google Maps usage approaches the free allowance

## References

- Charter v1.0: section 8 (security and privacy), NFR on personal data
- ADR-0004 (roles, ADMIN), ADR-0005 (one database per service), ADR-0008 (logging rules), ADR-0011 (no pushing), ADR-0013 (gateway routes)
- Google Maps Platform pricing: https://developers.google.com/maps/billing-and-pricing/pricing (checked 2026-11-18)
- **2026-11-19, L1 as built (Identity).** Migration V3 adds `location_consents` (level FULL, MINIMUM or OFF; OFF is an answer, so the person is not asked again until the text version changes), `location_positions` and `location_access_log`, all with `ON DELETE CASCADE`. The tables are read and written with plain SQL (JdbcClient), because they are rows to append and delete, not aggregates; the rest of Identity uses JPA. Endpoints: `GET` and `PUT /location/consent`, `POST /location/positions` (201 stored, 202 ignored when less than 30 seconds after the previous point; a point may be at most 60 seconds ahead of the server clock), `GET /admin/location/latest` and `GET /admin/location/users/{userId}/history` (Admin only; a read of an unknown user or of someone who said OFF is 404 and is not logged). The retention job runs hourly (first run one minute after start) and also removes points of users who are not tracked. Durations and the consent text version are settings (`ticketflow.identity.location.*`). Only IDs and counts are logged. The access log has no read endpoint yet; it is read in the database until the instructor asks for a screen.
- **2026-11-20, the question is mandatory (instructor's decision) and L2 as built (web).** The `VITE_LOCATION_ALLOW_NOT_NOW` switch from L8 now defaults to `false`: after registration and every login a consent screen replaces every page until the person chooses Full or Minimum, and there is no "No" button. If the browser refuses location access (or has no location support, for example on a plain `http://` address that is not localhost) the app stays blocked behind an explanation with a "Try again" button, because a browser permission cannot be forced from a web page. The account page only switches between Full and Minimum; the API still accepts OFF, but the web app never offers it, and an OFF answer shows the consent screen again. The position sender uses the browser's `watchPosition`, sends the first reading at once, then a reading that is at least 200 m and 60 seconds after the last sent one; a failed send is not retried by a timer. The switch is read at build time (`ARG` in `web/Dockerfile`, passed by `deploy/compose.yaml`). A mandatory consent is a weaker legal basis than a free one in many places, so the legal review under "Revisit when" must happen before real users.
- **2026-11-21, L3 as built (administrator map), and the map provider changed from Google Maps to OpenStreetMap.** The decision in L9 named Google Maps. The instructor's Google billing account turned out to be closed and not in good standing, so no billing could be attached and no key created; the instructor chose a free map without an account instead. The map is now Leaflet 1.9.4 with OpenStreetMap tiles (no key, no budget, no quota to guard). Only `web/src/admin/maps/` knows the library: `loadMaps.ts` is a small adapter behind a `MapsApi` interface and loads Leaflet on demand, so Google Maps (a key restricted to our site addresses, a daily quota and a budget alert) can come back by replacing that one file. Costs of the change: the tile servers of OpenStreetMap see the administrator's IP address and viewed area; their tile policy is for normal use, not heavy traffic (a self-hosted or commercial tile service is the answer if that ever changes); the attribution must stay on the map. The page `/admin/locations` (ADMIN only; Identity checks the role on every call) loads the latest positions once and shows one pin per user with the first letter of the name, the name beside it, and a popup with level, time and accuracy. Names are user input, so pins, tooltips and popups are built from text nodes, never HTML (tested against the real Leaflet). The History button loads up to 500 points of one user and draws a line and small dots. Both reads are written to the access log, so the page never refreshes itself: it reads on the first visit, on the Refresh button and on History.
- **2026-11-24, "Near me" in the web app (Phase 4b, PR 13c).** The button reads the device position once per search (`getCurrentPosition`, a reading up to five minutes old is accepted, 15 seconds to answer). The point is rounded to two decimals, about one kilometre, before it is sent as `nearLatitude` and `nearLongitude`: the search needs no more, and the point is part of the request address, which an edge proxy may write to its access log. The distance on a card is therefore shown as "about N km away". The point is kept only in the page's memory: it is not written to `localStorage` or `sessionStorage`, and it is not sent to Identity (the periodic positions of L8 are a separate path under the person's consent). The button works also for a visitor who is not signed in; the browser asks for permission by itself. A refusal, a missing browser feature (a plain http address) or a timeout is explained and the list of all events stays. Open point for Phase 5: the nginx access log of the web container records the full request address, so the rounded point can be read there; it has to be kept out of that log or the log has to be covered by the same retention rules as the position history.
- **2026-12-13, Minimum level removed; Full is the only tracking level.** The instructor decided the Minimum (5-day) level is no longer needed: keeping two levels added a choice with no behavioural difference beyond retention length. L1 is amended: the consent screen now shows one button, "Allow location tracking (30 days)," not a Full/Minimum choice; OFF remains the API's rest-state (not yet answered) and is still not offered as a way to quit from the web app, unchanged from the 2026-11-20 decision. Backend: `PUT /location/consent` now rejects `MINIMUM` as an answer with 400; the `LocationLevel` enum, the repository queries and the hourly retention job are left as they are, so an account that is currently on Minimum keeps its 5-day retention until it answers again. Existing answers are re-collected, not migrated: `CONSENT_TEXT_VERSION` (web) and `ticketflow.identity.location.consent-text-version` (Identity) are both bumped to 2, and per L3 ("a changed text asks again"), every account — Full or Minimum — sees the consent screen again at next login, where only "Full" exists now; answering it turns a Minimum account into Full. No bulk update touches existing consent rows, so nobody's history is silently extended or deleted without their own new answer. L3's account-page switch is removed along with it: with one level, there is nothing left to switch between, so `LocationSettings.tsx` and its section on the account page are deleted rather than left as a no-op. The admin map and history views are unaffected and keep showing "Minimum" for any account still on it. Not changed: ADR-0015's mandatory consent, audited admin reads, hourly retention job, and the OpenStreetMap map stand as before.
- **2026-12-14, the question is no longer mandatory; tracking is an opt-in setting.** The instructor reversed the 2026-11-20 decision: location tracking is off by default and is no longer asked about on registration or login. `LocationGate.tsx` keeps its name but no longer gates anything shown to the person; it renders the app unconditionally and, in the background, sends positions only once an account has actually opted in, exactly as before otherwise (the same 200 m / 60 s rule, the same silent retry-on-next-reading). There is no more blocked screen for a refused or unsupported browser either: if the browser will not give a position, tracking for that account is simply not running, with no explanation shown, because nothing about using TicketFlow depends on it. Opting in moves to the account page: `LocationSettings.tsx` (recreated; the version removed in the previous amendment did something different) shows the consent text and a single "Allow location tracking (30 days)" button when off, and a "Turn off location tracking" button when on, which answers OFF and deletes the whole history at once (L9), unchanged. `ConsentScreen.tsx` and the `VITE_LOCATION_ALLOW_NOT_NOW` switch (`web/src/location/config.ts`, the `ARG` in `web/Dockerfile`, the build arg in `deploy/compose.yaml`) are deleted outright: there is no longer a blocking screen for it to un-block. Raising `CONSENT_TEXT_VERSION` still works the same way functionally even though nobody is asked directly: an account with `needsAnswer: true` is simply treated as not opted in (tracking stops) until it visits the account page and answers again. The privacy policy and the account page wording are corrected back to describing a real, present choice ("you can turn tracking on or off in your account"), since that is true again. Nothing else about ADR-0015 changes: audited admin reads, the hourly retention job, the OpenStreetMap map and "Near me" (a different, consent-free, one-off read for event search) all stand as before.
- **2026-12-15, accepting the privacy policy at registration is the consent; there is no separate question or setting anywhere.** The instructor reversed the 2026-12-14 amendment's account-page toggle: tracking now starts the moment an account is created, with no further question and no way to turn it off from the web app. `RegistrationService.register()` calls a new `LocationService.grantConsentAtRegistration(userId)`, in the same transaction as creating the user, which writes a FULL consent row at the current `consentTextVersion` — the same table and column `answer()` always wrote to, just written automatically instead of from a PUT the person sent. `LocationGate.tsx` is unchanged: it still just reads consent and tracks when it says FULL or MINIMUM, which is now true for every account from the instant it exists. `LocationSettings.tsx`, `consentText.tsx` and `location/messages.ts` are deleted: with no toggle, there is nothing left to show on the account page and nothing left to word a question with. `PUT /location/consent` (the `answer()` method) is left in place server-side — unreachable from the web app now, but kept for any future admin tooling and because deleting a working, tested endpoint was not asked for. Raising `CONSENT_TEXT_VERSION`/`consent-text-version` still technically works (an account whose stored `textVersion` no longer matches gets `needsAnswer: true` and stops being tracked), but there is now no page where that account could answer again — a real gap, flagged to the instructor and accepted as a known limitation rather than solved here, since the text has not changed since 2026-12-13 and a fix (e.g. re-granting automatically on next sign-in, or bringing back a minimal re-consent path) can wait until it is actually needed. The privacy policy is corrected again to describe tracking as automatic on registration, with no account-page control; "Your choices" now covers only viewing details and deleting the account. **Risk the instructor accepted knowingly**: consent that can be given but never withdrawn (short of deleting the whole account) is a weaker legal basis than the opt-in-and-out model this ADR had a day earlier, and likely falls short of what real personal-data law expects (see "Negative / risks" above); this must be revisited before real users are served, same as the 2026-11-20 mandatory-consent decision it now resembles again. Nothing else changes: audited admin reads, the hourly retention job, the OpenStreetMap map and "Near me" stand as before.
