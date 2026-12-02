package com.sauti.notification;

import com.sauti.shared.Auditable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;

/**
 * One alert for one call (FR10): a missed call, a transfer that didn't connect, or an after-hours call. The
 * unique (call, kind) key makes a call alert once. The row is also the email's retry queue.
 *
 * <p>Status: {@code pending} or {@code retrying} until the email goes out, then {@code sent}; {@code failed}
 * after the last attempt. {@code no_email} when no email is due: the kind is bell-only, the email switch is
 * off, or the same workspace-wide cause was already emailed today.
 */
@Entity
@Table(name = "call_alerts")
public class CallAlert extends Auditable {
    static final String PENDING = "pending";
    static final String RETRYING = "retrying";
    static final String NO_EMAIL = "no_email";

    @Id private UUID id;
    @Column(nullable = false) private UUID tenantId;
    @Column(nullable = false) private UUID callId;
    @Column(nullable = false, length = 30) private String kind;
    @Column(length = 40) private String reason;
    @Column(length = 254) private String recipientEmail;
    @Column(nullable = false, length = 200) private String businessName;
    @Column(nullable = false, length = 20) private String status;
    @Column(nullable = false) private int attempts;
    @Column(nullable = false) private OffsetDateTime nextAttemptAt;
    @Column(length = 1000) private String lastError;
    private OffsetDateTime sentAt;

    protected CallAlert() { }

    CallAlert(UUID tenantId, UUID callId, String kind, String reason, String recipientEmail, String businessName) {
        this.id = UUID.randomUUID();
        this.tenantId = tenantId;
        this.callId = callId;
        this.kind = kind;
        this.reason = reason == null ? null : reason.substring(0, Math.min(40, reason.length()));
        var email = recipientEmail == null ? "" : recipientEmail.trim().toLowerCase(Locale.ROOT);
        this.recipientEmail = email.isBlank() ? null : email;
        this.businessName = businessName == null ? "" : businessName.trim();
        this.status = this.recipientEmail == null ? NO_EMAIL : PENDING;
        this.nextAttemptAt = OffsetDateTime.now();
    }

    void noEmail() {
        status = NO_EMAIL;
    }

    void sent() {
        status = "sent";
        sentAt = OffsetDateTime.now();
        lastError = null;
    }

    void retry(String error) {
        attempts++;
        status = attempts >= 8 ? "failed" : RETRYING;
        nextAttemptAt = OffsetDateTime.now().plusSeconds(Math.min(3600, 5L << Math.min(attempts, 9)));
        var message = error == null || error.isBlank() ? "Call alert email failed" : error.trim();
        lastError = message.substring(0, Math.min(1000, message.length()));
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getCallId() { return callId; }
    public String getKind() { return kind; }
    public String getReason() { return reason; }
    public String getRecipientEmail() { return recipientEmail; }
    public String getBusinessName() { return businessName; }
    public String getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public String getLastError() { return lastError; }
}
