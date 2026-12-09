# Stochastic nets

Read this before you build, change or verify a stochastic net: a timed net whose transitions fire after random delays,
asked "how likely" rather than "can" or "always". It says how such a net runs, how to choose delays and weights, how to
set up the queries and how to read and report a probability. Time in general is in `getGuide topic=time`, the query
syntax in `getGuide topic=queries`.

## 1. When a net should be stochastic

- The user asks **how likely** something is ("the chance that the buffer overflows within an hour"), **how often**, or
  what fraction of runs does something. "Can it happen" and "does it always happen" are questions for a timed net with
  CTL or LTL queries, which give a proof and a trace.
- `newNet` with `stochastic: true` makes one (timed, never a game, and colored if you like); `convertNet` with `stochastic: true` opens a
  stochastic copy of a timed net, and with `stochastic: false` a timed copy of a stochastic one (section 5).
- A stochastic net is verified only by **statistical model checking (SMC)**: the engine runs the net many times at
  random and counts. The answer is an estimate with an error and a confidence, never a proof.

## 2. How a stochastic net runs

Each transition has a **distribution** of delays. The rules below are verifydtapn's, illustrated with the small nets of
the TAPAAL SMC paper (Dubois, Larsen and Srba, arXiv 2606.02007); `StochasticGuideEngineTest` checks each of them. Arcs
without an interval are `[0,inf)`, weights 1 and firing modes `Random`.

- **A transition samples its delay when it becomes enabled**, that is when every input arc has tokens whose ages are in
  its interval, and fires when the delay is over, if it is still enabled. A token in `p0`, an arc `[3,5]` to `t0` with
  `uniform(0,5)`: `t0` is enabled at 3 and samples a delay d; it fires at 3 + d when d ≤ 2, and otherwise the token is
  too old at 5, `t0` is unscheduled and the run ends in a deadlock. So `t0` fires with probability 2/5.
- **Enabled transitions race:** the one whose delay ends first fires. A token in `p0` with the invariant `<= 30`; `t0`
  (arc `[0,15]`) and `t1` (arc `[10,35]`), both `uniform(0,30)`. `t0` samples at 0 and fires if its delay is at most
  10; otherwise `t1` samples at 10 and they race until 15, when `t0` is unscheduled; then `t1` fires if its date comes
  before 30, and otherwise the invariant stops time and the run deadlocks. `t0` wins about 49% of the runs and `t1`
  about 34%. With continuous distributions two dates never coincide.
- **A transition that is disabled forgets its delay** and samples a new one when it is enabled again; one that stays
  enabled keeps its date, also when another transition fires in between. `t0` (weight `inf`) takes the token from `p0`
  and puts it back, `t1` takes it to `p1`, both `constant(1)`: at 1 `t0` fires first, and `t1`, still enabled after
  that firing, fires at once after it. To make the other firing restart `t1`, let `t0` put the token in `p1` and a
  `constant(0)` transition move it back to `p0`: `t1` is disabled for a moment, samples again after every firing of
  `t0`, and never fires.
- **A transition fires one at a time.** With 3 tokens in its input place and a constant delay 1 it fires at times 1, 2
  and 3, not three times at 1: after each firing it samples a new delay. Several servers working in parallel need one
  transition each (or one component each).
- **Weights only break ties:** when several transitions are due at the same moment, each fires with the chance
  weight / sum of their weights. Weight `inf` wins over every finite weight, and weight 0 fires only when nothing with a
  positive weight is due. Four tokens in `p0` and four transitions taking one each, all `constant(3)`, weights 4, 1, 0
  and `inf`: at 3 the `inf` one fires first, then the weight-4 one before the weight-1 one with chance 4/5, and the
  weight-0 one last. A transition due earlier always fires first, whatever the weights.
- **Invariants do not make a transition fire.** When a token reaches its place's invariant and no transition is due at
  that moment, time cannot go on and the run ends in a deadlock (the race above). With the invariant `<= 3` and a
  constant delay 5 the transition never fires. Model a deadline with a timeout transition that races the work
  (section 3), not with an invariant.
- **An urgent transition fires as soon as it is enabled:** making a transition urgent sets its distribution to
  constant 0, and TAPAAL advises a constant 0 distribution instead of urgency in stochastic nets.
- **A run ends** at the time bound or step bound of the query, or earlier when no transition can fire any more
  (a deadlock or a time-lock). After that, `F p` stays false and `G p` stays as it was.
- **firingMode** says which of the tokens that fit the arc's interval a firing takes, chosen when it fires: `Random`
  (the default, uniformly), `Oldest` or `Youngest`. `t0` puts a token into `p0` every 3 time units (`constant(3)`);
  `t1` takes one through `[3,inf)` with `constant(5)`. At 8 the ages in `p0` are 8, 5 and 2: `Youngest` takes the token
  of age 5, `Oldest` the one of age 8, `Random` either with chance 1/2. It matters when the ages of the tokens left
  behind or moved on matter later.

## 3. Building one

**A new transition has the distribution constant 1**: it fires exactly 1 time unit after it is enabled. A net with only
default distributions is deterministic, and every probability comes out 0 or 1. Give every transition the distribution
the description asks for, with `distribution` in `editNet` (`addTransition` or `update`):

| Distribution | Parameters | Use it for |
|---|---|---|
| constant | value | fixed durations; 0 for an immediate step |
| uniform | a, b | "between a and b", every value as likely |
| exponential | rate | arrivals and failures without memory; the mean is 1 / rate |
| normal | mean, stddev | durations around a mean; negative samples count as 0, so keep stddev well below mean |
| gamma, erlang | shape, scale | durations made of several phases; the mean is shape × scale |
| triangular | a, b, c: the minimum, the maximum and the peak | avoid: verifydtapn samples only between a and c (the minimum and the peak), most often near c, and ignores b (the maximum); use uniform or gamma |
| lognormal | logMean, logStddev | long-tailed durations: the logarithm of the delay is normal |
| discreteUniform | a, b | a whole number from a to b, every one as likely |
| geometric | p | the number of failed tries before the first success, each try succeeding with chance p; can be 0; mean (1 − p) / p |
| custom | name, values, randomStart | the listed delays in order, one per firing, starting over at the end (randomStart: true starts at a random place); not a random draw |

- `editNet` refuses a negative delay, a rate, stddev, shape or scale that is not above 0, an erlang shape that is not a
  whole number, and a distribution on an urgent transition (it fires at once: give constant 0 or urgent alone).
- A parameter or a weight may be the name of a constant; `addConstant` with `real: true` makes one with decimals.
- **A probabilistic choice:** transitions with the same input place, constant 0 delays and weights in the ratio of the
  chances: weights 3 and 7 choose the first in 30% of the cases (`fair-coin-from-unfair` gives `head` and `tail` the
  constants `headprob` = 7 and `tailprob` = 3 as weights).
- **A timeout:** the work transition and a `Timeout` transition with a constant delay take the token from the same
  place; whichever is due first fires.
- **Arrivals:** a generator transition with an exponential delay that puts its token back in its own place and one in
  the queue. Bound the queue (a place of free slots, `getGuide topic=modelling`), or the runs grow without end and
  slow down.
- Keep arc intervals `[0,inf)` unless the window is part of the description: an interval delays when the transition
  becomes enabled, and the distribution's delay starts only then. It does not shift a distribution: the interval
  counts the token's age, so a token that has waited in a queue already fits it and the delay starts at once. Shift
  only a token that is new when the transition can take it, such as a server's own token put back when it fires.

## 4. Queries

- The text is `F p` or `G p` (`getGuide topic=queries`), like `F Store.Waste >= 3` or `G Store.Items <= 3`. On a
  stochastic net `editQueries` makes every query an SMC query with TAPAAL's defaults: an estimate with precision 0.05
  and confidence 0.95, a time bound of 1000 and no step bound.
- **Every query has a bound:** `smc.timeBound` (time units) or `smc.stepBound` (firings), whole numbers, set with
  `setQueryOptions`; one of them must be bounded. The question is always "within this bound", so take it from the
  description ("within an 8-hour shift" in a net counting minutes is 480) and say it when you report.
- `smc.type` chooses the question:
  - `quantitative` estimates the probability: the answer "probability 0.25 ± 0.01" means the true value is within
    0.01 of 0.25 with the chance `smc.confidence`. The engine needs about ln(2 / (1 − confidence)) / (2 × precision²)
    runs: 738 for precision 0.05 and confidence 0.95, 18,445 for precision 0.01. Halving `smc.precision` takes four
    times as long.
  - `qualitative` tests whether the probability is at least `smc.probability`: "satisfied" or "not satisfied", wrong
    with at most the chances `smc.falsePositives` and `smc.falseNegatives`. When the true value lies within
    `smc.indifference` of the threshold either answer can come. It is quicker than an estimate when the value is far
    from the threshold.
  - `simulate` keeps `smc.traces` runs (`smc.traceType` any, satisfied or notSatisfied) to read with `getTrace` or play
    with `startSimulation`: "show me how it overflows" (the query "Overflow trace" in
    `stochastic-consumer-producer`).
- For results that can be repeated, set `smc.seed` and turn `smc.parallel` off: parallel runs differ from run to run
  even with a seed.
- `observations` in `setQueryOptions` names values the engine records during the runs, each a name and an expression
  over token counts (`[{"op": "add", "name": "Stock", "expression": "Store.Items"}]`), which TAPAAL draws as graphs
  when the user verifies the query in TAPAAL. `verifyQueries` reports only the probability, the verdict, or for
  `simulate` the number of runs kept.
- `verifyQueries` gives no mean: the average duration and length of the runs are only in TAPAAL's result dialog. For
  "how long does it take", estimate `F Done.End = 1` for several time
  bounds: the bound at which the probability passes 0.5 is the median.

## 5. Reading and reporting a result

- **Report an estimate as an estimate:** "about 25% (between 24% and 26%, with 95% confidence) within 100 time units",
  never "the probability is 0.25".
- **0 and 1 are estimates too.** "probability 0 ± 0.01" says that no run did it, not that it cannot happen: it may
  happen in fewer than 1 in 100 runs. To know whether it can happen at all, open a timed copy with `convertNet`
  (`stochastic: false`), which keeps intervals, invariants and urgency, drops the distributions and turns each `F p`
  into `EF p` and each `G p` into `AG p`, and verify those: `EF p` not satisfied means the probability is exactly 0,
  `AG p` satisfied means exactly 1. When `EF p` is satisfied, the timed net can do it and the delays make it rare or
  impossible (a constant delay that always misses an interval). An answer "for markings with at most ... tokens:
  inconclusive" proves nothing: raise the extra tokens (`getGuide topic=queries`).
- **An unexpected 0 or 1:** look for default constant 1 distributions, a time bound too short for the delays, runs
  that stop early (estimate `F deadlock`: a time-lock from an invariant counts too, section 2), a race that one
  transition always wins (a constant 0 or urgent transition), or an interval that the delay always misses.
- **Slow:** a long time bound with short delays (many firings per run), a small precision, or a net that grows
  without bound. Start with precision 0.05 and make it smaller only for the final answer, or test a threshold with
  `qualitative`.

## 6. Example nets

- `stochastic-consumer-producer`: normal, uniform and exponential delays, a `Youngest` consumer, and an `Expire`
  transition with constant 0 and weight `inf` that moves every token of age 9 or more from `Store` to `Waste`; estimates "Stays under capacity" and
  "Too much waste" within 100 time units, and keeps overflowing runs with `simulate`.
- `fair-coin-from-unfair` (colored): probabilistic choices by urgent transitions with the weights `headprob` and
  `tailprob`.
- `euler-number`: a token's age adds up uniform delays on [0, 1], carried by transport arcs, until it reaches 1; on
  average that takes e of them.
- `fireflies` (colored): six fireflies with uniform, normal and exponential delays and urgent transitions; estimates
  that they all flash together within a time bound of 50.

## 7. Common mistakes

- Leaving the default constant 1 distribution on transitions that should be random.
- An invariant as a deadline: it stops the run instead of making anything fire (section 2).
- Expecting n tokens to be served in parallel by one transition: it fires one at a time.
- Expecting a transition to restart its delay when another one takes and returns its token in one firing: it keeps
  its date (section 2).
- Weights on transitions that are never due at the same moment: they change nothing.
- `PF`, `E`, `A` or `[<= 10]` in the query text: the bound is an option (`smc.timeBound`), the text only `F p` or `G p`.
- A time bound in the wrong unit, or not reported with the answer.
- Reporting 0 or 1 as impossible or certain, or an estimate without its error and confidence.
- A precision of 0.001 on the first try: about 1.8 million runs.

## 8. Checklist

1. The question is "how likely" or "how often"; otherwise use a timed net (`getGuide topic=time`).
2. Every transition has the distribution the description gives; no default constant 1 left by mistake.
3. Choices at the same moment have weights; deadlines are timeout transitions, not invariants.
4. Each query is `F p` or `G p` with a time or step bound taken from the description.
5. `smc.type` fits the question: an estimate, a threshold, or example runs.
6. The answer is reported with its bound, its error and its confidence; a 0 is checked with `EF p` and a 1 with `AG p` on a timed copy.
