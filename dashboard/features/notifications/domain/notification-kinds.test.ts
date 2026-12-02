import assert from "node:assert/strict";
import test from "node:test";
import { describeNotification } from "./notification-kinds.ts";

test("calls that need a person ask for action; after-hours calls are for information", () => {
  assert.deepEqual(describeNotification("call.missed"), { look: "missed_call", actionRequired: true });
  assert.deepEqual(describeNotification("call.transfer_failed"), { look: "transfer", actionRequired: true });
  assert.deepEqual(describeNotification("call.after_hours"), { look: "after_hours", actionRequired: false });
});

test("usage asks for action only once it is used up", () => {
  assert.equal(describeNotification("billing.minutes_warning").actionRequired, false);
  assert.equal(describeNotification("billing.messages_used_up").actionRequired, true);
});

test("a spending cap warning informs; reaching the cap asks for action", () => {
  assert.deepEqual(describeNotification("billing.spending_cap_warning"), { look: "usage", actionRequired: false });
  assert.deepEqual(describeNotification("billing.spending_cap_reached"), { look: "usage", actionRequired: true });
});

test("booking changes and unknown types fall back calmly", () => {
  assert.equal(describeNotification("booking.calendar_sync_failed").actionRequired, true);
  assert.deepEqual(describeNotification("booking.cancelled"), { look: "cancelled", actionRequired: false });
  assert.deepEqual(describeNotification("booking.confirmed"), { look: "booking", actionRequired: false });
  assert.deepEqual(describeNotification("something.new"), { look: "booking", actionRequired: false });
});
