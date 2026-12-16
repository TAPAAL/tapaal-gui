package net.tapaal.mcp.model;

import dk.aau.cs.model.tapn.HasUid;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TAPNElement;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import pipe.gui.petrinet.graphicElements.AnnotationNote;

import java.util.Optional;

/**
 * Stable, document-unique ids ("uids") for agent tools. Contract for phase 1; implemented by the ids task.
 * A uid is a kind prefix plus a number from one counter per document: p (place, incl. shared places),
 * t (transition), s (shared transition), a (arc: input, output, inhibitor, or a whole transport arc),
 * c (component), q (query), n (annotation note: a text box on a component's canvas). Example: "p12". Uids are saved in the file, never change and are never reused.
 * Call on the EDT.
 */
public final class Ids {
    private Ids() {}

    /**
     * The uid of a place, transition, shared transition, arc or component of {@code net}, or of an annotation note
     * drawn in one of its components, assigning one if it has none yet. A note is a drawn object the model does not
     * know, so for a note this only checks that it is drawn (not deleted).
     */
    public static String of(TimedArcPetriNetNetwork net, Object element) {
        if (element instanceof TAPNQuery) {
            return of(net, (TAPNQuery) element);
        }
        if (element instanceof AnnotationNote note) {
            if (!isDrawn(note)) throw new IllegalArgumentException("The note " + note.getUid() + " is not drawn in a component");
            return net.uidOf(note, 'n');
        }
        char kind = kindOf(element);
        if (!belongsTo(net, element)) {
            throw new IllegalArgumentException("The element " + element + " is not part of this net");
        }
        return net.uidOf((HasUid) element, kind);
    }

    /**
     * Every place, transition, shared place and transition, arc and component of {@code net}, by identity: what
     * {@link #of} accepts besides notes and queries.
     */
    static java.util.Set<Object> members(TimedArcPetriNetNetwork net) {
        java.util.Set<Object> members = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        net.sharedPlaces().forEach(members::add);
        net.sharedTransitions().forEach(members::add);
        for (TimedArcPetriNet tapn : net.allTemplates()) {
            if (tapn.parentNetwork() != net) continue;
            members.add(tapn);
            members.addAll(tapn.places());
            members.addAll(tapn.transitions());
            tapn.inputArcs().forEach(members::add);
            tapn.outputArcs().forEach(members::add);
            tapn.inhibitorArcs().forEach(members::add);
            tapn.transportArcs().forEach(members::add);
        }
        return members;
    }

    /** The uid of an element {@link #members} found in {@code net}, without searching the net again. */
    static String ofMember(TimedArcPetriNetNetwork net, Object element) {
        return net.uidOf((HasUid) element, kindOf(element));
    }

    /** The uid of a query of the document whose network is {@code net}, assigning one if it has none yet. */
    public static String of(TimedArcPetriNetNetwork net, TAPNQuery query) {
        return net.uidOf(query, 'q');
    }

    /** The element with this uid (a model object, or a TAPNQuery from {@code queries}), if it exists. */
    public static Optional<Object> find(TimedArcPetriNetNetwork net, Iterable<TAPNQuery> queries, String uid) {
        if (uid == null || uid.isEmpty()) return Optional.empty();
        switch (uid.charAt(0)) {
            case 'p':
                for (SharedPlace p : net.sharedPlaces()) {
                    if (uid.equals(p.getUid())) return Optional.of(p);
                }
                for (TimedArcPetriNet tapn : net.allTemplates()) {
                    Optional<Object> found = findIn(tapn.places(), uid);
                    if (found.isPresent()) return found;
                }
                return Optional.empty();
            case 't':
                for (TimedArcPetriNet tapn : net.allTemplates()) {
                    Optional<Object> found = findIn(tapn.transitions(), uid);
                    if (found.isPresent()) return found;
                }
                return Optional.empty();
            case 's':
                return findIn(net.sharedTransitions(), uid);
            case 'a':
                for (TimedArcPetriNet tapn : net.allTemplates()) {
                    Optional<Object> found = findIn(tapn.inputArcs(), uid)
                        .or(() -> findIn(tapn.outputArcs(), uid))
                        .or(() -> findIn(tapn.inhibitorArcs(), uid))
                        .or(() -> findIn(tapn.transportArcs(), uid));
                    if (found.isPresent()) return found;
                }
                return Optional.empty();
            case 'c':
                return findIn(net.allTemplates(), uid);
            case 'q':
                return findIn(queries, uid);
            default:
                return Optional.empty();
        }
    }

    /** The annotation note with this uid in one of {@code templates}, if it exists. */
    public static Optional<AnnotationNote> findNote(Iterable<Template> templates, String uid) {
        if (uid == null || !uid.startsWith("n")) return Optional.empty();
        for (Template t : templates) {
            for (AnnotationNote note : t.guiModel().getLabels()) {
                if (uid.equals(note.getUid())) return Optional.of(note);
            }
        }
        return Optional.empty();
    }

    private static boolean isDrawn(AnnotationNote note) {
        if (note.isDeleted() || note.getGuiModel() == null) return false;
        for (AnnotationNote drawn : note.getGuiModel().getLabels()) {
            if (drawn == note) return true;
        }
        return false;
    }

    private static Optional<Object> findIn(Iterable<? extends HasUid> elements, String uid) {
        for (HasUid e : elements) {
            if (uid.equals(e.getUid())) return Optional.of(e);
        }
        return Optional.empty();
    }

    private static char kindOf(Object element) {
        if (element instanceof SharedPlace || element instanceof LocalTimedPlace) return 'p';
        if (element instanceof TimedTransition) return 't';
        if (element instanceof SharedTransition) return 's';
        if (element instanceof TimedInputArc || element instanceof TimedOutputArc || element instanceof TransportArc) return 'a';
        if (element instanceof TimedArcPetriNet) return 'c';
        throw new IllegalArgumentException("Elements of type " + (element == null ? "null" : element.getClass().getSimpleName()) + " have no uid");
    }

    private static boolean belongsTo(TimedArcPetriNetNetwork net, Object element) {
        if (element instanceof SharedPlace) return containsSame(net.sharedPlaces(), element);
        if (element instanceof SharedTransition) return containsSame(net.sharedTransitions(), element);
        if (element instanceof TimedArcPetriNet) return containsSame(net.allTemplates(), element);

        TimedArcPetriNet tapn = element instanceof LocalTimedPlace
            ? ((LocalTimedPlace) element).model()
            : ((TAPNElement) element).model();
        if (tapn == null || tapn.parentNetwork() != net || !containsSame(net.allTemplates(), tapn)) return false;

        if (element instanceof LocalTimedPlace) return containsSame(tapn.places(), element);
        if (element instanceof TimedTransition) return containsSame(tapn.transitions(), element);
        if (element instanceof TimedInhibitorArc) return containsSame(tapn.inhibitorArcs(), element);
        if (element instanceof TimedInputArc) return containsSame(tapn.inputArcs(), element);
        if (element instanceof TimedOutputArc) return containsSame(tapn.outputArcs(), element);
        return containsSame(tapn.transportArcs(), element);
    }

    private static boolean containsSame(Iterable<?> elements, Object element) {
        for (Object e : elements) {
            if (e == element) return true;
        }
        return false;
    }
}
