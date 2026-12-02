package com.sauti.provisioning;

import java.time.OffsetDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Runs the spending cap checks and sends their emails, with retries. */
@Service
public class SpendingCapAlertWorker {
    private static final Logger LOGGER = LoggerFactory.getLogger(SpendingCapAlertWorker.class);

    private final SpendingCapAlertService service;
    private final SpendingCapAlertRepository alerts;
    private final SpendingCapEmailService email;

    public SpendingCapAlertWorker(SpendingCapAlertService service, SpendingCapAlertRepository alerts,
                                  SpendingCapEmailService email) {
        this.service = service;
        this.alerts = alerts;
        this.email = email;
    }

    /**
     * Every capped workspace, each in its own transaction so one failure doesn't hold up the others. Costs
     * reach the ledger when Telnyx confirms them (usually within a minute of a call ending), so a two-minute
     * scan warns within a few minutes of the spend.
     */
    @Scheduled(fixedDelayString = "${sauti.provisioning.cap-alert-scan-delay-ms:120000}",
            initialDelayString = "${sauti.provisioning.cap-alert-scan-initial-delay-ms:60000}")
    public void scan() {
        for (var tenantId : service.cappedWorkspaces()) {
            try {
                service.check(tenantId);
            } catch (RuntimeException exception) {
                LOGGER.warn("Spending cap check failed for workspace {}: {}", tenantId, exception.getMessage());
            }
        }
    }

    @Scheduled(fixedDelayString = "${sauti.provisioning.cap-alert-email-delay-ms:15000}")
    @Transactional
    public void sendDue() {
        var due = alerts.findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAt(
                List.of("pending", "retrying"), OffsetDateTime.now());
        for (var alert : due) {
            try {
                email.send(alert);
                alert.sent();
            } catch (RuntimeException exception) {
                LOGGER.warn("Spending cap alert {} email failed: {}", alert.getId(), exception.getMessage());
                alert.retry(exception.getMessage());
            }
            alerts.save(alert);
        }
    }
}
