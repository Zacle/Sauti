package com.sauti.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sauti.call.Call;
import com.sauti.call.CallRepository;
import com.sauti.notification.WorkspaceNotificationService;
import com.sauti.tenant.Tenant;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.javamail.JavaMailSender;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** FR8 phase 2: a delivery that stops for good is reported once per tool per day, by bell and email. */
class PostCallFailureAlertTest {
    private final IntegrationFailureAlertRepository alerts = mock(IntegrationFailureAlertRepository.class);
    private final IntegrationDeliveryRepository deliveries = mock(IntegrationDeliveryRepository.class);
    private final CallRepository calls = mock(CallRepository.class);
    private final WorkspaceNotificationService notifications = mock(WorkspaceNotificationService.class);
    private final IntegrationFailureEmailService email = mock(IntegrationFailureEmailService.class);
    private final IntegrationFailureAlertService service = new IntegrationFailureAlertService(
            alerts, deliveries, calls, new IntegrationCatalog(), notifications, email);

    @Test
    void theFirstFailureOfTheDayRaisesABellNotificationAndQueuesAnEmail() {
        var delivery = failedDelivery("hubspot");
        when(alerts.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(service.deliveryFailed(delivery.getId())).isTrue();

        var saved = ArgumentCaptor.forClass(IntegrationFailureAlert.class);
        verify(alerts).save(saved.capture());
        var alert = saved.getValue();
        assertThat(alert.getProvider()).isEqualTo("hubspot");
        assertThat(alert.getProviderName()).isEqualTo("HubSpot");
        assertThat(alert.getAlertDay()).isEqualTo(LocalDate.now(ZoneOffset.UTC));
        assertThat(alert.getRecipientEmail()).isEqualTo("owner@example.com");
        assertThat(alert.getFailureReason()).contains("401");
        assertThat(alert.getStatus()).isEqualTo("pending");
        verify(notifications).integrationDeliveryFailed(any(Tenant.class), eq(alert.getId()), eq("hubspot"),
                eq("HubSpot"), eq(delivery.getCallId()), anyString());
    }

    @Test
    void aSecondFailureToTheSameToolOnTheSameDayStaysQuiet() {
        var delivery = failedDelivery("slack");
        when(alerts.existsByTenantIdAndProviderAndAlertDay(delivery.getTenantId(), "slack",
                LocalDate.now(ZoneOffset.UTC))).thenReturn(true);

        assertThat(service.deliveryFailed(delivery.getId())).isFalse();

        verify(alerts, never()).save(any());
        verify(notifications, never()).integrationDeliveryFailed(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aDeliveryThatIsStillBeingRetriedIsNotReported() {
        var delivery = delivery("slack");
        delivery.retry(503, "Provider returned HTTP 503");
        when(deliveries.findById(delivery.getId())).thenReturn(Optional.of(delivery));

        assertThat(service.deliveryFailed(delivery.getId())).isFalse();

        verify(alerts, never()).save(any());
    }

    @Test
    void theEmailIsRetriedUntilItGoesOut() {
        var alert = alert("salesforce", "Salesforce");
        when(alerts.findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAt(any(), any()))
                .thenReturn(List.of(alert));
        doThrow(new IllegalStateException("SMTP down")).when(email).send(alert);

        service.sendDue();

        assertThat(alert.getStatus()).isEqualTo("retrying");
        assertThat(alert.getLastError()).isEqualTo("SMTP down");

        org.mockito.Mockito.reset(email);
        service.sendDue();

        assertThat(alert.getStatus()).isEqualTo("sent");
        assertThat(alert.getSentAt()).isNotNull();
    }

    @Test
    void theEmailNamesTheToolTheReasonAndLinksToIntegrationsAndTheCall() throws Exception {
        var mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));
        var sender = new IntegrationFailureEmailService(mailSender, templateEngine(),
                "noreply@sauti.uk", "Sauti", "support@sauti.uk", "https://sauti.uk/");
        var alert = alert("hubspot", "HubSpot");

        sender.send(alert);

        var sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(sent.capture());
        var message = sent.getValue();
        message.saveChanges();
        assertThat(message.getSubject()).isEqualTo("Sauti couldn't send call results to HubSpot");
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo("owner@example.com");
        var html = html(message);
        assertThat(html)
                .contains("Call results didn&#39;t reach HubSpot")
                .contains("Provider returned HTTP 401")
                .contains("https://sauti.uk/dashboard/integrations")
                .contains("https://sauti.uk/calls?call=" + alert.getCallId())
                .contains("at most once a day");
    }

    // --- helpers -------------------------------------------------------------------------------

    private IntegrationDelivery failedDelivery(String provider) {
        var delivery = delivery(provider);
        delivery.failedPermanently(401, "Provider returned HTTP 401: token expired");
        when(deliveries.findById(delivery.getId())).thenReturn(Optional.of(delivery));
        var tenant = mock(Tenant.class);
        when(tenant.getEmail()).thenReturn("Owner@Example.com");
        when(tenant.getBusinessName()).thenReturn("Bright Smile Dental");
        var call = mock(Call.class);
        when(call.getTenant()).thenReturn(tenant);
        when(calls.findById(delivery.getCallId())).thenReturn(Optional.of(call));
        return delivery;
    }

    private static IntegrationDelivery delivery(String provider) {
        var tenantId = UUID.randomUUID();
        return new IntegrationDelivery(new PostCallJob(tenantId, UUID.randomUUID(), false),
                new AgentIntegration(tenantId, UUID.randomUUID(), provider));
    }

    private static IntegrationFailureAlert alert(String provider, String name) {
        var delivery = delivery(provider);
        delivery.failedPermanently(401, "Provider returned HTTP 401: token expired");
        return new IntegrationFailureAlert(delivery, LocalDate.now(ZoneOffset.UTC), name,
                "owner@example.com", "Bright Smile Dental");
    }

    private static SpringTemplateEngine templateEngine() {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode("HTML");
        resolver.setCharacterEncoding("UTF-8");
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return engine;
    }

    private static String html(Part part) throws Exception {
        if (part.isMimeType("text/html")) return (String) part.getContent();
        if (part.getContent() instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                var found = html(multipart.getBodyPart(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
