package com.sauti.integration;

import com.sauti.shared.Auditable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;

/**
 * One alert per workspace, tool and day (UTC) when an after-call delivery stops for good. It carries the
 * first failure of that day; later failures to the same tool that day are only listed on the
 * Integrations page.
 *
 * <p>Status: {@code pending} or {@code retrying} until the email goes out, then {@code sent}, or
 * {@code failed} after the last attempt.
 */
@Entity
@Table(name = "integration_failure_alerts")
public class IntegrationFailureAlert extends Auditable {
    static final int MAX_EMAIL_ATTEMPTS = 8;

    @Id private UUID id;
    @Column(nullable = false) private UUID tenantId;
    @Column(nullable = false, length = 40) private String provider;
    @Column(nullable = false) private LocalDate alertDay;
    @Column(nullable = false) private UUID deliveryId;
    @Column(nullable = false) private UUID callId;
    @Column(nullable = false, length = 80) private String providerName;
    @Column(length = 1000) private String failureReason;
    @Column(nullable = false, length = 254) private String recipientEmail;
    @Column(nullable = false, length = 200) private String businessName;
    @Column(nullable = false, length = 20) private String status;
    @Column(nullable = false) private int attempts;
    @Column(nullable = false) private OffsetDateTime nextAttemptAt;
    @Column(length = 1000) private String lastError;
    private OffsetDateTime sentAt;

    protected IntegrationFailureAlert() {}

    IntegrationFailureAlert(IntegrationDelivery delivery, LocalDate alertDay, String providerName,
                            String recipientEmail, String businessName) {
        this.id = UUID.randomUUID();
        this.tenantId = delivery.getTenantId();
        this.provider = delivery.getProvider();
        this.alertDay = alertDay;
        this.deliveryId = delivery.getId();
        this.callId = delivery.getCallId();
        this.providerName = providerName;
        this.failureReason = truncate(delivery.getLastError());
        this.recipientEmail = recipientEmail.trim().toLowerCase(Locale.ROOT);
        this.businessName = businessName == null || businessName.isBlank() ? "your workspace" : businessName.trim();
        this.status = "pending";
        this.nextAttemptAt = OffsetDateTime.now();
    }

    void sent() {
        attempts++;
        status = "sent";
        sentAt = OffsetDateTime.now();
        lastError = null;
    }

    void retry(String error) {
        attempts++;
        status = attempts >= MAX_EMAIL_ATTEMPTS ? "failed" : "retrying";
        nextAttemptAt = OffsetDateTime.now().plusSeconds(Math.min(3600, 5L << Math.min(attempts, 9)));
        lastError = truncate(error == null || error.isBlank() ? "Failure alert email failed" : error.trim());
    }

    private static String truncate(String value) {
        if (value == null) return null;
        return value.substring(0, Math.min(1000, value.length()));
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public String getProvider() { return provider; }
    public LocalDate getAlertDay() { return alertDay; }
    public UUID getDeliveryId() { return deliveryId; }
    public UUID getCallId() { return callId; }
    public String getProviderName() { return providerName; }
    public String getFailureReason() { return failureReason; }
    public String getRecipientEmail() { return recipientEmail; }
    public String getBusinessName() { return businessName; }
    public String getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public OffsetDateTime getNextAttemptAt() { return nextAttemptAt; }
    public String getLastError() { return lastError; }
    public OffsetDateTime getSentAt() { return sentAt; }
}
