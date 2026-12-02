package com.sauti.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sauti.auth.domain.PlatformAdmin;
import com.sauti.auth.domain.PlatformAdminRepository;
import com.sauti.billing.BillingLedgerService;
import com.sauti.notification.WorkspaceNotificationRepository;
import com.sauti.testsupport.TestAccounts;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.transaction.annotation.Transactional;

/** The business and Sauti's admins hear when a workspace reaches 80% and 100% of its monthly spending cap. */
@SpringBootTest(properties = "sauti.admin.emails=ops@sauti.test")
@Transactional
class SpendingCapAlertTest {
    @Autowired TestAccounts accounts;
    @Autowired PilotProvisioningPolicyService policies;
    @Autowired BillingLedgerService ledger;
    @Autowired SpendingCapAlertService service;
    @Autowired SpendingCapAlertRepository alerts;
    @Autowired org.thymeleaf.TemplateEngine templates;
    @Autowired WorkspaceNotificationRepository notifications;
    @Autowired PlatformAdminRepository platformAdmins;

    @Test
    void warnsBothAudiencesAtEightyPercentThenAtTheCapOnceEach() {
        var owner = accounts.owner("Cap Clinic", "cap-" + System.nanoTime() + "@example.com", "KE");
        var tenantId = owner.workspaceId();
        approve(tenantId, "50.00");

        spend(tenantId, "39.99");
        assertThat(service.check(tenantId)).isEmpty();

        spend(tenantId, "0.01"); // 40 of 50: 80%
        var warned = service.check(tenantId);
        assertThat(warned).extracting(SpendingCapAlert::getAudience)
                .containsExactlyInAnyOrder(SpendingCapAlert.BUSINESS, SpendingCapAlert.PLATFORM);
        assertThat(warned).extracting(SpendingCapAlert::getRecipientEmail)
                .containsExactlyInAnyOrder(owner.email(), "ops@sauti.test");
        assertThat(warned).allSatisfy(alert -> assertThat(alert.getThresholdPercent()).isEqualTo(80));
        assertThat(notifications.findTop50ByTenant_IdOrderByCreatedAtDesc(tenantId))
                .singleElement().satisfies(note -> {
                    assertThat(note.getType()).isEqualTo("billing.spending_cap_warning");
                    assertThat(note.getMessage()).contains("USD 40.00 of USD 50.00");
                });
        // Every scan checks again; nobody is told twice.
        assertThat(service.check(tenantId)).isEmpty();

        spend(tenantId, "10.00");
        assertThat(service.check(tenantId)).hasSize(2)
                .allSatisfy(alert -> assertThat(alert.reached()).isTrue());
        assertThat(service.check(tenantId)).isEmpty();
        assertThat(notifications.findTop50ByTenant_IdOrderByCreatedAtDesc(tenantId).get(0).getType())
                .isEqualTo("billing.spending_cap_reached");
    }

    @Test
    void everyPlatformAdminGetsTheirOwnEmailButNotOldWarnings() {
        var second = accounts.owner("Admin Co", "admin-" + System.nanoTime() + "@example.com", "KE");
        platformAdmins.save(new PlatformAdmin(second.userId(), java.time.OffsetDateTime.now()));
        var owner = accounts.owner("Team Clinic", "team-" + System.nanoTime() + "@example.com", "KE");
        var tenantId = owner.workspaceId();
        approve(tenantId, "10.00");
        spend(tenantId, "8.00");

        assertThat(service.check(tenantId)).filteredOn(alert -> SpendingCapAlert.PLATFORM.equals(alert.getAudience()))
                .extracting(SpendingCapAlert::getRecipientEmail)
                .containsExactlyInAnyOrder("ops@sauti.test", second.email().toLowerCase());

        // Someone made an admin after the 80% warning isn't sent it, but does hear about the cap.
        var third = accounts.owner("Late Admin", "late-" + System.nanoTime() + "@example.com", "KE");
        platformAdmins.save(new PlatformAdmin(third.userId(), java.time.OffsetDateTime.now()));
        assertThat(service.check(tenantId)).isEmpty();
        spend(tenantId, "2.00");
        assertThat(service.check(tenantId)).filteredOn(alert -> SpendingCapAlert.PLATFORM.equals(alert.getAudience()))
                .hasSize(3);
    }

    @Test
    void goingStraightPastTheCapSendsOnlyTheCapWarning() {
        var owner = accounts.owner("Jump Clinic", "jump-" + System.nanoTime() + "@example.com", "KE");
        var tenantId = owner.workspaceId();
        approve(tenantId, "10.00");
        spend(tenantId, "12.00");

        var warned = service.check(tenantId);

        assertThat(warned).hasSize(2).allSatisfy(alert -> assertThat(alert.getThresholdPercent()).isEqualTo(100));
        assertThat(alerts.findAll()).filteredOn(alert -> alert.getTenantId().equals(tenantId)
                        && alert.getThresholdPercent() == 80)
                .hasSize(2).allSatisfy(alert -> assertThat(alert.getStatus()).isEqualTo("skipped"));
        assertThat(notifications.findTop50ByTenant_IdOrderByCreatedAtDesc(tenantId)).hasSize(1);
    }

    @Test
    void raisingTheCapStartsTheWarningsAgain() {
        var owner = accounts.owner("Raise Clinic", "raise-" + System.nanoTime() + "@example.com", "KE");
        var tenantId = owner.workspaceId();
        approve(tenantId, "10.00");
        spend(tenantId, "10.00");
        assertThat(service.check(tenantId)).hasSize(2);

        approve(tenantId, "12.00"); // 10 of 12 is 83%
        assertThat(service.check(tenantId)).hasSize(2)
                .allSatisfy(alert -> assertThat(alert.getThresholdPercent()).isEqualTo(80));
    }

    @Test
    void pendingOrUncappedWorkspacesAreNotChecked() {
        var owner = accounts.owner("Pending Clinic", "pending-" + System.nanoTime() + "@example.com", "KE");
        spend(owner.workspaceId(), "100.00");
        assertThat(service.check(owner.workspaceId())).isEmpty();
        assertThat(service.cappedWorkspaces()).doesNotContain(owner.workspaceId());
    }

    @Test
    void emailsAreSentAndRetriedUntilTheyGoOut() {
        var owner = accounts.owner("Mail Clinic", "mail-" + System.nanoTime() + "@example.com", "KE");
        var tenantId = owner.workspaceId();
        approve(tenantId, "10.00");
        spend(tenantId, "10.00");
        service.check(tenantId);
        var mail = org.mockito.Mockito.mock(JavaMailSender.class);
        var worker = new SpendingCapAlertWorker(service, alerts, email(mail));
        when(mail.createMimeMessage()).thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));
        doThrow(new MailSendException("down")).when(mail).send(any(MimeMessage.class));

        worker.sendDue();
        assertThat(mine(tenantId)).filteredOn(alert -> alert.getThresholdPercent() == 100)
                .allSatisfy(alert -> assertThat(alert.getStatus()).isEqualTo("retrying"));

        org.mockito.Mockito.reset(mail);
        when(mail.createMimeMessage()).thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));
        alerts.findAll().stream().filter(alert -> alert.getTenantId().equals(tenantId))
                .forEach(alert -> org.springframework.test.util.ReflectionTestUtils.setField(
                        alert, "nextAttemptAt", java.time.OffsetDateTime.now().minusSeconds(1)));
        worker.sendDue();
        verify(mail, times(2)).send(any(MimeMessage.class));
        assertThat(mine(tenantId)).filteredOn(alert -> alert.getThresholdPercent() == 100)
                .allSatisfy(alert -> assertThat(alert.getStatus()).isEqualTo("sent"));
    }

    @Test
    void theEmailsSayWhatHappensAndWhereToGo() {
        var email = email(org.mockito.Mockito.mock(JavaMailSender.class));
        var month = java.time.LocalDate.of(2026, 12, 1);
        var business = new SpendingCapAlert(UUID.randomUUID(), month, 100, SpendingCapAlert.BUSINESS, "USD",
                new BigDecimal("50"), new BigDecimal("50.4"), "owner@example.com", "Bright Smile", false);
        var platform = new SpendingCapAlert(UUID.randomUUID(), month, 80, SpendingCapAlert.PLATFORM, "USD",
                new BigDecimal("50"), new BigDecimal("41"), "ops@sauti.test", "Bright Smile", false);

        assertThat(SpendingCapEmailService.subject(business)).isEqualTo("Your Sauti spending limit is reached");
        assertThat(email.render(business)).contains("USD 50.40", "USD 50.00", "1 January 2027", "/billing",
                "Calls already in progress are never cut off");
        assertThat(SpendingCapEmailService.subject(platform))
                .isEqualTo("Bright Smile has used 80% of its monthly spending cap");
        assertThat(email.render(platform)).contains("admin/workspaces", "USD 41.00");
    }

    @Test
    void capsAreSetInUsdOnly() {
        var owner = accounts.owner("Currency Clinic", "currency-" + System.nanoTime() + "@example.com", "KE");
        assertThatThrownBy(() -> policies.configure(owner.workspaceId(), "approved", "EUR", BigDecimal.TEN,
                true, true, true, false, null, "ops@sauti.test"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("USD");
    }

    private SpendingCapEmailService email(JavaMailSender mail) {
        return new SpendingCapEmailService(mail, templates, "noreply@sauti.test", "Sauti", "support@sauti.test",
                "https://sauti.uk", "https://admin.sauti.uk/admin/workspaces");
    }

    private void approve(UUID tenantId, String cap) {
        policies.configure(tenantId, "approved", "USD", new BigDecimal(cap), true, true, true, false, null,
                "ops@sauti.test");
    }

    private void spend(UUID tenantId, String amount) {
        ledger.recordProviderCost(tenantId, "voice_call_provider_cost", new BigDecimal(amount), "USD",
                "test-cost:" + UUID.randomUUID(), "call-" + UUID.randomUUID(), "Telnyx-confirmed provider cost",
                Map.of());
    }

    private java.util.List<SpendingCapAlert> mine(UUID tenantId) {
        return alerts.findAll().stream().filter(alert -> alert.getTenantId().equals(tenantId)).toList();
    }
}
