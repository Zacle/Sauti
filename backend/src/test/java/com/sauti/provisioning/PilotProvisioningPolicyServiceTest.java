package com.sauti.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sauti.billing.BillingLedgerService;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PilotProvisioningPolicyServiceTest {
    private final PilotProvisioningPolicyRepository policies = mock(PilotProvisioningPolicyRepository.class);
    private final BillingLedgerService ledger = mock(BillingLedgerService.class);
    private final PilotProvisioningPolicyService service = new PilotProvisioningPolicyService(policies, ledger);

    @Test
    void blocksManagedPilotsUntilCapabilityIsExplicitlyApproved() {
        var tenantId = UUID.randomUUID();
        when(policies.findByTenantId(tenantId)).thenReturn(Optional.of(new PilotProvisioningPolicy(tenantId)));
        assertThatThrownBy(() -> service.authorize(tenantId, "sms"))
                .isInstanceOf(ProviderUseBlockedException.class).hasMessageContaining("platform approval")
                .extracting("reason").isEqualTo("not_approved");
    }

    @Test
    void enforcesTheApprovedMonthlyBudgetBeforeProviderUse() {
        var tenantId = approved(new BigDecimal("10.00"));
        when(ledger.currentMonthDebitTotal(tenantId, "USD")).thenReturn(new BigDecimal("8.00"));

        service.authorize(tenantId, "phone_numbers", new BigDecimal("2.00"), "USD");
        assertThatThrownBy(() -> service.authorize(tenantId, "phone_numbers", new BigDecimal("2.01"), "USD"))
                .isInstanceOf(ProviderUseBlockedException.class).hasMessageContaining("monthly spending cap")
                .extracting("reason").isEqualTo("spending_cap_reached");
    }

    @Test
    void callsAndMessagesStopOnceSpendReachesTheCapExactly() {
        var tenantId = approved(new BigDecimal("10.00"));
        when(ledger.currentMonthDebitTotal(tenantId, "USD")).thenReturn(new BigDecimal("9.99"));
        service.authorize(tenantId, "live_calling");

        when(ledger.currentMonthDebitTotal(tenantId, "USD")).thenReturn(new BigDecimal("10.00"));
        assertThatThrownBy(() -> service.authorize(tenantId, "live_calling"))
                .isInstanceOf(ProviderUseBlockedException.class)
                .extracting("reason").isEqualTo("spending_cap_reached");
        assertThatThrownBy(() -> service.authorize(tenantId, "sms"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void zeroBudgetNeverAuthorizesPaidTrafficEvenWhenACapabilityIsChecked() {
        var tenantId = approved(BigDecimal.ZERO);
        assertThatThrownBy(() -> service.authorize(tenantId, "sms"))
                .isInstanceOf(ProviderUseBlockedException.class).hasMessageContaining("positive monthly pilot budget")
                .extracting("reason").isEqualTo("no_budget");
    }

    @Test
    void spendSummaryShowsWhatTheCapCountsAndWhatItCannot() {
        var tenantId = approved(new BigDecimal("10.00"));
        when(ledger.currentMonthSpend(tenantId)).thenReturn(Map.of(
                "USD", new BigDecimal("10.00"), "EUR", new BigDecimal("3.20"), "GBP", BigDecimal.ZERO));

        var spend = service.spend(tenantId);

        assertThat(spend.spent()).isEqualByComparingTo("10.00");
        assertThat(spend.capReached()).isTrue();
        assertThat(spend.otherCurrency()).containsOnlyKeys("EUR");
    }

    @Test
    void leavesLegacyUnmanagedWorkspacesUntouched() {
        var tenantId = UUID.randomUUID();
        when(policies.findByTenantId(tenantId)).thenReturn(Optional.empty());
        service.authorize(tenantId, "live_calling");
        assertThat(service.spend(tenantId)).isNull();
    }

    private UUID approved(BigDecimal budget) {
        var tenantId = UUID.randomUUID();
        var policy = new PilotProvisioningPolicy(tenantId);
        policy.configure("approved", "USD", budget, true, true, true, true,
                null, "admin@sauti.uk", java.time.OffsetDateTime.now());
        when(policies.findByTenantId(tenantId)).thenReturn(Optional.of(policy));
        return tenantId;
    }
}
