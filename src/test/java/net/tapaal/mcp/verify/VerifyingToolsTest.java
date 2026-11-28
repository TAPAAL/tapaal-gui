package net.tapaal.mcp.verify;

import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.VerifyTAPN.VerifyDTAPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyTAPN;
import pipe.gui.FileFinder;
import net.tapaal.Preferences;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.EditTransaction;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.Workspace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import pipe.gui.petrinet.PetriNetTab;

import java.awt.Dialog;
import java.awt.Window;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.abort;

/**
 * The verifying tools against the real engines (tag "engine"): the engines built next to this repo, found through the
 * system property tapaal.test.engineDir (set by build.gradle). A missing engine aborts the test with the path it expected.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class VerifyingToolsTest {
    private static final List<Throwable> UNCAUGHT = Collections.synchronizedList(new ArrayList<>());
    private Thread.UncaughtExceptionHandler previousHandler;

    @BeforeAll
    static void noLeftoverRun() throws Exception {
        // a run of another test class must not block these tests
        for (var run : VerificationRunner.active().stream().toList()) {
            TestTabs.runOnEdt(() -> VerificationRunner.stop(run));
            run.await(10_000);
        }
    }

    @BeforeEach
    void catchUncaught() {
        UNCAUGHT.clear();
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> UNCAUGHT.add(e));
    }

    @AfterEach
    void noDialogs() throws Exception {
        for (var run : VerificationRunner.active().stream().toList()) { // a failed test must not block the next one
            TestTabs.runOnEdt(() -> VerificationRunner.stop(run));
            run.await(10_000);
        }
        TestTabs.runOnEdt(() -> { }); // let queued EDT work (indicator, tooltips) run
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        assertEquals(List.of(), UNCAUGHT, "no exception (e.g. HeadlessException from a dialog) may escape on any thread");
        for (Window w : Window.getWindows()) {
            assertFalse(w instanceof Dialog && w.isVisible(), "no dialog may be shown: " + w);
        }
    }

    // ---- helpers ----

    private static String engine(String name) {
        File dir = new File(System.getProperty("tapaal.test.engineDir", ".."));
        File bin = new File(dir, name + "/build-release/" + name + "/bin");
        for (String suffix : new String[]{"-osx64", "-linux64", "64", ""}) {
            File f = new File(bin, name + suffix);
            if (f.isFile() && f.canExecute()) return f.getAbsolutePath();
        }
        abort("The engine " + name + " is not built at " + bin.getAbsolutePath()
            + " (set -Ptapaal.test.engineDir to the directory holding verifytapn/, verifydtapn/ and verifypn/).");
        return null;
    }

    /**
     * Points TAPAAL at the engines (test preferences and the engines' current locations); aborts when one is missing.
     * The sibling builds may be older than the versions TAPAAL requires (pipe.gui.Constants), so the engines made for
     * these tests accept any version they report.
     */
    private static void useEngines() throws Exception {
        Preferences prefs = Preferences.getInstance();
        String tapn = engine("verifytapn"), dtapn = engine("verifydtapn"), pn = engine("verifypn");
        prefs.setVerifytapnLocation(tapn);
        prefs.setVerifydtapnLocation(dtapn);
        prefs.setVerifypnLocation(pn);
        setStatic(VerifyTAPN.class, "verifytapnpath", tapn);
        setStatic(VerifyDTAPN.class, "verifydtapnpath", dtapn);
        setStatic(VerifyPN.class, "verifypnpath", pn);
        VerificationRunner.engineFactory = (option, messenger) -> switch (option) {
            case VerifyTAPN -> new VerifyTAPN(new FileFinder(), messenger) {
                @Override public boolean isCorrectVersion(String path) { return getVersion(path) != null; }
            };
            case VerifyPN -> new VerifyPN(new FileFinder(), messenger) {
                @Override public boolean isCorrectVersion(String path) { return getVersion(path) != null; }
            };
            default -> new VerifyDTAPN(new FileFinder(), messenger) {
                @Override public boolean isCorrectVersion(String path) { return getVersion(path) != null; }
            };
        };
    }

    private static void setStatic(Class<?> type, String field, Object value) throws Exception {
        Field f = type.getDeclaredField(field);
        f.setAccessible(true);
        f.set(null, value);
    }

    private static final class Tools {
        final Workspace workspace;
        final VerificationRunner runner;
        final Map<String, Tool> byName = new HashMap<>();

        Tools(PetriNetTab tab) {
            workspace = TestTabs.workspace(tab);
            runner = new VerificationRunner(workspace);
            for (Tool t : VerifyingTools.all(workspace, runner)) byName.put(t.name(), t);
        }

        ToolResult call(String name, Object... keyValues) throws ToolException {
            Map<String, Object> args = new HashMap<>();
            for (int i = 0; i < keyValues.length; i += 2) args.put((String) keyValues[i], keyValues[i + 1]);
            return byName.get(name).handler().call(args);
        }
    }

    private static String uid(PetriNetTab tab, TAPNQuery q) throws Exception {
        return TestTabs.onEdt(() -> Ids.of(tab.network(), q));
    }

    private static TAPNQuery query(PetriNetTab tab, String name) throws Exception {
        return TestTabs.onEdt(() -> {
            for (TAPNQuery q : tab.queries()) if (q.getName().equals(name)) return q;
            throw new AssertionError("no query " + name);
        });
    }

    private static String runId(String answer) {
        var m = java.util.regex.Pattern.compile("Run (r\\d+):").matcher(answer);
        assertTrue(m.find(), answer);
        return m.group(1);
    }

    /** Engine processes started by this JVM that are still alive. */
    private static List<ProcessHandle> engineProcesses() {
        return ProcessHandle.current().descendants()
            .filter(ProcessHandle::isAlive)
            .filter(p -> p.info().command().map(c -> c.contains("verify")).orElse(false))
            .toList();
    }

    // ---- tests ----

    @Test
    @Tag("engine")
    void introExampleAnswersInline() throws Exception {
        useEngines();
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools tools = new Tools(tab);
        TAPNQuery target = query(tab, "Target Reachable");
        String q = uid(tab, target);

        ToolResult r = tools.call("verifyQueries", "waitSeconds", 60L);
        assertFalse(r.isError(), r.text());
        String text = r.text();
        assertTrue(text.startsWith("Net: intro-example.tapn\nRun r"), text);
        assertTrue(text.contains(q + " \"Target Reachable\": satisfied ("), text);
        assertTrue(text.contains("states explored"), text);
        assertTrue(text.contains("trace available (getTrace " + q + ")"), text);
        assertFalse(text.contains("getVerificationResults"), text);

        QueryOutcome o = TestTabs.onEdt(() -> tools.runner.latestFor(q)).orElseThrow();
        assertEquals(QueryOutcome.Status.FINISHED, o.status());
        assertEquals("satisfied", o.result());
        assertNotNull(o.trace());
        assertNotNull(o.traceNetwork());
        assertNotNull(o.initialMarking());
        assertFalse(o.traceOnUnfoldedNet());
        assertNotSame(tab.network(), o.traceNetwork(), "the run verifies a copy of the net");
        assertEquals(o, tools.runner.find(runId(text), q).orElseThrow());
        assertEquals(List.of(), engineProcesses());
    }

    @Test
    @Tag("engine")
    void getTraceShowsTheTraceOfAVerifiedQuery() throws Exception {
        useEngines();
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        var registry = net.tapaal.mcp.tools.ToolCatalog.build(TestTabs.workspace(tab));
        String q = uid(tab, query(tab, "Target Reachable"));
        String verified = registry.get("verifyQueries").handler().call(Map.of("waitSeconds", 60L)).text();
        assertTrue(verified.contains("trace available (getTrace " + q + ")"), verified);

        ToolResult trace = TestTabs.onEdt(() -> registry.get("getTrace").handler().call(Map.of("query", q)));
        assertFalse(trace.isError(), trace.text());
        assertTrue(trace.text().startsWith("Net: intro-example.tapn\n"), trace.text());
        String t0 = Ids.of(tab.network(), tab.network().getTAPNByName("IntroExample").getTransitionByName("T0"));
        assertTrue(trace.text().contains(t0 + " T0"), "steps name the user's uids: " + trace.text());
    }

    @Test
    @Tag("engine")
    void notSatisfiedQueryHasATrace() throws Exception {
        useEngines();
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools tools = new Tools(tab);
        TAPNQuery target = query(tab, "Target Reachable");
        TestTabs.runOnEdt(() -> {
            TAPNQuery never = target.copy();
            never.setName("Never target");
            never.setProperty(net.tapaal.mcp.model.ProblemCollector.parseQuery(tab.lens, never.getCategory(), "AG IntroExample.Target = 0"));
            tab.addQuery(never);
        });
        String q = uid(tab, query(tab, "Never target"));

        String text = tools.call("verifyQueries", "queries", List.of("Never target"), "waitSeconds", 60L).text();
        assertTrue(text.contains(q + " \"Never target\": not satisfied ("), text);
        assertTrue(text.contains("trace available (getTrace " + q + ")"), text);
        QueryOutcome o = TestTabs.onEdt(() -> tools.runner.latestFor(q)).orElseThrow();
        assertNotNull(o.trace());
        assertNotNull(o.traceNetwork());
        assertTrue(o.trace().iterator().hasNext(), "the trace has steps");
    }

    @Test
    @Tag("engine")
    void waitZeroAnswersAtOnceAndResultsCanBeFetched() throws Exception {
        useEngines();
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools tools = new Tools(tab);
        String first = tools.call("verifyQueries", "waitSeconds", 0L).text();
        assertTrue(first.contains("\"Target Reachable\": still running") || first.contains("\"Target Reachable\": queued"), first);
        String id = runId(first);
        assertTrue(first.endsWith("Call getVerificationResults " + id + " to wait for the rest.\n"), first);

        String later = tools.call("getVerificationResults", "runId", id, "waitSeconds", 60L).text();
        assertTrue(later.contains("\"Target Reachable\": satisfied ("), later);
        assertFalse(later.contains("getVerificationResults"), later);
        // the default run is the latest one
        assertEquals(later, tools.call("getVerificationResults", "waitSeconds", 0L).text());
        ToolException unknown = assertThrows(ToolException.class, () -> tools.call("getVerificationResults", "runId", "r99999"));
        assertEquals("Net: intro-example.tapn\nThere is no run r99999. The latest run is " + id + ".", unknown.getMessage());
    }

    /** A timed net of {@code n} independent toggles: 2^n markings, and a query that has to look at all of them. */
    private static PetriNetTab slowNet(int n) throws Exception {
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n"
            + "<pnml xmlns=\"http://www.informatik.hu-berlin.de/top/pnml/ptNetb\">\n<net active=\"true\" id=\"Toggles\" type=\"P/T net\">\n");
        for (int i = 0; i < n; i++) {
            int x = 60 + 120 * i;
            xml.append("<place displayName=\"true\" id=\"A").append(i).append("\" initialMarking=\"1\" invariant=\"&lt; inf\" name=\"A").append(i)
                .append("\" nameOffsetX=\"0\" nameOffsetY=\"0\" positionX=\"").append(x).append("\" positionY=\"60\"/>\n");
            xml.append("<place displayName=\"true\" id=\"B").append(i).append("\" initialMarking=\"0\" invariant=\"&lt; inf\" name=\"B").append(i)
                .append("\" nameOffsetX=\"0\" nameOffsetY=\"0\" positionX=\"").append(x).append("\" positionY=\"300\"/>\n");
            for (String t : new String[]{"T", "U"}) {
                xml.append("<transition angle=\"0\" displayName=\"true\" id=\"").append(t).append(i).append("\" infiniteServer=\"false\" name=\"")
                    .append(t).append(i).append("\" nameOffsetX=\"0\" nameOffsetY=\"0\" player=\"0\" positionX=\"").append(x + (t.equals("T") ? 0 : 60))
                    .append("\" positionY=\"180\" priority=\"0\" urgent=\"false\"/>\n");
            }
            xml.append(arc("A" + i, "T" + i, "timed", "[0,inf)")).append(arc("T" + i, "B" + i, "normal", "1"))
                .append(arc("B" + i, "U" + i, "timed", "[0,inf)")).append(arc("U" + i, "A" + i, "normal", "1"));
        }
        xml.append("</net>\n<query active=\"true\" approximationDenominator=\"2\" capacity=\"0\" colorFixpoint=\"false\" discreteInclusion=\"false\" "
            + "enableOverApproximation=\"false\" enableUnderApproximation=\"false\" extrapolationOption=\"null\" gcd=\"false\" hashTableSize=\"null\" "
            + "inclusionPlaces=\"*NONE*\" name=\"Hard\" overApproximation=\"false\" pTrie=\"true\" partitioning=\"false\" query=\"EF Toggles.A0 = 2\" "
            + "reduction=\"false\" reductionOption=\"VerifyDTAPN\" searchOption=\"BFS\" symmetricVars=\"false\" symmetry=\"false\" timeDarts=\"false\" "
            + "traceOption=\"NONE\" useStubbornReduction=\"false\" useTarOption=\"false\"/>\n"
            + "<k-bound bound=\"3\"/>\n<feature isGame=\"false\" isTimed=\"true\" isColored=\"false\"/>\n</pnml>\n");
        File file = File.createTempFile("toggles", ".tapn");
        file.deleteOnExit();
        Files.writeString(file.toPath(), xml);
        return TestTabs.onEdt(() -> PetriNetTab.createNewTabFromFile(file));
    }

    private static String arc(String source, String target, String type, String inscription) {
        return "<arc id=\"" + source + " to " + target + "\" inscription=\"" + inscription + "\" nameOffsetX=\"0\" nameOffsetY=\"0\" source=\""
            + source + "\" target=\"" + target + "\" type=\"" + type + "\" weight=\"1\"/>\n";
    }

    @Test
    @Tag("engine")
    void slowRunRefusesEditsAndOtherRunsAndStopKillsTheEngine() throws Exception {
        useEngines();
        PetriNetTab tab = slowNet(30);
        Tools tools = new Tools(tab);
        String q = uid(tab, query(tab, "Hard"));

        String first = tools.call("verifyQueries", "waitSeconds", 3L).text();
        assertTrue(first.contains(q + " \"Hard\": still running"), first);
        String id = runId(first);
        assertFalse(engineProcesses().isEmpty(), "the engine runs");
        assertTrue(VerificationRunner.isRunningOn(tab));

        // agent edits are refused while the run goes on
        ToolException refused = assertThrows(ToolException.class,
            () -> TestTabs.onEdt(() -> EditTransaction.run(tab, tx -> tx.changed("nothing"))));
        assertTrue(refused.getMessage().endsWith("\n" + EditTransaction.VERIFYING), refused.getMessage());
        // and so is a second run
        ToolException busy = assertThrows(ToolException.class, () -> tools.call("verifyQueries", "waitSeconds", 0L));
        assertTrue(busy.getMessage().startsWith("Net: toggles"), busy.getMessage());
        assertTrue(busy.getMessage().contains("\nRun " + id + " is still going verifying " + q + " (1 of 1)"), busy.getMessage());

        String stopped = tools.call("stopVerification").text();
        assertTrue(stopped.contains("Stopped run " + id + "."), stopped);
        assertTrue(stopped.contains(q + " \"Hard\": stopped"), stopped);
        assertEquals(QueryOutcome.Status.STOPPED, tools.runner.find(id, q).orElseThrow().status());

        long deadline = System.currentTimeMillis() + 5_000;
        while (!engineProcesses().isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertEquals(List.of(), engineProcesses(), "the engine process is killed");
        assertFalse(VerificationRunner.isRunningOn(tab));
        assertFalse(TestTabs.onEdt(() -> EditTransaction.run(tab, tx -> tx.changed("nothing"))).isError());
        ToolException none = assertThrows(ToolException.class, () -> tools.call("stopVerification"));
        assertTrue(none.getMessage().contains("No verification is running; the latest run, " + id + ", has finished."), none.getMessage());
    }

    @Test
    @Tag("engine")
    void untimedNetRunsWithVerifypn() throws Exception {
        useEngines();
        PetriNetTab tab = TestTabs.load("two-phase-locking.tapn");
        Tools tools = new Tools(tab);
        String text = tools.call("verifyQueries", "waitSeconds", 120L).text();
        assertFalse(text.contains("error:"), text);
        assertFalse(text.contains("still running") || text.contains("queued"), text);
        assertTrue(text.contains("satisfied ("), text);
    }

    @Test
    @Tag("engine")
    void coloredNetsRun() throws Exception {
        useEngines();
        // colored nets verified by verifypn; the timed colored examples need verifydtapn 3.7.1, newer than the sibling build
        for (String example : List.of("referendum-colored.tapn", "philosophers.tapn")) {
            PetriNetTab tab = TestTabs.load(example);
            Tools tools = new Tools(tab);
            TAPNQuery first = TestTabs.onEdt(() -> tab.queries().iterator().next());
            String text = tools.call("verifyQueries", "queries", List.of(uid(tab, first)), "waitSeconds", 120L).text();
            assertFalse(text.contains("error:"), text);
            assertTrue(text.contains("satisfied ("), text);
        }
    }

    @Test
    @Tag("engine")
    void missingEngineIsAnErrorWithoutDialog() throws Exception {
        useEngines();
        Field path = VerifyDTAPN.class.getDeclaredField("verifydtapnpath");
        path.setAccessible(true);
        Object saved = path.get(null);
        String savedPref = Preferences.getInstance().getVerifydtapnLocation();
        try {
            path.set(null, "");
            Preferences.getInstance().setVerifydtapnLocation("/nonexistent/verifydtapn");
            PetriNetTab tab = TestTabs.load("intro-example.tapn");
            String text = new Tools(tab).call("verifyQueries", "waitSeconds", 60L).text();
            assertTrue(text.contains("\"Target Reachable\": error: verifydtapn is not set up in TAPAAL; ask the user to set its path in "
                + "Tools > Engine selection."), text);
        } finally {
            path.set(null, saved);
            Preferences.getInstance().setVerifydtapnLocation(savedPref);
        }
    }

    @Test
    void uppaalQueryIsAnError() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TAPNQuery target = query(tab, "Target Reachable");
        TestTabs.runOnEdt(() -> target.setReductionOption(ReductionOption.STANDARD));
        String text = new Tools(tab).call("verifyQueries", "waitSeconds", 10L).text();
        assertTrue(text.contains("\"Target Reachable\": error: It is set to verify with UPPAAL"), text);
    }

    @Test
    void refusesUnknownQueriesAndNetsWithoutQueries() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools tools = new Tools(tab);
        ToolException unknown = assertThrows(ToolException.class, () -> tools.call("verifyQueries", "queries", List.of("Nope")));
        assertTrue(unknown.getMessage().contains("Nope"), unknown.getMessage());
        TestTabs.runOnEdt(() -> tab.removeQuery(query(tab, "Target Reachable")));
        ToolException none = assertThrows(ToolException.class, () -> tools.call("verifyQueries"));
        assertEquals("Net: intro-example.tapn\nThe net has no queries; add one with editQueries.", none.getMessage());
    }
}
