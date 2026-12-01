package dk.aau.cs.verification.batchProcessing;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

import dk.aau.cs.debug.Logger;
import dk.aau.cs.verification.*;
import dk.aau.cs.verification.VerifyTAPN.*;
import net.tapaal.gui.petrinet.verification.TAPNQuery.TraceOption;
import net.tapaal.gui.petrinet.verification.TAPNQuery.WorkflowMode;
import net.tapaal.gui.petrinet.verification.TAPNQuery.QueryReductionTime;
import pipe.gui.TAPAALGUI;
import pipe.gui.FileFinder;
import pipe.gui.MessengerImpl;
import net.tapaal.gui.petrinet.widgets.QueryPane;
import dk.aau.cs.Messenger;
import dk.aau.cs.TCTL.visitors.RenameAllPlacesVisitor;
import dk.aau.cs.TCTL.visitors.RenameAllTransitionsVisitor;
import dk.aau.cs.approximation.ApproximationWorker;
import net.tapaal.gui.petrinet.dialog.BatchProcessingResultsTableModel;
import dk.aau.cs.io.batchProcessing.BatchProcessingModelLoader;
import dk.aau.cs.io.batchProcessing.LoadedBatchProcessingModel;
import dk.aau.cs.model.tapn.TAPNQuery;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.simulation.TimedArcPetriNetTrace;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.util.MemoryMonitor;
import dk.aau.cs.util.Require;
import dk.aau.cs.util.Tuple;
import dk.aau.cs.util.UnsupportedModelException;
import dk.aau.cs.util.UnsupportedQueryException;
import dk.aau.cs.verification.UPPAAL.Verifyta;
import dk.aau.cs.verification.UPPAAL.VerifytaOptions;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.RealConstant;

public class BatchProcessingWorker extends SwingWorker<Void, BatchProcessingVerificationResult> {
	private final List<File> files;
	private final BatchProcessingResultsTableModel tableModel;
	private final List<BatchProcessingVerificationOptions> options;
	private final LoadedBatchProcessingModel suppliedModel;
	private boolean isExiting = false;
	private ModelChecker modelChecker;
	final List<BatchProcessingListener> listeners = new ArrayList<>();
	private boolean skippingCurrentVerification = false;
	private boolean timeoutCurrentVerification = false;
	private boolean oomCurrentVerification = false;
	private int verificationTasksCompleted;
	private LoadedBatchProcessingModel model;
	private boolean isSoundnessCheck;
	private boolean isModelCheckOnly;
	private ArrayList<File> filesProcessed;
	private volatile File currentFile;

    public BatchProcessingWorker(List<File> files, BatchProcessingResultsTableModel tableModel, List<BatchProcessingVerificationOptions> options) {
		this(files, tableModel, options, null);
	}

    public BatchProcessingWorker(List<File> files, BatchProcessingResultsTableModel tableModel, List<BatchProcessingVerificationOptions> options, LoadedBatchProcessingModel suppliedModel) {
        super();
        this.files = files;
        this.tableModel = tableModel;
        this.options = options;
		this.suppliedModel = suppliedModel;
    }

	public synchronized void notifyExiting() {
		isExiting = true;
	}
	
	private synchronized boolean exiting() {
		return isExiting;
	}
	
	public synchronized void notifySkipCurrentVerification() {
		skippingCurrentVerification = true;
		if (modelChecker != null) {
			modelChecker.kill();
		}
	}
	
	public synchronized void notifyTimeoutCurrentVerificationTask() {
		timeoutCurrentVerification = true;
		if (modelChecker != null) {
			modelChecker.kill();
		}
	}
	
	public synchronized void notifyOOMCurrentVerificationTask() {
		oomCurrentVerification = true;
		if (modelChecker != null) {
			modelChecker.kill();
		}
	}

    @Override
    protected Void doInBackground() throws Exception {
        isSoundnessCheck = false;
        filesProcessed = new ArrayList<>();
        for (File file : files) {
            currentFile = file;
            fireFileChanged(file.getName());
			var model = resolveModel(file);
            this.model = model;
            if (model != null) {
                try {
                    List<Constant> multiConstants = new ArrayList<>();
                    for (Constant c : model.network().constants()) {
                        if (c.values() != null && c.values().size() > 1) {
                            multiConstants.add(c);
                        }
                    }

                    List<RealConstant> multiRealConstants = new ArrayList<>();
                    for (var c : model.network().realConstants()) {
                        if (c.hasMultipleValues()) {
                            multiRealConstants.add(c);
                        }
                    }

                    Map<Constant, LinkedHashSet<Integer>> originalValues = new HashMap<>();
                    for (Constant c : multiConstants) {
                        originalValues.put(c, new LinkedHashSet<>(c.values()));
                    }

                    var originalRealValues = new HashMap<RealConstant, LinkedHashSet<Double>>();
                    for (var c : multiRealConstants) {
                        originalRealValues.put(c, new LinkedHashSet<>(c.values()));
                    }

                    try {
                        generateCombinationsAndProcess(file, model, multiConstants, originalValues, multiRealConstants, originalRealValues, 0);
                    } finally {
                        for (Constant c : multiConstants) {
                            c.setValues(originalValues.get(c));
                        }

                        for (var c : multiRealConstants) {
                            c.setValues(originalRealValues.get(c));
                        }
                    }
                } catch (Exception e) {
                    if (exiting() || isCancelled()) return null;
                    Logger.log(e);
                    publishResult(file.getName(), null, "Error processing model", 0, e.toString(), new NullStats(), -1);
                }

                if (exiting()) return null;
            }
        }
        fireFileChanged("");
        fireStatusChanged("");
        return null;
    }

    private void generateCombinationsAndProcess(File file, LoadedBatchProcessingModel model,
            List<Constant> multiConstants, Map<Constant, LinkedHashSet<Integer>> originalValues,
            List<RealConstant> multiRealConstants, Map<RealConstant, LinkedHashSet<Double>> originalRealValues,
            int index) throws Exception {
        if (exiting()) {
            return;
        }
        if (index == multiConstants.size() + multiRealConstants.size()) {
            String suffix = "";
            if (!multiConstants.isEmpty() || !multiRealConstants.isEmpty()) {
                var parts = new ArrayList<String>();
                for (var c : multiConstants) {
                    parts.add(c.name() + "=" + c.value());
                }
                for (var c : multiRealConstants) {
                    parts.add(c.name() + "=" + c.value());
                }
                suffix = " [" + String.join(", ", parts) + "]";
            }

            var composedModel = composeModel(model);
            for (var query : model.queries()) {
                if (exiting()) {
                    return;
                }
                if (isModelCheckOnly && filesProcessed.contains(file)) {
                    continue;
                }

                var queryToProcess = query;
                if (!suffix.isEmpty()) {
                    queryToProcess = query.copy();
                    queryToProcess.setName(query.getName() + suffix);
                }
                processQuery(file, composedModel, queryToProcess);
            }

            return;
        }

        if (index < multiConstants.size()) {
            var c = multiConstants.get(index);
            for (int val : originalValues.get(c)) {
                c.setValue(val);
                generateCombinationsAndProcess(file, model, multiConstants, originalValues, multiRealConstants, originalRealValues, index + 1);
            }
        } else {
            var c = multiRealConstants.get(index - multiConstants.size());
            for (double val : originalRealValues.get(c)) {
                c.setValue(val);
                generateCombinationsAndProcess(file, model, multiConstants, originalValues, multiRealConstants, originalRealValues, index + 1);
            }
        }
    }

	private void processQuery(File file, Tuple<TimedArcPetriNet, NameMapping> composedModel,
                              net.tapaal.gui.petrinet.verification.TAPNQuery queryToVerify) throws Exception {
        if (!queryToVerify.isActive()) {
            String message = "Skipped - query is disabled because it contains propositions involving places from a deactivated component";
            publishResult(file.getName(), queryToVerify, message, 0, null, new NullStats(), -1);
        }
        for (BatchProcessingVerificationOptions option : options) {
            processQuery(file, composedModel, queryToVerify, option);
        }

		fireVerificationTaskComplete();
	}

	private void processQuery(File file, Tuple<TimedArcPetriNet, NameMapping> composedModel,
                              net.tapaal.gui.petrinet.verification.TAPNQuery queryToVerify,
                              BatchProcessingVerificationOptions option) throws Exception {
		if (exiting()) return;
		String skip = skipReason(queryToVerify, option);
		if (skip != null) {
			publishResult(file.getName(), queryToVerify, "Skipped - " + skip, 0, null, new NullStats(), option.getNumber());
			return;
		}
		try {
			VerificationResult<TimedArcPetriNetTrace> verificationResult = verifyQuery(file, composedModel, queryToVerify, option);
			if (verificationResult != null) {
				processVerificationResult(file, queryToVerify, verificationResult, option.getNumber());
			}
		} catch (Exception e) {
			if (exiting() || isCancelled()) throw e;
			Logger.log(e);
			publishResult(file.getName(), queryToVerify, "Error during verification", 0, e.toString(), new NullStats(), option.getNumber());
		}
	}

	private Tuple<TimedArcPetriNet, NameMapping> composeModel(LoadedBatchProcessingModel model) {
		ITAPNComposer composer = new TAPNComposer(new Messenger(){
			public void displayInfoMessage(String message) { }
			public void displayInfoMessage(String message, String title) {}
			public void displayErrorMessage(String message) {}
			public void displayErrorMessage(String message, String title) {}
			public void displayWrappedErrorMessage(String message, String title) {}
			
		}, false);
        return composer.transformModel(model.network());
	}

	private VerificationResult<TimedArcPetriNetTrace> verifyQuery(File file, Tuple<TimedArcPetriNet, NameMapping> composedModel, net.tapaal.gui.petrinet.verification.TAPNQuery query, BatchProcessingVerificationOptions option) throws Exception {
		fireStatusChanged(query.getName());

		VerificationResult<TimedArcPetriNetTrace> verificationResult;
		try {
			verificationResult = verify(composedModel, query, option);
		} catch (UnsupportedModelException e) {
		    String message = "Skipped - model not supported by the verification method";
            publishResult(file.getName(), query, message, 0, null, new NullStats(), option.getNumber());
			return null;
		} catch(UnsupportedQueryException e) {
			if (e.getMessage().toLowerCase().contains("discrete inclusion")) {
                String message = "Skipped - discrete inclusion is enabled and query is not upward closed";
                publishResult(file.getName(), query, message, 0, null, new NullStats(), option.getNumber());
            } else {
			    String message = "Skipped - query not supported by the verification method";
                publishResult(file.getName(), query, message, 0, null, new NullStats(), option.getNumber());
            }
			return null;
		} 
		return verificationResult;
	}

	private void processVerificationResult(File file, net.tapaal.gui.petrinet.verification.TAPNQuery query, VerificationResult<TimedArcPetriNetTrace> verificationResult, int optionNumber) {
		if (skippingCurrentVerification) {
			publishResult(file.getName(), query, "Skipped - by the user", verificationResult.verificationTime(), verificationResult.getRawOutput(), new NullStats(), optionNumber);
			skippingCurrentVerification = false;
		} else if (timeoutCurrentVerification) {
			publishResult(file.getName(), query, "Skipped - due to timeout", verificationResult.verificationTime(), verificationResult.getRawOutput(), new NullStats(), optionNumber);
			timeoutCurrentVerification = false;
		} else if (oomCurrentVerification) {
			publishResult(file.getName(), query, "Skipped - due to OOM", verificationResult.verificationTime(), verificationResult.getRawOutput(), new NullStats(), optionNumber);
			oomCurrentVerification = false;
		} else if (!verificationResult.error()) {
			String queryResult;
			if (verificationResult.getQueryResult().isApproximationInconclusive()) {
				queryResult = "Inconclusive";
			} else if (verificationResult.getQueryResult().isQuantitative()) {
				queryResult = verificationResult.getQueryResult().getProbabilityString();
			} else {
				queryResult = verificationResult.getQueryResult().isQuerySatisfied() ? "Satisfied" : "Not Satisfied";
				if (isSoundnessCheck && !verificationResult.isQuerySatisfied())
					queryResult = "Not Sound";
				if (isSoundnessCheck && verificationResult.isQuerySatisfied()) {
					if (query.getWorkflowMode() == WorkflowMode.WORKFLOW_STRONG_SOUNDNESS)
						queryResult = "Strongly Sound";
					else
						queryResult = "Sound";
				}
			}
			if (verificationResult.getUnfoldedModel() != null && isInconclusive(verificationResult.getQueryResult())) {
			    queryResult = "Inconclusive";
            }
			if (query.discreteInclusion() && !verificationResult.isBounded() && ((query.queryType().equals(QueryType.EF) &&
                    !verificationResult.getQueryResult().isQuerySatisfied()) || (query.queryType().equals(QueryType.AG) &&
                    verificationResult.getQueryResult().isQuerySatisfied()))) {
			    queryResult = "Inconclusive";
			}
			if (query.getReductionOption().equals(ReductionOption.VerifyPNApprox) && ((query.queryType().equals(QueryType.EF) &&
                    verificationResult.getQueryResult().isQuerySatisfied()) || (query.queryType().equals(QueryType.AG) &&
                    !verificationResult.getQueryResult().isQuerySatisfied()))) {
                queryResult = "Inconclusive";
            }
			publishResult(file.getName(), query, queryResult, verificationResult.verificationTime(), verificationResult.getRawOutput(), verificationResult.stats(), optionNumber);
		} else if (isSoundnessCheck && verificationResult.error()) {
		    String message = "Skipped - model is not a workflow net. Try running workflow analysis from the menu.";
			publishResult(file.getName(), query, message, verificationResult.verificationTime(), verificationResult.getRawOutput(), new NullStats(), optionNumber);
		} else {
			publishResult(file.getName(), query, "Error during verification", verificationResult.verificationTime(), verificationResult.getRawOutput(), new NullStats(), optionNumber);
		}		
	}

	boolean isInconclusive(QueryResult result) {
        if (result.boundednessAnalysis().boundednessResult() == Boundedness.Bounded) return false;

        QueryType type = result.queryType();
        if (type == QueryType.EF || type == QueryType.E) return !result.isQuerySatisfied();
        if (type == QueryType.AG || type == QueryType.A) return result.isQuerySatisfied();
        return true;
    }

	private void publishResult(String fileName, net.tapaal.gui.petrinet.verification.TAPNQuery query, String verificationResult, long verificationTime, String rawOutput, Stats stats, int optionNumber) {
		BatchProcessingVerificationResult result;		
		boolean isTempFile = false;
		if (QueryPane.getTemporaryFiles() != null) {
			for (File tf : QueryPane.getTemporaryFiles()) {
				if (fileName.equals(tf.getName())) {
					isTempFile = true;
					break;
				}
			}
		}

		if (isTempFile) {
			result = new BatchProcessingVerificationResult(TAPAALGUI.getAppGui().getCurrentTabName(), query, verificationResult, verificationTime, MemoryMonitor.getPeakMemory(), rawOutput, stats, optionNumber);
		} else {
			result = new BatchProcessingVerificationResult(fileName, query, verificationResult, verificationTime, MemoryMonitor.getPeakMemory(), rawOutput, stats, optionNumber);
		}
		resultFound(result);
		publish(result);
	}

	/** Why {@code query} is not to be verified with {@code option}, which then gives a skipped result; null to verify it. */
	protected String skipReason(net.tapaal.gui.petrinet.verification.TAPNQuery query, BatchProcessingVerificationOptions option) {
		return null;
	}

	/** The model file being processed, or null before the first. */
	protected File currentFile() {
		return currentFile;
	}

	/** Called on the worker's thread with each result as it is found, before it is published to the table. */
	protected void resultFound(BatchProcessingVerificationResult result) { }

    private VerificationResult<TimedArcPetriNetTrace> verify(Tuple<TimedArcPetriNet, NameMapping> composedModel, net.tapaal.gui.petrinet.verification.TAPNQuery query, BatchProcessingVerificationOptions option) throws Exception {
        TAPNQuery queryToVerify = getTAPNQuery(query);
        queryToVerify.setCategory(query.getCategory());
        queryToVerify.setVerificationType(query.getVerificationType());
        MapQueryToNewNames(queryToVerify, composedModel.value2());

        TAPNQuery clonedQuery = new TAPNQuery(query.getProperty().copy(), queryToVerify.getExtraTokens(), query.getSmcSettings());
        clonedQuery.setCategory(query.getCategory());
        clonedQuery.setVerificationType(query.getVerificationType());
        MapQueryToNewNames(clonedQuery, composedModel.value2());

        fireVerificationTaskStarted();
        ApproximationWorker worker = new ApproximationWorker();

        modelChecker = option.getEngine() == null ? getModelChecker(query) : getModelChecker(option.getEngine());

        if (option.getOptions().equalsIgnoreCase("default")) {
            return worker.batchWorker(composedModel, getVerificationOptionsFromQuery(query), query, model, modelChecker, queryToVerify, clonedQuery);
        } else {
            String options = option.getOptions();
            if (option.keepKBound()) {
                Pattern pattern = Pattern.compile("\\s*(-k|--k-bound)\\s*(\\d+)\\s*", Pattern.CASE_INSENSITIVE);
                Matcher matcher = pattern.matcher(options);
                int kbound =  query.getCapacity() + model.network().marking().size();
                if (matcher.find()) {
                    options = options.replaceFirst(matcher.group(), " " + matcher.group(1) + " " + kbound + " ");
                }
                else {
                    options = "--k-bound " + kbound + " " + options;
                }
            }
            return worker.batchWorker(composedModel, options, query, model, modelChecker, queryToVerify, clonedQuery);
        }
    }

	private TAPNQuery getTAPNQuery(net.tapaal.gui.petrinet.verification.TAPNQuery query) throws Exception {
		return new TAPNQuery(query.getProperty().copy(), query.getCapacity(), query.getSmcSettings());
	}

	private ModelChecker getModelChecker(net.tapaal.gui.petrinet.verification.TAPNQuery query) {
		return getModelChecker(query.getReductionOption());
	}

    /** The engine for {@code reductionOption}, set up (TAPAAL asks the user to locate it when it is not). */
    protected ModelChecker getModelChecker(ReductionOption reductionOption) {
        if (reductionOption == ReductionOption.VerifyTAPN)
            return getVerifyTAPN();
        else if (reductionOption == ReductionOption.VerifyDTAPN)
            return getVerifyTAPNDiscreteVerification();
        else if (reductionOption == ReductionOption.VerifyPN || reductionOption == ReductionOption.VerifyPNApprox || reductionOption == ReductionOption.VerifyPNReduce)
            return getVerifyPN();
        else
            return getVerifyta();
    }

	public VerificationOptions getVerificationOptionsFromQuery(net.tapaal.gui.petrinet.verification.TAPNQuery query) {
        if (query.getReductionOption() == ReductionOption.VerifyTAPN) {
            return new VerifyTAPNOptions(query.getCapacity(), TraceOption.NONE, query.getSearchOption(), query.useSymmetry(), false, query.discreteInclusion(), query.inclusionPlaces(), query.isOverApproximationEnabled(), query.isUnderApproximationEnabled(), query.approximationDenominator(), query.isColored(), false, query.getRawVerification(), query.getRawVerificationPrompt());    // XXX DISABLES OverApprox
        } else if (query.getReductionOption() == ReductionOption.VerifyDTAPN) {
            return new VerifyDTAPNOptions(query.getCapacity(), TraceOption.NONE, query.getSearchOption(), query.useSymmetry(), query.useGCD(), query.useTimeDarts(), query.usePTrie(), false, query.discreteInclusion(), query.inclusionPlaces(), query.getWorkflowMode(), 0, query.isOverApproximationEnabled(), query.isUnderApproximationEnabled(), query.approximationDenominator(), query.isStubbornReductionEnabled(), null, query.usePartitioning(), query.useColorFixpoint(), query.isColored(), query.getRawVerification(), query.getRawVerificationPrompt(), query.isBenchmarkMode(), query.getBenchmarkRuns(), query.isParallel(), query.getCategory(), query.getNumberOfTraces(), query.getSmcTraceType(), query.isSimulate(), query.getGranularity(), query.isMaxGranularity(), query.getSmcSettings().getNumericPrecision(), query.getSmcSettings().getSmcSeed());
        } else if (query.getReductionOption() == ReductionOption.VerifyPN || query.getReductionOption() == ReductionOption.VerifyPNApprox || query.getReductionOption() == ReductionOption.VerifyPNReduce) {
            return new VerifyPNOptions(query.getCapacity(), TraceOption.NONE, query.getSearchOption(), query.useOverApproximation(), query.useReduction() ? ModelReduction.AGGRESSIVE : ModelReduction.NO_REDUCTION, query.isOverApproximationEnabled(), query.isUnderApproximationEnabled(), query.approximationDenominator(), query.getCategory(), query.getAlgorithmOption(), query.isSiphontrapEnabled(), query.isQueryReductionEnabled() ? QueryReductionTime.UnlimitedTime : QueryReductionTime.NoTime, query.isStubbornReductionEnabled(), null, query.isTarOptionEnabled(), query.isTarjan(), query.isColored(), false, query.usePartitioning(), query.useColorFixpoint(), query.useSymmetricVars(), query.useColoredReduction(), query.useExplicitSearch(), query.getRawVerification(), query.getRawVerificationPrompt());
        } else {
            return new VerifytaOptions(TraceOption.NONE, query.getSearchOption(), false, query.getReductionOption(), query.useSymmetry(), false, query.isOverApproximationEnabled(), query.isUnderApproximationEnabled(), query.approximationDenominator());
        }
    }
	
	private void MapQueryToNewNames(TAPNQuery query, NameMapping mapping) {
		RenameAllPlacesVisitor placeVisitor = new RenameAllPlacesVisitor(mapping);
                RenameAllTransitionsVisitor transitionVisitor = new RenameAllTransitionsVisitor(mapping);
		query.getProperty().accept(placeVisitor, null);
                query.getProperty().accept(transitionVisitor, null);
	}

	private Verifyta getVerifyta() {
		Verifyta verifyta = new Verifyta(new FileFinder(), new MessengerImpl());
		verifyta.setup();
		return verifyta;
	}

	private static VerifyTAPN getVerifyTAPN() {
		VerifyTAPN verifytapn = new VerifyTAPN(new FileFinder(), new MessengerImpl());
		verifytapn.setup();
		return verifytapn;
	}
	
	private static VerifyPN getVerifyPN() {
		VerifyPN verifypn = new VerifyPN(new FileFinder(), new MessengerImpl());
		verifypn.setup();
		return verifypn;
	}
	
	private static VerifyDTAPN getVerifyTAPNDiscreteVerification() {
		VerifyDTAPN verifytapnDiscreteVerification = new VerifyDTAPN(new FileFinder(), new MessengerImpl());
		verifytapnDiscreteVerification.setup();
		return verifytapnDiscreteVerification;
	}
	
	private LoadedBatchProcessingModel loadModel(File modelFile) {
		fireStatusChanged("Loading model...");
		
		BatchProcessingModelLoader loader = new BatchProcessingModelLoader();
		try {
			return loader.load(modelFile);
		}
		catch(Exception e) {
			publishResult(modelFile.getName(), null, "Error loading model", 0, null, new NullStats(), -1);
			fireVerificationTaskComplete();
			return null;
		}
	}

	LoadedBatchProcessingModel resolveModel(File modelFile) {
		return suppliedModel != null ? suppliedModel : loadModel(modelFile);
	}

	@Override
	protected void process(List<BatchProcessingVerificationResult> chunks) {
		for (BatchProcessingVerificationResult result : chunks) {
			tableModel.addResult(result);
		}
	}
	
	@Override
	protected void done() {
		if (isCancelled()) {
			if (modelChecker != null)
				modelChecker.kill();
			return;
		}

		try {
			get();
		} catch (InterruptedException e) {
			Logger.log(e);
			new MessengerImpl().displayErrorMessage("Batch processing was interrupted.");
		} catch (ExecutionException e) {
			Logger.log(e);
			Throwable cause = e.getCause();
			new MessengerImpl().displayErrorMessage("Batch processing stopped unexpectedly.\n" + (cause == null ? e : cause));
		}
	}
	
	public void addBatchProcessingListener(BatchProcessingListener listener) {
		Require.that(listener != null, "Listener cannot be null");
		listeners.add(listener);
	}
	
	private void fireStatusChanged(String status) {
		SwingUtilities.invokeLater(() -> {
			for (BatchProcessingListener listener : listeners) {
				listener.fireStatusChanged(new StatusChangedEvent(status));
            }
		});
	}
	
	private void fireFileChanged(String fileName) {
		SwingUtilities.invokeLater(() -> {
			for (BatchProcessingListener listener : listeners) {
				listener.fireFileChanged(new FileChangedEvent(fileName));
            }
		});
	}
	
	private void fireVerificationTaskComplete() {
		verificationTasksCompleted++;
		VerificationTaskCompleteEvent event = new VerificationTaskCompleteEvent(verificationTasksCompleted);
		SwingUtilities.invokeLater(() -> {
			for (BatchProcessingListener listener : listeners) {
				listener.fireVerificationTaskComplete(event);
            }
		});
	}
	
	private void fireVerificationTaskStarted() {
		SwingUtilities.invokeLater(() -> {
			for (BatchProcessingListener listener : listeners) {
				listener.fireVerificationTaskStarted();
            }
		});
	}
}
