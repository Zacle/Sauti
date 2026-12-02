package com.sauti.analytics;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * The few columns analytics needs from one call, read in a single query so transcripts and
 * conversation payloads are never loaded. {@code booked} is true when a booking was made on the call.
 */
public record CallFact(
        UUID id,
        UUID agentId,
        String agentName,
        String afterHoursBehavior,
        String direction,
        OffsetDateTime startedAt,
        Integer durationSeconds,
        String outcome,
        String language,
        String intent,
        String sentiment,
        boolean afterHours,
        boolean booked
) {
}
