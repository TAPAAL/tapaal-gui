package net.tapaal.gui.petrinet.undo;

import net.tapaal.gui.petrinet.editor.SharedPlacesAndTransitionsPanel.SharedPlacesListModel;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.verification.SMCSettings;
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
	/**
	 * The observations the delete removed, by the SMC settings they were in, each with its place in the list. Undo puts
	 * them back in the list the settings hold then, which the query dialog may have replaced in between.
	 */
	private final Map<SMCSettings, List<Map.Entry<Integer, Observation>>> removedObservations = new IdentityHashMap<>();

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
		removedObservations.forEach((settings, removed) -> {
			List<Observation> list = settings.getObservations();
			if (list == null) {
				list = new ArrayList<>();
				settings.setObservations(list);
			}
			for (Map.Entry<Integer, Observation> entry : removed) { // in increasing places, so each goes back where it was
				if (list.stream().noneMatch(o -> o == entry.getValue())) list.add(Math.min(entry.getKey(), list.size()), entry.getValue());
			}
		});
		removedObservations.clear();
	}

	private void removeObservations() {
		removedObservations.clear();
		Iterable<TAPNQuery> current = InclusionPlacesChange.current(queries);
		if (current == null) return;
		for (TAPNQuery query : current) {
			SMCSettings settings = query.getSmcSettings();
			if (settings == null || settings.getObservations() == null || removedObservations.containsKey(settings)) continue;
			List<Observation> observations = settings.getObservations();
			List<Map.Entry<Integer, Observation>> removed = new ArrayList<>();
			for (int i = 0; i < observations.size(); i++) {
				Observation o = observations.get(i);
				if (o.getExpression() != null && o.getExpression().containsPlace(place)) removed.add(Map.entry(i, o));
			}
			if (removed.isEmpty()) continue;
			observations.removeIf(o -> removed.stream().anyMatch(e -> e.getValue() == o));
			removedObservations.put(settings, removed);
		}
	}
}
