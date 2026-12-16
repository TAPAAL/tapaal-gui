# AI agent support: architecture and review guide

This guide is for maintainers reviewing the AI agent support (PR #404) and maintaining it afterwards. The user's view is
in [ai-agents.md](ai-agents.md).

The change adds about 69,700 lines in 351 files (`git diff --stat 7d2b84fc1..HEAD`). Most of it is new code in
[`net.tapaal.mcp`](../src/main/java/net/tapaal/mcp) and its tests. Outside that package, 112 files under `src/main` change
by about 5,700 lines (added plus removed), listed in [Changes outside net.tapaal.mcp](#changes-outside-nettapaalmcp).

## Overview

TAPAAL gets two connections to AI agents:

- **The agent endpoint**, an MCP (Model Context Protocol) server inside the GUI. It is JSON-RPC 2.0 over streamable
  HTTP, stateless, and answers every `POST /mcp` with `application/json`. It listens on `127.0.0.1` only (port `7347` by
  default) and requires a bearer token. It is built on the JDK's `jdk.httpserver` (`com.sun.net.httpserver`) and an
  in-house JSON parser and schema validator, so the server needs no library; the only new dependencies are Apache PDFBox
  and its JBIG2 plugin, for the `readPdf` tool. It is off by default and turned on in
  Tools > Connect an AI agent.
- **The ACP client**, TAPAAL's chat panel. It starts an agent program as a child process and speaks the Agent Client
  Protocol (JSON-RPC over the child's stdin and stdout) to it. It hands the agent the endpoint's URL and token inside
  `session/new`, offers it no file system or terminal capabilities, and answers its permission requests.

Every tool acts on the net in the selected tab, or, for a conversation of the chat panel, on that conversation's net
(see [One conversation per net](#one-conversation-per-net)), and starts its answer with `Net: <tab title>`. The tools reuse TAPAAL's
own code paths (`GuiModelManager`, the editors' undo commands, the loaders and writers, the verification workers, the
`Animator`) and turn TAPAAL's dialogs into refusals or text in the answer.

## Package layers

### server

[`McpServer`](../src/main/java/net/tapaal/mcp/server/McpServer.java) is the HTTP endpoint: Host and Origin checks
(against DNS rebinding), the bearer token compared with `MessageDigest.isEqual`, a 4 MiB body limit, JSON-RPC dispatch
(`initialize`, `ping`, `tools/list`, `tools/call`), argument validation against each tool's schema, and one tool call
at a time (a fair lock; a call that waits more than 5 s gets "TAPAAL is busy"). It runs EDT tools on the EDT, lets them wait
while a modal dialog is open (see Modal dialogs), and records every call in the activity log. Besides `POST /mcp` it accepts
`POST /mcp/c/<key>` (key: 16 to 64 letters and digits, the same bearer token), the address of one chat conversation, and
runs that request's tool call with the key set (`OnEdt.inConversation`).
[`McpServerController`](../src/main/java/net/tapaal/mcp/server/McpServerController.java) owns the one endpoint of the
running TAPAAL: start from the preferences, stop, regenerate the token, the port-in-use warning.
[`AgentActivity`](../src/main/java/net/tapaal/mcp/server/AgentActivity.java) keeps the last 100 calls, the running call
and the user's stop flag.

### json

[`Json`](../src/main/java/net/tapaal/mcp/json/Json.java) parses and writes JSON with no dependencies.
[`JsonSchema`](../src/main/java/net/tapaal/mcp/json/JsonSchema.java) validates tool arguments against the subset of
JSON Schema the tools use, and checks each tool's schema at registration.

### tools

- [`Tool`](../src/main/java/net/tapaal/mcp/tools/Tool.java) is one record per tool: name, group, description, input
  schema (JSON text), [`ThreadMark`](../src/main/java/net/tapaal/mcp/tools/ThreadMark.java) (`EDT` or `ENGINE`) and
  handler. It is the single source for `tools/list` and `tools/call`.
- [`ToolRegistry`](../src/main/java/net/tapaal/mcp/tools/ToolRegistry.java) checks each tool at registration (name,
  group, description, schema), so a broken tool fails at startup. It also holds the before/after-call hooks.
- [`ToolCatalog`](../src/main/java/net/tapaal/mcp/tools/ToolCatalog.java) registers all 46 tools and writes the
  server instructions sent at `initialize`.
- [`OnEdt`](../src/main/java/net/tapaal/mcp/tools/OnEdt.java) runs the EDT part of an `ENGINE` tool, with the modal
  dialog check and the change-tracking hooks in the same EDT task.
- [`ReadFile`](../src/main/java/net/tapaal/mcp/tools/ReadFile.java) is the only way a tool reads a file the agent names:
  absolute paths, regular files, at most 5 MiB (`openNet` 64 MiB, `readPdf` 50 MiB).
- `tools/reading`: [`ReadingTools`](../src/main/java/net/tapaal/mcp/tools/reading/ReadingTools.java) (`getContext`,
  `getModel`, `getComponent`, `checkSyntax`), [`ExportTool`](../src/main/java/net/tapaal/mcp/tools/reading/ExportTool.java)
  (`exportNet`), [`GuideTool`](../src/main/java/net/tapaal/mcp/tools/reading/GuideTool.java) (`getGuide`: the guides
  for agents, markdown resources in `src/main/resources/net/tapaal/mcp/guides/`, one per topic, listed in
  `GuideTool.TOPICS`; it reads no net and runs off the EDT), [`PdfTool`](../src/main/java/net/tapaal/mcp/tools/reading/PdfTool.java)
  (`readPdf`: a downloaded PDF's text, or its pages as images; only files in Claude Code's `tool-results` folders or the
  chat agent's temporary folder, as it runs without asking), [`PdfReader`](../src/main/java/net/tapaal/mcp/tools/reading/PdfReader.java)
  (reads that PDF with Apache PDFBox in a Java process of its own, with 512 MB and killed after 20 s, so that no PDF can
  block TAPAAL or use up its memory), [`ChangeTracker`](../src/main/java/net/tapaal/mcp/tools/reading/ChangeTracker.java) (what the user
  changed since the agent last looked), and [`Workspace`](../src/main/java/net/tapaal/mcp/tools/reading/Workspace.java) /
  [`GuiWorkspace`](../src/main/java/net/tapaal/mcp/tools/reading/GuiWorkspace.java), the seam tests replace.
- `tools/workspace`: [`WorkspaceTools`](../src/main/java/net/tapaal/mcp/tools/workspace/WorkspaceTools.java)
  (`openNet`, `newNet`, `selectTab`, `closeTab`), [`ConvertNet`](../src/main/java/net/tapaal/mcp/tools/workspace/ConvertNet.java),
  [`MergeComponents`](../src/main/java/net/tapaal/mcp/tools/workspace/MergeComponents.java) and
  [`AgentTabs`](../src/main/java/net/tapaal/mcp/tools/workspace/AgentTabs.java) (the unsaved tabs the agent made).
- `tools/editing`: [`LayoutAndReplaceTools`](../src/main/java/net/tapaal/mcp/tools/editing/LayoutAndReplaceTools.java)
  (`improveLayout`, `replaceComponent`, `replaceModel`).
- `tools/verifying`: [`GetTraceTool`](../src/main/java/net/tapaal/mcp/tools/verifying/GetTraceTool.java).

### model

- [`Ids`](../src/main/java/net/tapaal/mcp/model/Ids.java) and [`IdSource`](../src/main/java/net/tapaal/mcp/model/IdSource.java):
  the stable ids (`p12`, `t3`, `s2`, `a7`, `c1`, `q1`, `n4`), backed by the network's uid counter.
- [`NetDocument`](../src/main/java/net/tapaal/mcp/model/NetDocument.java): what a tab holds, independent of Swing.
- [`NetSummary`](../src/main/java/net/tapaal/mcp/model/NetSummary.java): the compact text views the agent reads.
- [`NetSnapshot`](../src/main/java/net/tapaal/mcp/model/NetSnapshot.java): uid-keyed snapshots and their differences,
  for the change tracking.
- [`ElementResolver`](../src/main/java/net/tapaal/mcp/model/ElementResolver.java): a uid, a unique name or
  `Component.Name` to an element, with the valid choices in the error.
- [`ProblemCollector`](../src/main/java/net/tapaal/mcp/model/ProblemCollector.java) and
  [`Problem`](../src/main/java/net/tapaal/mcp/model/Problem.java): the checks TAPAAL makes, without the GUI.

### edit

- [`EditTransaction`](../src/main/java/net/tapaal/mcp/edit/EditTransaction.java): one agent edit, all or none, one undo
  step; the answer ends with the problems and layout warnings.
- [`EditNet`](../src/main/java/net/tapaal/mcp/edit/EditNet.java) (`editNet`), with
  [`DeclarationOps`](../src/main/java/net/tapaal/mcp/edit/DeclarationOps.java),
  [`LensFields`](../src/main/java/net/tapaal/mcp/edit/LensFields.java) and
  [`LayoutFields`](../src/main/java/net/tapaal/mcp/edit/LayoutFields.java).
- Queries: [`EditQueries`](../src/main/java/net/tapaal/mcp/edit/EditQueries.java),
  [`NewQuery`](../src/main/java/net/tapaal/mcp/edit/NewQuery.java),
  [`QueryOptionsTools`](../src/main/java/net/tapaal/mcp/edit/QueryOptionsTools.java),
  [`SmcObservations`](../src/main/java/net/tapaal/mcp/edit/SmcObservations.java),
  [`ImportQueries`](../src/main/java/net/tapaal/mcp/edit/ImportQueries.java),
  [`ReplaceText`](../src/main/java/net/tapaal/mcp/edit/ReplaceText.java) and
  [`SetQueriesCommand`](../src/main/java/net/tapaal/mcp/edit/SetQueriesCommand.java).
- Whole nets: [`NetReplacer`](../src/main/java/net/tapaal/mcp/edit/NetReplacer.java) and
  [`ReplaceNetCommand`](../src/main/java/net/tapaal/mcp/edit/ReplaceNetCommand.java).
- Layout: [`LayeredLayout`](../src/main/java/net/tapaal/mcp/edit/LayeredLayout.java) (`improveLayout`),
  [`LayoutWarnings`](../src/main/java/net/tapaal/mcp/edit/LayoutWarnings.java) and
  [`GridKeepingMove`](../src/main/java/net/tapaal/mcp/edit/GridKeepingMove.java). The layout, and editNet's placement of
  new elements without coordinates, put elements on multiples of `LayeredLayout.step()`: TAPAAL's grid spacing when the
  grid is at 30, else 15 (whose multiples are also on the 7.5 grid).
- [`AgentUndo`](../src/main/java/net/tapaal/mcp/edit/AgentUndo.java): the agent's `undo` and `redo`, limited to its own
  steps.
- New undoable commands for what TAPAAL changes without an undo step:
  [`MoveInListCommand`](../src/main/java/net/tapaal/mcp/edit/MoveInListCommand.java),
  [`NoteEditCommand`](../src/main/java/net/tapaal/mcp/edit/NoteEditCommand.java),
  [`NoteBackgroundCommand`](../src/main/java/net/tapaal/mcp/edit/NoteBackgroundCommand.java).

### verify

[`VerificationRunner`](../src/main/java/net/tapaal/mcp/verify/VerificationRunner.java) runs agent verifications with
TAPAAL's own code, one run at a time in the whole application, against a copy of the net saved on the EDT when the run
starts. [`AgentVerificationWorker`](../src/main/java/net/tapaal/mcp/verify/AgentVerificationWorker.java) is TAPAAL's
worker without dialogs. [`AgentUnfold`](../src/main/java/net/tapaal/mcp/verify/AgentUnfold.java),
[`AgentBoundedness`](../src/main/java/net/tapaal/mcp/verify/AgentBoundedness.java),
[`AgentWorkflow`](../src/main/java/net/tapaal/mcp/verify/AgentWorkflow.java) and
[`AgentBatch`](../src/main/java/net/tapaal/mcp/verify/AgentBatch.java) are the unfolding, the boundedness check, the
workflow analysis and the batch processing as agent runs.
[`TraceMapper`](../src/main/java/net/tapaal/mcp/verify/TraceMapper.java) maps a trace of the copy back to the user's
net by uid; [`TraceText`](../src/main/java/net/tapaal/mcp/verify/TraceText.java) pages it as text. A colored net's
trace made on the unfolded net (query option traceNet unfolded) refers to the unfolded net the engine made; the run
keeps that net with the outcome (`QueryOutcome.UnfoldedNet`: the result's unfolded tab and the engine's output), and
`startSimulation` with that trace does what TAPAAL's RunVerification does: it adds the bindings, opens the unfolded net
in a new tab (selected; in the chat with a conversation of its own) and loads the trace there, refusing a net too large
to draw. traceNet original, the default where the engine supports it, maps the trace back to the colored net.
[`RawOptions`](../src/main/java/net/tapaal/mcp/verify/RawOptions.java) refuses engine options that write files. The
tools are in [`VerifyingTools`](../src/main/java/net/tapaal/mcp/verify/VerifyingTools.java) and
[`BatchVerifying`](../src/main/java/net/tapaal/mcp/verify/BatchVerifying.java).

### simulate

[`SimulatingTools`](../src/main/java/net/tapaal/mcp/simulate/SimulatingTools.java) drives the tab's `Animator` as the
simulator's controls do, and refuses whatever would open a dialog.
[`SimulationText`](../src/main/java/net/tapaal/mcp/simulate/SimulationText.java) is the live state as text.
[`TraceFiles`](../src/main/java/net/tapaal/mcp/simulate/TraceFiles.java) is `exportTrace` (as text) and `importTrace`. It reads and
checks a trace before anything changes (`TraceFiles.prepare`: parsing, the net's names, every step against the net's
marking); in the editor it then enters simulation mode through startSimulation's own checks and code
(`SimulatingTools.inSimulationMode`), refusing when the user entered or left simulation mode meanwhile, and loads the
trace (`TraceFiles.load`). Only a colored trace's steps are checked by the engine while they load; one that cannot
fire is refused and, from the editor, simulation mode is left again (`leaveSimulation`, shared with stopSimulation).
Traces are loaded with `Animator.setTraceWithoutDialogs`, which reports an error in the trace instead of showing a
dialog. Replacing the history of a simulation the user started and took steps in needs `replace: true`. The other simulation tools refuse in the editor with a message that
names them and points to startSimulation (and to importTrace for a stored trace).

### explain

[`Highlights`](../src/main/java/net/tapaal/mcp/explain/Highlights.java) are numbered items stored on the tab (a client
property), outside the net, its file, its undo history and the change tracking.
[`HighlightOverlay`](../src/main/java/net/tapaal/mcp/explain/HighlightOverlay.java) paints the badges above the canvas,
[`HighlightNotesPanel`](../src/main/java/net/tapaal/mcp/explain/HighlightNotesPanel.java) lists the notes, and
[`BadgeIcon`](../src/main/java/net/tapaal/mcp/explain/BadgeIcon.java) marks queries in the query list. The tools are
[`HighlightTools`](../src/main/java/net/tapaal/mcp/explain/HighlightTools.java) and
[`ViewTool`](../src/main/java/net/tapaal/mcp/explain/ViewTool.java) (`setView`).
[`AskUser`](../src/main/java/net/tapaal/mcp/explain/AskUser.java) (`askUser`) shows a question with 2 to 6 choices as a
card in the calling conversation's transcript (`ChatModel.Question`, drawn by `AgentChatPanel`), through the hook
`AskUser.chat` that `AgentChat` sets; a call from no conversation of the chat panel is refused with "ask in text". The
tool answers at once and the agent ends its turn: a click goes through `AcpSession.answer`, which sends
`Answer to "<question>": <answer>` as the user's next message (not added to the transcript, where the card shows the
answer), or, while a turn runs, keeps it and sends it when the turn
ends (several answers in one message); Stop drops kept answers ("Not sent: you stopped the agent ..."), and a message
typed while the session is not ready yet is sent after the answers kept before it, in one prompt. Several picked choices
are sent as their labels in double quotes (`"A", "B, C"`, `AgentChatPanel.multiAnswer`). When the agent ends, its open questions close ("Not answered: the agent ended.",
so a click cannot reach a new agent that never asked) and kept answers are marked "Not sent"; Reset chat empties the
transcript. It changes neither the net nor the window,
so it is one of `ToolCatalog.READS_ONLY`, and it needs no open net. When the user types a message instead, the open
questions are closed as not answered.

### acp

[`AcpConnection`](../src/main/java/net/tapaal/mcp/acp/AcpConnection.java) is the child process with line-delimited
JSON-RPC, a writer thread of its own (so the EDT never blocks on a full pipe) and a masked stderr tail.
[`AcpSession`](../src/main/java/net/tapaal/mcp/acp/AcpSession.java) is one conversation: start, `initialize`,
`session/new` (or `session/load`, to reopen a conversation saved with a net), prompts, cancel, permission answers, modes
and login. A `session/load` gets the same `cwd`, endpoint, token and `_meta` as `session/new`; the history the agent
replays before its answer is held back and shown once the load succeeds (no mode switch, no permission prompt; tool
calls left unfinished are marked stopped), and a message typed meanwhile follows it. An error, a load that takes longer
than `LOAD_TIMEOUT_MILLIS` (10 minutes), or an agent without the `loadSession` capability adds a note, drops the replay
and opens a new session instead. `canLoadSession()` holds only once the session has content (a turn answered, or
reopened), since an agent may store nothing before the first prompt.
[`ChatModel`](../src/main/java/net/tapaal/mcp/acp/ChatModel.java) is the transcript, never saved, with secrets masked
on every read. [`ChatFormat`](../src/main/java/net/tapaal/mcp/acp/ChatFormat.java) turns the agent's Markdown into
escaped HTML with element links.

### ui

- [`ConnectAgentDialog`](../src/main/java/net/tapaal/mcp/ui/ConnectAgentDialog.java) and
  [`AgentSetup`](../src/main/java/net/tapaal/mcp/ui/AgentSetup.java): Tools > Connect an AI agent and the per-client
  snippets.
- [`AgentLauncher`](../src/main/java/net/tapaal/mcp/ui/AgentLauncher.java) and
  [`AgentTerminal`](../src/main/java/net/tapaal/mcp/ui/AgentTerminal.java): Tools > Open AI agent.
- [`AgentChat`](../src/main/java/net/tapaal/mcp/ui/AgentChat.java),
  [`AgentChatPanel`](../src/main/java/net/tapaal/mcp/ui/AgentChatPanel.java),
  [`AgentChatWindow`](../src/main/java/net/tapaal/mcp/ui/AgentChatWindow.java) and
  [`AgentSideArea`](../src/main/java/net/tapaal/mcp/ui/AgentSideArea.java): the chat, docked or floating, one
  conversation per net; [`ConversationTabs`](../src/main/java/net/tapaal/mcp/ui/ConversationTabs.java): which tabs
  belong to which conversation.
- [`AgentActivityIndicator`](../src/main/java/net/tapaal/mcp/ui/AgentActivityIndicator.java),
  [`AgentRunIndicator`](../src/main/java/net/tapaal/mcp/ui/AgentRunIndicator.java),
  [`AgentActivityWindow`](../src/main/java/net/tapaal/mcp/ui/AgentActivityWindow.java) and
  [`PillButton`](../src/main/java/net/tapaal/mcp/ui/PillButton.java): the status bar pill and the activity log.

## Core rules and where they are enforced

### Threading: the EDT

TAPAAL's model and Swing are touched only on the EDT. Each tool declares a `ThreadMark`.
`McpServer.runOnEdt` runs an `EDT` tool, with the before/after-call hooks, in one EDT task, so no user edit can come
between them. An `ENGINE` tool runs on the server thread (it may wait for an engine) and enters the EDT only through
[`OnEdt.call`](../src/main/java/net/tapaal/mcp/tools/OnEdt.java), which makes the modal-dialog check and runs the
hooks in the same task. A caller interrupted while its EDT task is still queued abandons it; once the EDT has claimed
it, the caller waits for the result, so a call that ran is never reported as interrupted. The chat conversation of a
call (`OnEdt.conversation()`, a ThreadLocal like the hooks) goes along to every EDT part, in `OnEdt` and in
`McpServer.runOnEdt`.

### One conversation per net

`AgentChat` keeps one `Conversation` per tab: a random 32-character key, a `ChatModel`, an `AcpSession` (its own agent
process, started on the first message, when the chat first shows a net saved with a conversation, or Open AI agent
while shown) and an `AgentChatPanel`; it shows the
selected tab's. The agent gets the endpoint as `http://127.0.0.1:<port>/mcp/c/<key>`. `ConversationTabs` (EDT only)
holds each key's tab, fixed for the conversation's life. `GuiWorkspace.selectedTab()` returns, for a call with a
registered key, that conversation's tab ("The net of this conversation (…) was closed" once it closed), and otherwise
the selected tab; as every tool goes through it, the tools follow the binding unchanged. `Workspace.ownTab()` is that
tab in a chat conversation's call, else null. Then a tab the call opens (`WorkspaceTools.open`, used by `openNet`,
`newNet`, `convertNet`, `mergeComponents` and `AgentUnfold`) is selected as TAPAAL does but does not join the
conversation: the chat gives it a conversation of its own when it shows it, the answer says so, and the calling
conversation goes on with its own tab in the background. `selectTab` and `closeTab` are refused, `getContext` marks the conversation's tab in the tab list, and the change
report gives only that net's changes. The conversation of no net (the chat while no net is open) has no tab: once the user
has written in it, the first open tab without a conversation whose net holds no saved conversation, opened by the user
or by its tools, becomes its tab at its next call or tab change (`ConversationTabs.adoptFirst`); while no such net is
open its calls are refused, so it never acts on another conversation's net. One the user has written nothing in ends
when a net opens. A net saved with a conversation always gets its own, which reopens it. A call with a key that is not (or no longer) registered, such as a late call of a
conversation that has ended, is refused ("This conversation has ended."), never run on the tab shown: the server
asks `ConversationTabs.isRegistered` before any tool runs (`McpServer.conversationCheck`, set by the controller),
so tools that read no net refuse too. In a
conversation's call, `getVerificationResults` and `stopVerification` default to its own net's runs and its own batch
runs (a run records the conversation that started it) and refuse another net's run or another conversation's batch
run. A conversation's change report
(`ChangeTracker`) starts afresh with the first call of each agent session (`ConversationTabs.restarted`, on every
start and Reset chat) and keeps only its own net's changes; the lines not reported are capped at 200 per tab, and the
next report says how many were left out. The record is shared: a terminal agent's report takes the selected tab's
changes also when that tab has a chat conversation. Terminal agents and external clients use `/mcp` and keep following
the selection; their new tabs are selected as before.

The tools in `ToolCatalog.NEED_THE_NET_SHOWN` (the simulator, `setView`, and `openNet`, `newNet`, `convertNet`,
`mergeComponents` and `unfoldNet`, which select their new tab) change the window, not only the net: simulation mode
is the window's. `ToolCatalog` wraps them with `Workspace.requireShown`, which refuses them while the
conversation's tab is not the one shown; `startSimulation`, `importTrace`, `unfoldNet` and `randomSteps` check again
between their parts and steps. Everything else works in the background. `AgentUnfold` keeps the key of the call that
started it; when the run ends, its tab is selected unless the user has moved on to another tab, as TAPAAL's Unfold net
does, and gets its own conversation. While a conversation that is not
shown has a turn running, its tab gets a ● before its title (`GuiFrame.setAgentBusy`, drawn by `TabComponent`; the
title itself is unchanged). A conversation whose tab closed ends when its turn does, at the latest 60 s after
the tab closed (`AgentChat.scheduler`, cancelled when the turn ends in time); while it ends it does not count as having
its saved conversation open, so the net opened again reopens it. An unfolding that ends after the user moved to another tab opens its tab and selects the tab shown
again in the same EDT task, so the new tab is not shown. Stop agent cancels every running
turn; `settingsChanged` applies to every conversation.

### One undo step, all or none

Every editing tool goes through
[`EditTransaction.run`](../src/main/java/net/tapaal/mcp/edit/EditTransaction.java). It calls
`GuiModelManager.startTransaction`, runs the body, and `commit`s the collected commands as one `CompundCommand`. On a
`ToolException` or any `RuntimeException` it calls the new `GuiModelManager.abort`, which undoes the collected commands
last first, and answers "Nothing was changed: …". Commands made outside `GuiModelManager` are added with
`tx.execute` / `tx.record` (recorded before `redo()`, so a command that throws halfway is undone too). `AgentUndo`
remembers each committed step, so the agent's `undo` takes back only its own steps and `redo` only steps it undid.

### Stable uids

Elements carry uids (`HasUid`) assigned by
[`TimedArcPetriNetNetwork.uidOf`](../src/main/java/dk/aau/cs/model/tapn/TimedArcPetriNetNetwork.java) from one counter
per document. They are saved as `uid` attributes on places, transitions, arcs, annotation notes and queries, with a
`nextUid` counter ([`TimedArcPetriNetNetworkWriter`](../src/main/java/dk/aau/cs/io/TimedArcPetriNetNetworkWriter.java),
enabled only when saving a `.tapn`, so engine input is unchanged). On load,
[`TapnXmlLoader.repairUids`](../src/main/java/dk/aau/cs/io/TapnXmlLoader.java) drops malformed and duplicate uids,
moves the counter past every uid in use and assigns missing ones in a fixed order. Uids never change and are never
reused; sharing and unsharing commands hand a uid over or retire it.

### The conversation id in a saved net

The `.tapn` root may carry `agentConversation="<session id>"` and `agentClient="<AgentSetup name>"`, held by
`TimedArcPetriNetNetwork.agentConversation()` (not an undo step, not a change of the net). They are written only by the
user's Save (`TimedArcPetriNetNetworkWriter.setWriteAgentConversation`, set in `PetriNetTab.writeNetToFile`), never in
`getModel`'s XML or engine input, and read by `TapnXmlLoader` only when the id is at most 200 of `[A-Za-z0-9._:-]` and
the client a constant name; the chat reopens it only for a known agent that runs in the chat.
`PetriNetTab.saveNet` asks the static hook `PetriNetTab.openAgentConversation` (a function of the tab), set by
`AgentChat` when the chat is first opened, for that tab's conversation; it answers only when
`AcpSession.canLoadSession()` holds, and otherwise an id stored earlier stays. `AgentChatPanel.loadSavedOnce` reopens
the stored conversation in the tab's conversation the first time the chat shows that tab (`AgentChat.show` and
`selectedTabChanged`, and before Open AI agent starts an agent), once, and only while the conversation has never
started; Reset chat ends that chance. A stored id that another tab's conversation has open or is reopening
(`AcpSession.sessionIdOrPendingLoad`) is not loaded again, so two agent processes never share one session; a note
says so. A load that fails gives a short INFO note (the agent's reason is its detail) and a new session.
A second hook, `PetriNetTab.agentConversationNotSaved` (set by `AgentChat`: the tab's conversation would be stored by a
save and is not the one in its net), makes `GuiFrameController` ask before closing an unchanged tab and before
quitting (`saveBeforeClosing`, `saveBeforeClosingAll`; Save goes through the usual save path), and adds a sentence to
its question about changes. The MCP `closeTab` (`closeUnchangedTab`) never asks. Older TAPAAL versions ignore the attributes.

### No writes to the user's files

No tool writes a file. `exportNet` and `exportTrace` return text; `batchVerify` returns its table as text and writes no
CSV. Files are only read through `ReadFile`. `RawOptions` refuses engine options that write a file. Converted, merged
and unfolded nets open in new, unsaved tabs (`AgentTabs`); `closeTab` refuses a tab with unsaved changes, except an
untouched tab the agent made. When the user saves a net the agent opened from a file,
`GuiFrameController.savePendingChanges` / `save` ask first ("Save a net the AI agent opened"). The instructions tell the
agent never to edit an open `.tapn` on disk.

### Temporary files

Engine input files of agent runs are collected on the run's thread with
[`TempFiles.collecting`](../src/main/java/dk/aau/cs/util/TempFiles.java) and removed with `TempFiles.delete` (see
`AgentVerificationWorker`, `AgentBatch`, `AgentBoundedness`, `AgentWorkflow`, `VerificationRunner`). TAPAAL's own runs
keep the old behaviour: their files stay. Other temporary files: the ACP agent's empty working folder (one per run of
TAPAAL, `deleteOnExit`), the macOS terminal launch script (deletes itself when it runs), and the colored simulator's
exported model file (deleted when the interactive engine is no longer used).

### Modal dialogs

The tools in `ToolCatalog.READS_ONLY` change neither the net nor the window and run while TAPAAL shows a modal dialog
(which applies its changes only on OK). Every other call waits, off the EDT, until no modal dialog shows, for up to
`McpServer.DIALOG_WAIT_MILLIS` (60 s), and checks again on the EDT in the same task that runs it (`OnEdt.DialogGate`,
also for the EDT parts of `ENGINE` tools through `OnEdt.call`); a dialog shown meanwhile makes it wait again. The
activity indicator shows "waiting for TAPAAL's … to close", Stop agent ends the wait, and a dialog still open after
the wait gives "TAPAAL is showing a file dialog (Open or Save) and it stayed open for 60 s; ask the user to close it,
then try again." (`McpServer.visibleModalDialog` names a FileDialog so, an untitled one "dialog", others by title.)
Inside the tools, dialogs TAPAAL would show are
replaced by text: messengers that collect instead of showing, `NameTransformer.collectingNotices`,
`PetriNetTab.createNewTabQuietly`, `checkQueriesQuietly` and `convertedCopyQuietly`.

### Tool annotations

`tools/list` gives every tool MCP tool annotations (`ToolCatalog.annotations`). The `ToolCatalog.READS_ONLY` tools
have `readOnlyHint: true`; the `ToolCatalog.CHANGE_ONLY_TAPAAL` tools have `readOnlyHint: false` and
`destructiveHint: false`, as every change is an undo step in TAPAAL, no tool writes or saves a file, and closeTab
refuses a tab with unsaved changes; all have `openWorldHint: false`, as the tools reach only TAPAAL, the engines it
starts as local processes, and local files the user points to (openNet, importQueries, importTrace, batchVerify) or the agent
downloaded (readPdf).
`idempotentHint: true` is set only for clearHighlights, setView, selectTab and stopSimulation. Without annotations a
client must take the spec's defaults (destructive, open-world): Codex then sends every call to its reviewer, which
costs seconds per call. `ToolAnnotationsTest` fails for a tool in neither set.

### Simulation mode

`EditTransaction.checkEditable` refuses edits in simulation mode with one of two texts, depending on
`PetriNetTab.simulationStartedByAgent()`: the agent may stop its own simulation, but must ask the user before stopping
one the user started. It also refuses edits while an agent verification runs on the tab, or while the user has an
unfinished edit, and cancels a half-drawn arc. Verification is refused in simulation mode too.

### The token

- Created with `SecureRandom` (32 bytes, Base64 URL) and kept in the agent preferences node, which is not
  version-specific, so it survives upgrades ([`Preferences`](../src/main/java/net/tapaal/Preferences.java)).
- Compared in constant time; a wrong token gets 401.
- Masked in the activity log, in error answers, in the dialog (unless Show token), in the connection test's message, in
  the chat transcript and in the ACP agent's stderr tail.
- Never on a command line: the terminal launcher passes no token, and the chat passes it to the agent only inside
  `session/new` over stdin.
- Regenerate token and Tools > Clear all preferences restart or stop the endpoint, so the old token stops working.

### The ACP refusal policy

In [`AcpSession`](../src/main/java/net/tapaal/mcp/acp/AcpSession.java), while "Refuse the agent's requests to change
files or run commands" is on (the default):

- `initialize` offers no `fs` and no `terminal` capabilities; any other client method gets "method not found".
- `session/request_permission`: kinds in `READ_ONLY_KINDS` (`read`, `search`, `think`, `fetch`, `switch_mode`) pass to
  the user. Kinds `delete`, `move` and `execute` are always refused. Any other kind, or none, is refused unless the
  title is exactly `mcp__tapaal__<tool>` or `tapaal: <tool>` for a tool the endpoint offers. TAPAAL's own tools are
  allowed without asking (outside the `NEVER_TAPAAL_KINDS`), refused or not.
- For claude-agent-acp, `session/new` `_meta` sets `disallowedTools` (`CLAUDE_CHANGING_TOOLS`: Bash, PowerShell, Monitor,
  Write, Edit, MultiEdit, NotebookEdit, EnterWorktree, ExitWorktree, Agent, Task), `allowDangerouslySkipPermissions`
  false, `settingSources` `["user"]` and `strictMcpConfig`. Other agents ignore this `_meta`.
- Claude Code saves "don't ask again for …" in its working folder's local settings, which `settingSources` leaves out. So
  `AcpSession` keeps these answers itself (`ALLOWED`, for all conversations until TAPAAL exits) and gives them again when the
  same agent offers the same option; only for the kinds `read`, `search` and `fetch`, and only for options that name
  what they allow.
- A session mode that acts without asking (`doesNotAsk`: bypass, accept, auto, yolo, …) is switched to one that asks
  (`default`, for claude-agent-acp named "Manual"); when that fails, the chat warns.
- The agent runs in an empty temporary folder (`workFolder`), not the net's folder.

The policy only answers what the agent asks; an agent configured not to ask is outside it. The dialog's tooltip says so.

## Changes outside net.tapaal.mcp

From `git diff --stat 7d2b84fc1..HEAD -- ':!src/main/java/net/tapaal/mcp' ':!src/test'`:

**Build and CI**

- [`build.gradle`](../build.gradle): `--release 17` for Java and Kotlin; tests run headless with a test preferences node,
  the build JVM's temp directory and `tapaal.test.engineDir`; the `gui` tag is excluded and run by a new `guiTest` task;
  Apache PDFBox and its JBIG2 plugin for `readPdf`.
- [`.github/workflows/build.yml`](../.github/workflows/build.yml): fetches the engines for the engine tests when it can,
  else warns and skips them; actions v5.
- [`.github/workflows/release.yml`](../.github/workflows/release.yml): actions v5.

**Startup, preferences, window**

- [`TAPAAL.java`](../src/main/java/net/tapaal/TAPAAL.java): starts the endpoint at startup when enabled; a failure goes to
  the status bar.
- [`Preferences`](../src/main/java/net/tapaal/Preferences.java): the agent settings in their own node; the
  `tapaal.prefs.node` override for tests.
- [`TAPAALGUI`](../src/main/java/pipe/gui/TAPAALGUI.java): no main window in a headless JVM.
- [`GuiFrame`](../src/main/java/pipe/gui/GuiFrame.java): the two Tools menu items, the status bar slot, the agent side
  area, a tab selection listener (also told when a tab is removed), `setAgentBusy` for the busy marker.
- [`GuiFrameController`](../src/main/java/net/tapaal/gui/GuiFrameController.java): `closeUnchangedTab`; the save question
  for nets the agent opened; a failed save keeps the net changed; the endpoint stops on exit and on Clear all preferences.
- [`TabActions`](../src/main/java/net/tapaal/gui/TabActions.java): `saveNet` returns whether it wrote the file.
- [`TabComponent`](../src/main/java/pipe/gui/TabComponent.java): shows a tab's own tooltip ("Opened by the AI agent from …"),
  and ● before the title (not part of it) while the tab's chat conversation answers in the background.
- [`DrawingSurfaceImpl`](../src/main/java/pipe/gui/canvas/DrawingSurfaceImpl.java): an overlay layer for the badges.
- [`GripDivider`](../src/main/java/net/tapaal/swinghelpers/GripDivider.java) (new): the divider between a net's side
  panels and its canvas is drawn as a grip, like the agent area's, its dots level with it.
- [`FileDropTarget.kt`](../src/main/java/net/tapaal/gui/FileDropTarget.kt): a drag of anything but files onto the window
  is refused instead of throwing `UnsupportedFlavorException`.
- [`PetriNetObjectWithLabel`](../src/main/java/pipe/gui/petrinet/graphicElements/PetriNetObjectWithLabel.java): name
  labels are aligned to the grid at the current zoom, so a zoomed label stays where it is at 100%.
- [`PetriNetTab`](../src/main/java/pipe/gui/petrinet/PetriNetTab.java): quiet tab creation and conversion, in-place net
  replacement, the agent side panel, the opened-by-agent file, the simulation owner, `saveNet` result, change count,
  `cancelPendingGesture`, and the `openAgentConversation` hook that `saveNet` asks for the tab's chat conversation; the
  side panels left of the canvas start `SIDE_PANEL_DEFAULT_WIDTH` (260) wide and may be dragged down to
  `SIDE_PANEL_MIN_WIDTH` (230), taking the width they get (`WidthTrackingView`); after a constant edit, its undo or
  redo, every component's labels are refreshed (`constantsChanged`).
- [`QueryPane`](../src/main/java/net/tapaal/gui/petrinet/widgets/QueryPane.java): the agent's last result in a query's
  tooltip, and highlight badges and passages.

**Undo and model**

- [`GuiModelManager`](../src/main/java/net/tapaal/gui/petrinet/model/GuiModelManager.java): `commit` returns the step,
  new `abort`, `addToTransaction`, `inTransaction`; edits join an open transaction; `toggleUrgentTrans` returns a result
  instead of showing a dialog.
- [`UndoManager`](../src/main/java/pipe/gui/petrinet/undo/UndoManager.java): change listeners, a modification count,
  and read access to the next undo and redo steps.
- [`HasUid`](../src/main/java/dk/aau/cs/model/tapn/HasUid.java) (new), `TimedPlace`, `TAPNElement`, `SharedTransition`,
  `TimedArcPetriNet`, [`AnnotationNote`](../src/main/java/pipe/gui/petrinet/graphicElements/AnnotationNote.java): uids.
- [`TimedArcPetriNetNetwork`](../src/main/java/dk/aau/cs/model/tapn/TimedArcPetriNetNetwork.java): the uid counter,
  lookup and retired uids; in-place content replacement; the stored chat conversation (`AgentConversation`); updating
  a constant also updates the color-specific invariants and arc intervals that use it.
- [`ConstantStore`](../src/main/java/dk/aau/cs/model/tapn/ConstantStore.java) and the constant commands (`Add`, `Remove`,
  `Update` and the `Real` variants, `EditConstantsCommand`): refresh the store's own tab, not the selected one.
- [`NetworkMarking`](../src/main/java/dk/aau/cs/model/tapn/NetworkMarking.java): uses the shared place's own network, not
  the selected tab's.
- [`ExpressionContext`](../src/main/java/dk/aau/cs/model/CPN/Expressions/ExpressionContext.java),
  [`TupleExpression`](../src/main/java/dk/aau/cs/model/CPN/Expressions/TupleExpression.java): a tuple is of its own
  product type when two product types have the same constituents (`Pos = A x A`, `Pair = A x A`).
- [`ProductType`](../src/main/java/dk/aau/cs/model/CPN/ProductType.java): a copy keeps its constituents, so copying a
  component with a product `.all` marking works.
- `MakePlaceSharedCommand`, `MakePlaceNewSharedCommand`, `UnsharePlaceCommand`, `DeleteSharedPlaceCommand`,
  `DeleteTimedPlaceCommand`, new [`InclusionPlacesChange`](../src/main/java/net/tapaal/gui/petrinet/undo/InclusionPlacesChange.java),
  and their callers `DeleteSharedPlaceOrTransitionAction`, `PlaceEditorPanel`, `StatisticsPanel`: discrete-inclusion
  lists follow sharing, unsharing and deleting (with undo); uids are handed over; undoing a share restores SMC
  observations.
- `RenamePlaceTCTLVisitor`, `RenameTransitionTCTLVisitor` (used by `RenameTimedPlaceCommand`,
  `RenameTimedTransitionCommand`): a rename rewrites the element of its own component in queries, not a same-named
  element of another component.
- [`TAPNQuery`](../src/main/java/net/tapaal/gui/petrinet/verification/TAPNQuery.java): uid; a copy gets its own
  inclusion list.
- [`Transition`](../src/main/java/pipe/gui/petrinet/graphicElements/Transition.java): undoing a rotation turns back by
  that rotation, not the total angle.
- [`TemplateExplorer`](../src/main/java/net/tapaal/gui/petrinet/editor/TemplateExplorer.java): an undone component
  deletion returns to its place in the list.
- [`DataLayer`](../src/main/java/pipe/gui/petrinet/dataLayer/DataLayer.java): new arc ids checked against every arc.
- `ModelViolation`: the urgent-transition violation; `ConstantsPane`, `SharedPlacesAndTransitionsPanel`: accessors.
- [`CopyPastImportExport.kt`](../src/main/java/net/tapaal/copypaste/CopyPastImportExport.kt): a failed paste closes its
  transaction.
- `TimedPlaceComponent`, `TimedInputArcComponent`, `TimedTransportArcComponent`, `TransitionFiringComponent`,
  `EnabledTransitionsList`, `AnimationHistoryList`: read the preferences directly or guard against no main window,
  so tabs work headless.

**Files and XML**

- [`XmlUtil`](../src/main/java/dk/aau/cs/io/XmlUtil.java): `safeDocumentBuilderFactory` (no external DTDs or
  entities), used by `TapnXmlLoader`, `TapnLegacyXmlLoader`, `PNMLoader`, `XMLQueryLoader` and
  `VerifyTAPNTraceParser`.
- `TapnXmlLoader`, `TapnEngineXmlLoader`, `PNMLoader`, `TAPNQueryLoader`, `TimedArcPetriNetNetworkWriter`: uids;
  `TapnXmlLoader` and the writer also the `agentConversation` and `agentClient` root attributes.
- [`XMLQueryLoader`](../src/main/java/dk/aau/cs/io/queries/XMLQueryLoader.java): reads from text, takes the net's lens
  and a hook for the CTL/LTL/HyperLTL question, reports why a query was skipped.
- [`TraceImportExport`](../src/main/java/dk/aau/cs/io/TraceImportExport.java), [`Export`](../src/main/java/pipe/gui/petrinet/Export.java),
  [`TikZExporter`](../src/main/java/net/tapaal/export/TikZExporter.java), [`PNMLWriter`](../src/main/java/dk/aau/cs/io/PNMLWriter.java):
  text variants of the file exports; a messenger parameter.
- [`NameTransformer`](../src/main/java/dk/aau/cs/util/NameTransformer.java): collects the renamed-names notice instead of
  a dialog.

**Engines and verification**

- [`TempFiles`](../src/main/java/dk/aau/cs/util/TempFiles.java) (new), used by `VerifyTAPNExporter` and the `Verify*Options`.
- [`EngineProcesses`](../src/main/java/dk/aau/cs/verification/EngineProcesses.java) (new), `EngineHelperFunctions`,
  [`ProcessRunner`](../src/main/java/dk/aau/cs/verification/ProcessRunner.java): every engine is registered and killed,
  with its children, when TAPAAL exits.
- [`InteractiveHandle`](../src/main/java/dk/aau/cs/verification/VerifyTAPN/InteractiveHandle.java): a stop that is safe
  to call twice and from several threads.
- [`MemoryMonitor`](../src/main/java/dk/aau/cs/util/MemoryMonitor.java): agent engines are left out of the shared
  monitor (`privately`).
- `VerifyPN`, `VerifyTAPN`, `VerifyDTAPN`, `RunVerificationBase`, `KBoundAnalyzer`: use the given messenger and lens.
- [`Verifier`](../src/main/java/net/tapaal/gui/petrinet/verification/Verifier.java): `--trace-original-net` for verifydtapn
  only on colored nets; helpers for the boundedness check; `hasNonzeroTokenAges` for a given marking.
- `VerifyPNOutputParser`, `VerifyTAPNOutputParser`, `VerifyDTAPNOutputParser`: the transition and place statistics are
  read in linear time.
- `VerificationOptions`: the paths of the unfolded net and queries belong to the options object (they were static);
  with custom engine options they are read from the options' text.
- [`ColorBindingParser`](../src/main/java/dk/aau/cs/verification/VerifyTAPN/ColorBindingParser.java): the colors of an
  engine's binding are read in the variable's own color type.
- [`UnfoldNet`](../src/main/java/net/tapaal/gui/petrinet/verification/UnfoldNet.java),
  [`WorkflowDialog`](../src/main/java/net/tapaal/gui/petrinet/dialog/WorkflowDialog.java),
  [`BatchProcessingWorker`](../src/main/java/dk/aau/cs/verification/batchProcessing/BatchProcessingWorker.java): static
  helpers and hooks split out so the agent runs reuse them; the GUI's behaviour is unchanged.
- [`Animator`](../src/main/java/pipe/gui/petrinet/animation/Animator.java): starting the colored interactive engine and
  firing with a binding without dialogs; forgetting a trace list; taking back a step.
- [`TAPAALSMCQueryParsing.jj`](../src/main/javacc/dk/aau/cs/TCTL/SMCParsing/TAPAALSMCQueryParsing.jj): `deadlock` in
  SMC queries.

### Behaviour changes for users who never use an agent

- Saved `.tapn` files always contain `uid` attributes and `nextUid`. Older TAPAAL versions ignore them.
- A net saved while it has a chat conversation gets `agentConversation` and `agentClient` on its root. Older TAPAAL
  versions ignore them; without the chat nothing changes.
- Loading a single trace clears an earlier HyperLTL trace list.
- verifydtapn on an uncolored timed net no longer gets `--trace-original-net`, so its traces are timed traces again.
- The statistics of a large unfolded net are read in milliseconds instead of minutes to hours after the engine ended.
- Undoing the sharing of a place restores the SMC observations the sharing rewrote.
- The side panels left of the canvas (components, shared places and transitions, queries, constants) start 260 pixels
  wide and may be dragged down to 230, taking the width they get instead of being cut off at the right; before, they
  started as wide as their contents wanted and could not be made narrower.
- Renaming a local place or transition rewrites only the queries naming it in its own component (and names without a
  component); before, `Other.P` in a query was renamed too, and so was it by the undo
  (`RenamePlaceTCTLVisitor`, `RenameTransitionTCTLVisitor`).
- Renaming a constant, or changing its value, also updates the color-specific invariants and arc intervals that use it;
  before, they kept the old name and value. The editor's labels show a renamed constant at once, also after undo and
  redo (`PetriNetTab.constantsChanged`); before, undoing a rename left the new name on the canvas.
- Net, PNML, query and trace files are parsed without external DTDs or entities.
- A failed save keeps the net marked as changed, and closing the tab or exiting stops instead of losing the changes.
- The build compiles against Java 17's class library (`--release 17`).
- Not in that section of the PR description: engines still running are killed, with their children, when TAPAAL exits
  normally; an SMC query `F deadlock` is saved as `<deadlock/>` and loads again; new arc ids are checked against every
  arc. The PR's Known limits list the other fixes made along the way (rotation undo, component deletion undo, query
  copies, discrete-inclusion lists, trace export).

## Suggested review order

1. **TAPAAL hooks.** `GuiModelManager`, `UndoManager`, `TimedArcPetriNetNetwork`, `TapnXmlLoader`,
   `TimedArcPetriNetNetworkWriter`, `GuiFrameController`, `PetriNetTab`, `GuiFrame`, `Preferences`, `TAPAAL.java`. Look
   for: unchanged behaviour when no agent is involved, `abort` undoing in reverse order, uid repair on duplicate or
   malformed input, the save question, the endpoint stopped on exit.
2. **server and json.** `McpServer`, `McpServerController`, `AgentActivity`, `Json`, `JsonSchema`. Look for: bind
   address, Host/Origin/token checks before any work, body limit, one call at a time, token redaction in every logged or
   returned string, the modal-dialog check.
3. **tools and model.** `ToolRegistry`, `ToolCatalog`, `OnEdt`, `ReadFile`, `ReadingTools`, `ChangeTracker`,
   `WorkspaceTools`, `Ids`, `NetSummary`, `NetSnapshot`, `ElementResolver`, `ProblemCollector`. Look for: EDT use, no
   file writes, `closeTab` refusing unsaved tabs, change tracking not reporting the agent's own edits.
4. **edit.** `EditTransaction`, `EditNet`, `AgentUndo`, `SetQueriesCommand`, `NetReplacer`, `ReplaceNetCommand`,
   `NewQuery`, `QueryOptionsTools`, `LayeredLayout`, `LayoutWarnings`. Look for: every change through a command inside the
   transaction, refusals in simulation mode, `NewQuery` and `QueryOptionsTools` restating the query dialog's rules.
5. **verify and simulate.** `VerificationRunner`, `AgentVerificationWorker`, `AgentUnfold`, `AgentBatch`,
   `AgentWorkflow`, `AgentBoundedness`, `RawOptions`, `TraceMapper`, `SimulatingTools`, `TraceFiles`. Look for: the net
   copy taken on the EDT, temp file cleanup, engines killed on stop, no dialogs, the simulation owner rule.
6. **explain.** `Highlights`, `HighlightOverlay`, `HighlightNotesPanel`, `ViewTool`. Look for: nothing written into the
   net, the file or the undo history.
7. **ui and acp.** `ConnectAgentDialog`, `AgentSetup`, `AgentTerminal`, `AgentLauncher`, `AgentChat*`, `AgentSideArea`,
   `AcpConnection`, `AcpSession`, `ChatModel`, `ChatFormat`. Look for: the token never on a command line or in the UI
   unmasked, shell quoting in `AgentTerminal`, the refusal policy, HTML escaping in `ChatFormat`.

## Testing

- `./gradlew test` runs the JUnit 5 tests headless (`java.awt.headless=true`). Tests tagged `gui` are excluded and run
  with `./gradlew guiTest`; no test carries that tag at present.
- Tests tagged `engine` run the verification engines. `build.gradle` sets `tapaal.test.engineDir` to the nearest
  `engines` folder above the project, else the folder holding `verifydtapn/`. Override it with
  `-Ptapaal.test.engineDir=<folder>`. A test whose engine is missing is aborted (reported as skipped) with the path it
  expected.
- [`TestEnvironmentExtension`](../src/test/java/net/tapaal/testing/TestEnvironmentExtension.java) applies to every test
  (autodetected through `META-INF/services` and
  [`junit-platform.properties`](../src/test/resources/junit-platform.properties)). It points the preferences at the
  `tapaal-test` node, so an IDE run never touches the user's settings, and restores the global Grid setting after each
  test.
- The default timeout is 2 minutes per test (`junit.jupiter.execution.timeout.default`).
- [`FakeAcpAgent`](../src/test/java/net/tapaal/mcp/acp/FakeAcpAgent.java) is a scripted ACP agent run as its own
  process, with behaviours for permissions, modes, login, crashes and silence; `AcpSessionTest` drives it.
- CI (`build.yml`) fetches the engines with `tools/release/fetch-engines.sh linux64`. If that fails, the build passes
  `-Ptapaal.test.engineDir=/nonexistent`, the engine tests are skipped, and a warning appears on the check and in the
  run summary. Set the `ENGINES_TOKEN` secret if the default token cannot read the engine repositories.
- The build compiles with `--release 17`, so an API newer than Java 17 fails locally, not only on CI.

## How to add a tool

Start from a small existing tool, such as `checkSyntax` in
[`ReadingTools`](../src/main/java/net/tapaal/mcp/tools/reading/ReadingTools.java).

1. Write a `new Tool(name, group, description, inputSchemaJson, mark, handler)`. The group is one of
   `ToolRegistry.GROUPS`. The description says what the tool does, what it answers and when to use it; the agent reads
   nothing else. The schema is a JSON object schema in the subset `JsonSchema` supports; set
   `"additionalProperties": false`.
2. Choose the `ThreadMark`: `EDT` for anything quick, `ENGINE` for work that waits (an engine, a file read), with its
   model access through `OnEdt.call`.
3. In the handler, get the tab from the `Workspace` (never `TAPAALGUI` directly), start the answer with
   `ReadingTools.header`, and throw `ToolException` with a plain explanation for expected failures.
4. To change the net, wrap the change in `EditTransaction.run(tab, tx -> …)` and make every change through
   `GuiModelManager` or a command passed to `tx.execute`. Use the group `editing` or `simulating` so the change
   tracking does not report the agent's change as the user's.
5. Never write a file; return text, with images (`ToolResult.ok(text, images)`) only where text cannot do. Read files only with `ReadFile`.
6. Register it in [`ToolCatalog.build`](../src/main/java/net/tapaal/mcp/tools/ToolCatalog.java), and mention it in
   `ToolCatalog.instructions()` if the agent needs to know when to use it. The chat's refusal policy allows it by name
   automatically (`McpServerController.toolNames`). Classify it in `ToolCatalog.READS_ONLY` or
   `ToolCatalog.CHANGE_ONLY_TAPAAL` for its MCP annotations (see Tool annotations).
7. Test it headless against a fake `Workspace` (see `ReadingToolsTest` or `WorkspaceToolsTest`); tag tests that need an
   engine `engine`.

## Known limits

- An undo of `replaceModel` or `replaceComponent` reinstalls the whole query list.
- `NewQuery` and `QueryOptionsTools` restate the query dialog's rules; keep them in step with `QueryDialog` by hand.
- If creating a temporary file fails, the `Verify*Options` constructors show an error dialog, even in an agent run
  (colored nets with traces or unfolding).
- Untimed UPPAAL traces cannot be loaded into the simulator.
- The user's own Verify is not blocked during an agent run; the two use separate temporary files.
- `verifyta*.xml` engine input files are left in the temp directory (as before this change).
- TAPAAL's query dialog saves null or default `hashTableSize`, `extrapolation` and `category` values (as before).
- Not tested: `randomSteps` across an endpoint restart, the indicator timer on a real display, and an unfolding that
  fails after its tab has opened.
- The HyperLTL grammar has no `->` or `<->`, and its parse error points at the quantifier before them; the tool's error
  message works around this.
- TAPAAL's loader shifts annotation notes by one pixel on each load (as before), so `replaceComponent` and
  `replaceModel` move notes by 1 px.
- While an unfolding runs, the status bar tooltip and the edit refusal still say "verification".
- TAPAAL's own GUI unfold (unchanged) opens its tab off the EDT, and its cancel path calls `Thread.stop()`, which Java
  20+ rejects.
- A note's background is not saved in the `.tapn` file (as before).
- Older files may name a place in a discrete-inclusion list that is no longer in the net; the tools show such entries
  as "no longer in the net".
- TAPAAL's XML Queries export leaves out SMC queries (as before); `exportNet` says how many.
- The READMEs and launch4j say Java 11, but the build targets 17 (as before). `jdk.httpserver` is in both.
- The engine process registry relies on a JVM shutdown hook, which does not run on `kill -9` or a crash.
