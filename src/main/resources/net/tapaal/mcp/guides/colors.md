# Colored nets

Read this before you build or change a colored net: color types, variables, markings, arc expressions, guards and
inhibitor arcs. Colors let one place hold tokens that differ (which process, which message, which counter value), so
one transition can stand for many. `editNet` refuses what TAPAAL cannot parse, but several mistakes parse fine and
still say something other than what was meant; this guide names them.

The examples use these declarations:

| Declaration | `editNet` operation |
|---|---|
| `Col = {red, green, blue}` | `addColorType {name: "Col", colors: ["red", "green", "blue"]}` |
| `Num = {1..4}` | `addColorType {name: "Num", range: [1, 4]}` |
| `Pair = <Col, Num>` | `addColorType {name: "Pair", product: ["Col", "Num"]}` |
| `x`, `y` in `Col`, `n` in `Num` | `addVariable {name: "x", type: "Col"}`, and so on |

## 1. Making a net colored

- `newNet` with `colored: true` makes a colored net, `convertNet` with `colored: true` turns the selected net into
  one ("every place has the color type dot"). Both can be timed or untimed.
- Places without a color type have the type `dot`: plain tokens, given with `tokens` as in an uncolored net.
- `unfoldNet` opens an equivalent net without colors in a new tab, to see what the colors stand for.
- Use colors when several parts behave alike and differ only by identity. When the parts behave differently, use
  components instead (layout guide, section 8).

## 2. Color types

- An enumeration lists its colors: `colors: ["red", "green", "blue"]`.
- A range is the whole numbers from one bound to another: `range: [1, 4]` gives the colors 1, 2, 3 and 4.
- A product combines color types; its colors are tuples like `(red, 2)`. Its parts must be enumerations or ranges.
- The order matters. `<`, `<=`, `>` and `>=` compare positions in the declared order (red < green < blue), and
  `++` and `--` step to the next and previous color: `x++`, `n--`.
- `++` and `--` wrap around: `blue++` is red, and `1--` is 4 in `Num`. A counter that must stop needs a guard,
  like `n < 4` on the transition that does `n++`.
- Names of color types, enumeration colors, variables and constants must all differ: `addVariable` refuses the
  variable `red`. The numbers of two ranges may overlap: `{1..4}` and `{3..6}` can both have the color 3.
- `updateColorType` changes a type, `deleteColorType` is refused while a place, variable or other type uses it.

## 3. Variables

- A variable ranges over one enumeration or range type. It cannot range over a product: to take a tuple apart, write
  the tuple with variables for its parts, like `1'(x, n)` (section 5).
- A transition fires with a binding: one color for each variable on its arcs and guard. The same variable on two
  arcs of one transition is the same color: `1'x` in and `1'x` out moves a token and keeps its color.
- Two different variables may bind the same color, unless a guard says otherwise (`x != y`).
- A variable only on output arcs is a free choice: the transition can fire with every color of its type there. Use
  it for a nondeterministic choice; when you mean a specific color, write the color.
- A variable only in the guard is also a free choice, limited by the guard.

## 4. Markings

- A place takes `type` and `marking` together: `addPlace {name: "Queue", type: "Col", marking: "2'red + 1'blue"}`.
- A marking is a sum of terms `number'color`: `2'red + 1'blue`, `3'2` (three tokens of color 2 in `Num`),
  `1'(red, 3)` in `Pair`.
- `1'Col.all` is one token of every color. In a product, a part may be all colors: `1'(red, Num.all)` is
  `(red, 1)`, `(red, 2)`, `(red, 3)` and `(red, 4)`.
- A marking has colors only: no variables, no `-`, no `2*(...)`.
- In timed nets a token can have an age: `1'red@2` (whole numbers, as the time guide says).
- A colored place refuses `tokens`; a `dot` place takes `tokens`, as in an uncolored net.
- Changing a place's `type` rewrites the arcs of the place to the first color of the new type (`1'` of it; a
  transport arc keeps its number, an inhibitor arc its weight, one without expression stays so), and its marking
  becomes empty, as TAPAAL's place editor does. The answer lists every arc it changed: give them their
  expressions again in the same call.

## 5. Arc expressions

An arc's `expression` says which tokens it takes or puts: always as terms `number'color`, never a bare color or
variable.

- `1'x`: one token of the color bound to `x`. `2'x`: two tokens of that color.
- `1'red`: one red token, whatever the binding.
- `1'x + 1'y`: two tokens, of the colors of `x` and of `y` (the same color if both bind it).
- `2*(1'x + 1'red)`: the sum, twice.
- `1'x++`: the next color after `x`'s.
- `1'(x, n)`: a tuple of a product type; on an input arc it binds both variables, `1'(x, n++)` on an output arc
  puts the tuple back with the next number.
- `1'Col.all`: one token of every color of the place's type.
- `1'dot`: a plain token, for places of type `dot`. Several plain tokens: `3'dot`.
- Transport arcs (timed nets): `1'x -> 1'x`, the input side, then the output side, with the same number of tokens.
- Every arc in a colored net counts its tokens in its expression, so `editNet` refuses `weight` on input, output and
  transport arcs (TAPAAL's arc editor has no weight there either). Write `2'red` or `2'dot`.
- Give every arc of a colored place its expression. An arc added without one gets `1'` and the first color of the
  place's type, which is rarely what was meant.

## 6. Inhibitor arcs

An inhibitor arc in a colored net names one color, or all colors, and its weight is how many tokens of it block the
transition, as TAPAAL's arc editor has it (a weight and one color, or Any).

- `expression: "2'red"`: the transition is blocked while the place has 2 or more red tokens. `editNet` keeps this as
  weight 2 and color red; `weight: 2, expression: "1'red"` is the same. The engines read the weight; `editNet` sets
  the expression's number to it when you set either.
- `expression: "1'blue"` alone changes the color and keeps the weight.
- `expression: "3'Col.all"`: blocked while the place has 3 or more tokens of any colors together.
- No expression: blocked while the place has as many tokens of any colors as the weight.
- Refused: variables (`1'x`), several colors (`1'red + 1'blue`), and a weight that disagrees with the expression's
  number. To block on several colors, use one inhibitor arc per color.

## 7. Guards

A transition's `guard` limits its bindings; `""` removes it.

- Comparisons `=` (or `==`), `!=`, `<`, `<=`, `>`, `>=`: `x = red`, `x != y`, `n < 4`, `x++ = y`.
- Combine them with `and` (`&&`), `or` (`||`) and `not(...)` (`!(...)`): `x = red and y != blue`,
  `x = red or x = blue`, `not(x = green)`.
- Every comparison needs a variable: `red = blue` is refused.
- Both sides have the same color type: `x = 2` is refused (`x` is in `Col`). A number or color compares in the type
  of the variable on the other side, so `n = 3` means the 3 of `Num` even when another range also has a 3.
- No tuples, products or `.all` in guards: compare the parts. To test a `Pair` token, take it with `1'(x, n)` and
  write the guard on `x` and `n`.

## 8. Time and colors

Timed colored nets have everything above plus time, as the time guide explains.

- `colorInvariants` on places and `colorIntervals` on input and transport arcs give a color its own invariant or
  interval: `colorInvariants: [{color: "red", invariant: "<= 3"}]`, `colorIntervals: [{color: "(red, 2)",
  interval: "[0,5]"}]`. Each call replaces the whole list; `[]` clears it.
- Changing a place's type drops these from its arcs too (section 4).

## 9. Queries, simulation and verification

- A query can count one color of a place: `EF Network.Queue.red >= 2`, `EF Network.Store.(red, 3) >= 1`. The place
  alone counts all its tokens: `EF Network.Queue >= 2`. `editQueries` refuses colors the place's type does not have.
  The queries guide explains the rest.
- `fire` takes a binding, like `binding: {"x": "red", "n": 2}`; without one TAPAAL picks a valid binding. The
  simulator lists the valid bindings of every enabled transition: check them when a transition does not fire.
- verifypn verifies untimed colored nets, verifydtapn and verifytapn timed ones. verifypn and verifydtapn show their
  traces on the colored net by default, verifytapn on the unfolded net.
- An unexpected result often comes from a binding you did not mean: a free variable (section 3), a wrapped `++`, or
  an expression added without color. Fire the transition in the simulator and read the bindings it offers.

## 10. Patterns

- **Identities**: many alike processes as one net. A range type `Id = {1..5}`, places of type `Id` with
  `1'Id.all`, and `1'i` on both arcs of a step (variable `i` in `Id`) keeps each process's token its own.
- **Routing**: send a token where its color says, with one transition per route and guards like `x = red`
  and `x != red`.
- **Pairing**: `1'x` from two places with the same variable takes tokens of the same color together, like a
  request and its reply.
- **Records**: a product type holds two facts about one token: `1'(x, n)` in, `1'(x, n++)` out keeps the
  color and counts up (with a guard `n < 4` to stop).
- **Exclusion**: one `dot` place with `1'dot` gives one process at a time the critical section; with `1'Col.all`
  and `1'x` in and out, each color has its own lock.

## 11. Common mistakes

- Wrong: `x` as an arc expression. Write `1'x`.
- Wrong: `weight: 2` on an input or output arc. Write `2'x`.
- Wrong: `3'red` on an inhibitor arc meant as "any red token". It means 3 or more; write `1'red`.
- A variable only on an output arc, meant as the input's color: use the same variable on both arcs.
- Changing a place's type and not giving its arcs new expressions (section 4).
- `++` on the last color meant to stop: it wraps to the first.
- Comparing a product in a guard: compare its parts.

## 12. Final checklist

- Every colored place has a type and the marking you meant; `getComponent` shows both.
- Every arc of a colored place has an expression with the counts in it, and no weight.
- Every variable on an output arc is bound by an input arc or a guard, unless the free choice is intended.
- Every inhibitor arc names one color or all colors, with the weight as its threshold.
- Guards compare variables, in their own types.
- Fire the main transitions in the simulator and check the bindings they offer before you verify.
