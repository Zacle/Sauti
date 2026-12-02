"use client";

import { useEffect, useMemo, useState } from "react";
import {
  Activity,
  CheckCircle2,
  LoaderCircle,
  PhoneCall,
  RefreshCw,
  Download,
  MessageCircle,
  Route,
  TrendingUp,
  UsersRound,
} from "lucide-react";
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  LabelList,
  Line,
  LineChart,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import { listAgents } from "@/lib/api/agents";
import { downloadAnalyticsCsv, loadAnalytics } from "@/lib/api/analytics";
import type {
  Agent,
  AnalyticsAgentSummary,
  AnalyticsData,
  AnalyticsDelta,
  AnalyticsOutcomeByDay,
  AnalyticsTrends,
} from "@/types/api";
import { formatDuration } from "@/lib/utils";
import { DarkSelect } from "@/components/DarkSelect/DarkSelect";
import { analyticsRange, analyticsRangeOptions, customAnalyticsRange, type AnalyticsRangeKey } from "../domain/date-ranges";
import { DateRangePicker, type DateRange } from "@/components/ui/date-range-picker";
import { Button } from "@/components/ui/button";
import { PageHeader } from "@/components/ui/console";
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/primitives";
import styles from "./AnalyticsPage.module.css";

type Tab = "overview" | "outcomes";

const COLORS = {
  blue: "var(--color-info)",
  sky: "#6f9cc8",
  green: "var(--color-signal)",
  amber: "var(--color-warning)",
  red: "var(--color-danger)",
  violet: "var(--color-violet)",
  slate: "var(--color-fg-muted)",
};

const PIE_COLORS = [COLORS.blue, COLORS.green, COLORS.violet, COLORS.amber, COLORS.sky, COLORS.red, COLORS.slate];

export function AnalyticsPage() {
  const [rangeKey, setRangeKey] = useState<AnalyticsRangeKey | "custom">("30d");
  const [customRange, setCustomRange] = useState<DateRange | undefined>();
  const [exporting, setExporting] = useState(false);
  const [agentId, setAgentId] = useState("");
  const [tab, setTab] = useState<Tab>("overview");
  const [agents, setAgents] = useState<Agent[]>([]);
  const [data, setData] = useState<AnalyticsData | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [refreshKey, setRefreshKey] = useState(0);

  const range = useMemo(() => (rangeKey === "custom" && customRange?.from
    ? customAnalyticsRange(customRange.from, customRange.to ?? customRange.from)
    : analyticsRange(rangeKey === "custom" ? "30d" : rangeKey)), [rangeKey, customRange]);

  function pickCustomRange(picked: DateRange | undefined) {
    setCustomRange(picked);
    setRangeKey(picked?.from ? "custom" : "30d");
  }

  async function exportCsv() {
    setExporting(true);
    setError("");
    try {
      await downloadAnalyticsCsv({ from: range.from, to: range.to, agentId: agentId || undefined });
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : "Unable to export analytics.");
    } finally {
      setExporting(false);
    }
  }

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError("");
    Promise.all([loadAnalytics({ from: range.from, to: range.to, agentId: agentId || undefined }), listAgents()])
      .then(([analytics, agentItems]) => {
        if (cancelled) return;
        setData(analytics);
        setAgents(agentItems);
      })
      .catch((caught) => {
        if (!cancelled) setError(caught instanceof Error ? caught.message : "Unable to load analytics.");
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [range.from, range.to, agentId, refreshKey]);

  return (
    <main className={styles.page}>
      <PageHeader
        title="Analytics"
        description="Calls and conversations over time: volume, outcomes, languages, channels and what customers asked for. Calls are phone and website; WhatsApp conversations are counted on their own. Test calls from the console are not counted."
        actions={
          <>
          <Button variant="secondary" size="xs" onClick={exportCsv} disabled={exporting || loading}>
            {exporting ? <LoaderCircle className="spin" /> : <Download />}
            Export CSV
          </Button>
          <Button variant="secondary" size="xs" onClick={() => setRefreshKey((current) => current + 1)} disabled={loading}>
            {loading ? <LoaderCircle className="spin" /> : <RefreshCw />}
            Refresh
          </Button>
          </>
        }
      />

      <section className={styles.filters}>
        <Tabs value={rangeKey} onValueChange={(value) => { setRangeKey(value as AnalyticsRangeKey); setCustomRange(undefined); }}>
          <TabsList aria-label="Date range" className={styles.rangeButtons}>
            {analyticsRangeOptions.map((option) => (
              <TabsTrigger key={option.key} value={option.key}>{option.label}</TabsTrigger>
            ))}
          </TabsList>
        </Tabs>
        <DateRangePicker value={rangeKey === "custom" ? customRange : undefined} onChange={pickCustomRange} allLabel="Pick dates" />
        <div className={styles.selectField}>
          <DarkSelect ariaLabel="Filter analytics by agent" icon={<UsersRound size={18} />} value={agentId || "all"}
            onValueChange={(value) => setAgentId(value === "all" ? "" : value)}
            options={[{ value: "all", label: "All agents" }, ...agents.map((agent) => ({ value: agent.id, label: agent.name }))]} />
        </div>
      </section>

      {error && <div className={styles.error}>{error}</div>}
      {loading && !data ? (
        <div className={styles.loading}><LoaderCircle className="spin" size={22} /> Loading analytics...</div>
      ) : data ? (
        <>
          <KpiGrid data={data} />
          <nav className={styles.tabs} aria-label="Analytics sections">
            <button className={tab === "overview" ? styles.activeTab : ""} onClick={() => setTab("overview")} type="button">Overview</button>
            <button className={tab === "outcomes" ? styles.activeTab : ""} onClick={() => setTab("outcomes")} type="button">Outcomes</button>
          </nav>
          {tab === "overview" && <OverviewTab data={data} />}
          {tab === "outcomes" && <OutcomesTab data={data} />}
        </>
      ) : null}
    </main>
  );
}

function KpiGrid({ data }: { data: AnalyticsData }) {
  return (
    <section className={styles.kpis}>
      <Kpi icon={PhoneCall} label="Calls" value={number(data.summary.totalCalls)} delta={data.summary.totalCallsDelta} />
      <Kpi icon={TrendingUp} label="Connect rate" value={`${formatNumber(data.summary.connectRate, 1)}%`} delta={data.summary.connectRateDelta} points />
      <Kpi icon={Activity} label="Avg duration" value={formatDuration(data.summary.averageDurationSeconds)} delta={data.summary.averageDurationSecondsDelta} />
      <Kpi icon={CheckCircle2} label="Bookings" value={number(data.summary.bookingCalls)} delta={data.summary.bookingCallsDelta} />
      <Kpi icon={Route} label="Transfers" value={number(data.summary.transferredCalls)} delta={data.summary.transferredCallsDelta} />
      <Kpi icon={MessageCircle} label="WhatsApp conversations" value={number(data.summary.conversations)} delta={data.summary.conversationsDelta} />
    </section>
  );
}

function OverviewTab({ data }: { data: AnalyticsData }) {
  return (
    <section className={styles.grid}>
      <Card title="Calls by channel" eyebrow={`${periodWord(data.trends)} volume · phone, website, WhatsApp`} wide>
        <TrendBars trends={data.trends} series={data.trends.channels} pick="channels" label={channelLabel} empty="No calls in this period yet." />
      </Card>
      <Card title="Call funnel" eyebrow="Phone and website: attempted → connected → completed"><CallFunnel data={data} /></Card>
      <Card title="Connect rate over time" eyebrow="Daily share of phone and website calls that connected"><ConnectRateChart data={data} /></Card>
      <Card title="Outcomes over time" eyebrow="Daily outcome mix, phone and website" wide><OutcomeStackedChart items={data.outcomesByDay} /></Card>
      <Card title="Languages over time" eyebrow={`${periodWord(data.trends)} calls by detected language`}>
        <TrendBars trends={data.trends} series={data.trends.languages} pick="languages" label={languageLabel} empty="No language data yet." />
      </Card>
      <Card title="Language breakdown" eyebrow="Selected period"><DonutChart items={data.languages.map((item) => ({ name: languageLabel(item.language), value: item.callCount }))} empty="No language data yet." /></Card>
      <Card title="Top intents over time" eyebrow={`${periodWord(data.trends)} calls for the five most common needs`} wide>
        <TrendLines trends={data.trends} series={data.trends.intents} pick="intents" label={intentLabel} empty="No analysed intents yet." />
      </Card>
      <Card title="Top intents" eyebrow="Most common caller needs"><HorizontalBarChart items={data.topIntents.map((item) => ({ name: intentLabel(item.intent), value: item.callCount }))} empty="No analysed intents yet." /></Card>
      <Card title="Sentiment trend" eyebrow="Positive +1, neutral 0, negative -1"><SentimentTrend data={data.sentimentByDay} /></Card>
      <Card title="By agent" eyebrow="Selected period, all agents" wide><AgentTable agents={data.agents} /></Card>
    </section>
  );
}

function OutcomesTab({ data }: { data: AnalyticsData }) {
  return (
    <section className={styles.grid}>
      <Card title="After-hours volume" eyebrow="Calls outside configured hours"><AfterHoursChart data={data} /></Card>
      <Card title="After-hours behavior" eyebrow="Agent configured behavior">
        <HorizontalBarChart items={data.afterHours.behaviors.map((item) => ({ name: humanize(item.behavior), value: item.callCount }))} empty="No after-hours calls yet." />
      </Card>
      <Card title="Integration events" eyebrow="After-call deliveries by destination" wide>
        <IntegrationEventsChart data={data} />
      </Card>
      <Card title="Outcome totals" eyebrow="Selected period" wide><OutcomeTotalsChart items={data.outcomesByDay} /></Card>
    </section>
  );
}

function Card({ title, eyebrow, children, wide = false }: { title: string; eyebrow: string; children: React.ReactNode; wide?: boolean }) {
  return <article className={`${styles.card} ${wide ? styles.wide : ""}`}><div className={styles.cardHead}><span>{eyebrow}</span><h2>{title}</h2></div>{children}</article>;
}

/** `points` shows a rate's change in percentage points (90% → 95% is "5.0 pts", not "6%"). */
function Kpi({ icon: Icon, label, value, delta, points = false }: { icon: typeof PhoneCall; label: string; value: string; delta?: AnalyticsDelta; points?: boolean }) {
  const change = delta ? (points ? delta.value - delta.previousValue : delta.percentChange) : 0;
  const amount = points ? `${Math.abs(change).toFixed(1)} pts` : `${Math.abs(change).toFixed(0)}%`;
  return <article className={styles.kpi}><span><Icon size={18} /></span><div><small>{label}</small><strong>{value}</strong>{delta && <em className={change >= 0 ? styles.good : styles.bad}>{change >= 0 ? "↑" : "↓"} {amount} vs previous</em>}</div></article>;
}

type TrendSeries = "channels" | "languages" | "intents";

function trendRows(trends: AnalyticsTrends, series: string[], pick: TrendSeries) {
  return trends.points.map((point) => {
    const row: Record<string, string | number> = { label: periodLabel(point.date, trends.bucket) };
    for (const key of series) row[key] = point[pick][key] ?? 0;
    return row;
  });
}

function TrendBars({ trends, series, pick, label, empty }: { trends: AnalyticsTrends; series: string[]; pick: TrendSeries; label: (key: string) => string; empty: string }) {
  if (!series.length) return <Empty message={empty} />;
  const rows = trendRows(trends, series, pick);
  return (
    <>
      <div className={styles.chartTall}>
        <ResponsiveContainer width="100%" height="100%">
          <BarChart data={rows} margin={{ top: 14, right: 18, bottom: 0, left: 0 }}>
            <CartesianGrid stroke="var(--color-line)" strokeDasharray="3 3" vertical={false} />
            <XAxis dataKey="label" axisLine={false} tickLine={false} minTickGap={18} />
            <YAxis axisLine={false} tickLine={false} width={36} allowDecimals={false} />
            <Tooltip content={<ChartTooltip />} />
            {series.map((key, index) => (
              <Bar key={key} dataKey={key} name={label(key)} stackId="trend" fill={seriesColor(key, index)}
                radius={index === series.length - 1 ? [6, 6, 0, 0] : [0, 0, 0, 0]} />
            ))}
          </BarChart>
        </ResponsiveContainer>
      </div>
      <Legend items={series.map((key, index) => ({ label: label(key), value: trends.points.reduce((total, point) => total + (point[pick][key] ?? 0), 0), color: seriesColor(key, index) }))} />
    </>
  );
}

function TrendLines({ trends, series, pick, label, empty }: { trends: AnalyticsTrends; series: string[]; pick: TrendSeries; label: (key: string) => string; empty: string }) {
  const named = series.filter((key) => key !== "other");
  if (!named.length) return <Empty message={empty} />;
  const rows = trendRows(trends, named, pick);
  return (
    <>
      <div className={styles.chartTall}>
        <ResponsiveContainer width="100%" height="100%">
          <LineChart data={rows} margin={{ top: 14, right: 18, bottom: 0, left: 0 }}>
            <CartesianGrid stroke="var(--color-line)" strokeDasharray="3 3" vertical={false} />
            <XAxis dataKey="label" axisLine={false} tickLine={false} minTickGap={18} />
            <YAxis axisLine={false} tickLine={false} width={36} allowDecimals={false} />
            <Tooltip content={<ChartTooltip />} />
            {named.map((key, index) => (
              <Line key={key} type="linear" dataKey={key} name={label(key)} stroke={seriesColor(key, index)} strokeWidth={2} dot={false} />
            ))}
          </LineChart>
        </ResponsiveContainer>
      </div>
      <Legend items={named.map((key, index) => ({ label: label(key), value: trends.points.reduce((total, point) => total + (point[pick][key] ?? 0), 0), color: seriesColor(key, index) }))} />
    </>
  );
}

function seriesColor(key: string, index: number) {
  return key === "other" ? COLORS.slate : PIE_COLORS[index % (PIE_COLORS.length - 1)];
}

function CallFunnel({ data }: { data: AnalyticsData }) {
  const items = [
    { name: "Attempted", value: data.funnel.attempted, fill: COLORS.blue },
    { name: "Connected", value: data.funnel.connected, fill: COLORS.green },
    { name: "Completed", value: data.funnel.completed, fill: COLORS.violet },
  ];
  if (!items.some((item) => item.value > 0)) {
    return (
      <div className={styles.funnelEmpty}>
        <Route size={28} />
        <strong>No call funnel yet</strong>
        <p>The funnel will show how calls move from attempted to connected to completed once your agents start receiving calls.</p>
      </div>
    );
  }
  const top = Math.max(items[0].value, 1);
  return (
    <ol className="m-0 grid list-none gap-5 p-0 pt-2">
      {items.map((item, index) => {
        const previous = index ? items[index - 1].value : null;
        const share = previous ? Math.round((item.value / Math.max(previous, 1)) * 1000) / 10 : null;
        return (
          <li key={item.name}>
            <div className="mb-2 flex items-baseline justify-between text-[0.84rem]">
              <span className="text-fg">{item.name}</span>
              <span className="tabular-nums text-ink">
                {number(item.value)}
                {share != null ? <span className="ml-2 text-[0.75rem] text-fg-muted">{share}% of previous step</span> : null}
              </span>
            </div>
            <div className="h-7 overflow-hidden rounded-[4px] bg-surface-2">
              <div className="h-full rounded-[4px]" style={{ width: `${(item.value / top) * 100}%`, background: item.fill, opacity: 0.85 }} />
            </div>
          </li>
        );
      })}
    </ol>
  );
}

function ConnectRateChart({ data }: { data: AnalyticsData }) {
  const items = data.connectRateByDay.map((item) => ({ ...item, label: dayLabel(item.date) }));
  if (!items.some((item) => item.attempts > 0)) return <Empty message="No connect-rate data yet." />;
  return (
    <div className={styles.chart}>
      <ResponsiveContainer width="100%" height="100%">
        <AreaChart data={items} margin={{ top: 12, right: 12, bottom: 0, left: 0 }}>
          <defs>
            <linearGradient id="connectRate" x1="0" x2="0" y1="0" y2="1">
              <stop offset="5%" stopColor={COLORS.blue} stopOpacity={0.32} />
              <stop offset="95%" stopColor={COLORS.blue} stopOpacity={0.02} />
            </linearGradient>
          </defs>
          <CartesianGrid stroke="var(--color-line)" strokeDasharray="3 3" vertical={false} />
          <XAxis dataKey="label" axisLine={false} tickLine={false} minTickGap={22} />
          <YAxis domain={[0, 100]} axisLine={false} tickLine={false} width={36} tickFormatter={(value) => `${value}%`} />
          <Tooltip content={<ChartTooltip suffix="%" />} />
          <Area type="monotone" dataKey="rate" stroke={COLORS.blue} fill="url(#connectRate)" strokeWidth={3} />
        </AreaChart>
      </ResponsiveContainer>
    </div>
  );
}

function OutcomeStackedChart({ items }: { items: AnalyticsOutcomeByDay[] }) {
  const data = items.map((item) => ({ ...item, label: dayLabel(item.date) }));
  if (!data.some((item) => item.completed + item.transferred + item.voicemail + item.noAnswer + item.busy + item.failed > 0)) return <Empty message="No outcome data yet." />;
  return (
    <>
      <div className={styles.chartTall}>
        <ResponsiveContainer width="100%" height="100%">
          <BarChart data={data} margin={{ top: 14, right: 18, bottom: 0, left: 0 }}>
            <CartesianGrid stroke="var(--color-line)" strokeDasharray="3 3" vertical={false} />
            <XAxis dataKey="label" axisLine={false} tickLine={false} minTickGap={18} />
            <YAxis axisLine={false} tickLine={false} width={36} allowDecimals={false} />
            <Tooltip content={<ChartTooltip />} />
            <Bar dataKey="completed" stackId="a" fill={COLORS.blue} radius={[0, 0, 6, 6]} />
            <Bar dataKey="transferred" stackId="a" fill={COLORS.violet} />
            <Bar dataKey="voicemail" stackId="a" fill={COLORS.amber} />
            <Bar dataKey="noAnswer" stackId="a" fill={COLORS.slate} />
            <Bar dataKey="busy" stackId="a" fill={COLORS.sky} />
            <Bar dataKey="failed" stackId="a" fill={COLORS.red} radius={[6, 6, 0, 0]} />
          </BarChart>
        </ResponsiveContainer>
      </div>
      <Legend items={[
        { label: "Completed", value: sum(items, "completed"), color: COLORS.blue },
        { label: "Transferred", value: sum(items, "transferred"), color: COLORS.violet },
        { label: "Voicemail", value: sum(items, "voicemail"), color: COLORS.amber },
        { label: "Missed/failed", value: sum(items, "noAnswer") + sum(items, "busy") + sum(items, "failed"), color: COLORS.red },
      ]} />
    </>
  );
}

function DonutChart({ items, empty }: { items: Array<{ name: string; value: number }>; empty: string }) {
  if (!items.length) return <Empty message={empty} />;
  return (
    <div className={styles.donutWrap}>
      <div className={styles.chart}>
        <ResponsiveContainer width="100%" height="100%">
          <PieChart>
            <Tooltip content={<ChartTooltip />} />
            <Pie data={items} dataKey="value" nameKey="name" innerRadius="58%" outerRadius="82%" paddingAngle={3}>
              {items.map((item, index) => <Cell key={item.name} fill={PIE_COLORS[index % PIE_COLORS.length]} />)}
            </Pie>
          </PieChart>
        </ResponsiveContainer>
      </div>
      <Legend items={items.map((item, index) => ({ label: item.name, value: item.value, color: PIE_COLORS[index % PIE_COLORS.length] }))} />
    </div>
  );
}

function HorizontalBarChart({ items, empty }: { items: Array<{ name: string; value: number }>; empty: string }) {
  if (!items.length) return <Empty message={empty} />;
  const data = items.slice(0, 10);
  return (
    <div className={styles.chart}>
      <ResponsiveContainer width="100%" height="100%">
        <BarChart data={data} layout="vertical" margin={{ top: 6, right: 22, bottom: 6, left: 8 }}>
          <CartesianGrid stroke="var(--color-line)" strokeDasharray="3 3" horizontal={false} />
          <XAxis type="number" hide />
          <YAxis type="category" dataKey="name" width={116} axisLine={false} tickLine={false} tick={{ fontSize: 12, fill: "var(--color-fg-soft)" }} />
          <Tooltip content={<ChartTooltip />} />
          <Bar dataKey="value" fill={COLORS.blue} radius={[0, 10, 10, 0]}>
            <LabelList dataKey="value" position="right" fill="var(--color-fg)" formatter={(value: unknown) => number(Number(value))} />
          </Bar>
        </BarChart>
      </ResponsiveContainer>
    </div>
  );
}

function SentimentTrend({ data }: { data: AnalyticsData["sentimentByDay"] }) {
  if (!data.some((item) => item.analysedCalls > 0)) return <Empty message="No sentiment analysis yet." />;
  const items = data.map((item) => ({ ...item, label: dayLabel(item.date) }));
  return (
    <div className={styles.chart}>
      <ResponsiveContainer width="100%" height="100%">
        <LineChart data={items} margin={{ top: 12, right: 16, bottom: 0, left: 0 }}>
          <CartesianGrid stroke="var(--color-line)" strokeDasharray="3 3" vertical={false} />
          <XAxis dataKey="label" axisLine={false} tickLine={false} minTickGap={22} />
          <YAxis domain={[-1, 1]} axisLine={false} tickLine={false} width={32} />
          <Tooltip content={<ChartTooltip />} />
          <Line type="monotone" dataKey="averageScore" stroke={COLORS.green} strokeWidth={3} dot={false} />
        </LineChart>
      </ResponsiveContainer>
    </div>
  );
}

function AfterHoursChart({ data }: { data: AnalyticsData }) {
  const items = [
    { name: "After hours", value: data.afterHours.totalCalls, fill: COLORS.amber },
    { name: "Connected", value: data.afterHours.connectedCalls, fill: COLORS.blue },
    { name: "Completed", value: data.afterHours.completedCalls, fill: COLORS.green },
  ];
  if (!items[0].value) return <Empty message="No after-hours calls yet." />;
  return (
    <div className={styles.chart}>
      <ResponsiveContainer width="100%" height="100%">
        <BarChart data={items} margin={{ top: 18, right: 18, bottom: 8, left: 8 }}>
          <CartesianGrid stroke="var(--color-line)" strokeDasharray="3 3" vertical={false} />
          <XAxis dataKey="name" axisLine={false} tickLine={false} />
          <YAxis axisLine={false} tickLine={false} width={36} allowDecimals={false} />
          <Tooltip content={<ChartTooltip />} />
          <Bar dataKey="value" radius={[12, 12, 0, 0]}>
            {items.map((item) => <Cell key={item.name} fill={item.fill} />)}
          <LabelList dataKey="value" position="top" fill="var(--color-fg-soft)" />
          </Bar>
        </BarChart>
      </ResponsiveContainer>
    </div>
  );
}

function IntegrationEventsChart({ data }: { data: AnalyticsData }) {
  if (!data.integrationEvents.length) return <Empty message="No integration delivery events yet." />;
  return (
    <div className={styles.chartTall}>
      <ResponsiveContainer width="100%" height="100%">
        <BarChart data={data.integrationEvents.map((item) => ({ ...item, provider: humanize(item.provider) }))} margin={{ top: 14, right: 18, bottom: 0, left: 0 }}>
          <CartesianGrid stroke="var(--color-line)" strokeDasharray="3 3" vertical={false} />
          <XAxis dataKey="provider" axisLine={false} tickLine={false} />
          <YAxis axisLine={false} tickLine={false} width={36} allowDecimals={false} />
          <Tooltip content={<ChartTooltip />} />
          <Bar dataKey="delivered" stackId="events" fill={COLORS.green} radius={[0, 0, 6, 6]} />
          <Bar dataKey="retrying" stackId="events" fill={COLORS.amber} />
          <Bar dataKey="failed" stackId="events" fill={COLORS.red} radius={[6, 6, 0, 0]} />
        </BarChart>
      </ResponsiveContainer>
    </div>
  );
}

function AgentTable({ agents }: { agents: AnalyticsAgentSummary[] }) {
  if (!agents.length) return <Empty message="No agent calls yet." />;
  return <div className={styles.table}><table><thead><tr><th>Agent</th><th>Calls</th><th>Connect rate</th><th>Avg duration</th><th>Bookings</th><th>WhatsApp</th></tr></thead><tbody>{agents.map((agent) => <tr key={agent.agentId}><td><UsersRound size={15} /> {agent.agentName}</td><td>{number(agent.totalCalls)}</td><td>{formatNumber(agent.connectRate, 1)}%</td><td>{formatDuration(agent.avgDurationSeconds)}</td><td>{number(agent.bookingCalls)}</td><td>{number(agent.conversations ?? 0)}</td></tr>)}</tbody></table></div>;
}

function OutcomeTotalsChart({ items }: { items: AnalyticsOutcomeByDay[] }) {
  const totals = [
    { name: "Completed", value: sum(items, "completed") },
    { name: "Transferred", value: sum(items, "transferred") },
    { name: "Voicemail", value: sum(items, "voicemail") },
    { name: "No answer", value: sum(items, "noAnswer") },
    { name: "Busy", value: sum(items, "busy") },
    { name: "Failed", value: sum(items, "failed") },
    { name: "After hours", value: sum(items, "afterHours") },
  ].filter((item) => item.value > 0);
  return <HorizontalBarChart items={totals} empty="No outcomes yet." />;
}

function Legend({ items }: { items: Array<{ label: string; value: number; color: string }> }) {
  return (
    <div className={styles.legend}>
      {items.map((item) => (
        <span key={item.label}><i style={{ background: item.color }} /> {item.label} <strong>{number(item.value)}</strong></span>
      ))}
    </div>
  );
}

function Empty({ message }: { message: string }) {
  return <p className={styles.empty}>{message}</p>;
}

function ChartTooltip({ active, payload, label, suffix = "" }: {
  active?: boolean;
  payload?: Array<{ name?: string; value?: number | string; color?: string; payload?: { name?: string } }>;
  label?: string;
  suffix?: string;
}) {
  if (!active || !payload?.length) return null;
  return (
    <div className={styles.tooltip}>
      {label && <strong>{label}</strong>}
      {payload.map((item) => (
        <span key={`${item.name}-${item.value}`}>
          <i style={{ background: item.color ?? COLORS.blue }} />
          {tooltipName(String(item.name ?? item.payload?.name ?? "Value"))}:{number(Number(item.value ?? 0))}{suffix}
        </span>
      ))}
    </div>
  );
}

/** Raw data keys ("noAnswer", "completed") are humanized; names that are already labels ("WhatsApp") are kept. */
function tooltipName(value: string) {
  return /^[a-z]/.test(value) ? humanize(value) : value;
}

function humanize(value: string) {
  return value.replaceAll("_", " ").replace(/([a-z])([A-Z])/g, "$1 $2").replace(/\b\w/g, (letter) => letter.toUpperCase());
}

function number(value: number) {
  return new Intl.NumberFormat("en").format(value);
}

function formatNumber(value: number, digits = 0) {
  return new Intl.NumberFormat("en", { maximumFractionDigits: digits, minimumFractionDigits: digits }).format(value);
}

/** Dates arrive as "YYYY-MM-DD" days in the workspace's timezone: format them as that day, not as UTC midnight. */
function dayLabel(value: string) {
  const [year, month, day] = value.split("-").map(Number);
  return new Intl.DateTimeFormat("en", { month: "short", day: "numeric" }).format(new Date(year, month - 1, day));
}

function periodLabel(value: string, bucket: AnalyticsTrends["bucket"]) {
  if (bucket === "month") {
    const [year, month] = value.split("-").map(Number);
    return new Intl.DateTimeFormat("en", { month: "short", year: "numeric" }).format(new Date(year, month - 1, 1));
  }
  return bucket === "week" ? `Week of ${dayLabel(value)}` : dayLabel(value);
}

function periodWord(trends: AnalyticsTrends) {
  return trends.bucket === "month" ? "Monthly" : trends.bucket === "week" ? "Weekly" : "Daily";
}

const CHANNEL_LABELS: Record<string, string> = { phone: "Phone", web: "Website", whatsapp: "WhatsApp", other: "Other" };

function channelLabel(value: string) {
  return CHANNEL_LABELS[value] ?? humanize(value);
}

const languageNames = typeof Intl.DisplayNames === "function" ? new Intl.DisplayNames(["en"], { type: "language" }) : null;

function languageLabel(value: string) {
  if (value === "other") return "Other";
  try {
    return languageNames?.of(value) ?? value.toUpperCase();
  } catch {
    return value.toUpperCase();
  }
}

function intentLabel(value: string) {
  const text = value.replaceAll("_", " ").trim();
  return text ? text.charAt(0).toUpperCase() + text.slice(1) : value;
}

function sum<T extends object>(items: T[], key: keyof T) {
  return items.reduce((total, item) => total + Number(item[key] ?? 0), 0);
}
