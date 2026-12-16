package net.tapaal.mcp.explain;

import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import pipe.gui.Constants;
import pipe.gui.canvas.DrawingSurfaceImpl;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.PetriNetObject;

import javax.swing.JViewport;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * setView: the zoom of the canvas (View > Zoom, Fit to screen) and which component and element it shows. Changes only
 * the view: no undo step, and the zoom is not part of the net.
 */
public final class ViewTool {
    private ViewTool() {}

    public static Tool tool(Workspace ws) {
        return new Tool("setView", HighlightTools.GROUP,
            "Changes what the user sees of the selected net, without editing it (no undo step; works in simulation mode too): "
                + "zoom sets the zoom of the shown component in percent (" + Constants.ZOOM_MIN + " to " + Constants.ZOOM_MAX
                + ", 100 is normal; TAPAAL keeps a zoom per component, and show switches before zooming), fit: true fits the shown component to the window as View > Fit to screen does, and show switches "
                + "to the component of an element (or to a component) and scrolls the element into the middle. Give zoom or "
                + "fit, not both; show goes with either. Answers the zoom and the shown component.",
            "{\"type\": \"object\", \"properties\": {"
                + "\"zoom\": {\"type\": \"integer\", \"minimum\": " + Constants.ZOOM_MIN + ", \"maximum\": " + Constants.ZOOM_MAX
                + ", \"description\": \"Zoom in percent.\"}, "
                + "\"fit\": {\"type\": \"boolean\", \"description\": \"true: fit the shown component to the window.\"}, "
                + "\"show\": {\"type\": \"string\", \"description\": \"Id or name of an element or component to show, e.g. p3 or c2.\"}"
                + "}, \"additionalProperties\": false}",
            ThreadMark.EDT,
            args -> {
                PetriNetTab tab = ws.selectedTab();
                NetDocument doc = ws.selected();
                return ToolResult.ok(setView(tab, doc, ws.ids(doc), args));
            });
    }

    /**
     * Whether {@code ref} is an element, component, annotation note or query of the selected net, by id or by a name
     * that names one element (Component.Name, or a name unique in the net), for the chat panel's links. Call on the EDT.
     */
    public static boolean hasId(Workspace ws, String ref) {
        return idOf(ws, ref) != null;
    }

    /** The id {@code ref} stands for in the selected net (see {@link #hasId}); null if none or ambiguous. */
    static String idOf(Workspace ws, String ref) {
        try {
            NetDocument doc = ws.selected();
            if (Ids.find(doc.network(), doc.queries(), ref).isPresent() || Ids.findNote(doc.templates(), ref).isPresent()) return ref;
            return new ElementResolver(doc, ws.ids(doc)).resolve(ref, ElementResolver.Kind.ELEMENT).uid();
        } catch (ToolException none) {
            return null;
        } catch (RuntimeException e) {
            System.err.println("Looking up " + ref + " for the chat panel failed:");
            e.printStackTrace();
            return null;
        }
    }

    /**
     * Shows the element with id or name {@code ref} as setView's show does (its component, scrolled to the middle), or selects the
     * query with it in the query list. An element is also selected on the canvas. Call on the EDT.
     *
     * @return false when {@code ref} is not one of the selected net's
     */
    public static boolean showId(Workspace ws, String ref) {
        String id = idOf(ws, ref);
        if (id == null) return false;
        try {
            PetriNetTab tab = ws.selectedTab();
            NetDocument doc = ws.selected();
            if (id.startsWith("q")) {
                Object query = Ids.find(doc.network(), doc.queries(), id).orElse(null);
                if (tab.getQueryPane() != null) tab.getQueryPane().getJList().setSelectedValue(query, true);
                return true;
            }
            setView(tab, doc, ws.ids(doc), Map.of("show", id));
            select(tab, Ids.find(doc.network(), doc.queries(), id).orElse(null));
            return true;
        } catch (ToolException cannot) {
            return false;
        } catch (RuntimeException e) {
            System.err.println("Showing " + id + " for the chat panel failed:");
            e.printStackTrace();
            return false;
        }
    }

    /**
     * Selects the drawn {@code target} on the canvas, as a click on it would, so that it is marked even when it was in
     * view already. Not while simulating, where elements are not selected.
     */
    private static void select(PetriNetTab tab, Object target) {
        if (target == null || target instanceof TimedArcPetriNet || tab.isInAnimationMode()) return;
        DrawingSurfaceImpl surface = tab.drawingSurface();
        for (PetriNetObject o : surface.getGuiModel().getPetriNetObjects()) {
            if (!Highlights.shows(o, target)) continue;
            surface.getSelectionObject().clearSelection();
            o.select();
            return;
        }
    }

    static String setView(PetriNetTab tab, NetDocument doc, IdSource ids, Map<String, Object> args) throws ToolException {
        String header = ReadingTools.header(doc);
        Object zoomArg = args.get("zoom");
        boolean fit = Boolean.TRUE.equals(args.get("fit"));
        String show = args.get("show") instanceof String s && !s.isBlank() ? s.strip() : null;
        if (zoomArg != null && fit) throw new ToolException(header + "Give zoom or fit, not both.");
        if (zoomArg == null && !fit && show == null) {
            throw new ToolException(header + "Give zoom (a percent from " + Constants.ZOOM_MIN + " to " + Constants.ZOOM_MAX
                + "), fit: true, or show (an element or component).");
        }
        Integer zoom = null;
        if (zoomArg != null) {
            if (!(zoomArg instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())
                || n.doubleValue() < Constants.ZOOM_MIN || n.doubleValue() > Constants.ZOOM_MAX) {
                throw new ToolException(header + "zoom must be a whole percent from " + Constants.ZOOM_MIN + " to " + Constants.ZOOM_MAX
                    + ", not " + zoomArg + ".");
            }
            zoom = ((Number) zoomArg).intValue();
        }

        // Resolve before changing anything, so a refusal leaves the view as it was.
        Object target = null;
        List<TimedArcPetriNet> components = List.of();
        if (show != null) {
            ElementResolver.Resolved resolved;
            try {
                resolved = new ElementResolver(doc, ids).resolve(show, ElementResolver.Kind.ELEMENT);
            } catch (ToolException e) {
                throw new ToolException(header + e.getMessage());
            }
            target = resolved.element();
            components = componentsOf(tab, target, resolved.component());
            if (components.isEmpty()) throw new ToolException(header + ReadingTools.describe(target, ids) + " is not drawn in any component.");
        }

        TimedArcPetriNet switchedTo = null;
        if (fit && !(tab.drawingSurface().getParent() instanceof javax.swing.JViewport)) {
            throw new ToolException(header + "The canvas is not shown now, so it cannot be fitted to the window.");
        }
        if (target != null) {
            Template now = tab.currentTemplate();
            if ((now == null || !components.contains(now.model())) && Highlights.showComponent(tab, components.get(0))) {
                switchedTo = components.get(0);
            }
        }
        if (zoom != null) tab.zoomTo(zoom);
        if (fit) {
            tab.fitToScreen();
            tab.setIsAlreadyFitToScreen(false); // the user's Fit to screen button keeps fitting, as its label says
        }
        boolean centered = false;
        if (target != null && !(target instanceof TimedArcPetriNet)) {
            DrawingSurfaceImpl surface = tab.drawingSurface();
            for (PetriNetObject o : surface.getGuiModel().getPetriNetObjects()) {
                if (!Highlights.shows(o, target)) continue;
                if (surface.getParent() instanceof JViewport) {
                    surface.scrollToCenter(o);
                    centered = true;
                }
                break;
            }
        }

        StringBuilder out = new StringBuilder(header);
        out.append("Zoom is ").append(zoom != null || fit ? "now " : "").append(tab.drawingSurface().getZoomController().getPercent()).append("%. ");
        Template shown = tab.currentTemplate();
        if (shown != null) {
            out.append("The canvas ").append(switchedTo != null ? "now shows" : "shows").append(" component ")
                .append(ids.of(shown.model())).append(' ').append(shown.model().name());
            if (centered) out.append(", with ").append(ReadingTools.describe(target, ids)).append(" in the middle");
            out.append('.');
        }
        return out.append('\n').toString();
    }

    /** The components {@code target} is drawn in; {@code resolvedIn} first when the reference named one. */
    private static List<TimedArcPetriNet> componentsOf(PetriNetTab tab, Object target, TimedArcPetriNet resolvedIn) {
        List<TimedArcPetriNet> result = new ArrayList<>();
        for (Template t : tab.allTemplates()) {
            TimedArcPetriNet c = t.model();
            boolean in;
            if (target instanceof TimedArcPetriNet) in = c == target;
            else if (target instanceof SharedPlace p) in = c.places().stream().anyMatch(o -> o == p);
            else if (target instanceof SharedTransition s) in = c.transitions().stream().anyMatch(o -> o.isShared() && o.sharedTransition() == s);
            else in = c == resolvedIn;
            if (in) result.add(c);
        }
        if (resolvedIn != null && result.remove(resolvedIn)) result.add(0, resolvedIn);
        return result;
    }
}
