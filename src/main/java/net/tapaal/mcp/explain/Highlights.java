package net.tapaal.mcp.explain;

import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.widgets.QueryPane;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import pipe.gui.canvas.DrawingSurfaceImpl;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.PetriNetObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The agent's highlights in one tab: numbered items pointing at elements, components, queries or passages of a
 * query's text, each with an optional note. They live on the tab (a client property), so they go when the tab closes
 * and stay when another component is shown. They are not part of the net, its file, its undo history or the change
 * tracking: items refer to the model objects, and an item whose object was deleted is kept but shown as deleted.
 * The canvas badges ({@link HighlightOverlay}), the notes panel ({@link HighlightNotesPanel}) and the query list marks
 * follow the items. Call on the EDT.
 */
public final class Highlights {
    /**
     * @param number    the badge number, 1, 2, ...
     * @param target    a place, transition, shared transition, arc, component (TimedArcPetriNet), query (TAPNQuery)
     *                  or annotation note (AnnotationNote)
     * @param component the component a place, transition, arc or note was found in; null for shared elements, components and queries
     * @param passage   for a query, the passage of its text that is meant, or null for the whole query
     * @param note      the agent's note, or null
     * @param label     how the item was named when it was highlighted, like "p12 Buffer" (used once it is deleted)
     * @param uid       the target's id when it was highlighted, like "p12", which a deleted item follows to the element
     *                  that has it now
     */
    public record Item(int number, Object target, TimedArcPetriNet component, String passage, String note, String label, String uid) {
    }

    private static final String KEY = "net.tapaal.mcp.explain.Highlights";

    private final PetriNetTab tab;
    private final List<Item> items = new ArrayList<>();
    /** The object each item (by number) pointed at when it was highlighted. */
    private final java.util.Map<Integer, Object> highlighted = new java.util.HashMap<>();
    private HighlightOverlay overlay;
    private HighlightNotesPanel panel;

    private Highlights(PetriNetTab tab) {
        this.tab = tab;
        // The user's own edits (deleting a highlighted element, undo, redo) reach the panel and the badges at once,
        // whether or not the canvas repaints.
        if (tab.getUndoManager() != null) tab.getUndoManager().addChangeListener(() -> {
            if (items.isEmpty()) return;
            itemsMayHaveChanged();
            if (overlay != null) overlay.repaint();
        });
    }

    /** The tab's highlights, created empty if it has none. */
    public static Highlights of(PetriNetTab tab) {
        Highlights existing = existing(tab);
        if (existing != null) return existing;
        Highlights created = new Highlights(tab);
        tab.putClientProperty(KEY, created);
        return created;
    }

    /** The tab's highlights, or null if it never had any. */
    public static Highlights existing(PetriNetTab tab) {
        return tab.getClientProperty(KEY) instanceof Highlights h ? h : null;
    }

    public PetriNetTab tab() {
        return tab;
    }

    public List<Item> items() {
        return List.copyOf(items);
    }

    /** The number the next added item gets. */
    int nextNumber() {
        return items.isEmpty() ? 1 : items.get(items.size() - 1).number() + 1;
    }

    /** Replaces the items, or adds to them, and updates what the user sees. */
    void set(List<Item> newItems, boolean add) {
        if (!add) {
            items.clear();
            highlighted.clear();
            if (overlay != null) overlay.stopWatching();
        }
        items.addAll(newItems);
        for (Item item : newItems) highlighted.put(item.number(), item.target());
        refresh();
    }

    /** Removes every item and everything shown for them. */
    public void clear() {
        items.clear();
        highlighted.clear();
        refresh();
    }

    /**
     * The item's object now. TAPAAL's query dialog replaces an edited query by a new object that keeps its uid, so a
     * highlighted query is followed by its uid to the query in its place.
     */
    private Object target(Item item) {
        if (!(item.target() instanceof TAPNQuery q)) return item.target();
        for (TAPNQuery other : tab.queries()) if (other == q) return q;
        if (q.getUid() != null) {
            for (TAPNQuery other : tab.queries()) if (q.getUid().equals(other.getUid())) return other;
        }
        return q;
    }

    /** Whether the item's object is still in the net. */
    public boolean exists(Item item) {
        Object target = item.target();
        if (target instanceof TAPNQuery q) {
            Object now = target(item);
            for (TAPNQuery other : tab.queries()) if (other == now) return true;
            return false;
        }
        if (target instanceof TimedArcPetriNet c) return isComponent(c);
        if (target instanceof SharedPlace p) return tab.network().sharedPlaces().stream().anyMatch(o -> o == p);
        if (target instanceof SharedTransition t) return tab.network().sharedTransitions().stream().anyMatch(o -> o == t);
        TimedArcPetriNet c = item.component();
        if (c == null || !isComponent(c)) return false;
        if (target instanceof TimedPlace p) return c.places().stream().anyMatch(o -> o == p);
        if (target instanceof TimedTransition t) return c.transitions().stream().anyMatch(o -> o == t);
        if (target instanceof TransportArc) return contains(c.transportArcs(), target);
        if (target instanceof TimedInhibitorArc) return contains(c.inhibitorArcs(), target);
        if (target instanceof TimedInputArc) return contains(c.inputArcs(), target);
        if (target instanceof TimedOutputArc) return contains(c.outputArcs(), target);
        if (target instanceof AnnotationNote) {
            for (Template t : tab.allTemplates()) {
                if (t.model() == c) return t.guiModel() != null && contains(java.util.List.of(t.guiModel().getLabels()), target);
            }
        }
        return false;
    }

    private static boolean contains(Iterable<?> objects, Object target) {
        for (Object o : objects) if (o == target) return true;
        return false;
    }

    private boolean isComponent(TimedArcPetriNet c) {
        for (Template t : tab.allTemplates()) if (t.model() == c) return true;
        return false;
    }

    /** The components the item is drawn in: none for a query or a deleted item; every component sharing a shared element. */
    public List<TimedArcPetriNet> componentsOf(Item item) {
        List<TimedArcPetriNet> result = new ArrayList<>();
        if (!exists(item) || item.target() instanceof TAPNQuery) return result;
        Object target = item.target();
        for (Template t : tab.allTemplates()) {
            TimedArcPetriNet c = t.model();
            boolean in;
            if (target instanceof TimedArcPetriNet) in = c == target;
            else if (target instanceof SharedPlace p) in = c.places().stream().anyMatch(o -> o == p);
            else if (target instanceof SharedTransition s) in = c.transitions().stream().anyMatch(o -> o.isShared() && o.sharedTransition() == s);
            else in = c == item.component();
            if (in) result.add(c);
        }
        return result;
    }

    /** The item as listed: "p12 Buffer", or with " (deleted)" once its object is gone. Uses the current names. */
    public String label(Item item) {
        if (!exists(item)) return item.label() + " (deleted)";
        if (passageGone(item)) return item.label() + " (" + PASSAGE_GONE + ")";
        return describe(target(item), item.passage(), IdSource.forNetwork(tab.network())) + (changed(item) ? " (" + CHANGED + ")" : "");
    }

    /** Whether the (existing) item now points at another element than the one highlighted. */
    private boolean changed(Item item) {
        Object original = highlighted.get(item.number());
        return original != null && original != item.target() && exists(item);
    }

    /** "1 · p12 Buffer — the note". */
    public String entryText(Item item) {
        return item.number() + " · " + label(item) + (item.note() == null ? "" : " — " + item.note());
    }

    /**
     * An entry of the notes panel in parts.
     *
     * @param title   the name: "Sender_A", "P1 -> T1", "passage \"EF\""
     * @param detail  the id and where it is: "p6 · Sender", "c1 · component", "q2 · query", "p3 · shared"
     * @param note    the agent's note, or null
     * @param deleted whether the item's object is gone
     * @param changed whether the item now points at another element than the one highlighted (an undo replaced it by
     *                the element with its id), so the note may no longer hold
     */
    public record Entry(int number, String title, String detail, String note, boolean deleted, boolean changed) {
        public Entry(int number, String title, String detail, String note, boolean deleted) {
            this(number, title, detail, note, deleted, false);
        }
    }

    /** Shown for an item that points at another element than the one highlighted. */
    public static final String CHANGED = "changed since highlighted";

    /** Shown for a passage item whose passage is no longer in its query (after an edit or an undo). */
    public static final String PASSAGE_GONE = "passage no longer in the query";

    /** Whether the item is a passage its (existing) query no longer contains. */
    public boolean passageGone(Item item) {
        return item.passage() != null && target(item) instanceof TAPNQuery q && exists(item)
            && !QueryPane.containsPassage(q.getQuery(), item.passage());
    }

    /** The item's entry, with the current names (or the names it had, once deleted). */
    public Entry entry(Item item) {
        if (passageGone(item)) {
            return new Entry(item.number(), "passage \"" + item.passage() + "\"", queryName((TAPNQuery) target(item)) + " · query · "
                + PASSAGE_GONE, item.note(), true);
        }
        boolean deleted = !exists(item);
        String described = deleted ? item.label() : describe(target(item), item.passage(), IdSource.forNetwork(tab.network()));
        int space = described.indexOf(' ');
        String uid = space < 0 ? described : described.substring(0, space);
        String title = space < 0 ? described : described.substring(space + 1).strip();
        if (title.length() > 1 && (title.startsWith("(") && title.endsWith(")") || title.startsWith("\"") && title.endsWith("\""))) {
            title = title.substring(1, title.length() - 1);
        }
        Object target = item.target();
        String where;
        if (target instanceof TAPNQuery) where = "query";
        else if (target instanceof TimedArcPetriNet) where = "component";
        else if (item.component() != null) where = item.component().name();
        else where = "shared" + notInShown(target);
        boolean changed = !deleted && changed(item);
        // The user never sees ids: an element with a name is shown by its name; an arc, or a query without a name, keeps its id.
        String shownAs;
        if (item.passage() != null && target(item) instanceof TAPNQuery q) shownAs = queryName(q) + " · ";
        else if (title.isBlank() || target instanceof TransportArc || target instanceof TimedInputArc
            || target instanceof TimedOutputArc) shownAs = uid + " · ";
        else shownAs = "";
        return new Entry(item.number(), title.isBlank() ? uid : title, shownAs + where + (changed ? " · " + CHANGED : ""), item.note(),
            deleted, changed);
    }

    /** The query as the user knows it: "its name" in quotes, or its id when it has no name. */
    private String queryName(TAPNQuery q) {
        String name = q.getName();
        return name == null || name.isBlank() ? IdSource.forNetwork(tab.network()).ofQuery(q) : "\"" + name + "\"";
    }

    /** " (not in Sender)" when a shared place or transition is not in the component on the canvas, else "". */
    private String notInShown(Object target) {
        Template shown = tab.currentTemplate();
        if (shown == null) return "";
        TimedArcPetriNet net = shown.model();
        boolean in;
        if (target instanceof dk.aau.cs.model.tapn.SharedPlace sp) in = net.places().contains(sp);
        else if (target instanceof dk.aau.cs.model.tapn.SharedTransition st) in = st.transitions().stream().anyMatch(t -> t.model() == net);
        else return "";
        return in ? "" : " (not in " + net.name() + ")";
    }

    static String describe(Object target, String passage, IdSource ids) {
        if (target instanceof TAPNQuery q) {
            String uid = ids.ofQuery(q);
            return passage == null ? uid + " \"" + q.getName() + "\"" : uid + " (passage \"" + passage + "\")";
        }
        return ReadingTools.describe(target, ids);
    }

    /** Whether a drawn object shows the item's target. */
    static boolean shows(PetriNetObject o, Object target) {
        Object underlying = GuiWorkspace.underlying(o);
        if (underlying == null) return false;
        if (underlying == target) return true;
        return target instanceof SharedTransition s && underlying instanceof TimedTransition t && t.isShared() && t.sharedTransition() == s;
    }

    /** The query list mark of a query: its badges and passages, or null if no item points at it. */
    QueryPane.AgentMark queryMark(TAPNQuery query) {
        List<String> badges = new ArrayList<>();
        List<String> passages = new ArrayList<>();
        for (Item item : items) {
            if (target(item) != query || passageGone(item)) continue;
            badges.add(String.valueOf(item.number()));
            if (item.passage() != null) passages.add(item.passage());
        }
        return badges.isEmpty() ? null : new QueryPane.AgentMark(String.join(", ", badges), passages);
    }

    /** The overlay drawing the badges on the canvas, or null while there are no items. */
    public HighlightOverlay overlay() {
        return items.isEmpty() ? null : overlay;
    }

    /** The notes panel, or null while there are no items. */
    public HighlightNotesPanel panel() {
        return items.isEmpty() ? null : panel;
    }

    /** Puts the badges, the notes panel and the query list marks in line with the items. */
    void refresh() {
        DrawingSurfaceImpl surface = tab.drawingSurface();
        if (items.isEmpty()) {
            if (surface != null && overlay != null && surface.getOverlay() == overlay) surface.setOverlay(null);
            if (overlay != null) overlay.stopWatching();
            if (panel != null && tab.getAgentSidePanel() == panel) tab.setAgentSidePanel(null);
            if (tab.getQueryPane() != null) tab.getQueryPane().setAgentMarks(null);
            return;
        }
        if (overlay == null) overlay = new HighlightOverlay(this);
        if (surface != null) {
            if (surface.getOverlay() != overlay) surface.setOverlay(overlay);
            else overlay.repaint();
        }
        if (panel == null) panel = new HighlightNotesPanel(this);
        panel.update();
        tab.setAgentSidePanel(panel);
        if (tab.getQueryPane() != null) tab.getQueryPane().setAgentMarks(this::queryMark);
    }

    /**
     * Called when an item's state may have changed (e.g. its object was deleted or renamed): when the canvas is painted
     * and around every agent tool call. The panel follows.
     */
    void itemsMayHaveChanged() {
        followUids();
        if (panel != null) panel.update();
        // a passage may have gone from its query, or come back
        if (tab.getQueryPane() != null) tab.getQueryPane().repaintAgentMarks();
    }

    /**
     * An item whose object is gone follows its uid to the element that has it now: sharing a place keeps its uid on the
     * shared place, and undoing the share gives the uid back to the local place.
     */
    private void followUids() {
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            if (item.target() instanceof TAPNQuery || exists(item)) continue;
            if (item.uid() == null) continue;
            Object found = Ids.find(tab.network(), tab.queries(), item.uid()).orElse(null);
            if (found == null || found instanceof TAPNQuery) continue;
            Item followed = null;
            if (found instanceof SharedPlace || found instanceof SharedTransition || found instanceof TimedArcPetriNet) {
                followed = new Item(item.number(), found, null, item.passage(), item.note(), item.label(), item.uid());
            } else {
                for (Template t : tab.allTemplates()) {
                    Item candidate = new Item(item.number(), found, t.model(), item.passage(), item.note(), item.label(), item.uid());
                    if (exists(candidate)) {
                        followed = candidate;
                        break;
                    }
                }
            }
            if (followed != null && exists(followed)) items.set(i, followed);
        }
    }

    /** {@link #itemsMayHaveChanged} for the selected tab's highlights, if any. Call on the EDT. */
    public static void itemsMayHaveChanged(Workspace ws) {
        try {
            PetriNetTab tab = ws.selectedTab();
            Highlights h = tab == null ? null : existing(tab);
            if (h != null) {
                h.itemsMayHaveChanged();
                if (h.overlay != null) h.overlay.repaint();
            }
        } catch (ToolException noTab) {
            // no tab open: nothing is shown
        }
    }

    /**
     * Shows the component on the canvas, as the user would by choosing it in the component list.
     *
     * @return whether the canvas changed to it
     */
    static boolean showComponent(PetriNetTab tab, TimedArcPetriNet component) {
        Template now = tab.currentTemplate();
        if (now != null && now.model() == component) return false;
        if (tab.isInAnimationMode()) {
            // The simulator lists only the active components; step through its (cyclic) list.
            if (!component.isActive()) return false;
            int count = tab.numberOfActiveTemplates();
            for (int i = 0; i < count; i++) {
                tab.nextComponent();
                Template shown = tab.currentTemplate();
                if (shown != null && shown.model() == component) return true;
            }
            // Not found: go back to the component the user had.
            for (int i = 0; i < count && now != null; i++) {
                Template shown = tab.currentTemplate();
                if (shown != null && shown.model() == now.model()) break;
                tab.nextComponent();
            }
            return false;
        }
        for (Template t : tab.allTemplates()) {
            if (t.model() != component) continue;
            tab.selectTemplate(t);
            Template shown = tab.currentTemplate();
            if (shown == null || shown.model() != component || tab.drawingSurface().getGuiModel() != t.guiModel()) {
                tab.getTemplateExplorer().openSelectedTemplate();
            }
            return true;
        }
        return false;
    }

    /** Shows what the item points at, as the user asked by clicking its entry: its component, then selects it. */
    public void show(Item item) {
        if (!exists(item)) return;
        if (target(item) instanceof TAPNQuery q) {
            if (tab.getQueryPane() != null) tab.getQueryPane().getJList().setSelectedValue(q, true);
            return;
        }
        List<TimedArcPetriNet> components = componentsOf(item);
        if (components.isEmpty()) return;
        Template now = tab.currentTemplate();
        if (now == null || !components.contains(now.model())) showComponent(tab, components.get(0));
        if (item.target() instanceof TimedArcPetriNet) return;
        DrawingSurfaceImpl surface = tab.drawingSurface();
        for (PetriNetObject o : surface.getGuiModel().getPetriNetObjects()) {
            if (!shows(o, item.target())) continue;
            surface.getSelectionObject().clearSelection();
            o.select();
            if (surface.getParent() instanceof javax.swing.JViewport) surface.scrollToCenter(o);
            return;
        }
    }
}
