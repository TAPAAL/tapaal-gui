package dk.aau.cs.model.tapn;

/**
 * An element that carries a stable, document-unique id (uid), see {@link TimedArcPetriNetNetwork#uidOf}.
 * The uid is null until assigned; copies of an element never carry the uid of the original.
 */
public interface HasUid {
	String getUid();

	void setUid(String uid);
}
