package net.tapaal.mcp.edit;

import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import pipe.gui.petrinet.PetriNetTab;

import java.util.ArrayList;
import java.util.List;

/**
 * Replaces everything a tab holds (network content, components with their drawings, queries) by another net, in place:
 * the tab, its network object, title, file and undo history stay. Undo puts the previous objects back, so their uids
 * and every earlier undo step stay valid.
 */
final class ReplaceNetCommand implements Command {

    /** What a tab holds, by reference. */
    record State(TimedArcPetriNetNetwork.Content content, List<Template> templates, List<TAPNQuery> queries) {
        static State of(PetriNetTab tab) {
            List<Template> templates = new ArrayList<>();
            tab.allTemplates().forEach(templates::add);
            List<TAPNQuery> queries = new ArrayList<>();
            tab.queries().forEach(queries::add);
            return new State(tab.network().content(), templates, queries);
        }
    }

    private final PetriNetTab tab;
    private final State before;
    private State after;

    ReplaceNetCommand(PetriNetTab tab, State after) {
        this.tab = tab;
        this.before = State.of(tab);
        this.after = after;
    }

    /** Takes what the tab holds now as the state redo installs (after adjusting the installed net in place). */
    void captureAfter() {
        after = State.of(tab);
    }

    @Override
    public void redo() {
        install(after);
    }

    @Override
    public void undo() {
        install(before);
    }

    private void install(State state) {
        tab.replaceNet(state.content(), state.templates(), state.queries());
    }
}
