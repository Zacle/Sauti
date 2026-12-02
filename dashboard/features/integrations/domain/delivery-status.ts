import type { IntegrationDelivery } from "@/lib/api/integrations";

export type DeliveryTone = "success" | "progress" | "warning" | "danger";

export type DeliveryStatus = {
  tone: DeliveryTone;
  /** Short label, for example "Retrying". */
  label: string;
  /** One plain sentence on what happened and what happens next. */
  detail: string;
  /** A failed delivery can be sent again once its cause is fixed. */
  canRetry: boolean;
};

const DEFAULT_MAX_ATTEMPTS = 5;

/**
 * What a post-call delivery's state means to the person reading it. A delivery that is still being
 * retried is not reported as failed: it fails only once Sauti has stopped trying.
 */
export function describeDelivery(delivery: IntegrationDelivery, now = Date.now()): DeliveryStatus {
  const max = delivery.maxAttempts ?? DEFAULT_MAX_ATTEMPTS;
  const error = delivery.lastError?.trim();
  switch (delivery.status) {
    case "delivered":
      return {
        tone: "success",
        label: "Sent",
        detail: delivery.attempts > 1 ? `Went through on attempt ${delivery.attempts}` : "Went through first time",
        canRetry: false,
      };
    case "skipped":
      return { tone: "warning", label: "Skipped", detail: error ? `Not sent: ${error}` : "Not sent", canRetry: false };
    case "pending":
      return { tone: "progress", label: "Sending", detail: "Waiting to send", canRetry: false };
    case "retrying": {
      const next = delivery.nextAttemptAt ? ` Next try ${relativeTime(delivery.nextAttemptAt, now)}.` : "";
      return {
        tone: "progress",
        label: "Retrying",
        detail: `Attempt ${delivery.attempts} of ${max} didn't go through${error ? `: ${error}` : ""}.${next}`,
        canRetry: false,
      };
    }
    case "failed": {
      const tries = delivery.attempts === 1 ? "after 1 attempt" : `after ${delivery.attempts} attempts`;
      return { tone: "danger", label: "Failed", detail: `Stopped ${tries}${error ? `: ${error}` : ""}`, canRetry: true };
    }
    default:
      return { tone: "warning", label: delivery.status, detail: error ?? "", canRetry: false };
  }
}

/** "just now", "in 4 min", "3 h ago", "2 d ago". */
export function relativeTime(value: string | null | undefined, now = Date.now()) {
  if (!value) return "";
  const diff = new Date(value).getTime() - now;
  const future = diff > 0;
  const minutes = Math.round(Math.abs(diff) / 60_000);
  if (minutes < 1) return future ? "in under a minute" : "just now";
  const amount = minutes < 60 ? `${minutes} min` : minutes < 60 * 24 ? `${Math.round(minutes / 60)} h` : `${Math.round(minutes / (60 * 24))} d`;
  return future ? `in ${amount}` : `${amount} ago`;
}
