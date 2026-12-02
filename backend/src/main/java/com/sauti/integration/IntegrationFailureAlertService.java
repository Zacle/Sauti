package com.sauti.integration;

import com.sauti.call.CallRepository;
import com.sauti.notification.WorkspaceNotificationService;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tells the workspace when an after-call delivery stops for good: one bell notification and one email per
 * tool per day (UTC), so a broken integration doesn't flood the owner. Every failure stays listed under
 * After-call deliveries, where it can be sent again.
 */
@Service
public class IntegrationFailureAlertService {
    private static final Logger LOGGER = LoggerFactory.getLogger(IntegrationFailureAlertService.class);

    private final IntegrationFailureAlertRepository alerts;
    private final IntegrationDeliveryRepository deliveries;
    private final CallRepository calls;
    private final IntegrationCatalog catalog;
    private final WorkspaceNotificationService notifications;
    private final IntegrationFailureEmailService email;

    public IntegrationFailureAlertService(IntegrationFailureAlertRepository alerts,
                                          IntegrationDeliveryRepository deliveries,
                                          CallRepository calls,
                                          IntegrationCatalog catalog,
                                          WorkspaceNotificationService notifications,
                                          IntegrationFailureEmailService email) {
        this.alerts = alerts;
        this.deliveries = deliveries;
        this.calls = calls;
        this.catalog = catalog;
        this.notifications = notifications;
        this.email = email;
    }

    /**
     * Records the alert for a delivery that has just stopped, unless that tool already alerted today.
     * Runs in its own transaction, after the delivery's failure is saved, so a problem here never undoes it.
     *
     * @return true when a new alert was raised
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean deliveryFailed(UUID deliveryId) {
        var delivery = deliveries.findById(deliveryId).orElse(null);
        if (delivery == null || !"failed".equals(delivery.getStatus())) return false;
        var today = LocalDate.now(ZoneOffset.UTC);
        if (alerts.existsByTenantIdAndProviderAndAlertDay(delivery.getTenantId(), delivery.getProvider(), today)) {
            return false;
        }
        var call = calls.findById(delivery.getCallId()).orElse(null);
        if (call == null) return false;
        var tenant = call.getTenant();
        var recipient = tenant.getEmail();
        if (recipient == null || recipient.isBlank()) return false;
        var alert = alerts.save(new IntegrationFailureAlert(delivery, today, providerName(delivery.getProvider()),
                recipient, tenant.getBusinessName()));
        notifications.integrationDeliveryFailed(tenant, alert.getId(), alert.getProvider(), alert.getProviderName(),
                alert.getCallId(), alert.getFailureReason());
        return true;
    }

    @Scheduled(fixedDelayString = "${sauti.integrations.failure-alert-email-delay-ms:15000}")
    @Transactional
    public void sendDue() {
        var due = alerts.findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAt(
                List.of("pending", "retrying"), OffsetDateTime.now());
        for (var alert : due) {
            try {
                email.send(alert);
                alert.sent();
            } catch (RuntimeException exception) {
                LOGGER.warn("Integration failure alert {} email failed: {}", alert.getId(), exception.getMessage());
                alert.retry(exception.getMessage());
            }
            alerts.save(alert);
        }
    }

    private String providerName(String provider) {
        try {
            return catalog.require(provider).name();
        } catch (IllegalArgumentException unknown) {
            return provider;
        }
    }
}
