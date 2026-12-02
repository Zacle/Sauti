"use client";

import { useEffect, useState } from "react";
import { LoaderCircle, RotateCw, Send } from "lucide-react";
import { toast } from "sonner";
import { getCallDeliveries, retryIntegrationDelivery, type IntegrationDelivery } from "@/lib/api/integrations";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/primitives";
import { IntegrationLogo } from "@/features/integrations/presentation/IntegrationLogo";
import { describeDelivery, type DeliveryTone } from "@/features/integrations/domain/delivery-status";

const badgeTone: Record<DeliveryTone, "success" | "signal" | "warning" | "danger"> = {
  success: "success",
  progress: "signal",
  warning: "warning",
  danger: "danger",
};

const NAMES: Record<string, string> = {
  custom_webhook: "Webhook", email: "Email", slack: "Slack", google_sheets: "Google Sheets",
  hubspot: "HubSpot", salesforce: "Salesforce", whatsapp: "WhatsApp",
};

/**
 * Where this call's results were sent after it ended (email, Slack, CRM, sheet, webhook), and whether
 * each one went through. Hidden when nothing was set up to receive them.
 */
export function CallDeliveries({ callId }: { callId: string }) {
  const [deliveries, setDeliveries] = useState<IntegrationDelivery[] | null>(null);
  const [retrying, setRetrying] = useState("");

  useEffect(() => {
    let cancelled = false;
    setDeliveries(null);
    getCallDeliveries(callId)
      .then((items) => { if (!cancelled) setDeliveries(items); })
      .catch(() => { if (!cancelled) setDeliveries([]); });
    return () => { cancelled = true; };
  }, [callId]);

  if (!deliveries || deliveries.length === 0) return null;

  async function retry(delivery: IntegrationDelivery) {
    setRetrying(delivery.id);
    try {
      const updated = await retryIntegrationDelivery(delivery.id);
      setDeliveries((current) => current?.map((item) => (item.id === updated.id ? updated : item)) ?? null);
      toast.success(`${NAMES[delivery.provider] ?? delivery.provider} will be sent again`);
    } catch (caught) {
      toast.error(caught instanceof Error ? caught.message : "Couldn't send it again.");
    } finally {
      setRetrying("");
    }
  }

  return (
    <section>
      <p className="m-0 mb-3 flex items-center gap-2 text-xs font-medium text-fg-muted"><Send className="size-3.5" /> Sent after the call</p>
      <ul className="m-0 grid list-none gap-2.5 p-0">
        {deliveries.map((delivery) => {
          const state = describeDelivery(delivery);
          const name = NAMES[delivery.provider] ?? delivery.provider;
          return (
            <li key={delivery.id} className="flex items-start gap-2.5">
              <span className="grid size-7 shrink-0 place-items-center rounded-[var(--radius-control)] border border-line bg-surface">
                <IntegrationLogo provider={delivery.provider} fallback={<span className="text-[0.65rem] font-semibold text-fg-soft">{name.slice(0, 1)}</span>} />
              </span>
              <div className="min-w-0 flex-1">
                <p className="m-0 flex items-center gap-2 text-sm text-ink">{name}<Badge tone={badgeTone[state.tone]}>{state.label}</Badge></p>
                <p className="m-0 mt-0.5 break-words text-xs leading-snug text-fg-muted">{state.detail}</p>
              </div>
              {state.canRetry ? (
                <Button variant="secondary" size="xs" disabled={retrying === delivery.id} onClick={() => void retry(delivery)}>
                  {retrying === delivery.id ? <LoaderCircle className="spin" /> : <RotateCw />} Send again
                </Button>
              ) : null}
            </li>
          );
        })}
      </ul>
    </section>
  );
}
