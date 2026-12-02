package net.tapaal.mcp.model;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.ColoredTimeInterval;
import dk.aau.cs.model.CPN.ColoredTimeInvariant;
import dk.aau.cs.model.CPN.ProductType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.CPN.Expressions.ArcExpression;
import dk.aau.cs.model.tapn.Bound;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.DoubleProbability;
import dk.aau.cs.model.tapn.IntWeight;
import dk.aau.cs.model.tapn.Probability;
import dk.aau.cs.model.tapn.RealConstant;
import dk.aau.cs.model.tapn.SMCUserDefinedDistribution;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimeInvariant;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.model.tapn.Weight;
import dk.aau.cs.model.tapn.simulation.RandomFiringMode;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.EngineSupportOptions;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import pipe.gui.petrinet.dataLayer.DataLayer;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.ArcPath;
import pipe.gui.petrinet.graphicElements.ArcPathPoint;
import pipe.gui.petrinet.graphicElements.Place;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.graphicElements.Transition;
import pipe.gui.petrinet.graphicElements.tapn.TimedInhibitorArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedInputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedOutputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransportArcComponent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compact text views of a {@link NetDocument} for an LLM reader. Rules: ids first, one element per line,
 * default or empty attributes are left out, values use the syntax the TAPAAL editor shows ([2,4], <= 5, 2'red).
 */
public final class NetSummary {
    /** {@link #model} lists places, transitions and arcs of all components only up to this many elements in total. */
    public static final int DETAIL_LIMIT = 150;
    private static final int MAX_LISTED_COLORS = 30;
    private static final int MAX_NAME_PAD = 20;
    private static final int MAX_LISTED_VALUES = 10;
    /** Note texts are shown up to this many characters. */
    public static final int MAX_NOTE_TEXT = 60;

    private final NetDocument doc;
    private final IdSource ids;

    private NetSummary(NetDocument doc, IdSource ids) {
        this.doc = doc;
        this.ids = ids;
    }

    /** The document summary followed by every component when the net is small; otherwise a pointer to getComponent. */
    public static String model(NetDocument doc, IdSource ids) {
        var s = new NetSummary(doc, ids);
        StringBuilder out = new StringBuilder(s.document());
        if (elementCount(doc) <= DETAIL_LIMIT) {
            for (TimedArcPetriNet c : doc.components()) {
                out.append('\n').append(s.component(c));
            }
        } else {
            out.append("\nThe net has ").append(elementCount(doc))
                .append(" places, transitions and arcs; call getComponent for the elements of a component.\n");
        }
        return out.toString();
    }

    /** Net type, components, shared places and transitions, declarations and queries. */
    public static String document(NetDocument doc, IdSource ids) {
        return new NetSummary(doc, ids).document();
    }

    /** Places, transitions, arcs and annotation notes of one component. */
    public static String component(NetDocument doc, IdSource ids, TimedArcPetriNet component) {
        return new NetSummary(doc, ids).component(component);
    }

    /**
     * Where the places, transitions, arcs and notes of one component are drawn: positions, angles, shown names and label
     * offsets that are not the default, and arc bends, in the coordinates editNet's x, y and bends use.
     */
    public static String layout(NetDocument doc, IdSource ids, TimedArcPetriNet component) {
        return new NetSummary(doc, ids).layout(component);
    }

    /** E.g. "timed-arc Petri net", "colored Petri net", "stochastic timed-arc Petri net", "timed-arc Petri net game". */
    public static String netType(TAPNLens lens) {
        StringBuilder type = new StringBuilder();
        if (lens.isStochastic()) type.append("stochastic ");
        if (lens.isColored()) type.append("colored ");
        type.append(lens.isTimed() ? "timed-arc Petri net" : "Petri net");
        if (lens.isGame()) type.append(" game");
        return type.toString();
    }

    public static int elementCount(NetDocument doc) {
        int count = 0;
        for (TimedArcPetriNet c : doc.components()) {
            count += c.places().size() + c.transitions().size() + arcCount(c);
        }
        return count;
    }

    // ---------------------------------------------------------------- document

    private String document() {
        TAPNLens lens = doc.lens();
        StringBuilder out = new StringBuilder();
        out.append("Type: ").append(netType(lens)).append('\n');
        if (doc.inSimulation()) {
            out.append("Simulation mode: markings are the current simulation state.\n");
        }

        List<TimedArcPetriNet> components = doc.components();
        out.append("Components (").append(components.size()).append("):\n");
        Table table = new Table();
        for (TimedArcPetriNet c : components) {
            List<String> fields = new ArrayList<>();
            if (!c.isActive()) fields.add("inactive");
            int notes = notes(c).size();
            fields.add(plural(c.places().size(), "place") + ", " + plural(c.transitions().size(), "transition") + ", " + plural(arcCount(c), "arc")
                + (notes == 0 ? "" : ", " + plural(notes, "note")));
            table.add(ids.of(c), c.name(), fields);
        }
        table.appendTo(out);

        if (!doc.network().sharedPlaces().isEmpty()) {
            out.append("Shared places (").append(doc.network().sharedPlaces().size()).append("):\n");
            Table shared = new Table();
            for (SharedPlace p : doc.network().sharedPlaces()) {
                List<String> fields = placeFields(p);
                List<String> users = new ArrayList<>();
                for (TimedArcPetriNet c : components) {
                    if (c.places().contains(p)) users.add(c.name());
                }
                fields.add(users.isEmpty() ? "unused" : "used in " + String.join(", ", users));
                shared.add(ids.of(p), p.name(), fields);
            }
            shared.appendTo(out);
        }

        if (!doc.network().sharedTransitions().isEmpty()) {
            out.append("Shared transitions (").append(doc.network().sharedTransitions().size()).append("):\n");
            Table shared = new Table();
            for (SharedTransition t : doc.network().sharedTransitions()) {
                List<String> fields = transitionFields(t.isUrgent(), t.isUncontrollable(), t.getGuard() == null ? null : t.getGuard().toString(),
                    t.hasCustomDistribution() ? t.getDistribution().summary() : null, t.getWeight(), t.getFiringMode().toString());
                List<String> users = new ArrayList<>();
                for (TimedTransition used : t.transitions()) {
                    users.add(used.model().name() + " (" + ids.of(used) + ")");
                }
                fields.add(users.isEmpty() ? "unused" : "used in " + String.join(", ", users));
                shared.add(ids.of(t), t.name(), fields);
            }
            shared.appendTo(out);
        }

        List<String> constants = new ArrayList<>();
        for (Constant c : doc.network().constants()) constants.add(c.toString());
        for (RealConstant c : doc.network().realConstants()) constants.add(c.toString());
        if (!constants.isEmpty()) {
            out.append("Constants: ").append(String.join(", ", constants)).append('\n');
        }

        if (lens.isStochastic() && !doc.network().userDefinedDistributions().isEmpty()) {
            List<String> custom = new ArrayList<>();
            for (SMCUserDefinedDistribution d : doc.network().userDefinedDistributions()) custom.add(customDistributionText(d));
            out.append("Custom distributions: ").append(String.join("; ", custom)).append('\n');
        }

        if (lens.isColored()) {
            List<ColorType> colorTypes = new ArrayList<>();
            for (ColorType ct : doc.network().colorTypes()) {
                if (!isDot(ct)) colorTypes.add(ct);
            }
            if (!colorTypes.isEmpty()) {
                out.append("Color types (").append(colorTypes.size()).append("):\n");
                for (ColorType ct : colorTypes) {
                    out.append("  ").append(ct.getName()).append(" = ").append(colorTypeText(ct)).append('\n');
                }
            }
            List<String> variables = new ArrayList<>();
            for (Variable v : doc.network().variables()) {
                variables.add(v.getName() + " in " + v.getColorType().getName());
            }
            if (!variables.isEmpty()) {
                out.append("Variables: ").append(String.join(", ", variables)).append('\n');
            }
        }

        if (!doc.queries().isEmpty()) {
            out.append("Queries (").append(doc.queries().size()).append("):\n");
            Table queries = new Table();
            for (TAPNQuery q : doc.queries()) {
                List<String> options = new ArrayList<>();
                if (!q.isActive()) options.add("inactive");
                if (q.getCategory() == TAPNQuery.QueryCategory.LTL || q.getCategory() == TAPNQuery.QueryCategory.HyperLTL) {
                    options.add(q.getCategory().toString());
                }
                String engine = engineName(q);
                if (engine != null) options.add(engine);
                int observations = q.getSmcSettings() == null || q.getSmcSettings().getObservations() == null ? 0
                    : q.getSmcSettings().getObservations().size();
                if (doc.lens().isStochastic() && observations > 0) options.add(observations + (observations == 1 ? " observation" : " observations"));
                List<String> fields = new ArrayList<>();
                fields.add(q.getQuery());
                if (!options.isEmpty()) fields.add("(" + String.join(", ", options) + ")");
                queries.add(ids.ofQuery(q), "\"" + q.getName() + "\"", fields);
            }
            queries.appendTo(out);
        }
        return out.toString();
    }

    /** A short engine name: "verifydtapn", "verifypn", "UPPAAL Broadcast Reduction"; null when unknown. */
    public static String engineName(TAPNQuery q) {
        EngineSupportOptions engine = EngineSupportOptions.fromReductionOption(q.getReductionOption());
        if (engine == null) return null;
        String name = engine.getNameString();
        Matcher m = Pattern.compile("\\(([a-z]+)\\)").matcher(name);
        if (m.find()) return m.group(1);
        return name.replace("UPPAAL: ", "UPPAAL ");
    }

    static String colorTypeText(ColorType ct) {
        if (ct instanceof ProductType product) {
            List<String> parts = new ArrayList<>();
            for (ColorType part : product.getConstituents()) parts.add(part.getName());
            return "<" + String.join(", ", parts) + ">";
        }
        List<Color> colors = ct.getColorList();
        if (colors.size() > 2 && ct.isIntegerRange() && ct.getUpperBound() - ct.getLowerBound() + 1 == colors.size()) {
            return "{" + ct.getLowerBound() + ".." + ct.getUpperBound() + "}";
        }
        List<String> names = new ArrayList<>();
        for (Color c : colors) names.add(c.getColorName());
        return "{" + joinCapped(names, MAX_LISTED_COLORS) + "}";
    }

    // ---------------------------------------------------------------- component

    private String component(TimedArcPetriNet c) {
        Map<Object, List<PlaceTransitionObject>> nodes = new IdentityHashMap<>();
        Map<Object, List<Arc>> drawnArcs = new IdentityHashMap<>();
        drawn(c, nodes, drawnArcs);
        StringBuilder out = new StringBuilder();
        out.append("Component ").append(ids.of(c)).append(' ').append(c.name());
        if (!c.isActive()) out.append(" (inactive)");
        out.append('\n');

        out.append("Places (").append(c.places().size()).append("):\n");
        Table places = new Table();
        for (TimedPlace p : c.places()) {
            List<String> fields = placeFields(p);
            if (p.isShared()) fields.add(0, "shared");
            fields.addAll(nodeLayout(nodes.get(p)));
            places.add(ids.of(p), p.name(), fields);
        }
        places.appendTo(out);

        out.append("Transitions (").append(c.transitions().size()).append("):\n");
        Table transitions = new Table();
        for (TimedTransition t : c.transitions()) {
            List<String> fields = transitionFields(t.isUrgent(), t.isUncontrollable(), t.getGuard() == null ? null : t.getGuard().toString(),
                t.hasCustomDistribution() ? t.getDistribution().summary() : null, t.getWeight(), t.getFiringMode().toString());
            if (t.isShared()) fields.add(0, "shared " + ids.of(t.sharedTransition()));
            fields.addAll(nodeLayout(nodes.get(t)));
            transitions.add(ids.of(t), t.name(), fields);
        }
        transitions.appendTo(out);

        out.append("Arcs (").append(arcCount(c)).append("):\n");
        Table arcs = new Table();
        for (TimedInputArc a : c.inputArcs()) {
            List<String> fields = new ArrayList<>();
            fields.add(a.source().name() + " -> " + a.destination().name());
            fields.addAll(arcInscription(a.interval(), a.getColorTimeIntervals(), a.getWeight(), expression(a.getArcExpression())));
            fields.addAll(arcLayout(drawnArcs.get(a)));
            arcs.add(ids.of(a), "input", fields);
        }
        for (TimedOutputArc a : c.outputArcs()) {
            List<String> fields = new ArrayList<>();
            fields.add(a.source().name() + " -> " + a.destination().name());
            fields.addAll(arcInscription(null, null, a.getWeight(), expression(a.getExpression())));
            fields.addAll(arcLayout(drawnArcs.get(a)));
            arcs.add(ids.of(a), "output", fields);
        }
        for (TimedInhibitorArc a : c.inhibitorArcs()) {
            List<String> fields = new ArrayList<>();
            fields.add(a.source().name() + " -> " + a.destination().name());
            fields.addAll(arcInscription(null, null, a.getWeight(), expression(a.getArcExpression())));
            fields.addAll(arcLayout(drawnArcs.get(a)));
            arcs.add(ids.of(a), "inhibitor", fields);
        }
        for (TransportArc a : c.transportArcs()) {
            List<String> fields = new ArrayList<>();
            fields.add(a.source().name() + " -> " + a.transition().name() + " -> " + a.destination().name());
            String in = expression(a.getInputExpression());
            String outExpr = expression(a.getOutputExpression());
            String expr = in == null && outExpr == null ? null : (in == null ? "?" : in) + " -> " + (outExpr == null ? "?" : outExpr);
            fields.addAll(arcInscription(a.interval(), a.getColorTimeIntervals(), a.getWeight(), expr));
            fields.addAll(arcLayout(drawnArcs.get(a)));
            arcs.add(ids.of(a), "transport", fields);
        }
        arcs.appendTo(out);

        List<AnnotationNote> notes = notes(c);
        if (!notes.isEmpty()) {
            out.append("Notes (").append(notes.size()).append("):\n");
            for (AnnotationNote n : notes) {
                out.append("  ").append(ids.of(n)).append(" \"").append(noteText(n.getText())).append("\" ").append(noteBox(n))
                    .append(n.isFilled() ? "" : ", transparent").append("\n");
            }
        }
        return out.toString();
    }

    private String layout(TimedArcPetriNet c) {
        Map<Object, List<PlaceTransitionObject>> nodes = new IdentityHashMap<>();
        Map<Object, List<Arc>> drawnArcs = new IdentityHashMap<>();
        drawn(c, nodes, drawnArcs);
        StringBuilder out = new StringBuilder();
        out.append("Layout of component ").append(ids.of(c)).append(' ').append(c.name())
            .append(" (an element at (x, y) has its centre at (x + 15, y + 15); bends are points the arc passes through)\n");
        out.append("Places (").append(c.places().size()).append("):\n");
        Table places = new Table();
        for (TimedPlace p : c.places()) places.add(ids.of(p), p.name(), nodePosition(nodes.get(p)));
        places.appendTo(out);
        out.append("Transitions (").append(c.transitions().size()).append("):\n");
        Table transitions = new Table();
        for (TimedTransition t : c.transitions()) transitions.add(ids.of(t), t.name(), nodePosition(nodes.get(t)));
        transitions.appendTo(out);
        out.append("Arcs (").append(arcCount(c)).append("):\n");
        Table arcs = new Table();
        List<Object> all = new ArrayList<>();
        c.inputArcs().forEach(all::add);
        c.outputArcs().forEach(all::add);
        c.inhibitorArcs().forEach(all::add);
        c.transportArcs().forEach(all::add);
        for (Object a : all) {
            String ends = a instanceof TransportArc t ? t.source().name() + " -> " + t.transition().name() + " -> " + t.destination().name()
                : a instanceof TimedInputArc i ? i.source().name() + " -> " + i.destination().name()
                : ((TimedOutputArc) a).source().name() + " -> " + ((TimedOutputArc) a).destination().name();
            List<String> fields = new ArrayList<>(arcLayout(drawnArcs.get(a)));
            List<Arc> drawn = drawnArcs.get(a) == null ? List.of() : drawnArcs.get(a);
            for (Arc d : drawn) {
                if (d.getNameOffsetX() != 0 || d.getNameOffsetY() != 0) {
                    fields.add("label " + half(d) + "(" + d.getNameOffsetX() + ", " + d.getNameOffsetY() + ")");
                }
            }
            arcs.add(ids.of(a), ends, fields);
        }
        arcs.appendTo(out);
        List<AnnotationNote> notes = notes(c);
        if (!notes.isEmpty()) {
            out.append("Notes (").append(notes.size()).append("):\n");
            for (AnnotationNote n : notes) {
                out.append("  ").append(ids.of(n)).append(" \"").append(noteText(n.getText())).append("\" ").append(noteBox(n))
                    .append(n.isFilled() ? "" : ", transparent").append("\n");
            }
        }
        return out.toString();
    }

    /** "(135, 30)", then a turned angle, a hidden name and a name label offset that is not the default. */
    private static List<String> nodePosition(List<PlaceTransitionObject> drawn) {
        List<String> fields = new ArrayList<>();
        if (drawn == null || drawn.size() != 1) return fields;
        PlaceTransitionObject o = drawn.get(0);
        fields.add("(" + o.getOriginalX() + ", " + o.getOriginalY() + ")");
        fields.addAll(nodeLayout(drawn));
        if (o.getNameOffsetX() != pipe.gui.Constants.DEFAULT_OFFSET_X || o.getNameOffsetY() != pipe.gui.Constants.DEFAULT_OFFSET_Y) {
            fields.add("label (" + o.getNameOffsetX() + ", " + o.getNameOffsetY() + ")");
        }
        return fields;
    }

    /** The drawn places, transitions and arcs of component {@code c} by their model element. */
    private void drawn(TimedArcPetriNet c, Map<Object, List<PlaceTransitionObject>> nodes, Map<Object, List<Arc>> arcs) {
        for (Template t : doc.templates()) {
            if (t.model() != c || t.guiModel() == null) continue;
            DataLayer layer = t.guiModel();
            for (Place p : layer.getPlaces()) {
                if (p instanceof TimedPlaceComponent tp) nodes.computeIfAbsent(tp.underlyingPlace(), k -> new ArrayList<>()).add(tp);
            }
            for (Transition tr : layer.getTransitions()) {
                if (tr instanceof TimedTransitionComponent tt) nodes.computeIfAbsent(tt.underlyingTransition(), k -> new ArrayList<>()).add(tt);
            }
            for (Arc a : layer.getArcs()) {
                Object model = modelOf(a);
                if (model != null) arcs.computeIfAbsent(model, k -> new ArrayList<>()).add(a);
            }
        }
    }

    /** The model arc a drawn arc shows (the transport arc for either of its two drawn arcs), or null. */
    public static Object modelOf(Arc a) {
        return a instanceof TimedTransportArcComponent tr ? tr.underlyingTransportArc()
            : a instanceof TimedInhibitorArcComponent i ? i.underlyingTimedInhibitorArc()
            : a instanceof TimedInputArcComponent i ? i.underlyingTimedInputArc()
            : a instanceof TimedOutputArcComponent o ? o.underlyingArc() : null;
    }

    /** "in " or "out " for one of the two drawn arcs of a transport arc, else "". */
    public static String half(Arc a) {
        return a instanceof TimedTransportArcComponent ? (a.getSource() instanceof Place ? "in " : "out ") : "";
    }

    /** "angle 90" and "name hidden", each only when not the default. */
    private static List<String> nodeLayout(List<PlaceTransitionObject> drawn) {
        List<String> fields = new ArrayList<>();
        if (drawn == null || drawn.size() != 1) return fields;
        PlaceTransitionObject o = drawn.get(0);
        if (o instanceof Transition t && Math.floorMod(t.getAngle(), 360) != 0) fields.add("angle " + Math.floorMod(t.getAngle(), 360));
        if (!o.getAttributesVisible()) fields.add("name hidden");
        return fields;
    }

    /** "bends (225, 105), curved (300, 60)" for a bent arc; for a transport arc "bends in ..." and "bends out ...". */
    private static List<String> arcLayout(List<Arc> drawn) {
        List<String> fields = new ArrayList<>();
        if (drawn == null) return fields;
        for (Arc a : drawn) {
            String bends = bends(a);
            if (bends == null) continue;
            String half = half(a);
            if (half.equals("in ")) fields.add(0, "bends in " + bends);
            else fields.add("bends " + half + bends);
        }
        return fields;
    }

    /**
     * The points of an arc between its two ends, in unzoomed canvas coordinates as saved, and "curved end" when its last
     * segment is curved (the end point's type, which TAPAAL draws): "(225, 105), curved (300, 60), curved end"; null for a
     * straight arc.
     */
    public static String bends(Arc arc) {
        ArcPath path = arc.getArcPath();
        List<String> points = new ArrayList<>();
        for (int i = 1; i < path.getEndIndex(); i++) {
            ArcPathPoint p = path.getArcPathPoint(i);
            points.add((p.getPointType() == ArcPathPoint.CURVED ? "curved " : "") + "(" + p.getOriginalX() + ", " + p.getOriginalY() + ")");
        }
        if (curvedEnd(arc)) points.add("curved end");
        return points.isEmpty() ? null : String.join(", ", points);
    }

    /** Whether the arc's last segment is curved: the type of its end point. */
    public static boolean curvedEnd(Arc arc) {
        ArcPath path = arc.getArcPath();
        return path.getEndIndex() > 0 && path.getPointType(path.getEndIndex()) == ArcPathPoint.CURVED;
    }

    /**
     * Where a note is and how big, so an agent can lay notes out without guessing: "at (x, y), WxH, box to (x2, y2)".
     * WxH is the text area (the width and height fields); TAPAAL draws the box around it RESERVED_BORDER / 2 inside
     * (x, y) and RESERVED_BORDER bigger ({@code Note.updateBounds}), so the box ends at (x2, y2).
     */
    public static String noteBox(AnnotationNote n) {
        return "at (" + n.getOriginalX() + ", " + n.getOriginalY() + "), " + n.getNoteWidth() + "x" + n.getNoteHeight()
            + ", box to (" + (n.getOriginalX() + n.getNoteWidth() + NOTE_FRAME) + ", " + (n.getOriginalY() + n.getNoteHeight() + NOTE_FRAME) + ")";
    }

    /** How far a note's drawn box reaches past (x, y) beyond its text area's width and height. */
    public static final int NOTE_FRAME = pipe.gui.Constants.RESERVED_BORDER / 2 + pipe.gui.Constants.RESERVED_BORDER;

    /** The annotation notes drawn in component {@code c}. */
    private List<AnnotationNote> notes(TimedArcPetriNet c) {
        for (Template t : doc.templates()) {
            if (t.model() == c && t.guiModel() != null) return List.of(t.guiModel().getLabels());
        }
        return List.of();
    }

    /** A note's text on one line (runs of white space become one space), cut at {@link #MAX_NOTE_TEXT} characters with "…". */
    public static String noteText(String text) {
        String line = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        return line.length() <= MAX_NOTE_TEXT ? line : line.substring(0, MAX_NOTE_TEXT - 1).stripTrailing() + "…";
    }

    private static int arcCount(TimedArcPetriNet c) {
        int count = 0;
        for (Object ignored : c.inputArcs()) count++;
        for (Object ignored : c.outputArcs()) count++;
        for (Object ignored : c.inhibitorArcs()) count++;
        for (Object ignored : c.transportArcs()) count++;
        return count;
    }

    private List<String> placeFields(TimedPlace p) {
        List<String> fields = new ArrayList<>();
        boolean colored = doc.lens().isColored() && !isDot(p.getColorType());
        if (colored) fields.add("type " + p.getColorType().getName());
        String marking = marking(p, colored);
        if (marking != null) fields.add("tokens " + marking);
        if (doc.lens().isTimed()) {
            List<String> invariants = new ArrayList<>();
            if (!isUnbounded(p.invariant())) invariants.add(p.invariant().toString(true));
            if (p.getCtiList() != null) {
                for (ColoredTimeInvariant cti : p.getCtiList()) {
                    // a color's own invariant shows unless it is the same as the place's (< inf for a color overrides <= 5)
                    TimeInvariant plain = p.invariant() == null ? TimeInvariant.LESS_THAN_INFINITY : p.invariant();
                    if (cti == null || Color.STAR_COLOR.equals(cti.getColor()) && isUnbounded(cti)) continue; // as TAPAAL loads "< inf"
                    if (!cti.getInvariantString(true).equals(plain.toString(true))) {
                        invariants.add(cti.getInvariantString(true) + " for " + cti.getColor());
                    }
                }
            }
            if (!invariants.isEmpty()) fields.add("inv " + String.join(", ", invariants));
        }
        return fields;
    }

    /** "3", "4 (3 age 0, 1 age 2.5)", "2'red + 1'blue", "1'red@0 + 1'red@1.5"; null when empty. */
    private String marking(TimedPlace p, boolean colored) {
        List<TimedToken> tokens = p.tokens();
        if (tokens.isEmpty()) return null;
        boolean showAges = doc.lens().isTimed() && tokens.stream().anyMatch(t -> t.age().signum() != 0);
        if (colored) {
            Map<String, Integer> groups = new LinkedHashMap<>();
            for (TimedToken t : tokens) {
                String key = t.color() + (showAges ? "@" + age(t.age()) : "");
                groups.merge(key, 1, Integer::sum);
            }
            List<String> parts = new ArrayList<>();
            groups.forEach((key, count) -> parts.add(count + "'" + key));
            return String.join(" + ", parts);
        }
        if (!showAges) return Integer.toString(tokens.size());
        Map<BigDecimal, Integer> byAge = new TreeMap<>();
        for (TimedToken t : tokens) byAge.merge(t.age().stripTrailingZeros(), 1, Integer::sum);
        List<String> parts = new ArrayList<>();
        byAge.forEach((age, count) -> parts.add(count + " age " + age(age)));
        return tokens.size() + " (" + String.join(", ", parts) + ")";
    }

    private static String age(BigDecimal age) {
        return age.signum() == 0 ? "0" : age.stripTrailingZeros().toPlainString();
    }

    private List<String> transitionFields(boolean urgent, boolean uncontrollable, String guard, String distribution, Probability weight, String firingMode) {
        List<String> fields = new ArrayList<>();
        TAPNLens lens = doc.lens();
        if (urgent) fields.add("urgent");
        if (lens.isGame() && uncontrollable) fields.add("uncontrollable");
        if (lens.isColored() && guard != null && !guard.isBlank()) fields.add("guard " + guard);
        if (lens.isStochastic()) {
            if (distribution != null) fields.add("distribution " + distribution);
            if (weight != null && !(weight instanceof DoubleProbability && weight.value() == 1.0)) {
                fields.add("weight " + weight.nameForSaving(true));
            }
            if (firingMode != null && !firingMode.equals(new RandomFiringMode().toString())) {
                fields.add("firing " + firingMode.toLowerCase(java.util.Locale.ROOT));
            }
        }
        return fields;
    }

    private List<String> arcInscription(TimeInterval interval, List<ColoredTimeInterval> colorIntervals, Weight weight, String expression) {
        List<String> fields = new ArrayList<>();
        if (doc.lens().isTimed()) {
            if (interval != null && !isUnbounded(interval)) fields.add(interval.toString(true));
            if (colorIntervals != null) {
                for (ColoredTimeInterval cti : colorIntervals) {
                    if (cti == null || Color.STAR_COLOR.equals(cti.getColor()) && isUnbounded(cti)) continue;
                    if (!cti.getInterval(true).equals(interval == null ? TimeInterval.ZERO_INF.toString(true) : interval.toString(true))) {
                        fields.add(cti.getInterval(true) + " for " + cti.getColor());
                    }
                }
            }
        }
        if (weight != null && !(weight instanceof IntWeight && weight.value() == 1)) {
            fields.add("weight " + weight.nameForSaving(true));
        }
        if (expression != null) fields.add("expr " + expression);
        return fields;
    }

    private String expression(ArcExpression e) {
        if (!doc.lens().isColored() || e == null) return null;
        String text = e.toString();
        return text.isBlank() ? null : text;
    }

    private static boolean isUnbounded(TimeInvariant inv) {
        return inv == null || (inv.upperBound() instanceof Bound.InfBound && !inv.isUpperNonstrict());
    }

    private static boolean isUnbounded(TimeInterval interval) {
        return "[0,inf)".equals(interval.toString(false));
    }

    static boolean isDot(ColorType ct) {
        return ct == null || ColorType.COLORTYPE_DOT.getName().equals(ct.getName());
    }

    /** "D1 = 3 values: 1.5, 2, 3.25 (random start)", the values capped. */
    public static String customDistributionText(SMCUserDefinedDistribution d) {
        List<String> values = new ArrayList<>();
        // TAPAAL's dialog and loader accept Infinity and NaN, which BigDecimal cannot hold
        for (Double v : d.getValues()) values.add(Double.isFinite(v) ? BigDecimal.valueOf(v).stripTrailingZeros().toPlainString() : Double.toString(v));
        return d.getName() + " = " + plural(values.size(), "value") + (values.isEmpty() ? "" : ": " + joinCapped(values, MAX_LISTED_VALUES))
            + (d.isRandomStart() ? " (random start)" : "");
    }

    static String plural(int n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }

    /** Joins with ", ", listing at most {@code max} items and then "… and N more". */
    public static String joinCapped(List<String> items, int max) {
        if (items.size() <= max) return String.join(", ", items);
        return String.join(", ", items.subList(0, max)) + " … and " + (items.size() - max) + " more";
    }

    /** Rows of "uid name field  field", with the uid and name columns padded to line up. */
    private static final class Table {
        private final List<String[]> rows = new ArrayList<>();

        void add(String uid, String name, List<String> fields) {
            rows.add(new String[]{uid, name, String.join("  ", fields)});
        }

        void appendTo(StringBuilder out) {
            int uidWidth = 0;
            int nameWidth = 0;
            for (String[] row : rows) {
                uidWidth = Math.max(uidWidth, row[0].length());
                nameWidth = Math.max(nameWidth, Math.min(row[1].length(), MAX_NAME_PAD));
            }
            for (String[] row : rows) {
                StringBuilder line = new StringBuilder("  ");
                line.append(pad(row[0], uidWidth)).append(' ');
                if (row[2].isEmpty()) {
                    line.append(row[1]);
                } else {
                    line.append(pad(row[1], nameWidth)).append("  ").append(row[2]);
                }
                out.append(line.toString().stripTrailing()).append('\n');
            }
        }

        private static String pad(String s, int width) {
            return s.length() >= width ? s : s + " ".repeat(width - s.length());
        }
    }
}
