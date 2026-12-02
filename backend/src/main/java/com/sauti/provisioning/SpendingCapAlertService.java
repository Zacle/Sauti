package com.sauti.provisioning;

import com.sauti.auth.application.AccountQueries;
import com.sauti.billing.BillingLedgerService;
import com.sauti.notification.WorkspaceNotificationService;
import com.sauti.tenant.TenantRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Warns when an approved workspace reaches 80% and 100% of its monthly spending cap: the business by a bell
 * notification and an email to the workspace owner, every platform admin (accounts with the admin
 * role and the configured bootstrap admin emails) by an email each. Each warning goes out once per month and cap amount, so raising the cap starts them again.
 *
 * <p>Checking twice never warns twice: an alert that exists is not recreated, and the table's unique key
 * backs that up. A threshold passed together with a higher one (0% to 100% in one call) is recorded as
 * skipped, so only the higher warning is sent.
 */
@Service
public class SpendingCapAlertService {
    static final int[] THRESHOLDS = {80, 100};

    private final PilotProvisioningPolicyRepository policies;
    private final BillingLedgerService ledger;
    private final TenantRepository tenants;
    private final SpendingCapAlertRepository alerts;
    private final WorkspaceNotificationService notifications;
    private final AccountQueries accounts;

    public SpendingCapAlertService(PilotProvisioningPolicyRepository policies, BillingLedgerService ledger,
                                   TenantRepository tenants, SpendingCapAlertRepository alerts,
                                   WorkspaceNotificationService notifications, AccountQueries accounts) {
        this.policies = policies;
        this.ledger = ledger;
        this.tenants = tenants;
        this.alerts = alerts;
        this.notifications = notifications;
        this.accounts = accounts;
    }

    /** Approved workspaces with a positive cap. */
    @Transactional(readOnly = true)
    public List<UUID> cappedWorkspaces() {
        return policies.findAllByStatusAndMonthlyBudgetGreaterThan("approved", BigDecimal.ZERO).stream()
                .map(PilotProvisioningPolicy::getTenantId).toList();
    }

    /** Records any threshold the workspace has newly reached; returns the alerts whose emails are due. */
    @Transactional
    public List<SpendingCapAlert> check(UUID tenantId) {
        var policy = policies.findByTenantId(tenantId).orElse(null);
        if (policy == null || !"approved".equals(policy.getStatus()) || policy.getMonthlyBudget().signum() <= 0) {
            return List.of();
        }
        var tenant = tenants.findById(tenantId).orElse(null);
        if (tenant == null) return List.of();
        var cap = policy.getMonthlyBudget();
        var spent = ledger.currentMonthSpend(tenantId).getOrDefault(policy.getCurrency(), BigDecimal.ZERO);
        var reached = 0;
        for (var threshold : THRESHOLDS) {
            if (spent.multiply(BigDecimal.valueOf(100)).compareTo(cap.multiply(BigDecimal.valueOf(threshold))) >= 0) {
                reached = threshold;
            }
        }
        if (reached == 0) return List.of();
        var month = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1);
        var created = new ArrayList<SpendingCapAlert>();
        List<String> admins = null;
        for (var threshold : THRESHOLDS) {
            if (threshold > reached) break;
            // The business row marks the threshold as handled for this month and cap. The admins' rows, one per
            // admin, are written in the same pass, so an admin added later isn't sent old warnings.
            if (alerts.existsByTenantIdAndCapMonthAndCapAmountAndThresholdPercentAndAudience(
                    tenantId, month, cap, threshold, SpendingCapAlert.BUSINESS)) continue;
            var skipped = threshold < reached;
            var business = alerts.save(new SpendingCapAlert(tenantId, month, threshold, SpendingCapAlert.BUSINESS,
                    policy.getCurrency(), cap, spent, tenant.getEmail(), tenant.getBusinessName(), skipped));
            if (admins == null) admins = List.copyOf(accounts.platformAdminEmails());
            var adminRows = new ArrayList<SpendingCapAlert>();
            // With no admin at all, one skipped row records that nobody could be told.
            for (var admin : admins.isEmpty() ? java.util.Collections.<String>singletonList(null) : admins) {
                adminRows.add(alerts.save(new SpendingCapAlert(tenantId, month, threshold, SpendingCapAlert.PLATFORM,
                        policy.getCurrency(), cap, spent, admin, tenant.getBusinessName(), skipped)));
            }
            if (skipped) continue;
            notifications.spendingCapThresholdReached(tenant, business.getId(), threshold, spent, cap,
                    policy.getCurrency());
            if ("pending".equals(business.getStatus())) created.add(business);
            adminRows.stream().filter(row -> "pending".equals(row.getStatus())).forEach(created::add);
        }
        return created;
    }
}
