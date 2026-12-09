# Time in TAPAAL

Read this before you model timing in a timed-arc Petri net: ages, intervals, invariants, urgency. Time is where
models most often say something other than what was meant. Everything here applies to timed nets (`newNet` makes one
by default); on an untimed net `editNet` refuses intervals, invariants, urgent transitions and transport arcs.

## 1. Clocks and ages

- Every token has an age, its own clock. Tokens of the initial marking have age 0, unless `addPlace` or `update` give
  their ages as whole numbers (`tokens: [0, 1, 3]`); each age must keep to the place's invariant.
- Time passes for all tokens at once: a delay of d makes every token in the net d older.
- Firing a transition takes no time. An output arc puts new tokens of age 0; a transport arc moves a token and keeps
  its age (section 5).
- A delay is possible only while every token still satisfies the invariant of its place afterwards, and no urgent
  transition is enabled. Nothing else stops time.
- An interval never forces anything. A token whose interval has passed just stays in its place; that arc can no longer
  take it.
- Taking a token out and putting one back with an input and an output arc resets its age to 0; a transport arc from
  the place back to it keeps the age (`train-level-crossing`: `RedTimerReset` restarts the red light's clock,
  `YellowStaysYellow` keeps the yellow light's).

## 2. Intervals on input arcs

An input arc's `interval` says which ages of tokens it may take. A transition fires only when each of its input arcs
has suitable tokens at the same moment.

- `[2,5]`: age from 2 to 5, both included. `(2,5]`, `[2,5)` and `(2,5)` leave out the bound on the round bracket's
  side.
- `[3,inf)`: age at least 3. `(2,inf)`: age more than 2. The upper bound inf is always open: `[0,inf)`, never closed.
- `[0,inf)`: any age. It is the interval an arc gets when you give none.
- `[5,5]`: exactly age 5.
- With integer constants (`addConstant`): `[0,deadline]`, `[min,inf)`, `[period,period]`. A constant must be
  declared before an interval uses it.
- Bounds are whole numbers from 0, or constants. The interval must not be empty: the lower bound below the upper one,
  or both equal with both brackets closed.
- Intervals are on input and transport arcs only. Output and inhibitor arcs have none, and `editNet` refuses one there.
- Timed colored nets also take per-color intervals (`colorIntervals`), which override the arc's interval for those
  colors.

## 3. Invariants on places

A place's `invariant` is an upper bound on the age of every token in it.

- `<= 5`: no token in the place may grow older than 5. `< 5`: younger than 5.
- `< inf`: no invariant, the default.
- `<= deadline`: with a constant.
- `<= 0`: a token must leave the place at once; no time passes while one is there (`train-level-crossing`'s
  `RedRequested`).
- An invariant stops time, nothing more: it never removes a token or fires a transition by itself. When a token reaches
  the bound, time cannot pass until a transition takes it away.
- So every place with an invariant needs a transition that can take its tokens before the bound. If none can, time
  stops there for good (the simulator's `delay` is refused and says how much time can pass).
- There is no strict invariant at 0 and no closed one at inf; `editNet` reads both as `< inf`, no invariant.
- Timed colored nets also take per-color invariants (`colorInvariants`).

## 4. Interval or invariant

- "May happen between a and b": an interval `[a,b]` on the arc. Nothing makes it happen; the token may stay forever.
- "Must happen by b": an invariant `<= b` on the place where the token waits. If it also may not happen before a, add
  the interval `[a,b]` on the arc. `train-level-crossing`: `Approaching` has `<= maxTimeToLeveler`, and the arc
  from it has `[minTimeToLeveler,maxTimeToLeveler]`.
- "Happens exactly at d": the invariant `<= d` and the interval `[d,d]` (`webserver`: `UserA` has `<= periodA`, and
  its arc has `[periodA,periodA]`).
- The common mistake: an interval alone for a deadline. With `[0,10]` on the arc and no invariant, the token may
  simply wait past 10, and then the transition never fires. The fix: add the invariant `<= 10` on the place.
- The opposite mistake: an invariant `<= 10` on a place whose outgoing arcs all need ages above 10, such as `[12,inf)`.
  Then time stops at age 10 (section 3).

## 5. Transport arcs

- An `addArc` with `kind: transport`, `from` (a place), `via` (the transition) and `to` (the place the tokens move
  to). It moves tokens through the transition and keeps their ages.
- Its `interval` is on the input part: which ages it may take. The output part has none.
- A token can be moved only if its age is in the interval and also satisfies the invariant of the target place.
- With a `weight` it moves that many tokens, each keeping its age; a transport arc puts as many tokens as it takes.
- Use it for a deadline that spans several steps: the age keeps counting from the first step. `webserver`: a request
  waits in `Requests` (`<= deadline`), `Process` moves it to `Processing` (`<= deadline`) with `[0,deadline)`, and
  `SendReply` moves it on with `[0,deadline]`, so the reply is due `deadline` after the request was sent.
- Use a transport arc from a place back to itself to act on a token without restarting its clock (section 1).
- A transport arc through an urgent transition cannot end in a place with an invariant (section 7).

## 6. Inhibitor arcs

- An `addArc` with `kind: inhibitor`. It has no interval: it does not look at ages. Changing an input arc to an
  inhibitor arc drops its interval.
- The transition is enabled only while the place holds fewer tokens than the arc's weight, of any age; with weight 1,
  only while the place is empty.

## 7. Urgent transitions

- `urgent: true` on a transition (`addTransition` or `update`). While an urgent transition is enabled, time cannot
  pass: a transition must fire before any delay.
- Every arc into an urgent transition, input or transport, must have the interval `[0,inf)` (and no other per-color
  interval). `editNet` refuses to make a transition urgent otherwise, and an interval added later is reported as a
  problem: "Incoming arcs to urgent transitions must have the interval [0,inf)."
- A transport arc through an urgent transition cannot end in a place with an invariant other than `< inf`.
- Use it for "at once, as soon as it can": `intro-example`'s `T4` fires as soon as it is enabled.
- To make a single place's token leave at once, the invariant `<= 0` does it without an urgent transition (section 3).
- Only verifydtapn verifies nets with urgent transitions (section 10).

## 8. Weights and ages

- A weighted input arc (`weight: 3`) takes 3 tokens, each with its age in the arc's interval; the transition needs at
  least 3 such tokens.
- A weighted output arc puts that many tokens of age 0.
- A weighted inhibitor arc blocks while the place has at least that many tokens (section 6).
- Only verifydtapn verifies nets with arc weights (section 10).

## 9. Patterns

Names in these sketches are only examples.

- **At least d:** the interval `[d,inf)` on the arc that takes the waiting token.
- **Deadline, finish within d:** the waiting place gets `<= d`, and the arc out of it `[0,d]`. Over several steps,
  move the token on with transport arcs and give every waiting place `<= d` (the `webserver` request).
- **Timeout, wait at most d for an event, else give up:** the place `Waiting` gets `<= d`. `Done` takes the token from
  `Waiting` with `[0,d)` and the event's token; `Timeout` takes it with `[d,d]`. At age d only `Timeout` can fire
  (`webserver`: `Process` and `Drop`). With `[0,d]` for `Done`, both can fire at d; that is also the way for
  verifydtapn, which takes no strict bounds.
- **Periodic, every p time units:** the place `Clock` holds one token and gets `<= p`. `Tick` takes it with `[p,p]`,
  puts it back with an output arc (age 0 again), and puts a token for the job (`webserver`: `SendRequestA`). Each tick
  adds a token: see extra tokens in section 10.
- **Watchdog, measure the time since the start:** a monitor component with a place `Timer` that has one token in the
  initial marking and no invariant, so the token's age is the time since the start. A transition takes the `Timer`
  token with `[0,deadline]` together with the token of the final place, and marks `finished_in_time`; the query
  `EF Monitor.finished_in_time = 1` asks whether the run can finish in time (`workflow-complaint`'s `Monitor`
  component, with the shared final place `out`). For "it is never late", add a transition `Late` that takes the
  `Timer` token with `(deadline,inf)`, has an inhibitor arc from the final place (so it cannot fire once the work is
  done) and marks `Missed`, then verify `AG Monitor.Missed = 0`. The strict bound needs verifytapn; for verifydtapn,
  with a deadline of 10, `[11,inf)` takes the same whole ages.

## 10. Verification and time

- Queries speak of token counts (`EF Monitor.Missed >= 1`, `AG Server.Busy <= 1`) and `deadlock`, not of ages or of
  the global time. To ask about time, add places that a timed transition marks (section 9) and query them.
- The tools verify timed nets with two engines. **verifydtapn** (the discrete engine) lets only whole time units
  pass. **verifytapn** (the continuous engine) lets any amount of time pass. Other engines in TAPAAL's query dialog
  are UPPAAL's, which the agent tools do not run.
- verifydtapn does not take strict bounds: an interval with a round bracket on a finite bound (`(2,5]`, `[0,5)`,
  `(0,inf)`), or an invariant `< c` with a number or constant c.
- verifytapn does not take arc weights, urgent transitions, EG or AF queries, `deadlock` in queries, or `trace:
  fastest`.
- A new query gets the first engine that supports the net and the query, verifydtapn first. `getQueryOptions` lists
  the engines allowed and says why the others are not; `setQueryOptions` changes the engine.
- A net with strict bounds and also urgent transitions, weights, or EG, AF or deadlock queries has no engine the tools
  run. Then ask the user before you change the model. With whole time units only, `(2,5)` takes the same ages as
  `[3,4]`, but the net then means something else in continuous time.
- `trace: fastest` is only for verifydtapn, on nets without strict bounds, and for queries without deadlock, EG or AF.
- Extra tokens (`capacity`, the k-bound): verification explores markings with at most that many tokens beyond those
  in the net. A net that keeps making tokens, like a periodic generator, may need more; `checkBoundedness` says whether
  a number is enough for an exact answer.
- `analyzeWorkflow`: when the workflow has invariants or urgent transitions, its soundness result holds only for the
  discrete semantics (whole time units).
- Traces (`getTrace`): delays are steps of their own, like `delay 2 (time 2)`, with the total time so far; markings
  list each place's tokens with their ages, and a delay makes every token older by its amount. An EG trace may end
  with time passing forever. An untimed trace gives only the order of the firings. `startSimulation` with the query's
  trace loads it into TAPAAL's simulator, to step through with `goToStep`, `fire` and `delay`.

## 11. Final checklist

Before you say a timed model is done, check that:

- every "must happen by" is an invariant on the place where the token waits, not an interval alone;
- every place with an invariant has a transition that can take its tokens before the bound, so time never gets stuck;
- every interval is the one meant: square bracket included, round bracket excluded, `inf)` for no upper bound;
- a clock that must keep counting across steps travels on transport arcs, and one that must restart goes through an
  input and an output arc;
- every arc into an urgent transition has `[0,inf)`, and no transport arc through one ends in a place with an
  invariant;
- the queries ask about time through monitor places, since they cannot mention ages;
- the engine fits the net: no strict bounds for verifydtapn; no weights, urgent transitions, EG, AF or deadlock for
  verifytapn;
- `editNet` and `checkSyntax` report no problems, and the queries were verified with enough extra tokens.
