"use client";

import Link from "next/link";
import { Button } from "@/components/ui/button";
import { Switch } from "@/components/ui/primitives";
import { useEffect, useState, type ReactNode } from "react";
import { Select as UiSelect } from "@/components/ui/select";
import { AppearanceSettings } from "@/components/ui/theme-controls";
import { MoonStar, PhoneForwarded, PhoneMissed, Store, BadgeCheck, Bell, History, LogOut, Users, Building2, Check, ChevronRight, Clock3, Code2, CreditCard, FileText, Globe2, Headphones, KeyRound, Link2, LoaderCircle, LockKeyhole, Mail, Palette, Plug, Save, ShieldCheck, Trash2, UserRound } from "lucide-react";
import { useAuth } from "@/hooks/useAuth";
import { listAgents } from "@/lib/api/agents";
import { getIntegrationConnections } from "@/lib/api/integrations";
import { authApi } from "@/lib/api/auth";
import { loadPrivacyRetention, loadWorkspaceCallDefaults, loadWorkspaceNotificationPreferences, loadWorkspaceProfile, loadWorkspaceWebhook, savePrivacyRetention, saveWorkspaceCallDefaults, saveWorkspaceNotificationPreferences, saveWorkspaceProfile, saveWorkspaceWebhook, type WorkspaceNotificationPreferences } from "@/lib/api/tenant";
import type { Tenant } from "@/types/api";
import { renameActiveWorkspace } from "@/lib/session";
import { MembersSection } from "./MembersSection";
import { ActivitySection } from "./ActivitySection";
import { ApiKeysPanel } from "./ApiKeysPanel";
import { BusinessProfileSection } from "./BusinessProfileSection";
import { DeleteAccountPanel, RecentAccountActivity, WorkspaceExportPanel } from "./AccountDataPanels";
import { canManageMembers, type Role } from "@/features/workspaces/domain/members";
import styles from "./WorkspaceSettings.module.css";

type Section = "general" | "business" | "members" | "activity" | "appearance" | "calls" | "notifications" | "privacy" | "security" | "developer";
const sections: Array<{ id: Section; label: string; icon: typeof Building2 }> = [
  { id: "general", label: "General", icon: Building2 }, { id: "business", label: "Business", icon: Store }, { id: "members", label: "Members", icon: Users }, { id: "activity", label: "Activity", icon: History }, { id: "appearance", label: "Appearance", icon: Palette }, { id: "calls", label: "Calls & AI", icon: Headphones },
  { id: "notifications", label: "Notifications", icon: Bell }, { id: "privacy", label: "Data & privacy", icon: ShieldCheck },
  { id: "security", label: "Security", icon: LockKeyhole }, { id: "developer", label: "Developer", icon: Code2 },
];

export function WorkspaceSettings() {
  const { session, updateSession } = useAuth();
  const [active, setActive] = useState<Section>("general");
  const visibleSections = sections.filter((item) => item.id !== "activity" || canManageMembers((session?.role ?? null) as Role | null));
  useEffect(() => { const tab = new URLSearchParams(window.location.search).get("tab"); if (sections.some((item) => item.id === tab)) setActive(tab as Section); }, []);
  const [conversationDays, setConversationDays] = useState(90), [recordingDays, setRecordingDays] = useState(30);
  const [recordingEnabled, setRecordingEnabled] = useState(false), [acknowledged, setAcknowledged] = useState(false);
  const [webhookUrl, setWebhookUrl] = useState(""), [webhookSecret, setWebhookSecret] = useState("");
  const [secretConfigured, setSecretConfigured] = useState(false), [agentCount, setAgentCount] = useState<number | null>(null);
  const [connectionCount, setConnectionCount] = useState<number | null>(null), [loading, setLoading] = useState(true);
  const [businessName, setBusinessName] = useState(""), [workspaceTimezone, setWorkspaceTimezone] = useState("UTC");
  const [bookingDuration, setBookingDuration] = useState(60), [savedProfile, setSavedProfile] = useState("");
  const [saveTranscript, setSaveTranscript] = useState(true), [recordCalls, setRecordCalls] = useState(false), [bargeInSensitivity, setBargeInSensitivity] = useState(.7);
  const [notificationPrefs, setNotificationPrefs] = useState<WorkspaceNotificationPreferences>(defaultNotificationPrefs);
  const [saving, setSaving] = useState<"profile" | "calls" | "notifications" | "privacy" | "webhook" | "">(""), [message, setMessage] = useState(""), [error, setError] = useState("");

  useEffect(() => {
    Promise.all([loadPrivacyRetention(), loadWorkspaceWebhook(), loadWorkspaceProfile(), loadWorkspaceCallDefaults(), loadWorkspaceNotificationPreferences()]).then(([privacy, webhook, profile, calls, notifications]) => {
      setConversationDays(privacy.conversationRetentionDays); setRecordingDays(privacy.recordingRetentionDays);
      setRecordingEnabled(privacy.recordingEnabledForAnyAgent); setWebhookUrl(webhook.webhookUrl ?? ""); setSecretConfigured(webhook.secretConfigured);
      setBusinessName(profile.businessName); setWorkspaceTimezone(profile.timezone); setBookingDuration(profile.defaultBookingDurationMinutes);
      setSavedProfile(profileKey(profile.businessName, profile.timezone, profile.defaultBookingDurationMinutes));
      setSaveTranscript(calls.saveTranscript); setRecordCalls(calls.recordCalls); setBargeInSensitivity(calls.bargeInSensitivity);
      setNotificationPrefs({ ...defaultNotificationPrefs, ...notifications });
    }).catch((caught) => setError(messageFrom(caught, "Unable to load workspace settings."))).finally(() => setLoading(false));
    void Promise.allSettled([listAgents(), getIntegrationConnections()]).then(([agents, connections]) => {
      if (agents.status === "fulfilled") setAgentCount(agents.value.length);
      if (connections.status === "fulfilled") setConnectionCount(connections.value.filter((connection) => connection.status === "connected").length);
    });
  }, []);

  function selectSection(section: Section) { setActive(section); setError(""); setMessage(""); }
  async function saveProfile() {
    setSaving("profile"); setError(""); setMessage("");
    try {
      const profile = await saveWorkspaceProfile({ businessName: businessName.trim(), timezone: workspaceTimezone, defaultBookingDurationMinutes: bookingDuration });
      setBusinessName(profile.businessName); setWorkspaceTimezone(profile.timezone); setBookingDuration(profile.defaultBookingDurationMinutes);
      setSavedProfile(profileKey(profile.businessName, profile.timezone, profile.defaultBookingDurationMinutes));
      if (session?.tenant) updateSession(renameActiveWorkspace(session, profile.businessName));
      setMessage("Workspace settings saved. These defaults will apply when you create new agents.");
    } catch (caught) { setError(messageFrom(caught, "Unable to save workspace settings.")); } finally { setSaving(""); }
  }
  async function savePrivacy() {
    setSaving("privacy"); setError(""); setMessage("");
    try {
      const settings = await savePrivacyRetention({ conversationRetentionDays: conversationDays, recordingRetentionDays: recordingDays, recordingComplianceAcknowledged: acknowledged });
      setConversationDays(settings.conversationRetentionDays); setRecordingDays(settings.recordingRetentionDays); setRecordingEnabled(settings.recordingEnabledForAnyAgent); setAcknowledged(false);
      setMessage("Privacy settings saved. The daily retention policy will apply these limits automatically.");
    } catch (caught) { setError(messageFrom(caught, "Unable to save privacy settings.")); } finally { setSaving(""); }
  }
  async function saveCalls() {
    setSaving("calls"); setError(""); setMessage("");
    try {
      const settings = await saveWorkspaceCallDefaults({ saveTranscript, recordCalls, bargeInSensitivity });
      setSaveTranscript(settings.saveTranscript); setRecordCalls(settings.recordCalls); setBargeInSensitivity(settings.bargeInSensitivity);
      setMessage("Call defaults saved. New agents will start with these choices.");
    } catch (caught) { setError(messageFrom(caught, "Unable to save call defaults.")); } finally { setSaving(""); }
  }
  async function saveNotifications() {
    setSaving("notifications"); setError(""); setMessage("");
    try {
      const settings = await saveWorkspaceNotificationPreferences(withoutAlertEmail(notificationPrefs));
      setNotificationPrefs((current) => ({ ...defaultNotificationPrefs, ...settings, alertEmail: settings.alertEmail ?? current.alertEmail }));
      setMessage("Notification settings saved. They apply to new bookings and calls.");
    } catch (caught) { setError(messageFrom(caught, "Unable to save notification preferences.")); } finally { setSaving(""); }
  }
  async function saveWebhook() {
    setSaving("webhook"); setError(""); setMessage("");
    try {
      const settings = await saveWorkspaceWebhook({ webhookUrl: webhookUrl.trim(), webhookSecret });
      setWebhookUrl(settings.webhookUrl ?? ""); setSecretConfigured(settings.secretConfigured); setWebhookSecret("");
      setMessage(settings.webhookUrl ? "Webhook settings saved. New qualifying events will use this destination." : "Workspace webhook removed.");
    } catch (caught) { setError(messageFrom(caught, "Unable to save webhook settings.")); } finally { setSaving(""); }
  }
  if (loading) return <div className={styles.loading}><LoaderCircle size={24}/> Loading workspace settings…</div>;
  const tenant = session?.tenant ?? undefined, recordingOptions = [7, 30, 90].filter((days) => days <= conversationDays);
  const profileDirty = savedProfile !== profileKey(businessName, workspaceTimezone, bookingDuration);
  return <div className={styles.page}>
    <header className={styles.header}><div><span>Workspace controls</span><h1>Settings</h1><p>Manage your workspace, preferences, data, and connected services.</p></div><div className={styles.workspacePill}><i>{businessName.slice(0, 1).toUpperCase() || "S"}</i><span><strong>{businessName || tenant?.businessName || "Sauti workspace"}</strong><small>{displayPlan(tenant?.plan)} plan</small></span></div></header>
    <WorkspaceHealth tenant={tenant} connectionCount={connectionCount}/>
    <nav className={styles.tabs} aria-label="Settings sections" role="tablist">{visibleSections.map(({ id, label, icon: Icon }) => <button aria-controls={`settings-panel-${id}`} aria-selected={active === id} className={active === id ? styles.activeTab : ""} id={`settings-tab-${id}`} key={id} onClick={() => selectSection(id)} role="tab" type="button"><Icon size={17}/><span>{label}</span></button>)}</nav>
    <main aria-labelledby={`settings-tab-${active}`} className={styles.content} id={`settings-panel-${active}`} role="tabpanel">
      {error && <div className={styles.error} role="alert">{error}</div>}{message && <div className={styles.success} role="status"><Check size={16}/>{message}</div>}
      {active === "general" && <GeneralSection bookingDuration={bookingDuration} businessName={businessName} dirty={profileDirty} role={session?.role ?? undefined} saving={saving === "profile"} tenant={tenant} timezone={workspaceTimezone} setBookingDuration={setBookingDuration} setBusinessName={setBusinessName} setTimezone={setWorkspaceTimezone} save={saveProfile}/>}
      {active === "business" && <BusinessProfileSection/>}
      {active === "members" && <MembersSection/>}
      {active === "activity" && <ActivitySection/>}
      {active === "appearance" && <section className={styles.panel}><div className={styles.panelHeader}><div><h2>Appearance</h2><p>Choose how the console looks to you. Changes apply instantly.</p></div></div><div className="p-5"><AppearanceSettings/></div></section>}
      {active === "calls" && <CallsSection agentCount={agentCount} bargeInSensitivity={bargeInSensitivity} recordCalls={recordCalls} saveTranscript={saveTranscript} saving={saving === "calls"} setBargeInSensitivity={setBargeInSensitivity} setRecordCalls={setRecordCalls} setSaveTranscript={setSaveTranscript} save={saveCalls}/>}
      {active === "notifications" && <NotificationsSection prefs={notificationPrefs} saving={saving === "notifications"} update={(patch) => setNotificationPrefs((current) => ({ ...current, ...patch }))} save={saveNotifications}/>}
      {active === "privacy" && <><PrivacySection acknowledged={acknowledged} conversationDays={conversationDays} recordingDays={recordingDays} recordingEnabled={recordingEnabled} recordingOptions={recordingOptions} saving={saving === "privacy"} setAcknowledged={setAcknowledged} setConversationDays={(next) => { setConversationDays(next); if (recordingDays > next) setRecordingDays(Math.max(...[7, 30, 90].filter((days) => days <= next))); }} setRecordingDays={setRecordingDays} save={savePrivacy}/><WorkspaceExportPanel/></>}
      {active === "security" && <><YourNameSection/><SecuritySection email={session?.account.email ?? ""}/><SignOutEverywhere/><RecentAccountActivity/><DeleteAccountPanel/></>}
      {active === "developer" && <><DeveloperSection secretConfigured={secretConfigured} saving={saving === "webhook"} webhookSecret={webhookSecret} webhookUrl={webhookUrl} setWebhookSecret={setWebhookSecret} setWebhookUrl={setWebhookUrl} save={saveWebhook}/><ApiKeysPanel/></>}
    </main>
    <footer className={styles.supportBar}><span>Need help choosing or changing a workspace setting?</span><Link href="/help">Open the Sauti help centre <ChevronRight size={15}/></Link></footer>
  </div>;
}

function WorkspaceHealth({ tenant, connectionCount }: { tenant?: Tenant; connectionCount: number | null }) {
  const values = [tenant?.businessName, tenant?.email, tenant?.countryCode, tenant?.plan], percent = Math.round((values.filter(Boolean).length / values.length) * 100);
  return <section className={styles.healthStrip} aria-label="Workspace status"><StatusItem icon={<BadgeCheck size={20}/>} label="Workspace setup" value={`${percent}% complete`} detail={percent === 100 ? "Your business identity is configured." : "Complete your business information."}/><StatusItem icon={<Plug size={20}/>} label="Integrations" value={connectionCount === null ? "Status unavailable" : `${connectionCount} connected`} detail="Manage the services used by your agents."/><StatusItem icon={<ShieldCheck size={20}/>} label="Account security" value="Protected" detail="Sensitive changes use verified channels."/></section>;
}
function GeneralSection(props: {
  tenant?: Tenant; role?: string; businessName: string; timezone: string; bookingDuration: number;
  dirty: boolean; saving: boolean; setBusinessName: (value: string) => void; setTimezone: (value: string) => void;
  setBookingDuration: (value: number) => void; save: () => Promise<void>;
}) {
  return <section className={styles.panel}>
    <div className={styles.panelHeader}><div><h2>General</h2><p>Update workspace-owned defaults. New agents inherit these values unless you choose different ones.</p></div></div>
    <div className={styles.twoColumns}>
      <div><GroupTitle title="Business identity"/>
        <EditableRow icon={<Building2 size={18}/>} label="Business name" detail="Displayed across your Sauti workspace."><input aria-label="Business name" maxLength={120} onChange={(event) => props.setBusinessName(event.target.value)} value={props.businessName}/></EditableRow>
        <ReadOnlyRow icon={<Globe2 size={18}/>} label="Registered country" detail="Contact support if the legal country changes." value={props.tenant?.countryCode || "Not set"}/>
        <ReadOnlyRow icon={<Mail size={18}/>} label="Owner email" detail="Receives account and billing notices." value={props.tenant?.email ?? "Not available"}/>
      </div>
      <div><GroupTitle title="Workspace defaults"/>
        <EditableRow icon={<Clock3 size={18}/>} label="Timezone" detail="Default timezone for newly created agents."><SettingsStringSelect ariaLabel="Workspace timezone" options={timezoneOptions(props.timezone)} value={props.timezone} onValueChange={props.setTimezone}/></EditableRow>
        <EditableRow icon={<Clock3 size={18}/>} label="Booking duration" detail="Default appointment length for new agents."><SettingsStringSelect ariaLabel="Default booking duration" options={[15, 30, 45, 60, 90, 120].map((minutes) => ({ value: String(minutes), label: `${minutes} minutes` }))} value={String(props.bookingDuration)} onValueChange={(value) => props.setBookingDuration(Number(value))}/></EditableRow>
        <ReadOnlyRow icon={<UserRound size={18}/>} label="Your access" detail="Your permission level in this workspace." value={displayRole(props.role)}/>
      </div>
    </div>
    <div className={styles.summaryLinks}><SettingsLink href="/billing" icon={<CreditCard size={19}/>} title="Plan and usage" detail={`${displayPlan(props.tenant?.plan)} plan · ${props.tenant?.minutesUsedThisCycle ?? 0} of ${props.tenant?.monthlyMinutesLimit ?? 0} minutes used`}/><SettingsLink href="/dashboard/integrations" icon={<Plug size={19}/>} title="Connected services" detail="Manage Calendar, Sheets, WhatsApp, CRM, and notifications."/></div>
    <div className={styles.protectedNote}><BadgeCheck size={18}/><p><strong>Protected account fields.</strong> Owner email and registered country are changed through support to protect billing, number provisioning, and compliance records.</p></div>
    <ActionBar note={props.dirty ? "You have unsaved workspace changes." : "Workspace defaults are up to date."}><Button size="xs" disabled={props.saving || !props.dirty || props.businessName.trim().length < 2} onClick={() => void props.save()} type="button">{props.saving ? <LoaderCircle className={styles.spin} size={17}/> : <Save size={17}/>} {props.saving ? "Saving…" : "Save changes"}</Button></ActionBar>
  </section>;
}
function CallsSection(props: { agentCount: number | null; saveTranscript: boolean; recordCalls: boolean; bargeInSensitivity: number; saving: boolean; setSaveTranscript: (value: boolean) => void; setRecordCalls: (value: boolean) => void; setBargeInSensitivity: (value: number) => void; save: () => Promise<void> }) { return <section className={styles.panel}><div className={styles.panelHeader}><div><h2>Calls & AI defaults</h2><p>Choose the starting behavior used whenever someone creates a new agent.</p></div><span className={styles.statusNeutral}>{props.agentCount === null ? "Workspace defaults" : `${props.agentCount} existing agent${props.agentCount === 1 ? "" : "s"} unchanged`}</span></div><div className={styles.settingRows}><SettingRow icon={<FileText size={19}/>} title="Save call transcripts" detail="Keep transcripts for review, analytics, and customer follow-up on newly created agents."><ModernSwitch checked={props.saveTranscript} label="Save call transcripts" onChange={props.setSaveTranscript}/></SettingRow><SettingRow icon={<Headphones size={19}/>} title="Record calls" detail="Enable recording by default for new agents. Caller notice and local consent rules still apply."><ModernSwitch checked={props.recordCalls} label="Record calls by default" onChange={props.setRecordCalls}/></SettingRow><SettingRow icon={<Bell size={19}/>} title="Interruption sensitivity" detail="How quickly a new agent yields when the caller starts speaking."><SettingsStringSelect ariaLabel="Default interruption sensitivity" options={[{value:"0.45",label:"Patient"},{value:"0.70",label:"Balanced"},{value:"0.90",label:"Responsive"}]} value={props.bargeInSensitivity.toFixed(2)} onValueChange={(value) => props.setBargeInSensitivity(Number(value))}/></SettingRow></div><div className={styles.explainer}><ShieldCheck size={18}/><p>These are creation defaults. Existing live agents keep their current behavior so a workspace edit cannot unexpectedly change active calls.</p></div><ActionBar note="Saved values are loaded automatically in the new-agent setup."><Button size="xs" disabled={props.saving} onClick={() => void props.save()} type="button">{props.saving ? <LoaderCircle className={styles.spin} size={17}/> : <Save size={17}/>} {props.saving ? "Saving…" : "Save call defaults"}</Button></ActionBar></section>; }
const defaultNotificationPrefs: WorkspaceNotificationPreferences = {
  consoleBookingNotificationsEnabled: true, emailBookingNotificationsEnabled: true,
  consoleMissedCallAlertsEnabled: true, emailMissedCallAlertsEnabled: true,
  consoleTransferAlertsEnabled: true, emailTransferAlertsEnabled: true,
  consoleAfterHoursAlertsEnabled: true, alertEmail: null,
};
function NotificationsSection({ prefs, saving, update, save }: { prefs: WorkspaceNotificationPreferences; saving: boolean; update: (patch: Partial<WorkspaceNotificationPreferences>) => void; save: () => Promise<void> }) {
  return <section className={styles.panel}>
    <div className={styles.panelHeader}><div><h2>Notifications</h2><p>Choose what Sauti tells your team about, in the console&apos;s notification bell and by email.</p></div><span className={styles.statusNeutral}>{prefs.alertEmail ? `Call alert emails go to ${prefs.alertEmail}` : "Owner email not set"}</span></div>
    <GroupTitle title="Calls that need a person"/>
    <div className={styles.settingRows}>
      <SettingRow icon={<PhoneMissed size={19}/>} title="Missed calls" detail="A call Sauti couldn't answer, for example when calls are paused on your plan. If every call is turned away for the same reason, we email about it at most once a day."><ChannelSwitches name="Missed calls" console={prefs.consoleMissedCallAlertsEnabled} email={prefs.emailMissedCallAlertsEnabled} onConsole={(value) => update({ consoleMissedCallAlertsEnabled: value })} onEmail={(value) => update({ emailMissedCallAlertsEnabled: value })}/></SettingRow>
      <SettingRow icon={<PhoneForwarded size={19}/>} title="Transfers that didn't connect" detail="A caller asked for a person and nobody picked up, so they should be called back."><ChannelSwitches name="Transfers that didn't connect" console={prefs.consoleTransferAlertsEnabled} email={prefs.emailTransferAlertsEnabled} onConsole={(value) => update({ consoleTransferAlertsEnabled: value })} onEmail={(value) => update({ emailTransferAlertsEnabled: value })}/></SettingRow>
      <SettingRow icon={<MoonStar size={19}/>} title="After-hours calls" detail="A call outside opening hours that played your closed message or left a message. Shown in the console only."><ChannelSwitches name="After-hours calls" console={prefs.consoleAfterHoursAlertsEnabled} onConsole={(value) => update({ consoleAfterHoursAlertsEnabled: value })}/></SettingRow>
    </div>
    <GroupTitle title="Bookings"/>
    <div className={styles.settingRows}>
      <SettingRow icon={<Bell size={19}/>} title="Booking alerts in the console" detail="New bookings, and bookings a caller moved or cancelled on a call."><ModernSwitch checked={prefs.consoleBookingNotificationsEnabled} label="Booking alerts in the console" onChange={(value) => update({ consoleBookingNotificationsEnabled: value })}/></SettingRow>
      <SettingRow icon={<Mail size={19}/>} title="Booking emails" detail="New, moved and cancelled bookings, sent to the agent's booking contact, or the owner email when none is set."><ModernSwitch checked={prefs.emailBookingNotificationsEnabled} label="Booking emails" onChange={(value) => update({ emailBookingNotificationsEnabled: value })}/></SettingRow>
    </div>
    <div className={styles.explainer}><ShieldCheck size={18}/><p>Calendar sync problems, usage warnings and failed after-call deliveries always appear in the console, because someone needs to act on them. Each agent also chooses its own booking channels, and customer SMS and WhatsApp confirmations are set on the agent.</p></div>
    <ActionBar note="Changes apply to new bookings and calls."><Button size="xs" disabled={saving} onClick={() => void save()} type="button">{saving ? <LoaderCircle className={styles.spin} size={17}/> : <Save size={17}/>} {saving ? "Saving…" : "Save notifications"}</Button></ActionBar>
  </section>;
}
function withoutAlertEmail(prefs: WorkspaceNotificationPreferences): Omit<WorkspaceNotificationPreferences, "alertEmail"> {
  const request: Partial<WorkspaceNotificationPreferences> = { ...prefs };
  delete request.alertEmail;
  return request as Omit<WorkspaceNotificationPreferences, "alertEmail">;
}
function ChannelSwitches({ name, console: inConsole, email, onConsole, onEmail }: { name: string; console: boolean; email?: boolean; onConsole: (value: boolean) => void; onEmail?: (value: boolean) => void }) {
  return <div className={styles.channelSwitches}>
    <label><span>Console</span><Switch checked={inConsole} aria-label={`${name} in the console`} onCheckedChange={onConsole}/></label>
    {onEmail ? <label><span>Email</span><Switch checked={Boolean(email)} aria-label={`${name} by email`} onCheckedChange={onEmail}/></label> : <span className={styles.channelNone}>No email</span>}
  </div>;
}

function PrivacySection(props: { conversationDays: number; recordingDays: number; recordingEnabled: boolean; acknowledged: boolean; recordingOptions: number[]; saving: boolean; setConversationDays: (value: number) => void; setRecordingDays: (value: number) => void; setAcknowledged: (value: boolean) => void; save: () => Promise<void> }) {
  return <section className={styles.panel}><div className={styles.panelHeader}><div><h2>Data & privacy</h2><p>Control how long identifiable call content remains available in Sauti.</p></div></div><div className={styles.settingRows}><SettingRow icon={<Clock3 size={19}/>} title="Conversation data" detail="Caller numbers, transcripts, summaries, intent, sentiment, archive state, and transfer details."><SettingsSelect ariaLabel="Conversation retention" options={[30, 90, 180, 365]} value={props.conversationDays} onValueChange={props.setConversationDays}/></SettingRow><SettingRow icon={<Trash2 size={19}/>} title="Call recordings" detail="Local audio and Telnyx-hosted recordings are permanently deleted after this period."><SettingsSelect ariaLabel="Recording retention" options={props.recordingOptions} value={props.recordingDays} onValueChange={props.setRecordingDays}/></SettingRow>{props.recordingEnabled && <label className={styles.acknowledgement}><input checked={props.acknowledged} onChange={(event) => props.setAcknowledged(event.target.checked)} type="checkbox"/><i aria-hidden="true">{props.acknowledged && <Check size={14}/>}</i><span><strong>Recording compliance confirmation</strong><small>I confirm our recording-enabled agents provide the AI and recording notice and obtain the consent required where we operate.</small></span></label>}</div><div className={styles.boundary}><FileText size={19}/><div><strong>Deletion boundaries</strong><p>Bookings, billing evidence, audit records, and customer data written to connected providers follow separate lifecycles. Remove those records at their source when required.</p><span><Link href="/privacy">Privacy policy</Link><Link href="/terms">Terms</Link></span></div></div><ActionBar note="Changes apply workspace-wide on the next retention run."><Button size="xs" disabled={props.saving || (props.recordingEnabled && !props.acknowledged)} onClick={() => void props.save()} type="button">{props.saving ? <LoaderCircle className={styles.spin} size={17}/> : <Save size={17}/>} {props.saving ? "Saving…" : "Save changes"}</Button></ActionBar></section>;
}
function DeveloperSection(props: { webhookUrl: string; webhookSecret: string; secretConfigured: boolean; saving: boolean; setWebhookUrl: (value: string) => void; setWebhookSecret: (value: string) => void; save: () => Promise<void> }) { return <section className={styles.panel}><div className={styles.panelHeader}><div><h2>Workspace webhook</h2><p>Every call and booking event from all your agents (call.completed, call.analysed, booking.created, booking.cancelled), sent to one HTTPS endpoint and signed with the secret below. To send one agent&apos;s call results somewhere else, with its own authentication, use <Link href="/dashboard/integrations">Custom webhook in Integrations</Link>.</p></div><span className={props.webhookUrl ? styles.statusGood : styles.statusNeutral}>{props.webhookUrl ? "Configured" : "Not configured"}</span></div><div className={styles.developerForm}><label className={styles.inputField}><span>Destination URL</span><input autoComplete="url" onChange={(event) => props.setWebhookUrl(event.target.value)} placeholder="https://example.com/webhooks/sauti" type="url" value={props.webhookUrl}/><small>Leave empty and save to disable delivery.</small></label><label className={styles.inputField}><span>Signing secret</span><input autoComplete="new-password" onChange={(event) => props.setWebhookSecret(event.target.value)} placeholder={props.secretConfigured ? "Secret configured — enter a value only to replace it" : "Create a strong signing secret"} type="password" value={props.webhookSecret}/><small>{props.secretConfigured ? "The stored secret is never returned to the browser." : "Use this to verify that events were sent by Sauti."}</small></label><div className={styles.webhookStatus}><i className={props.webhookUrl ? styles.connected : ""}><Link2 size={16}/></i><span><strong>{props.webhookUrl ? "Webhook configured" : "No webhook configured"}</strong><small>{props.webhookUrl ? "Delivery uses your saved HTTPS destination." : "Sauti will not send workspace events to a custom endpoint."}</small></span></div></div><ActionBar note="Secrets are encrypted at rest and are never displayed after saving."><Button size="xs" disabled={props.saving} onClick={() => void props.save()} type="button">{props.saving ? <LoaderCircle className={styles.spin} size={17}/> : <Save size={17}/>} {props.saving ? "Saving…" : "Save webhook"}</Button></ActionBar></section>; }
function SecuritySection({ email }: { email: string }) { const [currentPassword,setCurrentPassword]=useState(""),[newPassword,setNewPassword]=useState(""),[confirmPassword,setConfirmPassword]=useState(""),[saving,setSaving]=useState(false),[notice,setNotice]=useState(""),[failure,setFailure]=useState(""); async function changePassword(){setFailure("");setNotice("");if(newPassword!==confirmPassword){setFailure("The new passwords do not match.");return;}setSaving(true);try{const response=await authApi.changePassword(currentPassword,newPassword);setCurrentPassword("");setNewPassword("");setConfirmPassword("");setNotice(response.message);}catch(caught){setFailure(messageFrom(caught,"Unable to change your password."));}finally{setSaving(false);}} return <section className={styles.panel}><div className={styles.panelHeader}><div><h2>Security</h2><p>Change sign-in credentials from inside Sauti. No email application is opened.</p></div><span className={styles.statusGood}>Protected</span></div>{failure&&<div className={styles.inlineError} role="alert">{failure}</div>}{notice&&<div className={styles.inlineSuccess} role="status"><Check size={16}/>{notice}</div>}<div className={styles.securityGrid}><div><GroupTitle title="Change password"/><div className={styles.securityForm}><label className={styles.inputField}><span>Current password</span><input autoComplete="current-password" onChange={(event)=>setCurrentPassword(event.target.value)} type="password" value={currentPassword}/></label><label className={styles.inputField}><span>New password</span><input autoComplete="new-password" minLength={8} onChange={(event)=>setNewPassword(event.target.value)} type="password" value={newPassword}/><small>Use at least 8 characters.</small></label><label className={styles.inputField}><span>Confirm new password</span><input autoComplete="new-password" minLength={8} onChange={(event)=>setConfirmPassword(event.target.value)} type="password" value={confirmPassword}/></label></div></div><div><GroupTitle title="Account protection"/><ReadOnlyRow icon={<Mail size={18}/>} label="Verified account email" detail="Used for sign-in, billing, and recovery notices." value={email || "Not available"}/><ReadOnlyRow icon={<KeyRound size={18}/>} label="Other sessions" detail="Changing your password signs you out on every other device." value="Signed out on save"/><div className={styles.explainer}><ShieldCheck size={18}/><p>If this account was created with Google and you do not know a Sauti password, continue using Google sign-in or use the in-app recovery flow from the login screen.</p></div></div></div><ActionBar note="You stay signed in here. Every other device is signed out."><Button size="xs" disabled={saving||!currentPassword||newPassword.length<8||!confirmPassword} onClick={()=>void changePassword()} type="button">{saving?<LoaderCircle className={styles.spin} size={17}/>:<Save size={17}/>} {saving?"Changing…":"Change password"}</Button></ActionBar></section>; }

function SettingsSelect({ ariaLabel, options, value, onValueChange }: { ariaLabel: string; options: number[]; value: number; onValueChange: (value: number) => void }) { return <SettingsStringSelect ariaLabel={ariaLabel} options={options.map((days) => ({ value: String(days), label: `${days} days` }))} value={String(value)} onValueChange={(next) => onValueChange(Number(next))}/>; }
function ModernSwitch({ checked, label, onChange }: { checked: boolean; label: string; onChange: (value: boolean) => void }) { return <Switch checked={checked} aria-label={label} onCheckedChange={onChange} className="justify-self-end" />; }
function SettingsStringSelect({ ariaLabel, options, value, onValueChange }: { ariaLabel: string; options: Array<{ value: string; label: string }>; value: string; onValueChange: (value: string) => void }) { return <div className="w-64 max-sm:w-full"><UiSelect size="sm" align="end" ariaLabel={ariaLabel} options={options} value={value} onValueChange={onValueChange} searchPlaceholder="Search timezones…"/></div>; }
function StatusItem({ icon, label, value, detail }: { icon: ReactNode; label: string; value: string; detail: string }) { return <div className={styles.statusItem}><i>{icon}</i><span><small>{label}</small><strong>{value}</strong><p>{detail}</p></span></div>; }
function GroupTitle({ title }: { title: string }) { return <h3 className={styles.groupTitle}>{title}</h3>; }
function ReadOnlyRow({ icon, label, detail, value }: { icon: ReactNode; label: string; detail: string; value: string }) { return <div className={styles.readOnlyRow}><i>{icon}</i><span><strong>{label}</strong><small>{detail}</small></span><b>{value}</b></div>; }
function EditableRow({ icon, label, detail, children }: { icon: ReactNode; label: string; detail: string; children: ReactNode }) { return <div className={styles.editableRow}><i>{icon}</i><span><strong>{label}</strong><small>{detail}</small></span><div>{children}</div></div>; }
function SettingsLink({ href, icon, title, detail }: { href: string; icon: ReactNode; title: string; detail: string }) { return <Link className={styles.settingsLink} href={href}><i>{icon}</i><span><strong>{title}</strong><small>{detail}</small></span><ChevronRight size={17}/></Link>; }
function SettingRow({ icon, title, detail, children }: { icon: ReactNode; title: string; detail: string; children: ReactNode }) { return <div className={styles.settingRow}><i>{icon}</i><span><strong>{title}</strong><small>{detail}</small></span>{children}</div>; }
function ActionBar({ note, children }: { note: string; children: ReactNode }) { return <div className={styles.actionBar}><small>{note}</small>{children}</div>; }
function messageFrom(value: unknown, fallback: string) { return value instanceof Error ? value.message : fallback; }
function displayPlan(value?: string) { const plan = value?.trim() || "trial"; return plan.charAt(0).toUpperCase() + plan.slice(1); }
function displayRole(value?: string) { const role = value?.trim().toLowerCase().replaceAll("_", " ") || "workspace owner"; return role.charAt(0).toUpperCase() + role.slice(1); }
function profileKey(businessName: string, timezone: string, bookingDuration: number) { return JSON.stringify([businessName.trim(), timezone, bookingDuration]); }
function timezoneOptions(current: string) {
  const api = Intl as typeof Intl & { supportedValuesOf?: (key: "timeZone") => string[] };
  const values = api.supportedValuesOf?.("timeZone") ?? ["UTC", "Africa/Cairo", "Africa/Dakar", "Africa/Johannesburg", "Africa/Kinshasa", "Africa/Lagos", "Africa/Nairobi", "America/New_York", "Asia/Dubai", "Europe/London"];
  return Array.from(new Set([current, "UTC", ...values])).sort().map((timezone) => ({ value: timezone, label: timezone.replaceAll("_", " ") }));
}

/** The name colleagues see on this person’s work, such as their WhatsApp replies. */
function YourNameSection() {
  const { session, updateSession } = useAuth();
  const saved = session?.account.displayName ?? "";
  const [name, setName] = useState(saved), [saving, setSaving] = useState(false), [notice, setNotice] = useState(""), [failure, setFailure] = useState("");
  useEffect(() => { setName(saved); }, [saved]);
  async function save() {
    if (!session) return;
    setSaving(true); setFailure(""); setNotice("");
    try {
      const account = await authApi.renameAccount(name);
      updateSession({ ...session, account: { ...session.account, displayName: account.displayName ?? (name.trim() || null) } });
      setNotice(name.trim() ? "Saved. Your replies now show this name." : "Cleared. Your replies show your email.");
    } catch (caught) { setFailure(messageFrom(caught, "Unable to save your name.")); } finally { setSaving(false); }
  }
  return <section className={styles.panel}><div className={styles.panelHeader}><div><h2>Your name</h2><p>Shown to your team on replies you send, for example in the WhatsApp inbox.</p></div></div>
    {failure && <div className={styles.inlineError} role="alert">{failure}</div>}{notice && <div className={styles.inlineSuccess} role="status"><Check size={16}/>{notice}</div>}
    <div className={styles.developerForm}><label className={styles.inputField}><span>Name</span><input autoComplete="name" maxLength={80} onChange={(event) => setName(event.target.value)} placeholder={session?.account.email ?? "Your name"} value={name}/><small>Leave it empty to show your email instead.</small></label></div>
    <ActionBar note="Only people in your workspaces see it."><Button size="xs" disabled={saving || name.trim() === saved} onClick={() => void save()} type="button">{saving ? <LoaderCircle className={styles.spin} size={17}/> : <Save size={17}/>} {saving ? "Saving…" : "Save name"}</Button></ActionBar></section>;
}

/** Ends every session for this account, including this one, for example after losing a device. */
function SignOutEverywhere() {
  const { logout } = useAuth();
  const [busy, setBusy] = useState(false), [failure, setFailure] = useState("");
  async function signOutEverywhere() {
    setBusy(true); setFailure("");
    try { await authApi.logoutEverywhere(); await logout(); window.location.assign("/login"); }
    catch (caught) { setFailure(messageFrom(caught, "Unable to sign out everywhere.")); setBusy(false); }
  }
  return <section className={styles.panel} style={{ marginTop: 16 }}>
    <div className={styles.panelHeader}><div><h2>Signed-in devices</h2><p>Lost a phone or used a shared computer? Sign out of Sauti everywhere, including here.</p></div></div>
    {failure && <div className={styles.inlineError} role="alert">{failure}</div>}
    <ActionBar note="You'll need to sign in again on every device."><Button size="xs" variant="secondary" disabled={busy} onClick={() => void signOutEverywhere()} type="button">{busy ? <LoaderCircle className={styles.spin} size={17}/> : <LogOut size={17}/>} {busy ? "Signing out…" : "Sign out everywhere"}</Button></ActionBar>
  </section>;
}
