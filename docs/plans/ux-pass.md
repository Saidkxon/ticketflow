# UX pass plan: a phone-first look, photos, accounts and privacy

| | |
|---|---|
| **Status** | In progress. The design was approved by the instructor on 2026-12-01; PR 31 is the first to build it |
| **Goal** | TicketFlow looks and feels like a modern ticket app on a phone (most visitors use a phone), with event photos, a slideshow of upcoming events, motion that helps, a privacy policy with consent, deletion of an account and sign-in with Google |
| **Out of scope** | Other languages (English only for now; the text is written so translation can be added later), a dark theme, a native app, several photos per event |
| **Estimate** | 9 pull requests (numbers 31 to 39 continue the numbering of Phase 4c) |

## Decisions (approved 2026-12-01)

- **Look:** clean and modern, like a ticket app. White ground, soft green and soft yellow as surfaces, **deep green** (`#1f7a4d`) for what a person presses, near-black green text. Font Inter, served by the app itself (no request to a third party). One light theme.
- **Phone first:** buttons and fields at least 44 px, no text field below 16 px, main links in a bar at the bottom of the screen on a phone and in the header on a wide screen.
- **Photos:** one cover photo per event, uploaded by the organizer (JPEG, PNG or WebP, 5 MB at most). The server checks it, re-encodes it in a few sizes and removes hidden data such as the place a photo was taken.
- **Slideshow on the event list:** the next events that have a photo, one after another, with swipe, dots and a pause button. It stops by itself for people who asked their device for less motion.
- **Motion:** pages slide in, gray shapes stand where content will come, small answers to a tap. All of it is off for "reduce motion".
- **Privacy policy:** its own page (what we collect, how, what for), linked from sign-in and sign-up. Consent is one required checkbox at registration; the date and the version of the policy are saved in Identity.
- **Delete account:** a person can delete their account; it is refused while they have bookings for events that have not happened yet. Data is kept while the account exists (retention is stated in the policy).
- **Sign in with Google:** the authorization code flow with PKCE, handled by Identity. An existing password account is joined only when its email is verified (to be written in an ADR that amends ADR-0004).

## The pull requests

| # | Pull request | Delivers |
|---|---|---|
| 31 | Foundation (merged, #89) | Colors, sizes and font as CSS variables; header and the main links (bottom bar on a phone); the page-in motion and the gray placeholder shapes; reduced motion; icon and theme color. No page changes behavior |
| 32 | Event list (merged, #90) | Search by title, the time filters (All, Today, This weekend, Next 7 days) next to Near me, cards with a photo block and the date on it, loading shapes. Photos are placeholders until PR 38 |
| 33 | Event page and seat map (merged, #91) | The seat map in the new look (free, yours, taken differ in lightness, not only color), the hold bar with the timer |
| 34 | Payment, confirmed, My tickets (merged, #92) | Checkout, the confirmed ticket, the list and the booking page in the new look |
| 35 | Sign in, create account, policy (in review) | The new forms, the privacy policy page, the consent checkbox and its saved record in Identity |
| 36 | Delete account | ADR, Identity deletes the user and announces it, Booking and Notification forget the link, the account page |
| 37 | Photos on the server | ADR for storage, upload in Catalog, checks and sizes, organizer form |
| 38 | Photos and slideshow in the web | Photos in cards and on the event page, the slideshow |
| 39 | Sign in with Google | ADR, Identity, the button, linking rules. Needs a Google Cloud project made by the instructor |

## What the design shows that the API cannot give yet

The phone design (approved 2026-12-01) draws three things on the event cards that no service delivers today. They are not faked; they wait for a decision and a small change in a service:

| Shown in the design | Why it is missing | How it can come |
|---|---|---|
| "from 120 000 UZS" | The public event list has no price; the price tiers belong to Catalog's published layout | Catalog adds the lowest price and the currency to the event summary (a contract change and a small Java pull request) |
| "Few seats left", "Sold out" | Seat counts belong to Booking; Catalog does not know them (ADR-0002 limits calls between services) | A decision on who combines them: Booking publishes a count that Catalog keeps, or the web asks Booking's public availability |
| Category chips (Concerts, Theatre, Sport) | An event has no category | Catalog adds a category (organizer form, filter); until then the chips are the time filters, which are real |

## Known limits

- Java and Spring are not compiled in the architect's sandbox; the instructor verifies those pull requests with Maven, Compose and the smoke test, as before.
- Google sign-in cannot be tested without a real Google account and, in production, a domain name with HTTPS (Phase 5).
- Uzbekistan has rules on where the personal data of its citizens is stored (amended in 2026). This may decide where the production server must be; it is to be checked before Phase 5.
- The privacy policy and the terms are drafts until a person who knows the law has read them.
