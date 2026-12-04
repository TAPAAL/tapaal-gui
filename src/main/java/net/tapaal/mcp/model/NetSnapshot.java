package net.tapaal.mcp.model;

import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.ColoredTimeInterval;
import dk.aau.cs.model.CPN.ColoredTimeInvariant;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.RealConstant;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.model.tapn.Weight;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.graphicElements.Transition;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * A compact, uid-keyed description of a document at one moment: every element (and annotation note) as its kind,
 * name, component and normalized fields, node and note positions, queries, constants, color types and variables. {@link #changesSince} lists what
 * differs between two snapshots of the same document, as lines for the agent. Take it on the EDT.
 */
public final class NetSnapshot {
    /** At most this many change lines are listed; the rest are counted. */
    public static final int MAX_LINES = 20;

    /** One element: e.g. kind "place", fields name, tokens, inv; arcs also have their end uids. */
    private record Entry(String kind, String uid, String componentUid, String label, List<String> ends, Map<String, String> fields) {
        String name() {
            return fields.get("name");
        }
    }

    private final Map<String, Entry> elements = new LinkedHashMap<>();
    /** "uid@componentUid" → "x,y" of every drawn place and transition. */
    private final Map<String, String> positions = new LinkedHashMap<>();
    /**
     * "uid@componentUid" (an arc of a transport arc: "uid@componentUid in" or "out") → how it is drawn beyond its position:
     * a place's or transition's angle, shown name and name label offset; an arc's bend points and label offset.
     */
    private final Map<String, String> layouts = new LinkedHashMap<>();
    private final Map<String, Entry> queries = new LinkedHashMap<>();
    /** Constants, color types and variables: e.g. "constant k" → "5". */
    private final Map<String, String> declarations = new LinkedHashMap<>();
    private final boolean simulation;

    private NetSnapshot(boolean simulation) {
        this.simulation = simulation;
    }

    public static NetSnapshot of(NetDocument doc, IdSource ids) {
        NetSnapshot s = new NetSnapshot(doc.inSimulation());
        for (SharedPlace p : doc.network().sharedPlaces()) s.add(place(p, null, ids, doc));
        for (SharedTransition t : doc.network().sharedTransitions()) {
            Map<String, String> f = fields(t.name());
            f.put("urgent", yesNo(t.isUrgent()));
            f.put("uncontrollable", yesNo(t.isUncontrollable()));
            List<String> users = new ArrayList<>();
            for (TimedTransition used : t.transitions()) users.add(used.model().name());
            f.put("used in", users.isEmpty() ? "no component" : String.join(", ", users));
            s.add(new Entry("shared transition", ids.of(t), null, t.name(), List.of(), f));
        }
        for (TimedArcPetriNet c : doc.components()) {
            String cid = ids.of(c);
            Map<String, String> cf = fields(c.name());
            cf.put("active", yesNo(c.isActive()));
            s.add(new Entry("component", cid, null, c.name(), List.of(), cf));
            for (TimedPlace p : c.places()) {
                if (!p.isShared()) s.add(place(p, cid, ids, doc));
            }
            for (TimedTransition t : c.transitions()) {
                Map<String, String> f = fields(t.name());
                f.put("urgent", yesNo(t.isUrgent()));
                f.put("uncontrollable", yesNo(t.isUncontrollable()));
                put(f, "guard", t.getGuard() == null ? null : t.getGuard().toString());
                put(f, "shared", t.isShared() ? ids.of(t.sharedTransition()) + " " + t.sharedTransition().name() : null);
                if (doc.lens().isStochastic()) { // TAPAAL keeps these on every transition, but only stochastic nets use them
                    put(f, "distribution", t.hasCustomDistribution() ? t.getDistribution().summary() : null);
                    put(f, "weight", t.getWeight() == null ? null : t.getWeight().nameForSaving(true));
                    put(f, "firing", t.getFiringMode() == null ? null : t.getFiringMode().toString());
                }
                s.add(new Entry("transition", ids.of(t), cid, t.name(), List.of(), f));
            }
            for (TimedInputArc a : c.inputArcs()) {
                s.add(arc("input arc", ids.of(a), cid, ids, a.source(), a.destination(), null,
                    inscription(a.interval(), a.getColorTimeIntervals(), a.getWeight(), text(a.getArcExpression()))));
            }
            for (TimedOutputArc a : c.outputArcs()) {
                s.add(arc("output arc", ids.of(a), cid, ids, a.source(), a.destination(), null,
                    inscription(null, null, a.getWeight(), text(a.getExpression()))));
            }
            for (TimedInhibitorArc a : c.inhibitorArcs()) {
                s.add(arc("inhibitor arc", ids.of(a), cid, ids, a.source(), a.destination(), null,
                    inscription(null, null, a.getWeight(), text(a.getArcExpression()))));
            }
            for (TransportArc a : c.transportArcs()) {
                String in = text(a.getInputExpression());
                String out = text(a.getOutputExpression());
                s.add(arc("transport arc", ids.of(a), cid, ids, a.source(), a.destination(), a.transition(),
                    inscription(a.interval(), a.getColorTimeIntervals(), a.getWeight(), in == null && out == null ? null : in + " -> " + out)));
            }
        }
        for (Template template : doc.templates()) {
            if (template.guiModel() == null) continue;
            String cid = ids.of(template.model());
            for (PetriNetObject o : template.guiModel().getPetriNetObjects()) {
                Object element = o instanceof TimedPlaceComponent p ? p.underlyingPlace()
                    : o instanceof TimedTransitionComponent t ? t.underlyingTransition() : null;
                if (element != null) s.positions.put(ids.of(element) + "@" + cid, o.getOriginalX() + "," + o.getOriginalY());
                if (element != null && o instanceof PlaceTransitionObject pto) {
                    s.layouts.put(ids.of(element) + "@" + cid, (pto instanceof Transition t ? "angle " + Math.floorMod(t.getAngle(), 360) + " " : "")
                        + (pto.getAttributesVisible() ? "" : "name hidden ") + "label " + pto.getNameOffsetX() + "," + pto.getNameOffsetY());
                }
            }
            for (Arc a : template.guiModel().getArcs()) {
                Object model = NetSummary.modelOf(a);
                if (model == null) continue;
                String half = NetSummary.half(a).strip();
                s.layouts.put(ids.of(model) + "@" + cid + (half.isEmpty() ? "" : " " + half),
                    "bends " + NetSummary.bends(a) + " label " + a.getNameOffsetX() + "," + a.getNameOffsetY());
            }
            for (AnnotationNote n : template.guiModel().getLabels()) {
                String uid = ids.of(n);
                Map<String, String> f = new LinkedHashMap<>();
                f.put("text", "\"" + NetSummary.noteText(n.getText()) + "\"");
                f.put("size", n.getNoteWidth() + "x" + n.getNoteHeight());
                f.put("border", yesNo(n.isShowingBorder()));
                f.put("background", n.isFilled() ? "solid" : "transparent");
                s.add(new Entry("note", uid, cid, "\"" + NetSummary.noteText(n.getText()) + "\"", List.of(), f));
                s.positions.put(uid + "@" + cid, n.getOriginalX() + "," + n.getOriginalY());
            }
        }
        for (TAPNQuery q : doc.queries()) {
            Map<String, String> f = fields(q.getName());
            f.put("", q.getQuery());
            f.put("active", yesNo(q.isActive()));
            String uid = ids.ofQuery(q);
            s.queries.put(uid, new Entry("query", uid, null, "\"" + q.getName() + "\"", List.of(), f));
        }
        for (Constant k : doc.network().constants()) s.declarations.put("constant " + k.name(), value(k.toString(), k.name()));
        for (RealConstant k : doc.network().realConstants()) s.declarations.put("constant " + k.name(), value(k.toString(), k.name()));
        for (ColorType ct : doc.network().colorTypes()) {
            if (!NetSummary.isDot(ct)) s.declarations.put("color type " + ct.getName(), NetSummary.colorTypeText(ct));
        }
        for (Variable v : doc.network().variables()) s.declarations.put("variable " + v.getName(), "in " + v.getColorType().getName());
        return s;
    }

    private void add(Entry e) {
        elements.putIfAbsent(e.uid(), e);
    }

    private static Entry place(TimedPlace p, String cid, IdSource ids, NetDocument doc) {
        Map<String, String> f = fields(p.name());
        if (!NetSummary.isDot(p.getColorType())) f.put("type", p.getColorType().getName());
        f.put("tokens", marking(p));
        List<String> inv = new ArrayList<>();
        if (p.invariant() != null) inv.add(p.invariant().toString(true));
        if (p.getCtiList() != null) {
            for (ColoredTimeInvariant cti : p.getCtiList()) inv.add(cti.getInvariantString(true) + " for " + cti.getColor());
        }
        f.put("inv", String.join(", ", inv));
        if (p instanceof SharedPlace) {
            List<String> users = new ArrayList<>();
            for (TimedArcPetriNet c : doc.components()) {
                if (c.places().contains(p)) users.add(c.name());
            }
            f.put("used in", users.isEmpty() ? "no component" : String.join(", ", users));
            return new Entry("shared place", ids.of(p), null, p.name(), List.of(), f);
        }
        return new Entry("place", ids.of(p), cid, p.name(), List.of(), f);
    }

    private static Entry arc(String kind, String uid, String cid, IdSource ids, Object source, Object target, TimedTransition via,
                             Map<String, String> inscription) {
        List<String> ends = via == null ? List.of(ids.of(source), ids.of(target)) : List.of(ids.of(source), ids.of(via), ids.of(target));
        String label = via == null ? "(" + nameOf(source) + " -> " + nameOf(target) + ")"
            : "(" + nameOf(source) + " -> " + via.name() + " -> " + nameOf(target) + ")";
        Map<String, String> f = new LinkedHashMap<>();
        f.put("ends", String.join(" -> ", ends));
        f.putAll(inscription);
        return new Entry(kind, uid, cid, label, ends, f);
    }

    private static String nameOf(Object node) {
        if (node instanceof TimedPlace p) return p.name();
        if (node instanceof TimedTransition t) return t.name();
        return String.valueOf(node);
    }

    private static Map<String, String> inscription(TimeInterval interval, List<ColoredTimeInterval> colorIntervals, Weight weight, String expression) {
        Map<String, String> f = new LinkedHashMap<>();
        if (interval != null) f.put("interval", interval.toString(true));
        if (colorIntervals != null && !colorIntervals.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (ColoredTimeInterval cti : colorIntervals) {
                if (cti != null) parts.add(cti.getInterval(true) + " for " + cti.getColor());
            }
            f.put("color intervals", String.join(", ", parts));
        }
        put(f, "weight", weight == null ? null : weight.nameForSaving(true));
        put(f, "expr", expression);
        return f;
    }

    /** "3", "2 (1 age 0, 1 age 2.5)", "1'red@0 + 2'blue@0"; ages and colors sorted so equal markings compare equal. */
    private static String marking(TimedPlace p) {
        Map<String, Integer> groups = new TreeMap<>();
        boolean colored = !NetSummary.isDot(p.getColorType());
        boolean aged = false;
        for (TimedToken t : p.tokens()) {
            BigDecimal age = t.age().signum() == 0 ? BigDecimal.ZERO : t.age().stripTrailingZeros();
            aged |= age.signum() != 0;
            groups.merge((colored ? t.color() + "@" : "") + age.toPlainString(), 1, Integer::sum);
        }
        int count = p.tokens().size();
        if (!colored && !aged) return Integer.toString(count);
        List<String> parts = new ArrayList<>();
        groups.forEach((key, n) -> parts.add(colored ? n + "'" + key : n + " age " + key));
        return colored ? String.join(" + ", parts) : count + " (" + String.join(", ", parts) + ")";
    }

    private static Map<String, String> fields(String name) {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("name", name);
        return f;
    }

    private static void put(Map<String, String> f, String key, String value) {
        if (value != null && !value.isBlank()) f.put(key, value);
    }

    private static String yesNo(boolean b) {
        return b ? "yes" : "no";
    }

    private static String text(Object expression) {
        if (expression == null) return null;
        String text = expression.toString();
        return text.isBlank() ? null : text;
    }

    private static String value(String constant, String name) {
        String prefix = name + " = ";
        return constant.startsWith(prefix) ? constant.substring(prefix.length()) : constant;
    }

    // ---------------------------------------------------------------- diff

    /**
     * What changed from {@code before} to this snapshot, one line per change ("added place p40 Buf in Sender",
     * "changed place p3 Ready: tokens 1 → 2", "moved 3 elements", ...), at most {@link #MAX_LINES} lines plus a count
     * of the rest. Empty when nothing changed.
     */
    public List<String> changesSince(NetSnapshot before) {
        return cap(allChangesSince(before));
    }

    /** Like {@link #changesSince}, without the limit on the number of lines. */
    public List<String> allChangesSince(NetSnapshot before) {
        List<String> lines = new ArrayList<>();
        if (before.simulation != simulation) {
            lines.add(simulation ? "switched to simulation mode (markings are now the simulation state)" : "switched back to editor mode");
        }
        addOrDelete(lines, "added", elements, before.elements, this);
        addOrDelete(lines, "deleted", before.elements, elements, before);
        for (Entry now : elements.values()) {
            Entry old = before.elements.get(now.uid());
            if (old != null && !old.kind().equals(now.kind())) {
                lines.add("changed " + old.kind() + " " + now.uid() + " " + now.label() + " into a " + now.kind());
            } else if (old != null && !old.fields().equals(now.fields())) {
                lines.add("changed " + now.kind() + " " + now.uid() + " " + now.label() + ": " + fieldChanges(old.fields(), now.fields()));
            }
        }
        int moved = 0;
        for (Map.Entry<String, String> position : positions.entrySet()) {
            String old = before.positions.get(position.getKey());
            if (old != null && !old.equals(position.getValue())) moved++;
        }
        if (moved > 0) lines.add("moved " + moved + (moved == 1 ? " element" : " elements"));
        int redrawn = 0;
        for (Map.Entry<String, String> layout : layouts.entrySet()) {
            String old = before.layouts.get(layout.getKey());
            if (old != null && !old.equals(layout.getValue())) redrawn++;
        }
        if (redrawn > 0) {
            lines.add("changed how " + redrawn + (redrawn == 1 ? " element is" : " elements are") + " drawn (arc bends, angles, shown names or labels)");
        }

        for (Entry q : queries.values()) {
            Entry old = before.queries.get(q.uid());
            if (old == null) {
                lines.add("added query " + q.uid() + " " + q.label() + ": " + q.fields().get(""));
            } else if (!old.fields().equals(q.fields())) {
                lines.add("changed query " + q.uid() + " " + q.label() + ": " + fieldChanges(old.fields(), q.fields()));
            }
        }
        for (Entry q : before.queries.values()) {
            if (!queries.containsKey(q.uid())) lines.add("deleted query " + q.uid() + " " + q.label());
        }

        for (Map.Entry<String, String> d : declarations.entrySet()) {
            String old = before.declarations.get(d.getKey());
            if (old == null) {
                lines.add("added " + d.getKey() + (d.getKey().startsWith("variable ") ? " " : " = ") + d.getValue());
            } else if (!old.equals(d.getValue())) {
                lines.add("changed " + d.getKey() + ": " + old + " → " + d.getValue());
            }
        }
        for (String key : before.declarations.keySet()) {
            if (!declarations.containsKey(key)) lines.add("deleted " + key);
        }

        return lines;
    }

    /** At most {@link #MAX_LINES} of {@code lines}, plus "… and N more changes" for the rest. */
    public static List<String> cap(List<String> lines) {
        if (lines.size() <= MAX_LINES) return lines;
        List<String> capped = new ArrayList<>(lines.subList(0, MAX_LINES));
        capped.add("… and " + (lines.size() - MAX_LINES) + " more changes");
        return capped;
    }

    /**
     * Lines for the elements in {@code these} but not in {@code others}. An element inside a component that is itself
     * listed, or an arc at a listed place or transition, is only counted on that line: "deleted transition t7 Send (and 2 arcs)".
     */
    private static void addOrDelete(List<String> lines, String verb, Map<String, Entry> these, Map<String, Entry> others, NetSnapshot source) {
        Map<String, Entry> listed = new LinkedHashMap<>();
        for (Entry e : these.values()) {
            if (!others.containsKey(e.uid())) listed.put(e.uid(), e);
        }
        Map<String, String> owners = new LinkedHashMap<>();
        for (Entry e : listed.values()) {
            if (e.componentUid() != null && listed.containsKey(e.componentUid())) {
                owners.put(e.uid(), e.componentUid());
            } else {
                for (String end : e.ends()) {
                    if (listed.containsKey(end)) {
                        owners.put(e.uid(), end);
                        break;
                    }
                }
            }
        }
        Map<String, Integer> counted = new LinkedHashMap<>();
        owners.values().forEach(owner -> counted.merge(owner, 1, Integer::sum));
        for (Entry e : listed.values()) {
            if (owners.containsKey(e.uid())) continue;
            StringBuilder line = new StringBuilder(verb).append(' ').append(e.kind()).append(' ').append(e.uid()).append(' ').append(e.label());
            if (e.componentUid() != null) {
                Entry c = source.elements.get(e.componentUid());
                if (c != null) line.append(" in ").append(c.name());
            }
            Integer n = counted.get(e.uid());
            if (n != null) {
                String word = e.kind().equals("component") ? "element" : "arc";
                line.append(" (and ").append(n).append(' ').append(word).append(n == 1 ? "" : "s").append(')');
            }
            lines.add(line.toString());
        }
    }

    /** "tokens 1 → 2, inv < inf → <= 5"; a field that is missing on one side shows as "none". */
    private static String fieldChanges(Map<String, String> old, Map<String, String> now) {
        List<String> parts = new ArrayList<>();
        List<String> keys = new ArrayList<>(now.keySet());
        for (String key : old.keySet()) {
            if (!keys.contains(key)) keys.add(key);
        }
        for (String key : keys) {
            String a = old.get(key);
            String b = now.get(key);
            if (Objects.equals(a, b)) continue;
            parts.add((key.isEmpty() ? "" : key + " ") + (a == null ? "none" : a) + " → " + (b == null ? "none" : b));
        }
        return String.join(", ", parts);
    }
}
