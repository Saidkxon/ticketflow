package com.ticketflow.identity.location;

/**
 * The answer to the consent question (ADR-0015). FULL keeps history 30 days, OFF keeps nothing. MINIMUM (5 days)
 * was removed as a choice on 2026-12-13, and every account was forced to FULL by migration V6 on 2026-12-24
 * (tracking is now mandatory, disclosed only in the privacy policy, with no consent screen or account-page
 * control anywhere in the app). MINIMUM and OFF stay in the enum, the schema's CHECK constraint, and the
 * {@code PUT /location/consent} endpoint only for any possible future use; nothing in the running application
 * writes anything but FULL here any more.
 */
public enum LocationLevel {
    FULL, MINIMUM, OFF;

    boolean tracks() {
        return this != OFF;
    }
}
