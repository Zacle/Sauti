package com.sauti.provisioning;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface SpendingCapAlertRepository extends JpaRepository<SpendingCapAlert, UUID> {
    boolean existsByTenantIdAndCapMonthAndCapAmountAndThresholdPercentAndAudience(
            UUID tenantId, LocalDate capMonth, BigDecimal capAmount, int thresholdPercent, String audience);

    List<SpendingCapAlert> findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAt(
            Collection<String> statuses, OffsetDateTime now);
}
