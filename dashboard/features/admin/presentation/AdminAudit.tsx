"use client";

import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { LoaderCircle, RefreshCw, ShieldCheck, X } from "lucide-react";
import { Select } from "@/components/ui/select";
import { getAdminAudit, type AdminAuditArea } from "@/lib/api/admin";
import type { AdminAuditEvent } from "@/types/api";
import styles from "./AdminAudit.module.css";
import polish from "./AdminPolish.module.css";

const PAGE_SIZE = 50;
const areas: Array<{ value: AdminAuditArea | "all"; label: string }> = [
  { value: "all", label: "All changes" },
  { value: "invitations", label: "Demo requests and invitations" },
  { value: "approvals", label: "Approvals and spending caps" },
  { value: "allowances", label: "Extra minutes and messages" },
  { value: "readiness", label: "Pilot readiness" },
  { value: "launch", label: "Platform launch" },
  { value: "reliability", label: "Reliability drills" },
];

export function AdminAudit() {
  const workspaceId = useSearchParams().get("workspace") ?? "";
  const [area, setArea] = useState<AdminAuditArea | "all">("all");
  const [events, setEvents] = useState<AdminAuditEvent[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  const load = useCallback(async (nextPage: number) => {
    setLoading(true);
    try {
      const result = await getAdminAudit({ workspaceId, area: area === "all" ? "" : area, page: nextPage, pageSize: PAGE_SIZE });
      setEvents((current) => nextPage === 0 ? result.events : [...current, ...result.events]);
      setTotal(result.total); setPage(nextPage); setError("");
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : "Unable to load audit history.");
    } finally { setLoading(false); }
  }, [workspaceId, area]);
  useEffect(() => { void load(0); }, [load]);

  const workspaceName = workspaceId ? events.find((event) => event.resourceId === workspaceId)?.resourceLabel : null;

  return <div className={`${styles.page} ${polish.auditPage}`}>
    <div className={`${styles.heading} ${polish.auditHeading}`}><div><span>GOVERNANCE</span><h1>Audit history</h1><p>Every change made from this admin area, who made it and when, newest first.</p></div><button onClick={() => void load(0)} type="button"><RefreshCw size={16}/>Refresh</button></div>
    <div className={styles.filters}>
      <label>Show<Select ariaLabel="Which changes to show" value={area} onValueChange={(value) => setArea(value as AdminAuditArea | "all")} options={areas}/></label>
      {workspaceId && <span className={styles.scope}>Only {workspaceName ?? "this workspace"}<Link aria-label="Show every workspace" href="/admin/audit"><X size={14}/></Link></span>}
    </div>
    {error && <div className={styles.error} role="alert">{error}</div>}
    <div className={`${styles.count} ${polish.auditCount}`}>{total} recorded {total === 1 ? "change" : "changes"}</div>
    <section className={`${styles.timeline} ${polish.auditTimeline}`}>{events.map((event) => <article key={event.id}><span className={styles.icon}><ShieldCheck size={17}/></span><div><strong>{label(event.action)}</strong><p>{event.summary}</p><small>{event.actorEmail} · {subject(event)}</small></div><time>{new Date(event.createdAt).toLocaleString()}</time></article>)}{!events.length && !error && !loading && <div className={styles.empty}>No changes match this view yet.</div>}</section>
    {events.length < total && <button className={styles.more} disabled={loading} onClick={() => void load(page + 1)} type="button">{loading ? <LoaderCircle className={styles.spin} size={16}/> : null}Show older changes</button>}
  </div>;
}

function subject(event: AdminAuditEvent) {
  const kind = event.resourceType === "workspace" ? "Workspace" : event.resourceType === "demo_request" ? "Demo request" : event.resourceType.replace(/_/g, " ");
  return event.resourceLabel ? `${kind}: ${event.resourceLabel}` : `${kind} ${event.resourceId}`;
}

function label(action: string) { return action.split(".").map((part) => part.charAt(0).toUpperCase() + part.slice(1).replace(/_/g, " ")).join(" · "); }
