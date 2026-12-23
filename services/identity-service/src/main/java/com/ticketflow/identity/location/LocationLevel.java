package com.ticketflow.identity.location;

/**
 * The answer to the consent question (ADR-0015). FULL keeps history 30 days, OFF keeps nothing. MINIMUM (5 days)
 * was removed as a choice on 2026-12-13; it stays in the enum only because some existing accounts still hold it
 * until they answer again.
 */
public enum LocationLevel {
    FULL, MINIMUM, OFF;

    boolean tracks() {
        return this != OFF;
    }
}
