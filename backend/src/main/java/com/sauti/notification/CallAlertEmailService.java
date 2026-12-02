package com.sauti.notification;

import com.sauti.call.Call;
import com.sauti.call.CallNeedsAttention;
import jakarta.mail.MessagingException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/** The owner's email for a missed call or a transfer that didn't connect. */
@Service
public class CallAlertEmailService {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM uuuu, h:mm a", Locale.ENGLISH);

    private final JavaMailSender mailSender;
    private final TemplateEngine templateEngine;
    private final String fromEmail;
    private final String fromName;
    private final String replyToEmail;
    private final String dashboardBaseUrl;

    public CallAlertEmailService(JavaMailSender mailSender, TemplateEngine templateEngine,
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

    record Content(String subject, String heading, String body, String note) { }

    public void send(CallAlert alert, Call call) {
        var content = content(alert, call);
        var context = new Context();
        context.setVariable("preheader", content.subject());
        context.setVariable("heading", content.heading());
        context.setVariable("body", content.body());
        context.setVariable("note", content.note());
        context.setVariable("caller", caller(call));
        context.setVariable("agent", call.getAgent().getName());
        context.setVariable("when", when(call));
        context.setVariable("workspace", alert.getBusinessName());
        context.setVariable("callUrl", dashboardBaseUrl + "/calls?call=" + call.getId());
        var html = templateEngine.process("email/call-alert", context);
        try {
            var message = mailSender.createMimeMessage();
            var helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(fromName + " <" + fromEmail + ">");
            helper.setReplyTo(replyToEmail);
            helper.setTo(alert.getRecipientEmail());
            helper.setSubject(content.subject());
            helper.setText(html, true);
            mailSender.send(message);
        } catch (MessagingException | MailException exception) {
            throw new IllegalStateException("Failed to send call alert email", exception);
        }
    }

    static Content content(CallAlert alert, Call call) {
        var caller = caller(call);
        var agent = call.getAgent().getName();
        if (CallNeedsAttention.TRANSFER_FAILED.equals(alert.getKind())) {
            var why = switch (alert.getReason() == null ? "" : alert.getReason()) {
                case "busy" -> "the line was busy";
                case "no_answer" -> "nobody answered";
                case "canceled" -> "the transfer ended before anyone answered";
                default -> "the call couldn't be put through";
            };
            return new Content(
                    "A caller asked for your team and wasn't put through",
                    "A transfer didn't connect",
                    caller + " asked " + agent + " to speak to a person, but " + why
                            + ", so they weren't connected. Call them back when you can.",
                    "Check that the transfer number on the agent's Routing settings reaches someone during opening hours.");
        }
        var reason = alert.getReason() == null ? "" : alert.getReason();
        var body = switch (reason) {
            case "billing_blocked" -> "Sauti couldn't answer a call from " + caller
                    + " because calls are paused on your plan. Call them back, and open Billing to turn calls back on.";
            case "calling_not_allowed" -> "Sauti couldn't answer a call from " + caller
                    + " because live calls aren't switched on for this workspace yet. Call them back.";
            case "spending_cap_reached" -> "Sauti couldn't answer a call from " + caller
                    + " because this workspace has reached its monthly spending limit. Call them back, "
                    + "and contact Sauti to raise the limit.";
            case "agent_unavailable" -> agent + " couldn't start when " + caller
                    + " called, so nobody answered. Call them back.";
            default -> agent + " couldn't answer " + caller + " in time, so nobody answered. Call them back.";
        };
        var note = CallAlertService.WORKSPACE_WIDE_REASONS.contains(reason)
                ? "Every call is turned away until this is fixed. We'll email about it at most once a day; "
                        + "each missed call is listed in your console."
                : "The call is listed in your console with the caller's number.";
        return new Content(
                "Missed call from " + caller,
                "You missed a call",
                body,
                note);
    }

    static String caller(Call call) {
        var number = call.getCallerNumber();
        return number == null || number.isBlank() ? "an unknown number" : number;
    }

    private static String when(Call call) {
        ZoneId zone;
        try {
            zone = ZoneId.of(call.getAgent().getTimezone());
        } catch (RuntimeException invalid) {
            zone = ZoneId.of("UTC");
        }
        return call.getStartedAt().atZoneSameInstant(zone).format(WHEN) + " (" + zone.getId().replace('_', ' ') + ")";
    }
}
