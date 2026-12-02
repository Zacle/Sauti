"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { ArrowRight, Building2, CalendarCheck, Gauge, MessageSquareText, PhoneCall, Users } from "lucide-react";
import { getAdminOverview } from "@/lib/api/admin";
import { formatMoney, otherCurrencyText } from "@/features/admin/domain/spend";
import type { AdminOverview as Overview } from "@/types/api";
import styles from "./AdminViews.module.css";

export function AdminOverview() {
  const [data, setData] = useState<Overview | null>(null);
  const [error, setError] = useState("");

  useEffect(() => { getAdminOverview().then(setData).catch((caught) => setError(caught instanceof Error ? caught.message : "Unable to load platform data.")); }, []);
  const metrics = [
    ["Workspaces", data?.workspaces, Building2], ["Customers", data?.customers, Users],
    ["Calls", data?.calls, PhoneCall], ["Bookings", data?.bookings, CalendarCheck],
  ] as const;
  const watch = data?.spendWatch ?? [];

  return <div className={styles.page}>
    <div className={styles.heading}><div><span>PLATFORM OVERVIEW</span><h1>Good decisions start with the whole picture.</h1><p>Monitor acquisition and platform activity without entering a tenant workspace.</p></div></div>
    {error && <div className={styles.error} role="alert">{error}</div>}
    <section className={styles.metrics}>{metrics.map(([label, value, Icon]) => <article key={label}><span><Icon size={18}/></span><small>{label}</small><strong>{data ? value?.toLocaleString() : "—"}</strong></article>)}</section>
    <section className={styles.leadCard}>
      <div><span><MessageSquareText size={18}/></span><div><small>PILOT PIPELINE</small><h2>{data?.newDemoRequests ?? "—"} demo requests need review</h2><p>{data?.invitedDemoRequests ?? 0} invitations awaiting activation · {data?.activatedPilots ?? 0} pilots activated</p></div></div>
      <Link href="/admin/demo-requests">Review requests <ArrowRight size={16}/></Link>
    </section>
    <section className={styles.capCard} aria-labelledby="spending-caps">
      <header>
        <span><Gauge size={18}/></span>
        <div><small>SPENDING CAPS</small><h2 id="spending-caps">{watch.length ? `${watch.length} ${watch.length === 1 ? "workspace needs" : "workspaces need"} a look` : "Every approved workspace is within its cap"}</h2>
          <p>{data?.pendingApprovals ?? 0} {data?.pendingApprovals === 1 ? "workspace is" : "workspaces are"} waiting for approval before they can use numbers, calls, SMS or WhatsApp. Spend is counted from the 1st of the month (UTC).</p></div>
        <Link href="/admin/workspaces">Open workspaces <ArrowRight size={16}/></Link>
      </header>
      {watch.length > 0 && <ul>{watch.map((item) => {
        const other = otherCurrencyText(item.otherCurrencySpend);
        return <li key={item.tenantId}>
          <div><strong>{item.businessName}</strong><small>{formatMoney(item.currency, item.spentThisMonth)} of {formatMoney(item.currency, item.monthlyBudget)}{other ? ` · also ${other}, which this cap can’t count` : ""}</small></div>
          <span className={item.capReached ? styles.capReached : item.percentUsed >= 80 ? styles.capNear : styles.capOther}>{item.capReached ? "Cap reached: paid use is stopped" : item.percentUsed >= 80 ? `${item.percentUsed}% used` : "Other currency"}</span>
        </li>;
      })}</ul>}
    </section>
  </div>;
}
