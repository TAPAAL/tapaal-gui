package net.tapaal.gui.petrinet.undo;

import java.util.Hashtable;
import java.util.List;

import net.tapaal.gui.petrinet.verification.TAPNQuery;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import dk.aau.cs.TCTL.visitors.BooleanResult;
import dk.aau.cs.TCTL.visitors.MakePlaceSharedVisitor;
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

public class MakePlaceSharedCommand implements Command {
	private final SharedPlace sharedPlace;
	private final TimedPlace place;
	private final TimedArcPetriNet tapn;
	private final TimedPlaceComponent placeComponent;
	private final boolean multishare;
	
	private final Hashtable<TAPNQuery, TAPNQuery> newQueryToOldQueryMapping;
	private final List<TimedToken> oldTokens;
	private final PetriNetTab currentTab;
	private final InclusionPlacesChange inclusion = new InclusionPlacesChange();
	/**
	 * The SMC observations the share rewrote, with what they watched before: TAPNQuery.copy() shares the SMC settings,
	 * so the query copies kept for undo do not hold the old observations.
	 */
	private final java.util.Map<Observation, dk.aau.cs.verification.observations.expressions.ObsExpression> oldObservations = new java.util.IdentityHashMap<>();

	public MakePlaceSharedCommand(TimedArcPetriNet tapn, SharedPlace sharedPlace, TimedPlace place, TimedPlaceComponent placeComponent, PetriNetTab currentTab, boolean multishare){
		Require.that(tapn != null, "tapn cannot be null");
		Require.that(sharedPlace != null, "sharedPlace cannot be null");
		Require.that(place != null, "timedPlace cannot be null");
		Require.that(placeComponent != null, "placeComponent cannot be null");
		Require.that(currentTab != null, "currentTab cannot be null");

		this.tapn = tapn;
		this.sharedPlace = sharedPlace;
		this.place = place;
		this.placeComponent = placeComponent;
		this.multishare = multishare;
		oldTokens = place.tokens();
		this.currentTab = currentTab;
		newQueryToOldQueryMapping = new Hashtable<TAPNQuery, TAPNQuery>();
	}
	public MakePlaceSharedCommand(TimedArcPetriNet tapn, SharedPlace sharedPlace, TimedPlace place, TimedPlaceComponent placeComponent, PetriNetTab currentTab){
		this(tapn, sharedPlace, place, placeComponent, currentTab, false);
	}
	
	@Override
	public void redo() {
		// The place's uid is retired; it now names the shared place
		TimedArcPetriNetNetwork network = tapn.parentNetwork();
		if (network != null) {
			network.retireUid(network.uidOf(place, 'p'), network.uidOf(sharedPlace, 'p'));
		}
		updateArcs(place, sharedPlace);
		
		tapn.remove(place);
		tapn.add(sharedPlace, multishare);
		placeComponent.setUnderlyingPlace(sharedPlace);
		
		updateQueries(place, sharedPlace);
		inclusion.apply(currentTab.queries(), place, sharedPlace);
	}

	@Override
	public void undo() {
		if (tapn.parentNetwork() != null && place.getUid() != null) {
			tapn.parentNetwork().restoreUid(place.getUid());
		}
		updateArcs(sharedPlace, place);
		tapn.remove(sharedPlace);
		tapn.add(place, multishare);
		place.addTokens(oldTokens);
		placeComponent.setUnderlyingPlace(place);
		
		undoQueryChanges(sharedPlace, place);
		inclusion.restore();
	}

	private void updateArcs(TimedPlace toReplace, TimedPlace replacement) {
		for(TimedInputArc arc : tapn.inputArcs()){
			if(arc.source().equals(toReplace)){
				arc.setSource(replacement);
				replacement.addInputArc(arc);
			}
		}
		
		for(TimedInhibitorArc arc : tapn.inhibitorArcs()){
			if(arc.source().equals(toReplace)){
				arc.setSource(replacement);
                replacement.addInhibitorArc(arc);
            }
		}
		
		for(TransportArc arc : tapn.transportArcs()){
			if(arc.source().equals(toReplace)){
				arc.setSource(replacement);
                replacement.addTransportArc(arc);
            }
			
			if(arc.destination().equals(toReplace)){
				arc.setDestination(replacement);
                replacement.addTransportArc(arc);
            }
		}
		
		for(TimedOutputArc arc : tapn.outputArcs()){
			if(arc.destination().equals(toReplace)){
				arc.setDestination(replacement);
                replacement.addOutputArc(arc);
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
				if(obs.replacePlace(toReplace, replacement, tapn)) {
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
