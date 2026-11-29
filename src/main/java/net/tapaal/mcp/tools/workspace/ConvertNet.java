package net.tapaal.mcp.tools.workspace;

import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimeInvariant;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.edit.EditTransaction;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.ProblemCollector;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import pipe.gui.petrinet.PetriNetTab;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * convertNet: TAPAAL's status-bar switches (timed, game, colored, stochastic). As there, the converted net is a copy in a
 * new tab and the original stays as it is; what the confirmation dialogs warn about is said in the answer instead.
 */
final class ConvertNet {
    /** Copies convertNet made; weak, so a closed tab is forgotten. */
    private static final Set<PetriNetTab> COPIES = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Whether {@code tab} is a copy convertNet made that nobody has changed since: it has no undo or redo steps. The
     * agent may close such a tab although it was never saved, which takes its own conversion back.
     */
    public static boolean isUntouchedCopy(PetriNetTab tab) {
        return COPIES.contains(tab) && tab.getUndoManager() != null
            && tab.getUndoManager().undoableCount() == 0 && tab.getUndoManager().redoableCount() == 0;
    }

    private ConvertNet() {}

    static Tool tool(Workspace ws) {
        return new Tool("convertNet", WorkspaceTools.GROUP,
            "Converts the selected net to another type, as TAPAAL's switches in the status bar do: a converted copy opens in "
                + "a new tab (named like intro-example-untimed.tapn) and is selected; the original tab is not changed. Give "
                + "only the flags to change. Removing a feature removes its information (time: invariants, intervals, "
                + "urgency, transport arcs, token ages; game: uncontrollable transitions; colors: color types, variables, "
                + "guards and colored markings; stochastic: delay distributions) and the answer says what was removed. "
                + "Stochastic queries become SMC queries and back. A stochastic net must be timed and not a game. The new "
                + "tab is not saved; only the user can save it. Not an undo step: to take a conversion back, close the new tab with closeTab, which you may do only while nothing in "
                + "the copy has changed since convertNet made it.",
            "{\"type\": \"object\", \"properties\": {"
                + "\"timed\": {\"type\": \"boolean\", \"description\": \"Time semantics (timed-arc Petri net).\"}, "
                + "\"game\": {\"type\": \"boolean\", \"description\": \"Game semantics (controllable and uncontrollable transitions).\"}, "
                + "\"colored\": {\"type\": \"boolean\", \"description\": \"Colored tokens.\"}, "
                + "\"stochastic\": {\"type\": \"boolean\", \"description\": \"Stochastic semantics (delay distributions).\"}"
                + "}, \"additionalProperties\": false}",
            ThreadMark.EDT,
            args -> ToolResult.ok(convert(ws, args)));
    }

    static String convert(Workspace ws, Map<String, Object> args) throws ToolException {
        PetriNetTab original = ws.selectedTab();
        String header = "Net: " + original.getTabTitle() + "\n";
        if (original.isInAnimationMode()) throw new ToolException(header + EditTransaction.inSimulation(original));
        TAPNLens now = original.lens;
        boolean timed = flag(args, "timed", now.isTimed());
        boolean game = flag(args, "game", now.isGame());
        boolean colored = flag(args, "colored", now.isColored());
        boolean stochastic = flag(args, "stochastic", now.isStochastic());
        if (timed == now.isTimed() && game == now.isGame() && colored == now.isColored() && stochastic == now.isStochastic()) {
            throw new ToolException(header + "Nothing to convert: the net already is " + type(now) + ".");
        }
        if (stochastic && !timed) {
            throw new ToolException(header + "A stochastic net must be timed; TAPAAL has no untimed stochastic nets."
                + (now.isStochastic() ? " To make the net untimed, give stochastic: false too." : ""));
        }
        if (stochastic && game) {
            throw new ToolException(header + "A stochastic net cannot be a game; TAPAAL has no stochastic games."
                + (now.isStochastic() ? " To make the net a game, give stochastic: false too." : ""));
        }

        // One switch at a time, each to a type TAPAAL allows: stochastic goes first when removed and last when added.
        List<TAPNLens> steps = new ArrayList<>();
        TAPNLens at = now;
        if (at.isStochastic() && !stochastic) steps.add(at = new TAPNLens(at.isTimed(), at.isGame(), at.isColored(), false));
        if (at.isTimed() != timed) steps.add(at = new TAPNLens(timed, at.isGame(), at.isColored(), at.isStochastic()));
        if (at.isGame() != game) steps.add(at = new TAPNLens(at.isTimed(), game, at.isColored(), at.isStochastic()));
        if (at.isColored() != colored) steps.add(at = new TAPNLens(at.isTimed(), at.isGame(), colored, at.isStochastic()));
        if (!at.isStochastic() && stochastic) steps.add(new TAPNLens(at.isTimed(), at.isGame(), at.isColored(), true));

        List<String> done = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        PetriNetTab tab = original;
        try {
            for (TAPNLens step : steps) {
                done.add(describe(tab, step));
                tab = tab.convertedCopyQuietly(step, notes);
            }
        } catch (Exception e) {
            throw new ToolException(header + "TAPAAL could not convert the net: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
        String queries = PetriNetTab.checkQueriesQuietly(tab);
        if (!queries.isEmpty()) notes.add(queries);
        tab.setNetChanged(true); // a new, unsaved net: closing it asks the user
        COPIES.add(tab); // closeTab lets the agent close it while it is untouched
        ws.open(tab, false); // as the status-bar switches do
        String text = "Converted " + original.getTabTitle() + " to " + type(tab.lens) + " in this new tab and selected it; the tab "
            + original.getTabTitle() + " is unchanged. The new tab is not saved.\n" + String.join("\n", done);
        NetDocument doc = NetDocument.fromTab(tab);
        return WorkspaceTools.answer(ws, tab, text, notes)
            + ProblemCollector.render(ProblemCollector.collect(doc, ws.ids(doc)), doc.components().size() > 1);
    }

    private static boolean flag(Map<String, Object> args, String name, boolean otherwise) {
        Object value = args.get(name);
        return value == null ? otherwise : (Boolean) value;
    }

    /** "a timed-arc Petri net (not a game, not colored, not stochastic)". */
    private static String type(TAPNLens lens) {
        return (lens.isTimed() ? "timed" : "untimed") + ", " + (lens.isGame() ? "game" : "not a game") + ", "
            + (lens.isColored() ? "colored" : "not colored") + ", " + (lens.isStochastic() ? "stochastic" : "not stochastic");
    }

    /** What one switch from {@code tab}'s type to {@code step} does to the net, counted before converting it. */
    private static String describe(PetriNetTab tab, TAPNLens step) {
        TAPNLens lens = tab.lens;
        List<TimedArcPetriNet> components = new ArrayList<>();
        for (Template t : tab.allTemplates()) components.add(t.model());
        Set<TimedPlace> places = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<TimedTransition> transitions = Collections.newSetFromMap(new IdentityHashMap<>());
        for (TimedArcPetriNet c : components) {
            places.addAll(c.places());
            transitions.addAll(c.transitions());
        }
        List<String> removed = new ArrayList<>();
        if (lens.isTimed() && !step.isTimed()) {
            int invariants = 0, colorInvariants = 0, aged = 0, urgent = 0, intervals = 0, transport = 0;
            for (TimedPlace p : places) {
                if (p.invariant() != null && !p.invariant().equals(TimeInvariant.LESS_THAN_INFINITY)) invariants++;
                if (p.getCtiList() != null) colorInvariants += p.getCtiList().size();
                for (TimedToken t : p.tokens()) if (t.age().signum() != 0) aged++;
            }
            for (TimedTransition t : transitions) if (t.isUrgent()) urgent++;
            for (TimedArcPetriNet c : components) {
                for (TimedInputArc a : c.inputArcs()) if (!TimeInterval.ZERO_INF.equals(a.interval())) intervals++;
                for (TransportArc a : c.transportArcs()) {
                    transport++;
                    if (!TimeInterval.ZERO_INF.equals(a.interval())) intervals++;
                }
            }
            count(removed, invariants, "place invariant", "place invariants");
            count(removed, colorInvariants, "color invariant", "color invariants");
            count(removed, intervals, "arc interval", "arc intervals");
            count(removed, urgent, "urgent transition (now not urgent)", "urgent transitions (now not urgent)");
            count(removed, transport, "transport arc (now an input and an output arc)", "transport arcs (now input and output arcs)");
            count(removed, aged, "token age", "token ages");
            if (lens.isStochastic()) count(removed, customDistributions(transitions), "delay distribution", "delay distributions");
            return "Made the net untimed; removed " + (removed.isEmpty() ? "no time information (it had none)" : String.join(", ", removed)) + ".";
        }
        if (!lens.isTimed() && step.isTimed()) {
            return "Made the net timed; arcs have the interval [0,inf) and places the invariant < inf until you set others.";
        }
        if (lens.isGame() && !step.isGame()) {
            int uncontrollable = 0;
            for (TimedTransition t : transitions) if (t.isUncontrollable()) uncontrollable++;
            return "Removed the game semantics; " + (uncontrollable == 0 ? "no transition was uncontrollable."
                : uncontrollable + (uncontrollable == 1 ? " uncontrollable transition is" : " uncontrollable transitions are") + " now controllable.");
        }
        if (!lens.isGame() && step.isGame()) return "Made the net a game; every transition is controllable.";
        if (lens.isColored() && !step.isColored()) {
            int types = 0, coloredPlaces = 0, guards = 0;
            for (ColorType ct : tab.network().colorTypes()) if (!isDot(ct)) types++;
            for (TimedPlace p : places) if (!isDot(p.getColorType())) coloredPlaces++;
            for (TimedTransition t : transitions) if (t.getGuard() != null) guards++;
            count(removed, types, "color type", "color types");
            count(removed, tab.network().variables().size(), "variable", "variables");
            count(removed, guards, "transition guard", "transition guards");
            count(removed, coloredPlaces, "place color type (the place keeps its number of tokens)", "place color types (each place keeps its number of tokens)");
            return "Removed the colors; removed " + (removed.isEmpty() ? "no color information (it had none)" : String.join(", ", removed)) + ".";
        }
        if (!lens.isColored() && step.isColored()) return "Made the net colored; every place has the color type dot.";
        int queries = tab.queries() == null ? 0 : sizeOf(tab.queries());
        if (lens.isStochastic() && !step.isStochastic()) {
            int custom = customDistributions(transitions);
            return "Removed the stochastic semantics; removed " + (custom == 0 ? "no delay distribution (all were the default)"
                : custom + (custom == 1 ? " delay distribution" : " delay distributions")) + "."
                + (queries == 0 ? "" : " " + queries + (queries == 1 ? " query was" : " queries were") + " converted between SMC and non-SMC queries.");
        }
        return "Made the net stochastic; every transition has the default delay distribution."
            + (queries == 0 ? "" : " " + queries + (queries == 1 ? " query was" : " queries were") + " converted between non-SMC and SMC queries.");
    }

    private static int customDistributions(Set<TimedTransition> transitions) {
        int n = 0;
        for (TimedTransition t : transitions) if (t.hasCustomDistribution()) n++;
        return n;
    }

    private static int sizeOf(Iterable<?> items) {
        int n = 0;
        for (Object ignored : items) n++;
        return n;
    }

    private static boolean isDot(ColorType ct) {
        return ct == null || ColorType.COLORTYPE_DOT.getName().equals(ct.getName());
    }

    private static void count(List<String> parts, int n, String one, String many) {
        if (n > 0) parts.add(n + " " + (n == 1 ? one : many));
    }
}
