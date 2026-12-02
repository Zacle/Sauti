"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { LoaderCircle, RotateCw } from "lucide-react";
import { toast } from "sonner";
import {
  getIntegrationDeliveries,
  retryIntegrationDelivery,
  type IntegrationCatalogEntry,
  type IntegrationDelivery,
} from "@/lib/api/integrations";
import { Button } from "@/components/ui/button";
import { Badge, Card, Tabs, TabsCount, TabsList, TabsTrigger } from "@/components/ui/primitives";
import { IntegrationLogo } from "@/features/integrations/presentation/IntegrationLogo";
import { describeDelivery, relativeTime, type DeliveryTone } from "@/features/integrations/domain/delivery-status";

type View = "all" | "attention";

const badgeTone: Record<DeliveryTone, "success" | "signal" | "warning" | "danger"> = {
  success: "success",
  progress: "signal",
  warning: "warning",
  danger: "danger",
};

const COLLAPSED = 8;

/**
 * What Sauti sent to connected tools after each call: sent, still retrying, or stopped. A stopped
 * delivery can be sent again once its cause (an expired token, a missing setting) is fixed.
 */
export function RecentDeliveries({ catalog, onRetried }: {
  catalog: IntegrationCatalogEntry[];
  onRetried?: () => void;
}) {
  const [deliveries, setDeliveries] = useState<IntegrationDelivery[] | null>(null);
  const [view, setView] = useState<View>("all");
  const [expanded, setExpanded] = useState(false);
  const [retrying, setRetrying] = useState("");

  const load = useCallback(() => getIntegrationDeliveries().then(setDeliveries).catch(() => setDeliveries([])), []);
  useEffect(() => { void load(); }, [load]);

  if (!deliveries || deliveries.length === 0) return null;

  const needsAttention = deliveries.filter((delivery) => delivery.status === "failed");
  const shown = view === "attention" ? needsAttention : deliveries;
  const visible = expanded ? shown : shown.slice(0, COLLAPSED);
  const nameOf = (provider: string) => catalog.find((entry) => entry.provider === provider)?.name ?? provider;

  async function retry(delivery: IntegrationDelivery) {
    setRetrying(delivery.id);
    try {
      const updated = await retryIntegrationDelivery(delivery.id);
      setDeliveries((current) => current?.map((item) => (item.id === updated.id ? updated : item)) ?? null);
      toast.success(`${nameOf(delivery.provider)} will be sent again`);
      onRetried?.();
    } catch (caught) {
      toast.error(caught instanceof Error ? caught.message : "Couldn't send it again.");
    } finally {
      setRetrying("");
    }
  }

  return (
    <section className="grid gap-3" aria-labelledby="recent-deliveries">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h2 id="recent-deliveries" className="m-0 text-[0.95rem] font-semibold tracking-[-0.01em] text-ink">After-call deliveries</h2>
          <p className="m-0 mt-0.5 text-[0.8rem] text-fg-muted">
            What your agents sent to connected tools after each call. A send that doesn&apos;t go through is tried again, up to {deliveries[0]?.maxAttempts ?? 5} times.
          </p>
        </div>
        <Tabs value={view} onValueChange={(value) => { setView(value as View); setExpanded(false); }}>
          <TabsList aria-label="Show">
            <TabsTrigger value="all">All<TabsCount>{deliveries.length}</TabsCount></TabsTrigger>
            <TabsTrigger value="attention">Needs attention<TabsCount>{needsAttention.length}</TabsCount></TabsTrigger>
          </TabsList>
        </Tabs>
      </div>

      <Card className="overflow-hidden p-0">
        {visible.length === 0 ? (
          <p className="m-0 px-4 py-6 text-center text-[0.82rem] text-fg-muted sm:px-5">Nothing needs attention. Every recent delivery was sent or is still being tried.</p>
        ) : (
          <ul className="m-0 list-none divide-y divide-line p-0">
            {visible.map((delivery) => {
              const state = describeDelivery(delivery);
              return (
                <li key={delivery.id} className="flex flex-wrap items-center gap-x-3 gap-y-2 px-4 py-3 sm:flex-nowrap sm:px-5">
                  <span className="grid size-8 shrink-0 place-items-center rounded-[var(--radius-control)] border border-line bg-surface">
                    <IntegrationLogo provider={delivery.provider} fallback={<span className="text-[0.7rem] font-semibold text-fg-soft">{nameOf(delivery.provider).slice(0, 1)}</span>} />
                  </span>
                  <div className="min-w-0 flex-1">
                    <p className="m-0 flex items-center gap-2 text-[0.85rem] font-medium text-ink">
                      {nameOf(delivery.provider)}
                      <Badge tone={badgeTone[state.tone]}>{state.label}</Badge>
                    </p>
                    <p className="m-0 mt-0.5 line-clamp-2 break-words text-[0.76rem] leading-snug text-fg-muted" title={state.detail}>{state.detail}</p>
                  </div>
                  <div className="flex shrink-0 items-center gap-3 text-[0.76rem] text-fg-muted max-sm:w-full max-sm:justify-between">
                    <span className="tabular-nums">{relativeTime(delivery.createdAt)}</span>
                    <Link href={`/calls?call=${encodeURIComponent(delivery.callId)}`} className="text-fg-soft underline-offset-2 hover:text-ink hover:underline">View call</Link>
                    {state.canRetry ? (
                      <Button variant="secondary" size="xs" disabled={retrying === delivery.id} onClick={() => void retry(delivery)}>
                        {retrying === delivery.id ? <LoaderCircle className="spin" /> : <RotateCw />} Send again
                      </Button>
                    ) : null}
                  </div>
                </li>
              );
            })}
          </ul>
        )}
        {shown.length > COLLAPSED ? (
          <div className="border-t border-line px-4 py-2 sm:px-5">
            <Button variant="ghost" size="xs" onClick={() => setExpanded((value) => !value)}>
              {expanded ? "Show fewer" : `Show all ${shown.length}`}
            </Button>
          </div>
        ) : null}
      </Card>
    </section>
  );
}
