package com.sauti.call;

import java.util.Locale;
import java.util.Set;

/**
 * One rule for "answered" and "missed", shared by the Calls page and analytics. A call is missed when
 * nobody spoke with the caller; any other ended call was answered (by the agent, a voicemail, a
 * transfer or a booking). A call still in progress is neither.
 */
public final class CallOutcomes {
    public static final String ACTIVE = "active";
    public static final Set<String> MISSED = Set.of("failed", "busy", "no_answer", "canceled", "unanswered");

    private CallOutcomes() {
    }

    public static boolean isMissed(String outcome) {
        return MISSED.contains(normalize(outcome));
    }

    public static boolean isAnswered(String outcome) {
        var value = normalize(outcome);
        return !value.isEmpty() && !ACTIVE.equals(value) && !MISSED.contains(value);
    }

    private static String normalize(String outcome) {
        return outcome == null ? "" : outcome.trim().toLowerCase(Locale.ROOT);
    }
}
