package dk.aau.cs.model.tapn;

public abstract class TAPNElement implements HasUid {
	private TimedArcPetriNet model;
	private String uid;

	public String getUid() {
		return uid;
	}

	public void setUid(String uid) {
		this.uid = uid;
	}

	public TimedArcPetriNet model() {
		return model;
	}

	public void setModel(TimedArcPetriNet model) {
		this.model = model;
	}

	public abstract void delete();
}
