package net.tapaal.gui.petrinet.undo;

import java.util.Hashtable;
import java.util.List;

import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.Expressions.ArcExpression;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import dk.aau.cs.TCTL.visitors.BooleanResult;
import dk.aau.cs.TCTL.visitors.MakePlaceSharedVisitor;
import net.tapaal.gui.petrinet.editor.SharedPlacesAndTransitionsPanel;
import pipe.gui.petrinet.PetriNetTab;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.util.Require;
import dk.aau.cs.verification.observations.Observation;

public class MakePlaceNewSharedCommand implements Command {
	private final String newSharedName;
	private final TimedPlace place;
	private final TimedArcPetriNet tapn;
	private final TimedPlaceComponent placeComponent;
	private final Hashtable<TAPNQuery, TAPNQuery> newQueryToOldQueryMapping;
	private final List<TimedToken> oldTokens;
	private final PetriNetTab currentTab;
	private final InclusionPlacesChange inclusion = new InclusionPlacesChange();
	/**
	 * The SMC observations the share rewrote, with what they watched before: TAPNQuery.copy() shares the SMC settings,
	 * so the query copies kept for undo do not hold the old observations.
	 */
	private final java.util.Map<Observation, dk.aau.cs.verification.observations.expressions.ObsExpression> oldObservations = new java.util.IdentityHashMap<>();
	private final SharedPlacesAndTransitionsPanel sharedPanel;
	private SharedPlace sharedPlace;
	private final boolean multiShare;
	private final ColorType colorType;
	private final ArcExpression tokenExpression;

	public MakePlaceNewSharedCommand(TimedArcPetriNet tapn, String newSharedName, TimedPlace place, TimedPlaceComponent placeComponent,
                                     PetriNetTab currentTab, boolean multiShare){
		Require.that(tapn != null, "tapn cannot be null");
		Require.that(newSharedName != null, "newSharedName cannot be null");
		Require.that(place != null, "timedPlace cannot be null");
		Require.that(placeComponent != null, "placeComponent cannot be null");
		Require.that(currentTab != null, "currentTab cannot be null");
		
		this.tapn = tapn;
		this.newSharedName = newSharedName;
		this.place = place;
		this.placeComponent = placeComponent;
		this.sharedPlace = null;
		this.currentTab = currentTab;
		this.sharedPanel = currentTab.getSharedPlacesAndTransitionsPanel();
		this.multiShare = multiShare;
		oldTokens = place.tokens();
		this.colorType = place.getColorType();
		this.tokenExpression = place.getTokensAsExpression();
		newQueryToOldQueryMapping = new Hashtable<TAPNQuery, TAPNQuery>();
	}
	
	@Override
	public void redo() {
		tapn.remove(place);

		if(sharedPlace == null){
			sharedPlace = new SharedPlace(newSharedName, colorType);
			sharedPlace.setTokenExpression(tokenExpression);
			// The new shared place takes over the uid of the place it replaces
			TimedArcPetriNetNetwork network = tapn.parentNetwork();
			if (network != null) {
				sharedPlace.setUid(network.uidOf(place, 'p'));
			}
		}
		
		sharedPanel.addSharedPlace(sharedPlace, multiShare);
		updateArcs(place, sharedPlace);
		tapn.add(sharedPlace, multiShare);
		placeComponent.setUnderlyingPlace(sharedPlace);
		
		updateQueries(place, sharedPlace);
		inclusion.apply(currentTab.queries(), place, sharedPlace);
	}

	@Override
	public void undo() {	
		if(sharedPlace != null){
			sharedPanel.removeSharedPlace(sharedPlace);
		}
		updateArcs(sharedPlace, place);
		tapn.remove(sharedPlace);
		tapn.add(place, multiShare);
		place.addTokens(oldTokens);
		placeComponent.setUnderlyingPlace(place);
		
		undoQueryChanges(sharedPlace, place);
		inclusion.restore();
	}

	private void updateArcs(TimedPlace toReplace, TimedPlace replacement) {
		for(TimedInputArc arc : tapn.inputArcs()){
			if(arc.source().equals(toReplace)){
				arc.setSource(replacement);
			}
		}
		
		for(TimedInhibitorArc arc : tapn.inhibitorArcs()){
			if(arc.source().equals(toReplace)){
				arc.setSource(replacement);
			}
		}
		
		for(TransportArc arc : tapn.transportArcs()){
			if(arc.source().equals(toReplace)){
				arc.setSource(replacement);
			}
			
			if(arc.destination().equals(toReplace)){
				arc.setDestination(replacement);
			}
		}
		
		for(TimedOutputArc arc : tapn.outputArcs()){
			if(arc.destination().equals(toReplace)){
				arc.setDestination(replacement);
			}
		}
	}
	
	private void updateQueries(TimedPlace toReplace, TimedPlace replacement) {
		MakePlaceSharedVisitor visitor = new MakePlaceSharedVisitor((toReplace.isShared() ? "" : tapn.name()), toReplace.name(), (replacement.isShared() ? "" : tapn.name()), replacement.name());
		for (TAPNQuery query : currentTab.queries()) {
			TAPNQuery oldCopy = query.copy();
			BooleanResult isQueryAffected = new BooleanResult(false);
			query.getProperty().accept(visitor, isQueryAffected);

			for (Observation obs : query.getSmcSettings().getObservations()) {
				dk.aau.cs.verification.observations.expressions.ObsExpression watched = obs.getExpression();
				if (obs.replacePlace(toReplace, replacement, tapn)) {
					isQueryAffected.setResult(true);
					oldObservations.putIfAbsent(obs, watched);
				}
			}
			
			if (isQueryAffected.result()) {
				newQueryToOldQueryMapping.put(query, oldCopy);
            }
		}
	}
		
	private void undoQueryChanges(SharedPlace toReplace, TimedPlace replacement) {
		for(TAPNQuery query : currentTab.queries()) {
			if(newQueryToOldQueryMapping.containsKey(query))
				query.set(newQueryToOldQueryMapping.get(query));
		}
		
		newQueryToOldQueryMapping.clear();
		oldObservations.forEach(Observation::setExpression);
		oldObservations.clear();
	}
}
