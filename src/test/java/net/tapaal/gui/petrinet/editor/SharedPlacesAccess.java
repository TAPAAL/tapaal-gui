package net.tapaal.gui.petrinet.editor;

import dk.aau.cs.model.tapn.SharedPlace;
import pipe.gui.petrinet.PetriNetTab;

import javax.swing.JList;
import java.util.List;

/** For tests in other packages: the tab's shared places list, and Delete in it, as the editor runs them. */
public final class SharedPlacesAccess {

    private SharedPlacesAccess() {}

    public static SharedPlacesAndTransitionsPanel.SharedPlacesListModel sharedPlacesListModel(PetriNetTab tab) {
        return tab.getSharedPlacesAndTransitionsPanel().sharedPlacesListModel();
    }

    /**
     * Delete of these shared places in the shared places list, as the editor runs it: keeping their places in the
     * components when {@code deleteFromTemplates} is false. {@code warningAnswered}: the warning about affected
     * queries counts as answered Yes, so no dialog opens.
     */
    public static void deleteSharedPlaces(PetriNetTab tab, boolean deleteFromTemplates, boolean warningAnswered, SharedPlace... places) {
        SharedPlacesAndTransitionsPanel panel = tab.getSharedPlacesAndTransitionsPanel();
        DeleteSharedPlaceOrTransitionAction action = new DeleteSharedPlaceOrTransitionAction(new JList<>(), panel, tab,
            panel.sharedPlacesListModel(), panel.sharedTransitionsListModel(), tab.getNameGenerator());
        action.messageShown = warningAnswered;
        action.deleteSharedPlaces(deleteFromTemplates, List.of(places));
    }
}
