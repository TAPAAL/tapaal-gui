package net.tapaal.gui.petrinet.editor;

import dk.aau.cs.model.tapn.SharedPlace;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import pipe.gui.petrinet.PetriNetTab;

import javax.swing.JList;
import java.util.Collection;

/** For tests in other packages: the tab's shared places list, and Delete in it, as the editor runs them. */
public final class SharedPlacesAccess {

    private SharedPlacesAccess() {}

    public static SharedPlacesAndTransitionsPanel.SharedPlacesListModel sharedPlacesListModel(PetriNetTab tab) {
        return tab.getSharedPlacesAndTransitionsPanel().sharedPlacesListModel();
    }

    /**
     * Delete of {@code shared} in the shared places list, keeping its places in the components when
     * {@code deleteFromTemplates} is false. {@code warningAnswered}: the warning about affected queries was already
     * shown and answered Yes, so no dialog opens.
     */
    public static void deleteSharedPlace(PetriNetTab tab, SharedPlace shared, boolean deleteFromTemplates,
                                         Collection<TAPNQuery> affectedQueries, boolean warningAnswered) {
        SharedPlacesAndTransitionsPanel panel = tab.getSharedPlacesAndTransitionsPanel();
        DeleteSharedPlaceOrTransitionAction action = new DeleteSharedPlaceOrTransitionAction(new JList<>(), panel, tab,
            panel.sharedPlacesListModel(), panel.sharedTransitionsListModel(), tab.getNameGenerator());
        action.messageShown = warningAnswered;
        action.deleteSharedPlace(deleteFromTemplates, shared, affectedQueries);
    }
}
