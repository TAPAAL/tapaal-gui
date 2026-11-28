package net.tapaal.mcp.edit;

import dk.aau.cs.TCTL.TCTLAbstractProperty;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import pipe.gui.petrinet.PetriNetTab;

import java.util.ArrayList;
import java.util.List;

/**
 * Sets a tab's query list (which queries, in which order) and each query's name, property and active flag; undo puts
 * back the list and the fields as they were. TAPAAL has no undoable command for editing a query, so editQueries
 * records its whole change with this one.
 */
final class SetQueriesCommand implements Command {
    /** A query with the fields editQueries changes. */
    record State(TAPNQuery query, String name, TCTLAbstractProperty property, boolean active) {
        static State of(TAPNQuery query) {
            return new State(query, query.getName(), query.getProperty(), query.isActive());
        }

        void apply() {
            query.setName(name);
            query.setProperty(property);
            query.setActive(active);
        }
    }

    private final PetriNetTab tab;
    private final List<State> before;
    private final List<State> after;

    SetQueriesCommand(PetriNetTab tab, List<State> before, List<State> after) {
        this.tab = tab;
        this.before = List.copyOf(before);
        this.after = List.copyOf(after);
    }

    @Override
    public void redo() {
        install(after);
    }

    @Override
    public void undo() {
        install(before);
    }

    private void install(List<State> states) {
        List<TAPNQuery> queries = new ArrayList<>();
        for (State s : states) {
            s.apply();
            queries.add(s.query());
        }
        tab.getQueryPane().setQueries(queries);
        tab.updateQueryList();
    }
}
