package com.sauti.provisioning;

import com.sauti.shared.Auditable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;

/**
 * One warning that a workspace reached {@code thresholdPercent} (80 or 100) of its monthly spending cap, for
 * one audience: {@code business} (the workspace owner, by bell and email) or {@code platform} (Sauti's
 * admins, by email).
 *
 * <p>Status: {@code pending} or {@code retrying} until the email goes out, then {@code sent}; {@code failed}
 * after the last attempt; {@code skipped} when no email is due (a threshold passed together with a higher
 * one, or no address to write to).
 */
@Entity
@Table(name = "spending_cap_alerts")
public class SpendingCapAlert extends Auditable {
    public static final String BUSINESS = "business";
    public static final String PLATFORM = "platform";
    static final int MAX_EMAIL_ATTEMPTS = 8;

    @Id private UUID id;
    @Column(nullable = false) private UUID tenantId;
    @Column(nullable = false) private LocalDate capMonth;
    @Column(nullable = false) private int thresholdPercent;
    @Column(nullable = false, length = 20) private String audience;
    @Column(nullable = false, length = 3) private String currency;
    @Column(nullable = false, precision = 19, scale = 4) private BigDecimal capAmount;
    @Column(nullable = false, precision = 19, scale = 4) private BigDecimal spentAmount;
    @Column(length = 254) private String recipientEmail;
    @Column(nullable = false, length = 200) private String businessName;
    @Column(nullable = false, length = 20) private String status;
    @Column(nullable = false) private int attempts;
    @Column(nullable = false) private OffsetDateTime nextAttemptAt;
    @Column(length = 1000) private String lastError;
    private OffsetDateTime sentAt;

    protected SpendingCapAlert() { }

    SpendingCapAlert(UUID tenantId, LocalDate capMonth, int thresholdPercent, String audience, String currency,
                     BigDecimal capAmount, BigDecimal spentAmount, String recipientEmail, String businessName,
                     boolean skipped) {
        this.id = UUID.randomUUID();
        this.tenantId = tenantId;
        this.capMonth = capMonth;
        this.thresholdPercent = thresholdPercent;
        this.audience = audience;
        this.currency = currency;
        this.capAmount = capAmount;
        this.spentAmount = spentAmount;
        this.recipientEmail = recipientEmail == null || recipientEmail.isBlank()
                ? null : recipientEmail.trim().toLowerCase(Locale.ROOT);
        this.businessName = businessName == null || businessName.isBlank() ? "A workspace" : businessName.trim();
        this.status = skipped || this.recipientEmail == null ? "skipped" : "pending";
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
        var text = error == null || error.isBlank() ? "Spending cap email failed" : error.trim();
        lastError = text.substring(0, Math.min(1000, text.length()));
    }

    public boolean reached() { return thresholdPercent >= 100; }
    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public LocalDate getCapMonth() { return capMonth; }
    public int getThresholdPercent() { return thresholdPercent; }
    public String getAudience() { return audience; }
    public String getCurrency() { return currency; }
    public BigDecimal getCapAmount() { return capAmount; }
    public BigDecimal getSpentAmount() { return spentAmount; }
    public String getRecipientEmail() { return recipientEmail; }
    public String getBusinessName() { return businessName; }
    public String getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public OffsetDateTime getNextAttemptAt() { return nextAttemptAt; }
    public String getLastError() { return lastError; }
    public OffsetDateTime getSentAt() { return sentAt; }
}
