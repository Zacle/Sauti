import assert from "node:assert/strict";
import test from "node:test";
import { analyticsRange, customAnalyticsRange, MAX_RANGE_DAYS } from "./date-ranges.ts";

const now = new Date(2026, 11, 2, 15, 30);

test("a preset covers whole days, today included", () => {
  const range = analyticsRange("7d", now);
  assert.equal(new Date(range.from).getTime(), new Date(2026, 10, 26).getTime());
  assert.equal(range.to, now.toISOString());
});

test("a picked range runs from the start of the first day to the end of the last", () => {
  const range = customAnalyticsRange(new Date(2026, 10, 3), new Date(2026, 10, 9), now);
  assert.equal(new Date(range.from).getTime(), new Date(2026, 10, 3).getTime());
  assert.equal(new Date(range.to).getTime(), new Date(2026, 10, 9, 23, 59, 59, 999).getTime());
  assert.equal(range.label, "Nov 3, 2026 – Nov 9, 2026");
});

test("a picked range stops at now and swaps reversed days", () => {
  const range = customAnalyticsRange(new Date(2026, 11, 5), new Date(2026, 11, 1), now);
  assert.equal(new Date(range.from).getTime(), new Date(2026, 11, 1).getTime());
  assert.equal(range.to, now.toISOString());
});

test("a picked range is never longer than the server allows", () => {
  const range = customAnalyticsRange(new Date(2020, 0, 1), new Date(2026, 11, 1), now);
  const days = Math.round((new Date(2026, 11, 1).getTime() - new Date(range.from).getTime()) / 86_400_000) + 1;
  assert.equal(days, MAX_RANGE_DAYS);
});
