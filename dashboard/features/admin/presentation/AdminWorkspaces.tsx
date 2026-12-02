"use client";

import { Select } from "@/components/ui/select";
import { FormEvent, useCallback, useEffect, useState } from "react";
import { Bot, CalendarCheck, CheckCircle2, Clock3, CircleAlert, ClipboardCheck, LoaderCircle, MinusCircle, PhoneCall, Save, Search, ShieldCheck, Users, X } from "lucide-react";
import { configureAdminPilotPolicy, setAdminExtraAllowance, getAdminPilotReadiness, getAdminWorkspace, getAdminWorkspaces, updateAdminPilotReadiness } from "@/lib/api/admin";
import type { AdminPilotReadiness, AdminWorkspace } from "@/types/api";
import Link from "next/link";
import { capTone, formatMoney, otherCurrencyText, percentOfCap } from "@/features/admin/domain/spend";
import styles from "./AdminDirectory.module.css";

export function AdminWorkspaces() {
  const [workspaces, setWorkspaces] = useState<AdminWorkspace[]>([]);
  const [query, setQuery] = useState("");
  const [total, setTotal] = useState(0);
  const [selected, setSelected] = useState<AdminWorkspace | null>(null);
  const [readiness, setReadiness] = useState<AdminPilotReadiness | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  const load = useCallback(async (search = "") => {
    setLoading(true); setError("");
    try {
      const result = await getAdminWorkspaces(search);
      setWorkspaces(result.workspaces); setTotal(result.total);
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : "Unable to load workspaces.");
    } finally { setLoading(false); }
  }, []);
  useEffect(() => { void load(); }, [load]);

  function search(event: FormEvent) { event.preventDefault(); void load(query); }
  async function open(workspace: AdminWorkspace) {
    setError("");
    try {
      const [detail, review] = await Promise.all([getAdminWorkspace(workspace.id), getAdminPilotReadiness(workspace.id)]);
      setSelected(detail); setReadiness(review);
    } catch (caught) { setError(caught instanceof Error ? caught.message : "Unable to load workspace details."); }
  }

  return <div className={styles.page}>
    <div className={styles.heading}><div><span>PLATFORM DIRECTORY</span><h1>Workspaces</h1><p>Inspect account activity and control pilot launch readiness without entering tenant data.</p></div></div>
    <form className={styles.searchBar} onSubmit={search}><Search size={17}/><input aria-label="Search workspaces" onChange={(event) => setQuery(event.target.value)} placeholder="Search business, owner email, or country" value={query}/><button type="submit">Search</button></form>
    {error && <div className={styles.error} role="alert">{error}</div>}
    <div className={styles.listHeader}><strong>{total} workspaces</strong><span>Newest first</span></div>
    {loading ? <div className={styles.loadingState}><LoaderCircle className={styles.spin} size={22}/>Loading workspaces…</div> : <section className={styles.dataList}>
      {workspaces.map((workspace) => <button key={workspace.id} onClick={() => void open(workspace)} type="button">
        <span className={styles.avatar}>{workspace.businessName.slice(0, 1).toUpperCase()}</span>
        <span className={styles.primary}><strong>{workspace.businessName}</strong><small>{workspace.email} · {workspace.countryCode}</small></span>
        <span><small>PLAN</small><strong>{workspace.plan}</strong></span><span><small>CALLS</small><strong>{workspace.calls}</strong></span><span><small>SPEND THIS MONTH</small><strong className={[styles.spendValue, capClass(workspace)].filter(Boolean).join(" ")}>{capSummary(workspace)}</strong></span><span className={`${styles.status} ${styles[workspace.status] ?? ""}`}>{workspace.status}</span>
      </button>)}
      {!workspaces.length && <div className={styles.empty}>No workspaces match this search.</div>}
    </section>}
    {selected && readiness && <WorkspaceDetail workspace={selected} readiness={readiness}
      onClose={() => { setSelected(null); setReadiness(null); }}
      onSaved={(updated) => { setSelected(updated); setWorkspaces((items) => items.map((item) => item.id === updated.id ? updated : item)); }}
      onReadinessSaved={setReadiness}/>}
  </div>;
}

function WorkspaceDetail({ workspace, readiness, onClose, onSaved, onReadinessSaved }: {
  workspace: AdminWorkspace; readiness: AdminPilotReadiness; onClose: () => void;
  onSaved: (value: AdminWorkspace) => void; onReadinessSaved: (value: AdminPilotReadiness) => void;
}) {
  const stats = [["Agents", workspace.agents, Bot], ["Customers", workspace.customers, Users], ["Calls", workspace.calls, PhoneCall], ["Bookings", workspace.bookings, CalendarCheck]] as const;
  const policy = workspace.pilotPolicy;
  const [status, setStatus] = useState(policy?.status ?? "pending");
  const [budget, setBudget] = useState(String(policy?.monthlyBudget ?? 0));
  const [phoneNumbers, setPhoneNumbers] = useState(policy?.phoneNumbersApproved ?? false);
  const [liveCalling, setLiveCalling] = useState(policy?.liveCallingApproved ?? false);
  const [sms, setSms] = useState(policy?.smsApproved ?? false);
  const [whatsapp, setWhatsapp] = useState(policy?.whatsappApproved ?? false);
  const [notes, setNotes] = useState(policy?.notes ?? "");
  const [saving, setSaving] = useState(false);
  const [policyError, setPolicyError] = useState("");
  const [supportName, setSupportName] = useState(readiness.supportContactName ?? "");
  const [supportEmail, setSupportEmail] = useState(readiness.supportContactEmail ?? "");
  const [supportPhone, setSupportPhone] = useState(readiness.supportContactPhone ?? "");
  const [launchNotes, setLaunchNotes] = useState(readiness.launchNotes ?? "");
  const [launchApproved, setLaunchApproved] = useState(readiness.launchApproved);
  const [readinessSaving, setReadinessSaving] = useState(false);
  const [readinessError, setReadinessError] = useState("");
  const [extraMinutes, setExtraMinutes] = useState(String(workspace.extraMinutes ?? 0));
  const [extraMessages, setExtraMessages] = useState(String(workspace.extraMessages ?? 0));
  const [extraReason, setExtraReason] = useState("");
  const [extraSaving, setExtraSaving] = useState(false);
  const [extraError, setExtraError] = useState("");

  const extraValid = [extraMinutes, extraMessages].every((value) => Number.isInteger(Number(value)) && Number(value) >= 0);

  async function saveExtraAllowance() {
    setExtraSaving(true); setExtraError("");
    try {
      onSaved(await setAdminExtraAllowance(workspace.id, { minutes: Number(extraMinutes), messages: Number(extraMessages) }, extraReason));
      setExtraReason("");
    } catch (caught) { setExtraError(caught instanceof Error ? caught.message : "Unable to save the extra allowance."); }
    finally { setExtraSaving(false); }
  }

  async function savePolicy() {
    setSaving(true); setPolicyError("");
    try {
      onSaved(await configureAdminPilotPolicy(workspace.id, { status, currency: "USD", monthlyBudget: Number(budget), phoneNumbersApproved: phoneNumbers, liveCallingApproved: liveCalling, smsApproved: sms, whatsappApproved: whatsapp, notes }));
      const refreshed = await getAdminPilotReadiness(workspace.id);
      onReadinessSaved(refreshed); setLaunchApproved(refreshed.launchApproved);
    }
    catch (caught) { setPolicyError(caught instanceof Error ? caught.message : "Unable to save pilot policy."); }
    finally { setSaving(false); }
  }
  async function saveReadiness() {
    setReadinessSaving(true); setReadinessError("");
    try {
      const updated = await updateAdminPilotReadiness(workspace.id, { supportContactName: supportName, supportContactEmail: supportEmail, supportContactPhone: supportPhone, launchNotes, launchApproved });
      onReadinessSaved(updated); setLaunchApproved(updated.launchApproved);
    } catch (caught) { setReadinessError(caught instanceof Error ? caught.message : "Unable to save pilot readiness."); }
    finally { setReadinessSaving(false); }
  }

  return <div className={styles.detailBackdrop} onMouseDown={(event) => { if (event.target === event.currentTarget) onClose(); }}>
    <aside className={styles.detailPanel} aria-label={`${workspace.businessName} details`}>
      <button className={styles.closeDetail} onClick={onClose} type="button"><X size={18}/><span className={styles.srOnly}>Close</span></button>
      <span className={styles.detailKicker}>WORKSPACE DETAIL</span><h2>{workspace.businessName}</h2><p>{workspace.email} · {workspace.countryCode}</p>
      <div className={styles.detailBadges}><span>{workspace.status}</span><span>{workspace.plan} plan</span></div>
      <section className={styles.detailStats}>{stats.map(([label, value, Icon]) => <article key={label}><Icon size={17}/><small>{label}</small><strong>{value}</strong></article>)}</section>
      <dl className={styles.detailList}><div><dt>{workspace.trial ? "Trial minutes (one-off)" : "Minutes this cycle"}</dt><dd>{workspace.minutesUsed} / {workspace.minutesLimit}{workspace.extraMinutes ? ` (incl. ${workspace.extraMinutes} extra)` : ""}</dd></div><div><dt>{workspace.trial ? "Trial messages (one-off)" : "Messages this cycle"}</dt><dd>{workspace.messagesUsed} / {workspace.messagesLimit}{workspace.extraMessages ? ` (incl. ${workspace.extraMessages} extra)` : ""}</dd></div><div><dt>Created</dt><dd>{new Date(workspace.createdAt).toLocaleString()}</dd></div><div><dt>Workspace ID</dt><dd>{workspace.id}</dd></div></dl>
      <section className={styles.policyEditor}>
        <h3><Clock3 size={17}/>Extra allowance</h3>
        <p>{workspace.trial ? "Added to the one-off trial allowance." : "Added to every monthly cycle of the plan."} New AI calls pause when the minutes are used; AI and automatic messages pause when the messages are used.</p>
        {extraError && <div className={styles.error} role="alert">{extraError}</div>}
        <div className={styles.policyGrid}>
          <label>Extra minutes<input aria-label="Extra minutes" min="0" max="100000" step="1" type="number" value={extraMinutes} onChange={(event) => setExtraMinutes(event.target.value)}/></label>
          <label>Extra messages<input aria-label="Extra messages" min="0" max="1000000" step="1" type="number" value={extraMessages} onChange={(event) => setExtraMessages(event.target.value)}/></label>
          <label>Reason (kept in the audit log)<input aria-label="Reason for the extra allowance" maxLength={200} value={extraReason} onChange={(event) => setExtraReason(event.target.value)} placeholder="Pilot extension"/></label>
        </div>
        <button disabled={extraSaving || !extraReason.trim() || !extraValid} onClick={() => void saveExtraAllowance()} type="button">{extraSaving ? <LoaderCircle className={styles.spin} size={16}/> : <Save size={16}/>}Save extra allowance</button>
      </section>
      <section className={styles.policyEditor}><h3><ShieldCheck size={17}/>Approvals and spending cap</h3><p>Phone numbers, calls, SMS and WhatsApp stay blocked until they are approved here and a monthly cap is set. Once this month’s spend reaches the cap, new calls and messages are refused until the 1st or until the cap is raised. A call already under way is not cut off. The business and Sauti’s admins are emailed at 80% and when the cap is reached.</p>{policy && <SpendMeter policy={policy}/>}{policyError && <div className={styles.error} role="alert">{policyError}</div>}<div className={styles.policyGrid}><label>Status<Select ariaLabel="Approval status" value={status} onValueChange={setStatus} options={[{ value: "pending", label: "Pending" }, { value: "approved", label: "Approved" }, { value: "suspended", label: "Suspended" }]} /></label><label>Monthly spending cap<div className={styles.moneyInput}><span className={styles.currencyTag} aria-label="Spending caps are in US dollars">USD</span><input aria-label="Monthly spending cap" min="0" step="0.01" type="number" value={budget} onChange={(event) => setBudget(event.target.value)}/></div></label></div><div className={styles.capabilities}>{[["Phone numbers", phoneNumbers, setPhoneNumbers], ["Live calling", liveCalling, setLiveCalling], ["SMS", sms, setSms], ["WhatsApp", whatsapp, setWhatsapp]].map(([label, checked, setter]) => <label key={String(label)}><input checked={Boolean(checked)} onChange={(event) => (setter as (value: boolean) => void)(event.target.checked)} type="checkbox"/>{String(label)}</label>)}</div><small className={styles.policyHint}>WhatsApp is an on/off approval only: each business pays Meta through its own WhatsApp account, so those messages don’t count toward this cap.</small>{policy && policy.currency !== "USD" && <div className={styles.policyWarning}>This cap was set in {policy.currency}. Caps are now in USD, the currency Telnyx bills in, so saving changes it to USD {Number(budget || 0).toFixed(2)}.</div>}<label className={styles.policyNotes}>Internal approval notes<textarea value={notes} onChange={(event) => setNotes(event.target.value)}/></label><button disabled={saving || !Number.isFinite(Number(budget)) || Number(budget) < 0} onClick={() => void savePolicy()} type="button">{saving ? <LoaderCircle className={styles.spin} size={16}/> : <Save size={16}/>}Save approval policy</button>{policy?.approvedBy && <small>Last approved by {policy.approvedBy}{policy.approvedAt ? ` · ${new Date(policy.approvedAt).toLocaleString()}` : ""}</small>}<Link className={styles.auditLink} href={`/admin/audit?workspace=${workspace.id}`}>See this workspace’s change history</Link></section>
      <section className={styles.readinessEditor}>
        <div className={styles.readinessHeading}><div><h3><ClipboardCheck size={17}/>Pilot readiness</h3><p>{readiness.blockingChecks ? `${readiness.blockingChecks} required checks remain` : "All required checks are complete"}</p></div><span className={readiness.readyForLaunch ? styles.readyBadge : styles.reviewBadge}>{readiness.readyForLaunch ? "Launch ready" : "In review"}</span></div>
        <div className={styles.readinessChecks}>{readiness.checks.map((check) => { const Icon = check.status === "ready" ? CheckCircle2 : check.status === "not_required" ? MinusCircle : CircleAlert; return <article className={styles[check.status] ?? ""} key={check.key}><Icon size={18}/><div><strong>{check.label}</strong><small>{check.detail}</small></div></article>; })}</div>
        {readinessError && <div className={styles.error} role="alert">{readinessError}</div>}
        <div className={styles.supportGrid}><label>Support contact name<input value={supportName} onChange={(event) => setSupportName(event.target.value)}/></label><label>Support email<input type="email" value={supportEmail} onChange={(event) => setSupportEmail(event.target.value)}/></label><label>Support phone (optional)<input value={supportPhone} onChange={(event) => setSupportPhone(event.target.value)}/></label></div>
        <label className={styles.policyNotes}>Launch notes<textarea value={launchNotes} onChange={(event) => setLaunchNotes(event.target.value)}/></label>
        <label className={styles.launchApproval}><input checked={launchApproved} disabled={readiness.blockingChecks > 0 && !launchApproved} onChange={(event) => setLaunchApproved(event.target.checked)} type="checkbox"/><span><strong>Approve this workspace for pilot launch</strong><small>This stays blocked until every required evidence check passes.</small></span></label>
        <button disabled={readinessSaving} onClick={() => void saveReadiness()} type="button">{readinessSaving ? <LoaderCircle className={styles.spin} size={16}/> : <Save size={16}/>}Save readiness review</button>
        {readiness.approvedBy && <small>Approved by {readiness.approvedBy}{readiness.approvedAt ? ` · ${new Date(readiness.approvedAt).toLocaleString()}` : ""}</small>}
      </section>
    </aside>
  </div>;
}

type Policy = NonNullable<AdminWorkspace["pilotPolicy"]>;

/** This month's spend against the cap, and spend the cap can't count because it is in another currency. */
function SpendMeter({ policy }: { policy: Policy }) {
  const tone = capTone(policy.spentThisMonth, policy.monthlyBudget);
  const percent = percentOfCap(policy.spentThisMonth, policy.monthlyBudget);
  const other = otherCurrencyText(policy.otherCurrencySpend);
  return <div className={`${styles.spendMeter} ${styles[tone]}`}>
    <div><strong>{formatMoney(policy.currency, policy.spentThisMonth)}</strong><span>{policy.monthlyBudget > 0 ? `spent this month of ${formatMoney(policy.currency, policy.monthlyBudget)}` : "spent this month · no cap set"}</span></div>
    {policy.monthlyBudget > 0 && <div className={styles.meterTrack} role="meter" aria-label="Share of the monthly cap spent" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.min(percent, 100)}><i style={{ width: `${Math.min(percent, 100)}%` }}/></div>}
    {tone === "reached" && <p>Cap reached: new calls, messages and number purchases are refused.</p>}
    {other && <p>Also spent {other} this month. This cap is in {policy.currency}, so it can’t count that.</p>}
  </div>;
}

function capSummary(workspace: AdminWorkspace) {
  const policy = workspace.pilotPolicy;
  if (!policy) return "No cap";
  if (policy.status !== "approved") return policy.status === "suspended" ? "Suspended" : "Awaiting approval";
  if (policy.monthlyBudget <= 0) return "No cap set";
  return `${percentOfCap(policy.spentThisMonth, policy.monthlyBudget)}% of ${formatMoney(policy.currency, policy.monthlyBudget)}`;
}

function capClass(workspace: AdminWorkspace) {
  const policy = workspace.pilotPolicy;
  if (!policy || policy.status !== "approved") return undefined;
  const tone = capTone(policy.spentThisMonth, policy.monthlyBudget);
  return tone === "calm" ? undefined : styles[tone === "reached" ? "capReachedText" : "capNearText"];
}
