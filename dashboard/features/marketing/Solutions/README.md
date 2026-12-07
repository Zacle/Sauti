# Public solution previews

These previews use fictional data and make no API calls. They are illustrative,
not screenshots of a customer workspace. Only the marketing routes are changed.

- `walkthrough-content.ts`: setup instructions, example conversations, outcomes,
  and test scenarios for each solution. Edit this when product behaviour changes.
- `InteractiveDemo.tsx`: the walkthrough, drawn as a miniature of the real
  console — sidebar, Agent Studio (header, numbered sections, the solution's
  section), the Test panel with the voice orb and transcript, and the outcome
  as it appears in Bookings or Calls.
- `SolutionExperience.tsx`: compact hero preview cards and the test-scenario
  section.
- `SolutionPages.tsx`: overview cards, detail-page heroes and related links.

## Matching the product

Previews render inside `.console-preview` (see `styles/tailwind.css`), which
applies the console's light-theme tokens to that area only, and they are built
from the same shared pieces the console uses: `components/ui` (Button, Badge,
Switch, Checkbox, RadioCard), the Agent Studio kit
(`features/agents/AgentCreator/studio-kit.tsx`), `AiVoiceAnimation` and
`IntegrationLogo`. Restyling those pieces updates the previews automatically.

Sources each scene mirrors:

- `features/agents/AgentCreator/AgentCreator.tsx`: Studio header, section rail,
  Main settings, Prompt, Routing, Integrations, Knowledge, Post-call, Test panel.
- `features/bookings/presentation/BookingsPage.tsx`: booking list.
- `features/calls/CallsPage/CallsPage.tsx`: call summary and transcript.

When those screens change their layout or labels, update the matching scene
and the wording in `walkthrough-content.ts` together. Keep the "Sample data"
labels. Do not import authenticated page components or live workspace data into
public previews: shared design-system components are fine, page components are
not.

## Behaviour

Walkthroughs autoplay while visible: each action gets a moving cursor and click
ripple before advancing, and the result holds before the loop restarts. Pause
and Play allow exploration; clicking a sample control pauses playback.
Offscreen or hidden-page playback pauses, and reduced-motion users get manual
controls. On desktop the window has a fixed height so the page doesn't jump
between steps.

Selections (booking slot, support question, team availability, language,
after-hours policy) stay through to the outcome and are cleared by Restart or
Try again. A change must update the conversation, the outcome badge and the
call summary together.
