package com.sauti.admin;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlatformAdminAuditService {
    private final PlatformAdminAuditRepository events;

    public PlatformAdminAuditService(PlatformAdminAuditRepository events) {
        this.events = events;
    }

    /** What each area filter on the audit page matches, by action prefix. */
    static final java.util.Map<String, String> AREAS = java.util.Map.of(
            "invitations", "demo.",
            "approvals", "pilot.provisioning_policy.",
            "readiness", "pilot.readiness",
            "allowances", "workspace.",
            "reliability", "reliability.",
            "launch", "platform.launch");

    public void record(String actorEmail, String action, String resourceType, String resourceId, String summary) {
        var text = summary == null ? null : summary.trim();
        if (text != null && text.length() > 500) text = text.substring(0, 499) + "…";
        events.save(new PlatformAdminAuditEvent(actorEmail, action, resourceType, resourceId, text));
    }

    /**
     * Newest first, optionally only one workspace's (or demo request's) events and only one area.
     * An unknown area is refused rather than silently showing everything.
     */
    @Transactional(readOnly = true)
    public Page<PlatformAdminAuditEvent> find(String resourceId, String area, int requestedPage, int requestedPageSize) {
        int page = Math.max(0, requestedPage);
        int size = Math.min(100, Math.max(10, requestedPageSize));
        var pageable = PageRequest.of(page, size);
        var resource = resourceId == null || resourceId.isBlank() ? null : resourceId.trim();
        String prefix = null;
        if (area != null && !area.isBlank()) {
            prefix = AREAS.get(area.trim());
            if (prefix == null) throw new IllegalArgumentException("Unknown audit area");
        }
        if (resource != null && prefix != null) {
            return events.findAllByResourceIdAndActionStartingWithOrderByCreatedAtDesc(resource, prefix, pageable);
        }
        if (resource != null) return events.findAllByResourceIdOrderByCreatedAtDesc(resource, pageable);
        if (prefix != null) return events.findAllByActionStartingWithOrderByCreatedAtDesc(prefix, pageable);
        return events.findAllByOrderByCreatedAtDesc(pageable);
    }
}
