/** How the bell shows each kind of notification. Pure: the presentation layer maps `look` to an icon. */
export type NotificationLook =
  | "usage" | "delivery" | "missed_call" | "transfer" | "after_hours"
  | "calendar_problem" | "rescheduled" | "cancelled" | "booking";

/** The look for a notification type, and whether it asks someone to act (shown in amber). */
export function describeNotification(type: string): { look: NotificationLook; actionRequired: boolean } {
  if (type.startsWith("billing.")) return { look: "usage", actionRequired: type.endsWith("_used_up") || type === "billing.spending_cap_reached" };
  if (type.startsWith("integration.")) return { look: "delivery", actionRequired: true };
  switch (type) {
    case "call.missed": return { look: "missed_call", actionRequired: true };
    case "call.transfer_failed": return { look: "transfer", actionRequired: true };
    case "call.after_hours": return { look: "after_hours", actionRequired: false };
    case "booking.calendar_sync_failed": return { look: "calendar_problem", actionRequired: true };
    case "booking.rescheduled": return { look: "rescheduled", actionRequired: false };
    case "booking.cancelled": return { look: "cancelled", actionRequired: false };
    default: return { look: "booking", actionRequired: false };
  }
}
