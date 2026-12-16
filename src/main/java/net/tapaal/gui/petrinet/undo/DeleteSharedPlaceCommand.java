package net.tapaal.gui.petrinet.undo;

import net.tapaal.gui.petrinet.editor.SharedPlacesAndTransitionsPanel.SharedPlacesListModel;
import dk.aau.cs.model.tapn.SharedPlace;
import net.tapaal.gui.petrinet.verification.TAPNQuery;

import java.util.function.Supplier;

public class DeleteSharedPlaceCommand implements Command {
	private final SharedPlace place;
	private final SharedPlacesListModel listModel;
	private final Supplier<Iterable<TAPNQuery>> queries;
	private final InclusionPlacesChange inclusion = new InclusionPlacesChange();

	/** {@code queries} gives the queries of the tab, whose lists of inclusion places lose the deleted place. */
	public DeleteSharedPlaceCommand(SharedPlace place, SharedPlacesListModel listModel, Supplier<Iterable<TAPNQuery>> queries){
		this.place = place;
		this.listModel = listModel;
		this.queries = queries;
	}
	
	@Override
	public void redo() {
		listModel.removeElement(place);
		inclusion.apply(InclusionPlacesChange.current(queries), place, null);
	}

	@Override
	public void undo() {
		listModel.addElement(place);
		inclusion.restore();
	}
}
