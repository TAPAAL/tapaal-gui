# Drawing a net in TAPAAL

Read this before you build a net or change its layout. A net is read by people: its drawing should show the structure
of the model at a glance, look like the nets TAPAAL users draw (the shipped example nets), and need no tidying by hand.

## 1. Units and the grid

- Coordinates are canvas pixels at 100% zoom; x grows to the right, y grows downwards.
- A place or transition is 30 × 30. Its (x, y) is its top-left corner, so its centre is at (x + 15, y + 15).
- TAPAAL's grid is 15 pixels by default (the user can switch it to 7.5, 30 or off). Put every x, y and bend point on the
  grid (15 by default); editNet puts points on the user's grid and says when it moved them. The places and transitions
  of all shipped example nets but one are on the 15 grid (their bend points often are not; put yours on it anyway).
- Leave a margin of about 60 from the top and left edges of the canvas, as `improveLayout` does: a label that sticks out
  above or left of the edge is not shown.

## 2. Overall structure

- Choose one main direction for the flow of tokens: **left to right** (most common) or **top to bottom**. Keep it for
  the whole component.
- Along the flow, places and transitions alternate: place, transition, place, ...
- The initially marked places (where a process starts) come first, at the left or top; final places come last.
- What happens in parallel is drawn side by side, in parallel rows (or columns). What is a choice branches out and
  meets again.
- A process that repeats is drawn as a cycle: the main path in a straight line, and one arc going back to the start.

## 3. Spacing

- Between neighbouring elements along a row (centre to centre): **90 to 210**, most often 120 or 90 in the example nets;
  `improveLayout` uses 120 between columns.
- Between neighbours in a column, and between parallel rows: **90** (the most common in the example nets, and what
  `improveLayout` uses), up to 150.
- Keep two elements at least **60** apart, as `improveLayout` does: closer leaves no room for the name label and the
  arc between them.
- Leave more room where an arc carries a long label (an interval like `[0,inf)`, a weight, or a colour expression),
  so the label fits beside the arc and does not touch the elements.
- Keep the spacing even: alike gaps make the structure readable.

## 4. Common shapes

The examples are left to right and give (x, y) of the top-left corners.

- **Sequence:** one row at the same y: `p0 (60,120)`, `t0 (180,120)`, `p1 (300,120)`, `t1 (420,120)`.
- **Choice** (one place, several transitions take its token): the transitions are stacked to the right of the place,
  one above the other, 90 apart: `p (60,165)`, `t_a (180,120)`, `t_b (180,210)`.
- **Fork and join:** a transition with several output places puts them one above the other, 90 apart. They run in
  parallel rows until a transition joins them.
- **Loop back to the start:** keep the main path straight, and route the arc from the last transition back to the first
  place above or below the row with two bend points, at least 45 away from the row. Never let it run back through the
  elements of the row.
- **Self-loop** (an arc from a place to a transition, and one back): two straight arcs between the same two elements lie on
  top of each other. Bend them apart, so both stay visible: the example nets bend one or both arcs of almost every such
  pair, typically 20 to 60 from the straight line, and on opposite sides when both are bent.
- **A resource shared by several processes** (a lock, a printer, a buffer): draw the processes as parallel rows and
  put the resource place between them, at the height of the transitions that take and return it.
- **Alike processes are drawn alike:** two instances of the same behaviour get the same shape, mirrored or shifted,
  so the reader sees at once that they are the same.

## 5. Arcs

- Prefer straight arcs. In the example nets about four arcs in five are straight. Bend points are for routing around
  elements, for loops and for arcs going back.
- Bend points (`bends` in an editNet `update` of the arc; `addArc` takes none) go on the grid. Use as few as needed; right angles or 45° steps read best.
- `curvedEnd` and curved points (`curved` in a bend) draw a smooth curve; use them for long arcs going back, as the
  workflow examples and `shortest-path` do.
- An arc never runs through a place, a transition or a label.
- Cross as few arcs as possible. Reordering the elements of a column usually removes crossings, and `improveLayout`
  does it for a first arrangement.
- An inhibitor arc must stay clearly visible as one: give it its own straight line, not hidden along another arc.
- A transport arc is drawn as two halves (place to transition, and transition to place). Draw the two halves in one
  line through the transition, so the reader sees the token travel through it.

## 6. Labels

- A name label's default position is (-5, 35) from the element's (x, y): beside its lower left corner, ending 5 pixels
  left of it. It is the most common position in the example nets, but with the grid on TAPAAL moves it onto the element's
  edge. So `improveLayout`, and `editNet` for a new place or transition given no nameOffsetX or nameOffsetY, put a name
  label centred above its element, or below when there is more room; beside it or at a corner only when both are taken.
  An offset you give is kept. Where a label would overlap something, move it to the side where there is room,
  consistently for alike elements.
- Leave a few pixels between a name label and its element: about 6, as `improveLayout` does, and at least 3 (closer, the
  label touches it). Keep it close: at most about 12, never over 20 (further, it no longer reads as the element's).
  Beside a corner, keep it as close on both axes, not far off diagonally. With the grid on, TAPAAL moves a label to the
  nearest grid point: at 15, a label below an element ends up 4 pixels under it, and one above it either touches it or
  is 15 away, which is close enough (`improveLayout` puts it there).
- Prefer a name label above or below its element to one beside it. TAPAAL anchors a label at its right end, so zoomed
  out, where text is relatively wider, a label right of its element grows towards it: give a label on the right a gap
  of at least 8.
- An arc's label (its interval, weight or expression) is drawn at the middle of the arc; its offset is (0, 0) by
  default, and the example nets keep it for almost every arc. At (0, 0) the label ends at the arc's middle and lies up
  and to the left of it: its text ends only about 2 pixels from an upright arc or one rising to the right, close enough
  to touch it, lies on a level arc (the feet of brackets reach the line), and an arc falling to the right runs through
  it. A label whose text ends in a space (a weight such as `2x `) ends a few pixels further from the middle.
- Put an arc's label beside its arc, about 3 pixels from it: never touching it (its text closer than 2.5 pixels to the
  line) and never across it. For an arc falling to the right, below left of its middle or above right of it, on the side
  with nothing on it (the arc's nameOffsetX and nameOffsetY). `improveLayout`, and `editNet` for a new arc given no
  offset, keep (0, 0) only where the text neither touches the arc nor is crossed by it, and nothing else is under it.
- Keep an arc's label at its arc: a label more than 15 pixels from its arc no longer reads as its, and a long or
  curved arc's label belongs beside the arc's middle, not off to one side of the drawing.
- A place's invariant (such as `Inv: <= 5`) is shown in its name label, under the name, so that label is taller: leave
  room for it below the place.
- Give elements short names that say what they mean (`idle`, `waiting`, `critical`, `send`, `ack`). Hide names that add
  nothing (`showName: false`), for example of transitions whose role is clear from their places.
- Every editing answer ends with layout warnings: labels overlapping arcs, elements or other labels, a name label
  touching its element or far from it, an arc's label across its own arc, touching it or far from it, and anything
  outside the canvas. Fix them all.

## 7. Transitions

- A transition's bar is vertical at angle 0, which fits a flow from left to right. In a flow from top to bottom, turn it
  by 90 (or 270), so the bar lies across the flow (`angle` in editNet, in steps of 45).
- Give all transitions of one component the same orientation, unless one has a reason to differ (an arc going back
  diagonally).

## 8. When to split the net into components

This is a rule, not a suggestion. Split the net into several components, connected by shared places and shared
transitions, when either:

- **the net is too large to fit on one screen** at 100% zoom: TAPAAL's window opens at 80% of the screen with side
  panels beside the canvas, so on a usual laptop screen roughly 1000 × 600 of canvas is visible; or
- **it naturally consists of logically different parts**: several processes, resources, roles, a controller and its
  environment, a sender, a channel and a receiver.

How to split:

- Make one component per logical part, and name it after that part (`Train`, `Gate`, `Controller`).
- A resource, a buffer or a channel that several parts use becomes a **shared place** (`share` in editNet).
- An action that several parts take together (a synchronisation) becomes a **shared transition**.
- Lay out each component on its own, so it can be read without the others, following sections 1 to 7.
- Put a shared place or transition in a similar position in every component that uses it, and give the components
  the same direction of flow.
- After splitting, check that the net still behaves as before: verify the same queries again, or open the composed net
  with `mergeComponents` to inspect it.

Do not split a small net that models one process: it stays one component. The example nets
`alternating-bit-protocol-components` (sender, receiver and two channels) and `train-level-crossing` show components
connected by shared elements.

## 9. Notes

- A note explains the model: what a part stands for, an assumption, what a query checks. Keep it short.
- Put notes beside the net, in free space, never over elements, arcs or labels, and inside the canvas.
- The example nets' notes are mostly 100 to 400 wide; let the text wrap instead of making a note very wide.

## 10. Working method

1. On a net that is already drawn, start by reading `getComponent` (format `layout`): it ends with "Layout problems
   now", every problem of the drawing as it is, including those that were there before you came. An editing answer's
   layout warnings cover only what that edit laid out, and a line says how many other problems the component has.
2. Build the structure with `editNet`, many operations in one call.
3. Get a first arrangement with `improveLayout`, if the elements were placed without coordinates.
4. Refine it by hand: the main flow straight, alike parts alike, loops and resources placed as in section 4. Set x, y,
   angles, bends and label offsets with `editNet` update operations.
5. Read the result back with `getComponent` (format `layout`) and check the coordinates against this guide.
6. Fix every layout warning in the editing answer, and finish when getComponent's "Layout problems now" is none, or
   holds only problems the user wants kept.
7. Show the result with `setView` (fit), and describe it to the user by the names on the canvas.

When asked to improve the labels, check the arc labels (intervals, weights, expressions) too, not only the name
labels: an arc's label at (0, 0) often lies across a falling arc or touches a level one. `improveLayout` with
`labelsOnly: true` places every name and arc label of a component by the rules of section 6 and moves no element.

## 11. Final checklist

Before you say the drawing is done, check that:

- every x, y and bend point is on the grid (15 by default), and nothing is above or left of the canvas edge;
- the flow runs in one direction per component, places and transitions alternate, and the start is first;
- neighbours along a row are 90 to 210 apart, parallel rows about 90, spaced evenly, and no two elements are closer than 60;
- no arc runs through an element or a label, and arcs cross as little as possible;
- no label overlaps an arc, an element or another label, each name label is a few pixels from its element, and each
  arc's label is beside its arc, not across it (no layout warnings are left);
- alike parts are drawn alike, and all transitions of a component have the same orientation;
- a net larger than one screen, or made of logically different parts, is split into components connected by shared
  places and transitions;
- notes are beside the net, not over it.
