package com.sauti.provisioning;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PilotProvisioningPolicyRepository extends JpaRepository<PilotProvisioningPolicy, UUID> {
    Optional<PilotProvisioningPolicy> findByTenantId(UUID tenantId);
    java.util.List<PilotProvisioningPolicy> findAllByStatusAndMonthlyBudgetGreaterThan(String status, java.math.BigDecimal budget);
    long countByStatus(String status);
}
