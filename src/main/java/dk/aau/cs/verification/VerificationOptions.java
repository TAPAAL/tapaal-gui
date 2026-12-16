package dk.aau.cs.verification;

import net.tapaal.gui.petrinet.verification.TAPNQuery.SearchOption;
import net.tapaal.gui.petrinet.verification.TAPNQuery.TraceOption;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public abstract class VerificationOptions {

	protected SearchOption searchOption;
	protected TraceOption traceOption;
	protected boolean enabledOverApproximation;
    protected boolean enabledUnderApproximation;
	protected int approximationDenominator;
	protected boolean useStateequationCheck;
	protected int extraTokens;

	protected String reducedModelPath;
    protected String unfoldedModelPath;
    protected String unfoldedQueriesPath;
    private boolean rawOptions;
    protected boolean isSimulate;
    protected boolean useExplicitSearch;
    protected boolean traceInOriginalNet;

	public abstract String toString();

	public boolean enabledStateequationsCheck() {
		return useStateequationCheck;
	}

	public boolean enabledOverApproximation() {
		return enabledOverApproximation;
	}
	public boolean enabledUnderApproximation() {
		return enabledUnderApproximation;
	}
	public int approximationDenominator() {
		return approximationDenominator;
	}

	public int extraTokens() {
		return extraTokens;
	}
	public TraceOption traceOption() {
		return traceOption;
	}
	public void setTraceOption(TraceOption option) {
		traceOption = option;
	}

	public SearchOption searchOption() {
		return searchOption;
	}

    public String unfoldedModelPath(){
        return unfoldedModelPath;
    }
    public String unfoldedQueriesPath(){
        return unfoldedQueriesPath;
    }

    private static final Pattern UNFOLDED_NET = writtenTo("--write-unfolded-net");
    private static final Pattern UNFOLDED_QUERIES = writtenTo("--write-unfolded-queries");

    private static Pattern writtenTo(String option) {
        return Pattern.compile("(?:^|\\s)" + option + "[\\s=]+(?:\"+([^\"]+)\"+|([^\"\\s]+))");
    }

    /** Takes the paths of the unfolded net and queries from the options the user wrote: the engine writes the files there. */
    protected void useUnfoldedPathsOf(String rawVerificationOptions) {
        rawOptions = true;
        unfoldedModelPath = path(UNFOLDED_NET, rawVerificationOptions);
        unfoldedQueriesPath = path(UNFOLDED_QUERIES, rawVerificationOptions);
    }

    /** Whether these are options the user wrote that do not say where the unfolded net goes, so that no trace on it can be read. */
    public boolean lacksUnfoldedNet() {
        return rawOptions && (unfoldedModelPath == null || unfoldedQueriesPath == null);
    }

    private static String path(Pattern option, String rawVerificationOptions) {
        Matcher m = option.matcher(rawVerificationOptions == null ? "" : rawVerificationOptions);
        if (!m.find()) return null;
        return m.group(1) != null ? m.group(1) : m.group(2);
    }

    public boolean isSimulate(){
        return isSimulate;
    }

    public boolean useExplicitSearch() {
        return useExplicitSearch;
    }

    public boolean traceInOriginalNet() {
        return traceInOriginalNet;
    }
}
