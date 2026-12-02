package com.sauti.notification;

import com.sauti.call.Call;
import com.sauti.call.CallNeedsAttention;
import com.sauti.call.CallPipelineService;
import com.sauti.call.CallRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tells the business about calls that need a person (FR10): a bell notification and, for missed calls and
 * transfers that didn't connect, an email to the workspace owner. Each kind has its own workspace switches.
 *
 * <p>A missed call turned away for a workspace-wide reason (calls paused on the plan, live calling not
 * switched on) happens to every caller until it is fixed, so it is emailed at most once a day; each such
 * call still gets its own bell notification.
 */
@Service
public class CallAlertService {
    private static final Logger LOGGER = LoggerFactory.getLogger(CallAlertService.class);
    static final Set<String> WORKSPACE_WIDE_REASONS = Set.of("billing_blocked", "calling_not_allowed",
            "spending_cap_reached");
    static final Duration WORKSPACE_WIDE_EMAIL_GAP = Duration.ofHours(24);
    private static final Set<String> FAILED_TRANSFERS = Set.of("busy", "no_answer", "canceled", "failed");
    private static final Set<String> PHONE = Set.of("inbound", "outbound");

    private final CallAlertRepository alerts;
    private final CallRepository calls;
    private final WorkspaceNotificationService notifications;
    private final CallAlertEmailService email;

    public CallAlertService(CallAlertRepository alerts, CallRepository calls,
                            WorkspaceNotificationService notifications, CallAlertEmailService email) {
        this.alerts = alerts;
        this.calls = calls;
        this.notifications = notifications;
        this.email = email;
    }

    /**
     * Records the alert for this call and kind, unless it exists already, the call doesn't (or no longer)
     * qualify, or the workspace turned both of its switches off. Runs in its own transaction.
     *
     * @return the workspace when a bell notification was added, so the console can be told; otherwise null
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID raise(CallNeedsAttention event) {
        var call = calls.findById(event.callId()).orElse(null);
        if (call == null || !qualifies(call, event.kind())) return null;
        if (alerts.existsByCallIdAndKind(call.getId(), event.kind())) return null;
        var tenant = call.getTenant();
        var inBell = switch (event.kind()) {
            case CallNeedsAttention.MISSED -> tenant.isConsoleMissedCallAlertsEnabled();
            case CallNeedsAttention.TRANSFER_FAILED -> tenant.isConsoleTransferAlertsEnabled();
            default -> tenant.isConsoleAfterHoursAlertsEnabled();
        };
        var byEmail = switch (event.kind()) {
            case CallNeedsAttention.MISSED -> tenant.isEmailMissedCallAlertsEnabled();
            case CallNeedsAttention.TRANSFER_FAILED -> tenant.isEmailTransferAlertsEnabled();
            default -> false;
        };
        if (!inBell && !byEmail) return null;
        var reason = reason(call, event.kind());
        var alert = new CallAlert(tenant.getId(), call.getId(), event.kind(), reason,
                byEmail ? tenant.getEmail() : null, tenant.getBusinessName());
        if (byEmail && CallNeedsAttention.MISSED.equals(event.kind()) && WORKSPACE_WIDE_REASONS.contains(reason)
                && alerts.existsByTenantIdAndKindAndReasonAndStatusNotAndCreatedAtAfter(tenant.getId(),
                        event.kind(), reason, CallAlert.NO_EMAIL, OffsetDateTime.now().minus(WORKSPACE_WIDE_EMAIL_GAP))) {
            alert.noEmail();
        }
        alerts.saveAndFlush(alert);
        if (!inBell) return null;
        notifications.callNeedsAttention(call, event.kind(), reason);
        return tenant.getId();
    }

    /** Checks the call itself, so a stray or replayed event can't alert about a call that went fine. */
    static boolean qualifies(Call call, String kind) {
        return switch (kind) {
            case CallNeedsAttention.MISSED -> "inbound".equals(call.getDirection())
                    && "unanswered".equals(call.getOutcome());
            case CallNeedsAttention.TRANSFER_FAILED -> PHONE.contains(call.getDirection())
                    && FAILED_TRANSFERS.contains(call.getTransferStatus());
            case CallNeedsAttention.AFTER_HOURS -> CallPipelineService.isAfterHoursMessageOrClosedCall(call)
                    && !"unanswered".equals(call.getOutcome());
            default -> false;
        };
    }

    private static String reason(Call call, String kind) {
        return switch (kind) {
            case CallNeedsAttention.MISSED -> call.getFailureReason();
            case CallNeedsAttention.TRANSFER_FAILED -> call.getTransferStatus();
            default -> call.getAgent().getAfterHoursBehavior();
        };
    }

    @Scheduled(fixedDelayString = "${sauti.notifications.call-alert-email-delay-ms:15000}")
    @Transactional
    public void sendDue() {
        var due = alerts.findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAt(
                List.of(CallAlert.PENDING, CallAlert.RETRYING), OffsetDateTime.now());
        for (var alert : due) {
            var call = calls.findById(alert.getCallId()).orElse(null);
            if (call == null) {
                alert.noEmail();
            } else {
                try {
                    email.send(alert, call);
                    alert.sent();
                } catch (RuntimeException exception) {
                    LOGGER.warn("Call alert {} email failed: {}", alert.getId(), exception.getMessage());
                    alert.retry(exception.getMessage());
                }
            }
            alerts.save(alert);
        }
    }
}
