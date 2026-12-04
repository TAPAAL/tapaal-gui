package net.tapaal.mcp.tools.editing;

import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedTransition;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.edit.EditTransaction;
import net.tapaal.mcp.edit.LayeredLayout;
import net.tapaal.mcp.edit.NetReplacer;
import net.tapaal.mcp.explain.Highlights;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.Workspace;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** improveLayout, replaceComponent and replaceModel: big changes to the selected net, each one undo step. */
public final class LayoutAndReplaceTools {
    public static final String GROUP = "editing";

    private LayoutAndReplaceTools() {}

    public static List<Tool> all(Workspace ws) {
        return List.of(
            new Tool("improveLayout", GROUP,
                "Rearranges a component of the selected net in a layered left-to-right layout: elements are put in columns by "
                    + "their distance from the start (marked places and elements without input first), ordered within a column "
                    + "to reduce crossing arcs, on TAPAAL's grid; arcs at moved elements become straight; each arc's label stays at "
                    + "TAPAAL's spot at the arc's middle where its text neither touches nor is crossed by the arc, else goes a few "
                    + "pixels beside the arc (then moved along it), and each name label goes centred above its element, or below when "
                    + "there is more room (beside it or at a corner when both are taken), a few pixels away, where it overlaps no "
                    + "other arc, element, note or other label (when none is clear, the least crowded); notes "
                    + "stay where they are and elements keep clear of them (a whole component moves right or down if it must, so "
                    + "that no arc passes behind a note either). With `elements`, only those move (next to their connected elements) and everything else "
                    + "stays put (only their labels, their arcs' labels and the labels these now cover are placed again; their arcs "
                    + "keep clear of notes too where a spot near their neighbours allows); use that to tidy up elements you just added. "
                    + "With `labelsOnly: true`, no element moves: every name label and arc label of the component is placed as above; "
                    + "use that when asked to improve the labels. Answers with how many elements (or labels) moved, then the "
                    + "net's problems. One undo step for the user. Use it after adding many elements or when the user asks to "
                    + "tidy up the drawing; it changes only positions, never the net's behaviour.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"component\": {\"type\": \"string\", \"description\": \"Component id (like c1) or name. Default: the component shown on the canvas, or the only one.\"}, "
                    + "\"elements\": {\"type\": \"array\", \"items\": {\"type\": \"string\"}, \"minItems\": 1, "
                    + "\"description\": \"Places and transitions (ids or names) to move; all others keep their positions. Default: lay out the whole component.\"}, "
                    + "\"labelsOnly\": {\"type\": \"boolean\", \"description\": \"Move no element; place every name and arc label of the component. Not with elements.\"}}, "
                    + "\"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> {
                    PetriNetTab tab = ws.selectedTab();
                    boolean labelsOnly = Boolean.TRUE.equals(args.get("labelsOnly"));
                    return EditTransaction.run(tab, tx -> improveLayout(tx, (String) args.get("component"), strings(args.get("elements")), labelsOnly));
                }),
            new Tool("replaceComponent", GROUP,
                "Replaces one component of the selected net by the given <net> element, in place: the component keeps its id "
                    + "and its position in the component list. Get the current XML with getComponent format=xml, change it, "
                    + "and pass it back. Keep the uids you got from getComponent; leave uid out on new elements; never invent one "
                    + "(a uid that is not the element's own in this component gets replaced by a new one, and the answer "
                    + "says so). Shared places and transitions are used by their names and "
                    + "must be declared in the net (getModel format=xml shows them); constants, color types and variables are "
                    + "the net's. Answers with the component's new element counts, then the net's problems (for example queries "
                    + "that use removed places). One undo step for the user. Use it for big rewrites of a component; prefer "
                    + "editNet for small changes.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"component\": {\"type\": \"string\", \"description\": \"Component id (like c1) or name.\"}, "
                    + "\"xml\": {\"type\": \"string\", \"description\": \"The component's <net> element, as getComponent format=xml returns it.\"}}, "
                    + "\"required\": [\"component\", \"xml\"], \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> {
                    PetriNetTab tab = ws.selectedTab();
                    return clearingHighlights(tab, EditTransaction.run(tab, tx -> NetReplacer.replaceComponent(tx, (String) args.get("component"), (String) args.get("xml"))));
                }),
            new Tool("replaceModel", GROUP,
                "Replaces the whole selected net (components, shared places and transitions, constants, color types, "
                    + "variables and queries) by the given .tapn document, in place: the tab, its name and its file stay. Get the "
                    + "current XML with getModel format=xml, change it, and pass it back. The net type (timed, colored, "
                    + "stochastic, game) must stay the same. Keep the uids you got from getModel; leave uid out on new elements; "
                    + "never invent one (a uid that is not the element's own gets replaced by a new one, and the answer says so). "
                    + "Answers with what the net now holds, then its problems. One undo step for the user. Use it for rewrites "
                    + "across components or of the declarations; prefer replaceComponent for one component and editNet for "
                    + "small changes.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"xml\": {\"type\": \"string\", \"description\": \"The whole .tapn document (<pnml>), as getModel format=xml returns it.\"}}, "
                    + "\"required\": [\"xml\"], \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> {
                    PetriNetTab tab = ws.selectedTab();
                    return clearingHighlights(tab, EditTransaction.run(tab, tx -> NetReplacer.replaceModel(tx, (String) args.get("xml"))));
                })
        );
    }

    public static final String HIGHLIGHTS_CLEARED = "Cleared the highlights, since their elements were replaced.";

    /** After a replacement the highlights point at objects that are gone: they are cleared, and the answer says so. */
    private static ToolResult clearingHighlights(PetriNetTab tab, ToolResult result) {
        Highlights highlights = Highlights.existing(tab);
        if (result.isError() || highlights == null || highlights.items().isEmpty()) return result;
        highlights.clear();
        return ToolResult.ok(result.text() + "\n" + HIGHLIGHTS_CLEARED);
    }

    private static List<String> strings(Object value) {
        if (value == null) return null;
        List<String> result = new ArrayList<>();
        for (Object item : (List<?>) value) result.add(String.valueOf(item));
        return result;
    }

    static void improveLayout(EditTransaction tx, String componentRef, List<String> elements, boolean labelsOnly) throws ToolException {
        if (labelsOnly && elements != null) {
            throw new ToolException("labelsOnly moves no element; leave out `elements`, or leave out labelsOnly to move them.");
        }
        PetriNetTab tab = tx.tab();
        NetDocument doc = tx.document();
        ElementResolver resolver = new ElementResolver(doc, tx.ids());
        TimedArcPetriNet component;
        if (componentRef != null) {
            component = resolver.resolveComponent(componentRef);
        } else if (doc.components().size() == 1) {
            component = doc.components().get(0);
        } else if (tab.currentTemplate() != null) {
            component = tab.currentTemplate().model();
        } else {
            List<String> names = new ArrayList<>();
            for (TimedArcPetriNet c : doc.components()) names.add(tx.ids().of(c) + " " + c.name());
            throw new ToolException("Which component? The components are " + String.join(", ", names) + ".");
        }
        Template template = null;
        for (Template t : tab.allTemplates()) {
            if (t.model() == component) template = t;
        }
        if (template == null) throw new ToolException("Component `" + component.name() + "` has no drawing.");

        if (labelsOnly) {
            int placed = LayeredLayout.placeAllLabels(tx, template);
            tx.changed(placed == 0
                ? "No label moved: the labels of " + component.name() + " are already where improveLayout puts them."
                : "Placed " + placed + (placed == 1 ? " label" : " labels") + " in " + component.name() + "; no element moved.");
            return;
        }
        Set<PlaceTransitionObject> movable = null;
        if (elements != null) {
            movable = Collections.newSetFromMap(new IdentityHashMap<>());
            for (String ref : elements) movable.add(drawnElement(template, component, resolver.resolve(ref, ElementResolver.Kind.ELEMENT), ref));
        }
        int moved = LayeredLayout.apply(tx, template, movable);
        tx.changed(moved == 0
            ? "Nothing moved: " + component.name() + " is already laid out like this."
            : "Moved " + moved + (moved == 1 ? " element" : " elements") + " in " + component.name() + ".");
    }

    /** The drawn place or transition of {@code template} that {@code resolved} names. */
    private static PlaceTransitionObject drawnElement(Template template, TimedArcPetriNet component, ElementResolver.Resolved resolved, String ref) throws ToolException {
        Object element = resolved.element();
        if (!(element instanceof TimedPlace) && !(element instanceof TimedTransition) && !(element instanceof SharedTransition)) {
            throw new ToolException("`" + ref + "` is not a place or transition; improveLayout moves places and transitions.");
        }
        for (PetriNetObject o : template.guiModel().getPlaceTransitionObjects()) {
            if (o instanceof TimedPlaceComponent p && p.underlyingPlace() == element) return p;
            if (o instanceof TimedTransitionComponent t && (t.underlyingTransition() == element
                || t.underlyingTransition().isShared() && t.underlyingTransition().sharedTransition() == element)) {
                return t;
            }
        }
        throw new ToolException("`" + ref + "` is not in component `" + component.name() + "`.");
    }
}
