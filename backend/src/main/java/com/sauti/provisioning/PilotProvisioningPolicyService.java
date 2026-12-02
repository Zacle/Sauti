package com.sauti.provisioning;

import com.sauti.billing.BillingLedgerService;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PilotProvisioningPolicyService {
    private final PilotProvisioningPolicyRepository policies;
    private final BillingLedgerService ledger;
    public PilotProvisioningPolicyService(PilotProvisioningPolicyRepository policies, BillingLedgerService ledger) {
        this.policies = policies; this.ledger = ledger;
    }

    @Transactional
    public PilotProvisioningPolicy ensurePending(UUID tenantId) {
        return policies.findByTenantId(tenantId).orElseGet(() -> policies.save(new PilotProvisioningPolicy(tenantId)));
    }

    @Transactional(readOnly = true)
    public PilotProvisioningPolicy find(UUID tenantId) { return policies.findByTenantId(tenantId).orElse(null); }

    @Transactional
    public PilotProvisioningPolicy configure(UUID tenantId, String status, String currency, BigDecimal budget,
            boolean phoneNumbers, boolean liveCalling, boolean sms, boolean whatsapp, String notes, String actor) {
        var policy = ensurePending(tenantId);
        policy.configure(status, currency, budget, phoneNumbers, liveCalling, sms, whatsapp, notes,
                actor, OffsetDateTime.now(ZoneOffset.UTC));
        return policy;
    }

    @Transactional(readOnly = true)
    public void authorize(UUID tenantId, String capability) { authorize(tenantId, capability, BigDecimal.ZERO, null); }

    @Transactional(readOnly = true)
    public void authorize(UUID tenantId, String capability, BigDecimal estimatedAmount, String estimatedCurrency) {
        var policy = policies.findByTenantId(tenantId).orElse(null);
        if (policy == null) return; // Existing workspaces remain unchanged; invited pilots are always managed.
        if (!policy.permits(capability)) {
            throw new ProviderUseBlockedException("not_approved",
                    label(capability) + " requires platform approval for this pilot workspace");
        }
        if (policy.getMonthlyBudget().signum() <= 0) {
            throw new ProviderUseBlockedException("no_budget",
                    "A positive monthly pilot budget is required for paid provider operations");
        }
        if (estimatedCurrency != null && !policy.getCurrency().equalsIgnoreCase(estimatedCurrency)) {
            throw new ProviderUseBlockedException("currency_mismatch",
                    "Provider charge currency does not match the approved pilot budget");
        }
        var spent = ledger.currentMonthDebitTotal(tenantId, policy.getCurrency());
        var estimate = estimatedAmount == null ? BigDecimal.ZERO : estimatedAmount.max(BigDecimal.ZERO);
        // With a known price the charge must fit in what is left. Calls and messages are priced only
        // after they end, so they may start only while some of the cap is still unspent.
        var over = estimate.signum() > 0
                ? spent.add(estimate).compareTo(policy.getMonthlyBudget()) > 0
                : spent.compareTo(policy.getMonthlyBudget()) >= 0;
        if (over) {
            throw new ProviderUseBlockedException("spending_cap_reached",
                    "This workspace has reached its monthly spending cap");
        }
    }

    /** This month's spend against the cap, for platform admins. Null when the workspace has no policy. */
    @Transactional(readOnly = true)
    public SpendSummary spend(UUID tenantId) {
        var policy = policies.findByTenantId(tenantId).orElse(null);
        return policy == null ? null : spend(policy);
    }

    @Transactional(readOnly = true)
    public SpendSummary spend(PilotProvisioningPolicy policy) {
        var byCurrency = ledger.currentMonthSpend(policy.getTenantId());
        var spent = byCurrency.getOrDefault(policy.getCurrency(), BigDecimal.ZERO);
        var other = new java.util.TreeMap<String, BigDecimal>();
        byCurrency.forEach((currency, amount) -> {
            if (!currency.equals(policy.getCurrency()) && amount.signum() != 0) other.put(currency, amount);
        });
        var budget = policy.getMonthlyBudget();
        var capReached = budget.signum() > 0 && spent.compareTo(budget) >= 0;
        return new SpendSummary(spent, java.util.Map.copyOf(other), capReached);
    }

    /** Approved workspaces with a positive cap: the ones whose spend is worth watching. */
    @Transactional(readOnly = true)
    public java.util.List<PilotProvisioningPolicy> capped() {
        return policies.findAllByStatusAndMonthlyBudgetGreaterThan("approved", BigDecimal.ZERO);
    }

    @Transactional(readOnly = true)
    public long countByStatus(String status) { return policies.countByStatus(status); }

    /**
     * @param spent         this month's spend in the cap's currency
     * @param otherCurrency spend in other currencies, which the cap cannot count
     */
    public record SpendSummary(BigDecimal spent, java.util.Map<String, BigDecimal> otherCurrency, boolean capReached) { }

    private String label(String value) { return value.replace('_', ' '); }
}
