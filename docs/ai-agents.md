# Working with AI agents in TAPAAL

TAPAAL can let an AI agent such as Claude Code, Codex or Gemini CLI work on the net you have open. You ask in plain
words ("why does query 3 fail?", "add a timeout to the sender"), and the agent reads, edits, verifies and simulates the
net in TAPAAL while you watch. Every change it makes is one step you can undo with Ctrl+Z (⌘Z on macOS).

The feature is off until you turn it on, and it accepts connections only from your own computer.

Two terms appear below:

- **MCP** (Model Context Protocol) is how an agent calls TAPAAL's tools. TAPAAL runs a small MCP server, called the
  *agent endpoint*, inside the GUI.
- **ACP** (Agent Client Protocol) is how TAPAAL's own chat panel talks to an agent program. You need it only if you
  want to chat with the agent inside TAPAAL instead of in a terminal.

## What an agent can do

An agent in a terminal or another MCP client always works on the net in the **selected tab**. In TAPAAL's chat
panel each net has its own conversation, which works on that net (see [One conversation per net](#one-conversation-per-net)).
It can:

- **Read** the net: components, places, transitions, arcs, queries, constants, color types, the drawing, and the net
  statistics. It can also check the net for the problems TAPAAL itself reports.
- **Edit** the net and its queries: add, change, delete, share and lay out elements, edit query text and verification
  options, import MCC XML queries, and replace a whole component or model. Each edit is all or nothing and becomes
  **one undo step**. The agent also has its own undo and redo, which take back only its own edits, never yours.
- **Verify** queries with TAPAAL's engines, read the results and traces, check boundedness, run the workflow analysis,
  and run batch processing on model files. Engine runs show no dialogs.
- **Simulate**: start the simulator, fire transitions, delay, take random steps, go to a step, and load a verification
  trace into the simulator while you watch. A colored net's trace that the engine made on the unfolded net (the query's
  "Show trace in unfolded net") opens, as in TAPAAL, with the unfolded net in a new tab, which then has its own chat
  conversation; with "Show trace in original net" (the default) it plays in the colored net itself.
- **Read papers**: the text and figures of a PDF it downloaded, for instance to model a protocol described there.
- **Explain**: put numbered badges ("highlights") with notes on elements, components, queries and parts of query
  text, zoom, fit the net to the window, and bring an element into view.
- **Open, convert, merge and unfold nets**: open a shipped example or a file, create a new net, switch and close tabs,
  convert a net to another type (timed, colored, game, stochastic), merge the active components, and unfold a colored
  net. Converted, merged and unfolded nets open in **new, unsaved tabs**; the original is not changed.

## What an agent can never do through TAPAAL

- **It cannot save, save as or export to a file.** TAPAAL's tools never write, create or overwrite your files.
  Exports (TikZ, PNML, XML queries) and traces come back to the agent as text, which you can paste and save yourself.
- **It cannot close a tab with unsaved changes**, or one whose chat conversation is not saved. It may close an
  untouched tab it opened itself.
- It may *read* files you point it to: nets, MCC query files, trace files and batch models. It may also
  read PDFs it downloaded itself.

**You** save. When you save a net the agent opened from a file, TAPAAL first asks
"Save a net the AI agent opened" and names the file, with the choices Save, Save As… and Cancel (and Don't Save when
you close the tab). A tab the agent opened shows "Opened by the AI agent from …" in its tooltip.

The agent program itself (Claude Code, Codex, Gemini CLI) may have its own tools for files and shell commands. Those are
outside TAPAAL's tools. In a terminal, the agent's own permission settings decide what it may do. In TAPAAL's chat
panel, TAPAAL refuses them by default (see [Safety in the chat panel](#safety-in-the-chat-panel)).

## Turn it on

1. Open **Tools > Connect an AI agent**.
2. Tick **Let AI agents connect**. The status changes to "Running at http://127.0.0.1:7347/mcp".
3. Optionally change the **Port** (default `7347`) and press **Apply**.

The endpoint stays on across restarts of TAPAAL until you untick the box.

### The token

TAPAAL makes a random **token** the first time and keeps it in its preferences. Every agent must send it, so a
program that does not know the token cannot use TAPAAL's tools.

- Treat the token like a password: anyone with it can change the nets open in your TAPAAL. Do not paste it into chats,
  issues or screenshots.
- The dialog hides it ("••••••••") unless you tick **Show token**, and hides it again when you close the dialog.
  **Copy** always copies the real token.
- **Regenerate token…** makes a new one. Agents set up with the old token are refused until you connect them again.
  The same is true after you change the port.
- **Tools > Clear all preferences** also clears the token and turns the endpoint off.

**Test connection** checks that TAPAAL answers on its port with its token. It does not check the agent's own setup.

## Connect your agent

In the same dialog, choose your agent under **Agent**. The dialog shows what to do and a command or configuration
snippet with the current port and token. Press **Copy** and use it as described:

| Agent | What the dialog asks you to do |
|---|---|
| Claude Code | Run the command once in a terminal. It connects Claude Code in every folder (`--scope user`). |
| Codex CLI | Add the server to `~/.codex/config.toml`, replacing any `[mcp_servers.tapaal]` entry there (or run `codex mcp remove tapaal` first). `/mcp` in Codex shows whether it connected. |
| Gemini CLI | Add the server to `mcpServers` in `~/.gemini/settings.json` (or `.gemini/settings.json` in a project). `/mcp` in Gemini shows whether it connected. |
| Cursor | Add the server to `mcpServers` in `~/.cursor/mcp.json` (or `.cursor/mcp.json` in a project), then restart Cursor. |
| VS Code | Add the server to `.vscode/mcp.json` in your workspace (or run *MCP: Open User Configuration*), then start it from the file or the MCP servers view. |
| Other MCP client | Add an HTTP (streamable) MCP server named `tapaal` with the URL and header shown. |

For Claude Code the command has this form (copy the real one from the dialog; `YOUR-TOKEN` is a placeholder):

```bash
claude mcp add --scope user --transport http tapaal http://127.0.0.1:7347/mcp --header "Authorization: Bearer YOUR-TOKEN"
```

Any other client needs the same two things: the URL `http://127.0.0.1:<port>/mcp` and the header
`Authorization: Bearer <token>`.

You connect an agent once. After a new token or port, connect it again (in Claude Code:
`claude mcp remove --scope user tapaal`, then the new command, then `/mcp`).

## Run the agent

Open the agent with **Tools > Open AI agent**, ⇧⌘T on macOS or Ctrl+Shift+T elsewhere. The button
**Open AI agent** in the Connect dialog does the same. Under **Run the agent** you choose where:

- **In a terminal** (the default): TAPAAL opens your system's terminal in the open net's folder (or your home folder
  for a net never saved) and starts `claude`, `codex` or `gemini` there. For Cursor and VS Code it opens only the
  terminal. When the agent ends normally, the terminal closes. The agent must have been connected once as above.
- **In TAPAAL's chat panel**: TAPAAL starts the agent itself and you chat with it inside TAPAAL. While the chat is open, the same shortcut closes it, as its Close does; the conversation stays.

The endpoint must be on in both cases. If it is off, TAPAAL says so and shows the Connect dialog.

### The chat panel

The chat panel runs the agent as an ACP agent. Claude Code, Codex CLI and Gemini CLI can run there; Cursor and
VS Code cannot. TAPAAL hands the agent its endpoint and token itself, so for these agents no separate connection step is
needed, except for an agent that cannot take the endpoint this way; the chat then says to connect it once with the
dialog's setup.

The **ACP command** field holds the command that starts the agent, and **Default** restores TAPAAL's choice:

| Agent | Default ACP command |
|---|---|
| Claude Code | `claude-agent-acp` if it is installed, else `npx -y @agentclientprotocol/claude-agent-acp@0.114.0` |
| Codex CLI | `codex-acp` if it is installed, else `npx -y @agentclientprotocol/codex-acp@2.13.0` |
| Gemini CLI | `gemini --acp` |

- Claude Code and Codex need an **ACP adapter**, a small program between the agent and TAPAAL. Without one installed,
  TAPAAL runs the adapter through `npx` (part of Node.js), at the version it was tested with. The first start may take a
  while, as `npx` downloads it. To install it once instead, install the same npm package globally, for example
  `npm install -g @agentclientprotocol/claude-agent-acp`, so that `claude-agent-acp` is on your PATH.
- Gemini CLI speaks ACP itself; it needs only Gemini CLI installed.
- TAPAAL looks for installed adapters on its PATH and in `/opt/homebrew/bin`, `/usr/local/bin`, `~/.local/bin`,
  `~/.npm-global/bin`, `~/.volta/bin` and `~/.bun/bin`. It runs the command through your login shell (`cmd.exe` on
  Windows).

Using the chat:

- Type in the box at the bottom. **Enter** sends; **Shift+Enter** starts a new line. Keys you type in the chat never
  trigger TAPAAL's single-key shortcuts.
- **Element names are links.** Names of elements of the selected net that the agent writes in bold or as code are
  shown in blue. Click one to select and show that element in the net.
- While the agent works, a line above the input shows it, for example "Working for 12s •··", with the time so far;
  its steps appear in the conversation.
- **Stop** (the ⏹ symbol right after the working line, shown only while the agent works) ends its current turn.
- **Copy** copies the whole conversation as text. Right-click a message for Copy, Copy conversation and Copy this
  message.
- **Reset chat** starts a new conversation with the same agent; the old one is not kept.
- TAPAAL never saves the conversation itself. When you save a net, only the conversation's **id** is stored in it, so
  that the conversation reopens when you open the net again (see below).
- The agent may show a **plan** above the input, and may ask you to allow an action with buttons in the conversation.
- **Questions with choices.** When the agent needs you to decide (for example which of several changes to make), it can
  ask a question with its choices as buttons; hover over a button for what the choice means. Click one to answer; when
  you may pick several, tick them and click **Send**; under **Other** you can write an answer of your own. Your answer
  goes to the agent as your next message, "Answer to "…": …", which the chat does not show again. If you click while the agent is still finishing its
  turn, the answer is sent as soon as the turn ends; if you press **Stop** before then, it is not sent (the card says
  so). If you type a message instead, the question is closed as not answered. Only the chat panel shows such questions; an agent in a terminal asks in text.

**Docked or floating.** By default the chat is docked at the right of the net tabs. Drag its left edge to change its
width. When the selected net has highlights, two buttons above the area, **AI agent** and **Highlights**, switch
between the chat and the highlight notes. **Float** moves the chat into its own window, "AI agent"; **Dock** moves it
back. TAPAAL remembers your choice.

**Closing.** **Close**, **Escape** (while the chat has the focus), Ctrl+D in an empty input, or typing `exit` or
`quit` hides the chat. The agents
and the conversations stay until you open it again. The agents end when TAPAAL exits, and start again when you change
the agent, its command, the port or the token.

### One conversation per net

Each tab has its own conversation, with its own agent, and the conversation works only on its own net. The chat
shows the conversation of the selected tab; selecting another tab shows that tab's conversation. A conversation's
agent starts with its first message, when the chat first shows a net saved with a conversation, or with Open AI agent
while the conversation is shown, so a net you
never chat about costs nothing.

- **The agent works on its own net.** A conversation's tools act on its net even while you look at another tab. If you
  switch tabs while the agent is answering, it finishes on its own net in the background, and that net's tab shows a
  **●** before its title until the answer ends.
- **Nets the agent opens get their own conversation.** A net the agent opens, creates, converts, merges or unfolds
  opens in a new tab, which is selected as usual, and the chat shows that tab's own conversation: a fresh one, which
  starts only when you chat there, or, for a net saved with a conversation, that conversation, reopened. The agent that opened it stays with its own net: it finishes its answer there, in the
  background, and its tab shows the ●.
- **The agent cannot select or close tabs** in the chat panel; it asks you to switch tabs instead.
- **With no net open**, the chat has one conversation. Once you have written in it, the first net opened, by you or by
  its agent, becomes that conversation's net, unless that net was saved with a conversation, which then reopens in
  its own tab. If you have written nothing yet, it simply ends, and every net opened gets its own conversation.
- **Some tools need the net on screen**: the simulator (start, stop, fire, delay, random steps, go to step, import a
  trace), setting the view, and opening, creating, converting, merging and unfolding nets (they select a new tab). While
  you look at another net, the agent is told that these work only while its net is shown, and continues without them
  or asks you to switch back. Reading, editing, highlights and verification work in the background.
- **Ending.** Closing a tab ends its conversation's agent (after its current answer, at most a minute later).
- **Verification runs** a conversation reads or stops are its own net's; a run of another net is refused.
- **Stop.** The chat's Stop ends only its own conversation's turn. **Stop agent** in the status bar or the activity
  log stops every running answer.
- One tool call runs at a time in the whole of TAPAAL: when two conversations call tools at the same moment, one waits.
  A call that waits more than 5 seconds is answered "TAPAAL is busy", and the agent tries again. A verification that
  waits for its results (up to 30 seconds by default) holds the turn for that long.

### Continuing a conversation later

When you save a net (Save or Save As) while that net has a conversation in the chat panel, TAPAAL stores the id of
the net's own conversation in the `.tapn` file, replacing an id stored there earlier. Only a conversation in which the
agent has answered at least once (or one that was reopened) counts. If no such conversation is open, an id already in
the net is kept. The agent itself never saves a file; only your Save writes the id.

Closing a tab, or quitting TAPAAL, asks when the net is unchanged but its conversation would be lost: "The AI agent
conversation about *net* is not saved with the net. Save the net to keep the conversation?" Save saves the net (Save As
for a new one), Don't Save closes it and the conversation ends, Cancel keeps it open. For a net with changes, TAPAAL's
own question about them adds "Saving also keeps its AI agent conversation."

When you open that net again, nothing starts until the chat shows it. The first time the chat panel shows that net's
tab (you select the tab while the chat is open, you open the chat on it, or the agent opened the net), its
conversation reopens by itself (ACP `session/load`): the agent has its full context again, and the chat shows the
whole conversation as the agent replays it. A message you type meanwhile follows the history. This happens once per
tab: after Reset chat the tab keeps its new conversation.

- If the id was saved with another agent than the one chosen in Tools > Connect an AI agent, that agent reopens it,
  and a note says which ("Conversation saved with *net* (Codex CLI)").
- If the same conversation is already open in another tab (the same file opened twice), it is not reopened again, as
  two agents must never share one conversation: a note says so, and this tab starts a new conversation when you write
  in it. Until then, the tab reopens it once the other tab is closed. A tab closed while its agent still answers does
  not count.
- If the agent it was saved with cannot start here (it has no ACP command), a note says so once, and the agent chosen
  in Tools > Connect an AI agent starts a new conversation instead.
- An agent that reopens a conversation hears in its first `getContext` what you changed since the net was opened.
- The conversation itself stays in the agent's own store **on this computer**. On another computer, or for another
  user, the id cannot be reopened.
- Only agents that can reopen conversations (Claude Code through claude-agent-acp can) get their ids stored.
- If the conversation cannot be reopened (on another computer, after it expired, or with an agent that cannot reopen
  conversations), or the agent takes more than 10 minutes to reopen it, a short note says so and a new one starts. Steps of a turn that was cut off when you left the conversation are shown as not finished.
- Claude Code deletes conversations after `cleanupPeriodDays`, 30 days by default. To keep them longer, raise it in
  `~/.claude/settings.json`, for example `{"cleanupPeriodDays": 3650}`. Do not set it to 0, which keeps none.

### Safety in the chat panel

The box **Refuse the agent's requests to change files or run commands** is on by default. While it is on:

- When the agent asks to do something, TAPAAL answers **no** at once unless the request only reads, searches, thinks
  or fetches, or it is one of TAPAAL's own tools. The chat shows "Refused: … (TAPAAL does not let the agent change
  files or run commands)".
- TAPAAL's own tools run without asking. They never write files, and their edits can be undone.
- The agent asks before it fetches a web page. **Yes, and don't ask again for** a web site (or another tool that only
  reads) holds for all chats with that agent until you exit TAPAAL.
- TAPAAL offers the agent no file or terminal access of its own. Its tool `readPdf` gives the agent the text of a PDF it
  downloaded, or its pages as images to see the figures: it reads only what Claude Code's fetch tool saved
  (`~/.claude/projects/…/tool-results`) and the chat agent's own temporary folder. To give the agent a PDF of your own, drop it on the chat.
- The agent runs in an **empty temporary folder**, so it does not load settings, instructions or MCP servers from the
  folder of a net you downloaded. With the box off, it runs in the open net's folder (or your home folder).
- **For Claude Code** TAPAAL also forbids its file, shell and subagent tools (such as Bash, Write and Edit) for the
  conversation, loads only your user settings, and switches it from a mode that acts without asking (such as Auto)
  to one that asks (Manual).
- If another agent switches to a mode that acts without asking and TAPAAL cannot switch it back, the chat shows a
  warning: TAPAAL can only refuse what the agent asks about.

To turn it off, untick the box in Tools > Connect an AI agent (shown when Run the agent is *In TAPAAL's chat panel*).
The change applies to the next request at once. Claude Code's forbidden tools come back only in a new conversation
(**Reset chat**).

The box covers only the chat panel. An agent in a terminal follows its own permission settings.

## See and stop what the agent does

While the endpoint is on, the status bar shows the agent's state as a coloured pill:

| Pill | Colour | Meaning |
|---|---|---|
| Agent: connected | green | The agent called TAPAAL in the last 5 minutes. |
| Agent: working — editNet | amber | A tool call is running (here `editNet`). |
| Agent: verifying q73 (1 of 1) | amber | An agent verification run, with a **Stop** button inside the pill. |
| Agent: idle | grey | No call for a while. |
| Agent: stopped by you | red | You pressed Stop agent. |

- **Click** the pill for the **Agent activity** window: the last 100 tool calls, newest first (time, tool, net,
  arguments, duration, result, error), with **Clear log**.
- **Right-click** the pill for **Activity log…** and **Stop agent**.
- **Stop agent** refuses the agent's further tool calls, telling it that you stopped it, and ends its running
  verification and random simulation. In the chat panel it also stops the turn of every conversation. A call already running finishes
  first, so an edit is never left half done. **Let the agent continue** lifts the stop.

## Guides for the agent

The tool `getGuide` gives the agent TAPAAL's guides, written for agents, as markdown. Topic `layout` says how TAPAAL
users draw nets: the grid, spacing, common shapes, arcs, labels, and when to split a net into components connected by
shared places and transitions. Topic `time` says how time works in timed-arc Petri nets: token ages, intervals and
invariants and which to use when, transport and inhibitor arcs, urgent transitions and their restrictions, common
timing patterns (deadline, timeout, periodic task, watchdog), and which engine verifies what. Topic `queries` says
how to write and verify queries: which query kinds (CTL, LTL, HyperLTL, SMC, games) fit which nets, their syntax,
typical properties written correctly (deadlock freedom, mutual exclusion, reachability, liveness, boundedness,
non-interference), the rule of thumb to write EF and AG as CTL and more complicated properties in LTL when it can
express them (LTL gives a trace, CTL beyond EF and AG does not), the options for engines, traces and extra tokens, and
how to read results and traces. Topic `colors` says how to build colored nets: color types, variables and bindings,
markings, arc expressions, inhibitor arcs (one color and a weight), guards, colors with time, queries and simulation,
patterns, and the mistakes that parse but mean something else. Topic `modelling` says how to turn a description into a net: what places, transitions and tokens stand for, which
kind of net to start with, the building blocks most models are made of (sequence, choice, fork and join,
synchronisation, locks, resource pools, bounded buffers, channels, tests for presence and absence, counters,
monitors), the environment and initial marking, and what shared places and transitions mean. Topic `workflows` says how to build and analyse workflow nets: the shape TAPAAL accepts (one input and one output
place, one initial token, resources created by the first transition and taken back by the last), soundness and
strong soundness and why nets fail them, minimum and maximum duration, and reading `analyzeWorkflow`'s answer and
traces. Topic `stochastic` says how stochastic nets run (a delay sampled when a transition becomes enabled, races,
weights that break ties, firing one at a time, invariants that stop a run rather than force a firing), which
distribution fits which description, how to bound and set up SMC queries (estimate, hypothesis test, simulation), and
how to read and report a probability, including checking a 0 with `EF` on a timed copy. Topic `games` says when a
net should be a game, how a game is played (the environment may move first at any moment and must move only when the
controller can do nothing, the controller must move when time cannot pass, an environment looping in no time blocks
the controller, a game that stops satisfies `AG` and loses `AF`), how to limit the environment and give the controller
its deadlines, the `AG` and `AF` queries, and how to read and explain the answer without a trace or strategy. Topic `debugging` says how to find why a net or a
result is not what the user expects (checking that the result is conclusive and the query means what the user means,
reading traces, finding the first step an intended run cannot take, deadlocks including time-locks and dead tokens in
timed nets, unbounded nets and slow runs), and how to explain nets, results and traces to the user with highlights and
the simulator. The connection instructions tell every agent to read `layout` before it builds a net or changes its
layout, `time` before it models timing, `queries` before it writes or verifies queries, `colors` before it builds or
changes a colored net, `modelling` before it turns a description into a net, `workflows` before it builds or analyses a workflow
net, `stochastic` before it builds or verifies a stochastic net, `games` before it builds or verifies a game, and `debugging` first whenever the user asks why something happens or does not happen, what is wrong, or what a net,
a result or a trace means.

The guides are plain files in TAPAAL's sources, `src/main/resources/net/tapaal/mcp/guides/<topic>.md` (UTF-8), packaged in TAPAAL's jar. To change what agents are told, edit the file and rebuild TAPAAL; no Java changes.
A new topic needs a file and one line in `GuideTool.TOPICS`.

## Highlights and layout warnings

When the agent explains the net, it puts **numbered orange badges** on elements and queries, with notes in a panel
beside the canvas (or under **Highlights** next to the docked chat). Click a note to show what it points at; **Clear**
removes the highlights. Highlights follow edits and undo. A deleted element stays in the list, greyed out. Highlights
are not part of the net and are not saved.

The agent cannot see the canvas. After each edit TAPAAL tells it where a label or element is off the canvas or a label
overlaps an arc, an element or another label, so it can tidy the drawing.

## Troubleshooting

**"Agent endpoint port in use".** Another program uses the port. Choose another port in Tools > Connect an AI agent,
press Apply and connect your agents again with the new snippet. Agents still set up for the old port may be talking to
that other program.

**The agent does not see TAPAAL's tools.**

- Check that "Let AI agents connect" is on and that **Test connection** says OK.
- The terminal starts the agent in the open net's folder. Claude Code must know TAPAAL in every folder: use the
  dialog's command, which registers it with `--scope user`. If you added TAPAAL before without `--scope user`, remove
  that entry (`claude mcp remove tapaal`), run the dialog's command, then check with `/mcp` in Claude Code.
- After a new token or port, connect the agent again.
- A 401 answer means the agent has the wrong token.

**The chat says the agent's command was not found** (exit code 127). The adapter or `npx` is not on the PATH that
TAPAAL's login shell sees. This is common when Node.js comes from **nvm**, which is often set up only for interactive
shells. Either put the full path of the program in the ACP command (for example the path `which npx` prints in your
terminal), or install the adapter globally into one of the folders TAPAAL checks.

**The chat says "The agent needs you to log in first."** Press one of the login buttons the agent offers. For a login
that needs a terminal, set Run the agent to *In a terminal*, open the agent, log in there, then come back to the chat
and press **Reset chat**.

**"The agent endpoint is off"** when you open the agent. Turn on "Let AI agents connect" in Tools > Connect an AI agent.

**"TAPAAL is showing a dialog"**. While a modal dialog is open in TAPAAL (for example File > Open's file chooser),
the agent's reading tools still answer, and every other tool waits, for up to a minute, until it closes; the activity
indicator then says what it waits for. If the dialog stays open longer, the agent is told to ask you to close it.

**"The net is in simulation mode"**. Edits and verification are refused in simulation mode. The agent is told to
stop a simulation it started itself, and to ask you before stopping one you started (stopping discards the run).

**"TAPAAL is busy with another tool call"**. TAPAAL runs one tool call at a time; the agent should try again.

## Known limits

- A terminal agent or external client works on the selected tab only. In the chat panel, each conversation works on its
  own tab only, and the simulator, the view and the tools that open nets work only while that tab is shown. One tool call runs at a time.
- The chat conversation is never saved by TAPAAL; a saved net holds only its id, which works on the same computer only.
- The refusal setting covers only what the agent asks about in the chat panel. An agent whose own settings skip asking
  (for example a bypass mode or an allow list) acts without asking, and TAPAAL cannot refuse that.
- Your own Verify is not blocked while an agent verification runs.
- While an unfolding runs, the status bar tooltip and the edit refusal still say "verification".
- Untimed UPPAAL traces cannot be loaded into the simulator.
- A note's background (solid or transparent) is not saved in the `.tapn` file.
- HyperLTL queries have no `->` or `<->`.
- Saved `.tapn` files now contain element ids (`uid` attributes). Older TAPAAL versions ignore them.
