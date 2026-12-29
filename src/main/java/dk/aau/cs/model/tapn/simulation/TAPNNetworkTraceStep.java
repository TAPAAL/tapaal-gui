package dk.aau.cs.model.tapn.simulation;

import dk.aau.cs.model.tapn.NetworkMarking;

public abstract class TAPNNetworkTraceStep implements Cloneable {
	private boolean loopStep = false;
	
	public void setLoopStep(){
		loopStep = true;
	}
	
	/** A copy of this step that is not the start of a loop. */
	public TAPNNetworkTraceStep withoutLoop(){
		try {
			TAPNNetworkTraceStep copy = (TAPNNetworkTraceStep) clone();
			copy.loopStep = false;
			return copy;
		} catch (CloneNotSupportedException e) {
			throw new AssertionError(e);
		}
	}

	public boolean isLoopStep(){
		return loopStep;
	}

    public boolean isTimedTransitionStep() {
        return false;
    }
	

    public boolean isColoredTransitionStep() {
        return false;
    }
	
	protected String formatAsLoopStep(String s){
		return "<html><i><font color=red>* " + s + "</i></font></html>";
	}
	
	public abstract NetworkMarking performStepFrom(NetworkMarking marking); // TODO: We should
															// introduce an
															// interface for
															// NetworkMarking,
															// that way this
															// trace stuff is
															// independent of a
															// specific model
}
