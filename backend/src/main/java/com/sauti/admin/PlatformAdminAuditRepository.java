package com.sauti.admin;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface PlatformAdminAuditRepository extends JpaRepository<PlatformAdminAuditEvent, UUID> {
    Page<PlatformAdminAuditEvent> findAllByOrderByCreatedAtDesc(Pageable pageable);
    Page<PlatformAdminAuditEvent> findAllByResourceIdOrderByCreatedAtDesc(String resourceId, Pageable pageable);
    Page<PlatformAdminAuditEvent> findAllByActionStartingWithOrderByCreatedAtDesc(String action, Pageable pageable);
    Page<PlatformAdminAuditEvent> findAllByResourceIdAndActionStartingWithOrderByCreatedAtDesc(
            String resourceId, String action, Pageable pageable);
}
