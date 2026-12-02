package com.sauti.tenant;

import com.sauti.shared.Auditable;
import com.sauti.tenant.domain.WorkspaceStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "tenants")
public class Tenant extends Auditable {
    @Id
    private UUID id;

    @Column(nullable = false)
    private String businessName;

    /** Where Sauti contacts the workspace. Not unique: one person may own several workspaces. */
    @Column(name = "contact_email", nullable = false)
    private String email;

    @Column(nullable = false, length = 2)
    private String countryCode;

    @Column(nullable = false)
    private String plan = "trial";

    private OffsetDateTime planExpiresAt;

    @Column(nullable = false)
    private int monthlyMinutesLimit = 60;

    /** @deprecated a running total that never reset; minutes used are summed from calls instead. */
    @Deprecated
    @Column(nullable = false)
    private int minutesUsedThisCycle = 0;

    /** Minutes a platform admin added to this workspace's allowance (trial total or each paid cycle). */
    @Column(nullable = false)
    private int extraMinutes = 0;

    /** Outbound messages a platform admin added to this workspace's allowance, like {@link #extraMinutes}. */
    @Column(nullable = false)
    private int extraMessages = 0;

    private String lemonSqueezyCustomerId;

    private String webhookUrl;
    private String webhookSecret;

    @Column(nullable = false)
    private String status = "active";

    @Column(nullable = false)
    private int conversationRetentionDays = 90;

    @Column(nullable = false)
    private int recordingRetentionDays = 30;

    @Column(nullable = false, length = 100)
    private String timezone = "UTC";

    @Column(nullable = false)
    private int defaultBookingDurationMinutes = 60;

    @Column(nullable = false)
    private boolean defaultSaveTranscript = true;

    @Column(nullable = false)
    private boolean defaultRecordCalls = false;

    @Column(nullable = false)
    private double defaultBargeInSensitivity = 0.70;

    @Column(nullable = false)
    private boolean consoleBookingNotificationsEnabled = true;

    @Column(nullable = false)
    private boolean emailBookingNotificationsEnabled = true;

    @Column(nullable = false)
    private boolean consoleMissedCallAlertsEnabled = true;

    @Column(nullable = false)
    private boolean emailMissedCallAlertsEnabled = true;

    @Column(nullable = false)
    private boolean consoleTransferAlertsEnabled = true;

    @Column(nullable = false)
    private boolean emailTransferAlertsEnabled = true;

    @Column(nullable = false)
    private boolean consoleAfterHoursAlertsEnabled = true;

    protected Tenant() {
    }

    public Tenant(String businessName, String email, String countryCode) {
        this.id = UUID.randomUUID();
        this.businessName = businessName;
        this.email = email.toLowerCase();
        this.countryCode = countryCode.toUpperCase();
    }

    public UUID getId() {
        return id;
    }

    public String getBusinessName() {
        return businessName;
    }

    public String getEmail() {
        return email;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public String getPlan() {
        return plan;
    }

    public String getStatus() {
        return status;
    }

    public WorkspaceStatus workspaceStatus() {
        return WorkspaceStatus.fromStored(status);
    }

    /** Closing keeps the data (erasure is a separate, later step) but makes the workspace unreachable. */
    public void close() {
        this.status = WorkspaceStatus.CLOSED.stored();
    }

    public void suspend() {
        this.status = WorkspaceStatus.SUSPENDED.stored();
    }

    public void reactivate() {
        this.status = WorkspaceStatus.ACTIVE.stored();
    }

    public int getMonthlyMinutesLimit() {
        return monthlyMinutesLimit;
    }

    /** @deprecated never reset; use the billing module's usage for the current cycle. */
    @Deprecated
    public int getMinutesUsedThisCycle() {
        return minutesUsedThisCycle;
    }

    public int getExtraMinutes() {
        return extraMinutes;
    }

    /** True until the workspace has a paid plan: its allowance is a one-off total that never renews. */
    public boolean isOnTrial() {
        return "trial".equals(plan);
    }

    public void setExtraMinutes(int extraMinutes) {
        if (extraMinutes < 0 || extraMinutes > 100_000) {
            throw new IllegalArgumentException("Extra minutes must be between 0 and 100,000");
        }
        this.extraMinutes = extraMinutes;
    }

    public int getExtraMessages() {
        return extraMessages;
    }

    public void setExtraMessages(int extraMessages) {
        if (extraMessages < 0 || extraMessages > 1_000_000) {
            throw new IllegalArgumentException("Extra messages must be between 0 and 1,000,000");
        }
        this.extraMessages = extraMessages;
    }

    public String getWebhookUrl() {
        return webhookUrl;
    }

    public String getWebhookSecret() {
        return webhookSecret;
    }

    public int getConversationRetentionDays() {
        return conversationRetentionDays;
    }

    public int getRecordingRetentionDays() {
        return recordingRetentionDays;
    }

    public String getTimezone() {
        return timezone;
    }

    public int getDefaultBookingDurationMinutes() {
        return defaultBookingDurationMinutes;
    }

    public boolean isDefaultSaveTranscript() { return defaultSaveTranscript; }
    public boolean isDefaultRecordCalls() { return defaultRecordCalls; }
    public double getDefaultBargeInSensitivity() { return defaultBargeInSensitivity; }
    public boolean isConsoleBookingNotificationsEnabled() { return consoleBookingNotificationsEnabled; }
    public boolean isEmailBookingNotificationsEnabled() { return emailBookingNotificationsEnabled; }
    public boolean isConsoleMissedCallAlertsEnabled() { return consoleMissedCallAlertsEnabled; }
    public boolean isEmailMissedCallAlertsEnabled() { return emailMissedCallAlertsEnabled; }
    public boolean isConsoleTransferAlertsEnabled() { return consoleTransferAlertsEnabled; }
    public boolean isEmailTransferAlertsEnabled() { return emailTransferAlertsEnabled; }
    public boolean isConsoleAfterHoursAlertsEnabled() { return consoleAfterHoursAlertsEnabled; }

    public void configureCallDefaults(boolean saveTranscript, boolean recordCalls, double bargeInSensitivity) {
        if (bargeInSensitivity < 0 || bargeInSensitivity > 1) {
            throw new IllegalArgumentException("Interruption sensitivity must be between 0 and 1");
        }
        this.defaultSaveTranscript = saveTranscript;
        this.defaultRecordCalls = recordCalls;
        this.defaultBargeInSensitivity = bargeInSensitivity;
    }

    public void configureNotificationPreferences(boolean consoleBookingNotificationsEnabled,
                                                 boolean emailBookingNotificationsEnabled) {
        this.consoleBookingNotificationsEnabled = consoleBookingNotificationsEnabled;
        this.emailBookingNotificationsEnabled = emailBookingNotificationsEnabled;
    }

    /** The call alert switches (FR10). Each null leaves that switch as it is. */
    public void configureCallAlerts(Boolean consoleMissedCalls, Boolean emailMissedCalls, Boolean consoleTransfers,
                                    Boolean emailTransfers, Boolean consoleAfterHours) {
        if (consoleMissedCalls != null) this.consoleMissedCallAlertsEnabled = consoleMissedCalls;
        if (emailMissedCalls != null) this.emailMissedCallAlertsEnabled = emailMissedCalls;
        if (consoleTransfers != null) this.consoleTransferAlertsEnabled = consoleTransfers;
        if (emailTransfers != null) this.emailTransferAlertsEnabled = emailTransfers;
        if (consoleAfterHours != null) this.consoleAfterHoursAlertsEnabled = consoleAfterHours;
    }

    public void configureWorkspaceProfile(String businessName, String timezone, int defaultBookingDurationMinutes) {
        var normalizedName = businessName == null ? "" : businessName.trim();
        if (normalizedName.length() < 2 || normalizedName.length() > 120) {
            throw new IllegalArgumentException("Business name must contain between 2 and 120 characters");
        }
        String normalizedTimezone;
        try {
            normalizedTimezone = java.time.ZoneId.of(timezone == null ? "" : timezone.trim()).getId();
        } catch (java.time.DateTimeException exception) {
            throw new IllegalArgumentException("Select a valid IANA timezone");
        }
        if (defaultBookingDurationMinutes < 5 || defaultBookingDurationMinutes > 480) {
            throw new IllegalArgumentException("Default booking duration must be between 5 and 480 minutes");
        }
        this.businessName = normalizedName;
        this.timezone = normalizedTimezone;
        this.defaultBookingDurationMinutes = defaultBookingDurationMinutes;
    }

    public void configurePrivacyRetention(int conversationRetentionDays, int recordingRetentionDays) {
        if (!java.util.Set.of(30, 90, 180, 365).contains(conversationRetentionDays)) {
            throw new IllegalArgumentException("Conversation retention must be 30, 90, 180, or 365 days");
        }
        if (!java.util.Set.of(7, 30, 90).contains(recordingRetentionDays)) {
            throw new IllegalArgumentException("Recording retention must be 7, 30, or 90 days");
        }
        if (recordingRetentionDays > conversationRetentionDays) {
            throw new IllegalArgumentException("Recording retention cannot exceed conversation retention");
        }
        this.conversationRetentionDays = conversationRetentionDays;
        this.recordingRetentionDays = recordingRetentionDays;
    }

    public void configureWebhook(String webhookUrl, String webhookSecret) {
        this.webhookUrl = webhookUrl;
        this.webhookSecret = webhookSecret;
    }

    public void addMinutesUsed(int minutes) {
        if (minutes > 0) {
            this.minutesUsedThisCycle += minutes;
        }
    }

    public void adjustMinutesUsed(int minutesDelta) {
        this.minutesUsedThisCycle = Math.max(0, this.minutesUsedThisCycle + minutesDelta);
    }

    public void applyBillingSubscription(String plan, int monthlyMinutesLimit,
                                         OffsetDateTime planExpiresAt, String customerId) {
        if (plan == null || plan.isBlank()) throw new IllegalArgumentException("Subscription plan is required");
        if (monthlyMinutesLimit <= 0) throw new IllegalArgumentException("Subscription minutes must be positive");
        this.plan = plan.trim().toLowerCase(java.util.Locale.ROOT);
        this.monthlyMinutesLimit = monthlyMinutesLimit;
        this.planExpiresAt = planExpiresAt;
        this.lemonSqueezyCustomerId = customerId == null || customerId.isBlank() ? null : customerId.trim();
    }
}
