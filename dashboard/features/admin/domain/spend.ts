/** Money as admins read it on caps: "USD 12.40". */
export function formatMoney(currency: string, amount: number) {
  return `${currency} ${Number(amount).toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
}

/** Share of the monthly cap already spent, rounded down, 0 when there is no cap. */
export function percentOfCap(spent: number, cap: number) {
  if (!cap || cap <= 0) return 0;
  return Math.floor((spent / cap) * 100);
}

/** "calm" under 80%, "near" from 80%, "reached" at or over the cap. */
export function capTone(spent: number, cap: number): "calm" | "near" | "reached" {
  if (cap > 0 && spent >= cap) return "reached";
  return percentOfCap(spent, cap) >= 80 ? "near" : "calm";
}

/** "EUR 3.20, GBP 1.00" for spend the cap cannot count, or "" when there is none. */
export function otherCurrencyText(other: Record<string, number> | null | undefined) {
  return Object.entries(other ?? {}).map(([currency, amount]) => formatMoney(currency, amount)).join(", ");
}
