package com.sauti.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sauti.agent.Agent;
import com.sauti.call.Call;
import com.sauti.call.CallRepository;
import com.sauti.tenant.Tenant;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.javamail.JavaMailSender;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** FR10: the owner's email for a missed call or a transfer that didn't connect. */
class CallAlertEmailTest {
    private final Tenant tenant = new Tenant("Bright Smile Dental", "owner@example.com", "KE");
    private final Agent agent = new Agent(tenant, "Front desk", "Hello", "Prompt");

    @Test
    void aMissedCallEmailNamesTheCallerAndLinksToTheCall() throws Exception {
        var call = new Call(tenant, agent, "v3:email-1", "+254711111111", "inbound");
        call.markUnanswered("not_handled");
        var alert = new CallAlert(tenant.getId(), call.getId(), "missed", "not_handled", "Owner@Example.com",
                tenant.getBusinessName());
        var mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));

        new CallAlertEmailService(mailSender, templateEngine(), "noreply@sauti.uk", "Sauti", "support@sauti.uk",
                "https://sauti.uk/").send(alert, call);

        var sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(sent.capture());
        var message = sent.getValue();
        message.saveChanges();
        assertThat(message.getSubject()).isEqualTo("Missed call from +254711111111");
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo("owner@example.com");
        assertThat(html(message).replace("&#39;", "'"))
                .contains("You missed a call")
                .contains("Front desk couldn't answer +254711111111 in time")
                .contains("https://sauti.uk/calls?call=" + call.getId())
                .contains("Bright Smile Dental")
                .contains("turn these emails off in Settings");
    }

    @Test
    void aWorkspaceWideReasonSaysEveryCallIsTurnedAwayAndEmailsAtMostDaily() {
        var call = new Call(tenant, agent, "v3:email-2", null, "inbound");
        call.markUnanswered("billing_blocked");
        var alert = new CallAlert(tenant.getId(), call.getId(), "missed", "billing_blocked", "owner@example.com", "Clinic");

        var content = CallAlertEmailService.content(alert, call);

        assertThat(content.subject()).isEqualTo("Missed call from an unknown number");
        assertThat(content.body()).contains("calls are paused on your plan").contains("open Billing");
        assertThat(content.note()).contains("at most once a day");
    }

    @Test
    void aFailedTransferEmailSaysWhyAndPointsAtTheTransferNumber() {
        var call = new Call(tenant, agent, "v3:email-3", "+254700000009", "inbound");
        call.requestTransfer("+254799999999");
        call.markTransferResult("busy", null, "The team member's line was busy");
        var alert = new CallAlert(tenant.getId(), call.getId(), "transfer_failed", "busy", "owner@example.com", "Clinic");

        var content = CallAlertEmailService.content(alert, call);

        assertThat(content.subject()).isEqualTo("A caller asked for your team and wasn't put through");
        assertThat(content.body())
                .isEqualTo("+254700000009 asked Front desk to speak to a person, but the line was busy, so they weren't "
                        + "connected. Call them back when you can.");
        assertThat(content.note()).contains("transfer number");
    }

    @Test
    void theEmailIsRetriedUntilItGoesOut() {
        var alerts = mock(CallAlertRepository.class);
        var calls = mock(CallRepository.class);
        var email = mock(CallAlertEmailService.class);
        var service = new CallAlertService(alerts, calls, mock(WorkspaceNotificationService.class), email);
        var call = new Call(tenant, agent, "v3:email-4", "+254711111111", "inbound");
        var alert = new CallAlert(tenant.getId(), call.getId(), "missed", "not_handled", "owner@example.com", "Clinic");
        when(alerts.findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAt(any(), any())).thenReturn(List.of(alert));
        when(calls.findById(call.getId())).thenReturn(Optional.of(call));
        doThrow(new IllegalStateException("SMTP down")).when(email).send(alert, call);

        service.sendDue();

        assertThat(alert.getStatus()).isEqualTo("retrying");
        assertThat(alert.getLastError()).isEqualTo("SMTP down");

        org.mockito.Mockito.reset(email);
        service.sendDue();

        assertThat(alert.getStatus()).isEqualTo("sent");
    }

    @Test
    void anAlertWithoutARecipientIsNeverQueued() {
        var alert = new CallAlert(tenant.getId(), java.util.UUID.randomUUID(), "after_hours", "closed", null, "Clinic");

        assertThat(alert.getStatus()).isEqualTo("no_email");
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
