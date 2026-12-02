export type AnalyticsRangeKey = "7d" | "30d" | "90d";

/** The server never looks back further than this many days (AnalyticsService.MAX_RANGE_DAYS). */
export const MAX_RANGE_DAYS = 366;

export type AnalyticsRange = { from: string; to: string; label: string };

export function analyticsRange(key: AnalyticsRangeKey, now = new Date()): AnalyticsRange & { key: AnalyticsRangeKey; days: number } {
  const days = key === "7d" ? 7 : key === "90d" ? 90 : 30;
  const to = now;
  const from = new Date(to);
  // Whole days, today included: "7 days" is today and the six days before it.
  from.setHours(0, 0, 0, 0);
  from.setDate(from.getDate() - (days - 1));
  return {
    key,
    label: key === "7d" ? "Last 7 days" : key === "90d" ? "Last 90 days" : "Last 30 days",
    days,
    from: from.toISOString(),
    to: to.toISOString(),
  };
}

/**
 * A range picked on the calendar: from the start of the first day to the end of the last one, never
 * past now and never longer than {@link MAX_RANGE_DAYS}.
 */
export function customAnalyticsRange(first: Date, last: Date, now = new Date()): AnalyticsRange {
  const [start, end] = first <= last ? [first, last] : [last, first];
  const from = new Date(start);
  from.setHours(0, 0, 0, 0);
  const to = new Date(end);
  to.setHours(23, 59, 59, 999);
  if (to > now) to.setTime(now.getTime());
  if (from > to) from.setTime(new Date(to).setHours(0, 0, 0, 0));
  const earliest = new Date(to);
  earliest.setHours(0, 0, 0, 0);
  earliest.setDate(earliest.getDate() - (MAX_RANGE_DAYS - 1));
  if (from < earliest) from.setTime(earliest.getTime());
  const day = new Intl.DateTimeFormat("en", { month: "short", day: "numeric", year: "numeric" });
  return { from: from.toISOString(), to: to.toISOString(), label: `${day.format(from)} – ${day.format(to)}` };
}

export const analyticsRangeOptions: Array<{ key: AnalyticsRangeKey; label: string }> = [
  { key: "7d", label: "7 days" },
  { key: "30d", label: "30 days" },
  { key: "90d", label: "90 days" },
];
