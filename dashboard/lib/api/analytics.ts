import type { AnalyticsData } from "@/types/api";
import { apiBlobRequest, apiRequest } from "./client";

export type AnalyticsFilters = {
  from: string;
  to: string;
  agentId?: string;
};

function query(filters: AnalyticsFilters, extra?: Record<string, string>) {
  const params = new URLSearchParams({
    from: filters.from,
    to: filters.to,
    ...(filters.agentId ? { agentId: filters.agentId } : {}),
    ...extra,
  });
  return params.toString();
}

export function loadAnalytics(filters: AnalyticsFilters): Promise<AnalyticsData> {
  return apiRequest<AnalyticsData>(`/analytics/overview?${query(filters)}`);
}

/** Downloads the range as CSV (one row per day, week or month). */
export async function downloadAnalyticsCsv(filters: AnalyticsFilters) {
  const blob = await apiBlobRequest(`/analytics/export?${query(filters)}`);
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = `sauti-analytics-${filters.from.slice(0, 10)}-to-${filters.to.slice(0, 10)}.csv`;
  link.click();
  URL.revokeObjectURL(url);
}
