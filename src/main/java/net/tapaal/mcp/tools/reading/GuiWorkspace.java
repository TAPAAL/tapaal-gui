package net.tapaal.mcp.tools.reading;

import net.tapaal.gui.GuiFrameController;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.ui.ConversationTabs;
import pipe.gui.TAPAALGUI;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.tapn.TimedInhibitorArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedInputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedOutputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransportArcComponent;

import java.util.ArrayList;
import java.util.List;

/**
 * The running TAPAAL GUI as a {@link Workspace}: tools act on the selected tab, or, in a call of a chat conversation
 * ({@link OnEdt#conversation}), on that conversation's net ({@link ConversationTabs}), also while another one is shown.
 * Call on the EDT.
 */
public final class GuiWorkspace implements Workspace {
    /** What the workspace needs of TAPAAL's window; replaced in tests. */
    interface Window {
        /** The open tabs, in tab order. */
        List<PetriNetTab> tabs();

        /** The tab shown, or null when none is open. */
        PetriNetTab shown();

        /** Adds the tab and selects it. */
        void open(PetriNetTab tab, boolean sidePanelsAsPreferred) throws ToolException;

        void select(PetriNetTab tab) throws ToolException;

        /** Closes a tab without unsaved changes, asking nothing. */
        void close(PetriNetTab tab) throws ToolException;
    }

    /** TAPAAL's main window. */
    private static final Window TAPAAL = new Window() {
        @Override
        public List<PetriNetTab> tabs() {
            GuiFrameController controller = TAPAALGUI.getAppGuiController();
            return controller == null ? List.of() : controller.getTabs();
        }

        @Override
        public PetriNetTab shown() {
            List<PetriNetTab> tabs = tabs();
            if (tabs.isEmpty() || TAPAALGUI.getAppGui() == null) return null;
            int index = TAPAALGUI.getAppGui().getSelectedTabIndex();
            return index < 0 || index >= tabs.size() ? null : tabs.get(index);
        }

        @Override
        public void open(PetriNetTab tab, boolean sidePanelsAsPreferred) throws ToolException {
            GuiFrameController controller = TAPAALGUI.getAppGuiController();
            if (controller == null) throw new ToolException("TAPAAL has no main window to open the net in.");
            if (sidePanelsAsPreferred) controller.setEnableSidepanel(tab);
            controller.openTab(tab);
        }

        @Override
        public void select(PetriNetTab tab) throws ToolException {
            GuiFrameController controller = TAPAALGUI.getAppGuiController();
            if (controller == null) throw new ToolException("TAPAAL has no main window.");
            controller.changeToTab(tab);
        }

        @Override
        public void close(PetriNetTab tab) throws ToolException {
            GuiFrameController controller = TAPAALGUI.getAppGuiController();
            if (controller == null) throw new ToolException("TAPAAL has no main window.");
            controller.closeUnchangedTab(tab);
        }
    };

    private final Window window;

    public GuiWorkspace() {
        this(TAPAAL);
    }

    GuiWorkspace(Window window) {
        this.window = window;
    }

    @Override
    public NetDocument selected() throws ToolException {
        return NetDocument.fromTab(selectedTab());
    }

    @Override
    public IdSource ids(NetDocument doc) {
        return IdSource.forNetwork(doc.network());
    }

    @Override
    public EditorContext context() throws ToolException {
        PetriNetTab tab = selectedTab();
        List<PetriNetTab> tabs = window.tabs();
        List<String> names = new ArrayList<>();
        for (PetriNetTab t : tabs) names.add(t.getTabTitle());
        Template shown = tab.currentTemplate();
        List<Object> selection = new ArrayList<>();
        if (tab.drawingSurface() != null && tab.drawingSurface().getSelectionObject() != null) {
            for (PetriNetObject o : tab.drawingSurface().getSelectionObject().getSelection()) {
                Object element = underlying(o);
                if (element != null && selection.stream().noneMatch(e -> e == element)) selection.add(element);
            }
        }
        return new EditorContext(names, tabs.indexOf(tab), NetDocument.fromTab(tab), shown == null ? null : shown.model(), selection);
    }

    @Override
    public List<OpenTab> openTabs() {
        List<OpenTab> result = new ArrayList<>();
        PetriNetTab shown = window.shown();
        for (PetriNetTab tab : window.tabs()) result.add(new OpenTab(tab, NetDocument.fromTab(tab), tab == shown));
        return result;
    }

    /** The model object a drawn place, transition or arc shows, the note itself for an annotation note, or null for anything else. */
    public static Object underlying(PetriNetObject o) {
        if (o instanceof TimedPlaceComponent p) return p.underlyingPlace();
        if (o instanceof TimedTransitionComponent t) return t.underlyingTransition();
        if (o instanceof TimedTransportArcComponent a) return a.underlyingTransportArc();
        if (o instanceof TimedInhibitorArcComponent a) return a.underlyingTimedInhibitorArc();
        if (o instanceof TimedInputArcComponent a) return a.underlyingTimedInputArc();
        if (o instanceof TimedOutputArcComponent a) return a.underlyingArc();
        if (o instanceof AnnotationNote n) return n;
        return null;
    }

    @Override
    public List<PetriNetTab> allTabs() {
        return window.tabs();
    }

    @Override
    public void open(PetriNetTab tab, boolean sidePanelsAsPreferred) throws ToolException {
        window.open(tab, sidePanelsAsPreferred);
        String key = OnEdt.conversation();
        if (ConversationTabs.isRegistered(key)) ConversationTabs.work(key, tab); // the conversation's new net
    }

    @Override
    public void select(PetriNetTab tab) throws ToolException {
        refuseIfAnotherConversations(tab, "select");
        window.select(tab);
        String key = OnEdt.conversation();
        if (ConversationTabs.isRegistered(key)) ConversationTabs.work(key, tab);
    }

    @Override
    public void close(PetriNetTab tab) throws ToolException {
        refuseIfAnotherConversations(tab, "close");
        if (tab.getNetChanged()) throw new ToolException("TAPAAL has unsaved changes in " + tab.getTabTitle() + "; only the user can close it.");
        window.close(tab);
    }

    /** In a chat conversation's call: refuses to {@code what} a tab that belongs to another conversation of the chat. */
    private static void refuseIfAnotherConversations(PetriNetTab tab, String what) throws ToolException {
        String key = OnEdt.conversation();
        if (!ConversationTabs.isRegistered(key)) return;
        String owner = ConversationTabs.keyOf(tab);
        if (owner != null && !owner.equals(key)) {
            throw new ToolException(tab.getTabTitle() + " has its own conversation in TAPAAL's chat, so you cannot " + what
                + " it. Ask the user to switch to it if it is needed.");
        }
    }

    /**
     * The tab a call acts on: in a chat conversation's call its net, else (or while the conversation has no net yet) the
     * tab shown.
     *
     * @throws ToolException when no tab is open, or every net of the conversation was closed
     */
    @Override
    public PetriNetTab selectedTab() throws ToolException {
        PetriNetTab working = conversationsTab();
        if (working != null) return working;
        PetriNetTab shown = window.shown();
        if (shown == null) throw new ToolException(ReadingTools.NO_NET);
        return shown;
    }

    /** The net of the chat conversation whose call runs, or null when none runs or it has no net yet. */
    private PetriNetTab conversationsTab() throws ToolException {
        String key = OnEdt.conversation();
        return ConversationTabs.isRegistered(key) ? ConversationTabs.workingTab(key, window.tabs()) : null;
    }

    @Override
    public void requireShown(String tool) throws ToolException {
        PetriNetTab tab = conversationsTab();
        if (tab == null || tab == window.shown()) return;
        String name = tab.getTabTitle();
        throw new ToolException("Net: " + name + "\nThe user is looking at another net; " + tool + " works only while " + name
            + " is shown. Continue without it, or ask the user to switch back to " + name + ".");
    }
}
