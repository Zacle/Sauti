package com.sauti.provisioning;

import jakarta.mail.MessagingException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/** The spending cap warning email: to the workspace owner, or to Sauti's admins. */
@Service
public class SpendingCapEmailService {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM uuuu");

    private final JavaMailSender mailSender;
    private final TemplateEngine templateEngine;
    private final String fromEmail;
    private final String fromName;
    private final String replyToEmail;
    private final String dashboardBaseUrl;
    private final String adminWorkspacesUrl;

    public SpendingCapEmailService(JavaMailSender mailSender, TemplateEngine templateEngine,
            @Value("${sauti.email.from:noreply@sauti.local}") String fromEmail,
            @Value("${sauti.email.from-name:Sauti}") String fromName,
            @Value("${sauti.email.reply-to:support@sauti.local}") String replyToEmail,
            @Value("${sauti.dashboard.base-url:https://sauti.uk}") String dashboardBaseUrl,
            @Value("${sauti.admin.workspaces-url:https://admin.sauti.uk/admin/workspaces}") String adminWorkspacesUrl) {
        this.mailSender = mailSender;
        this.templateEngine = templateEngine;
        this.fromEmail = fromEmail;
        this.fromName = fromName;
        this.replyToEmail = replyToEmail;
        this.dashboardBaseUrl = dashboardBaseUrl.replaceAll("/+$", "");
        this.adminWorkspacesUrl = adminWorkspacesUrl;
    }

    public void send(SpendingCapAlert alert) {
        var html = render(alert);
        try {
            var message = mailSender.createMimeMessage();
            var helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(fromName + " <" + fromEmail + ">");
            helper.setReplyTo(replyToEmail);
            helper.setTo(alert.getRecipientEmail());
            helper.setSubject(subject(alert));
            helper.setText(html, true);
            mailSender.send(message);
        } catch (MessagingException | MailException exception) {
            throw new IllegalStateException("Failed to send spending cap email", exception);
        }
    }

    String render(SpendingCapAlert alert) {
        var platform = SpendingCapAlert.PLATFORM.equals(alert.getAudience());
        var context = new Context();
        context.setVariable("preheader", subject(alert));
        context.setVariable("heading", heading(alert));
        context.setVariable("body", body(alert));
        context.setVariable("tone", alert.reached() ? "danger" : "warning");
        context.setVariable("statusLabel", alert.reached() ? "Limit reached" : "Getting close");
        context.setVariable("workspace", alert.getBusinessName());
        context.setVariable("spent", money(alert.getCurrency(), alert.getSpentAmount()));
        context.setVariable("cap", money(alert.getCurrency(), alert.getCapAmount()));
        context.setVariable("resets", resets(alert));
        context.setVariable("actionUrl", platform ? adminWorkspacesUrl : dashboardBaseUrl + "/billing");
        context.setVariable("actionLabel", platform ? "Open workspaces" : "Open Billing");
        context.setVariable("note", platform
                ? "Raise the cap in the workspace's Approvals and spending cap panel if the business should keep going."
                : "Calls already in progress are never cut off. Reply to this email to ask for a higher limit.");
        return templateEngine.process("email/spending-cap", context);
    }

    static String subject(SpendingCapAlert alert) {
        if (SpendingCapAlert.PLATFORM.equals(alert.getAudience())) {
            return alert.getBusinessName() + (alert.reached() ? " reached its monthly spending cap"
                    : " has used " + alert.getThresholdPercent() + "% of its monthly spending cap");
        }
        return alert.reached() ? "Your Sauti spending limit is reached"
                : "You've used " + alert.getThresholdPercent() + "% of your Sauti spending limit";
    }

    static String heading(SpendingCapAlert alert) {
        if (SpendingCapAlert.PLATFORM.equals(alert.getAudience())) return subject(alert);
        return alert.reached() ? "New calls and messages are paused"
                : alert.getThresholdPercent() + "% of this month's spending limit is used";
    }

    static String body(SpendingCapAlert alert) {
        var spent = money(alert.getCurrency(), alert.getSpentAmount());
        var cap = money(alert.getCurrency(), alert.getCapAmount());
        if (SpendingCapAlert.PLATFORM.equals(alert.getAudience())) {
            return alert.getBusinessName() + " has spent " + spent + " of its " + cap + " cap this month. "
                    + (alert.reached()
                    ? "New calls, messages and number purchases are refused until " + resets(alert)
                            + " or until the cap is raised."
                    : "Paid use stops when the cap is reached.");
        }
        return alert.getBusinessName() + " has spent " + spent + " of its " + cap
                + " monthly limit for calls and messages. "
                + (alert.reached()
                ? "Sauti won't answer new calls or send new messages until " + resets(alert)
                        + ", unless the limit is raised."
                : "When the limit is reached, new calls and messages stop until " + resets(alert) + ".");
    }

    static String resets(SpendingCapAlert alert) {
        return alert.getCapMonth().plusMonths(1).format(DAY);
    }

    static String money(String currency, BigDecimal amount) {
        return currency + " " + amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
