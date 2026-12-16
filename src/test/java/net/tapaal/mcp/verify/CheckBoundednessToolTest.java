package net.tapaal.mcp.verify;

import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.EditTransaction;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import pipe.gui.petrinet.PetriNetTab;

import java.awt.Dialog;
import java.awt.Window;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * checkBoundedness on real tabs, headless: refusals without an engine, and (tag "engine") checks with the real engines,
 * found as in {@link VerifyingToolsTest}. Every test checks that no dialog was shown and no exception escaped, and that
 * the net and its queries are as they were (their saved form).
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class CheckBoundednessToolTest {
    private static final List<Throwable> UNCAUGHT = Collections.synchronizedList(new ArrayList<>());
    private Thread.UncaughtExceptionHandler previousHandler;

    private PetriNetTab tab;
    private String savedBefore;
    private final Map<String, Tool> tools = new HashMap<>();

    @BeforeEach
    void catchUncaught() throws Exception {
        stopActiveRun(); // a run of another test class must not block these tests
        UNCAUGHT.clear();
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> UNCAUGHT.add(e));
    }

    @AfterEach
    void noDialogsAndTheNetUnchanged() throws Exception {
        stopActiveRun();
        TestTabs.runOnEdt(() -> { }); // let queued EDT work (indicator) run
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        assertEquals(List.of(), UNCAUGHT, "no exception (e.g. HeadlessException from a dialog) may escape on any thread");
        for (Window w : Window.getWindows()) {
            assertFalse(w instanceof Dialog && w.isVisible(), "no dialog may be shown: " + w);
        }
        if (tab != null) {
            assertEquals(savedBefore, saved(tab), "the net and its queries are unchanged");
            assertFalse(tab.getNetChanged());
        }
    }

    private static void stopActiveRun() throws Exception {
        for (var run : VerificationRunner.active().stream().toList()) {
            TestTabs.runOnEdt(() -> VerificationRunner.stop(run));
            run.await(10_000);
        }
    }

    private static String saved(PetriNetTab tab) throws Exception {
        return TestTabs.onEdt(() -> TestTabs.snapshot(tab) + NetDocument.fromTab(tab).toXml());
    }

    private void open(String example) throws Exception {
        tab = TestTabs.load(example);
        savedBefore = saved(tab);
        var workspace = TestTabs.workspace(tab);
        for (Tool t : VerifyingTools.all(workspace, new VerificationRunner(workspace))) tools.put(t.name(), t);
    }

    private String call(String tool, Object... keyValues) throws ToolException {
        Map<String, Object> args = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) args.put((String) keyValues[i], keyValues[i + 1]);
        String text = tools.get(tool).handler().call(args).text();
        assertFalse(text.contains("HeadlessException"), text);
        return text;
    }

    private String refusal(String tool, Object... keyValues) {
        return assertThrows(ToolException.class, () -> call(tool, keyValues)).getMessage();
    }

    private TAPNQuery query(String name) throws Exception {
        return TestTabs.onEdt(() -> {
            for (TAPNQuery q : tab.queries()) if (q.getName().equals(name)) return q;
            throw new AssertionError("no query " + name);
        });
    }

    private String uid(TAPNQuery q) throws Exception {
        return TestTabs.onEdt(() -> IdSource.forNetwork(tab.network()).ofQuery(q));
    }

    private static String runId(String answer) {
        var m = java.util.regex.Pattern.compile("Run (r\\d+):").matcher(answer);
        assertTrue(m.find(), answer);
        return m.group(1);
    }

    /** The check's answer once it has finished. */
    private String toTheEnd(String answer) throws ToolException {
        while (answer.contains(": still running.")) {
            answer = call("getVerificationResults", "runId", runId(answer), "waitSeconds", (long) VerifyingTools.MAX_WAIT_SECONDS);
        }
        return answer;
    }

    // ---- without an engine ----

    @Test
    void checkBoundednessIsAVerifyingToolOnTheEngineThread() throws Exception {
        open("home-construction.tapn");
        var tool = tools.get("checkBoundedness");
        assertEquals(VerifyingTools.GROUP, tool.group());
        assertEquals(ThreadMark.ENGINE, tool.mark());
        for (String option : List.of("extraTokens", "query", "waitSeconds")) {
            assertTrue(tool.inputSchemaJson().contains("\"" + option + "\""), option);
        }
        assertTrue(tool.description().contains("setQueryOptions"));
        assertTrue(ToolCatalog.instructions().contains("checkBoundedness"));
    }

    @Test
    void badExtraTokensAreRefused() throws Exception {
        open("home-construction.tapn");
        assertEquals("extraTokens must be an integer ≥ 0, not -1.", refusal("checkBoundedness", "extraTokens", -1L));
        assertEquals("extraTokens must be an integer ≥ 0, not 2.5.", refusal("checkBoundedness", "extraTokens", 2.5));
        assertEquals("extraTokens must be an integer ≥ 0, not four.", refusal("checkBoundedness", "extraTokens", "four"));
        assertTrue(VerificationRunner.active().isEmpty(), "no run started");
    }

    @Test
    void anUnknownQueryIsRefused() throws Exception {
        open("home-construction.tapn");
        String refused = refusal("checkBoundedness", "query", "q999");
        assertTrue(refused.startsWith("Net: home-construction.tapn\n"), refused);
        assertTrue(refused.contains("There is no query with id `q999`. The queries are q"), refused);
        assertTrue(refused.contains(" \"Finish two constructions\", q"), refused);
        String byName = refusal("checkBoundedness", "query", "Nope");
        assertTrue(byName.contains("There is no query `Nope`. The queries are q"), byName);
        assertTrue(byName.contains(" \"Finish two constructions\", q"), byName);
        assertTrue(VerificationRunner.active().isEmpty(), "no run started");
    }

    @Test
    void aStochasticNetIsRefused() throws Exception {
        open("euler-number.tapn");
        assertEquals("Net: euler-number.tapn\nTAPAAL has no boundedness check for stochastic nets (the query dialog hides it for them).",
            refusal("checkBoundedness"));
        assertTrue(VerificationRunner.active().isEmpty(), "no run started");
    }

    @Test
    void aQueryWithRawOptionsIsRefused() throws Exception {
        open("home-construction.tapn");
        TAPNQuery q = query("Soundness");
        TestTabs.runOnEdt(() -> q.setRawVerification(true));
        savedBefore = saved(tab);
        String refused = refusal("checkBoundedness", "query", uid(q));
        assertTrue(refused.startsWith("Net: home-construction.tapn\n" + uid(q) + " uses raw verification options"), refused);
        assertTrue(VerificationRunner.active().isEmpty(), "no run started");
    }

    // ---- with the engines ----

    @Test
    @Tag("engine")
    void aBoundedNetWithTooFewAndEnoughExtraTokens() throws Exception {
        VerifyingToolsTest.useEngines();
        open("home-construction.tapn"); // 2 tokens, at most 12

        String few = toTheEnd(call("checkBoundedness", "extraTokens", 4L, "waitSeconds", 55L));
        assertTrue(few.startsWith("Net: home-construction.tapn\nRun r"), few);
        assertTrue(few.contains(": boundedness check of home-construction.tapn with 4 extra tokens (verifypn): finished in "), few);
        assertTrue(few.contains("The net is not bounded with 4 extra tokens: it is unbounded, or needs more extra tokens for an "
            + "exact answer."), few);
        assertTrue(few.contains("check again with more extra tokens"), few);

        String enough = toTheEnd(call("checkBoundedness", "extraTokens", 20L, "waitSeconds", 55L));
        assertTrue(enough.contains("with 20 extra tokens (verifypn): finished in "), enough);
        assertTrue(enough.contains("The net is bounded: at most 12 tokens are ever in it (2 now), so 10 extra tokens are enough "
            + "for exact verification."), enough);
        assertTrue(enough.contains("No query was changed"), enough);
        assertFalse(VerificationRunner.isRunningOn(tab));
    }

    @Test
    @Tag("engine")
    void anUnboundedNetIsNotBounded() throws Exception {
        VerifyingToolsTest.useEngines();
        open("producer-consumer.tapn");
        String answer = toTheEnd(call("checkBoundedness", "waitSeconds", 55L));
        assertTrue(answer.contains(": boundedness check of producer-consumer.tapn with 4 extra tokens (verifytapn): finished in "), answer);
        assertTrue(answer.contains("The net is not bounded with 4 extra tokens"), answer);
        // getVerificationResults answers the same
        String again = call("getVerificationResults", "runId", runId(answer), "waitSeconds", 0L);
        assertTrue(again.contains("The net is not bounded with 4 extra tokens"), again);
    }

    @Test
    @Tag("engine")
    void theQueryGivesTheDefaultExtraTokensAndIsNotChanged() throws Exception {
        VerifyingToolsTest.useEngines();
        open("home-construction.tapn");
        TAPNQuery ltl = query("Guaranteed Termination"); // LTL, 10 extra tokens
        String q = uid(ltl);
        assertEquals(TAPNQuery.QueryCategory.LTL, ltl.getCategory());

        String answer = toTheEnd(call("checkBoundedness", "query", q, "waitSeconds", 55L));
        assertTrue(answer.contains("with 10 extra tokens (verifypn)"), answer);
        assertTrue(answer.contains("so 10 extra tokens are enough for exact verification. " + q + " uses 10 extra tokens, which is enough."), answer);
        assertEquals(TAPNQuery.QueryCategory.LTL, ltl.getCategory(), "the query's category is not changed");
        assertEquals(10, ltl.getCapacity());

        String fewer = toTheEnd(call("checkBoundedness", "query", q, "extraTokens", 4L, "waitSeconds", 55L));
        assertTrue(fewer.contains("with 4 extra tokens (verifypn)"), fewer);
        assertTrue(fewer.contains(q + " uses 10 extra tokens; check with that many"), fewer);

        String more = toTheEnd(call("checkBoundedness", "query", uid(query("Soundness")), "extraTokens", 30L, "waitSeconds", 55L));
        assertTrue(more.contains(uid(query("Soundness")) + " uses 12 extra tokens, which is enough."), more);
        assertEquals(TAPNQuery.QueryCategory.LTL, ltl.getCategory());

        // without a query, the dialog's 4
        String plain = toTheEnd(call("checkBoundedness", "waitSeconds", 55L));
        assertTrue(plain.contains("with 4 extra tokens (verifypn)"), plain);
        assertFalse(plain.contains(" uses "), plain);
    }

    @Test
    @Tag("engine")
    void aRunningCheckBlocksEditsAndOtherRunsAndStops() throws Exception {
        VerifyingToolsTest.useEngines();
        open("cpn-packet.tapn"); // slow with many extra tokens
        String first = call("checkBoundedness", "extraTokens", 40L, "waitSeconds", 0L);
        String id = runId(first);
        String stopped;
        if (first.contains(": still running.")) {
            if (VerificationRunner.isRunningOn(tab)) {
                ToolException edit = assertThrows(ToolException.class, () -> TestTabs.onEdt(() -> EditTransaction.run(tab, tx -> tx.changed("nothing"))));
                assertTrue(edit.getMessage().endsWith(EditTransaction.VERIFYING), edit.getMessage());
                String busy = refusal("checkBoundedness");
                assertTrue(busy.contains("Run " + id + " is still checking boundedness of cpn-packet.tapn; only one agent run goes at a time."), busy);
            }
            stopped = call("stopVerification", "runId", id);
        } else {
            stopped = call("stopVerification", "runId", id);
        }
        // stopped, or it had finished before the stop came
        assertTrue(stopped.contains("Stopped run " + id + ".") && stopped.contains(": stopped.")
            || stopped.contains("Run " + id + " had already finished; nothing was stopped."), stopped);
        assertFalse(VerificationRunner.isRunningOn(tab));
        long deadline = System.currentTimeMillis() + 10_000;
        while (VerificationRunner.active().isPresent() && System.currentTimeMillis() < deadline) Thread.sleep(50);
        assertTrue(VerificationRunner.active().isEmpty());
    }
}
