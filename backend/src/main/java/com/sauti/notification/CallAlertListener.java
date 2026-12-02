package com.sauti.notification;

import com.sauti.call.CallNeedsAttention;
import com.sauti.dashboard.DashboardEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Raises call alerts once the change behind them is saved. It never throws, so an alert problem can't
 * disturb the call handling that published the event.
 */
@Component
class CallAlertListener {
    private static final Logger LOGGER = LoggerFactory.getLogger(CallAlertListener.class);

    private final CallAlertService service;
    private final DashboardEventPublisher dashboard;

    CallAlertListener(CallAlertService service, DashboardEventPublisher dashboard) {
        this.service = service;
        this.dashboard = dashboard;
    }

    /** {@code fallbackExecution}: a transfer that fails to start is saved outside any surrounding transaction. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void on(CallNeedsAttention event) {
        try {
            var tenantId = service.raise(event);
            if (tenantId != null) dashboard.notificationCreated(tenantId);
        } catch (RuntimeException exception) {
            // Most often a second "ended" event for the same call racing the first: the unique key held.
            LOGGER.info("Call alert not raised callId={} kind={}: {}", event.callId(), event.kind(),
                    exception.getClass().getSimpleName());
        }
    }
}
