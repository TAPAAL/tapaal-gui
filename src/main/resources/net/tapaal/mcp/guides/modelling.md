# Modelling with Petri nets

Read this before you turn a description (a protocol, a workflow, a system with users and resources) into a net, or
add behavior to one. It says what places, transitions and tokens stand for, gives the building blocks most models are
made of, and says when and how to split a model into components. How to draw the net is in `getGuide topic=layout`;
time, colors and queries have their own guides (`topic=time`, `topic=colors`, `topic=queries`).

## 1. From a description to a net

Read the description for four things, and write them down before you add any element:

- **Who acts:** the processes, users, machines or roles. Each becomes a component (section 6); for many alike ones
  see section 3, "Many alike processes".
- **States:** where each actor can be (idle, waiting, working, done). Each state is a place. A process is in a state
  when the place holds its token.
- **Actions:** what moves an actor from one state to another (start, send, receive, release). Each action is a
  transition, with an input arc from each state or resource it needs and an output arc to each it produces.
- **Things that are counted or shared:** resources, messages, items in a buffer, free slots. Each kind is a place, and
  its tokens are the things.

Then the initial marking: one token in the start place of every actor, and the resources that exist at the start
(`tokens` in `addPlace`; in a colored net `marking`, like `3'dot`). A place's name says what a token there means: `Idle`, `Waiting`, `Forks`, `FreeSlots`, not
`P1` or `state2`.

## 2. Which kind of net

Start with the simplest kind that can say what matters, and change with `convertNet` only when needed:

- **Untimed (P/T net):** the order of actions matters, not how long they take.
- **Timed (timed-arc Petri net):** durations, deadlines, timeouts or periods matter (`getGuide topic=time`).
- **Colored:** tokens carry data or identities: which process, which message, a counter (`getGuide topic=colors`).
- **Game:** some transitions belong to an environment the controller cannot choose (`controllable: false` on
  `addTransition` or `update`); a timed or untimed game net (`getGuide topic=games`).
- **Stochastic:** delays follow probability distributions and the question is "how likely" (SMC queries); a
  stochastic net is timed and not a game (`getGuide topic=stochastic`).

`newNet` creates an empty net with the flags `timed` (default true: give `timed: false` for an untimed net), `game`,
`colored` and `stochastic`; `convertNet` opens a copy of the user's net as another kind in a new tab.

The kind limits the queries and engines (`getGuide topic=queries`, section 2): LTL and HyperLTL only in untimed nets,
games only `AG` and `AF`, stochastic nets only SMC queries, and a timed net with strict interval bounds and also
weights, urgent transitions or `deadlock` queries has no engine (`getGuide topic=time`, section 10). Choose the kind
with the properties the user wants in mind.

## 3. Building blocks

Names in these sketches are only examples. Each block is a few places, transitions and arcs; real models combine
them.

- **Sequence:** `Idle -> Start -> Working -> Finish -> Done`: one place per state, one transition per step.
- **Repeat:** the last transition puts the token back in the first place (`Finish` outputs to `Idle`), so the
  process can run again. Without it, the process runs once.
- **Choice:** one place, several transitions taking its token (`Waiting` to `Accept` or `Reject`). Exactly one of
  them fires. To make the choice depend on something, give each transition an extra input from the place that
  enables it (or a guard in a colored net).
- **Fork and join (parallel work):** a transition with several output places starts parallel branches; a transition
  with an input from the last place of each branch waits for all of them.
- **Synchronisation of two processes:** a transition with an input from a place of each process moves both at once
  (a handshake). When the processes are in different components, make it a shared transition (section 6).
- **Mutual exclusion (a lock):** a place `Lock` with 1 token. `Enter` takes the lock token together with the
  process's token; `Leave` gives it back. At most one process is between Enter and Leave:
  `AG Mutex.CS_A + Mutex.CS_B <= 1`. Forgetting the arc that gives the token back is the most common mistake.
- **Resource pool:** like a lock with n tokens (`Machines` with 3 tokens): at most n users at a time.
- **Bounded buffer:** two places, `Items` (0 tokens) and `FreeSlots` (n tokens). `Put` takes a free slot and adds an
  item; `Get` takes an item and gives a free slot back. `Items + FreeSlots` stays n, so the buffer never holds more
  than n: `AG Buffer.Items <= 3` for n = 3. Without `FreeSlots` the buffer, and the net, is unbounded.
- **Producer and consumer:** a producer cycle putting items into a buffer, and a consumer cycle taking them out
  (`producer-consumer`).
- **Message channel:** a place between sender and receiver; `Send` puts a message token, `Receive` takes it. A lossy
  channel has an extra transition `Lose` that takes the message and puts nothing (`alternating-bit-protocol`).
- **Request and reply:** a request place to the server and a reply place back; the client waits in `AwaitReply`
  until it takes the reply.
- **Test without taking:** an input arc and an output arc between the same place and transition (a self-loop) check
  that the place has a token and leave it there. In a timed net that restarts the token's age; use a transport arc
  from the place back to itself to keep it (`getGuide topic=time`, section 5).
- **Test for absence:** an inhibitor arc from a place blocks the transition while the place has at least the arc's
  weight in tokens (weight 1: while it is not empty). Use it for "only if no one is waiting", or to give one
  transition priority over another: an inhibitor arc from the place that enables the important one.
- **Counting:** a place whose tokens count events (`Served`); a weighted arc takes or adds several at once
  (`weight: 3`; in a colored net the count is in the arc expression, like `3'dot`). A counter that only grows makes the net unbounded: bound it with a complementary place, like the
  bounded buffer, or count in a colored range type.
- **Many alike processes:** choose by what the queries must tell apart:
  - the queries do not name single instances ("at most 2 machines in repair"): one copy of the process with n tokens
    in its start place, each token one instance;
  - they do ("machine 1 is repaired again"), and there are two or three instances: one component per instance,
    drawn alike, with shared places for what they share (a technician, a lock);
  - they do, and there are more, or the instances only differ by an id: a colored net with one color per instance
    (`philosophers`; `getGuide topic=colors`, "Identities").
- **Monitor:** places that only record that something happened (`Error`, `Missed`, `Collision`) make a property a
  simple query: `AG Monitor.Error = 0`. They must not change the behavior, and must stay bounded: mark a monitor once (an output arc from a transition
  that fires once, or with a 1-token flag place as input), not on every repetition.

## 4. The environment and the initial marking

- A net is closed: users, arrivals and failures that the system reacts to must be modelled too, usually as a
  component of their own (`Environment`, `Users`, `Trains`).
- Arrivals: a fixed number of tokens in a start place (5 trains), or a transition that creates tokens without
  input. The second makes the net unbounded: verification then explores only up to `capacity` extra tokens
  (`getGuide topic=queries`). Prefer a fixed number, or a generator limited by a place of tickets.
- Failures: a transition that moves a process or a message to a failed state (lossy channel, machine breakdown), so
  the queries can ask how the system copes.
- End states: give a process that should finish a final place (`Done`). A deadlock there is the intended end, and
  queries then exclude it (`AG (!(deadlock) or Flow.Done = 1)`).

## 5. Making properties checkable

Build the net so the properties the user cares about are simple queries:

- Each situation a property speaks of is a place or a sum of places: "both in the critical section" is
  `AG Mutex.CS_A + Mutex.CS_B <= 1`, "the order was delivered" is `EF Shop.Delivered = 1`.
- A property about an event is easier with a monitor place (section 3) than with a combination of states.
- Keep the net bounded where you can (complementary places, a fixed number of actors): every answer is then exact.
- "It will happen again" is LTL, not CTL: `A G F Shop.Working1 = 1` says every run comes back to Working1 again and
  again, and `A G (!(Shop.Broken1 = 1) or F (Shop.Working1 = 1))` that every breakdown is followed by work again. When
  they fail, the trace shows why. CTL `AG (EF Shop.Working1 = 1)` says only that it can still happen, and gives no
  trace. Nets have no fairness, so "will" often fails by starvation: with two machines and one technician, the
  trace shows machine 2 getting the technician forever while machine 1 waits. Report that, and ask the user whether
  the model should prevent it (a queue or turns) or whether "can" is what they meant.
- After building, verify a simple reachability query for every important state (`EF Shop.Delivered >= 1`): a place
  that can never be marked is usually a modelling mistake (`getGuide topic=debugging`).

## 6. Components and shared elements

When to split is a rule in `getGuide topic=layout`, section 8: a net too large for one screen, or made of logically
different parts, becomes several components. What sharing means:

- A **shared place** is one place that appears in several components: all of them see and change the same tokens.
  Use it for what the parts have in common: a channel between sender and receiver, a lock, a buffer.
- A **shared transition** fires in every active component it appears in at the same moment, and is enabled only when
  it is enabled in each of them. Use it for an action the parts take together: a handshake, a sensor that both the
  train and the traffic light react to (`SensorActivation` in `train-level-crossing`).
- `editNet` `share` makes a place or transition shared: places (or transitions) of the same name in the other
  components join it, and `sharedName` joins an existing shared one of that name (or names the new shared one). A
  place that joins an existing shared place loses its own tokens: set the marking on the shared place. Elements of
  the same name in different components that are not shared are different elements with their own tokens.
- An arc cannot connect a shared place with a shared transition: TAPAAL refuses it. Connect a shared place to a
  component's own transitions, and a shared transition to a component's own places.
- Name a shared element after its common role (`MediumA`, `SensorActivation`), and name the components after their
  parts (`Sender`, `Receiver`, `Controller`).
- Alternative versions of a part can be components side by side, with only one active (`active` in `editNet`
  `update`): `alternating-bit-protocol-components` has `MediumLossy` active and `MediumNonLossy` inactive, so the
  user can switch the channel and verify again. Queries on an inactive component become inactive too.
- `mergeComponents` opens the composed net of the active components in a new tab, to check how the parts fit.

## 7. Working method

1. Write down the actors, states, actions, shared things and the initial marking (section 1), and the properties the
   user wants checked. Ask the user (`askUser`) where the description leaves a real choice open.
2. Build one actor at a time with `editNet` (one call per actor), each in its component, drawn as the layout guide
   says.
3. Connect the actors with shared places and transitions.
4. Fix the problems each `editNet` answer ends with (`checkSyntax` checks the whole net again at the end), then
   check that each important state is reachable and that nothing deadlocks unexpectedly, by queries (`EF`,
   `AG !(deadlock)`) or a few `randomSteps` in the simulator.
5. Read `getGuide topic=queries` before you write the queries (no `->`; LTL for "will happen again", section 5),
   then add the user's properties as queries and verify them; explain the results (`getGuide topic=debugging`).

## 8. Common mistakes

- A resource taken and never given back: every `Enter` needs its `Leave` returning the lock token.
- A flag place that gets two tokens: a place meant as yes/no (`Open`) must never receive a second token; pair it
  with its opposite (`Open` and `Closed`, exactly one token between them).
- An unbounded net by accident: a transition without inputs, or a cycle that puts back more than it takes.
- Copying a process n times where n tokens in one copy would do (section 3, "Many alike processes").
- Naming a component or place like an LTL operator (`F`, `G`, `X`, `U`, `A`, `E`): an LTL query cannot name it.
- A choice where parallel work was meant, or the other way round: a choice takes one token for one transition, a
  fork puts tokens in several places.
- A self-loop in a timed net that should not restart the token's age (use a transport arc).
- Two places with the same name in different components, meant to be one: share them.
- Modelling everything in one component when the description has clearly separate parts.

## 9. Final checklist

Before you hand the model to the user, check that:

- every actor, state, action and shared thing of the description is in the net, with names the user would use;
- the initial marking is right: one token per actor in its start place, and the resources that exist;
- every taken resource is given back, every flag place holds at most one token, and the net is bounded unless
  growth is intended;
- separate parts are separate components, connected by shared places and transitions;
- `checkSyntax` reports no problems, each important state is reachable, and no unexpected deadlock exists;
- the user's properties are queries, verified, and explained.
