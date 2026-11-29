package net.tapaal.mcp.tools.reading;

import net.tapaal.gui.GuiFrameController;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolException;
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

/** The running TAPAAL GUI as a {@link Workspace}: tools act on the selected tab. Call on the EDT. */
public final class GuiWorkspace implements Workspace {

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
        List<String> names = new ArrayList<>();
        for (PetriNetTab t : tabs()) names.add(t.getTabTitle());
        Template shown = tab.currentTemplate();
        List<Object> selection = new ArrayList<>();
        if (tab.drawingSurface() != null && tab.drawingSurface().getSelectionObject() != null) {
            for (PetriNetObject o : tab.drawingSurface().getSelectionObject().getSelection()) {
                Object element = underlying(o);
                if (element != null && selection.stream().noneMatch(e -> e == element)) selection.add(element);
            }
        }
        return new EditorContext(names, tabs().indexOf(tab), NetDocument.fromTab(tab), shown == null ? null : shown.model(), selection);
    }

    @Override
    public List<OpenTab> openTabs() {
        List<OpenTab> result = new ArrayList<>();
        int selected = TAPAALGUI.getAppGui() == null ? -1 : TAPAALGUI.getAppGui().getSelectedTabIndex();
        List<PetriNetTab> tabs = tabs();
        for (int i = 0; i < tabs.size(); i++) {
            result.add(new OpenTab(tabs.get(i), NetDocument.fromTab(tabs.get(i)), i == selected));
        }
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
        return tabs();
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
        if (tab.getNetChanged()) throw new ToolException("TAPAAL has unsaved changes in " + tab.getTabTitle() + "; only the user can close it.");
        controller.closeUnchangedTab(tab);
    }

    private static List<PetriNetTab> tabs() {
        GuiFrameController controller = TAPAALGUI.getAppGuiController();
        return controller == null ? List.of() : controller.getTabs();
    }

    @Override
    public PetriNetTab selectedTab() throws ToolException {
        List<PetriNetTab> tabs = tabs();
        if (tabs.isEmpty() || TAPAALGUI.getAppGui() == null) throw new ToolException(ReadingTools.NO_NET);
        int index = TAPAALGUI.getAppGui().getSelectedTabIndex();
        if (index < 0 || index >= tabs.size()) throw new ToolException(ReadingTools.NO_NET);
        return tabs.get(index);
    }
}
