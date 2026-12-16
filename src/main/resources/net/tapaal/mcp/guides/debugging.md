# Debugging and explaining

Read this when a net or a verification result is not what the user expects, and before you explain a net, a result
or a trace to the user. The tools are `getContext`, `getModel`, `getComponent`, `checkSyntax`, `verifyQueries`,
`getTrace`, `checkBoundedness`, the simulator (`startSimulation`, `fire`, `delay`, `randomSteps`, `goToStep`,
`getSimulationState`, `stopSimulation`), and for showing things to the user `highlight`, `setView` and `askUser`.
How to write queries and read their results is in `getGuide topic=queries`; this guide builds on it.

## 1. First steps

- `getContext`: which net, component and mode the user is in, and what they selected or changed. When the user says
  "this transition never fires", the selection says which.
- `checkSyntax`: a problem it reports (a guard that does not parse, an urgent transition with an interval on an input
  arc, a query on a place that is gone) explains many surprises. Fix those first.
- `getModel` (and `getComponent` for a large net): the marking, arcs, weights, intervals, invariants, guards and
  queries as TAPAAL has them, not as you remember writing them. Read them again after the user edited the net.
- Write down what the user expects, as a property: "the order is always delivered" is `AF Shop.Delivered = 1` (or
  `A F Shop.Delivered = 1` in LTL), "the two trains are never on the bridge together" is
  `AG Bridge.Trains <= 1`. Then let TAPAAL check it rather than reasoning about the net in your head: the engines
  are exact, your reading of a net is not.

## 2. Is the answer an answer?

Before looking for a cause in the net, check the result itself (`getGuide topic=queries`, section 9):

- An inconclusive result ("satisfied for markings with at most N tokens", "the approximation could not decide it",
  "disable discrete inclusion") is no answer. Raise `capacity` after `checkBoundedness`, or set `approximation: none`.
- The query may not say what the user means:
  - `AG p` satisfied says p holds everywhere; `EF p` says p can happen. Swapping them is the most common mistake.
  - A safety property may hold only because the situation it guards never happens: `AG (!(Train.DangerZone > 0) or
    TrafficLight.Red = 1)` is satisfied also when no train ever reaches the danger zone. Check with `EF` that the
    situation is reachable (`EF Train.DangerZone >= 1`); if it is not, the result says nothing about safety, and
    tell the user so.
  - A deadlock found in a net that should stop at its end is the end itself: exclude the final marking,
    `AG (!(deadlock) or Flow.Done = 1)`.
  - `editQueries` refuses a query on a place of an inactive component, and a query whose component was made
    inactive is itself inactive and not verified. An inactive component is left out of verification and simulation
    altogether, with its tokens and transitions.
  - In a colored net, `Comp.Place` counts all colors; `Comp.Place.red` counts one.
- Verify the query again after every change to the net: a result belongs to the net as it was when the run started.

## 3. Get a trace and read it

A trace shows how the net reaches the marking in question: for `EF p` satisfied, a way to p; for `AG p` not
satisfied, a way to a marking where p fails; for an LTL `A` query not satisfied, a run that breaks it.

- Set `trace: some` with `setQueryOptions` before `verifyQueries`; a new query has `trace: none`. When the property
  needs more than a plain EF or AG in an untimed net, write it in LTL to get a trace (`getGuide topic=queries`,
  section 1). In a timed net every EF, AG, EG and AF query gives one.
- A shorter trace is easier to read and to explain: for an untimed CTL EF or AG query `search: bfs` usually finds a
  shorter one than the default heuristic search; in a timed net `trace: fastest` finds the one taking the least time, where the time
  guide allows it.
- `getTrace` gives a page of steps at a time. Each step is a firing (the transition, the tokens it consumed with their
  ages, or a colored net's binding) or a delay with the time reached, then the places it changed. An untimed trace
  gives the order of firings and token counts only. `full: true` shows the whole marking after every step.
- An infinite trace ends "then loops back to step N": the steps from N repeat forever. For a liveness property
  (`AF`, `A F`, `A G F`) this loop is the explanation: the net can go round it without ever reaching the goal.
- Look for the first step where the run does something the user did not intend: a transition firing too early, a
  token taken from the wrong place, a delay longer than the user expected. The cause is in the arcs, intervals or
  guards of that step's transition, or in what let it be enabled.
- `startSimulation` with `trace` (the query) loads the trace into TAPAAL's simulator, so the user sees it on the net;
  `goToStep` moves along it. With the trace loaded, `fire` only takes its next step. In a colored net, a trace made
  on the unfolded net opens the unfolded net in a new tab; with the query option `traceNet: original` it plays on the
  user's net instead.

No trace comes with `EF p` not satisfied (nothing reaches p) or `AG p` satisfied. Then find where the intended run
stops (section 4).

## 4. When something cannot happen

When the goal is unreachable or a transition never fires, find the first place the intended run cannot pass:

- **Confirm a cause before you report it**, with a query or the simulator, and say which you used. A cause found
  only by reading the net is a guess: report it as one, or check it first (it usually takes one query).
- Check with `checks` of `verifyQueries`: query text verified once (`options` as `setQueryOptions` takes them, e.g.
  `{"trace": "some"}`), answered as check1, check2, ...; nothing is added to the user's net. Add a query with
  `editQueries` only when the user wants to keep it.
- Ask TAPAAL, step by step along the intended path: `EF Shop.Paid >= 1`, then `EF Shop.Packed >= 1`, and so on; the
  first that is not satisfied follows the transition that never fires. In an untimed net a transition's name is a
  proposition, true when it can fire: `EF Shop.Pack` says whether Pack can ever fire.
- Or play the run by hand: `startSimulation`, then `fire` the transitions in the order the user expects.
  `fire` refuses a transition that is not enabled, says whether it is enabled after a delay (and in what window, in
  a timed net without colors), and lists the transitions enabled now. When the user chose manual token choice,
  `fire` is refused until `startSimulation` is called with `tokenChoice`. It does not say why: compare the transition's input arcs with
  the marking in `getSimulationState`.
- Causes, in the order to check them:
  - **A missing token:** an input place is empty, or has fewer tokens than the arc's weight. Look at the initial
    marking and at what fills the place.
  - **An inhibitor arc:** the place it starts at has as many tokens as its weight, or more.
  - **A shared transition:** it fires in every component it is shared in at once, and is enabled only when it is
    enabled in each active component it is shared in. A copy that lacks its input in one component blocks it
    everywhere.
  - **Time:** no token's age is in the arc's interval at the same moment, an invariant forces the token on (or stops
    time) before the interval opens, or an enabled urgent transition elsewhere stops time. Check every input arc's
    interval against the invariants of its place; `getGuide topic=time` has the rules.
  - **Colors:** no binding satisfies the guard and all input arc expressions together, or a token has a color no arc
    takes. `getSimulationState` shows whether the transition has valid bindings now (the first few). Do not use
    `fire` as a check: without `binding` it fires the transition with a valid binding if there is one; with a
    `binding` that is not valid it is refused and lists valid ones. `getGuide topic=colors` has the rules.
  - **An inactive component**, or a place in another component that is not shared, with the same name but its own
    tokens.

## 5. Unexpected deadlocks

`deadlock` holds in a marking where no transition can fire. In a timed net it means more: no transition can fire now
**or after any delay**. So these are deadlocks too:

- **A time-lock:** an invariant stops time before any transition is enabled, like a token in a place with the
  invariant `<= 3` whose only output arc has the interval `[5,10]`. The initial marking is then a deadlock, and its
  trace has no steps.
- **A dead token:** a token grew older than every interval of the arcs that could take it, like a token waiting past
  `[5,10]` in a place without an invariant. The trace ends with a delay. An invariant on the place (here `<= 10`)
  forces the transition to fire in time.

Not a deadlock: a marking where nothing is enabled now but a transition will be after a delay.

Other common causes: a resource taken and never returned (a lock without its release), two processes each waiting for
what the other holds (read the trace's last steps: which place each waits on), or the final marking of a workflow.

## 6. Unbounded nets and slow verification

- A net that makes tokens without limit (a transition with an output but no input, or a cycle that puts back more
  than it takes) is unbounded: `checkBoundedness` says so, and verification only explores markings up to `capacity`
  extra tokens. Ask the user whether the growth is intended; if not, the trace of `EF Comp.Place >= 10` on the
  growing place shows how it grows.
- A run that takes long, or runs out of memory, usually explores too many markings: many tokens, many colors (a
  colored net is unfolded, one place per color), or many interleavings of independent parts. Stop it with
  `stopVerification`, then tell the user what made the state space large and offer a change: fewer tokens or colors
  in the initial marking, a smaller `capacity`, or a simpler query. Keep the reductions TAPAAL sets on.

## 7. Explaining a net

- Start with what the net models and its parts (one sentence each, by component), then what the tokens stand for,
  then one typical run. Leave out ids; use the names the user sees.
- Point while you talk: `highlight` puts numbered badges on the elements, components, queries or passages of a query
  in the order of your story, each with a note of one or two sentences on what it does here. The user reads the notes
  beside the net and clicks them to find the element. `setView` with `show` brings an element into view, `fit: true`
  shows the whole component.
- Show behavior rather than describe it: `startSimulation` and a few `fire` steps (or `randomSteps`) let the user
  watch the tokens move. Say what each step shows before you take the next. Stop a simulation you started when you are
  done (`stopSimulation`): edits and verification are refused while it runs. Ask the user before stopping one they
  started, since stopping discards their run.
- Explain time, colors and shared elements only where they matter for the run you show.

## 8. Explaining a result

- Answer in the user's terms first, then the evidence: "Yes, both trains can be on the bridge at once: when the first
  is still crossing, the signal turns green for the second" rather than "AG ... not satisfied".
- Give a trace in a few sentences, by its important steps, not step by step. Offer to play it in the simulator
  (`startSimulation` with `trace`) and highlight the transitions that matter.
- Say what limits the answer: the extra tokens (`capacity`) for an unbounded net, an approximation, the confidence and
  precision of an SMC estimate, or the components that were inactive.
- Satisfied for `AG p` or not satisfied for `EF p` has no trace: say it holds for every reachable marking (or that
  none reaches p), and, when it helps, what makes it so.
- Name the cause when the result shows a bug, and suggest a fix. When there is more than one fix, offer them with
  `askUser` (in TAPAAL's chat panel), not in text. Do not edit the net before the user agrees. After a fix,
  verify the same query again and report the new result.

## 9. Common mistakes

- Reasoning about the net in your head instead of asking TAPAAL: write the doubt as a query, or simulate it.
- Reporting an inconclusive result, or one from before the latest change, as the answer.
- Forgetting `trace: some`, then explaining a counterexample without having seen it.
- Calling a marking deadlocked in a timed net because nothing is enabled now, or missing a time-lock because the
  initial marking looks fine.
- Overlooking that a shared transition needs its inputs in every component it is shared in.
- Changing the net to make a property hold without the user's agreement: a failing property may be a real bug the
  user wants to know about, or the query may be wrong.
- Long explanations with ids and step numbers: use names, highlights and the simulator.

## 10. Final checklist

Before you report what is wrong, or explain a result, check that:

- `checkSyntax` reports no problems, and the result is conclusive and from the net as it is now;
- the query says what the user means (AG or EF, the final marking excluded, active components, colors);
- you read the trace, or found with queries or the simulator the first step the intended run cannot take, and
  confirmed the cause you report with a query or the simulator;
- a satisfied safety property was checked for the situation it guards being reachable;
- in a timed net, time-locks and dead tokens were considered as deadlocks;
- the explanation is in the user's terms, points at the elements with `highlight`, and says what limits the answer;
- a fix was agreed with the user, and the query verified again after it.
