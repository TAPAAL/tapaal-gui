# Workflow nets

Read this before you build a workflow net (a process, case or job that starts once and should end once), or analyse
one with `analyzeWorkflow`. It says what TAPAAL accepts as a workflow net, what soundness, strong soundness and the
minimum and maximum duration mean, why nets fail them, and how to read the results. Modelling in general is in
`getGuide topic=modelling`, time in `getGuide topic=time`.

## 1. What a workflow net is

`analyzeWorkflow` first checks the shape, as TAPAAL's Tools > Workflow analysis does, and says what is wrong:

- **exactly one input place**, with no incoming arcs (`in`, `start`), and **exactly one output place**, with no
  outgoing arcs (`out`, `done`);
- every other place has at least one incoming and one outgoing arc;
- every transition has at least one incoming arc (inhibitor arcs do not count): nothing is created from nothing;
- no strict interval bounds (`(2,5]`, `[0,4)`) and no strict invariants (`< 5`): use closed bounds;
- the marking is the initial one: **just one token, of age 0, in the input place**, and nothing else anywhere.

The analysis covers the active components, so a component that is not part of the workflow (a monitor) can be made
inactive first. Untimed nets are analysed too, as timed nets whose arcs take any age; colored nets and games are not.

A **final marking** has one token in the output place and no other tokens. A workflow net is **monotonic** when it has
no inhibitor arcs, age invariants or urgent transitions, and **extended** otherwise.

## 2. Building one

- Draw it from the input place on the left to the output place on the right (`getGuide topic=layout`).
- Use the building blocks of the modelling guide: sequence, choice (one place, several transitions) and fork and join
  (one transition putting tokens in several places, one taking from all of them). **Every fork needs its join, and
  every choice must lead on to the output place**: a token left behind breaks soundness.
- **Resources (a clerk, a machine) cannot be in the initial marking.** Let the first transition create them and the
  last one take them back: `Start` takes `in` and puts tokens in `work` and `Clerk`; `Finish` takes `work` and `Clerk`
  and puts the token in `out`. A resource that nothing takes back has no outgoing arc, so it becomes a second output
  place and the net is no workflow net.
- A deadline for the whole case: let `Start` also put a token in a place `Timer` with the invariant `<= D`, and let
  `Finish` take it. A case that misses the deadline then gets stuck, and the analysis reports it as unsound. A
  monitor component (the time guide's watchdog) is no part of the workflow: make it inactive before
  `analyzeWorkflow`, which then ignores the deadline.
- For **strong soundness** every place a token can wait in needs an invariant (`<= 5`) or another way to make the token
  move on in time; a place without one lets time pass forever (section 4).

## 3. Soundness and the minimum duration

A workflow net is **sound** when from every reachable marking a final marking can be reached, and every marking with
a token in the output place is final. `analyzeWorkflow` always checks it and says why it fails:

- "A deadlock marking is reachable.": the case can get stuck, with no transition able to fire after any delay. Often
  a join waiting for a branch that was never started, or a choice that took a branch the join does not expect.
- "A marking is reachable from which a final marking cannot be reached.": the case can go on, but never ends
  properly, like a loop it cannot leave.
- "A non-final marking with a token in the output place is reachable.": the case ends while tokens are still in the
  net, usually a fork without its join, or a token that one path of a choice leaves behind.

A sound net may also list "redundant transitions that are never enabled": they are dead; check the arcs into them.

For a sound net, the **minimum duration** is the least time from the input place to the output place
(`minimumDuration`, on by default). A sequence whose arcs take ages `[1,inf)` and then `[2,inf)` takes at least 3.

## 4. Strong soundness and the maximum duration

A workflow net is **strongly sound** when it is sound and every run ends within bounded time. Reasons it fails:

- "The workflow is not sound.": first fix soundness.
- "A time divergent marking is reachable.": a token can wait forever, in a place without an invariant. A plain
  sequence without invariants is sound but not strongly sound for this reason.
- "The workflow has an infinite time-divergent execution.": a loop can repeat forever while time passes (a complaint
  sent back again and again, in `workflow-complaint`). Bound the loop, or accept that the net is only sound. Two ways:
  a place of round tickets, whose unused tickets must be removed before the output place is marked (an inhibitor
  arc or clean-up transitions, which make the net extended), or a deadline carried along the loop with transport
  arcs and the invariant `<= D` on every place of the loop.

For a strongly sound net, the **maximum duration** is the most time a case can take (`maximumDuration`, on by
default; it needs `strongSoundness`). With invariants `<= 4` on `in` and `<= 5` on `work`, and intervals `[1,4]` and
`[2,5]`, the sequence is strongly sound with a minimum of 3 and a maximum of 9.

## 5. Running the analysis and reading the answer

- `analyzeWorkflow` answers in one call when the analysis is quick; otherwise it continues in TAPAAL, and
  `getVerificationResults` with the run fetches the answer. The net cannot be edited while it runs.
- An **extended** net is explored only up to the extra tokens (`extraTokens`, default the net's own number): an
  "inconclusive" answer needs more (`checkBoundedness` says how many), and strong soundness is then inconclusive
  too. A monotonic net gets a conclusive verdict anyway, but an unbounded one may need more extra tokens for a
  trace.
- For an extended net with invariants or urgent transitions, a satisfied soundness holds only for the discrete
  semantics (whole time units); the answer says so. Tell the user.
- Each result with a trace names it: `getTrace` with `query: soundness` (or `minimumDuration`, `strongSoundness`,
  `maximumDuration`) and the `runId` reads it; `startSimulation` with `trace` and `runId` plays it in the simulator.
  For a failed soundness, the trace leads to the deadlock or to the marking with tokens left behind: explain it as
  the debugging guide says (`getGuide topic=debugging`).
- `analyzeWorkflow` adds no query and changes nothing. Queries can check single properties: `AG (!(deadlock) or Flow.out = 1)` says the case never gets
  stuck before the output place (but not that it ends, or that no tokens are left; that needs every place:
  `AG (Flow.out = 0 or (Flow.out = 1 and Flow.work = 0))` for a net with the one other place `work`).

## 6. The example nets

- `workflow-payment`: an extended workflow net, sound and strongly sound, minimum 3 and maximum 40 time units.
- `workflow-simple` and `workflow-advanced`: workflow nets that are deliberately not sound (a reachable deadlock), to
  show the analysis finding it.
- `workflow-complaint`: not a workflow net while its `Monitor` component is active (a second input place, `Timer`,
  and an arc out of the shared `out`);
  with `Monitor` inactive it is sound (minimum 37) but not strongly sound (an infinite time-divergent execution).
- `workflow-medical`: not a workflow net: its Patient, Nurse and Doctor components start with tokens (resources and
  patients), which a workflow net cannot have.

## 7. Common mistakes

- Resources or several cases in the initial marking: only the one token in the input place is allowed.
- A fork without its join, or a branch that never reaches the output place.
- A transition without an input arc, or a place without outgoing arcs other than the output place.
- Strict interval bounds.
- A monitor component left active.
- Expecting strong soundness from a net with places without invariants.
- Reporting "inconclusive" as a result, or a discrete-only result without saying so.

## 8. Final checklist

Before you report a workflow analysis, check that:

- the net is a workflow net: one input and one output place, one token in the input place, no generators, no strict
  bounds, monitors inactive;
- every fork has its join and every resource is created and taken back;
- soundness, and if wanted strong soundness, are conclusive, with the discrete-only remark passed on;
- every failure is explained from its trace, in the user's terms, with a fix offered (`askUser` when there are
  several).
