package net.tapaal.gui.petrinet.undo;

import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.util.Require;
import net.tapaal.gui.petrinet.verification.TAPNQuery;

import java.util.function.Supplier;

public class UnsharePlaceCommand implements Command {
	private final SharedPlace sharedPlace;
	private final TimedPlace place;
	private final TimedArcPetriNet tapn;
	private final TimedPlaceComponent placeComponent;
	private String placeUid;
	private String sharedUid;
	private String sharedNewUid;
	private final Supplier<Iterable<TAPNQuery>> queries;
	private final InclusionPlacesChange inclusion = new InclusionPlacesChange();

	/**
	 * {@code queries} gives the queries of the tab. Unsharing splits the shared place: the local place joins it in their
	 * lists of inclusion places, just before it, and when no other component uses the shared place any more, the shared
	 * place leaves them (as the local place then takes over its uid). Unsharing it in every component one after the other
	 * so replaces it by all the local places.
	 */
	public UnsharePlaceCommand(TimedArcPetriNet tapn, SharedPlace sharedPlace, TimedPlace place, TimedPlaceComponent placeComponent, Supplier<Iterable<TAPNQuery>> queries){
		Require.that(tapn != null, "tapn cannot be null");
		Require.that(sharedPlace != null, "sharedPlace cannot be null");
		Require.that(place != null, "timedPlace cannot be null");
		Require.that(placeComponent != null, "placeComponent cannot be null");
		
		this.tapn = tapn;
		this.sharedPlace = sharedPlace;
		this.place = place;
		this.placeComponent = placeComponent;
		this.queries = queries;
	}
	
	@Override
	public void redo() {
		if (onlyHere()) {
			inclusion.apply(InclusionPlacesChange.current(queries), sharedPlace, place);
		} else {
			inclusion.addBefore(InclusionPlacesChange.current(queries), sharedPlace, place);
		}
		takeOverUid();
		updateArcs(sharedPlace, place);
		
		tapn.remove(sharedPlace);
		tapn.add(place);
		placeComponent.setUnderlyingPlace(place);
	}

	@Override
	public void undo() {
		updateArcs(place, sharedPlace);
		
		tapn.remove(place);
		tapn.add(sharedPlace);
		placeComponent.setUnderlyingPlace(sharedPlace);	
		if (sharedNewUid != null) {
			place.setUid(placeUid);
			sharedPlace.setUid(sharedUid);
		}
		inclusion.restore();
	}

	/** Whether no other component uses the shared place. */
	private boolean onlyHere() {
		TimedArcPetriNetNetwork network = tapn.parentNetwork();
		if (network == null) return true;
		for (TimedArcPetriNet other : network.allTemplates()) {
			if (other != tapn && other.places().contains(sharedPlace)) return false;
		}
		return true;
	}

	/**
	 * If the shared place is used only in this component, the local place replacing it takes over its uid,
	 * and the shared place (still declared) gets a fresh one. Otherwise the local place keeps its own uid.
	 */
	private void takeOverUid() {
		TimedArcPetriNetNetwork network = tapn.parentNetwork();
		if (network == null) return;
		if (sharedNewUid == null) {
			for (TimedArcPetriNet other : network.allTemplates()) {
				if (other != tapn && other.places().contains(sharedPlace)) return;
			}
			placeUid = place.getUid();
			sharedUid = network.uidOf(sharedPlace, 'p');
			sharedNewUid = network.newUid('p');
		}
		place.setUid(sharedUid);
		sharedPlace.setUid(sharedNewUid);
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
}
