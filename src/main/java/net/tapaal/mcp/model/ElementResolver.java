package net.tapaal.mcp.model;

import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedTransition;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.tools.ToolException;
import pipe.gui.petrinet.graphicElements.AnnotationNote;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Resolves what an agent wrote (a uid like p12, a name unique in the document, or Component.Name) to an element.
 * Annotation notes have no names; they are found by uid (n4) only.
 * Failures are {@link ToolException}s whose message lists the valid choices.
 */
public final class ElementResolver {
    /** Choices listed in an error message. */
    public static final int MAX_CHOICES = 30;
    private static final Pattern UID = Pattern.compile("^[ptsacqn][0-9]+$");

    public enum Kind {
        PLACE("place", "places"),
        TRANSITION("transition", "transitions"),
        ARC("arc", "arcs"),
        QUERY("query", "queries"),
        /** A place, transition, shared transition, arc, component or annotation note. */
        ELEMENT("element", "elements");

        final String singular;
        final String plural;

        Kind(String singular, String plural) {
            this.singular = singular;
            this.plural = plural;
        }
    }

    /**
     * @param element   the model object (TimedPlace incl. SharedPlace, TimedTransition, SharedTransition, an arc,
     *                  TimedArcPetriNet, or TAPNQuery), or an AnnotationNote (a drawn object)
     * @param component the component the element was found in; null for shared places/transitions, components and queries
     */
    public record Resolved(Object element, TimedArcPetriNet component, String uid) {
    }

    private final NetDocument doc;
    private final IdSource ids;
    private final Predicate<Object> addedInThisCall;

    public ElementResolver(NetDocument doc, IdSource ids) {
        this(doc, ids, element -> false);
    }

    /**
     * @param addedInThisCall whether an element was added earlier in the editing call being made; such elements are
     *                        listed as "`X` (added in this call)" among the valid choices, as the call may still fail
     */
    public ElementResolver(NetDocument doc, IdSource ids, Predicate<Object> addedInThisCall) {
        this.doc = doc;
        this.ids = ids;
        this.addedInThisCall = addedInThisCall;
    }

    public TimedArcPetriNet resolveComponent(String ref) throws ToolException {
        String r = ref == null ? "" : ref.strip();
        TimedArcPetriNet byId = null;
        TimedArcPetriNet byName = null;
        List<String> names = new ArrayList<>();
        for (TimedArcPetriNet c : doc.components()) {
            if (r.equals(ids.of(c))) byId = c;
            if (r.equals(c.name())) byName = c;
            names.add(label(c.name(), addedInThisCall.test(c)));
        }
        if (byId != null && byName != null && byId != byName) {
            throw new ToolException("`" + r + "` is ambiguous: id " + r + " is component `" + byId.name() + "`, and component "
                + ids.of(byName) + " is named `" + r + "`. Use the id.");
        }
        if (byId != null) return byId;
        if (byName != null) return byName;
        throw new ToolException("There is no component `" + r + "`. The components are " + listed(names) + ".");
    }

    public Resolved resolve(String ref, Kind kind) throws ToolException {
        String r = ref == null ? "" : ref.strip();
        if (r.isEmpty()) throw new ToolException("No " + kind.singular + " given.");

        if (UID.matcher(r).matches()) {
            Resolved byId = null;
            List<Resolved> byName = new ArrayList<>();
            for (Resolved candidate : candidates(kind)) {
                if (byId == null && r.equals(candidate.uid())) byId = candidate;
                if (r.equals(nameOf(candidate.element())) && byName.stream().noneMatch(m -> m.element() == candidate.element())) {
                    byName.add(candidate);
                }
            }
            if (byId != null) {
                Object element = byId.element();
                // The same element under its name, or a component transition sharing the shared transition, is no conflict.
                byName.removeIf(m -> m.element() == element
                    || m.element() instanceof TimedTransition t && t.isShared() && t.sharedTransition() == element);
                if (byName.isEmpty()) return byId;
                List<String> others = new ArrayList<>();
                for (Resolved m : byName) {
                    others.add(kindOf(m.element()) + " " + m.uid() + (m.component() != null ? " (in " + m.component().name() + ")" : ""));
                }
                throw new ToolException("`" + r + "` is ambiguous: id " + r + " is " + kindOf(element) + " `" + nameOf(element) + "`, and "
                    + joinOptions(others) + (others.size() == 1 ? " is" : " are") + " named `" + r + "`. Use the id, or Component.Name.");
            }
            if (byName.isEmpty()) {
                if (kind != Kind.ELEMENT && candidates(Kind.ELEMENT).stream().anyMatch(c -> r.equals(c.uid()))) {
                    throw new ToolException("`" + r + "` is not a " + kind.singular + ".");
                }
                throw new ToolException(missingUid(r, kind));
            }
            // Not an id here, but a name: resolve it as one below.
        }

        if (kind == Kind.ARC) {
            throw new ToolException("Arcs have no names; use the arc's id (like a7) as shown by getComponent.");
        }
        if (kind == Kind.QUERY) {
            for (TAPNQuery q : doc.queries()) {
                if (r.equals(q.getName())) return new Resolved(q, null, ids.ofQuery(q));
            }
            throw new ToolException("There is no query `" + r + "`. " + queryList());
        }

        int dot = r.indexOf('.');
        if (dot > 0) {
            TimedArcPetriNet component = resolveComponent(r.substring(0, dot));
            String name = r.substring(dot + 1);
            List<String> names = new ArrayList<>();
            for (Resolved candidate : candidates(kind)) {
                if (candidate.component() != component) continue;
                if (name.equals(nameOf(candidate.element()))) return candidate;
                if (nameOf(candidate.element()) != null) names.add(label(nameOf(candidate.element()), addedInThisCall.test(candidate.element())));
            }
            throw new ToolException("There is no " + kind.singular + " `" + name + "` in component `" + component.name() + "`. The "
                + kind.plural + " are " + listed(names) + ".");
        }

        List<Resolved> matches = new ArrayList<>();
        Map<String, Boolean> names = new LinkedHashMap<>();
        for (Resolved candidate : candidates(kind)) {
            String name = nameOf(candidate.element());
            // a name is marked only when every element with it is new
            if (name != null) names.merge(name, addedInThisCall.test(candidate.element()), Boolean::logicalAnd);
            if (r.equals(name) && matches.stream().noneMatch(m -> m.element() == candidate.element())) matches.add(candidate);
        }
        // A shared transition and the component transitions sharing it have the same name; the name means the shared one.
        if (matches.stream().anyMatch(m -> m.element() instanceof SharedTransition)) {
            matches.removeIf(m -> m.element() instanceof TimedTransition t && t.isShared());
        }
        if (matches.size() == 1) return matches.get(0);
        if (matches.isEmpty()) {
            List<String> labels = new ArrayList<>();
            names.forEach((name, added) -> labels.add(label(name, added)));
            throw new ToolException("There is no " + kind.singular + " `" + r + "`. The " + kind.plural + " are " + listed(labels) + ".");
        }
        List<String> options = new ArrayList<>();
        for (Resolved m : matches) {
            options.add(m.uid() + (m.component() != null ? " (in " + m.component().name() + ")" : ""));
        }
        throw new ToolException("`" + r + "` is ambiguous: " + joinOptions(options) + ". Use the id or Component.Name.");
    }

    /** Why no element has uid {@code r}: merged into a shared element, deleted, or never existed. */
    private String missingUid(String r, Kind kind) {
        String into = doc.network().mergedInto(r);
        if (into != null) {
            for (Resolved candidate : candidates(Kind.ELEMENT)) {
                if (into.equals(candidate.uid())) {
                    return "`" + r + "` was merged into shared " + kindOf(candidate.element()) + " " + into + " "
                        + nameOf(candidate.element()) + "; use " + into + ".";
                }
            }
            return "`" + r + "` was merged into " + into + ", which no longer exists.";
        }
        if (doc.network().wasUidSeen(r)) return "`" + r + "` was deleted; it is no longer in the net.";
        if (kind == Kind.QUERY) {
            return "There is no query with id `" + r + "`. " + queryList();
        }
        return "There is no " + kind.singular + " with id `" + r + "`.";
    }

    /** "The queries are q3 \"A\", q4 \"B\"." (capped like other lists), or "The net has no queries." */
    private String queryList() {
        List<String> queries = new ArrayList<>();
        for (TAPNQuery q : doc.queries()) queries.add(ids.ofQuery(q) + " \"" + q.getName() + "\"");
        return queries.isEmpty() ? "The net has no queries." : "The queries are " + listed(queries) + ".";
    }

    /** Every element of the kind, components in order, shared places/transitions with component null. */
    private List<Resolved> candidates(Kind kind) {
        List<Resolved> result = new ArrayList<>();
        boolean places = kind == Kind.PLACE || kind == Kind.ELEMENT;
        boolean transitions = kind == Kind.TRANSITION || kind == Kind.ELEMENT;
        boolean arcs = kind == Kind.ARC || kind == Kind.ELEMENT;
        if (kind == Kind.ELEMENT) {
            for (TimedArcPetriNet c : doc.components()) result.add(new Resolved(c, null, ids.of(c)));
        }
        if (places) {
            for (SharedPlace p : doc.network().sharedPlaces()) result.add(new Resolved(p, null, ids.of(p)));
        }
        if (transitions) {
            for (SharedTransition t : doc.network().sharedTransitions()) result.add(new Resolved(t, null, ids.of(t)));
        }
        for (TimedArcPetriNet c : doc.components()) {
            if (places) {
                // A shared place appears here again with its component, for Component.Name lookups.
                for (TimedPlace p : c.places()) result.add(new Resolved(p, c, ids.of(p)));
            }
            if (transitions) {
                for (TimedTransition t : c.transitions()) result.add(new Resolved(t, c, ids.of(t)));
            }
            if (arcs) {
                c.inputArcs().forEach(a -> result.add(new Resolved(a, c, ids.of(a))));
                c.outputArcs().forEach(a -> result.add(new Resolved(a, c, ids.of(a))));
                c.inhibitorArcs().forEach(a -> result.add(new Resolved(a, c, ids.of(a))));
                c.transportArcs().forEach(a -> result.add(new Resolved(a, c, ids.of(a))));
            }
        }
        if (kind == Kind.ELEMENT) {
            for (Template t : doc.templates()) {
                if (t.guiModel() == null) continue;
                for (AnnotationNote n : t.guiModel().getLabels()) result.add(new Resolved(n, t.model(), ids.of(n)));
            }
        }
        if (kind == Kind.QUERY) {
            for (TAPNQuery q : doc.queries()) result.add(new Resolved(q, null, ids.ofQuery(q)));
        }
        return result;
    }

    private static String nameOf(Object element) {
        if (element instanceof TimedPlace p) return p.name();
        if (element instanceof TimedTransition t) return t.name();
        if (element instanceof SharedTransition t) return t.name();
        if (element instanceof TimedArcPetriNet c) return c.name();
        if (element instanceof TAPNQuery q) return q.getName();
        return null;
    }

    private static String kindOf(Object element) {
        if (element instanceof TimedPlace) return "place";
        if (element instanceof TimedTransition) return "transition";
        if (element instanceof SharedTransition) return "shared transition";
        if (element instanceof TimedArcPetriNet) return "component";
        if (element instanceof TAPNQuery) return "query";
        if (element instanceof AnnotationNote) return "note";
        return "arc";
    }

    private static String quoted(List<String> names) {
        List<String> items = new ArrayList<>();
        for (String n : names) {
            if (n != null) items.add(label(n, false));
        }
        return listed(items);
    }

    private static String label(String name, boolean addedInThisCall) {
        return "`" + name + "`" + (addedInThisCall ? " (added in this call)" : "");
    }

    private static String listed(List<String> labels) {
        if (labels.isEmpty()) return "none";
        return NetSummary.joinCapped(labels, MAX_CHOICES);
    }

    private static String joinOptions(List<String> options) {
        if (options.size() == 2) return options.get(0) + " and " + options.get(1);
        return NetSummary.joinCapped(options, MAX_CHOICES);
    }
}
