package net.tapaal.mcp.ui;

import java.awt.GraphicsEnvironment;
import java.beans.PropertyChangeListener;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import net.tapaal.Preferences;
import net.tapaal.mcp.acp.AcpSession;
import net.tapaal.mcp.acp.ChatModel;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import pipe.gui.GuiFrame;
import pipe.gui.TAPAALGUI;
import pipe.gui.petrinet.PetriNetTab;

/**
 * The AI agent chat: one for the whole TAPAAL. The agent chosen in Connect an AI agent runs in it as an Agent Client
 * Protocol agent ({@link AcpSession}), started on first use, ended when TAPAAL exits or when the agent, its command or
 * the endpoint changes. Its one {@link AgentChatPanel} is docked in the {@link AgentSideArea} right of the net tabs in
 * TAPAAL's window, also while no net is open, or it floats in {@link AgentChatWindow}, as the user chose with Float and
 * Dock (saved). While docked and shown, the area also shows the selected net's highlights, which are otherwise shown
 * right of the net's canvas. Closing the chat only hides it. The transcript is never saved by TAPAAL: when the user
 * saves a net, only the open conversation's id is stored in it ({@link PetriNetTab#openAgentConversation}), and the
 * chat offers to continue it (session/load) when that net is selected again. Call on the EDT.
 */
public final class AgentChat {
    private static AgentChat instance;

    private final ChatModel model;
    private final AcpSession session;
    private final AgentChatPanel panel;
    private final Supplier<PetriNetTab> selectedTab;
    private final AgentSideArea area;
    private AgentChatWindow window;
    /** Whether the user has the chat open (Open AI agent), not closed it. */
    private boolean shown;
    /** The tab whose highlights the area shows next to the docked chat, or null. */
    private PetriNetTab highlightsOf;
    /** Shows the tab's highlights panel in the area when the agent makes it or the highlights are cleared. */
    private final PropertyChangeListener sidePanelChanged;

    AgentChat(ChatModel model, AcpSession session, Supplier<PetriNetTab> selectedTab, AgentSideArea area) {
        this.model = model;
        this.session = session;
        this.selectedTab = selectedTab;
        this.area = area;
        sidePanelChanged = e -> {
            if (highlightsOf != null) area.setHighlights(highlightsOf.getAgentSidePanel());
        };
        panel = new AgentChatPanel(model, session);
        panel.onClose = this::close;
        panel.onToggleDock = this::toggleDocked;
        panel.setDocked(docked());
    }

    private static AgentChat instance() {
        if (instance == null) {
            ChatModel model = new ChatModel();
            GuiFrame frame = TAPAALGUI.getAppGui();
            instance = new AgentChat(model, new AcpSession(model, SwingUtilities::invokeLater), AgentChat::guiSelectedTab,
                frame == null ? new AgentSideArea() : frame.getAgentSideArea());
            // Later: closing a tab changes the selection before TAPAAL's list of tabs drops the closed one.
            if (frame != null) frame.addTabSelectionListener(e -> SwingUtilities.invokeLater(instance::selectedTabChanged));
            PetriNetTab.openAgentConversation = instance::conversationToSave;
        }
        return instance;
    }

    private static PetriNetTab guiSelectedTab() {
        try {
            return new GuiWorkspace().selectedTab();
        } catch (ToolException | RuntimeException none) {
            return null;
        }
    }

    /** Shows the chat, creating it and starting the agent on first use (Open AI agent). */
    public static void open() {
        AgentChat chat = instance();
        chat.show();
        chat.panel.startIfNeeded(false);
        chat.panel.focusInput();
    }

    /** Stops the chat's running turn, if any (for Stop agent in the status bar and the activity log). */
    public static void cancelRunningTurn() {
        if (instance != null && instance.session.isTurnRunning()) instance.session.cancel();
    }

    /**
     * The settings in Connect an AI agent changed: a running agent started with another agent, command, port or token
     * ends (and starts again while the chat is shown); the refusal setting applies at once.
     */
    public static void settingsChanged() {
        if (instance != null) instance.panel.settingsChanged(instance.shown);
    }

    AgentChatPanel panel() {
        return panel;
    }

    ChatModel model() {
        return model;
    }

    boolean isShown() {
        return shown;
    }

    private static boolean docked() {
        return Preferences.getInstance().getAgentChatDocked();
    }

    /** Shows the chat where it belongs, with the chat selected when it shares the area with the highlights. */
    void show() {
        shown = true;
        place();
        area.selectChat();
        raiseWindow();
        panel.relinkIfNetChanged();
    }

    /** Hides the chat (Close, Escape, exit); the agent and the conversation stay, and the highlights stay shown. */
    void close() {
        shown = false;
        place();
    }

    /** Float or Dock: moves the chat to its own window, or next to the selected net, and saves the choice. */
    void toggleDocked() {
        Preferences.getInstance().setAgentChatDocked(!docked());
        show();
        panel.focusInput();
    }

    /** Another net was selected, opened or closed: the area shows its highlights next to a docked chat. */
    void selectedTabChanged() {
        place();
        if (shown) panel.relinkIfNetChanged();
        panel.updateContinueRow();
    }

    /**
     * For the user's Save: the open conversation, if the agent can reopen it, to be stored in the saved net. The Continue
     * row is updated after the save, as the net then holds this conversation.
     */
    dk.aau.cs.model.tapn.TimedArcPetriNetNetwork.AgentConversation conversationToSave() {
        var open = panel.openConversation();
        if (open != null) SwingUtilities.invokeLater(panel::updateContinueRow);
        return open;
    }

    /**
     * Puts the panel where it belongs now: in the area, in the window, or nowhere while closed; and the selected net's
     * highlights in the area next to a docked chat, else right of their canvas.
     */
    private void place() {
        boolean docked = docked();
        panel.setDocked(docked);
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
