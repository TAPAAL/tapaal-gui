# Games

Read this before you build, change or verify a game: a net in which some transitions are fired by a controller and
the others by an environment the controller cannot choose. It says when a net should be a game, how a game is played,
how to build one, which queries a game takes and how to read and explain the answer. Time in general is in
`getGuide topic=time`, the query syntax in `getGuide topic=queries`.

## 1. When a net should be a game

- The user asks whether **we can make sure** that something holds **whatever they do**: "can the scheduler keep every
  request from missing its deadline, however the requests arrive", "can we update the switches so that every packet
  arrives, whenever it is sent". *We* are the controller, *they* (users, requests, failures, the network, the
  durations we do not choose) are the environment.
- The answer is whether the controller has a **strategy**: a way to choose its moves, seeing what has happened so far,
  that wins against every move of the environment.
- Not a game: when every transition is the system's own choice ("can it happen": `EF` in an ordinary net), or nobody's
  ("does it always happen": `AG` in an ordinary net).
- `newNet` with `game: true` makes one, timed or untimed; `convertNet` with `game: true` opens a game copy of a net, in
  which every transition is controllable at first. A transition belongs to the environment with `controllable: false`
  (`addTransition` or `update` in `editNet`); `getModel` marks it `uncontrollable`.
- Timed games are verified by verifydtapn, untimed games by verifypn. TAPAAL lets you build colored games but no engine
  verifies them, and there are no stochastic games.

## 2. How a game is played

The rules below are verifydtapn's and verifypn's; `GameGuideEngineTest` checks each of them on small games. Arcs
without an interval are `[0,inf)`.

- **The controller fires the controllable transitions, the environment the others.** In a timed game, letting time
  pass is the controller's move too. verifydtapn plays a timed game in whole time units: the controller lets time pass
  one unit at a time.
- **The environment may move first at any moment.** At every moment, before the controller acts, the environment may
  fire any of its enabled transitions. A token in `P`, the controller's `c` takes it to `Good`, the environment's `u`
  to `Bad`: the controller cannot make sure that `Bad` stays empty, nor that `Good` is reached, because `u` may fire
  first. With intervals, the controller wins only by acting **before** the environment can: `c` on `[3,5]` and `u` on
  `[4,inf)` (invariant `<= 5` on `P`): the controller fires `c` at 3 and wins; with `c` on `[4,5]` both can fire at 4
  and `u` may go first.
- **The environment must move only when the controller can do nothing.** The environment is never obliged to fire,
  except when the controller has no move: in an untimed game, no controllable transition is enabled; in a timed game,
  none is enabled and time cannot pass (a token at its place's invariant bound, or an urgent transition enabled). A
  token in `P` and only the environment's `u` from `P` to `Goal`: in a timed game the controller lets time pass and
  `u` never has to fire, so `AF` of `Goal` is not satisfied; with the invariant `<= 2` on `P`, or `u` urgent, time
  cannot pass, `u` must fire and `AF` of `Goal` is satisfied. In an untimed game `u` must fire too, unless the
  controller has another transition it can fire.
- **The controller must move when it can and time cannot pass.** In a timed game the controller may wait as long as
  time can pass; when it cannot (an invariant reached, an urgent transition enabled), it must fire one of its enabled
  transitions. In an untimed game it must always fire one of its enabled transitions. A token in `P` and only the
  controller's `c` to `Bad`: in a timed game the controller waits for ever and `Bad` stays empty; with the invariant
  `<= 2` on `P` it must fire `c` at 2, with `c` urgent at once, and loses. Untimed, it must fire `c`, unless it has
  another transition to fire instead.
- **An environment that can fire again and again without time passing keeps the controller from ever moving.** The
  environment's `u` taking the token from `E` and putting it back, and the controller's `c` from `P` to `Goal`: `u` can
  fire for ever, so `AF` of `Goal` is not satisfied, timed or untimed. When `u` needs time between its firings
  (`[1,inf)` on the arc from `E`), the controller fires `c` in between and wins.
- **A game that stops satisfies `AG` and loses `AF`.** When nobody can move any more (a deadlock, or time stopped by
  an invariant with nothing to fire), the play ends: `AG p` holds if `p` held all along, and `AF p` is lost if `p` was
  never reached. The controller can use this: if it can put a token into a place with the invariant `<= 0` that
  nothing takes it from, time stops; if the environment then has nothing enabled and `p` holds, the play ends there
  and `AG p` is won, although nothing was achieved.

## 3. Building a game

- **Decide who owns each transition.** The controller owns the decisions of the system you design: what to schedule,
  where to route, when to start, which order to update. The environment owns what happens to the system: arrivals,
  requests, failures, the user's actions, and how long things take when that is not up to the system (an interval on
  an environment transition: the environment picks the moment).
- **Limit the environment as the real one is limited.** By the rules in section 2 an environment without limits wins
  nearly every game: one that can fire again and again in no time keeps the controller from moving, and one that can
  make tokens for ever floods the net. Give it a minimum time between arrivals (an arc interval `[d,inf)` on its
  generator's loop), a budget (a place with as many tokens as failures may happen), or let it act only from places
  that the controller's moves fill.
- **Give the controller its deadlines.** A controller that may wait wins `AG` by doing nothing whenever the
  environment cannot do harm alone. When the system must act within a time, put an invariant on the place it waits in
  or make the transition urgent (`getGuide topic=time`). Make sure the controller cannot stop time to win (section 2):
  every place with an invariant needs a transition that takes its tokens before the bound.
- **One place for the goal or the failure.** Let the moves that reach the goal (or the failure) put a token in a place
  of their own (`Goal`, `Fail`), and ask about that place.
- Components, shared places and shared transitions work as in other nets (`getGuide topic=modelling`); a shared
  transition is controllable or not in every component alike.

## 4. Queries

- A game takes two kinds of query, without nesting, and not negated as a whole:
  - **`AG p`: safety.** The controller can keep `p` true for ever, whatever the environment does:
    `AG stream_requests.Fail <= 0`.
  - **`AF p`: reachability.** The controller can make `p` true at some point, whatever the environment does:
    `AF Disk.Done >= 1`.
- Write them as in an ordinary net with `editQueries`; TAPAAL's query dialog shows `control:` before them. `EF` and
  `EG` are refused. `deadlock` is allowed inside: `AG (!(deadlock) or injection_components.p4_visited >= 1)` says
  that whenever the play stops, `p4_visited` has a token.
- Games are verified without a trace: `getQueryOptions` shows `trace` fixed ("games are verified without a trace").
  They also have no heuristic search and no approximation, and untimed games no net reductions; `getQueryOptions` says
  which options apply.
- **`capacity` counts against the controller.** In a game, a marking with more tokens than the capacity allows (the
  net's tokens plus `capacity`, `getGuide topic=queries`, section 8) counts as a loss for the controller, in `AG` and
  in `AF`. An environment that can make many tokens may then win only because the capacity is too small: when a game
  is not satisfied and tokens can pile up, raise `capacity` with `setQueryOptions` and verify again.

## 5. Reading and explaining the result

- **Satisfied:** the controller has a winning strategy. TAPAAL does not show it: there is no trace and no strategy to
  look at. If the user wants to know how the controller wins, work it out from the net and say that it is your reading
  ("the controller can fire `c` at 3, before `u` can at 4"), then check the claim: change the net so the controller
  can only do what you said (fix the choice, narrow an interval) and verify again.
- **Not satisfied:** the controller has no winning strategy: against whatever it does there is a play, through the
  environment's choices or the controller's forced moves, in which `p` becomes false (`AG`) or is never reached
  (`AF`), possibly because the play stops or the tokens exceed the capacity (section 4). Find that play from section
  2's rules: which transitions the environment fires and when, and where the controller is forced or stuck. Show it with
  `startSimulation`: in the simulator you fire the transitions of
  both players, so you can play the environment's moves against the controller's best ones.
- **Compare with an ordinary copy** (`convertNet` with `game: false`): if `AG p` is satisfied there, every run keeps
  `p`, so the game holds whatever the controller does, and the controller has no real task; if `EF p` is not satisfied
  there, no run reaches `p`, so `AF p` cannot hold in the game.
- **Find what the answer depends on** by changing one thing at a time (a constant, an interval, a transition's owner)
  and verifying again: `game-harddisk`'s query holds for the deadline 17 and fails for 16.
- Report what was verified in the user's words: "the controller can always serve every request in time, whatever the
  requests and the read times are", with the conditions the net assumes (the environment's limits from section 3).
  A satisfied query says the controller **can** win if it follows its strategy, not that the system always works.

## 6. Example nets

- `game-harddisk` (timed): the controller moves a disk head between three tracks and starts the reads (its
  transitions are urgent, so it acts as soon as it can); the environment decides how long head moves and reads take,
  within their intervals, and when the stream asks for the next block of each track. A request that has waited
  exactly `D` time units may be moved to `Fail` by the environment. The query `Never Fail`,
  `AG stream_requests.Fail <= 0`, is satisfied for `D` = 17 and not for `D` = 16, as the net's note says, and at 17
  the controller wins with the disk running: `AG (stream_requests.Fail <= 0 and !(deadlock))` is satisfied too.
- `untimedGame` (untimed): from the paper "Automatic Synthesis of Transiently Correct Network Updates via Petri
  Games". The controller updates three switches, one at a time, in an order it chooses; the environment injects a
  packet at a moment it chooses, after which no more updates happen, and the packet follows the switches' routes as
  they are then. The forwarding transitions (`t_1_2` and the others) are the controller's, but it has no choice among
  them: it must fire them (section 2), so do not make them the environment's. The query `Is p4 visited`,
  `AG (!(deadlock) or injection_components.p4_visited >= 1)`, is satisfied: there is an update order that gets the
  packet to `p4` whenever it is sent.

Open one with `openNet` (`example`) to see how the players are split.

## 7. Common mistakes

- Leaving the environment's transitions controllable: `convertNet` with `game: true` makes every transition
  controllable, so the controller then decides everything and wins too easily. Mark the environment's transitions.
- An environment without limits (loops in no time, unbounded arrivals): the controller can seldom win `AF` or `AG`, and
  the answer says nothing about the real system.
- A controller that wins `AG` by waiting for ever or by stopping time: give it deadlines (section 3) and check that
  the win does not come from doing nothing.
- Expecting the controller to act first: at the same moment the environment may go first. A controller that must
  beat the environment has to act strictly earlier.
- Expecting a trace or a strategy from TAPAAL, or asking `EF` or `EG` of a game.
- Reading "satisfied" as "it always works": it means the controller can make it work.
- Verifying a colored game: no engine does; build it uncolored, or unfold it (`unfoldNet`) when it must stay a game.

## 8. Checklist

- The question is "can we make sure, whatever they do", and the net is a game (`newNet` or `convertNet`).
- Every transition has the right owner; `getModel` shows the environment's as `uncontrollable`.
- The environment is limited as the real one is: no zero-time loops, bounded arrivals and failures.
- The controller has its deadlines, and cannot win by waiting or by stopping time.
- The queries are `AG p` or `AF p` over a goal or failure place, with enough `capacity`.
- The answer is reported as what the controller can make sure of, with the environment's limits, and an explanation
  of how it wins or how the environment wins, checked as section 5 says.
