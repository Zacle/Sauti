package com.sauti.admin;

import com.sauti.admin.AdminDtos.DemoRequestItem;
import com.sauti.admin.AdminDtos.DemoRequestPage;
import com.sauti.admin.AdminDtos.Overview;
import com.sauti.admin.AdminDtos.CustomerCallItem;
import com.sauti.admin.AdminDtos.CustomerDetail;
import com.sauti.admin.AdminDtos.CustomerItem;
import com.sauti.admin.AdminDtos.CustomerPage;
import com.sauti.admin.AdminDtos.WorkspaceItem;
import com.sauti.admin.AdminDtos.WorkspacePage;
import com.sauti.admin.AdminDtos.PlatformAnalytics;
import com.sauti.admin.AdminDtos.DailyActivity;
import com.sauti.admin.AdminDtos.CostTotal;
import com.sauti.admin.AdminDtos.DailyCost;
import com.sauti.admin.AdminDtos.UnpricedUsage;
import com.sauti.admin.AdminDtos.ProviderHealth;
import com.sauti.agent.AgentRepository;
import com.sauti.billing.PlatformCostInsightsService;
import com.sauti.calendar.BookingRepository;
import com.sauti.call.CallRepository;
import com.sauti.demo.DemoRequestRepository;
import com.sauti.demo.PilotInvitationDtos.InvitationIssued;
import com.sauti.demo.PilotInvitationService;
import com.sauti.demo.PilotInvitationRepository;
import com.sauti.integration.PlatformIntegrationHealthService;
import com.sauti.tenant.TenantRepository;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sauti.provisioning.PilotProvisioningPolicyService;
import com.sauti.provisioning.PilotReadinessService;
import org.springframework.context.ApplicationEventPublisher;
import com.sauti.demo.DemoRequestRejected;
import com.sauti.webanalytics.PublicWebAnalyticsService;

@Service
public class AdminService {
    private final TenantRepository tenants;
    private final CallRepository calls;
    private final BookingRepository bookings;
    private final AgentRepository agents;
    private final DemoRequestRepository demoRequests;
    private final PilotInvitationService invitations;
    private final PlatformCostInsightsService costInsights;
    private final PlatformIntegrationHealthService integrationHealth;
    private final PilotInvitationRepository invitationRepository;
    private final PlatformAdminAuditService audit;
    private final PilotProvisioningPolicyService provisioningPolicies;
    private final ApplicationEventPublisher events;
    private final PilotReadinessService pilotReadiness;
    private final PublicWebAnalyticsService webAnalytics;
    private final com.sauti.billing.WorkspaceUsageService usage;

    public AdminService(TenantRepository tenants, CallRepository calls, BookingRepository bookings,
                        AgentRepository agents,
                        DemoRequestRepository demoRequests, PilotInvitationService invitations,
                        PlatformCostInsightsService costInsights,
                        PlatformIntegrationHealthService integrationHealth,
                        PilotInvitationRepository invitationRepository,
                        PlatformAdminAuditService audit,
                        PilotProvisioningPolicyService provisioningPolicies,
                        ApplicationEventPublisher events,
                        PilotReadinessService pilotReadiness,
                        PublicWebAnalyticsService webAnalytics,
                        com.sauti.billing.WorkspaceUsageService usage) {
        this.usage = usage;
        this.tenants = tenants;
        this.calls = calls;
        this.bookings = bookings;
        this.agents = agents;
        this.demoRequests = demoRequests;
        this.invitations = invitations;
        this.costInsights = costInsights;
        this.integrationHealth = integrationHealth;
        this.invitationRepository = invitationRepository;
        this.audit = audit;
        this.provisioningPolicies = provisioningPolicies;
        this.events = events;
        this.pilotReadiness = pilotReadiness;
        this.webAnalytics = webAnalytics;
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        return new Overview(tenants.count(), calls.count(), bookings.count(), calls.countDistinctCustomerNumbers(),
                demoRequests.countByStatus("new"), demoRequests.countByStatus("invited"),
                demoRequests.countByStatus("activated"), provisioningPolicies.countByStatus("pending"),
                spendWatch());
    }

    /** Approved workspaces close to (80%+) or at their monthly cap, or spending in a currency the cap can't count. */
    private java.util.List<AdminDtos.SpendWatchItem> spendWatch() {
        var capped = provisioningPolicies.capped();
        if (capped.isEmpty()) return java.util.List.of();
        var names = new java.util.HashMap<UUID, String>();
        tenants.findAllById(capped.stream().map(com.sauti.provisioning.PilotProvisioningPolicy::getTenantId).toList())
                .forEach(tenant -> names.put(tenant.getId(), tenant.getBusinessName()));
        var result = new ArrayList<AdminDtos.SpendWatchItem>();
        for (var policy : capped) {
            var spend = provisioningPolicies.spend(policy);
            var percent = percentUsed(spend.spent(), policy.getMonthlyBudget());
            if (percent < 80 && spend.otherCurrency().isEmpty()) continue;
            result.add(new AdminDtos.SpendWatchItem(policy.getTenantId(),
                    names.getOrDefault(policy.getTenantId(), "Unknown workspace"), policy.getCurrency(),
                    policy.getMonthlyBudget(), spend.spent(), percent, spend.capReached(), spend.otherCurrency()));
        }
        result.sort(Comparator.comparingInt(AdminDtos.SpendWatchItem::percentUsed).reversed());
        return result;
    }

    static int percentUsed(java.math.BigDecimal spent, java.math.BigDecimal budget) {
        if (budget == null || budget.signum() <= 0) return 0;
        return spent.multiply(java.math.BigDecimal.valueOf(100))
                .divide(budget, 0, java.math.RoundingMode.FLOOR).min(java.math.BigDecimal.valueOf(999)).intValue();
    }

    /** The audit log, newest first, with each event's workspace or demo request named. */
    @Transactional(readOnly = true)
    public AdminDtos.AuditPage auditLog(String workspaceId, String area, int page, int pageSize) {
        var result = audit.find(workspaceId, area, page, pageSize);
        var events = result.getContent();
        var labels = new java.util.HashMap<String, String>();
        var workspaceIds = ids(events, "workspace");
        if (!workspaceIds.isEmpty()) tenants.findAllById(workspaceIds)
                .forEach(tenant -> labels.put(tenant.getId().toString(), tenant.getBusinessName()));
        var requestIds = ids(events, "demo_request");
        if (!requestIds.isEmpty()) demoRequests.findAllById(requestIds)
                .forEach(request -> labels.put(request.getId().toString(), request.getBusinessName()));
        var items = events.stream().map(event -> new AdminDtos.AuditItem(
                event.getId(), event.getActorEmail(), event.getAction(), event.getResourceType(),
                event.getResourceId(), labels.get(event.getResourceId()), event.getSummary(),
                event.getCreatedAt())).toList();
        return new AdminDtos.AuditPage(items, result.getTotalElements(), result.getNumber(), result.getSize());
    }

    private static java.util.List<UUID> ids(java.util.List<PlatformAdminAuditEvent> events, String type) {
        var result = new java.util.LinkedHashSet<UUID>();
        for (var event : events) {
            if (!type.equals(event.getResourceType())) continue;
            try {
                result.add(UUID.fromString(event.getResourceId()));
            } catch (IllegalArgumentException notAnId) {
                // Older events may name something other than an id; they keep their raw reference.
            }
        }
        return java.util.List.copyOf(result);
    }

    @Transactional(readOnly = true)
    public DemoRequestPage demoRequests(int requestedPage, int requestedPageSize) {
        int page = Math.max(0, requestedPage);
        int size = Math.min(100, Math.max(10, requestedPageSize));
        var result = demoRequests.findAllByOrderByCreatedAtDesc(PageRequest.of(page, size));
        var ids = result.getContent().stream().map(com.sauti.demo.DemoRequest::getId).toList();
        var invitationByRequest = invitationRepository.findAllByDemoRequestIdIn(ids).stream()
                .collect(java.util.stream.Collectors.toMap(com.sauti.demo.PilotInvitation::getDemoRequestId,
                        invitation -> new AdminDtos.InvitationState(invitation.getId(), invitation.getDeliveryStatus(),
                                invitation.getDeliveryAttempts(), invitation.getLastDeliveryAttemptAt(),
                                invitation.getSentAt(), invitation.getLastDeliveryError(), invitation.getExpiresAt(),
                                invitation.getRevokedAt(), invitation.getAcceptedAt())));
        return new DemoRequestPage(result.getContent().stream()
                .map(request -> DemoRequestItem.from(request, invitationByRequest.get(request.getId()))).toList(),
                result.getTotalElements(), page, size);
    }

    @Transactional
    public InvitationIssued invite(UUID requestId, String actor) {
        var issued = invitations.issue(requestId);
        audit.record(actor, "demo.invitation.issued", "demo_request", requestId.toString(),
                "Pilot invitation issued");
        return issued;
    }

    @Transactional
    public InvitationIssued resendInvitation(UUID requestId, String actor) {
        var issued = invitations.resend(requestId);
        audit.record(actor, "demo.invitation.resent", "demo_request", requestId.toString(),
                "Invitation token rotated and email resent");
        return issued;
    }

    @Transactional
    public void revokeInvitation(UUID requestId, String actor) {
        invitations.revoke(requestId);
        audit.record(actor, "demo.invitation.revoked", "demo_request", requestId.toString(),
                "Pilot invitation revoked");
    }

    @Transactional
    public DemoRequestItem reject(UUID requestId, String reason, String actor) {
        var request = demoRequests.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Demo request not found"));
        invitations.revokeForRejection(requestId);
        request.reject(reason, OffsetDateTime.now(ZoneOffset.UTC));
        events.publishEvent(new DemoRequestRejected(request));
        audit.record(actor, "demo.request.rejected", "demo_request", requestId.toString(),
                "Demo request rejected: " + safeSummary(reason));
        return DemoRequestItem.from(request, invitationState(requestId));
    }

    @Transactional
    public DemoRequestItem updateDemoOperations(UUID requestId, String assignedTo, String internalNotes,
                                                 String actor) {
        var request = demoRequests.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Demo request not found"));
        request.updateOperations(assignedTo, internalNotes);
        audit.record(actor, "demo.request.operations_updated", "demo_request", requestId.toString(),
                "Assignment and internal notes updated");
        return DemoRequestItem.from(request, invitationState(requestId));
    }

    @Transactional(readOnly = true)
    public WorkspacePage workspaces(String requestedQuery, int requestedPage, int requestedPageSize) {
        var page = page(requestedPage);
        var size = pageSize(requestedPageSize);
        var result = tenants.searchForPlatformAdmin(query(requestedQuery), PageRequest.of(page, size));
        var items = result.getContent().stream().map(this::item).toList();
        return new WorkspacePage(items, result.getTotalElements(), page, size);
    }

    @Transactional(readOnly = true)
    public WorkspaceItem workspace(UUID tenantId) {
        var tenant = tenants.findById(tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found"));
        return item(tenant);
    }

    private WorkspaceItem item(com.sauti.tenant.Tenant tenant) {
        var tenantId = tenant.getId();
        var current = usage.current(tenant);
        return new WorkspaceItem(tenantId, tenant.getBusinessName(), tenant.getEmail(),
                tenant.getCountryCode(), tenant.getPlan(), tenant.getStatus(), current.usedMinutes(),
                current.includedMinutes(), tenant.getExtraMinutes(), current.usedMessages(),
                current.includedMessages(), tenant.getExtraMessages(), current.trial(),
                agents.countByTenantId(tenantId), calls.countByTenantId(tenantId),
                bookings.countByTenantId(tenantId), calls.countDistinctCustomerNumbersByTenantId(tenantId),
                pilotPolicy(tenantId), tenant.getCreatedAt());
    }

    /**
     * Sets the minutes and messages added to a workspace's allowance: to the one-off trial total, or to
     * each paid cycle. Replaces any earlier grant; 0 removes it; null leaves that part as it is.
     */
    @Transactional
    public WorkspaceItem setExtraAllowance(UUID tenantId, AdminDtos.ExtraAllowanceRequest request, String actor) {
        var tenant = tenants.findById(tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found"));
        var reason = request.reason() == null ? "" : request.reason().trim();
        if (reason.isBlank()) throw new IllegalArgumentException("Say why the extra allowance is granted");
        if (request.minutes() == null && request.messages() == null) {
            throw new IllegalArgumentException("Set extra minutes, extra messages, or both");
        }
        if (reason.length() > 200) throw new IllegalArgumentException("Keep the reason under 200 characters");
        var changes = new java.util.ArrayList<String>();
        if (request.minutes() != null && request.minutes() != tenant.getExtraMinutes()) {
            changes.add("minutes " + tenant.getExtraMinutes() + " → " + request.minutes());
            tenant.setExtraMinutes(request.minutes());
        }
        if (request.messages() != null && request.messages() != tenant.getExtraMessages()) {
            changes.add("messages " + tenant.getExtraMessages() + " → " + request.messages());
            tenant.setExtraMessages(request.messages());
        }
        tenants.save(tenant);
        if (!changes.isEmpty()) {
            audit.record(actor, "workspace.extra_allowance.updated", "workspace", tenantId.toString(),
                    "Extra " + String.join(", ", changes) + ": " + reason);
        }
        return item(tenant);
    }

    @Transactional
    public WorkspaceItem configurePilotPolicy(UUID tenantId, AdminDtos.ConfigurePilotPolicy request, String actor) {
        tenants.findById(tenantId).orElseThrow(() -> new IllegalArgumentException("Workspace not found"));
        var before = PolicySnapshot.of(provisioningPolicies.find(tenantId));
        var policy = provisioningPolicies.configure(tenantId, request.status(), request.currency(),
                request.monthlyBudget(), request.phoneNumbersApproved(), request.liveCallingApproved(),
                request.smsApproved(), request.whatsappApproved(), request.notes(), actor);
        var changes = before.changesTo(PolicySnapshot.of(policy));
        audit.record(actor, "pilot.provisioning_policy.updated", "workspace", tenantId.toString(),
                changes.isEmpty() ? "Approvals and spending cap saved with no changes"
                        : String.join("; ", changes));
        return workspace(tenantId);
    }

    @Transactional(readOnly = true)
    public AdminDtos.PilotReadinessItem pilotReadiness(UUID tenantId) {
        return pilotReadiness.get(tenantId);
    }

    @Transactional
    public AdminDtos.PilotReadinessItem updatePilotReadiness(UUID tenantId,
                                                              AdminDtos.UpdatePilotReadiness request,
                                                              String actor) {
        var result = pilotReadiness.update(tenantId, request, actor);
        audit.record(actor, "pilot.readiness.updated", "workspace", tenantId.toString(),
                result.readyForLaunch() ? "Pilot launch readiness approved" : "Pilot readiness review updated");
        return result;
    }

    @Transactional(readOnly = true)
    public CustomerPage customers(String requestedQuery, int requestedPage, int requestedPageSize) {
        var normalized = query(requestedQuery).toLowerCase(Locale.ROOT);
        var matching = calls.findPlatformCustomerSummaries().stream()
                .filter(row -> normalized.isBlank()
                        || row.getPhone().toLowerCase(Locale.ROOT).contains(normalized)
                        || row.getBusinessName().toLowerCase(Locale.ROOT).contains(normalized))
                .toList();
        var page = page(requestedPage);
        var size = pageSize(requestedPageSize);
        var from = (int) Math.min((long) page * size, matching.size());
        var to = Math.min(from + size, matching.size());
        var items = matching.subList(from, to).stream().map(row -> new CustomerItem(
                row.getTenantId(), row.getBusinessName(), row.getPhone(), row.getCallCount(), row.getLastContactAt()
        )).toList();
        return new CustomerPage(items, matching.size(), page, size);
    }

    @Transactional(readOnly = true)
    public CustomerDetail customer(UUID tenantId, String phone) {
        var normalizedPhone = phone == null ? "" : phone.trim();
        if (normalizedPhone.isBlank()) throw new IllegalArgumentException("Customer phone is required");
        var tenant = tenants.findById(tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found"));
        var recent = calls.findTop25ByTenantIdAndCallerNumberOrderByStartedAtDesc(tenantId, normalizedPhone);
        if (recent.isEmpty()) throw new IllegalArgumentException("Customer not found");
        var callItems = recent.stream().map(call -> new CustomerCallItem(
                call.getId(), call.getAgent().getName(), call.getDirection(), call.getOutcome(),
                call.getLanguageDetected(), call.getDurationSeconds(), call.getStartedAt()
        )).toList();
        return new CustomerDetail(tenantId, tenant.getBusinessName(), normalizedPhone,
                calls.countByTenantIdAndCallerNumber(tenantId, normalizedPhone), recent.get(0).getStartedAt(), callItems);
    }

    @Transactional(readOnly = true)
    public PlatformAnalytics analytics(int requestedDays) {
        var days = requestedDays == 7 || requestedDays == 90 ? requestedDays : 30;
        var today = LocalDate.now(ZoneOffset.UTC);
        var from = today.minusDays(days - 1L).atStartOfDay().atOffset(ZoneOffset.UTC);
        var to = today.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC);
        var activity = dailyActivity(from, to);
        var cost = costInsights.snapshot(from);
        var providers = providerHealth(integrationHealth.snapshot(from), cost.reconciliation());
        return new PlatformAnalytics(days, from, to, activity,
                cost.costTotals().stream().map(item -> new CostTotal(
                        item.currency(), item.costBasis(), item.category(), item.amount())).toList(),
                cost.dailyCosts().stream().map(item -> new DailyCost(
                        item.date(), item.currency(), item.amount())).toList(),
                cost.unpricedUsage().stream().map(item -> new UnpricedUsage(
                        item.category(), item.unit(), item.quantity())).toList(),
                providers, webAnalytics.snapshot(from, to), OffsetDateTime.now(ZoneOffset.UTC));
    }

    private java.util.List<DailyActivity> dailyActivity(OffsetDateTime from, OffsetDateTime to) {
        var callsByDay = calls.findAllByStartedAtBetweenOrderByStartedAtAsc(from, to).stream()
                .collect(java.util.stream.Collectors.groupingBy(call ->
                        call.getStartedAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDate()));
        var result = new ArrayList<DailyActivity>();
        for (var date = from.toLocalDate(); date.isBefore(to.toLocalDate()); date = date.plusDays(1)) {
            var daily = callsByDay.getOrDefault(date, java.util.List.of());
            var failed = daily.stream().filter(call -> java.util.Set.of(
                    "failed", "busy", "no_answer", "canceled").contains(call.getOutcome())).count();
            var completed = daily.stream().filter(call -> call.getEndedAt() != null && !java.util.Set.of(
                    "failed", "busy", "no_answer", "canceled", "active").contains(call.getOutcome())).count();
            var duration = daily.stream().map(call -> call.getDurationSeconds() == null ? 0 : call.getDurationSeconds())
                    .mapToLong(Integer::longValue).sum();
            var activeWorkspaces = daily.stream().map(call -> call.getTenant().getId()).distinct().count();
            result.add(new DailyActivity(date.toString(), daily.size(), completed, failed, duration, activeWorkspaces));
        }
        return result;
    }

    private java.util.List<ProviderHealth> providerHealth(
            java.util.List<PlatformIntegrationHealthService.ProviderHealth> integrations,
            java.util.List<PlatformCostInsightsService.ReconciliationHealth> reconciliations) {
        Map<String, ProviderAccumulator> providers = new LinkedHashMap<>();
        integrations.forEach(item -> providers.computeIfAbsent(item.provider(), ProviderAccumulator::new)
                .integration(item));
        reconciliations.forEach(item -> providers.computeIfAbsent(item.provider(), ProviderAccumulator::new)
                .reconciliation(item));
        return providers.values().stream().map(ProviderAccumulator::response)
                .sorted(Comparator.comparing(ProviderHealth::provider)).toList();
    }

    private static final class ProviderAccumulator {
        private final String provider;
        private String status = "unknown";
        private long configuredConnections;
        private long connectionErrors;
        private long deliveryAttempts;
        private long delivered;
        private long retryingDeliveries;
        private long failedDeliveries;
        private long pendingCosts;
        private long retryingCosts;
        private long reconciledCosts;
        private long estimatedCosts;
        private long unavailableCosts;
        private OffsetDateTime lastActivityAt;

        private ProviderAccumulator(String provider) { this.provider = provider; }
        private ProviderAccumulator integration(PlatformIntegrationHealthService.ProviderHealth item) {
            status = worse(status, item.status()); configuredConnections = item.configuredConnections();
            connectionErrors = item.connectionErrors(); deliveryAttempts = item.deliveryAttempts();
            delivered = item.delivered(); retryingDeliveries = item.retrying(); failedDeliveries = item.failed();
            lastActivityAt = item.lastActivityAt(); return this;
        }
        private ProviderAccumulator reconciliation(PlatformCostInsightsService.ReconciliationHealth item) {
            pendingCosts = item.pending(); retryingCosts = item.retrying(); reconciledCosts = item.reconciled();
            estimatedCosts = item.estimated(); unavailableCosts = item.unavailable();
            var costStatus = unavailableCosts > 0 ? "attention"
                    : pendingCosts + retryingCosts > 0 ? "degraded"
                    : reconciledCosts + estimatedCosts > 0 ? "healthy" : "unknown";
            status = worse(status, costStatus); return this;
        }
        private ProviderHealth response() {
            return new ProviderHealth(provider, status, configuredConnections, connectionErrors,
                    deliveryAttempts, delivered, retryingDeliveries, failedDeliveries, pendingCosts,
                    retryingCosts, reconciledCosts, estimatedCosts, unavailableCosts, lastActivityAt);
        }
        private static String worse(String left, String right) {
            var order = java.util.List.of("unknown", "healthy", "degraded", "attention");
            return order.indexOf(left) >= order.indexOf(right) ? left : right;
        }
    }

    private int page(int requested) {
        return Math.max(0, requested);
    }

    private int pageSize(int requested) {
        return Math.min(100, Math.max(10, requested));
    }

    private String query(String requested) {
        return requested == null ? "" : requested.trim();
    }

    private AdminDtos.InvitationState invitationState(UUID requestId) {
        return invitationRepository.findByDemoRequestId(requestId).map(invitation ->
                new AdminDtos.InvitationState(invitation.getId(), invitation.getDeliveryStatus(),
                        invitation.getDeliveryAttempts(), invitation.getLastDeliveryAttemptAt(),
                        invitation.getSentAt(), invitation.getLastDeliveryError(), invitation.getExpiresAt(),
                        invitation.getRevokedAt(), invitation.getAcceptedAt())).orElse(null);
    }

    private String safeSummary(String value) {
        var normalized = value == null ? "" : value.trim().replaceAll("[\\r\\n]+", " ");
        return normalized.substring(0, Math.min(300, normalized.length()));
    }

    private AdminDtos.PilotPolicyItem pilotPolicy(UUID tenantId) {
        var policy = provisioningPolicies.find(tenantId);
        if (policy == null) return null;
        var spend = provisioningPolicies.spend(policy);
        return new AdminDtos.PilotPolicyItem(policy.getStatus(), policy.getCurrency(),
                policy.getMonthlyBudget(), policy.isPhoneNumbersApproved(), policy.isLiveCallingApproved(),
                policy.isSmsApproved(), policy.isWhatsappApproved(), policy.getApprovedBy(),
                policy.getApprovedAt(), policy.getNotes(), spend.spent(), spend.otherCurrency(),
                spend.capReached());
    }

    /** A policy's values before or after a save, so the audit log says exactly what changed. */
    record PolicySnapshot(String status, String currency, java.math.BigDecimal budget, boolean phoneNumbers,
                          boolean liveCalling, boolean sms, boolean whatsapp, String notes) {
        static PolicySnapshot of(com.sauti.provisioning.PilotProvisioningPolicy policy) {
            if (policy == null) {
                return new PolicySnapshot("none", "USD", java.math.BigDecimal.ZERO, false, false, false, false, null);
            }
            return new PolicySnapshot(policy.getStatus(), policy.getCurrency(), policy.getMonthlyBudget(),
                    policy.isPhoneNumbersApproved(), policy.isLiveCallingApproved(), policy.isSmsApproved(),
                    policy.isWhatsappApproved(), policy.getNotes());
        }

        java.util.List<String> changesTo(PolicySnapshot after) {
            var changes = new ArrayList<String>();
            if (!status.equals(after.status)) changes.add("Status " + status + " → " + after.status);
            if (!currency.equals(after.currency) || budget.compareTo(after.budget) != 0) {
                changes.add("Monthly cap " + money(currency, budget) + " → " + money(after.currency, after.budget));
            }
            capability(changes, "Phone numbers", phoneNumbers, after.phoneNumbers);
            capability(changes, "Live calling", liveCalling, after.liveCalling);
            capability(changes, "SMS", sms, after.sms);
            capability(changes, "WhatsApp", whatsapp, after.whatsapp);
            if (!java.util.Objects.equals(notes, after.notes)) changes.add("Notes updated");
            return changes;
        }

        private static void capability(java.util.List<String> changes, String label, boolean before, boolean after) {
            if (before != after) changes.add(label + (after ? " allowed" : " not allowed"));
        }

        private static String money(String currency, java.math.BigDecimal amount) {
            return currency + " " + amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
        }
    }
}
