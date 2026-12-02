import { apiRequest } from "@/lib/api/client";
import type { PrivacyRetentionSettings } from "@/types/api";

export type WorkspaceWebhookSettings = {
  webhookUrl: string | null;
  secretConfigured: boolean;
};

export type WorkspaceProfileSettings = {
  businessName: string;
  ownerEmail: string;
  countryCode: string;
  timezone: string;
  defaultBookingDurationMinutes: number;
};

export type WorkspaceCallDefaults = {
  saveTranscript: boolean;
  recordCalls: boolean;
  bargeInSensitivity: number;
};

export type WorkspaceNotificationPreferences = {
  consoleBookingNotificationsEnabled: boolean;
  emailBookingNotificationsEnabled: boolean;
  /** Calls that need a person (FR10). Missed calls and failed transfers can also be emailed. */
  consoleMissedCallAlertsEnabled: boolean;
  emailMissedCallAlertsEnabled: boolean;
  consoleTransferAlertsEnabled: boolean;
  emailTransferAlertsEnabled: boolean;
  consoleAfterHoursAlertsEnabled: boolean;
  /** Where call alert emails go: the workspace owner's email. Read only. */
  alertEmail?: string | null;
};

export function loadWorkspaceProfile() {
  return apiRequest<WorkspaceProfileSettings>("/tenant/workspace-profile");
}

export function saveWorkspaceProfile(request: Pick<WorkspaceProfileSettings, "businessName" | "timezone" | "defaultBookingDurationMinutes">) {
  return apiRequest<WorkspaceProfileSettings>("/tenant/workspace-profile", {
    method: "PUT",
    body: JSON.stringify(request),
  });
}

export function loadWorkspaceCallDefaults() {
  return apiRequest<WorkspaceCallDefaults>("/tenant/call-defaults");
}

export function saveWorkspaceCallDefaults(request: WorkspaceCallDefaults) {
  return apiRequest<WorkspaceCallDefaults>("/tenant/call-defaults", {
    method: "PUT",
    body: JSON.stringify(request),
  });
}

export function loadWorkspaceNotificationPreferences() {
  return apiRequest<WorkspaceNotificationPreferences>("/tenant/notification-preferences");
}

export function saveWorkspaceNotificationPreferences(request: Omit<WorkspaceNotificationPreferences, "alertEmail">) {
  return apiRequest<WorkspaceNotificationPreferences>("/tenant/notification-preferences", {
    method: "PUT",
    body: JSON.stringify(request),
  });
}

export function loadPrivacyRetention() {
  return apiRequest<PrivacyRetentionSettings>("/tenant/privacy-retention");
}

export function savePrivacyRetention(request: {
  conversationRetentionDays: number;
  recordingRetentionDays: number;
  recordingComplianceAcknowledged: boolean;
}) {
  return apiRequest<PrivacyRetentionSettings>("/tenant/privacy-retention", {
    method: "PUT",
    body: JSON.stringify(request),
  });
}

export function loadWorkspaceWebhook() {
  return apiRequest<WorkspaceWebhookSettings>("/tenant/webhook");
}

export function saveWorkspaceWebhook(request: { webhookUrl: string; webhookSecret: string }) {
  return apiRequest<WorkspaceWebhookSettings>("/tenant/webhook", {
    method: "PUT",
    body: JSON.stringify(request),
  });
}
