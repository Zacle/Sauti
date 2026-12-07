"use client";

/**
 * Public product walkthrough: a miniature of the real console, built from the
 * same shared components (Agent Studio kit, Switch, RadioCard, Badge, Button,
 * the voice orb), rendered in the console's light theme via `.console-preview`.
 * Everything is local sample data: no calls, credentials or account writes.
 */

import { useEffect, useRef, useState, type ReactNode } from "react";
import { AnimatePresence, motion, useInView, useReducedMotion } from "motion/react";
import {
  ArrowLeft, ArrowRight, BarChart3, BookOpen, Bot, CalendarDays, Check, ChevronDown, FileText, Globe2,
  Headphones, Home, Languages, MessageSquare, Moon, MousePointer2, Pause, Phone, PhoneForwarded, Play,
  Plug, RotateCcw, UserRound,
} from "lucide-react";
import { Button } from "@/components/ui/button";
import { Badge, Checkbox, RadioCard, RadioGroup } from "@/components/ui/primitives";
import { cn } from "@/lib/utils";
import { AiVoiceAnimation } from "@/features/agents/AgentCreator/AiVoiceAnimation";
import { Chip, ChipGroup, Field, RowList, SwitchRow } from "@/features/agents/AgentCreator/studio-kit";
import { IntegrationLogo } from "@/features/integrations/presentation/IntegrationLogo";
import { walkthroughs, type SolutionSlug } from "./walkthrough-content";

const journeys = {
  "appointment-booking": { icon: CalendarDays, business: "Bright Smile Dental", actions: ["Connect sample calendar", "Check availability", "Confirm sample booking"], done: "Booked, and in the diary.", hint: "Pick a time, then confirm the booking." },
  "customer-service": { icon: BookOpen, business: "Bright Smile Dental", actions: ["Use this knowledge", "Find the approved answer", "Save the call summary"], done: "Answered, with a source.", hint: "Choose a question to see its source and answer." },
  "lead-qualification": { icon: UserRound, business: "Kilimani Homes", actions: ["Use these questions", "Capture the caller’s needs", "Save the enquiry summary"], done: "Ready for your follow-up.", hint: "The caller’s words become a useful summary." },
  "human-transfer": { icon: PhoneForwarded, business: "Mwangaza Energy", actions: ["Enable sample transfer", "Offer a human transfer", "Try the sample destination"], done: "A clear next step for the caller.", hint: "Try both team states to see the fallback." },
  "multilingual-call-handling": { icon: Globe2, business: "Bright Smile Dental", actions: ["Use these languages", "Start the example call", "Keep the conversation"], done: "Same rules, their language.", hint: "Switch languages to change the conversation." },
  "after-hours-answering": { icon: Moon, business: "Bright Smile Dental", actions: ["Use this weekly schedule", "Try an after-hours call", "Apply the sample policy"], done: "Closed, but still answered.", hint: "Choose a policy and hear what the caller gets." },
} as const;

const languages = {
  English: ["Can I book an appointment for Friday?", "Yes, 10am is available. Shall I book that for you?"],
  Kiswahili: ["Habari, naweza kuweka miadi ya Ijumaa?", "Ndiyo, saa nne asubuhi inapatikana. Nikuwekee?"],
  Français: ["Puis-je prendre rendez-vous vendredi ?", "Oui, 10 heures est disponible. Voulez-vous réserver ce créneau ?"],
} as const;

const STUDIO_SECTIONS = ["Main settings", "Prompt", "Speech & transcription", "Call behaviour", "Routing", "Integrations", "Knowledge", "Post-call"];
const NAV = [
  ["Home", Home], ["Calls", Phone], ["Bookings", CalendarDays], ["Inbox", MessageSquare],
  ["Agents", Bot], ["Analytics", BarChart3], ["Integrations", Plug],
] as const;
const noop = () => undefined;

/** All actions stay in this local simulation. No calls, credentials or account writes. */
export function InteractiveDemo({ slug }: { slug: SolutionSlug }) {
  const item = walkthroughs[slug];
  const journey = journeys[slug];
  const reduced = useReducedMotion();
  const demoRef = useRef<HTMLDivElement>(null);
  const visible = useInView(demoRef, { amount: 0.15 });
  const [playing, setPlaying] = useState(true);
  const [pageVisible, setPageVisible] = useState(true);
  const autoplay = playing && !reduced;
  const running = autoplay && visible && pageVisible;
  const [stage, setStage] = useState(0);
  const [slot, setSlot] = useState("10:00");
  const [language, setLanguage] = useState<keyof typeof languages>("Kiswahili");
  const [policy, setPolicy] = useState("take_message");
  const [available, setAvailable] = useState("Team available");
  const [question, setQuestion] = useState("Saturday hours");
  const done = stage === 3;

  const caller = slug === "multilingual-call-handling" ? languages[language][0]
    : slug === "lead-qualification" && stage >= 2 ? "A three-bedroom rental in Kilimani, up to KES 120,000 a month. I’d like to move next month."
    : slug === "customer-service" && question === "Policy exception" ? "Can you waive the cancellation fee for me?" : item.caller;
  const answer = slug === "appointment-booking" ? `Friday at ${slot} is available. Shall I book that for you?`
    : slug === "multilingual-call-handling" ? languages[language][1]
    : slug === "customer-service" ? question === "Saturday hours" ? item.reply : "I can’t approve an exception to that policy. Would you like me to refer this to the team?"
    : slug === "after-hours-answering" ? policy === "answer" ? "I can help with that. Which day would you like to visit?" : policy === "closed" ? "Our office is closed. Please call again from 9am tomorrow." : item.reply
    : slug === "human-transfer" ? available === "Team available" ? "I’ll connect you to our team now." : "The team is unavailable right now. May I take a message and a good time to call you back?"
    : slug === "lead-qualification" ? "Thanks. I’ve noted your requirements so the team can follow up with suitable options." : item.reply;
  const outcome = slug === "appointment-booking" ? `Cleaning · Friday, ${slot}`
    : slug === "human-transfer" ? available === "Team available" ? "Transferred to the team" : "Message taken for the team"
    : slug === "after-hours-answering" ? policy === "closed" ? "Closure announced" : policy === "answer" ? "Answered after hours" : "Callback requested"
    : slug === "multilingual-call-handling" ? `Booking request · ${language}`
    : slug === "customer-service" && question === "Policy exception" ? "Referred to the team" : item.result;

  const summary = slug === "customer-service"
    ? question === "Policy exception"
      ? "Caller asked to waive a cancellation fee. The agent explained it can’t approve exceptions and offered to refer it to the team."
      : "Caller asked about Saturday opening hours. The agent answered from the front-desk guide."
    : slug === "lead-qualification" ? "Prospective tenant looking for a three-bedroom rental in Kilimani from next month, budget KES 120,000 a month."
    : slug === "human-transfer"
      ? available === "Team available"
        ? "Caller asked to speak to someone about their bill. The agent transferred the call to customer care."
        : "Caller asked to speak to someone about their bill. The team was unavailable, so the agent took a message and a callback time."
    : slug === "multilingual-call-handling" ? `Caller asked in ${language} to book an appointment on Friday. The agent replied in ${language} with the same booking rules.`
    : slug === "after-hours-answering"
      ? policy === "answer" ? "Caller rang at 21:42, outside office hours. The agent answered normally and helped plan a visit."
      : policy === "closed" ? "Caller rang at 21:42, outside office hours. The agent announced the closure and ended the call."
      : "Caller rang at 21:42, outside office hours. The agent took a message and a callback request for tomorrow morning."
    : "";

  function restart() { setStage(0); setSlot("10:00"); setLanguage("Kiswahili"); setPolicy("take_message"); setAvailable("Team available"); setQuestion("Saturday hours"); }

  useEffect(() => {
    const update = () => setPageVisible(!document.hidden);
    update();
    document.addEventListener("visibilitychange", update);
    return () => document.removeEventListener("visibilitychange", update);
  }, []);

  useEffect(() => {
    if (!running) return;
    const timer = window.setTimeout(() => {
      if (stage === 3) restart();
      else setStage((current) => current + 1);
    }, stage === 3 ? 4500 : 4000);
    return () => window.clearTimeout(timer);
  }, [running, stage]);

  const activeNav = done ? (slug === "appointment-booking" ? "Bookings" : "Calls") : "Agents";

  return (
    <div
      ref={demoRef}
      className="mt-10 min-w-0"
      onClickCapture={(event) => {
        if ((event.target as HTMLElement).closest("button:not([data-playback-control]), [role=radio], [role=switch]")) setPlaying(false);
      }}
    >
      <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
        <span className="inline-flex items-center gap-2 text-[0.78rem] text-signal"><MousePointer2 className="size-3.5" aria-hidden="true" /> Watch it run, or click to take over</span>
        <div className="flex items-center gap-1">
          <Button data-playback-control variant="ghost" size="xs" disabled={Boolean(reduced)} onClick={() => setPlaying((value) => !value)} aria-label={autoplay ? "Pause demo" : "Play demo"}>
            {autoplay ? <Pause /> : <Play />}{autoplay ? "Pause" : "Play"}
          </Button>
          <Button data-playback-control variant="ghost" size="xs" onClick={() => { restart(); setPlaying(true); }}><RotateCcw /> Restart</Button>
        </div>
      </div>

      <div className="overflow-hidden rounded-[20px] border border-line-strong shadow-[0_40px_120px_-40px_rgb(0_0_0/0.9)]">
        <div className="flex items-center gap-3 border-b border-white/10 bg-[#111] px-4 py-2.5">
          <span className="flex gap-1.5" aria-hidden="true"><i className="size-2.5 rounded-full bg-white/15" /><i className="size-2.5 rounded-full bg-white/15" /><i className="size-2.5 rounded-full bg-white/15" /></span>
          <span className="mx-auto truncate rounded-md bg-white/[0.06] px-3 py-1 font-mono text-[0.68rem] text-fg-muted">app.sauti.uk/{activeNav.toLowerCase()}</span>
          <span className="hidden font-mono text-[0.62rem] uppercase tracking-[0.12em] text-fg-muted sm:inline">Sample data</span>
        </div>

        <div className="console-preview font-sans text-fg">
          <div className="grid min-h-[600px] lg:h-[640px] lg:grid-cols-[12.5rem_minmax(0,1fr)]">
            <ConsoleSidebar business={journey.business} active={activeNav} />
            <div className="flex min-w-0 flex-col">
              <div className="flex items-center gap-2 border-b border-line bg-surface px-5 py-3 text-[0.8rem]">
                <span className="text-fg-muted">{journey.business}</span><span className="text-fg-muted">/</span>
                <span className="font-medium text-ink">{done ? activeNav : "Agents"}</span>
                <span className="ml-auto rounded-[var(--radius-badge)] border border-warning/30 bg-warning/10 px-2 py-0.5 text-[0.7rem] font-medium text-warning">Sample data</span>
              </div>

              {/* Fixed height on desktop so the page doesn't jump between steps; tall steps scroll inside. */}
              <div className="relative min-h-0 flex-1 overflow-y-auto">
                <AnimatePresence mode="wait" initial={false}>
                  <motion.div
                    key={done ? "done" : stage === 0 ? "configure" : "test"}
                    initial={{ opacity: reduced ? 1 : 0, y: reduced ? 0 : 8 }}
                    animate={{ opacity: 1, y: 0 }}
                    exit={{ opacity: reduced ? 1 : 0, y: reduced ? 0 : -6 }}
                    transition={{ duration: reduced ? 0 : 0.22 }}
                    className="h-full"
                  >
                    {done ? (
                      slug === "appointment-booking"
                        ? <BookingsOutcome slot={slot} />
                        : <CallOutcome slug={slug} outcome={outcome} summary={summary} caller={caller} answer={answer} language={slug === "multilingual-call-handling" ? language : "English"} />
                    ) : (
                      <Studio
                        agent={item.agent}
                        section={item.section}
                        saved={stage > 0}
                        testing={stage > 0}
                        main={stage === 0 ? <ConfigureSection slug={slug} prompt={item.prompt} /> : (
                          <TryControls
                            slug={slug}
                            stage={stage}
                            ready={item.notes[1]}
                            slot={slot} onSlot={setSlot}
                            language={language} onLanguage={setLanguage}
                            policy={policy} onPolicy={setPolicy}
                            available={available} onAvailable={setAvailable}
                            question={question} onQuestion={setQuestion}
                          />
                        )}
                        test={stage > 0 ? <TestPanel stage={stage} caller={caller} answer={answer} /> : null}
                      />
                    )}
                  </motion.div>
                </AnimatePresence>
              </div>

              <div className="flex flex-wrap items-center gap-x-5 gap-y-3 border-t border-line bg-surface px-5 py-3.5">
                <ol className="m-0 flex list-none items-center gap-2 p-0" aria-label={`Demo progress: ${stage} of 3 steps done`}>
                  {item.steps.map((label, index) => (
                    <li key={label} className={cn("flex items-center gap-1.5 text-[0.74rem]", stage > index ? "text-ink" : stage === index ? "font-medium text-ink" : "text-fg-muted")}>
                      <span className={cn("grid size-5 place-items-center rounded-full border text-[0.62rem] tabular-nums", stage > index ? "border-signal bg-signal text-signal-fg" : stage === index ? "border-ink" : "border-line-strong")}>
                        {stage > index ? <Check className="size-3" /> : index + 1}
                      </span>
                      <span className="hidden md:inline">{label}</span>
                      {index < 2 ? <span aria-hidden="true" className="mx-1 hidden h-px w-5 bg-line-strong md:inline-block" /> : null}
                    </li>
                  ))}
                </ol>
                <p aria-live={autoplay ? "off" : "polite"} className="m-0 min-w-0 flex-1 text-[0.76rem] text-fg-muted max-sm:basis-full">
                  {done ? journey.done : autoplay ? "Playing automatically. Pause to explore." : stage === 2 ? journey.hint : "Use the button to continue."}
                </p>
                <div className="relative ml-auto">
                  {!done && running ? (
                    <span key={stage} aria-hidden="true" className="pointer-events-none absolute -bottom-1 right-6 z-10 text-ink [animation:guided-click_4s_both]">
                      <MousePointer2 className="size-6 fill-white drop-shadow" />
                      <i className="absolute -left-3 -top-3 size-7 rounded-full border-2 border-signal opacity-0 [animation:click-ring_4s_both]" />
                    </span>
                  ) : null}
                  <Button size="sm" variant={done ? "secondary" : "primary"} onClick={() => done ? restart() : setStage(stage + 1)}>
                    {done ? <><RotateCcw /> Try again</> : <>{journey.actions[stage]} <ArrowRight /></>}
                  </Button>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}

/* ---------- Console frame ---------- */

function ConsoleSidebar({ business, active }: { business: string; active: string }) {
  return (
    <aside className="hidden flex-col gap-4 border-r border-line bg-canvas p-3 lg:flex">
      <div className="flex items-center gap-2.5 px-1.5 pt-1">
        <span className="grid size-7 place-items-center rounded-[7px] bg-primary text-[0.8rem] font-semibold text-primary-fg">{business[0]}</span>
        <span className="min-w-0">
          <span className="block truncate text-[0.8rem] font-semibold text-ink">{business}</span>
          <span className="block text-[0.68rem] text-fg-muted">Growth plan</span>
        </span>
      </div>
      <nav aria-label="Sample console navigation" className="grid gap-0.5">
        {NAV.map(([label, Icon]) => (
          <span
            key={label}
            className={cn(
              "flex items-center gap-2.5 rounded-[7px] px-2.5 py-1.5 text-[0.8rem]",
              label === active ? "border border-line bg-surface font-medium text-ink shadow-[var(--shadow-card)]" : "border border-transparent text-fg-soft",
            )}
          >
            <Icon className="size-4" aria-hidden="true" />{label}
          </span>
        ))}
      </nav>
      <div className="mt-auto rounded-[var(--radius-card)] border border-line bg-surface p-3">
        <div className="flex justify-between text-[0.7rem]"><span className="text-fg-soft">Minutes this cycle</span><span className="tabular-nums text-ink">68%</span></div>
        <div className="mt-2 h-1.5 overflow-hidden rounded-full bg-tint/[0.08]"><div className="h-full w-[68%] rounded-full bg-signal" /></div>
      </div>
    </aside>
  );
}

function Studio({ agent, section, saved, testing, main, test }: { agent: string; section: string; saved: boolean; testing: boolean; main: ReactNode; test: ReactNode }) {
  return (
    <div className="flex h-full flex-col">
      <div className="flex flex-wrap items-center gap-3 border-b border-line bg-surface px-5 py-2.5">
        <span className="hidden items-center gap-1.5 text-[0.8rem] text-fg-soft sm:inline-flex"><ArrowLeft className="size-3.5" /> Agents</span>
        <span className="hidden h-5 w-px bg-line sm:block" />
        <span className="grid size-7 place-items-center rounded-[7px] bg-tint/[0.06] text-fg-soft"><Bot className="size-4" /></span>
        <span className="min-w-0">
          <span className="block text-[0.68rem] text-fg-muted">Agent configuration</span>
          <span className="block truncate text-[0.88rem] font-semibold text-ink">{agent}</span>
        </span>
        <span className="ml-auto hidden items-center gap-2 text-[0.74rem] text-fg-muted md:inline-flex">
          <span className="inline-flex items-center gap-1.5 font-medium text-fg-soft"><span className="size-2 rounded-full bg-fg-muted" />Draft</span>·
          {saved ? <span className="inline-flex items-center gap-1"><Check className="size-3.5 text-success" />All changes saved</span> : <span className="inline-flex items-center gap-1.5 text-fg-soft"><span className="size-1.5 rounded-full bg-warning" />Unsaved changes</span>}
        </span>
        <span className="pointer-events-none inline-flex gap-2">
          <Button variant={testing ? "soft" : "secondary"} size="xs" tabIndex={-1}>{testing ? "Hide test" : <><Play /> Test</>}</Button>
          <Button variant={saved ? "secondary" : "primary"} size="xs" tabIndex={-1} className={saved ? "text-fg-muted" : undefined}>{saved ? <><Check /> Saved</> : "Save changes"}</Button>
        </span>
      </div>
      <div className={cn("grid min-h-0 flex-1", testing ? "md:grid-cols-[minmax(0,1fr)_18rem]" : "md:grid-cols-[11.5rem_minmax(0,1fr)]")}>
        {!testing ? (
          <ol className="m-0 hidden list-none flex-col gap-0.5 border-r border-line bg-surface p-3 md:flex">
            {STUDIO_SECTIONS.map((name, index) => (
              <li key={name} className={cn("flex items-center gap-2 rounded-[7px] px-2 py-1.5 text-[0.76rem]", name === section ? "bg-signal/[0.08] font-medium text-ink" : "text-fg-soft")}>
                <span className={cn("grid size-5 shrink-0 place-items-center rounded-full border text-[0.62rem] tabular-nums", name === section ? "border-signal bg-signal text-signal-fg" : "border-line-strong text-fg-muted")}>{index + 1}</span>
                <span className="truncate">{name}</span>
              </li>
            ))}
          </ol>
        ) : null}
        <div className="min-w-0 bg-surface px-5 py-5 sm:px-7">{main}</div>
        {test}
      </div>
    </div>
  );
}

/* ---------- Step 1: configure ---------- */

function SectionTitle({ eyebrow, title, description }: { eyebrow: string; title: string; description: string }) {
  return (
    <header className="mb-5">
      <p className="m-0 text-[0.72rem] font-medium text-fg-muted">{eyebrow}</p>
      <h4 className="m-0 mt-0.5 text-[1.1rem] font-semibold tracking-[-0.02em] text-ink">{title}</h4>
      <p className="m-0 mt-1 text-[0.8rem] text-fg-soft">{description}</p>
    </header>
  );
}

function FakeSelect({ icon, value }: { icon?: ReactNode; value: string }) {
  return (
    <span className="flex h-10 items-center gap-2.5 rounded-[var(--radius-control)] border border-tint/[0.14] bg-tint/[0.03] px-3.5 text-[0.86rem] text-fg">
      {icon ? <span className="text-signal [&_svg]:size-4">{icon}</span> : null}
      <span className="flex-1 truncate">{value}</span>
      <ChevronDown className="size-4 text-fg-muted" />
    </span>
  );
}

function ConfigureSection({ slug, prompt }: { slug: SolutionSlug; prompt: string }) {
  if (slug === "appointment-booking") {
    return (
      <>
        <SectionTitle eyebrow="Tools & integrations" title="Connect actions this agent can perform" description="Integrations let the agent check your calendar and book during calls." />
        <div className="flex flex-wrap items-center gap-3 rounded-[var(--radius-card)] border border-line p-4">
          <span className="grid size-10 place-items-center rounded-[var(--radius-control)] border border-line bg-surface"><IntegrationLogo provider="google_calendar" /></span>
          <span className="min-w-0 flex-1">
            <span className="block text-[0.88rem] font-medium text-ink">Google Calendar</span>
            <span className="block text-[0.76rem] text-fg-muted">Check free slots and create the event when the caller books.</span>
          </span>
          <Badge tone="neutral">Not connected</Badge>
        </div>
        <RowList className="mt-5">
          <SwitchRow title="Appointment booking" description="Check availability and create bookings during the call." checked onChange={noop}>
            <Field label="Standard appointment length"><FakeSelect value="30 minutes" /></Field>
          </SwitchRow>
        </RowList>
      </>
    );
  }
  if (slug === "customer-service") {
    return (
      <>
        <SectionTitle eyebrow="Knowledge" title="Ground the agent in approved information" description="Facts the agent may quote. It never invents policy." />
        <Field label="Approved knowledge" badge={<span className="text-[0.72rem] text-fg-muted">118 / 10,000</span>}>
          <pre className="m-0 whitespace-pre-wrap rounded-[var(--radius-control)] border border-line-strong bg-tint/[0.03] p-3 font-sans text-[0.82rem] leading-relaxed text-fg">{prompt}</pre>
        </Field>
        <div className="mt-4 flex items-center gap-3 rounded-[var(--radius-card)] border border-line px-4 py-3">
          <span className="grid size-9 place-items-center rounded-[var(--radius-control)] bg-tint/[0.05] text-fg-soft"><FileText className="size-4" /></span>
          <span className="min-w-0 flex-1"><span className="block truncate text-[0.84rem] font-medium text-ink">Front-desk guide.pdf</span><span className="block text-[0.74rem] text-fg-muted">4 sections · 2,310 characters</span></span>
          <Badge tone="success">Ready</Badge>
        </div>
      </>
    );
  }
  if (slug === "lead-qualification") {
    return (
      <>
        <SectionTitle eyebrow="Prompt" title="Agent prompt" description="What the agent should learn from every enquiry." />
        <pre className="m-0 whitespace-pre-wrap rounded-[var(--radius-control)] border border-line-strong bg-tint/[0.03] p-3.5 font-mono text-[0.78rem] leading-6 text-fg">{prompt}</pre>
        <p className="m-0 mt-5 text-[0.84rem] font-semibold text-ink">Post-call fields</p>
        <RowList className="mt-2">
          <SwitchRow title="Call summary" description="A short paragraph describing what happened." checked onChange={noop} />
          <SwitchRow title="Reason for calling" description="The main thing the caller wanted." checked onChange={noop} />
        </RowList>
      </>
    );
  }
  if (slug === "human-transfer") {
    return (
      <>
        <SectionTitle eyebrow="Routing" title="Escalation and availability" description="Hand the call to your team when the caller asks for a person." />
        <RowList>
          <SwitchRow title="Allow live transfer" description="The agent tells the caller it’s connecting them, then transfers the call." checked onChange={noop}>
            <Field label="Transfer to" hint="Include the country code."><span className="flex h-10 items-center rounded-[var(--radius-control)] border border-line-strong bg-tint/[0.03] px-3.5 font-mono text-[0.86rem]">+254 ••• ••• 214</span></Field>
            <Field label="Phrases that trigger a transfer"><span className="block rounded-[var(--radius-control)] border border-line-strong bg-tint/[0.03] px-3.5 py-2.5 text-[0.84rem]">speak to a person, billing question, complaint</span></Field>
          </SwitchRow>
        </RowList>
      </>
    );
  }
  if (slug === "multilingual-call-handling") {
    return (
      <>
        <SectionTitle eyebrow="Main settings" title="Identity and call setup" description="The languages your agent understands and replies in." />
        <Field label="Primary language" hint="Callers are greeted in this language."><FakeSelect icon={<Languages />} value="English" /></Field>
        <div className="mt-5 grid gap-2">
          <p className="m-0 text-[0.84rem] font-medium text-ink">Caller languages</p>
          <ChipGroup label="Sample caller languages">
            <Chip selected locked trailing={<span className="text-[0.72rem] font-normal text-fg-muted">Primary</span>}>English</Chip>
            <Chip selected onClick={noop}>Kiswahili</Chip>
            <Chip selected onClick={noop}>French</Chip>
            <Chip selected={false} onClick={noop}>Arabic</Chip>
            <Chip selected={false} onClick={noop}>Spanish</Chip>
          </ChipGroup>
        </div>
      </>
    );
  }
  return (
    <>
      <SectionTitle eyebrow="Routing" title="Escalation and availability" description="Calls are checked against Africa/Nairobi." />
      <div className="divide-y divide-line overflow-hidden rounded-[var(--radius-card)] border border-line">
        {["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"].map((day, index) => (
          <div key={day} className="grid grid-cols-[8rem_minmax(0,1fr)] items-center gap-3 px-3.5 py-2 text-[0.82rem]">
            <span className="flex items-center gap-2.5 font-medium text-ink"><Checkbox checked={index < 5} tabIndex={-1} aria-label={`Open on ${day}`} />{day}</span>
            <span className={index < 5 ? "tabular-nums text-fg" : "text-fg-muted"}>{index < 5 ? "9:00 AM – 5:00 PM" : "Closed"}</span>
          </div>
        ))}
      </div>
    </>
  );
}

/* ---------- Steps 2 and 3: test call ---------- */

function TestPanel({ stage, caller, answer }: { stage: number; caller: string; answer: string }) {
  return (
    <aside className="flex min-w-0 flex-col border-t border-line bg-canvas p-4 md:border-l md:border-t-0">
      <div className="flex items-center justify-between">
        <span className="text-[0.84rem] font-semibold text-ink">Test call</span>
        <span className="inline-flex items-center gap-1.5 rounded-full bg-success/10 px-2 py-0.5 text-[0.7rem] font-medium text-success"><span className="size-1.5 rounded-full bg-success" />Live · 00:42</span>
      </div>
      <div className="my-2 grid place-items-center"><AiVoiceAnimation activity={stage >= 2 ? "speaking" : "listening"} size={150} /></div>
      <p className="m-0 text-center text-[0.76rem] text-fg-muted">{stage >= 2 ? "Agent is speaking" : "Listening to the caller"}</p>
      <div className="mt-4 grid gap-2.5">
        <div className="max-w-[92%] rounded-[12px] rounded-bl-[4px] border border-line bg-surface px-3 py-2 text-[0.8rem] leading-relaxed text-fg">
          <span className="mb-0.5 block text-[0.66rem] font-medium text-fg-muted">Caller</span>{caller}
        </div>
        {stage >= 2 ? (
          <div className="ml-auto max-w-[92%] rounded-[12px] rounded-br-[4px] bg-signal/[0.12] px-3 py-2 text-[0.8rem] leading-relaxed text-ink">
            <span className="mb-0.5 block text-[0.66rem] font-medium text-signal">Agent</span>{answer}
          </div>
        ) : null}
      </div>
    </aside>
  );
}

function Pill({ selected, onClick, children }: { selected: boolean; onClick: () => void; children: ReactNode }) {
  return (
    <button
      type="button"
      role="radio"
      aria-checked={selected}
      onClick={onClick}
      className={cn(
        "inline-flex min-h-8 cursor-pointer items-center gap-1.5 rounded-full border px-3 py-1.5 font-sans text-[0.8rem] transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-signal",
        selected ? "border-signal/45 bg-signal/[0.1] font-medium text-ink" : "border-line-strong bg-transparent text-fg-soft hover:text-ink",
      )}
    >
      {selected ? <Check className="size-3.5 text-signal" /> : null}{children}
    </button>
  );
}

function TryControls(props: {
  slug: SolutionSlug; stage: number; ready: string;
  slot: string; onSlot: (value: string) => void;
  language: keyof typeof languages; onLanguage: (value: keyof typeof languages) => void;
  policy: string; onPolicy: (value: string) => void;
  available: string; onAvailable: (value: string) => void;
  question: string; onQuestion: (value: string) => void;
}) {
  const { slug, stage } = props;
  if (stage === 1) {
    return (
      <div className="grid h-full content-start gap-4">
        <SectionTitle eyebrow="Test" title="Call your agent before your customers do" description="Test calls use everything you just set up, without touching real data." />
        <div className="flex items-start gap-3 rounded-[var(--radius-card)] border border-signal/25 bg-signal/[0.05] p-4">
          <Check className="mt-0.5 size-4 shrink-0 text-signal" />
          <p className="m-0 text-[0.82rem] leading-relaxed text-fg-soft">{props.ready}</p>
        </div>
      </div>
    );
  }
  const radio = (label: string, values: string[], value: string, onChange: (next: string) => void) => (
    <div role="radiogroup" aria-label={label} className="flex flex-wrap gap-2">
      {values.map((option) => <Pill key={option} selected={value === option} onClick={() => onChange(option)}>{option}</Pill>)}
    </div>
  );

  return (
    <div className="grid content-start gap-4">
      <SectionTitle eyebrow="Try it" title="Change the situation" description="Your choice changes the conversation and the result." />
      {slug === "appointment-booking" ? (
        <Field label="Friday · 30-minute slots" hint={`The caller confirms: “Yes, ${props.slot} works.”`}>
          <div role="radiogroup" aria-label="Sample time slots" className="grid grid-cols-2 gap-2 sm:grid-cols-4">
            <span className="grid h-14 place-items-center rounded-[var(--radius-control)] border border-dashed border-line-strong text-[0.8rem] text-fg-muted line-through">9:30</span>
            {["10:00", "10:30", "11:00"].map((time) => (
              <button key={time} type="button" role="radio" aria-checked={props.slot === time} onClick={() => props.onSlot(time)}
                className={cn("grid h-14 cursor-pointer place-items-center rounded-[var(--radius-control)] border font-sans text-[0.9rem] tabular-nums transition-colors",
                  props.slot === time ? "border-signal bg-signal/[0.08] font-semibold text-ink" : "border-line-strong bg-surface text-fg hover:border-fg-muted/50")}>
                {time}
              </button>
            ))}
          </div>
        </Field>
      ) : null}
      {slug === "customer-service" ? (
        <>
          {radio("Sample support question", ["Saturday hours", "Policy exception"], props.question, props.onQuestion)}
          <div className="rounded-[var(--radius-card)] border border-line p-4">
            <p className="m-0 flex items-center gap-2 text-[0.74rem] text-fg-muted"><FileText className="size-3.5" />Front-desk guide · {props.question === "Saturday hours" ? "Opening hours" : "Escalation rules"}</p>
            <blockquote className="m-0 mt-2 border-l-2 border-signal pl-3 text-[0.86rem] text-ink">{props.question === "Saturday hours" ? "Saturday: open 09:00–13:00" : "Policy exceptions must be referred to the team."}</blockquote>
          </div>
        </>
      ) : null}
      {slug === "lead-qualification" ? (
        <dl className="m-0 divide-y divide-line overflow-hidden rounded-[var(--radius-card)] border border-line">
          {[["Property", "3-bedroom rental"], ["Location", "Kilimani"], ["Budget", "KES 120,000 / month"], ["Moving", "Next month"]].map(([label, value]) => (
            <div key={label} className="flex items-center justify-between gap-3 px-4 py-2.5 text-[0.82rem]">
              <dt className="text-fg-muted">{label}</dt><dd className="m-0 inline-flex items-center gap-1.5 font-medium text-ink">{value}<Check className="size-3.5 text-signal" /></dd>
            </div>
          ))}
        </dl>
      ) : null}
      {slug === "human-transfer" ? (
        <>
          {radio("Sample team availability", ["Team available", "Team unavailable"], props.available, props.onAvailable)}
          <div className="flex items-center gap-2 rounded-[var(--radius-card)] border border-line p-4 text-[0.78rem] text-fg-soft">
            <span className="inline-flex items-center gap-1.5"><Phone className="size-4" />Caller</span>
            <span className="h-px flex-1 border-t border-dashed border-line-strong" />
            <span className="inline-flex items-center gap-1.5 font-medium text-signal"><Bot className="size-4" />Agent</span>
            <span className="h-px flex-1 border-t border-dashed border-line-strong" />
            <span className="inline-flex items-center gap-1.5">{props.available === "Team available" ? <><Headphones className="size-4" />Team</> : <><MessageSquare className="size-4" />Message</>}</span>
          </div>
        </>
      ) : null}
      {slug === "multilingual-call-handling" ? radio("Sample conversation language", Object.keys(languages), props.language, (value) => props.onLanguage(value as keyof typeof languages)) : null}
      {slug === "after-hours-answering" ? (
        <>
          <p className="m-0 flex items-center gap-2 text-[0.82rem] text-fg-soft"><Moon className="size-4 text-violet" /><span className="font-mono text-[1.05rem] font-semibold tabular-nums text-ink">21:42</span> Outside office hours</p>
          <RadioGroup aria-label="Sample after-hours policy" value={props.policy} onValueChange={props.onPolicy} className="gap-2">
            <RadioCard value="answer" title="Answer normally" description="The agent and its tools work as usual." className="p-3" />
            <RadioCard value="take_message" title="Take a message" description="Collect the caller’s name, number and reason." className="p-3" />
            <RadioCard value="closed" title="Say you’re closed" description="Play a short message and end the call." className="p-3" />
          </RadioGroup>
        </>
      ) : null}
    </div>
  );
}

/* ---------- Outcome ---------- */

function BookingsOutcome({ slot }: { slot: string }) {
  const end = slot === "10:00" ? "10:30" : slot === "10:30" ? "11:00" : "11:30";
  const rows = [
    { time: "09:00 – 09:30", name: "Wanjiru M.", service: "Check-up", status: "Confirmed", fresh: false },
    { time: `${slot} – ${end}`, name: "Amani Otieno", service: "Cleaning", status: "Confirmed", fresh: true },
    { time: "14:00 – 15:00", name: "Claire D.", service: "Whitening", status: "Confirmed", fresh: false },
  ];
  return (
    <div className="bg-surface px-5 py-5 sm:px-7">
      <h4 className="m-0 text-[1.2rem] font-semibold tracking-[-0.02em] text-ink">Bookings</h4>
      <p className="m-0 mt-1 text-[0.8rem] text-fg-soft">Appointments your agents booked, with the call that led to each one.</p>
      <p className="m-0 mt-5 text-[0.74rem] font-medium text-fg-muted">Friday, 14 June</p>
      <div className="mt-2 divide-y divide-line overflow-hidden rounded-[var(--radius-card)] border border-line">
        {rows.map((row) => (
          <div key={row.time} className={cn("grid grid-cols-[7.5rem_minmax(0,1fr)_auto] items-center gap-3 px-4 py-3 text-[0.82rem]", row.fresh && "bg-signal/[0.06]")}>
            <span className="tabular-nums text-fg">{row.time}</span>
            <span className="min-w-0"><span className="block truncate font-medium text-ink">{row.name}</span><span className="block text-[0.74rem] text-fg-muted">{row.service}{row.fresh ? " · Booked by Front desk during a call" : ""}</span></span>
            <Badge tone={row.fresh ? "success" : "neutral"} dot={row.fresh}>{row.fresh ? "New" : row.status}</Badge>
          </div>
        ))}
      </div>
      <div className="mt-4 flex flex-wrap gap-x-5 gap-y-1.5 text-[0.76rem] text-fg-soft">
        <span className="inline-flex items-center gap-1.5"><IntegrationLogo provider="google_calendar" size={14} />Added to Google Calendar</span>
        <span className="inline-flex items-center gap-1.5"><Check className="size-3.5 text-success" />Confirmation sent by SMS</span>
        <span className="inline-flex items-center gap-1.5"><Phone className="size-3.5" />Linked to the call</span>
      </div>
    </div>
  );
}

function CallOutcome({ slug, outcome, summary, caller, answer, language }: { slug: SolutionSlug; outcome: string; summary: string; caller: string; answer: string; language: string }) {
  return (
    <div className="bg-surface px-5 py-5 sm:px-7">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h4 className="m-0 font-mono text-[1.05rem] font-semibold tabular-nums text-ink">+254 7•• ••• 318</h4>
          <p className="m-0 mt-1 text-[0.78rem] text-fg-muted">Today · {slug === "after-hours-answering" ? "21:42" : "10:12"} · 1 min 12 s · {language}</p>
        </div>
        <Badge tone="success" dot>{outcome}</Badge>
      </div>
      <div className="mt-5 grid gap-4 lg:grid-cols-2">
        <section className="rounded-[var(--radius-card)] border border-line p-4">
          <p className="m-0 text-[0.84rem] font-semibold text-ink">Call summary</p>
          <p className="m-0 mt-1.5 text-[0.82rem] leading-relaxed text-fg-soft">{summary}</p>
          <dl className="m-0 mt-3 grid gap-1.5 text-[0.78rem]">
            <div className="flex justify-between gap-3"><dt className="text-fg-muted">Outcome</dt><dd className="m-0 text-ink">{outcome}</dd></div>
            <div className="flex justify-between gap-3"><dt className="text-fg-muted">Caller sentiment</dt><dd className="m-0 text-ink">Positive</dd></div>
          </dl>
        </section>
        <section className="rounded-[var(--radius-card)] border border-line p-4">
          <p className="m-0 text-[0.84rem] font-semibold text-ink">Transcript</p>
          <div className="mt-2 grid gap-2 text-[0.8rem] leading-relaxed">
            <p className="m-0"><span className="font-medium text-fg-muted">Caller · </span><span className="text-fg">{caller}</span></p>
            <p className="m-0"><span className="font-medium text-signal">Agent · </span><span className="text-fg">{answer}</span></p>
          </div>
        </section>
      </div>
    </div>
  );
}
