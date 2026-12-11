package net.tapaal.mcp.ui;

import java.awt.GraphicsEnvironment;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import net.tapaal.Preferences;
import net.tapaal.gui.GuiFrameController;
import net.tapaal.mcp.acp.AcpSession;
import net.tapaal.mcp.acp.ChatModel;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import pipe.gui.GuiFrame;
import pipe.gui.TAPAALGUI;
import pipe.gui.petrinet.PetriNetTab;

/**
 * The AI agent chat: one conversation per net tab. Each conversation is its own Agent Client Protocol agent
 * ({@link AcpSession}) of the agent chosen in Connect an AI agent, started on its first message (or when the chat first shows a net saved with a conversation, or Open AI
 * agent while it is shown), and ended when its tab closes, when the agent, its command or the endpoint changes, or when
 * TAPAAL exits. A conversation reaches TAPAAL through its own endpoint address ({@code /mcp/c/<key>}), so its tools act
 * only on its own tab ({@link ConversationTabs}), also while the user looks at another one; a net its tools open gets a
 * tab, shown with a conversation of its own, while the calling one goes on in the background. With no net open the chat
 * shows one conversation, which the first net opened (by the user or by its tools) then belongs to.
 * <p>
 * The selected net's conversation's {@link AgentChatPanel} is docked in the {@link AgentSideArea} right of the net tabs in
 * TAPAAL's window, or it floats in {@link AgentChatWindow}, as the user chose with Float and Dock (saved). While docked
 * and shown, the area also shows the selected net's highlights, which are otherwise shown right of the net's canvas.
 * Closing the chat only hides it. While a conversation that is not shown answers, its tabs' titles are marked. The
 * transcript is never saved by TAPAAL: when the user saves a net, only the id of its conversation is stored in it
 * ({@link PetriNetTab#openAgentConversation}), and the chat reopens it (session/load) the first time it shows that
 * net's tab again. Call on the EDT.
 */
public final class AgentChat {
    private static AgentChat instance;

    /** One conversation: its key in the endpoint's address, the transcript, the agent, and its panel. */
    static final class Conversation {
        final String key;
        final ChatModel model;
        final AcpSession session;
        final AgentChatPanel panel;
        /** Every net of it was closed while it answered: it ends when the turn does. */
        boolean ending;
        /** Cancels the end it is given at the latest while {@link #ending}; null when none is scheduled. */
        Runnable cancelGrace;

        Conversation(String key, ChatModel model, AcpSession session, AgentChatPanel panel) {
            this.key = key;
            this.model = model;
            this.session = session;
            this.panel = panel;
        }
    }

    private final Function<ChatModel, AcpSession> sessions;
    private final Supplier<PetriNetTab> selectedTab;
    private final Supplier<List<PetriNetTab>> openTabs;
    private final AgentSideArea area;
    private final List<Conversation> conversations = new ArrayList<>();
    /** How long a conversation whose tab closed may finish its turn before it is ended all the same. */
    static final long ENDING_GRACE_MILLIS = 60_000;
    /**
     * Runs the given task once after the given time on the EDT, and answers what cancels it: a Swing timer; replaced in
     * tests, which run the task by hand.
     */
    java.util.function.BiFunction<Long, Runnable, Runnable> scheduler = (millis, task) -> {
        javax.swing.Timer timer = new javax.swing.Timer((int) (long) millis, e -> task.run());
        timer.setRepeats(false);
        timer.start();
        return timer::stop;
    };
    /** The conversation that owns no net yet, shown while no net is open; or null. */
    private Conversation workspace;
    /** Marks a tab's title while its conversation answers and is not shown, or unmarks it. */
    BiConsumer<PetriNetTab, Boolean> busyMarker = (tab, busy) -> {};
    /** The tabs marked busy now. */
    private final Set<PetriNetTab> markedBusy = new HashSet<>();
    private AgentChatWindow window;
    /** Whether the user has the chat open (Open AI agent), not closed it. */
    private boolean shown;
    /** The tab whose highlights the area shows next to the docked chat, or null. */
    private PetriNetTab highlightsOf;
    /** Shows the tab's highlights panel in the area when the agent makes it or the highlights are cleared. */
    private final PropertyChangeListener sidePanelChanged;

    /**
     * @param sessions    makes the agent session of a new conversation's transcript
     * @param selectedTab the selected tab, or null when none is open
     * @param openTabs    the open tabs
     */
    AgentChat(Function<ChatModel, AcpSession> sessions, Supplier<PetriNetTab> selectedTab, Supplier<List<PetriNetTab>> openTabs,
              AgentSideArea area) {
        this.sessions = sessions;
        this.selectedTab = selectedTab;
        this.openTabs = openTabs;
        this.area = area;
        sidePanelChanged = e -> {
            if (highlightsOf != null) area.setHighlights(highlightsOf.getAgentSidePanel());
        };
    }

    private static AgentChat instance() {
        if (instance == null) {
            GuiFrame frame = TAPAALGUI.getAppGui();
            instance = new AgentChat(model -> new AcpSession(model, SwingUtilities::invokeLater), AgentChat::guiSelectedTab,
                AgentChat::guiOpenTabs, frame == null ? new AgentSideArea() : frame.getAgentSideArea());
            if (frame != null) {
                instance.busyMarker = frame::setAgentBusy;
                // Later: closing a tab changes the selection before TAPAAL's list of tabs drops the closed one.
                frame.addTabSelectionListener(e -> SwingUtilities.invokeLater(instance::selectedTabChanged));
            }
            PetriNetTab.openAgentConversation = instance::conversationToSave;
            PetriNetTab.agentConversationNotSaved = instance::conversationNotSaved;
            net.tapaal.mcp.explain.AskUser.chat = instance::ask;
            ConversationTabs.handOver = instance::handOver;
        }
        return instance;
    }

    /** The tab shown in TAPAAL's window, or null. */
    private static PetriNetTab guiSelectedTab() {
        try {
            return OnEdt.inConversation(null, () -> new GuiWorkspace().selectedTab()); // of no conversation: the selected tab
        } catch (ToolException | RuntimeException none) {
            return null;
        }
    }

    private static List<PetriNetTab> guiOpenTabs() {
        GuiFrameController controller = TAPAALGUI.getAppGuiController();
        return controller == null ? List.of() : controller.getTabs();
    }

    /** Shows the chat, creating it and starting the selected net's agent on first use (Open AI agent). */
    public static void open() {
        AgentChat chat = instance();
        chat.show();
        chat.panel().startIfNeeded(false);
        chat.panel().focusInput();
    }

    /** Stops every running turn (for Stop agent in the status bar and the activity log). */
    public static void cancelRunningTurn() {
        if (instance == null) return;
        for (Conversation c : instance.conversations) {
            if (c.session.isTurnRunning()) c.session.cancel();
        }
    }

    /**
     * The settings in Connect an AI agent changed: a running agent started with another agent, command, port or token
     * ends (and the shown one starts again); the refusal setting applies at once.
     */
    public static void settingsChanged() {
        if (instance == null) return;
        Conversation now = instance.shown ? instance.current() : null;
        for (Conversation c : List.copyOf(instance.conversations)) c.panel.settingsChanged(c == now);
    }

    /** The panel of the selected net's conversation. */
    AgentChatPanel panel() {
        return current().panel;
    }

    /** The transcript of the selected net's conversation. */
    ChatModel model() {
        return current().model;
    }

    /** The conversations, oldest first. */
    List<Conversation> conversations() {
        return List.copyOf(conversations);
    }

    boolean isShown() {
        return shown;
    }

    private static boolean docked() {
        return Preferences.getInstance().getAgentChatDocked();
    }

    /** A new conversation, with no net yet. */
    private Conversation create() {
        String key = newKey();
        ChatModel model = new ChatModel();
        AcpSession session = sessions.apply(model);
        AgentChatPanel panel = new AgentChatPanel(model, session, key);
        Conversation c = new Conversation(key, model, session, panel);
        panel.onClose = this::close;
        panel.onToggleDock = this::toggleDocked;
        panel.setDocked(docked());
        panel.selectedNet = () -> netOf(c);
        // an ending conversation (its tab closed, its turn finishing) does not count: the net may be opened again meanwhile
        panel.openElsewhere = id -> conversations.stream()
            .filter(o -> o != c && !o.ending && id.equals(o.session.sessionIdOrPendingLoad()))
            .map(o -> ConversationTabs.tabOf(o.key) == null ? "another tab" : "tab " + ConversationTabs.tabOf(o.key).getTabTitle())
            .findFirst().orElse(null);
        model.addListener(() -> turnMayHaveChanged(c));
        ConversationTabs.register(key);
        conversations.add(c);
        return c;
    }

    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();
    private static final String KEY_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    /** A conversation's key in the endpoint's address: 32 random letters and digits. */
    static String newKey() {
        StringBuilder key = new StringBuilder(32);
        for (int i = 0; i < 32; i++) key.append(KEY_CHARS.charAt(RANDOM.nextInt(KEY_CHARS.length())));
        return key.toString();
    }

    /** The net {@code c} acts on: its tab, or the selected tab while it has none. */
    private PetriNetTab netOf(Conversation c) {
        PetriNetTab tab = ConversationTabs.tabOf(c.key);
        return tab != null ? tab : selectedTab.get();
    }

    private Conversation byKey(String key) {
        for (Conversation c : conversations) {
            if (c.key.equals(key)) return c;
        }
        return null;
    }

    /** askUser: shows the question in the transcript of the conversation {@code key}; false for no conversation of the chat. */
    boolean ask(String key, String question, List<ChatModel.Choice> choices, boolean multiSelect, boolean other) {
        Conversation c = byKey(key);
        if (c == null || c.ending) return false;
        c.model.addQuestion(question, choices, multiSelect, other);
        return true;
    }

    /**
     * The conversation of {@code tab}, a net the conversation of the tab titled {@code from} just opened, starts on the task
     * {@code text}: its agent starts and gets the task as its first message, shown as handed over. False when the tab's
     * conversation has begun already or its agent could not start.
     */
    boolean handOver(PetriNetTab tab, String from, String text) {
        Conversation c = conversationOf(tab);
        if (c == null) {
            c = create();
            ConversationTabs.adopt(c.key, tab);
        } else if (c.session.isAlive() || chatted(c)) {
            return false;
        }
        boolean started = c.panel.handOver("Handed over from the conversation of " + from + ":\n\n" + text);
        updateBusy();
        return started;
    }

    /** The conversation of {@code tab}, or null. */
    Conversation conversationOf(PetriNetTab tab) {
        return byKey(ConversationTabs.keyOf(tab));
    }

    /**
     * The selected net's conversation, made when it has none: the conversation of no net, when there is one, takes the
     * first net opened, else a new one begins. While no net is open, the conversation of no net.
     */
    Conversation current() {
        adoptFirstNet();
        PetriNetTab tab = selectedTab.get();
        if (tab == null) {
            if (workspace == null) workspace = create();
            return workspace;
        }
        Conversation c = conversationOf(tab);
        if (c == null) {
            c = create();
            ConversationTabs.adopt(c.key, tab);
        }
        return c;
    }

    /**
     * Once a net is open, the chat of no net goes on with the first net opened (by the user or by its tools) that has no
     * conversation, as its calls do ({@link ConversationTabs#workingTab}), and is that net's conversation from then on; a
     * net saved with a conversation keeps it for its own tab. A chat of no net in which the user has written nothing yet
     * is ended instead, so that every net opened has its own conversation, reopening the one saved with it.
     */
    private void adoptFirstNet() {
        if (workspace == null || ConversationTabs.tabOf(workspace.key) != null) {
            if (workspace != null) workspace = null; // it opened its net
            return;
        }
        List<PetriNetTab> open = openTabs.get();
        if (open.isEmpty()) return;
        if (!chatted(workspace)) {
            Conversation unused = workspace;
            workspace = null;
            end(unused);
            return;
        }
        ConversationTabs.adoptFirst(workspace.key, open);
        if (ConversationTabs.tabOf(workspace.key) != null) workspace = null;
    }

    /** Whether the user has written in {@code c}. */
    private static boolean chatted(Conversation c) {
        return c.model.items().stream().anyMatch(i -> i instanceof ChatModel.UserMessage);
    }

    /** The conversation shown for the selected tab now, without making one; null when it has none yet. */
    private Conversation visible() {
        PetriNetTab tab = selectedTab.get();
        return tab == null ? workspace : conversationOf(tab);
    }

    /** Shows the chat where it belongs, with the chat selected when it shares the area with the highlights. */
    void show() {
        shown = true;
        place();
        area.selectChat();
        raiseWindow();
        panel().relinkIfNetChanged();
        panel().loadSavedOnce(); // the conversation saved with the net, the first time it is shown
        updateBusy();
    }

    /** Whether the chat is open (shown docked or floating), for Open AI agent's shortcut, which then closes it. */
    public static boolean isOpen() {
        return instance != null && instance.shown;
    }

    /** Closes the chat as its Close does, when it is open (the shortcut of Open AI agent, pressed again). */
    public static void closeIfOpen() {
        if (isOpen()) instance.close();
    }

    /** Hides the chat (Close, Escape, exit); the agents and the conversations stay, and the highlights stay shown. */
    void close() {
        shown = false;
        place();
    }

    /** Float or Dock: moves the chat to its own window, or next to the selected net, and saves the choice. */
    void toggleDocked() {
        Preferences.getInstance().setAgentChatDocked(!docked());
        show();
        panel().focusInput();
    }

    /**
     * Another net was selected, opened or closed: the chat shows its conversation, and the area its highlights next to a
     * docked chat. A conversation whose tab was closed ends (once its turn ends).
     */
    void selectedTabChanged() {
        ConversationTabs.retainOpen(openTabs.get());
        for (Conversation c : List.copyOf(conversations)) {
            if (!c.ending && ConversationTabs.lostItsTab(c.key)) end(c);
        }
        adoptFirstNet(); // also while the chat is closed
        place();
        if (shown) {
            panel().relinkIfNetChanged();
            panel().loadSavedOnce();
        }
        updateBusy();
    }

    /** Ends {@code c}, whose tab was closed; one that answers ends when its turn does. */
    private void end(Conversation c) {
        if (c.session.isTurnRunning()) {
            if (!c.ending) {
                c.ending = true;
                // its turn may hang: it ends at the latest a while after its tab closed
                c.cancelGrace = scheduler.apply(ENDING_GRACE_MILLIS, () -> {
                    c.cancelGrace = null;
                    if (c.ending && conversations.contains(c)) {
                        c.ending = false;
                        c.session.close();
                        end(c);
                    }
                });
            }
            return;
        }
        if (c.cancelGrace != null) {
            c.cancelGrace.run();
            c.cancelGrace = null;
        }
        c.session.close();
        if (area.chat() == c.panel) area.setChat(null);
        if (c.panel.getParent() != null) c.panel.getParent().remove(c.panel); // not left in the floating window
        ConversationTabs.unregister(c.key);
        conversations.remove(c);
        if (workspace == c) workspace = null;
        updateBusy();
    }

    /** The transcript of {@code c} changed: its turn may have begun or ended. */
    private void turnMayHaveChanged(Conversation c) {
        if (c.ending && !c.session.isTurnRunning()) {
            c.ending = false;
            if (c.cancelGrace != null) {
                c.cancelGrace.run(); // its turn ended in time
                c.cancelGrace = null;
            }
            SwingUtilities.invokeLater(() -> end(c)); // not inside the agent's answer being handled
        }
        updateBusy();
    }

    /** Marks the tabs of the conversations that answer while another is shown, and unmarks the others. */
    private void updateBusy() {
        Conversation visible = visible();
        Set<PetriNetTab> busy = new HashSet<>();
        for (Conversation c : conversations) {
            PetriNetTab tab = ConversationTabs.tabOf(c.key);
            if (c != visible && tab != null && c.session.isTurnRunning()) busy.add(tab);
        }
        for (PetriNetTab tab : List.copyOf(markedBusy)) {
            if (!busy.contains(tab)) {
                markedBusy.remove(tab);
                busyMarker.accept(tab, false);
            }
        }
        for (PetriNetTab tab : busy) {
            if (markedBusy.add(tab)) busyMarker.accept(tab, true);
        }
    }

    /**
     * Whether {@code tab}'s conversation would be stored by a save (see {@link #conversationToSave}) and is not the one
     * stored in its net: closing the tab, or TAPAAL, then asks whether to save the net to keep it.
     */
    boolean conversationNotSaved(PetriNetTab tab) {
        Conversation c = conversationOf(tab);
        var open = c == null ? null : c.panel.openConversation();
        return open != null && !open.equals(tab.network().agentConversation());
    }

    /**
     * For the user's Save of {@code tab}: its conversation, if the agent can reopen it, to be stored in the saved net.
     */
    dk.aau.cs.model.tapn.TimedArcPetriNetNetwork.AgentConversation conversationToSave(PetriNetTab tab) {
        Conversation c = conversationOf(tab);
        var open = c == null ? null : c.panel.openConversation();
        return open;
    }

    /**
     * Puts the selected net's conversation's panel where it belongs now: in the area, in the window, or nowhere while
     * closed; and the selected net's highlights in the area next to a docked chat, else right of their canvas.
     */
    private void place() {
        boolean docked = docked();
        AgentChatPanel panel = shown ? panel() : null;
        if (panel != null) panel.setDocked(docked);
        boolean inArea = shown && docked;
        PetriNetTab tab = inArea ? selectedTab.get() : null;
        PetriNetTab old = highlightsOf;
        if (tab != old) {
            if (old != null) old.removePropertyChangeListener(PetriNetTab.AGENT_SIDE_PANEL, sidePanelChanged);
            highlightsOf = tab;
            if (tab != null) {
                tab.setAgentSidePanelBesideCanvas(false);
                tab.addPropertyChangeListener(PetriNetTab.AGENT_SIDE_PANEL, sidePanelChanged);
            }
        }
        // Straight to the new net's highlights, so a selected Highlights tab stays selected; then the old net's go back.
        area.setHighlights(tab == null ? null : tab.getAgentSidePanel());
        if (old != null && old != tab) old.setAgentSidePanelBesideCanvas(true);
        if (inArea) {
            area.setChat(panel);
            if (window != null) window.setVisible(false);
            return;
        }
        area.setChat(null);
        if (shown) {
            if (window == null && !GraphicsEnvironment.isHeadless()) window = new AgentChatWindow(TAPAALGUI.getApp(), this);
            if (window != null) window.hold(panel);
        } else if (window != null) {
            window.setVisible(false);
        }
    }

    /** How often the floating window was raised, for tests (headless there is no window). */
    int raises;

    /** Shows and raises the floating window, when the chat floats (only when the user asked for the chat). */
    private void raiseWindow() {
        if (!shown || docked()) return;
        raises++;
        if (window != null) {
            window.setVisible(true);
            window.toFront();
        }
    }

    AgentSideArea area() {
        return area;
    }
}
