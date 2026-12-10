package dk.aau.cs.verification;

import java.lang.reflect.InvocationTargetException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.tapn.*;
import dk.aau.cs.util.Tuple;
import pipe.gui.petrinet.PetriNetTab;

public class VerificationResult<TTrace> {
	private QueryResult queryResult;
	private TTrace trace;
	private String errorMessage = null;
	private String rawOutput = null;
	private long verificationTime = 0;
	private Stats stats;
	private NameMapping nameMapping;

	private TTrace secondaryTrace;
	private Map<String, TTrace> traceMap;
	private int bound = -1;

	private Tuple<TimedArcPetriNet, NameMapping> unfoldedModel;
    private PetriNetTab unfoldedTab;
    private Supplier<PetriNetTab> unfoldedTabFactory;

    private boolean resolvedUsingSkeletonPreprocessor = false;

    public boolean isSolvedUsingQuerySimplification() {
        return queryResult.isSolvedUsingQuerySimplification();
    }

    public boolean isSolvedUsingTraceAbstractRefinement() {
        return queryResult.isSolvedUsingTraceAbstractRefinement();
    }

    public boolean isSolvedUsingSiphonTrap() {
        return queryResult.isSolvedUsingSiphonTrap();
    }

    public boolean isQuerySatisfied() {
		return queryResult.isQuerySatisfied();
	}

	public VerificationResult(QueryResult queryResult, TTrace trace, long verificationTime, Stats stats, String rawOutput){
		this.queryResult = queryResult;
		this.trace = trace;
		this.verificationTime = verificationTime;
		this.stats = stats;
		this.rawOutput = rawOutput;

		bound = VerificationArguments.getKBound(rawOutput).orElse(-1);
	}

    public VerificationResult(QueryResult queryResult, Map<String, TTrace> traceMap, long verificationTime, Stats stats, boolean isSolvedUsingStateEquation, String rawOutput, Tuple<TimedArcPetriNet, NameMapping> unfoldedModel, PetriNetTab unfoldedTab){
        this.queryResult = queryResult;
        this.stats = stats;
        this.rawOutput = rawOutput;
        this.verificationTime = verificationTime;
        this.traceMap = traceMap;
        this.unfoldedModel = unfoldedModel;
        this.unfoldedTab = unfoldedTab;

        // Workaround for now
        if (traceMap != null) {
            this.trace = traceMap.get(traceMap.keySet().toArray()[0]);
        } else {
            this.trace = null;
        }
    }

	public VerificationResult(QueryResult queryResult, TTrace trace, long verificationTime, Stats stats, boolean isSolvedUsingStateEquation, String rawOutput, Tuple<TimedArcPetriNet, NameMapping> unfoldedModel, PetriNetTab unfoldedTab){
		this(queryResult, trace, verificationTime, stats, rawOutput);
		//this.solvedUsingStateEquation = isSolvedUsingStateEquation; // This was the old value using for both state equation and untimed skeleton check
		this.unfoldedModel = unfoldedModel;
        this.unfoldedTab = unfoldedTab;
	}

	public VerificationResult(QueryResult queryResult, TTrace trace, long verificationTime, String rawOutput) {
		this(queryResult, trace, verificationTime, new NullStats(), rawOutput);
	}

	public VerificationResult(String outputMessage, long verificationTime) {
		errorMessage = outputMessage;
		rawOutput = errorMessage;
		this.verificationTime = verificationTime;
	}
	
	public VerificationResult(QueryResult value1,
			TTrace tapnTrace,
			TTrace secondaryTrace2, long runningTime,
			Stats value2,
			boolean isSolvedUsingStateEquation,
            Tuple<TimedArcPetriNet, NameMapping> unfoldedModel) {
		this(value1, tapnTrace, runningTime, value2, isSolvedUsingStateEquation, null, unfoldedModel, null);
		this.secondaryTrace = secondaryTrace2;
	}

    public VerificationResult(QueryResult value1,
                              TTrace tapnTrace,
                              TTrace secondaryTrace2, long runningTime,
                              Stats value2,
                              boolean isSolvedUsingStateEquation, String rawOutput, Tuple<TimedArcPetriNet, NameMapping> unfoldedModel, PetriNetTab unfoldedTab) {
        this(value1, tapnTrace, runningTime, value2, isSolvedUsingStateEquation, rawOutput, unfoldedModel, unfoldedTab);
        this.secondaryTrace = secondaryTrace2;
    }

    public VerificationResult(QueryResult value1,
                              Map<String, TTrace> traceMap,
                              TTrace tapnTrace,
                              TTrace secondaryTrace2, long runningTime,
                              Stats value2,
                              boolean isSolvedUsingStateEquation, String rawOutput, Tuple<TimedArcPetriNet, NameMapping> unfoldedModel, PetriNetTab unfoldedTab) {
        this(value1, tapnTrace, runningTime, value2, isSolvedUsingStateEquation, rawOutput, unfoldedModel, unfoldedTab);
        this.traceMap = traceMap;
        this.secondaryTrace = secondaryTrace2;
    }

    public Map<String, TTrace> getTraceMap() {
        return this.traceMap;
    }

    public void setTraceMap(Map<String, TTrace> traceMap) {
        this.traceMap = traceMap;
    }

	public NameMapping getNameMapping() {
		return nameMapping;
	}
	
	public void setNameMapping(NameMapping nameMapping) {
		this.nameMapping = nameMapping;
	}
	
	public List<Tuple<String,Number>> getTransitionStatistics() {
		List<Tuple<String,Number>> returnList = new ArrayList<Tuple<String,Number>>();
		for (int i = 0; i < stats.transitionsCount();i++) {
			Tuple<String,Number> element = stats.getTransitionStats(i);
			//String transitionName = nameMapping.map(element.value1()).value1()+ "." + nameMapping.map(element.value1()).value2();
            String transitionName = element.value1().replace("_", ".");
			if(transitionName.charAt(0) == '.'){
				transitionName = "Shared"+transitionName;
			}
			Number transitionFired = element.value2();
			returnList.add(new Tuple<String, Number>(transitionName, transitionFired));
		}
		returnList.sort(new transitionTupleComparator());
		return returnList;
	}
        
	public List<Tuple<String,Number>> getPlaceBoundStatistics() {
		List<Tuple<String,Number>> returnList = new ArrayList<Tuple<String,Number>>();
		for (int i = 0; i < stats.placeBoundCount();i++) {
			Tuple<String,Number> element = stats.getPlaceBoundStats(i);
			//String placeName = nameMapping.map(element.value1()).value1()+ "." + nameMapping.map(element.value1()).value2();
            String placeName = element.value1().replace("_", ".");
			if(placeName.charAt(0) == '.'){
			    placeName = "Shared"+placeName;
			}
			Number placeBound = element.value2();
			returnList.add(new Tuple<String, Number>(placeName, placeBound));
		}
		returnList.sort(new transitionTupleComparator());
		return returnList;
	}

    public boolean isResolvedUsingSkeletonPreprocessor() {
        return resolvedUsingSkeletonPreprocessor;
    }
    public boolean setResolvedUsingSkeletonAnalysisPreprocessor(boolean b) {
        return this.resolvedUsingSkeletonPreprocessor = b;
    }

    public static class transitionTupleComparator implements Comparator<Tuple<String,Number>> {
        public int compare(Tuple<String,Number> tuple1, Tuple<String,Number> tuple2) {
            double val1 = tuple1.value2().doubleValue();
            double val2 = tuple2.value2().doubleValue();
            
            if (val2 > val1) {
                return 1;
            } else if (val2 < val1) {
                return -1;
            } else {
                return 0;
            }
        }
    }

	public QueryResult getQueryResult() {
		return queryResult;
	}

	public void setTrace(TTrace newTrace){
		trace = newTrace;
	}
	
	public void setSecondaryTrace(TTrace newTrace){
		secondaryTrace = newTrace;
	}
	
	public TTrace getTrace() {
		return trace;
	}
	
	public TTrace getSecondaryTrace() {
		return secondaryTrace;
	}

    public Tuple<TimedArcPetriNet, NameMapping> getUnfoldedModel() { return unfoldedModel;}

    /**
     * The tab of the unfolded net the trace is shown in, or null. A verification gives only how to build it (see
     * {@link #withUnfoldedTab}); it is built the first time it is asked for, on the event thread like every tab.
     */
    public PetriNetTab getUnfoldedTab() {
        if (unfoldedTab == null && unfoldedTabFactory != null) {
            Supplier<PetriNetTab> factory = unfoldedTabFactory;
            unfoldedTabFactory = null;
            unfoldedTab = onEventThread(factory);
        }
        return unfoldedTab;
    }

    /** Sets how to build the unfolded net's tab, which {@link #getUnfoldedTab} builds when asked; null for none. */
    public VerificationResult<TTrace> withUnfoldedTab(Supplier<PetriNetTab> factory) {
        unfoldedTabFactory = factory;
        return this;
    }

    private static PetriNetTab onEventThread(Supplier<PetriNetTab> factory) {
        if (SwingUtilities.isEventDispatchThread()) return factory.get();
        PetriNetTab[] tab = new PetriNetTab[1];
        try {
            SwingUtilities.invokeAndWait(() -> tab[0] = factory.get());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException ? (RuntimeException) e.getCause() : new RuntimeException(e.getCause());
        }
        return tab[0];
    }

	public String errorMessage() {
		return errorMessage;
	}
	
	public Stats stats(){
		return stats;
	}

	public boolean error() {
		return errorMessage != null;
	}

	public long verificationTime() {
		return verificationTime;
	}

	public String getVerificationTimeString() {
		return String.format("Estimated verification time: %1$.2fs", verificationTime() / 1000.0);
	}

    public Stats getStats(){
        return stats;
    }

    public String getStatsAsString(){
		return stats.toString();
	}

	public boolean isBounded() {
		return queryResult.boundednessAnalysis().boundednessResult().equals(Boundedness.Bounded);
	}
	
	public String getResultString() {
		if (queryResult.isDiscreteIncludion() && !queryResult.boundednessAnalysis().boundednessResult().equals(Boundedness.Bounded) &&
				((!queryResult.isQuerySatisfied() && queryResult.queryType().equals(QueryType.EF) 
			       ||			
			    (queryResult.isQuerySatisfied() && queryResult.queryType().equals(QueryType.AG)))))
	 {return "Verification is inconclusive.\nDisable discrete inclusion or add extra tokens and try again.";  }
		return queryResult.toString();
	}
	
	public String getReductionResultAsString(){
		ReductionStats reductionStats = stats.getReductionStats();
		if(reductionStats == null){
			return "";
		}
		return reductionStats.toString();
	}

	public boolean reductionRulesApplied(){
        ReductionStats reductionStats = stats.getReductionStats();
        return (reductionStats.getRemovedPlaces() + reductionStats.getRemovedTransitions()) > 0;
    }

	public NetworkMarking getCoveredMarking(TimedArcPetriNetNetwork model){
		
		if(stats.getCoveredMarking() == null)	return null;
		
		NetworkMarking m = model.marking().clone();
		
		m.clear();
		
		for(Tuple<String, Tuple<BigDecimal, Integer>> token : stats.getCoveredMarking()){
			Tuple<String, String> originalName = nameMapping.map(token.value1());
			TimedPlace p = (originalName.value1() == null || originalName.value1().isEmpty()) ? model.getSharedPlaceByName(originalName.value2()) : model.getTAPNByName(originalName.value1()).getPlaceByName(originalName.value2());
			for(int i = 0; i < token.value2().value2(); i++){
				m.add(new TimedToken(p, token.value2().value1(), ColorType.COLORTYPE_DOT.getFirstColor()));
			}
		}
		
		return m;
	}
	
	public void addTime(long timeToAdd) {
		verificationTime += timeToAdd;
	}

	public String getCTLStatsAsString(){
		StringBuilder buffer = new StringBuilder();
		buffer.append("Explored configurations: ");
		buffer.append(stats.getConfigurations());
		buffer.append(System.getProperty("line.separator"));

		buffer.append("Explored markings: ");
		buffer.append(stats.getMarkings());
		buffer.append(System.getProperty("line.separator"));

		buffer.append("Explored hyper-edges: ");
		buffer.append(stats.getEdges());
		return buffer.toString();
	}

	public String getRawOutput() {
	    return rawOutput;
    }

    public int getBound() {
        return bound;
    }
}
