# Queries and verification

Read this before you write or verify queries: which kind of query fits the net, how to write it, which options give
an answer with a trace, and how to read the result. The tools are `editQueries`, `getQueryOptions`,
`setQueryOptions`, `verifyQueries`, `getVerificationResults`, `getTrace`, `checkBoundedness`, `analyzeWorkflow` and
`batchVerify`.

## 1. Choose the query kind: EF and AG as CTL, the rest as LTL when it can

The rule of TAPAAL's author, for untimed nets:

- **EF and AG queries: write them as CTL** (the default category). The reachability/CTL engine is preferred for them,
  and they give a trace.
- **More complicated properties, for example with until: prefer LTL whenever LTL can express the property.** LTL
  verification gives a trace; CTL verification of anything other than a plain EF or AG does not.
- Use CTL beyond EF and AG only for what LTL cannot say: nested path quantifiers such as `AG (EF Comp.Done >= 1)`
  ("from every reachable marking, Done can still be reached"), or EX/AX. When the user asks whether something
  happens again, they usually mean it will, not that it can: that is LTL `A G F Comp.Done >= 1`, which also gives a
  trace when it fails (often a starvation: the modelling guide, section 5). Ask when it is unclear.

Which queries give a trace, as `getQueryOptions` shows it (`trace` is a choice, or fixed with the reason):

- Untimed nets: CTL `EF` and `AG` without nested quantifiers, LTL and HyperLTL queries. Every other CTL query has
  `trace` fixed to none ("only for EF and AG queries without nested quantifiers, and LTL queries").
- Timed nets: every query (EF, AG, EG, AF) takes `trace: some`; `trace: fastest` only as the time guide says.
- Games: never ("games are verified without a trace").
- Stochastic nets: no trace option. `smc.type: simulate` runs the net and keeps runs to look at (`smc.traces`).
- A trace comes only with `trace: some` (or `fastest`). A new query gets `trace: none`: set it with `setQueryOptions`
  before `verifyQueries` when you or the user will want to see why.

## 2. Kinds of queries and net types

| Net | Query kinds | Engine |
|---|---|---|
| untimed | CTL (default), LTL, HyperLTL: `category` in `editQueries` | verifypn, the only one |
| untimed colored | the same | verifypn |
| timed (also colored) | EF, AG, EG, AF; no category | verifydtapn or verifytapn (see the time guide) |
| stochastic | SMC: `F` or `G` and a proposition | verifydtapn, the only one |
| game, untimed | CTL `AG` and `AF`, no nesting | verifypn |
| game, timed | `AG` and `AF`, no nesting | verifydtapn |

- `category` is only for untimed nets; `editQueries` refuses it on a timed net. HyperLTL is not for games.
- Games refuse EF and EG, nested quantifiers and a negation around the whole query. What a game's `AG` and `AF` mean,
  who moves when and how to read the answer: `getGuide topic=games`.
- Timed queries have no until, no X and no LTL.

## 3. Atomic propositions

- A place's token count compared with a number or another count: `Sender.Buf >= 2`, `Protocol.CS <= 1`,
  `Shop.In = Shop.Out`. The comparisons are `<`, `<=`, `=` (or `==`), `!=`, `>=`, `>`.
- Sums and products of counts: `Protocol.CS + Protocol.CS_ <= 1`, `2 * Stock.Items >= Orders.Open`. Numbers are whole
  numbers; constants of the net (`addConstant`) cannot appear in a query, so write the number.
- `deadlock`: no transition can fire. In CTL, timed and SMC queries; LTL and
  HyperLTL have no `deadlock` (there it is read as a transition named deadlock, which does not exist).
- In untimed nets a transition's name is a proposition, true when the transition can fire: `EF Sender.Send`.
- `true` and `false`.
- In a colored net, `Component.Place.color` counts the tokens of one color, like `EF Referendum.Votes.yes >= 6`, and
  a tuple color is written `(a, b)`. `editQueries` refuses colors not declared for the place.

Names:

- `Component.Place`, as `getModel` lists them. A place name unique in the net may stand alone (`EF out = 1`, from
  `workflow-complaint`); `editQueries` completes it. A shared place is also named alone.
- HyperLTL never shortens: every place is `Trace.Component.Place` (section 6).
- A query can name only places (and transitions) of active components. `editQueries` refuses others: "uses places
  ... that are not in the net (or are in inactive components)". A query whose components are made inactive becomes
  inactive, and `verifyQueries` without `queries` verifies only the active ones.

## 4. Boolean operators

- `and` (`&&`), `or` (`||`), `!` (`not`).
- In CTL, timed and SMC queries a negation needs parentheses: `!(deadlock)`, `not(Sender.Buf > 2)`. Wrong:
  `AG !deadlock`. Use parentheses in LTL and HyperLTL too, for clarity.
- There is no `->` or `<->` in any query kind. Write "P implies Q" as `!(P) or Q`:
  `AG (!(Train.DangerZone > 0) or TrafficLight.Red = 1)` (`train-level-crossing`).
- Group with parentheses when mixing `and` and `or`.

## 5. Temporal operators

CTL (untimed) and timed queries start with a path quantifier joined to a temporal operator:

- `EF p`: some reachable marking satisfies p. `AG p`: every reachable marking does.
- `EG p`: some run keeps p for ever (or until it stops). `AF p`: every run reaches p.
- CTL only: `E (p U q)` and `A (p U q)` (until, with the parentheses), `EX p`, `AX p` (next marking), and nesting in
  parentheses: `AG (EF Comp.Done >= 1)`.
- `E<>`, `E[]`, `A<>` and `A[]` are accepted spellings of EF, EG, AF and AG.

LTL (untimed, `category: "LTL"`) starts with `A` (every run) or `E` (some run), then a formula with `F` (eventually),
`G` (always), `X` (next) and `U` (until), nested freely:

- `A G F Philosophers.Eating >= 1`: on every run, someone eats infinitely often.
- `E G F comp1.haveA = 1` (`two-phase-locking`): some run gets lock A infinitely often.
- `A G (!(Client.Request = 1) or F (Client.Granted = 1))`: every request is eventually granted.
- `A (Job.Waiting >= 1 U Job.Done >= 1)`: waiting holds until the job is done.

SMC (stochastic nets): `F p` or `G p` only, like `F Store.Waste >= 5` or `G Buffer.Items <= 10`. No `PF`, `E`, `A` or
time bounds in the text: set `smc.timeBound` and `smc.stepBound` with `setQueryOptions`. Choosing the bound, the
kind of SMC query and reading the estimate: `getGuide topic=stochastic`.

## 6. HyperLTL

HyperLTL (untimed, not games, `category: "HyperLTL"`) compares several runs, each called a trace.

- The formula starts with its trace quantifiers, each A or E, a trace name, and the rest in parentheses:
  `A T1 (A T2 (G (T1.Sender.Buf = T2.Sender.Buf)))`.
- **The quantifiers are all A or all E; they cannot alternate.** Wrong: `A T1 (E T2 (G (T1.Low.Out = T2.Low.Out)))`.
- All quantifiers come at the start, each with its own trace name.
- Every place and transition starts with a quantified trace: `T1.Component.Place`, never `Component.Place` or `Place`.
- Operators: `and`, `or`, `!`, `X`, `F`, `G`, `U` and comparisons. No `->` or `<->`: write `!(P) or Q`.

## 7. Typical properties

- **Deadlock freedom:** `AG !(deadlock)`, and the trace to a deadlock if there is one. `EF deadlock` asks the same
  the other way round (`philosophers`). In a net that should stop at its end (a workflow), exclude the final marking:
  `AG (!(deadlock) or TAPN1.Dst = 1)` (`package-delivery`).
- **Safety, mutual exclusion:** `AG Protocol.CS + Protocol.CS_ <= 1`, or per place as in `fischer-protocol`:
  `AG (Protocol.CS <= 1 and Protocol.CS_ <= 1 and (Protocol.CS <= 0 or Protocol.CS_ <= 0))`.
- **Reachability of a goal:** `EF IntroExample.Target = 1` (`intro-example`); several conditions at once:
  `EF (WebServer.Responses = 5 and WebServer.Dropped = 0)` (`webserver`).
- **Liveness and progress:** every run reaches the goal: `AF out = 1` (timed, `workflow-payment`), or in LTL
  `A F Workflow.Done = 1`. Infinitely often: `A G F Comp.Done >= 1`. Response: `A G (!(Client.Request = 1) or F
  (Client.Granted = 1))`. "The goal can always still be reached" needs CTL nesting, `AG (EF Comp.Done >= 1)`, and
  gives no trace.
- **Boundedness of a place:** `AG Sender.Buf <= 3`. Whether the whole net is bounded: `checkBoundedness` (section 8).
- **Non-interference (HyperLTL):** for every two runs that get the same low inputs, the low outputs are the same:
  `A T1 (A T2 (!(G (T1.Low.In = T2.Low.In)) or G (T1.Low.Out = T2.Low.Out)))`. This all-A form (observational
  determinism) is the one TAPAAL verifies; the form "for every run there is one with ..." mixes A and E and is refused.

## 8. Engines and options

- `getQueryOptions` shows a query's options as TAPAAL's query dialog does for this net, query and engine: each line
  is `key: value (allowed values)` or `key: value (fixed: why)`. `setQueryOptions` takes the same keys and values,
  refuses what the dialog would not allow (with the reason), and adjusts the options that depend on the change.
- Engines: section 2. For timed nets, which of verifydtapn and verifytapn takes what is in `getGuide topic=time`.
  A new timed query gets the first engine that supports the net and the query, verifydtapn first.
- `trace`: none, some, or (timed, verifydtapn) fastest; section 1 says which queries offer it.
- `search`: heuristic, bfs, dfs or random, as allowed: LTL has no bfs, HyperLTL only dfs, games no heuristic, and
  timed EG and AF no bfs.
- `capacity`: the extra tokens, beyond those in the net, that verification may use (the k-bound). A new query gets 4.
  A net that can make more tokens than that is explored only up to that many: an under-approximation.
  `checkBoundedness` (with `extraTokens`, or `query` to check that query's capacity) says whether the net is bounded
  with that many and how many it needs; then set `capacity` with `setQueryOptions` if the user agrees. Not for
  stochastic nets, which have no capacity.
- Reductions (untimed): `netReductions`, `queryReduction`, `stubborn`, `tar` (CTL EF and AG only), `siphonTrap` (CTL
  only), and for colored nets `coloredReductions` (not with `trace: some`) and `explicit` (EF and AG only). Timed:
  `symmetry`, `gcd`, `stubborn`, `approximation` (none, over, under). Leave them as TAPAAL sets them unless the user
  asks; `getQueryOptions` says which apply.
- `traceNet` (colored nets): `original` maps the trace back to the colored net, `unfolded` gives it on the unfolded
  net. verifytapn always gives it on the unfolded net, and untimed explicit search always on the original.
- SMC: `smc.type` quantitative (estimates the probability, `smc.confidence`, `smc.precision`), qualitative (is the
  probability at least `smc.probability`) or simulate; `smc.timeBound` and `smc.stepBound` bound each run.
- `checks` of `verifyQueries` verifies query text once without adding a query, for a check of your own (a guess, a
  cause, a bound): the net, its queries and the undo history stay unchanged. Each check takes `text`, `category` and
  `options` (as `setQueryOptions`); the answer names them check1, check2, ..., and `getTrace query check1 runId r3`
  reads a check's trace. A query the user should keep belongs in the net: add it with `editQueries`.
- `analyzeWorkflow` checks workflow soundness and durations with verifydtapn, without any query; its traces are read
  by name (soundness, minimumDuration, strongSoundness, maximumDuration). Not for colored nets or games.
- `batchVerify` verifies every query of model files on disk, optionally with option rows; it opens nothing.

## 9. Reading the results

`verifyQueries` answers per query; a long run continues in TAPAAL and `getVerificationResults` fetches it.

- `satisfied` / `not satisfied`: the answer for the query as written.
  - `EF p` satisfied: p is reachable, and the trace leads to such a marking. Not satisfied: no reachable marking has
    p.
  - `AG p` not satisfied: some reachable marking breaks p, and the trace is the counterexample leading to it.
    Satisfied: p holds everywhere reachable (within the extra tokens).
  - LTL: an `A` query not satisfied has a counterexample run; an `E` query satisfied has a witness run. An infinite
    run ends in a loop: "then loops back to step N (infinite trace)".
- `probability 0.42 ± 0.01` and similar for SMC.
- Inconclusive answers say what to do, and you must not report them as satisfied or not:
  - "satisfied for markings with at most N tokens (M were needed): inconclusive; raise the extra tokens and verify
    again": raise `capacity` (check with `checkBoundedness`).
  - "inconclusive: disable discrete inclusion or add extra tokens and verify again".
  - "inconclusive (the approximation could not decide it)": set `approximation: none`, or ask the user.
- "trace available (getTrace q3)": read it with `getTrace`, a page of steps at a time; `full: true` shows the whole
  marking after every step.
- `startSimulation` with `trace` (the query) loads the trace into TAPAAL's simulator, so the user can watch it; step
  with `goToStep`. A trace on the unfolded net of a colored net opens the unfolded net in a new tab and shows the trace
  there; with `traceNet: original` you get it on the user's net instead.
- HyperLTL: one trace per quantified trace (T1, T2, ...). `getTrace` shows each in turn, or one with `traceName`;
  `startSimulation` loads all and shows the first, or `traceName`, and `goToStep traceName` switches.
- Tell the user what the answer means for their model, in their terms: "the two processes can be in the critical
  section together; here is how", not "AG ... not satisfied". Give the trace in a few steps, and say what the extra
  tokens limited.

## 10. Common mistakes

- Mixing A and E in HyperLTL, or writing a place without its trace (`Sender.Buf` instead of `T1.Sender.Buf`).
- `->` or `<->` in any query: write `!(P) or Q`.
- A negation without parentheses in CTL or timed queries: `!(deadlock)`, not `!deadlock`.
- A place that does not exist, or that is in an inactive component: check the names with `getModel` first.
- Expecting a trace from a CTL query other than a plain EF or AG: write it in LTL, or explain that none comes.
- Forgetting `trace: some`: the default is none.
- Too few extra tokens: an answer that says "inconclusive" or "at most N tokens" is no answer. Run
  `checkBoundedness` and raise `capacity`.
- `deadlock` in LTL or HyperLTL; time bounds or `PF` in an SMC query text; EF or EG in a game.
- Reading "AG p satisfied" as "p can happen": AG says p always holds; EF says p can happen.

## 11. Final checklist

Before you report a verification result, check that:

- the query kind fits the net (section 2), EF and AG are CTL, and properties beyond them are LTL where LTL can say them;
- every name is a place or transition of an active component, with its trace prefix in HyperLTL;
- negations have parentheses and no `->` appears; HyperLTL quantifiers are all A or all E;
- `trace: some` is set where a witness or counterexample is wanted, and the query kind gives one;
- `capacity` is enough (`checkBoundedness`), and no answer is inconclusive;
- the answer is explained in the user's terms, with the trace when there is one.
