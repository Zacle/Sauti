package com.sauti.integration;

import jakarta.mail.MessagingException;
import java.time.format.DateTimeFormatter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/** The owner's email for an after-call delivery that stopped for good. */
@Service
public class IntegrationFailureEmailService {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM uuuu");

    private final JavaMailSender mailSender;
    private final TemplateEngine templateEngine;
    private final String fromEmail;
    private final String fromName;
    private final String replyToEmail;
    private final String dashboardBaseUrl;

    public IntegrationFailureEmailService(JavaMailSender mailSender, TemplateEngine templateEngine,
            @Value("${sauti.email.from:noreply@sauti.local}") String fromEmail,
            @Value("${sauti.email.from-name:Sauti}") String fromName,
            @Value("${sauti.email.reply-to:support@sauti.local}") String replyToEmail,
            @Value("${sauti.dashboard.base-url:https://sauti.uk}") String dashboardBaseUrl) {
        this.mailSender = mailSender;
        this.templateEngine = templateEngine;
        this.fromEmail = fromEmail;
        this.fromName = fromName;
        this.replyToEmail = replyToEmail;
        this.dashboardBaseUrl = dashboardBaseUrl.replaceAll("/+$", "");
    }

    public void send(IntegrationFailureAlert alert) {
        var subject = subject(alert);
        var context = new Context();
        context.setVariable("preheader", subject);
        context.setVariable("heading", "Call results didn't reach " + alert.getProviderName());
        context.setVariable("body", body(alert));
        context.setVariable("tool", alert.getProviderName());
        context.setVariable("reason", alert.getFailureReason() == null ? "No reason was given" : alert.getFailureReason());
        context.setVariable("workspace", alert.getBusinessName());
        context.setVariable("day", alert.getAlertDay().format(DAY));
        context.setVariable("integrationsUrl", dashboardBaseUrl + "/dashboard/integrations");
        context.setVariable("callUrl", dashboardBaseUrl + "/calls?call=" + alert.getCallId());
        var html = templateEngine.process("email/integration-failed", context);
        try {
            var message = mailSender.createMimeMessage();
            var helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(fromName + " <" + fromEmail + ">");
            helper.setReplyTo(replyToEmail);
            helper.setTo(alert.getRecipientEmail());
            helper.setSubject(subject);
            helper.setText(html, true);
            mailSender.send(message);
        } catch (MessagingException | MailException exception) {
            throw new IllegalStateException("Failed to send integration failure email", exception);
        }
    }

    static String subject(IntegrationFailureAlert alert) {
        return "Sauti couldn't send call results to " + alert.getProviderName();
    }

    static String body(IntegrationFailureAlert alert) {
        return "After a call for " + alert.getBusinessName() + ", Sauti couldn't send the results to "
                + alert.getProviderName() + " and has stopped trying. This usually means the connection needs "
                + "reconnecting or a setting is missing. Fix the cause, then open Integrations and use Send again "
                + "under After-call deliveries. We'll email you about " + alert.getProviderName()
                + " at most once a day.";
    }
}
