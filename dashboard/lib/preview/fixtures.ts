/**
 * Sample data for the dev-only console preview (NEXT_PUBLIC_SAUTI_PREVIEW=true).
 * Loaded lazily from lib/api/client.ts, so it never ships in production builds.
 * Everything here is fictional.
 */

import { ApiError } from "@/lib/api/client";
import type { AgentVersion } from "@/types/api";

const DAY = 86_400_000;
const now = Date.now();
const iso = (t: number) => new Date(t).toISOString();
const dayKey = (offset: number) => iso(now - offset * DAY).slice(0, 10);

const agentDefaults = {
  twilioPhoneNumberSid: null,
  phoneNumberOrderId: null,
  phoneNumberAssignedAt: null,
  greetingMessage: "Hello, thanks for calling Bright Smile Dental. How can I help you today?",
  systemPrompt: "You are the friendly front desk for Bright Smile Dental in Nairobi. Book cleanings and check-ups, answer questions about opening hours and prices, and take a message when you can't help.",
  ttsVoiceId: "nia",
  humanTransferNumber: "+254 20 765 4000",
  escalationPhrases: ["speak to a person", "manager"],
  knowledgeBase: "Open Mon–Fri 8:00–18:00, Sat 9:00–13:00. Cleaning from KES 3,500.",
  operatingHours: null,
  afterHoursBehavior: "take_message",
  afterHoursMessage: "We're closed right now. Leave your name and number and we'll call you back.",
  maxCallDurationSeconds: 600,
  saveTranscript: true,
  recordCalls: false,
  bargeInSensitivity: 0.7,
  bargeInGraceMs: 250,
  endCallOnSilenceSeconds: 300,
  reminderAfterSilenceSeconds: 30,
  maxReminders: 2,
  detectVoicemail: true,
  handleCallScreening: true,
  dtmfEnabled: false,
  dtmfTerminationKey: "#",
  dtmfInputTimeoutSeconds: 5,
  dtmfMaxDigits: 12,
  dtmfDigitMappings: {},
  sttEndpointingMs: 300,
  sttVocabularyDomain: "dental",
  sttBoostedKeywords: "cleaning, whitening, filling",
  safetyGuardrails: [],
  postCallExtractionFields: ["caller_name", "reason"],
  bookingRequiredFields: ["name", "phone"],
  bookingNotificationChannels: ["console", "email"],
  bookingNotificationRecipient: null,
  businessType: "dental_clinic",
  primaryUseCase: "appointment_booking",
  businessWebsite: "https://brightsmile.example",
  bookableServices: ["Dental cleaning", "General check-up", "Whitening consultation", "Filling"],
  calendarProvider: "google",
  routingPolicy: null,
  voiceProfile: "warm",
  webVoiceEnabled: true,
  webVoicePublicId: "preview-web-voice",
  webVoiceAllowedOrigins: [],
  webVoiceRequireConsent: true,
  whatsappEnabled: false,
  whatsappPhoneNumberId: null,
};

const agents = [
  {
    id: "agent-front-desk",
    name: "Front desk",
    description: "Books cleanings and check-ups, answers opening hours and pricing questions.",
    active: true,
    defaultLanguage: "en",
    supportedLanguages: ["en", "sw"],
    timezone: "Africa/Nairobi",
    twilioPhoneNumber: "+254 20 765 4321",
    phoneNumberStatus: "active",
    phoneNumberProvider: "telnyx",
    bookingEnabled: true,
    defaultBookingDurationMinutes: 30,
    llmTier: "standard",
    createdAt: iso(now - 64 * DAY),
    updatedAt: iso(now - 2 * DAY),
  },
  {
    id: "agent-after-hours",
    name: "After hours",
    description: "Takes messages and books callbacks when the clinic is closed.",
    active: true,
    defaultLanguage: "en",
    supportedLanguages: ["en", "fr"],
    timezone: "Africa/Nairobi",
    twilioPhoneNumber: null,
    phoneNumberStatus: null,
    phoneNumberProvider: null,
    bookingEnabled: true,
    defaultBookingDurationMinutes: 30,
    llmTier: "standard",
    createdAt: iso(now - 30 * DAY),
    updatedAt: iso(now - 5 * DAY),
  },
  {
    id: "agent-billing",
    name: "Billing questions",
    description: "Draft agent for insurance and invoice questions.",
    active: false,
    defaultLanguage: "en",
    supportedLanguages: ["en"],
    timezone: "Africa/Nairobi",
    twilioPhoneNumber: null,
    phoneNumberStatus: null,
    phoneNumberProvider: null,
    bookingEnabled: false,
    defaultBookingDurationMinutes: 30,
    llmTier: "standard",
    createdAt: iso(now - 3 * DAY),
    updatedAt: iso(now - 1 * DAY),
  },
].map((agent) => ({ ...agentDefaults, ...agent }));

const outcomes = ["booking", "faq_answered", "completed", "booking", "transferred", "no_answer", "faq_answered", "voicemail", "booking", "unanswered"];
const intents = ["book_cleaning", "opening_hours", "reschedule", "book_checkup", "billing_question", null, "pricing", null, "book_whitening", "directions"];
const callers = ["+254 712 004 118", "+254 733 218 904", "+254 701 552 310", "+33 6 12 44 81 09", "+254 722 908 441", "+255 754 118 220", "+254 790 334 017"];

const calls = Array.from({ length: 48 }, (_, i) => {
  const started = now - i * 0.37 * DAY - (i % 6) * 2_700_000;
  const outcome = outcomes[i % outcomes.length];
  const duration = outcome === "no_answer" || outcome === "unanswered" ? 0 : 38 + ((i * 41) % 240);
  const agentId = i % 4 === 3 ? "agent-after-hours" : "agent-front-desk";
  return {
    id: `call-${1000 + i}`,
    agentId,
    twilioCallSid: `v3:${i}`,
    callerNumber: callers[i % callers.length],
    direction: i % 9 === 0 ? "test" : "inbound",
    languageDetected: i % 5 === 0 ? "sw" : i % 11 === 0 ? "fr" : "en",
    startedAt: iso(started),
    endedAt: iso(started + duration * 1000),
    durationSeconds: duration,
    outcome,
    transcript: null,
    recordingUrl: null,
    failureReason: outcome === "unanswered" ? "agent_unavailable" : null,
    callSummary: outcome === "booking"
      ? "Caller asked for a cleaning this week and accepted the first morning slot. Confirmation SMS sent."
      : outcome === "transferred"
        ? "Caller had a question about an invoice and asked to speak to someone; transferred to reception."
        : null,
    sentiment: i % 4 === 0 ? "positive" : i % 13 === 0 ? "negative" : "neutral",
    intent: intents[i % intents.length],
    transferStatus: outcome === "transferred" ? "completed" : null,
    afterHours: agentId === "agent-after-hours",
    // The newest phone call is still having its conversation fetched from the provider.
    recordStatus: i === 1 ? "transcript" : null,
  };
});

const services = ["Dental cleaning", "General check-up", "Whitening consultation", "Follow-up visit", "Filling"];
const names = ["Amani Kariuki", "Wanjiru Mwangi", "Otieno Juma", "Fatuma Ali", "Brian Odhiambo", "Aisha Noor", "Claire Dubois", "Peter Njoroge"];
const bookingCalls = calls.filter((call) => call.outcome === "booking");

const bookings = Array.from({ length: 16 }, (_, i) => {
  const appointment = now + (i - 5) * 0.75 * DAY;
  const at = new Date(appointment);
  at.setHours(8 + ((i * 3) % 9), i % 2 ? 30 : 0, 0, 0);
  return {
    id: `booking-${i + 1}`,
    bookingReference: `BSD-${2041 + i}`,
    agentId: i % 5 === 4 ? "agent-after-hours" : "agent-front-desk",
    callId: bookingCalls[i]?.id ?? null,
    callerName: names[i % names.length],
    callerPhone: callers[i % callers.length],
    callerEmail: null,
    serviceType: services[i % services.length],
    bookedAt: iso(now - (16 - i) * 0.6 * DAY),
    appointmentAt: at.toISOString(),
    durationMinutes: i % 3 === 0 ? 45 : 30,
    externalEventId: null,
    status: i === 6 ? "cancelled" : "confirmed",
    confirmationSent: true,
    capturedData: {},
    calendarSyncStatus: i === 9 ? "failed" : "synced",
    calendarSyncError: i === 9 ? "Calendar token expired" : null,
  };
});

const turns = [
  { turnIndex: 1, callerTranscript: "Habari, nataka ku-book a cleaning this week.", agentResponse: "Sawa. Thursday at 9:00 or Friday at 10:30 are open. Which suits you?", language: "sw", interrupted: false },
  { turnIndex: 2, callerTranscript: "Thursday at nine, please.", agentResponse: "Done — you're booked for Thursday at 9:00 with Dr. Achieng. I'll text a confirmation.", language: "en", interrupted: false },
  { turnIndex: 3, callerTranscript: "Asante sana.", agentResponse: "Karibu! See you Thursday.", language: "sw", interrupted: false },
];

const delta = (value: number, previous: number) => ({
  value,
  previousValue: previous,
  percentChange: previous ? Math.round(((value - previous) / previous) * 1000) / 10 : 0,
});

const summary = {
  totalCalls: 412,
  attemptedCalls: 412,
  connectedCalls: 389,
  completedCalls: 352,
  faqAnsweredCalls: 121,
  transferredCalls: 18,
  voicemailCalls: 9,
  bookingCalls: 164,
  totalDurationSeconds: 49_850,
  connectRate: 94.4,
  averageDurationSeconds: 128,
  avgTurnsPerCall: 6.1,
  avgSttLatencyMs: 182,
  avgLlmLatencyMs: 410,
  avgTtsLatencyMs: 205,
  totalCallsDelta: delta(412, 361),
  connectRateDelta: delta(94.4, 92.1),
  totalDurationSecondsDelta: delta(49_850, 47_100),
  averageDurationSecondsDelta: delta(128, 136),
  bookingCallsDelta: delta(164, 139),
  transferredCallsDelta: delta(18, 22),
  conversations: 45,
  conversationsDelta: delta(45, 38),
};

const daysBack = (n: number, fn: (i: number) => Record<string, unknown>) =>
  Array.from({ length: n }, (_, i) => ({ date: dayKey(n - 1 - i), ...fn(i) }));

const volume = (i: number) => 18 + Math.round(9 * Math.sin(i / 1.7) + (i % 7 === 5 || i % 7 === 6 ? -8 : 4) + i * 0.4);

const whatsappConversations: Array<Record<string, unknown>> = [
  { id: "wa-1", agentId: "agent-front-desk", customerNumber: "+254 712 004 118", customerName: "Amani Kariuki", mode: "ai", status: "open", unreadCount: 2, lastMessagePreview: "Can I move my cleaning to Friday?", lastMessageAt: iso(now - 6 * 60_000), lastCustomerMessageAt: iso(now - 6 * 60_000), replyWindowEndsAt: iso(now - 6 * 60_000 + DAY), needsAttention: false, attentionReason: null, updatedAt: iso(now - 60_000), closedReason: null },
  { id: "wa-2", agentId: "agent-front-desk", customerNumber: "+254 733 218 904", customerName: "Wanjiru Mwangi", mode: "human", status: "open", unreadCount: 1, lastMessagePreview: "Thank you, see you then!", lastMessageAt: iso(now - 2 * 3_600_000), lastCustomerMessageAt: iso(now - 2 * 3_600_000), replyWindowEndsAt: iso(now - 2 * 3_600_000 + DAY), needsAttention: true, attentionReason: "waiting_for_team", updatedAt: iso(now - 60_000), closedReason: null },
  { id: "wa-3", agentId: "agent-after-hours", customerNumber: "+33 6 12 44 81 09", customerName: "Claire Dubois", mode: "ai", status: "open", unreadCount: 0, lastMessagePreview: "Do you accept AXA insurance?", lastMessageAt: iso(now - DAY - 3_600_000), lastCustomerMessageAt: iso(now - DAY - 3_600_000), replyWindowEndsAt: iso(now - 3_600_000), needsAttention: true, attentionReason: "agent_failed", updatedAt: iso(now - 60_000), closedReason: null },
  { id: "wa-4", agentId: "agent-front-desk", customerNumber: "+254 722 650 311", customerName: "Otieno Ouma", mode: "human", status: "closed", unreadCount: 0, lastMessagePreview: "Thanks, all sorted.", lastMessageAt: iso(now - 3 * DAY), lastCustomerMessageAt: iso(now - 3 * DAY), replyWindowEndsAt: iso(now - 2 * DAY), needsAttention: false, attentionReason: null, updatedAt: iso(now - 2 * DAY), closedReason: "inactive" },
];

const whatsappTemplates = [
  { name: "appointment_follow_up", language: "en", category: "UTILITY", headerText: "", bodyText: "Hi {{1}}, this is Bright Smile Dental following up on your message. Would {{2}} suit you?",
    fields: [{ key: "body.1", component: "body", name: "1", placeholder: "{{1}}" }, { key: "body.2", component: "body", name: "2", placeholder: "{{2}}" }] },
  { name: "reconnect", language: "en", category: "UTILITY", headerText: "Bright Smile Dental", bodyText: "Hello {{first_name}}, we have an update about your enquiry. Reply to continue.",
    fields: [{ key: "body.first_name", component: "body", name: "first_name", placeholder: "{{first_name}}" }] },
];

function whatsappPage(params: URLSearchParams) {
  const view = params.get("view") ?? "open";
  const query = (params.get("q") ?? "").trim().toLowerCase();
  const items = whatsappConversations.filter((item) => {
    if (view === "closed" ? item.status !== "closed" : item.status === "closed") return false;
    if (view === "attention" && !item.needsAttention) return false;
    return !query || [item.customerName, item.customerNumber, item.lastMessagePreview]
      .some((field) => String(field ?? "").toLowerCase().includes(query));
  });
  return { items: structuredClone(items), nextCursor: null };
}

const routes: Record<string, unknown> = {
  "GET /workspaces/tenant-preview/api-keys": [
    { id: "key-1", name: "CRM sync", hint: "sauti_sk_3f9a1c2e_…", access: "READ_ONLY", createdAt: iso(now - 86_400_000 * 30), lastUsedAt: iso(now - 3_600_000), revokedAt: null },
    { id: "key-2", name: "Old website form", hint: "sauti_sk_7b20d4aa_…", access: "FULL", createdAt: iso(now - 86_400_000 * 90), lastUsedAt: iso(now - 86_400_000 * 40), revokedAt: iso(now - 86_400_000 * 35) },
  ],
  "GET /activity": [
    { id: "a-1", action: "member.role_changed", actor: "owner@brightsmile.example", summary: "Changed joseph@brightsmile.example from Member to Admin", at: iso(now - 3_600_000 * 2) },
    { id: "a-2", action: "invitation.sent", actor: "amina.otieno@brightsmile.example", summary: "Invited reception@brightsmile.example as Member", at: iso(now - 86_400_000 * 2) },
    { id: "a-3", action: "api_key.created", actor: "owner@brightsmile.example", summary: "Created API key \"CRM sync\" with read-only access", at: iso(now - 86_400_000 * 30) },
  ],
  "GET /me/activity": [
    { id: "s-1", action: "session.started", actor: "owner@brightsmile.example", summary: "Signed in", at: iso(now - 3_600_000) },
    { id: "s-2", action: "password.changed", actor: "owner@brightsmile.example", summary: "Changed the password", at: iso(now - 86_400_000 * 6) },
  ],
  "GET /me/deletion-impact": [{ workspaceId: "tenant-preview", name: "Bright Smile Dental", otherMembers: 2 }],
  "GET /workspaces/tenant-preview/members": [
    { userId: "user-preview", email: "owner@brightsmile.example", displayName: "Achieng Otieno", role: "OWNER", joinedAt: iso(now - 86_400_000 * 120) },
    { userId: "user-amina", email: "amina.otieno@brightsmile.example", displayName: "Amina Otieno", role: "ADMIN", joinedAt: iso(now - 86_400_000 * 40) },
    { userId: "user-joseph", email: "joseph@brightsmile.example", displayName: null, role: "MEMBER", joinedAt: iso(now - 86_400_000 * 9) },
  ],
  "GET /workspaces/tenant-preview/invitations": [
    { id: "inv-1", email: "reception@brightsmile.example", role: "MEMBER", createdAt: iso(now - 86_400_000 * 2), expiresAt: iso(now + 86_400_000 * 5), expired: false },
  ],
  "GET /invitations/preview": { workspaceName: "Bright Smile Dental", email: "reception@brightsmile.example", role: "MEMBER", expiresAt: iso(now + 86_400_000 * 5), accountExists: false },
  "GET /agents": agents,
  "GET /agents/readiness": agents.map((agent) => ({
    agentId: agent.id,
    businessDetailsComplete: true,
    calendarRequired: true,
    calendarConfigured: agent.id !== "agent-billing",
    phoneNumberConfigured: Boolean(agent.twilioPhoneNumber),
    webVoiceConfigured: true,
    whatsappConfigured: false,
    channelConfigured: agent.id !== "agent-billing",
    active: agent.active,
    readyToActivate: agent.id !== "agent-billing",
    nextStep: agent.active ? "ready" : "connect_calendar",
    missingRequiredVariables: [],
  })),
  "GET /agents/stats": [
    { agentId: "agent-front-desk", totalCalls: 318, bookingCalls: 141, bookingRate: 44.3 },
    { agentId: "agent-after-hours", totalCalls: 94, bookingCalls: 23, bookingRate: 24.5 },
    { agentId: "agent-billing", totalCalls: 0, bookingCalls: 0, bookingRate: 0 },
  ],
  "GET /calls": calls,
  "GET /bookings": bookings,
  "GET /tenant/onboarding-status": { registered: true, emailVerified: true, hasAgent: true, hasActiveAgent: true, hasProvisionedNumber: true, nextStep: "ready" },
  "GET /analytics/summary": summary,
  "GET /analytics/daily": daysBack(14, (i) => ({ callCount: volume(i) })),
  "GET /analytics/outcomes-by-day": daysBack(30, (i) => {
    const v = volume(i % 14);
    return { completed: Math.round(v * 0.78), transferred: i % 5 === 0 ? 1 : 0, voicemail: i % 7 === 0 ? 1 : 0, noAnswer: Math.round(v * 0.05), busy: 0, failed: i % 11 === 0 ? 1 : 0, afterHours: Math.round(v * 0.18) };
  }),
  "GET /analytics/connect-rate-by-day": daysBack(30, (i) => {
    const attempts = volume(i % 14);
    const connected = Math.round(attempts * (0.9 + (i % 4) * 0.02));
    return { attempts, connected, rate: Math.round((connected / attempts) * 1000) / 10 };
  }),
  "GET /analytics/funnel": { attempted: 412, connected: 389, completed: 352 },
  "GET /analytics/by-language": [
    { language: "en", callCount: 268 },
    { language: "sw", callCount: 117 },
    { language: "fr", callCount: 27 },
  ],
  "GET /analytics/by-channel": [
    { channel: "phone", totalCalls: 296, connectedCalls: 279, completedCalls: 251, bookingCalls: 121, connectRate: 94.3 },
    { channel: "web", totalCalls: 71, connectedCalls: 67, completedCalls: 62, bookingCalls: 25, connectRate: 94.4 },
    { channel: "whatsapp", totalCalls: 45, connectedCalls: 45, completedCalls: 41, bookingCalls: 18, connectRate: 100 },
  ],
  "GET /analytics/top-intents": [
    { intent: "book_cleaning", callCount: 96 },
    { intent: "opening_hours", callCount: 71 },
    { intent: "reschedule", callCount: 48 },
    { intent: "pricing", callCount: 39 },
    { intent: "book_checkup", callCount: 34 },
    { intent: "billing_question", callCount: 18 },
  ],
  "GET /analytics/trends": {
    bucket: "day",
    timezone: "Africa/Nairobi",
    channels: ["phone", "web", "whatsapp"],
    languages: ["en", "sw", "fr"],
    intents: ["book_cleaning", "opening_hours", "reschedule", "pricing", "book_checkup", "other"],
    points: daysBack(30, (i) => {
      const total = volume(i % 14);
      const whatsapp = Math.round(total * 0.11);
      const web = Math.round(total * 0.17);
      const sw = Math.round(total * (0.22 + (i % 6) * 0.02));
      const fr = i % 3 === 0 ? 2 : 1;
      const share = (weight: number) => Math.round(total * weight);
      return {
        total,
        channels: { phone: total - whatsapp - web, web, whatsapp },
        languages: { en: total - sw - fr, sw, fr },
        intents: { book_cleaning: share(0.24), opening_hours: share(i > 20 ? 0.24 : 0.14), reschedule: share(0.12), pricing: share(0.09), book_checkup: share(0.08), other: share(0.1) },
      };
    }),
  },
  "GET /analytics/sentiment-by-day": daysBack(30, (i) => {
    const analysedCalls = volume(i % 14);
    return { analysedCalls, averageScore: 0.42 + (i % 5) * 0.03, positive: Math.round(analysedCalls * 0.46), neutral: Math.round(analysedCalls * 0.44), negative: Math.round(analysedCalls * 0.06), mixed: Math.round(analysedCalls * 0.04) };
  }),
  "GET /analytics/by-agent": [
    { agentId: "agent-front-desk", agentName: "Front desk", totalCalls: 318, connectedCalls: 302, bookingCalls: 141, connectRate: 95, avgDurationSeconds: 131, conversations: 39 },
    { agentId: "agent-after-hours", agentName: "After hours", totalCalls: 94, connectedCalls: 87, bookingCalls: 23, connectRate: 92.6, avgDurationSeconds: 117, conversations: 6 },
  ],
  "GET /analytics/after-hours": {
    totalCalls: 94,
    connectedCalls: 87,
    completedCalls: 80,
    behaviors: [
      { behavior: "answer", callCount: 61 },
      { behavior: "take_message", callCount: 26 },
      { behavior: "closed", callCount: 7 },
    ],
  },
  "GET /analytics/integration-events": [
    { provider: "google_calendar", attempted: 164, delivered: 161, failed: 1, retrying: 2 },
    { provider: "webhook", attempted: 352, delivered: 350, failed: 2, retrying: 0 },
  ],
  "GET /billing/usage": { plan: "growth", status: "active", monthlyMinutesLimit: 750, minutesUsedThisCycle: 512, remainingMinutes: 238, usagePercent: 68, limitReached: false, trial: false, planMinutes: 750, extraMinutes: 0, cycleStartsAt: iso(now - 18 * DAY), cycleEndsAt: iso(now + 12 * DAY), accessBlocked: false, blockedReason: null, messagesIncluded: 1000, messagesUsed: 312, messagesRemaining: 688, planMessages: 1000, extraMessages: 0, messagesBlocked: false, messagesBlockedReason: null },
  "GET /billing/account": {
    id: "billing-preview",
    status: "active",
    enforcementMode: "observe",
    billingCurrency: "USD",
    monthlySpendingLimit: 150,
    lowBalanceThreshold: 10,
    communicationBalances: { USD: 42.6 },
    paidResourcesAllowed: true,
    subscription: { provider: "whop", providerReference: "sub_preview", plan: "growth", interval: "monthly", status: "active", renewsAt: iso(now + 12 * DAY), manageUrl: null },
    pendingPlanChange: null,
    addOns: [{ addOn: "number", quantity: 1, status: "active", manageUrl: null }],
    costTotals: [
      { costBasis: "provider_confirmed", currency: "USD", amount: 38.4 },
      { costBasis: "rate_card", currency: "USD", amount: 6.15 },
    ],
    unpricedUsage: [],
    reconciliation: { pending: 2, retrying: 0, reconciled: 318, estimated: 14, unavailable: 0 },
    recentEntries: [
      { id: "le-1", direction: "debit", category: "voice_minutes", quantity: 142, unit: "minute", amount: 11.36, currency: "USD", costBasis: "provider_confirmed", externalReference: null, description: "Inbound voice minutes", createdAt: iso(now - DAY) },
      { id: "le-2", direction: "debit", category: "sms", quantity: 64, unit: "message", amount: 2.56, currency: "USD", costBasis: "rate_card", externalReference: null, description: "Booking confirmation SMS", createdAt: iso(now - 2 * DAY) },
      { id: "le-3", direction: "credit", category: "top_up", quantity: 1, unit: "credit", amount: 25, currency: "USD", costBasis: "credit", externalReference: null, description: "Communication balance top-up", createdAt: iso(now - 9 * DAY) },
    ],
  },
  "GET /integrations/catalog": [
    ["google_calendar", "Google Calendar", "Calendar", "Check free slots during the call and create the event when the caller books.", true, false],
    ["calendly", "Calendly", "Calendar", "Offer times from your Calendly event types.", true, false],
    ["whatsapp", "WhatsApp", "Messaging", "Answer WhatsApp messages and send booking confirmations.", true, true],
    ["telnyx_sms", "SMS", "Messaging", "Text callers their booking details and reminders.", false, true],
    ["hubspot", "HubSpot", "CRM", "Create or update the contact and log the call summary.", false, true],
    ["salesforce", "Salesforce", "CRM", "Look up the caller and log the call against the record.", true, true],
    ["google_sheets", "Google Sheets", "Data", "Look up customers and add a row after every call.", true, true],
    ["email", "Email", "Notifications", "Email the team a summary when a booking comes in.", false, true],
    ["slack", "Slack", "Notifications", "Post new bookings and missed calls to a channel.", false, true],
    ["mpesa", "M-Pesa", "Payments", "Request a deposit by STK push during the call.", true, false],
    ["custom_webhook", "Webhook", "Developer", "Send this agent's call results to your HTTPS endpoint, with the authentication you choose. For every event from all agents, use the workspace webhook in Settings.", false, true],
  ].map(([provider, name, category, description, duringCall, postCall]) => ({
    provider, name, category, description, duringCall, postCall, requiresConnection: !["telnyx_sms", "email"].includes(provider as string),
    configurationFields: provider === "custom_webhook" ? ["webhookUrl", "authType"] : [],
    credentialFields: provider === "custom_webhook" ? ["authToken", "apiKey", "hmacSecret"] : [],
    authorizationConfigured: true,
  })),
  "GET /integrations/connections": [
    { id: "conn-cal", provider: "google_calendar", displayName: "Clinic calendar", status: "connected", credentialConfigured: true, configuration: {}, externalAccountId: "reception@brightsmile.example", lastTestedAt: iso(now - 3 * DAY), lastError: null, createdAt: iso(now - 60 * DAY) },
    { id: "conn-wa", provider: "whatsapp", displayName: "WhatsApp Business", status: "connected", credentialConfigured: true, configuration: {}, externalAccountId: "+254 20 765 4321", lastTestedAt: iso(now - 8 * DAY), lastError: null, createdAt: iso(now - 40 * DAY) },
  ],
  "GET /integration-deliveries": [
    { id: "dl-1", callId: "call-1001", provider: "google_sheets", status: "delivered", attempts: 1, responseCode: 200, lastError: null, deliveredAt: iso(now - 12 * 60_000), createdAt: iso(now - 12 * 60_000), maxAttempts: 5, nextAttemptAt: null, updatedAt: iso(now - 12 * 60_000) },
    { id: "dl-2", callId: "call-1001", provider: "slack", status: "retrying", attempts: 2, responseCode: 503, lastError: "Provider returned HTTP 503", deliveredAt: null, createdAt: iso(now - 12 * 60_000), maxAttempts: 5, nextAttemptAt: iso(now + 4 * 60_000), updatedAt: iso(now - 12 * 60_000) },
    { id: "dl-3", callId: "call-1002", provider: "hubspot", status: "failed", attempts: 1, responseCode: 401, lastError: "Provider returned HTTP 401: Authentication credentials not found. Reconnect HubSpot.", deliveredAt: null, createdAt: iso(now - 3_600_000), maxAttempts: 5, nextAttemptAt: null, updatedAt: iso(now - 3_600_000) },
    { id: "dl-4", callId: "call-1002", provider: "email", status: "delivered", attempts: 1, responseCode: 202, lastError: null, deliveredAt: iso(now - 3_600_000), createdAt: iso(now - 3_600_000), maxAttempts: 5, nextAttemptAt: null, updatedAt: iso(now - 3_600_000) },
    { id: "dl-5", callId: "call-1003", provider: "custom_webhook", status: "delivered", attempts: 2, responseCode: 204, lastError: null, deliveredAt: iso(now - 5 * 3_600_000), createdAt: iso(now - 5 * 3_600_000), maxAttempts: 5, nextAttemptAt: null, updatedAt: iso(now - 5 * 3_600_000) },
    { id: "dl-7", callId: "call-1004", provider: "hubspot", status: "skipped", attempts: 1, responseCode: null, lastError: "Test call: not written to HubSpot", deliveredAt: null, createdAt: iso(now - 26 * 3_600_000), maxAttempts: 5, nextAttemptAt: null, updatedAt: iso(now - 26 * 3_600_000) },
    { id: "dl-6", callId: "call-1003", provider: "google_sheets", status: "delivered", attempts: 1, responseCode: 200, lastError: null, deliveredAt: iso(now - 5 * 3_600_000), createdAt: iso(now - 5 * 3_600_000), maxAttempts: 5, nextAttemptAt: null, updatedAt: iso(now - 5 * 3_600_000) },
  ],
  "GET /voices": {
    enabledProviders: ["telnyx"],
    voices: [
      ["nia", "Nia", "Warm, clear and unhurried. Good for clinics.", ["en", "sw"], { accent: "kenyan", gender: "female", age: "young adult" }],
      ["baraka", "Baraka", "Calm and reassuring with a steady pace.", ["en", "sw"], { accent: "kenyan", gender: "male", age: "middle aged" }],
      ["amara", "Amara", "Bright and friendly front-desk voice.", ["en"], { accent: "nigerian", gender: "female", age: "young adult" }],
      ["claire", "Claire", "Polished and precise.", ["fr", "en"], { accent: "parisian", gender: "female", age: "middle aged" }],
      ["james", "James", "Relaxed conversational tone.", ["en"], { accent: "british", gender: "male", age: "young adult" }],
    ].map(([id, name, description, languages, traits]) => ({
      provider: "telnyx", id, name, description, category: "conversational", previewUrl: null, languages, traits, owned: false,
    })),
  },
  "GET /billing/checkout/status": { provider: "whop", environment: "sandbox", configured: true, addOnsConfigured: true },
  "GET /tenant/workspace-profile": { businessName: "Bright Smile Dental", ownerEmail: "owner@brightsmile.example", countryCode: "KE", timezone: "Africa/Nairobi", defaultBookingDurationMinutes: 30 },
  "GET /tenant/call-defaults": { saveTranscript: true, recordCalls: false, bargeInSensitivity: 0.6 },
  "GET /tenant/notification-preferences": {
    consoleBookingNotificationsEnabled: true, emailBookingNotificationsEnabled: true,
    consoleMissedCallAlertsEnabled: true, emailMissedCallAlertsEnabled: true,
    consoleTransferAlertsEnabled: true, emailTransferAlertsEnabled: true,
    consoleAfterHoursAlertsEnabled: true, alertEmail: "owner@brightsmile.example",
  },
  "GET /tenant/privacy-retention": { conversationRetentionDays: 90, recordingRetentionDays: 30, recordingEnabledForAnyAgent: false, policyVersion: "2026-09" },
  "GET /tenant/webhook": { webhookUrl: null, secretConfigured: false },
  "GET /notifications": {
    unreadCount: 6,
    notifications: [
      { id: "n-missed", type: "call.missed", title: "Missed call from +254 712 345 678", message: "Front desk couldn't answer in time, so nobody answered. Call them back.", href: "/calls?call=call-1001", resourceType: "call", resourceId: "call-1001", payload: { callId: "call-1001", agentName: "Front desk", callerNumber: "+254 712 345 678", reason: "not_handled" }, createdAt: iso(now - 6 * 60_000), readAt: null },
      { id: "n-transfer", type: "call.transfer_failed", title: "Transfer didn't connect", message: "+254 733 210 987 asked Front desk for a person, but nobody answered. Call them back.", href: "/calls?call=call-1002", resourceType: "call", resourceId: "call-1002", payload: { callId: "call-1002", agentName: "Front desk", reason: "no_answer" }, createdAt: iso(now - 22 * 60_000), readAt: null },
      { id: "n-night", type: "call.after_hours", title: "After-hours call from +254 701 555 010", message: "Front desk took a message. Open the call to read it.", href: "/calls?call=call-1003", resourceType: "call", resourceId: "call-1003", payload: { callId: "call-1003", agentName: "Front desk", reason: "take_message" }, createdAt: iso(now - 9 * 3_600_000), readAt: iso(now - 8 * 3_600_000) },
      { id: "n-int", type: "integration.delivery_failed", title: "Couldn't send to HubSpot", message: "A call's results couldn't be sent to HubSpot (Provider returned HTTP 401: Authentication credentials not found). Fix the cause, then use Send again under After-call deliveries.", href: "/dashboard/integrations", resourceType: "integration", resourceId: "alert-int-1", payload: { provider: "hubspot", providerName: "HubSpot", callId: "call-1002" }, createdAt: iso(now - 58 * 60_000), readAt: null },
      { id: "n-cap", type: "billing.spending_cap_warning", title: "80% of your monthly spending limit used", message: "USD 40.20 of USD 50.00 spent this month. New calls and messages stop when the limit is reached; it resets on 1 Jan 2027.", href: "/billing", resourceType: "billing", resourceId: "cap-alert-1", payload: { thresholdPercent: 80, spent: "40.20", cap: "50.00", currency: "USD" }, createdAt: iso(now - 30 * 60_000), readAt: null },
      { id: "n0", type: "billing.minutes_warning", title: "80% of your call minutes used", message: "600 of 750 minutes used. New AI calls pause when they run out; minutes renew on 5 Dec 2026.", href: "/billing", resourceType: "billing", resourceId: "alert-1", payload: { thresholdPercent: 80 }, createdAt: iso(now - 15 * 60_000), readAt: null },
      { id: "n1", type: "booking.confirmed", title: "New booking", message: "Amani Kariuki booked a dental cleaning for Thursday 9:00.", href: "/bookings", resourceType: "booking", resourceId: "booking-6", payload: {}, createdAt: iso(now - 40 * 60_000), readAt: null },
      { id: "n2", type: "booking.calendar_sync_failed", title: "Booking saved, calendar sync failed", message: "Wanjiru Kamau was saved in Sauti, but the external calendar needs attention.", href: "/bookings", resourceType: "booking", resourceId: "booking-10", payload: {}, createdAt: iso(now - 3 * 3_600_000), readAt: null },
      { id: "n3", type: "booking.confirmed", title: "New booking", message: "Claire Dubois booked a whitening consultation.", href: "/bookings", resourceType: "booking", resourceId: "booking-7", payload: {}, createdAt: iso(now - DAY), readAt: iso(now - 20 * 3_600_000) },
    ],
  },
};

// The Analytics page reads everything in one request.
routes["GET /analytics/overview"] = {
  from: iso(now - 29 * DAY),
  to: iso(now),
  summary: routes["GET /analytics/summary"],
  outcomesByDay: routes["GET /analytics/outcomes-by-day"],
  connectRateByDay: routes["GET /analytics/connect-rate-by-day"],
  funnel: routes["GET /analytics/funnel"],
  languages: routes["GET /analytics/by-language"],
  channels: routes["GET /analytics/by-channel"],
  topIntents: routes["GET /analytics/top-intents"],
  sentimentByDay: routes["GET /analytics/sentiment-by-day"],
  agents: routes["GET /analytics/by-agent"],
  afterHours: routes["GET /analytics/after-hours"],
  integrationEvents: routes["GET /analytics/integration-events"],
  trends: routes["GET /analytics/trends"],
};

const previewDrafts = new Map<string, unknown>();
const previewVersionLists = new Map<string, AgentVersion[]>();
const versionParts = ["integrations", "tools", "documents"];

function previewVersions(agentId: string) {
  if (!previewVersionLists.has(agentId)) {
    previewVersionLists.set(agentId, [
      { version: 4, kind: "edit", note: "Changed Opening hours; Turned off tool send_sms", publishedBy: "owner@brightsmile.example", publishedAt: iso(now - 3_600_000), current: true, parts: versionParts },
      { version: 3, kind: "publish", note: "Added whitening prices", publishedBy: "owner@brightsmile.example", publishedAt: iso(now - 2 * 86_400_000), current: false, parts: versionParts },
      { version: 2, kind: "edit", note: "Added document price-list.pdf", publishedBy: "admin@brightsmile.example", publishedAt: iso(now - 9 * 86_400_000), current: false, parts: versionParts },
      { version: 1, kind: "publish", note: "Created", publishedBy: "owner@brightsmile.example", publishedAt: iso(now - 30 * 86_400_000), current: false, parts: [] },
    ]);
  }
  return previewVersionLists.get(agentId)!;
}

function publishPreviewVersion(agentId: string, note: string | null) {
  const list = previewVersions(agentId);
  list.forEach((item) => { item.current = false; });
  list.unshift({ version: list.length + 1, kind: "publish", note, publishedBy: "owner@brightsmile.example", publishedAt: new Date().toISOString(), current: true, parts: versionParts });
  previewDrafts.delete(agentId);
}

/** Sample of the backend template catalog, in the same shape the API returns. */
const agentTemplates = [
  ["tpl-dental", "Dental front desk", "Healthcare", "Appointments", "smile", true,
    "Books check-ups and cleanings, answers questions about services and prices.",
    ["business_name", "Business name", true], ["services", "Services and prices", true]],
  ["tpl-salon", "Salon booking", "Beauty", "Appointments", "scissors", true,
    "Takes bookings, quotes prices from your menu and confirms by SMS.",
    ["business_name", "Business name", true], ["services", "Services and prices", true]],
  ["tpl-support", "Customer support", "Support", "Support", "helpdesk", false,
    "Answers common questions and hands over to a person when needed.",
    ["business_name", "Business name", true], ["faq", "Frequently asked questions", false]],
  ["tpl-leads", "Lead qualification", "Sales", "Sales", "building", false,
    "Qualifies new enquiries and books a call with your team.",
    ["business_name", "Business name", true], ["lead_fields", "Lead questions", false]],
].map(([id, name, category, group, icon, bookingEnabled, description, ...variables]) => ({
  id, tenantId: null, scope: "system", editable: false, name, description, category,
  greetingMessage: "Open naturally in the caller's language. Introduce yourself as {{agent_name}} once.",
  systemPrompt: `You are {{agent_name}}, the ${String(name).toLowerCase()} assistant for {{business_name}}.`,
  defaultLanguage: "en", supportedLanguages: ["en", "sw"],
  configurationJson: JSON.stringify({
    group, icon, bookingEnabled,
    variables: (variables as Array<[string, string, boolean]>).map(([key, label, required]) => ({ key, label, description: "", required })),
  }),
  version: 1, published: true, createdAt: iso(now - 30 * 86_400_000), updatedAt: iso(now - 30 * 86_400_000),
}));

const businessProfile = {
  workspaceName: "Bright Smile Dental",
  displayName: "Bright Smile Dental",
  description: "Family dental clinic in Kilimani offering check-ups, cleaning and whitening.",
  address: "Ngong Road, Kilimani, Nairobi",
  phone: "+254712345678",
  email: "hello@brightsmile.example",
  website: "brightsmile.example",
  cancellationPolicy: "Please give at least 24 hours’ notice to cancel or move an appointment.",
  services: [
    { name: "Check-up and cleaning", priceAmount: 3500, currency: "KES", durationMinutes: 45, description: null },
    { name: "Whitening", priceAmount: 12000, currency: "KES", durationMinutes: 60, description: null },
    { name: "Consultation", priceAmount: null, currency: null, durationMinutes: 15, description: "Free for new patients" },
  ],
  faqs: [{ question: "Is there parking?", answer: "Yes, free parking behind the building." }],
  facts: {
    business_name: "Bright Smile Dental",
    business_address: "Ngong Road, Kilimani, Nairobi",
    business_phone: "+254712345678",
    business_website: "brightsmile.example",
    services: "Check-up and cleaning — KES 3,500 — 45 min\nWhitening — KES 12,000 — 60 min",
    cancellation_policy: "Please give at least 24 hours’ notice to cancel or move an appointment.",
  },
  updatedAt: iso(now - 86_400_000),
};

// Same rule as CallOutcomes on the server: missed means nobody spoke with the caller.
const MISSED = new Set(["failed", "busy", "no_answer", "canceled", "unanswered"]);
const isAnswered = (outcome: string) => Boolean(outcome) && outcome !== "active" && !MISSED.has(outcome);

function bookingSummary(callId: string) {
  const booking = bookings.find((item) => item.callId === callId);
  return booking
    ? { id: booking.id, bookingReference: booking.bookingReference, serviceType: booking.serviceType, appointmentAt: booking.appointmentAt, status: booking.status, callerName: booking.callerName }
    : null;
}

/** The server's call search, over the sample calls. */
function searchSampleCalls(params: URLSearchParams) {
  const text = (params.get("q") ?? "").trim().toLowerCase();
  const from = params.get("from") ? new Date(params.get("from") as string).getTime() : -Infinity;
  const to = params.get("to") ? new Date(params.get("to") as string).getTime() : Infinity;
  const type = params.get("type") ?? "all";
  const status = params.get("status") ?? "all";
  const agentId = params.get("agentId");
  const page = Number(params.get("page") ?? 0);
  const size = Number(params.get("size") ?? 25);
  const matches = calls.filter((call) => {
    const started = new Date(call.startedAt).getTime();
    if (started < from || started >= to) return false;
    if (type === "phone" && call.direction === "test") return false;
    if (type === "test" && call.direction !== "test") return false;
    if (status === "answered" && !isAnswered(call.outcome)) return false;
    if (status === "missed" && !MISSED.has(call.outcome)) return false;
    if (status === "active" && call.outcome !== "active") return false;
    if (agentId && call.agentId !== agentId) return false;
    if (!text) return true;
    const booking = bookingSummary(call.id);
    return [call.callerNumber, call.intent ?? "", call.callSummary ?? "", booking?.callerName ?? "", booking?.serviceType ?? ""]
      .some((value) => value.toLowerCase().includes(text) || value.toLowerCase().includes(text.replaceAll(" ", "_")));
  });
  const durations = matches.map((call) => call.durationSeconds);
  return {
    items: matches.slice(page * size, page * size + size).map((call) => ({
      ...call,
      booking: bookingSummary(call.id),
      matchedText: text && call.callSummary?.toLowerCase().includes(text) ? call.callSummary : null,
    })),
    total: matches.length,
    page,
    size,
    answered: matches.filter((call) => isAnswered(call.outcome)).length,
    averageDurationSeconds: durations.length ? Math.round(durations.reduce((sum, value) => sum + value, 0) / durations.length) : 0,
    bookings: matches.filter((call) => {
      const booking = bookingSummary(call.id);
      return booking !== null && booking.status !== "cancelled";
    }).length,
  };
}

function withoutQuery(path: string) {
  return path.split("?")[0];
}


/* ---------- Platform admin (admin.sauti.uk) sample data ---------- */

function adminPolicy(status: string, monthlyBudget: number, spentThisMonth: number, otherCurrencySpend: Record<string, number> = {}) {
  return {
    status, currency: "USD", monthlyBudget, phoneNumbersApproved: status === "approved", liveCallingApproved: status === "approved",
    smsApproved: status === "approved", whatsappApproved: false, approvedBy: status === "approved" ? "ops@sauti.uk" : null,
    approvedAt: status === "approved" ? iso(now - 86_400_000 * 12) : null, notes: null,
    spentThisMonth, otherCurrencySpend, capReached: monthlyBudget > 0 && spentThisMonth >= monthlyBudget,
  };
}

function adminWorkspace(id: string, businessName: string, email: string, countryCode: string, calls: number, policy: ReturnType<typeof adminPolicy>) {
  return {
    id, businessName, email, countryCode, plan: "growth", status: "active", minutesUsed: 212, minutesLimit: 750, extraMinutes: 0,
    messagesUsed: 40, messagesLimit: 300, extraMessages: 0, trial: false, agents: 2, calls, bookings: Math.round(calls / 4),
    customers: Math.round(calls * 0.7), pilotPolicy: policy, createdAt: iso(now - 86_400_000 * 40),
  };
}

const adminWorkspaces = [
  adminWorkspace("ws-bright", "Bright Smile Dental", "owner@brightsmile.example", "KE", 214, adminPolicy("approved", 50, 50.4)),
  adminWorkspace("ws-coast", "Coast Physio", "hello@coastphysio.example", "KE", 96, adminPolicy("approved", 40, 33.1)),
  adminWorkspace("ws-lagos", "Lagos Legal Partners", "desk@lagoslegal.example", "NG", 41, adminPolicy("approved", 100, 12.75, { EUR: 3.2 })),
  adminWorkspace("ws-accra", "Accra Eye Centre", "front@accraeye.example", "GH", 18, { ...adminPolicy("approved", 30, 0), currency: "GBP" }),
  adminWorkspace("ws-kampala", "Kampala Kids Clinic", "admin@kkclinic.example", "UG", 0, adminPolicy("pending", 0, 0)),
];

const adminRoutes: Record<string, unknown> = {
  "GET /admin/overview": {
    workspaces: 4, calls: 351, bookings: 88, customers: 246, newDemoRequests: 3, invitedDemoRequests: 2, activatedPilots: 4,
    pendingApprovals: 1,
    spendWatch: [adminWorkspaces[0], adminWorkspaces[1], adminWorkspaces[2]].map((item) => ({
      tenantId: item.id, businessName: item.businessName, currency: item.pilotPolicy.currency, monthlyBudget: item.pilotPolicy.monthlyBudget,
      spentThisMonth: item.pilotPolicy.spentThisMonth, percentUsed: Math.floor((item.pilotPolicy.spentThisMonth / item.pilotPolicy.monthlyBudget) * 100),
      capReached: item.pilotPolicy.capReached, otherCurrencySpend: item.pilotPolicy.otherCurrencySpend,
    })),
  },
  "GET /admin/workspaces": { workspaces: adminWorkspaces, total: adminWorkspaces.length, page: 0, pageSize: 25 },
};

const adminAudit = [
  ["pilot.provisioning_policy.updated", "workspace", "ws-bright", "Bright Smile Dental", "Monthly cap USD 30.00 → USD 50.00", 2],
  ["workspace.extra_allowance.updated", "workspace", "ws-coast", "Coast Physio", "Extra minutes 0 → 120: pilot extended for a clinic open day", 20],
  ["pilot.provisioning_policy.updated", "workspace", "ws-bright", "Bright Smile Dental", "Status pending → approved; Monthly cap USD 0.00 → USD 30.00; Phone numbers allowed; Live calling allowed; SMS allowed", 26],
  ["demo.invitation.issued", "demo_request", "dr-1", "Kampala Kids Clinic", "Pilot invitation issued", 30],
  ["reliability.drill.started", "reliability_drill", "drill-7", null, "Monthly failover drill started", 50],
].map(([action, resourceType, resourceId, resourceLabel, summary, hoursAgo], index) => ({
  id: `audit-${index}`, actorEmail: "ops@sauti.uk", action, resourceType, resourceId, resourceLabel, summary, createdAt: iso(now - Number(hoursAgo) * 3_600_000),
}));

const auditAreas: Record<string, string> = {
  invitations: "demo.", approvals: "pilot.provisioning_policy.", readiness: "pilot.readiness", allowances: "workspace.", reliability: "reliability.", launch: "platform.launch",
};

function adminPreview(clean: string, verb: string, query: URLSearchParams) {
  const exact = adminRoutes[`${verb} ${clean}`];
  if (exact !== undefined) return structuredClone(exact);
  if (clean === "/admin/audit" && verb === "GET") {
    const workspace = query.get("workspaceId");
    const prefix = auditAreas[query.get("area") ?? ""];
    const events = adminAudit.filter((event) => (!workspace || event.resourceId === workspace) && (!prefix || String(event.action).startsWith(prefix)));
    return { events, total: events.length, page: 0, pageSize: 50 };
  }
  const readiness = clean.match(/^\/admin\/workspaces\/([^/]+)\/readiness$/);
  if (readiness && verb === "GET") {
    return { checks: [{ key: "number", label: "Phone number connected", status: "ready", required: true, detail: "One number on the front-desk agent" }],
      completedChecks: 1, blockingChecks: 0, launchApproved: false, readyForLaunch: false, supportContactName: null, supportContactEmail: null,
      supportContactPhone: null, launchNotes: null, approvedBy: null, approvedAt: null };
  }
  const workspace = clean.match(/^\/admin\/workspaces\/([^/]+)$/);
  if (workspace && verb === "GET") return structuredClone(adminWorkspaces.find((item) => item.id === workspace[1]) ?? null);
  return undefined;
}

/** Resolve a console API call against the sample data. */
export function previewResponse(path: string, method = "GET", body?: BodyInit | null): unknown {
  const clean = withoutQuery(path);
  const verb = method.toUpperCase();
  if (clean.startsWith("/admin/")) {
    const answer = adminPreview(clean, verb, new URLSearchParams(path.split("?")[1] ?? ""));
    if (answer !== undefined) return answer;
  }
  if (clean === "/integration-deliveries" && verb === "GET") {
    const callId = new URLSearchParams(path.split("?")[1] ?? "").get("callId");
    const all = structuredClone(routes["GET /integration-deliveries"]) as Array<{ callId: string }>;
    return callId ? all.filter((item) => item.callId === callId).reverse() : all;
  }
  const exact = routes[`${verb} ${clean}`];
  if (exact !== undefined) return structuredClone(exact);

  if (clean === "/whatsapp/conversations" && verb === "GET") return whatsappPage(new URLSearchParams(path.split("?")[1] ?? ""));
  if (clean === "/whatsapp/conversations/changes" && verb === "GET") return { items: [], next: new Date(Date.now() - 30_000).toISOString() };

  if (clean === "/calls/search" && verb === "GET") return searchSampleCalls(new URLSearchParams(path.split("?")[1] ?? ""));

  const actionsFor = clean.match(/^\/calls\/([^/]+)\/actions$/);
  if (actionsFor && verb === "GET") {
    const sample = calls.find((item) => item.id === actionsFor[1]);
    if (!sample || sample.outcome !== "booking") return [];
    const at = (offset: number) => iso(new Date(sample.startedAt).getTime() + offset * 1000);
    return [
      { toolName: "book_slot", effect: "data_write", status: "awaiting_confirmation", summary: "Read the details back for the caller to confirm", at: at(48) },
      { toolName: "book_slot", effect: "data_write", status: "performed", summary: "Booked SAT-7Q2K9M4XW1PZ for 24 Nov 2026, 10:30", at: at(61) },
      { toolName: "send_confirmation_sms", effect: "external_communication", status: "performed", summary: "Sent an SMS", at: at(70) },
    ];
  }

  const call = clean.match(/^\/calls\/([^/]+)(\/turns)?$/);
  if (call && verb === "GET") {
    if (call[2]) return turns;
    const found = calls.find((item) => item.id === call[1]);
    return found ? { ...found, booking: bookingSummary(found.id) } : null;
  }

  const readiness = clean.match(/^\/agents\/([^/]+)\/readiness$/);
  if (readiness && verb === "GET") return (routes["GET /agents/readiness"] as Array<{ agentId: string }>).find((item) => item.agentId === readiness[1]) ?? null;

  const retryDelivery = clean.match(/^\/integration-deliveries\/([^/]+)\/retry$/);
  if (retryDelivery && verb === "POST") {
    const found = (routes["GET /integration-deliveries"] as Array<Record<string, unknown>>).find((item) => item.id === retryDelivery[1]);
    return found ? { ...found, status: "pending", attempts: 0, responseCode: null, lastError: null, nextAttemptAt: iso(Date.now()) } : null;
  }

  if (/^\/agents\/[^/]+\/integrations$/.test(clean) && verb === "GET") {
    const binding = (provider: string, name: string, connectionStatus: string, connectionId: string | null) => ({
      provider, name, enabled: true, connectionId, connectionStatus, configuration: {},
      lastDelivery: { id: `d-${provider}`, callId: "call-1003", provider, status: "delivered", attempts: 1, responseCode: 200, lastError: null, deliveredAt: iso(now - 3_600_000), createdAt: iso(now - 3_600_000) },
    });
    return [
      binding("google_calendar", "Google Calendar", "connected", "conn-cal"),
      binding("whatsapp", "WhatsApp", "connected", "conn-wa"),
      binding("telnyx_sms", "SMS", "built_in", null),
    ];
  }

  if (/^\/agents\/[^/]+\/variables$/.test(clean) && verb === "GET") {
    return ([
      ["business_name", "Business name", "Customer-facing legal or trading name", "Bright Smile Dental", true],
      ["business_description", "Business description", "Short description or tagline", "", true],
      ["business_address", "Business address", "Primary address or location list", "Ngong Road, Kilimani, Nairobi", true],
      ["business_hours", "Business hours", "Weekly hours plus holiday exceptions", "Mon 08:00-18:00; Wed 08:00-18:00; Fri 08:00-18:00", true],
      ["business_phone", "Business phone", "Number callers may use for callbacks", "", true],
      ["business_website", "Business website", "Public website", "", false],
      ["supported_languages", "Supported languages", "Languages the business wants this agent to support", "English, Swahili", true],
      ["fallback_language", "Fallback language", "Language to use when caller language is uncertain", "", true],
      ["after_hours_behavior", "After-hours behavior", "Voicemail, callback capture, or emergency line", "take_message", true],
      ["tone", "Tone", "Formal, casual, warm, efficient, or another style", "Warm and efficient", false],
      ["transfer_number", "Transfer number", "Human destination number or extension", "", false],
      ["escalation_triggers", "Escalation triggers", "Human request, anger, risk, or out-of-scope conditions", "", false],
      ["appointment_lead_time", "Appointment lead time", "Minimum time before a new booking", "", false],
      ["appointment_buffer", "Appointment buffer", "Gap required between appointments", "", false],
      ["cancellation_policy", "Cancellation policy", "Policy text the agent may explain", "", false],
      ["confirmation_channels", "Customer confirmations", "SMS, email, both, or none", "", false],
      ["services", "Services", "Approved dental services", "Check-up and cleaning – KES 3,500, Whitening – KES 12,000", true],
      ["dentists", "Dentists", "Dentists and specialties", "", false],
      ["dental_urgency_policy", "Dental urgency policy", "Urgent-call routing", "", false],
      ["faq", "Frequently asked questions", "Approved question and answer pairs", "Parking: available behind the building", false],
      ["prohibited_statements", "Prohibited statements", "Claims or advice the agent must never provide", "", false],
    ] as const).map(([key, label, description, value, required]) => ({ key, label, description, value, required, filled: Boolean(value) }));
  }
  if (/^\/agents\/[^/]+\/knowledge-documents$/.test(clean) && verb === "GET") return [];

  if (/^\/agents\/[^/]+\/available-numbers$/.test(clean) && verb === "GET") {
    const country = new URLSearchParams(path.split("?")[1] ?? "").get("countryCode") ?? "KE";
    if (country !== "KE") return [];
    return [
      ["+254 20 765 4401", "local", "Nairobi", "Nairobi County", "8"],
      ["+254 20 765 4418", "local", "Nairobi", "Nairobi County", "8"],
      ["+254 41 222 1093", "local", "Mombasa", "Mombasa County", "8"],
      ["+254 800 720 115", "toll_free", "", "", "22"],
    ].map(([phoneNumber, type, locality, region, monthlyCost]) => ({ phoneNumber, type, locality, region, upfrontCost: "0", monthlyCost, currency: "USD" }));
  }

  if (clean === "/agent-templates" && verb === "GET") return structuredClone(agentTemplates);

  // Drafts and versions behave like the API: a draft never changes the agent; publishing adds a version.
  const draftRoute = clean.match(/^\/agents\/([^/]+)\/draft$/);
  if (draftRoute) {
    if (verb === "GET") return previewDrafts.get(draftRoute[1]) ?? undefined;
    if (verb === "DELETE") { previewDrafts.delete(draftRoute[1]); return undefined; }
    const setup = typeof body === "string" ? JSON.parse(body) : {};
    const saved = { setup, savedBy: "owner@brightsmile.example", savedAt: new Date().toISOString() };
    previewDrafts.set(draftRoute[1], saved);
    return structuredClone(saved);
  }
  const versionsRoute = clean.match(/^\/agents\/([^/]+)\/versions$/);
  if (versionsRoute && verb === "GET") return structuredClone(previewVersions(versionsRoute[1]));
  const restoreRoute = clean.match(/^\/agents\/([^/]+)\/versions\/(\d+)\/restore$/);
  if (restoreRoute && verb === "POST") {
    publishPreviewVersion(restoreRoute[1], `Restored version ${restoreRoute[2]}`);
    return structuredClone(agents.find((item) => item.id === restoreRoute[1]) ?? agents[0]);
  }

  if (clean === "/business-profile") {
    if (verb === "PUT" && typeof body === "string") {
      Object.assign(businessProfile, JSON.parse(body), { updatedAt: new Date().toISOString() });
    }
    return structuredClone(businessProfile);
  }

  if (/^\/agents\/[^/]+\/instructions-preview$/.test(clean) && verb === "GET") {
    return {
      language: "en",
      greeting: "Hello, this is Amani from Bright Smile Dental. How can I help?",
      instructions: [
        "You are Amani, the front desk for Bright Smile Dental.",
        "",
        "## Business Information",
        "- Address: Ngong Road, Kilimani, Nairobi",
        "- Services: Check-up and cleaning – KES 3,500, Whitening – KES 12,000",
        "",
        "LIVE CALL CONTEXT",
        "- Supported caller languages: en, sw.",
        "- Published operating hours: Mon 08:00-18:00; Wed 08:00-18:00; Fri 08:00-18:00",
        "- Available tools: check_availability, book_slot, update_conversation_state, search_knowledge.",
      ].join("\n"),
      tools: ["check_availability", "book_slot", "update_conversation_state", "search_knowledge"],
      toolRules: [
        { name: "check_availability", effect: "read_only", confirmation: "none" },
        { name: "book_slot", effect: "data_write", confirmation: "verified_review" },
        { name: "transfer_to_human", effect: "transfer", confirmation: "explicit" },
        { name: "send_confirmation_sms", effect: "external_communication", confirmation: "explicit" },
        { name: "update_conversation_state", effect: "read_only", confirmation: "none" },
        { name: "search_knowledge", effect: "read_only", confirmation: "none" },
      ],
      warnings: [
        { kind: "missing_required", key: "business_phone", label: "Business phone", message: "Business phone is required before this agent can go live." },
        { kind: "empty_optional", key: "business_website", label: "Business website", message: "Business website is empty, so the sentence using it is left out." },
      ],
    };
  }

  // Saving a whole agent: like the real API, the stored agent with the submitted settings applied.
  const setup = clean.match(/^\/agents\/(?:([^/]+)\/)?setup$/);
  if (setup && (verb === "POST" || verb === "PUT")) {
    const request = typeof body === "string" ? (JSON.parse(body) as { agent?: Record<string, unknown> }) : {};
    const found = setup[1] ? agents.find((item) => item.id === setup[1]) : agents[0];
    if (!found) throw new ApiError("We couldn’t find that. It may have been moved or deleted.", 404);
    if (setup[1]) publishPreviewVersion(setup[1], null);
    if (setup[1]) Object.assign(found, request.agent ?? {});
    return structuredClone(setup[1] ? found : { ...found, ...request.agent });
  }

  const agent = clean.match(/^\/agents\/([^/]+)$/);
  if (agent && verb === "GET") {
    const found = agents.find((item) => item.id === agent[1]);
    if (!found) throw new ApiError("We couldn’t find that. It may have been moved or deleted.", 404);
    return found;
  }
  if (agent && verb === "PUT") {
    // Like the real API: the stored agent with the submitted changes applied.
    const found = agents.find((item) => item.id === agent[1]);
    if (!found) throw new ApiError("We couldn’t find that. It may have been moved or deleted.", 404);
    const changes = typeof body === "string" ? (JSON.parse(body) as Record<string, unknown>) : {};
    Object.assign(found, changes);
    return structuredClone(found);
  }

  const whatsapp = clean.match(/^\/whatsapp\/conversations\/([^/]+)\/(messages\/page|messages|read|assignment|close|reopen|templates)$/);
  if (whatsapp) {
    const conversation = whatsappConversations.find((item) => item.id === whatsapp[1]) ?? whatsappConversations[0];
    const sentAt = new Date().toISOString();
    const staffMessage = (type: string, text: string, templateName: string | null) => ({
      id: `wa-msg-${Date.now()}`, providerMessageId: null, direction: "outbound", type, body: text, mediaId: null, mediaMimeType: null,
      status: "sent", failureReason: null, createdAt: sentAt, updatedAt: sentAt, author: "staff", sentBy: "owner@brightsmile.example", templateName,
    });
    const changed = (changes: Record<string, unknown>) => {
      Object.assign(conversation, changes, { updatedAt: sentAt });
      return structuredClone(conversation);
    };
    if (whatsapp[2] === "messages" && verb === "GET") return path.includes("since=") ? [] : whatsappThread(whatsapp[1]);
    if (whatsapp[2] === "messages/page") return whatsappThreadPage(whatsapp[1], new URLSearchParams(path.split("?")[1] ?? ""));
    if (whatsapp[2] === "templates" && verb === "GET") return structuredClone(whatsappTemplates);
    if (whatsapp[2] === "messages" || whatsapp[2] === "templates") {
      const request = typeof body === "string" ? (JSON.parse(body) as { text?: string; name?: string; values?: Record<string, string> }) : {};
      if (whatsapp[2] === "messages") return staffMessage("text", request.text ?? "", null);
      const template = whatsappTemplates.find((item) => item.name === request.name) ?? whatsappTemplates[0];
      const text = [template.headerText, template.fields.reduce((result, field) =>
        result.split(field.placeholder).join(request.values?.[field.key] ?? field.placeholder), template.bodyText)].filter(Boolean).join("\n\n");
      changed({ lastMessagePreview: text, lastMessageAt: sentAt, needsAttention: false, attentionReason: null });
      return staffMessage("template", text, template.name);
    }
    if (whatsapp[2] === "read") return changed({ unreadCount: 0 });
    if (whatsapp[2] === "close") return changed({ status: "closed", closedReason: "team", unreadCount: 0, needsAttention: false, attentionReason: null });
    if (whatsapp[2] === "reopen") return changed({ status: "open", closedReason: null });
    const mode = typeof body === "string" ? (JSON.parse(body) as { mode?: string }).mode : undefined;
    return changed({ mode: mode ?? conversation.mode });
  }

  // Writes: echo the submitted JSON so optimistic UIs keep working.
  if (verb !== "GET") {
    if (typeof body === "string") {
      try {
        return JSON.parse(body);
      } catch {
        return {};
      }
    }
    return {};
  }
  return [];
}


/** A long sample thread for Amani (wa-1), so paging can be seen; other threads fit on one page. */
function whatsappThreadPage(conversationId: string, params: URLSearchParams) {
  const recent = whatsappThread(conversationId);
  const older = conversationId !== "wa-1" ? [] : Array.from({ length: 60 }, (_, index) => {
    const minutes = 3 * DAY / 60_000 - index * 30;
    const inbound = index % 2 === 0;
    const at = new Date(Date.now() - minutes * 60_000).toISOString();
    return { id: `wa-1-old-${index}`, providerMessageId: null, direction: inbound ? "inbound" : "outbound", type: "text",
      body: inbound ? `Earlier question ${index / 2 + 1}` : `Earlier answer ${(index - 1) / 2 + 1}`, mediaId: null, mediaMimeType: null,
      status: inbound ? "received" : "read", failureReason: null, createdAt: at, updatedAt: at,
      author: inbound ? "customer" : "ai", sentBy: null, templateName: null };
  });
  const all = [...older, ...recent];
  const end = params.get("before") ? Number(params.get("before")) : all.length;
  const limit = Number(params.get("limit") ?? 50);
  const start = Math.max(0, end - limit);
  return { items: all.slice(start, end), earlierCursor: start > 0 ? String(start) : null };
}

function whatsappThread(conversationId: string) {
  const message = (offsetMinutes: number, direction: "inbound" | "outbound", text: string) => ({
    id: `${conversationId}-${offsetMinutes}`, providerMessageId: null, direction, type: "text", body: text,
    mediaId: null, mediaMimeType: null, status: direction === "outbound" ? "read" : "received", failureReason: null,
    createdAt: new Date(Date.now() - offsetMinutes * 60_000).toISOString(),
    updatedAt: new Date(Date.now() - offsetMinutes * 60_000).toISOString(),
    author: direction === "outbound" ? (conversationId === "wa-2" && offsetMinutes < 10 ? "staff" : "ai") : "customer",
    sentBy: direction === "outbound" && conversationId === "wa-2" && offsetMinutes < 10 ? "Achieng Otieno" : null,
    templateName: null,
  });
  return [
    message(42, "inbound", "Hi, I have a cleaning booked for Thursday at 9."),
    message(41, "outbound", "Hello! Yes, I can see your cleaning on Thursday at 9:00 with Dr. Achieng. How can I help?"),
    message(9, "inbound", "Something came up at work."),
    message(6, "inbound", "Can I move my cleaning to Friday?"),
    message(5, "outbound", "Of course. Friday has 10:30 or 14:00 free. Which would you prefer?"),
  ];
}
