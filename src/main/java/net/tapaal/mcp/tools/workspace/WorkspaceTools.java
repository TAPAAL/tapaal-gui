package net.tapaal.mcp.tools.workspace;

import dk.aau.cs.util.NameTransformer;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.tools.ReadFile;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.verify.VerificationRunner;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.swingcomponents.filebrowser.FileBrowser;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * openNet, newNet, selectTab, closeTab, convertNet ({@link ConvertNet}) and mergeComponents ({@link MergeComponents}). openNet and newNet open a net in a new tab and select it, through TAPAAL's own loading code, but report what
 * TAPAAL would show in dialogs (loader warnings, adjusted queries, renamed .xml files) in the answer instead.
 */
public final class WorkspaceTools {
    public static final String GROUP = "workspace";
    static final String EXAMPLES = "Example nets/";

    /**
     * The handover property of the tools that open a net in a new tab (openNet, newNet, convertNet, mergeComponents):
     * in TAPAAL's chat, where each tab has its own conversation, the task its conversation starts with.
     */
    static final String HANDOVER_PROPERTY = "\"handover\": {\"type\": \"string\", \"description\": \"Only in TAPAAL's chat, where "
        + "each net tab has its own conversation and you cannot work on the new tab: the task for the new tab's conversation, "
        + "which starts on it at once and knows nothing else of yours. Write it to stand alone: what to build or do and "
        + "everything it needs (the design, names, queries, expected results). Elsewhere it is ignored and you work on the "
        + "new net yourself.\"}";
    /** The tabs chat conversations opened, each with the tab of the conversation that opened it (for handOver). */
    private static final Map<PetriNetTab, PetriNetTab> OPENED_BY = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    /** The handover of the call being made, for {@link #open}; set by {@link #handingOver}. */
    private static final ThreadLocal<String> HANDOVER = new ThreadLocal<>();

    /** Runs {@code call} (a tool that opens a net in a new tab) with its handover argument, for {@link #open}. */
    static String handingOver(Map<String, Object> args, java.util.concurrent.Callable<String> call) throws ToolException {
        Object handover = args.get("handover");
        if (handover != null && !(handover instanceof String)) throw new ToolException("handover must be text.");
        String before = HANDOVER.get();
        HANDOVER.set(handover == null || ((String) handover).isBlank() ? null : ((String) handover).strip());
        try {
            return call.call();
        } catch (ToolException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            HANDOVER.set(before);
        }
    }

    private WorkspaceTools() {}

    public static List<Tool> all(Workspace ws) {
        return List.of(
            new Tool("openNet", GROUP,
                "Opens a net in a new tab and selects it, so the following calls act on it. Give example (a net from "
                    + "TAPAAL's File > Example nets, e.g. \"intro-example\") or path (an absolute path to a .tapn, .xml or "
                    + ".pnml file). A file that is already open is selected instead. Not an undo step. Answers the tab name, "
                    + "the net type and the getModel summary without elements.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"example\": {\"type\": \"string\", \"description\": \"Name of a shipped example net, with or without .tapn.\"}, "
                    + "\"path\": {\"type\": \"string\", \"description\": \"Absolute path of a .tapn, .xml or .pnml file.\"}, "
                    + HANDOVER_PROPERTY
                    + "}, \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> {
                    String example = (String) args.get("example");
                    String path = (String) args.get("path");
                    if ((example == null) == (path == null)) {
                        throw new ToolException("Give either example (the name of a shipped example net) or path (an absolute file path).");
                    }
                    return ToolResult.ok(handingOver(args, () -> example != null ? openExample(ws, example) : openFile(ws, path)));
                }),
            new Tool("newNet", GROUP,
                "Creates an empty net with one component in a new tab and selects it, like TAPAAL's File > New. The type "
                    + "flags are those of the New dialog; stochastic needs timed and no game. Not an undo step. In TAPAAL's chat "
                    + "the new tab gets a conversation of its own and you keep working on your net: give handover, the task "
                    + "its conversation starts on (e.g. building the net), or the new net stays empty.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"name\": {\"type\": \"string\", \"description\": \"Tab name; .tapn is added. Default: New Petri net N.\"}, "
                    + "\"timed\": {\"type\": \"boolean\", \"default\": true, \"description\": \"Time semantics (timed-arc Petri net).\"}, "
                    + "\"game\": {\"type\": \"boolean\", \"default\": false, \"description\": \"Game semantics (controllable and uncontrollable transitions).\"}, "
                    + "\"colored\": {\"type\": \"boolean\", \"default\": false, \"description\": \"Colored tokens.\"}, "
                    + "\"stochastic\": {\"type\": \"boolean\", \"default\": false, \"description\": \"Stochastic semantics (delay distributions).\"}, "
                    + HANDOVER_PROPERTY
                    + "}, \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> ToolResult.ok(handingOver(args, () -> newNet(ws, (String) args.get("name"), flag(args, "timed", true),
                    flag(args, "game", false), flag(args, "colored", false), flag(args, "stochastic", false))))),
            new Tool("selectTab", GROUP,
                "Selects an open tab, as clicking it in TAPAAL's tab bar does, so the following calls act on its net. Give the "
                    + "tab's title as getContext lists it under \"Open tabs\" (.tapn may be left out). Not an undo step. Answers "
                    + "like openNet.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"tab\": {\"type\": \"string\", \"description\": \"Title of an open tab, e.g. \\\"intro-example.tapn\\\".\"}"
                    + "}, \"required\": [\"tab\"], \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> ToolResult.ok(selectTab(ws, (String) args.get("tab")))),
            new Tool("closeTab", GROUP,
                "Closes a tab that has no unsaved changes (default: the selected tab). It never saves and never asks: a tab "
                    + "with unsaved changes, or whose chat conversation is not saved, is refused, and only the user can save it or discard its changes. Also refused "
                    + "while the tab is in simulation mode or an agent verification runs on it. Your highlights and undo "
                    + "history in that tab go with it. Answers the open tabs afterwards.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"tab\": {\"type\": \"string\", \"description\": \"Title of an open tab; default: the selected tab.\"}"
                    + "}, \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> ToolResult.ok(closeTab(ws, (String) args.get("tab")))),
            ConvertNet.tool(ws),
            MergeComponents.tool(ws),
            new Tool("handOver", GROUP,
                "Only in TAPAAL's chat: starts the conversation of a tab you opened (openNet, newNet, convertNet, "
                    + "mergeComponents) on a task, when you did not give handover then. Each net tab has its own conversation "
                    + "and you cannot work on that tab; its conversation starts on the task at once and knows nothing else "
                    + "of yours, so state the whole task and everything it needs. Refused once that conversation has begun.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"tab\": {\"type\": \"string\", \"description\": \"Title of the tab you opened.\"}, "
                    + "\"task\": {\"type\": \"string\", \"description\": \"The task, stated so that it stands alone.\"}"
                    + "}, \"required\": [\"tab\", \"task\"], \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> ToolResult.ok(handOver(ws, (String) args.get("tab"), (String) args.get("task"))))
        );
    }

    private static boolean flag(Map<String, Object> args, String name, boolean otherwise) {
        Object value = args.get(name);
        return value == null ? otherwise : (Boolean) value;
    }

    // ---------------------------------------------------------------- openNet

    static String openExample(Workspace ws, String requested) throws ToolException {
        String wanted = withoutTapn(requested.strip());
        List<String> names = exampleNames();
        String name = null;
        for (String n : names) {
            if (n.equalsIgnoreCase(wanted)) name = n;
        }
        if (name == null) {
            List<String> close = closeNames(wanted, names);
            throw new ToolException("There is no example net \"" + requested + "\". "
                + (close.isEmpty() ? "The example nets are: " + String.join(", ", names) + "." : "Did you mean " + String.join(", ", close) + "?"));
        }
        String title = name + ".tapn";
        for (PetriNetTab tab : ws.allTabs()) {
            if (tab.getFile() == null && tab.getTabTitle().equals(title)) {
                String elsewhere = alreadyOpenElsewhere(ws, tab);
                if (elsewhere != null) return answer(ws, tab, elsewhere, List.of());
                ws.select(tab);
                return answer(ws, tab, "Example net " + name + " was already open in this tab; selected it (it may have changes). "
                    + "For a fresh copy ask the user to close that tab first.", List.of());
            }
        }
        InputStream in = WorkspaceTools.class.getClassLoader().getResourceAsStream(EXAMPLES + title);
        if (in == null) throw new ToolException("TAPAAL could not read the example net " + name + ".");
        List<String> notes = new ArrayList<>();
        PetriNetTab tab;
        try (in) {
            tab = load(in, title, notes);
        } catch (IOException e) {
            throw new ToolException("TAPAAL could not read the example net " + name + ": " + e.getMessage());
        }
        String ownConversation = open(ws, tab, true); // as the Example nets menu does
        return answer(ws, tab, "Opened example net " + name + " in a new tab and selected it." + (ownConversation == null ? "" : " " + ownConversation), notes);
    }

    /** The largest net file openNet reads (TAPAAL's File > Open has no limit). */
    static final long MAX_NET_BYTES = 64L * 1024 * 1024;

    static String openFile(Workspace ws, String path) throws ToolException {
        File file = new File(path.strip());
        if (!file.isAbsolute()) throw new ToolException("The path " + path + " is not absolute; give the full path of the file.");
        if (!file.exists()) throw new ToolException("There is no file " + file + ".");
        if (file.isDirectory()) throw new ToolException(file + " is a folder, not a net file.");
        if (!file.canRead()) throw new ToolException("TAPAAL cannot read " + file + " (no permission).");
        String lower = file.getName().toLowerCase(Locale.ROOT);
        boolean pnml = lower.endsWith(".pnml");
        boolean xml = lower.endsWith(".xml");
        if (!pnml && !xml && !lower.endsWith(".tapn")) {
            throw new ToolException("TAPAAL opens .tapn files (and .xml files of older TAPAAL versions and .pnml files); " + file.getName() + " is none of these.");
        }
        if (!file.isFile()) throw new ToolException(file + " is not a regular file; give the path of a net file.");
        if (file.length() > MAX_NET_BYTES) {
            throw new ToolException(file + " is more than the " + MAX_NET_BYTES + " bytes openNet reads; ask the user to open it in TAPAAL.");
        }
        for (PetriNetTab tab : ws.allTabs()) {
            if (tab.getFile() != null && sameFile(tab.getFile(), file)) {
                String elsewhere = alreadyOpenElsewhere(ws, tab);
                if (elsewhere != null) return answer(ws, tab, elsewhere, List.of());
                ws.select(tab);
                return answer(ws, tab, "The file was already open in this tab; selected it (it may have unsaved changes).", List.of());
            }
        }
        List<String> notes = new ArrayList<>();
        PetriNetTab tab;
        try {
            if (pnml) {
                tab = NameTransformer.collectingNotices(notes, () -> PetriNetTab.createNewTabFromPNMLFile(file));
                if (tab == null) throw new ToolException("TAPAAL could not read " + file + " as PNML.");
                notes.add("Imported from PNML: saving creates a .tapn file.");
            } else {
                String name = xml ? file.getName().substring(0, file.getName().length() - 4) + ".tapn" : file.getName();
                // read once, within the size limit, then loaded from memory
                tab = load(new java.io.ByteArrayInputStream(ReadFile.read(file.getPath(), "net file", MAX_NET_BYTES)), name, notes);
                if (xml) {
                    notes.add("TAPAAL now uses .tapn instead of .xml, so the tab is named " + name + " and saving creates a new file; "
                        + "the user may delete the .xml file afterwards.");
                } else {
                    tab.setFile(file);
                    // so that the user's Save does not write the agent's edits into the file unasked
                    tab.markOpenedByAgent(file);
                }
            }
        } catch (ToolException e) {
            throw e;
        } catch (Exception e) {
            throw new ToolException("TAPAAL could not open " + file + ": " + oneLine(e.getMessage() == null ? e.toString() : e.getMessage()));
        }
        FileBrowser.userPath = file.getParent(); // as File > Open: the next file dialog starts there
        if (tab.network().paintNet() && !tab.currentTemplate().getHasPositionalInfo()
            && tab.currentTemplate().guiModel().getPlaces().length + tab.currentTemplate().guiModel().getTransitions().length > 0) {
            notes.add("The net has no layout; improveLayout can lay out its components.");
        }
        String ownConversation = open(ws, tab, false);
        return answer(ws, tab, "Opened " + file + " in a new tab and selected it." + (ownConversation == null ? "" : " " + ownConversation), notes);
    }

    /** TAPAAL's loading of a .tapn stream into a new tab, with what it would show in dialogs added to {@code notes}. */
    private static PetriNetTab load(InputStream in, String name, List<String> notes) throws ToolException {
        PetriNetTab tab;
        try {
            tab = NameTransformer.collectingNotices(notes, () -> PetriNetTab.createNewTabQuietly(in, name, true, notes));
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.toString() : e.getMessage();
            throw new ToolException("TAPAAL could not open " + name + ": " + oneLine(message.replaceFirst("(?s)^TAPAAL encountered an error while loading the file: [^\\n]*\\s*", "")));
        }
        String queries = PetriNetTab.checkQueriesQuietly(tab);
        if (!queries.isEmpty()) notes.add(queries);
        if (!tab.network().paintNet()) notes.add("The net is too big for TAPAAL to draw; the canvas stays empty.");
        return tab;
    }

    private static boolean sameFile(File a, File b) {
        try {
            return Files.isSameFile(a.toPath(), b.toPath());
        } catch (IOException e) {
            return a.getAbsoluteFile().equals(b.getAbsoluteFile());
        }
    }

    // ---------------------------------------------------------------- newNet

    static String newNet(Workspace ws, String requestedName, boolean timed, boolean game, boolean colored, boolean stochastic) throws ToolException {
        if (stochastic && !timed) throw new ToolException("A stochastic net must be timed; TAPAAL has no untimed stochastic nets.");
        if (stochastic && game) throw new ToolException("A stochastic net cannot be a game; TAPAAL has no stochastic games.");
        List<String> titles = new ArrayList<>();
        for (PetriNetTab tab : ws.allTabs()) titles.add(tab.getTabTitle());
        String title;
        if (requestedName == null || requestedName.isBlank()) {
            int n = 1;
            while (titles.contains("New Petri net " + n + ".tapn")) n++;
            title = "New Petri net " + n + ".tapn";
        } else {
            String name = requestedName.strip();
            if (name.contains("/") || name.contains("\\")) throw new ToolException("The name " + name + " must not contain / or \\.");
            title = name.toLowerCase(Locale.ROOT).endsWith(".tapn") ? name : name + ".tapn";
            if (titles.contains(title)) throw new ToolException("A tab named " + title + " is already open; choose another name.");
        }
        PetriNetTab tab = PetriNetTab.createNewEmptyTab(title, timed, game, colored, stochastic);
        String ownConversation = open(ws, tab, false); // as the New dialog does
        List<String> notes = colored && game ? List.of("No engine verifies colored games; TAPAAL only lets you model them.") : List.of();
        Template component = tab.allTemplates().iterator().next();
        return answer(ws, tab, "Created an empty net in a new tab and selected it; its component is "
            + component.model().name() + "." + (ownConversation == null ? "" : " " + ownConversation), notes);
    }

    // ---------------------------------------------------------------- selectTab and closeTab

    /** The open tab titled {@code title} (.tapn may be left out; case is ignored when no title matches exactly). */
    static PetriNetTab tabTitled(Workspace ws, String title) throws ToolException {
        String wanted = title.strip();
        List<PetriNetTab> tabs = ws.allTabs();
        List<String> titles = new ArrayList<>();
        for (PetriNetTab tab : tabs) titles.add(tab.getTabTitle());
        if (tabs.isEmpty()) throw new ToolException(ReadingTools.NO_NET);
        for (boolean ignoreCase : new boolean[] {false, true}) {
            List<PetriNetTab> found = new ArrayList<>();
            for (PetriNetTab tab : tabs) {
                String t = tab.getTabTitle();
                boolean same = ignoreCase ? t.equalsIgnoreCase(wanted) || withoutTapn(t).equalsIgnoreCase(wanted) : t.equals(wanted) || withoutTapn(t).equals(wanted);
                if (same) found.add(tab);
            }
            if (found.size() == 1) return found.get(0);
            if (found.size() > 1) {
                throw new ToolException(found.size() + " open tabs are titled " + found.get(0).getTabTitle()
                    + "; the tools cannot tell them apart. Ask the user to select the one they mean.");
            }
        }
        throw new ToolException("There is no open tab \"" + wanted + "\". Open tabs: " + String.join(", ", titles) + ".");
    }

    static String selectTab(Workspace ws, String title) throws ToolException {
        refuseInAChatConversation(ws);
        if (title == null || title.isBlank()) throw new ToolException("Give tab, the title of an open tab.");
        PetriNetTab tab = tabTitled(ws, title);
        boolean already = ws.selectedTab() == tab;
        if (!already) ws.select(tab);
        return answer(ws, tab, already ? "This tab was already selected." : "Selected this tab.", List.of());
    }

    static String handOver(Workspace ws, String title, String task) throws ToolException {
        PetriNetTab own = ws.ownTab();
        if (own == null) {
            throw new ToolException("handOver is only for TAPAAL's chat, where each tab has its own conversation; you work on "
                + "every open net yourself (selectTab).");
        }
        if (title == null || title.isBlank()) throw new ToolException("Give tab, the title of the tab you opened.");
        if (task == null || task.isBlank()) throw new ToolException("Give task, what that tab's conversation should do.");
        PetriNetTab tab = tabTitled(ws, title);
        if (tab == own) throw new ToolException(own.getTabTitle() + " is your own net; work on it yourself.");
        if (OPENED_BY.get(tab) != own) {
            throw new ToolException("You did not open " + tab.getTabTitle() + "; only a tab you opened can be handed a task. "
                + "Ask the user to give it in that tab's chat.");
        }
        if (!net.tapaal.mcp.ui.ConversationTabs.handOver(tab, own.getTabTitle(), task.strip())) {
            throw new ToolException("The conversation of " + tab.getTabTitle() + " has begun already (or could not start), so it "
                + "takes no handover; give the user the task to paste into that tab's chat.");
        }
        return tab.getTabTitle() + "'s own conversation has started on your task and does that work there. You keep working "
            + "on " + own.getTabTitle() + " and cannot follow or change what it does; tell the user the work goes on in "
            + tab.getTabTitle() + "'s chat.";
    }

    static String closeTab(Workspace ws, String title) throws ToolException {
        refuseInAChatConversation(ws);
        PetriNetTab tab = title == null || title.isBlank() ? ws.selectedTab() : tabTitled(ws, title);
        String name = tab.getTabTitle();
        String header = "Net: " + name + "\n";
        boolean untouchedCopy = AgentTabs.isUntouched(tab);
        if (tab.getNetChanged() && !untouchedCopy) {
            throw new ToolException(header + "TAPAAL has unsaved changes in " + name + "; ask the user to save or close it. "
                + "You cannot save, and closeTab never discards changes.");
        }
        if (PetriNetTab.agentConversationNotSaved.test(tab)) {
            // as the user's own close asks about it (GuiFrameController.closeTab), and an agent may not answer for the user
            throw new ToolException(header + "The chat conversation of " + name + " is not saved, and closing the tab would "
                + "end it; ask the user to close the tab, and TAPAAL asks them whether to keep it. closeTab never discards a "
                + "conversation.");
        }
        if (tab.isInAnimationMode()) {
            throw new ToolException(header + name + " is in simulation mode; " + (tab.simulationStartedByAgent()
                ? "stop your simulation with stopSimulation" : "ask the user to stop the simulation") + " before closing it.");
        }
        if (VerificationRunner.isRunningOn(tab)) {
            throw new ToolException(header + "An agent verification run is going on in " + name + "; wait for it with "
                + "getVerificationResults, or stop it with stopVerification, before closing the tab.");
        }
        if (untouchedCopy) tab.setNetChanged(false); // nothing in it to lose: it is exactly what convertNet, mergeComponents or unfoldNet made
        try {
            ws.close(tab);
        } catch (ToolException refused) {
            if (untouchedCopy) tab.setNetChanged(true);
            throw refused;
        }
        StringBuilder out = new StringBuilder(header).append("Closed this tab; nothing was saved or written to disk.\n");
        if (ws.allTabs().isEmpty()) return out.append("No tab is open now.\n").toString();
        out.append("Open tabs: ").append(openTabs(ws)).append('\n');
        return out.toString();
    }

    /** A chat conversation with its own net neither selects nor closes tabs. */
    private static void refuseInAChatConversation(Workspace ws) throws ToolException {
        PetriNetTab own = ws.ownTab();
        if (own != null) throw new ToolException(GuiWorkspace.onlyOwnNet(own));
    }

    /**
     * Adds {@code tab} to the workspace and selects it. Null, or in a call of a chat conversation that has its own net, the
     * sentence for the answer that the new tab has its own conversation.
     */
    public static String open(Workspace ws, PetriNetTab tab, boolean sidePanelsAsPreferred) throws ToolException {
        PetriNetTab own = ws.ownTab();
        String handover = HANDOVER.get();
        ws.open(tab, sidePanelsAsPreferred);
        if (own != null) OPENED_BY.put(tab, own);
        if (own == null && net.tapaal.mcp.ui.ConversationTabs.isRegistered(OnEdt.conversation())
            && net.tapaal.mcp.ui.ConversationTabs.holdsSavedConversation(tab)) {
            // the chat's conversation of no net: the net reopens the conversation saved with it, in its own tab
            return tab.getTabTitle() + " was opened in a new tab, which is now shown with the conversation saved with it; "
                + "the user continues there.";
        }
        if (own == null) {
            return handover == null ? null : "(No handover was needed: you work on the new net yourself.)";
        }
        if (handover == null) {
            return ownConversation(tab, own, true) + " Its conversation has not started, and nothing of yours reaches it: to have "
                + "work done there, call handOver with this tab and the whole task.";
        }
        if (!net.tapaal.mcp.ui.ConversationTabs.handOver(tab, own.getTabTitle(), handover)) {
            return ownConversation(tab, own, true) + " TAPAAL could not start its conversation with your handover; give the user "
                + "the task to paste into that tab's chat.";
        }
        return tab.getTabTitle() + " was opened in a new tab, which is now shown; its own conversation has started on your "
            + "handover and does that work there. You keep working on " + own.getTabTitle() + " and cannot follow or change "
            + "what it does; tell the user the work goes on in " + tab.getTabTitle() + "'s chat.";
    }

    /** That {@code tab} opened with a conversation of its own, shown or not, while the calling one keeps {@code own}. */
    public static String ownConversation(PetriNetTab tab, PetriNetTab own, boolean shown) {
        return tab.getTabTitle() + " was opened in a new tab, " + (shown ? "which is now shown" : "not shown as the user is looking at "
            + "another tab,") + " with its own conversation; you keep working on " + own.getTabTitle() + "; your answer stays in "
            + own.getTabTitle() + "'s chat.";
    }

    /** For a chat conversation with its own net: what to answer for a net already open in {@code tab}; else null. */
    private static String alreadyOpenElsewhere(Workspace ws, PetriNetTab tab) throws ToolException {
        PetriNetTab own = ws.ownTab();
        if (own == null) return null;
        return tab == own ? "It is already open in this tab, the net of this conversation (it may have changes)."
            : tab.getTabTitle() + " is already open in another tab, which has (or gets, when the user selects it) its own "
                + "conversation; you keep working on " + own.getTabTitle() + ". The user can switch to it.";
    }

    // ---------------------------------------------------------------- answers

    /** "Net: tab", what was done, notes, the open tabs, then the document summary (type, components, ..., queries). */
    public static String answer(Workspace ws, PetriNetTab tab, String done, List<String> notes) throws ToolException {
        NetDocument doc = NetDocument.fromTab(tab);
        StringBuilder out = new StringBuilder(ReadingTools.header(doc)).append(done).append('\n');
        for (String note : notes) out.append("Note: ").append(oneLine(note)).append('\n');
        out.append("Open tabs: ").append(openTabs(ws)).append('\n');
        out.append(NetSummary.document(doc, ws.ids(doc)));
        return out.toString();
    }

    /** "a.tapn, b.tapn (selected)", or the chat conversation's own net marked. */
    private static String openTabs(Workspace ws) throws ToolException {
        Workspace.EditorContext ctx;
        try {
            ctx = ws.context();
        } catch (ToolException noNetOfItsOwn) { // the chat's conversation of no net, once a net of another one is open
            List<String> titles = new ArrayList<>();
            for (PetriNetTab tab : ws.allTabs()) titles.add(tab.getTabTitle());
            return String.join(", ", titles);
        }
        String mark = ReadingTools.selectedMark(ws);
        List<String> tabs = new ArrayList<>();
        for (int i = 0; i < ctx.tabNames().size(); i++) tabs.add(ctx.tabNames().get(i) + (i == ctx.selectedIndex() ? mark : ""));
        return String.join(", ", tabs);
    }

    private static String oneLine(String text) {
        return text.strip().replaceAll("\\s*\\n\\s*", " ");
    }

    // ---------------------------------------------------------------- example nets

    private static String withoutTapn(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".tapn") ? name.substring(0, name.length() - 5) : name;
    }

    /** The shipped example nets without .tapn, sorted; read from the resources folder or from TAPAAL's jar. */
    static List<String> exampleNames() throws ToolException {
        TreeSet<String> names = new TreeSet<>();
        try {
            URL dir = WorkspaceTools.class.getClassLoader().getResource(EXAMPLES);
            if (dir != null && "file".equals(dir.getProtocol())) {
                String[] files = new File(dir.toURI()).list();
                if (files != null) {
                    for (String f : files) {
                        if (f.toLowerCase(Locale.ROOT).endsWith(".tapn")) names.add(withoutTapn(f));
                    }
                }
            } else {
                JarFile jar;
                if (dir != null && "jar".equals(dir.getProtocol())) {
                    URLConnection connection = dir.openConnection();
                    connection.setUseCaches(false);
                    jar = ((JarURLConnection) connection).getJarFile();
                } else {
                    jar = new JarFile(new File(WorkspaceTools.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
                }
                try (jar) {
                    Enumeration<JarEntry> entries = jar.entries();
                    while (entries.hasMoreElements()) {
                        String entry = entries.nextElement().getName();
                        if (!entry.startsWith(EXAMPLES)) continue;
                        String f = entry.substring(EXAMPLES.length());
                        if (!f.contains("/") && f.toLowerCase(Locale.ROOT).endsWith(".tapn")) names.add(withoutTapn(f));
                    }
                }
            }
        } catch (IOException | URISyntaxException | RuntimeException e) {
            throw new ToolException("TAPAAL could not list its example nets (" + e.getMessage() + ").");
        }
        if (names.isEmpty()) throw new ToolException("TAPAAL could not find its example nets.");
        return new ArrayList<>(names);
    }

    /** Example names that contain the wanted name or a word of it, or are a few edits away; at most 5. */
    static List<String> closeNames(String wanted, List<String> names) {
        String w = normalize(wanted);
        List<String> close = new ArrayList<>();
        for (String name : names) {
            String n = normalize(name);
            boolean shareWord = false;
            for (String word : w.split(" ")) {
                if (word.length() >= 3 && n.contains(word)) shareWord = true;
            }
            if (!w.isEmpty() && (n.contains(w) || w.contains(n) || shareWord || distance(n, w) <= Math.max(2, w.length() / 4))) {
                close.add(name);
            }
        }
        return close.size() > 5 ? close.subList(0, 5) : close;
    }

    private static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").strip();
    }

    private static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                cur[j] = Math.min(Math.min(cur[j - 1], prev[j]) + 1, prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }
}
