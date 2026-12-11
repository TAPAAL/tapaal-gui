package net.tapaal.mcp.verify;

import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.VerifyTAPN.VerifyDTAPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyTAPN;
import net.tapaal.Preferences;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.EditTransaction;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.server.AgentActivity;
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
 * The verifying tools against the real engines (tag "engine"), of the versions TAPAAL requires: a folder of engine
 * binaries (verifydtapn-arm, ...) or the engines built next to this repo, found through the system property
 * tapaal.test.engineDir (set by build.gradle). A missing engine aborts the test with the path it expected.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
public class VerifyingToolsTest {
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
        // a folder of engine binaries side by side: verifydtapn-arm, verifypn-osx64, ...
        File[] binaries = dir.listFiles(f -> f.getName().startsWith(name) && f.isFile() && f.canExecute());
        if (binaries != null && binaries.length > 0) {
            java.util.Arrays.sort(binaries);
            return binaries[0].getAbsolutePath();
        }
        File bin = new File(dir, name + "/build-release/" + name + "/bin");
        for (String suffix : new String[]{"-osx64", "-linux64", "64", ""}) {
            File f = new File(bin, name + suffix);
            if (f.isFile() && f.canExecute()) return f.getAbsolutePath();
        }
        abort("The engine " + name + " is neither in " + dir.getAbsolutePath() + " nor built at " + bin.getAbsolutePath()
            + " (set -Ptapaal.test.engineDir to a folder of the engine binaries or to the directory holding verifytapn/, "
            + "verifydtapn/ and verifypn/).");
        return null;
    }

    /** Points TAPAAL at the engines (test preferences and the engines' current locations); aborts when one is missing. */
    public static void useEngines() throws Exception {
        Preferences prefs = Preferences.getInstance();
        String tapn = engine("verifytapn"), dtapn = engine("verifydtapn"), pn = engine("verifypn");
        prefs.setVerifytapnLocation(tapn);
        prefs.setVerifydtapnLocation(dtapn);
        prefs.setVerifypnLocation(pn);
        setStatic(VerifyTAPN.class, "verifytapnpath", tapn);
        setStatic(VerifyDTAPN.class, "verifydtapnpath", dtapn);
        setStatic(VerifyPN.class, "verifypnpath", pn);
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
            ToolResult result = byName.get(name).handler().call(args);
            assertFalse(result.text().contains("HeadlessException"), "core code must not try to show a dialog: " + result.text());
            return result;
        }

        /** verifyQueries, then getVerificationResults until the run has finished. */
        String verifyToTheEnd(Object... keyValues) throws ToolException {
            String text = call("verifyQueries", keyValues).text();
            while (text.contains("Call getVerificationResults")) {
                text = call("getVerificationResults", "runId", runId(text), "waitSeconds", (long) VerifyingTools.MAX_WAIT_SECONDS).text();
            }
            return text;
        }
    }

    /** All of getTrace's answer for the query. */
    private static String trace(PetriNetTab tab, String queryUid) throws Exception {
        ToolResult r = TestTabs.onEdt(() -> net.tapaal.mcp.tools.ToolCatalog.build(TestTabs.workspace(tab)).get("getTrace").handler()
            .call(Map.of("query", queryUid, "pageSize", (long) TraceText.MAX_PAGE_SIZE)));
        assertFalse(r.isError(), r.text());
        return r.text();
    }

    private static String uid(PetriNetTab tab, Object q) throws Exception {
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
        List<File> reducedBefore = reducedNetFiles();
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
        // the run had its own reduced-net file, not the one of the user's verifications, and removed it
        List<File> left = reducedNetFiles();
        left.removeAll(reducedBefore);
        assertEquals(List.of(), left);
    }

    /** The agent runs' reduced-net files in the temporary folder (other runs' may be there: compare with an earlier list). */
    private static List<File> reducedNetFiles() {
        File[] files = new File(System.getProperty("java.io.tmpdir")).listFiles(f -> f.getName().startsWith("agent-reduced-"));
        return new ArrayList<>(files == null ? List.of() : List.of(files));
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
    void stopAgentStopsTheAgentsVerificationAndItsEngine() throws Exception {
        useEngines();
        PetriNetTab tab = slowNet(30);
        Tools tools = new Tools(tab);
        String q = uid(tab, query(tab, "Hard"));
        String first = tools.call("verifyQueries", "waitSeconds", 2L).text();
        assertTrue(first.contains(q + " \"Hard\": still running"), first);
        String id = runId(first);
        VerificationRunner.Run run = VerificationRunner.active().orElseThrow();

        AgentActivity activity = new AgentActivity();
        TestTabs.runOnEdt(activity::stopAgent); // the user's Stop agent
        assertTrue(activity.isStopped());
        assertTrue(run.await(10_000), "the run ends");
        assertEquals(QueryOutcome.Status.STOPPED, tools.runner.find(id, q).orElseThrow().status());
        long deadline = System.currentTimeMillis() + 5_000;
        while (!engineProcesses().isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertEquals(List.of(), engineProcesses(), "the engine process is killed");
        assertFalse(VerificationRunner.isRunningOn(tab));

        activity.letContinue();
        assertFalse(activity.isStopped());
    }

    @Test
    @Tag("engine")
    void untimedNetRunsWithVerifypn() throws Exception {
        useEngines();
        PetriNetTab tab = TestTabs.load("two-phase-locking.tapn");
        Tools tools = new Tools(tab);
        String text = tools.verifyToTheEnd();
        assertFalse(text.contains("error:"), text);
        assertTrue(text.contains("satisfied ("), text);
    }

    @Test
    @Tag("engine")
    void aProductColorTypeBeforeItsPartsIsVerifiedTheSame() throws Exception {
        useEngines();
        PetriNetTab tab = TestTabs.load("token-ring.tapn");
        Tools tools = new Tools(tab);
        String q = uid(tab, TestTabs.onEdt(() -> tab.queries().iterator().next()));
        String before = tools.verifyToTheEnd("queries", List.of(q));
        assertTrue(before.contains("satisfied ("), before);
        // the product type Couple (of Process) moved before Process, as editNet's position (and the panel's up button) allows
        ToolResult moved = TestTabs.onEdt(() -> net.tapaal.mcp.tools.ToolCatalog.build(TestTabs.workspace(tab)).get("editNet").handler()
            .call(Map.of("operations", List.of(Map.of("op", "updateColorType", "name", "Couple", "position", 1L)))));
        assertFalse(moved.isError(), moved.text());
        assertEquals("dot Couple Process", TestTabs.onEdt(() -> String.join(" ", tab.network().colorTypes().stream().map(ct -> ct.getName()).toList())));
        String after = tools.verifyToTheEnd("queries", List.of(q));
        assertFalse(after.contains("error"), after);
        assertEquals(verdict(before), verdict(after), after);
    }

    /** The "... satisfied (...)" part of a verification answer. */
    private static String verdict(String answer) {
        var m = java.util.regex.Pattern.compile("(not )?satisfied \\(").matcher(answer);
        assertTrue(m.find(), answer);
        return m.group();
    }

    @Test
    @Tag("engine")
    void coloredNetsRun() throws Exception {
        useEngines();
        // untimed colored nets verified by verifypn, timed colored ones by verifydtapn
        for (String example : List.of("referendum-colored.tapn", "philosophers.tapn", "cpn-packet.tapn", "referendum-timed-colored.tapn")) {
            PetriNetTab tab = TestTabs.load(example);
            Tools tools = new Tools(tab);
            TAPNQuery first = TestTabs.onEdt(() -> tab.queries().iterator().next());
            String text = tools.verifyToTheEnd("queries", List.of(uid(tab, first)));
            assertFalse(text.contains("error:"), text);
            assertTrue(text.contains("satisfied ("), text);
        }
    }

    @Test
    @Tag("engine")
    void timedTraceShowsConsumedTokensAndMarkings() throws Exception {
        useEngines();
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools tools = new Tools(tab);
        String q = uid(tab, query(tab, "Target Reachable"));
        assertTrue(tools.verifyToTheEnd("queries", List.of(q)).contains("trace available"));
        QueryOutcome o = TestTabs.onEdt(() -> tools.runner.latestFor(q)).orElseThrow();
        // verifydtapn's trace of a net that is not colored is a timed trace, as TAPAAL's simulator shows it
        assertTrue(o.trace().isConcreteTrace());
        o.trace().forEach(step -> assertTrue(step instanceof dk.aau.cs.model.tapn.simulation.TAPNNetworkTimedTransitionStep
            || step instanceof dk.aau.cs.model.tapn.simulation.TAPNNetworkTimeDelayStep, step.getClass().getName()));

        String text = trace(tab, q);
        assertFalse(text.contains("unknown") || text.contains("not available"), text);
        String t0 = uid(tab, tab.network().getTAPNByName("IntroExample").getTransitionByName("T0"));
        String start = uid(tab, tab.network().getTAPNByName("IntroExample").getPlaceByName("Start"));
        assertTrue(java.util.regex.Pattern.compile("\\n\\d+\\. fire " + t0 + " T0 \\(consumes " + start + " Start \\(age [0-9.]+\\)\\) → "
            + start + " Start: 0, ").matcher(text).find(), text);
        assertTrue(text.contains("\nFinal marking: "), text);
        assertTrue(text.contains("Target: 1"), text);
    }

    @Test
    @Tag("engine")
    void coloredTracesInTheOriginalNetShowMarkings() throws Exception {
        useEngines();
        // timed colored (verifydtapn) and untimed colored (verifypn), each with its trace in the original colored net
        for (String example : List.of("cpn-packet.tapn", "referendum-colored.tapn")) {
            PetriNetTab tab = TestTabs.load(example);
            Tools tools = new Tools(tab);
            TAPNQuery first = TestTabs.onEdt(() -> tab.queries().iterator().next());
            TestTabs.runOnEdt(() -> first.setTraceOption(TAPNQuery.TraceOption.SOME));
            assertTrue(first.traceInOriginalNet(), example);
            String q = uid(tab, first);
            String text = tools.verifyToTheEnd("queries", List.of(q));
            assertTrue(text.contains(": satisfied (") && text.contains("trace available"), example + ": " + text);
            QueryOutcome o = TestTabs.onEdt(() -> tools.runner.latestFor(q)).orElseThrow();
            assertFalse(o.traceOnUnfoldedNet(), example);

            String trace = trace(tab, q);
            assertFalse(trace.contains("unknown") || trace.contains("not available"), example + ": " + trace);
            // every firing names its binding and is followed by the places it changed, with colored tokens
            var firing = java.util.regex.Pattern.compile("\\n\\d+\\. fire t\\d+ \\S+( with [^→]+)? → (.+)\\n");
            var m = firing.matcher(trace);
            int firings = 0;
            while (m.find()) {
                firings++;
                assertTrue(m.group(2).matches("p\\d+ .+: .+") || m.group(2).equals("marking unchanged"), example + ": " + m.group());
            }
            assertTrue(firings > 0, example + ": " + trace);
            assertTrue(trace.contains("'"), "colored tokens are shown: " + trace);
        }
    }

    @Test
    @Tag("engine")
    void coloredTracesOnTheUnfoldedNet() throws Exception {
        useEngines();
        // timed colored (verifydtapn) and untimed colored (verifypn), each with its trace on the unfolded net
        for (String example : List.of("cpn-packet.tapn", "referendum-colored.tapn")) {
            PetriNetTab tab = TestTabs.load(example);
            Tools tools = new Tools(tab);
            TAPNQuery first = TestTabs.onEdt(() -> tab.queries().iterator().next());
            TestTabs.runOnEdt(() -> {
                first.setTraceOption(TAPNQuery.TraceOption.SOME);
                first.setTraceInOriginalNet(false);
            });
            String q = uid(tab, first);
            String text = tools.verifyToTheEnd("queries", List.of(q));
            assertTrue(text.contains(": satisfied (") && text.contains("trace available"), example + ": " + text);
            QueryOutcome o = TestTabs.onEdt(() -> tools.runner.latestFor(q)).orElseThrow();
            assertTrue(o.traceOnUnfoldedNet(), example);
            assertNotSame(tab.network(), o.traceNetwork(), example);

            String trace = trace(tab, q);
            assertFalse(trace.contains("unknown") || trace.contains("not available"), example + ": " + trace);
            assertTrue(trace.contains("unfolded"), example + ": " + trace);
            var firing = java.util.regex.Pattern.compile("\\n\\d+\\. fire (\\S+)");
            var m = firing.matcher(trace);
            int firings = 0;
            while (m.find()) {
                firings++;
                String fired = m.group(1).substring(m.group(1).lastIndexOf('.') + 1); // "Template.name" when qualified
                // named as in the unfolded net, which the original colored net does not have
                assertTrue(o.traceNetwork().allTemplates().stream().anyMatch(t -> t.getTransitionByName(fired) != null),
                    example + ": " + fired + " in " + trace);
            }
            assertTrue(firings > 0, example + ": " + trace);
        }
    }

    @Test
    @Tag("engine")
    void stochasticQueryGivesAnAnswer() throws Exception {
        useEngines();
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        Tools tools = new Tools(tab);
        TAPNQuery first = TestTabs.onEdt(() -> tab.queries().iterator().next());
        ToolResult added = TestTabs.onEdt(() -> net.tapaal.mcp.tools.ToolCatalog.build(tools.workspace).get("editQueries").handler()
            .call(Map.of("operations", List.of(Map.of("op", "add", "name", "Dead", "text", "F deadlock")))));
        assertFalse(added.isError(), added.text());
        String text = tools.verifyToTheEnd("queries", List.of(uid(tab, first), "Dead"));
        assertFalse(text.contains("error:"), text);
        assertTrue(text.matches("(?s).*q\\d+ \"Stays under capacity\": probability .*"), text);
        assertTrue(text.matches("(?s).*q\\d+ \"Dead\": probability .*"), text);
    }

    @Test
    void missingEngineIsAnErrorWithoutDialog() throws Exception {
        // needs no engine: verifydtapn is made missing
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

    /** A finished run of a tab that is then dropped; returns the run id. Kept apart so no local variable holds the tab. */
    private static String runAndDrop(java.util.List<java.lang.ref.WeakReference<PetriNetTab>> dropped) throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TAPNQuery target = query(tab, "Target Reachable");
        TestTabs.runOnEdt(() -> target.setReductionOption(ReductionOption.STANDARD)); // answered at once, without an engine
        String text = new Tools(tab).call("verifyQueries", "waitSeconds", 10L).text();
        assertTrue(text.contains("error: It is set to verify with UPPAAL"), text);
        dropped.add(new java.lang.ref.WeakReference<>(tab));
        return runId(text);
    }

    @Test
    void aClosedTabCanBeCollectedAndItsRunStillAnswers() throws Exception {
        List<java.lang.ref.WeakReference<PetriNetTab>> dropped = new ArrayList<>();
        String id = runAndDrop(dropped);
        assertEquals(id, VerificationRunner.latest().orElseThrow().id(), "the latest run refers to the dropped tab");
        long deadline = System.currentTimeMillis() + 20_000;
        while (dropped.get(0).get() != null && System.currentTimeMillis() < deadline) {
            System.gc();
            Thread.sleep(50);
        }
        assertNull(dropped.get(0).get(), "the verification runner must not keep a closed tab");
        String later = new Tools(TestTabs.load("intro-example.tapn")).call("getVerificationResults", "runId", id).text();
        assertTrue(later.startsWith("Net: intro-example.tapn (closed)\nRun " + id + ":\n"), later);
    }

    @Test
    void theTraceInTheOriginalNetIsAskedForOnlyForColoredNets() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TAPNQuery target = query(tab, "Target Reachable");
        assertTrue(target.traceInOriginalNet(), "TAPAAL's default");
        String path = new File(System.getProperty("java.io.tmpdir"), "reduced.pnml").getAbsolutePath();
        String plain = net.tapaal.gui.petrinet.verification.Verifier.getVerificationOptions(target, false, path).toString();
        assertFalse(plain.contains("--trace-original-net"), plain);
        String colored = net.tapaal.gui.petrinet.verification.Verifier.getVerificationOptions(target, true, path).toString();
        assertTrue(colored.contains("--trace-original-net"), colored);
    }

    /** The tooltip TAPAAL's query list shows for the query. Call on the EDT. */
    private static String tooltip(PetriNetTab tab, TAPNQuery q) {
        javax.swing.JList<?> list = null;
        List<java.awt.Component> todo = new ArrayList<>(List.of(tab.getQueryPane()));
        while (list == null && !todo.isEmpty()) {
            java.awt.Component c = todo.remove(0);
            if (c instanceof javax.swing.JList<?> l) list = l;
            else if (c instanceof java.awt.Container container) todo.addAll(List.of(container.getComponents()));
        }
        @SuppressWarnings("unchecked")
        javax.swing.JList<Object> queries = (javax.swing.JList<Object>) list;
        return ((javax.swing.JComponent) queries.getCellRenderer().getListCellRendererComponent(queries, q, 0, false, false)).getToolTipText();
    }

    @Test
    void theAgentsResultIsAddedToTheTooltipUntilTheQueryChanges() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TAPNQuery target = query(tab, "Target Reachable");
        StringBuilder longText = new StringBuilder("EF (IntroExample.Target = 1");
        while (longText.length() < 150) longText.append(" or IntroExample.P1 = 7");
        TestTabs.runOnEdt(() -> {
            target.setProperty(net.tapaal.mcp.model.ProblemCollector.parseQuery(tab.lens, target.getCategory(), longText + ")"));
            target.setReductionOption(ReductionOption.STANDARD);
        });
        String original = TestTabs.onEdt(() -> tooltip(tab, target));
        assertTrue(original.startsWith("<html>") && original.contains("<br>"), "a long query is wrapped: " + original);
        String id = runId(new Tools(tab).call("verifyQueries", "waitSeconds", 10L).text());
        TestTabs.runOnEdt(() -> { }); // the note is added on the EDT

        String noted = TestTabs.onEdt(() -> tooltip(tab, target));
        assertEquals(original.substring(0, original.length() - "</html>".length()) + "<br>Agent: error (run " + id + ")</html>", noted);
        TestTabs.runOnEdt(() -> target.setCapacity(target.getCapacity() + 1)); // edited: the result is no longer the query's
        assertEquals(original, TestTabs.onEdt(() -> tooltip(tab, target)));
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
