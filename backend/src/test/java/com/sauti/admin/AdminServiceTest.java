package com.sauti.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sauti.calendar.BookingRepository;
import com.sauti.call.CallRepository;
import com.sauti.agent.AgentRepository;
import com.sauti.demo.DemoRequestRepository;
import com.sauti.demo.PilotInvitationService;
import com.sauti.demo.PilotInvitationRepository;
import com.sauti.tenant.Tenant;
import com.sauti.tenant.TenantRepository;
import com.sauti.billing.PlatformCostInsightsService;
import com.sauti.integration.PlatformIntegrationHealthService;
import com.sauti.provisioning.PilotProvisioningPolicy;
import com.sauti.provisioning.PilotProvisioningPolicyService;
import com.sauti.provisioning.PilotProvisioningPolicyService.SpendSummary;
import com.sauti.provisioning.PilotReadinessService;
import com.sauti.webanalytics.PublicWebAnalyticsService;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.junit.jupiter.api.Test;

class AdminServiceTest {
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final CallRepository calls = mock(CallRepository.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final DemoRequestRepository requests = mock(DemoRequestRepository.class);
    private final PlatformAdminAuditService audit = mock(PlatformAdminAuditService.class);
    private final PilotProvisioningPolicyService policies = mock(PilotProvisioningPolicyService.class);
    private final com.sauti.billing.WorkspaceUsageService usage = mock(com.sauti.billing.WorkspaceUsageService.class);
    private final AdminService service = new AdminService(tenants, calls, bookings, mock(AgentRepository.class),
            requests,
            mock(PilotInvitationService.class), mock(PlatformCostInsightsService.class),
            mock(PlatformIntegrationHealthService.class), mock(PilotInvitationRepository.class),
            audit, policies,
            mock(ApplicationEventPublisher.class), mock(PilotReadinessService.class),
            mock(PublicWebAnalyticsService.class), usage);

    @Test
    void aggregatesPlatformCountsWithoutTenantScopedEndpoints() {
        when(tenants.count()).thenReturn(4L);
        when(calls.count()).thenReturn(46L);
        when(calls.countDistinctCustomerNumbers()).thenReturn(19L);
        when(bookings.count()).thenReturn(12L);
        when(requests.countByStatus("new")).thenReturn(3L);
        when(requests.countByStatus("invited")).thenReturn(2L);
        when(requests.countByStatus("activated")).thenReturn(1L);
        when(policies.countByStatus("pending")).thenReturn(5L);

        var overview = service.overview();

        assertThat(overview.workspaces()).isEqualTo(4);
        assertThat(overview.customers()).isEqualTo(19);
        assertThat(overview.calls()).isEqualTo(46);
        assertThat(overview.newDemoRequests()).isEqualTo(3);
        assertThat(overview.pendingApprovals()).isEqualTo(5);
        assertThat(overview.spendWatch()).isEmpty();
    }

    @Test
    void theOverviewListsWorkspacesNearOrAtTheirCapAndSpendTheCapCannotCount() {
        var atCap = policy("100.00");
        var near = policy("100.00");
        var quiet = policy("100.00");
        var foreign = policy("100.00");
        when(policies.capped()).thenReturn(List.of(quiet, near, atCap, foreign));
        when(policies.spend(atCap)).thenReturn(new SpendSummary(new BigDecimal("104.20"), Map.of(), true));
        when(policies.spend(near)).thenReturn(new SpendSummary(new BigDecimal("80.00"), Map.of(), false));
        when(policies.spend(quiet)).thenReturn(new SpendSummary(new BigDecimal("79.99"), Map.of(), false));
        when(policies.spend(foreign)).thenReturn(new SpendSummary(BigDecimal.ONE,
                Map.of("EUR", new BigDecimal("12.00")), false));
        var named = tenant(atCap.getTenantId(), "Bright Smile");
        when(tenants.findAllById(any())).thenReturn(List.of(named));

        var watch = service.overview().spendWatch();

        assertThat(watch).extracting(AdminDtos.SpendWatchItem::percentUsed).containsExactly(104, 80, 1);
        assertThat(watch.get(0).businessName()).isEqualTo("Bright Smile");
        assertThat(watch.get(0).capReached()).isTrue();
        assertThat(watch.get(2).otherCurrencySpend()).containsKey("EUR");
    }

    @Test
    void savingApprovalsRecordsExactlyWhatChanged() {
        var tenantId = UUID.randomUUID();
        var before = new PilotProvisioningPolicy(tenantId);
        var after = new PilotProvisioningPolicy(tenantId);
        after.configure("approved", "USD", new BigDecimal("50"), false, true, false, true, null,
                "admin@sauti.uk", OffsetDateTime.now());
        var workspace = tenant(tenantId, "Bright Smile");
        when(tenants.findById(tenantId)).thenReturn(Optional.of(workspace));
        when(policies.find(tenantId)).thenReturn(before, after);
        when(policies.configure(eq(tenantId), anyString(), anyString(), any(), anyBoolean(), anyBoolean(),
                anyBoolean(), anyBoolean(), any(), anyString())).thenReturn(after);
        when(policies.spend(any(PilotProvisioningPolicy.class)))
                .thenReturn(new SpendSummary(BigDecimal.ZERO, Map.of(), false));

        when(usage.current(any(Tenant.class))).thenReturn(
                new com.sauti.billing.WorkspaceUsageService.Usage(true, 60, 0, 0, null, null));

        service.configurePilotPolicy(tenantId, new AdminDtos.ConfigurePilotPolicy(
                "approved", "USD", new BigDecimal("50"), false, true, false, true, null), "admin@sauti.uk");

        verify(audit).record("admin@sauti.uk", "pilot.provisioning_policy.updated", "workspace",
                tenantId.toString(),
                "Status pending → approved; Monthly cap USD 0.00 → USD 50.00; Live calling allowed; WhatsApp allowed");
    }

    @Test
    void theAuditLogNamesTheWorkspaceEachEventIsAbout() {
        var tenantId = UUID.randomUUID();
        var event = new PlatformAdminAuditEvent("admin@sauti.uk", "pilot.provisioning_policy.updated",
                "workspace", tenantId.toString(), "Status pending → approved");
        when(audit.find(tenantId.toString(), "approvals", 0, 50))
                .thenReturn(new PageImpl<>(List.of(event), PageRequest.of(0, 50), 1));
        var workspace = tenant(tenantId, "Bright Smile");
        when(tenants.findAllById(List.of(tenantId))).thenReturn(List.of(workspace));

        var page = service.auditLog(tenantId.toString(), "approvals", 0, 50);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.events().get(0).resourceLabel()).isEqualTo("Bright Smile");
    }

    private PilotProvisioningPolicy policy(String budget) {
        var policy = new PilotProvisioningPolicy(UUID.randomUUID());
        policy.configure("approved", "USD", new BigDecimal(budget), true, true, true, true, null,
                "admin@sauti.uk", OffsetDateTime.now());
        return policy;
    }

    private Tenant tenant(UUID id, String name) {
        var tenant = mock(Tenant.class);
        when(tenant.getId()).thenReturn(id);
        when(tenant.getBusinessName()).thenReturn(name);
        return tenant;
    }
}
