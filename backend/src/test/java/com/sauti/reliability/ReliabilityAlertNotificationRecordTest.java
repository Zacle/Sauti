package com.sauti.reliability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The alert email listener runs after the monitor's transaction commits. The "notified" mark it
 * writes must persist, otherwise the same open incident is emailed again on every poll.
 */
@SpringBootTest
class ReliabilityAlertNotificationRecordTest {
    @Autowired ReliabilityIncidentRepository incidents;
    @Autowired ReliabilityMonitoringService monitoring;
    @Autowired TransactionTemplate transactions;

    @Test
    void theNotifiedMarkSurvivesTheAfterCommitPhase() {
        var mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        var listener = new ReliabilityAlertEmailListener(mailSender, monitoring,
                "noreply@example.com", "Sauti", "ops@example.com", "http://localhost/admin/analytics");
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        var incident = new ReliabilityIncident("queue:test_" + System.nanoTime(), "critical",
                "1 exhausted item(s) require operator action", now);
        var event = new ReliabilityAlertRequested(incident.getId(), incident.getProvider(),
                incident.getSeverity(), incident.getSummary(), false, now);

        // Same phase as @TransactionalEventListener(AFTER_COMMIT) in production.
        transactions.executeWithoutResult(status -> {
            incidents.save(incident);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { listener.send(event); }
            });
        });

        verify(mailSender).send(any(MimeMessage.class));
        assertThat(incidents.findById(incident.getId()).orElseThrow().getNotifiedAt()).isNotNull();
    }
}
