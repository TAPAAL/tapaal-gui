package net.tapaal.gui.petrinet.undo;

import net.tapaal.gui.petrinet.editor.SharedPlacesAndTransitionsPanel.SharedPlacesListModel;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.verification.observations.Observation;
import net.tapaal.gui.petrinet.verification.TAPNQuery;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public class DeleteSharedPlaceCommand implements Command {
	private final SharedPlace place;
	private final SharedPlacesListModel listModel;
	private final Supplier<Iterable<TAPNQuery>> queries;
	private final InclusionPlacesChange inclusion = new InclusionPlacesChange();
	/** The SMC observation lists the delete changed, as they were before. */
	private final Map<List<Observation>, List<Observation>> observationsBefore = new IdentityHashMap<>();

	/**
	 * {@code queries} gives the queries of the tab: their lists of inclusion places lose the deleted place, and their
	 * SMC observations that watch it are removed (as the delete dialog says they will be).
	 */
	public DeleteSharedPlaceCommand(SharedPlace place, SharedPlacesListModel listModel, Supplier<Iterable<TAPNQuery>> queries){
		this.place = place;
		this.listModel = listModel;
		this.queries = queries;
	}
	
	@Override
	public void redo() {
		listModel.removeElement(place);
		inclusion.apply(InclusionPlacesChange.current(queries), place, null);
		removeObservations();
	}

	@Override
	public void undo() {
		listModel.addElement(place);
		inclusion.restore();
		observationsBefore.forEach((list, before) -> {
			list.clear();
			list.addAll(before);
		});
		observationsBefore.clear();
	}

	private void removeObservations() {
		observationsBefore.clear();
		Iterable<TAPNQuery> current = InclusionPlacesChange.current(queries);
		if (current == null) return;
		for (TAPNQuery query : current) {
			if (query.getSmcSettings() == null) continue;
			List<Observation> observations = query.getSmcSettings().getObservations();
			if (observations == null || observationsBefore.containsKey(observations)) continue;
			List<Observation> before = new ArrayList<>(observations);
			if (observations.removeIf(o -> o.getExpression() != null && o.getExpression().containsPlace(place))) {
				observationsBefore.put(observations, before);
			}
		}
	}
}
