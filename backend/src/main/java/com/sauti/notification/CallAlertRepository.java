package com.sauti.notification;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface CallAlertRepository extends JpaRepository<CallAlert, UUID> {
    boolean existsByCallIdAndKind(UUID callId, String kind);

    boolean existsByTenantIdAndKindAndReasonAndStatusNotAndCreatedAtAfter(
            UUID tenantId, String kind, String reason, String status, OffsetDateTime after);

    List<CallAlert> findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAt(
            Collection<String> statuses, OffsetDateTime now);

    List<CallAlert> findAllByCallId(UUID callId);
}
