package net.tapaal.mcp.verify;

import dk.aau.cs.translations.ReductionOption;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.Workspace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Dialog;
import java.awt.Window;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * batchVerify (TAPAAL's batch processing as an agent run): the inputs and refusals without engines, a run that needs
 * no engine, and (tag "engine") a run of two example nets with the engines.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class BatchVerifyingTest {
    private static final List<Throwable> UNCAUGHT = Collections.synchronizedList(new ArrayList<>());
    private Thread.UncaughtExceptionHandler previousHandler;

    @BeforeEach
    void setUp() throws Exception {
        stopActiveRuns();
        UNCAUGHT.clear();
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> UNCAUGHT.add(e));
    }

    @AfterEach
    void noDialogs() throws Exception {
        stopActiveRuns();
        VerificationRunner.forgetRunsForTests(); // a batch as the latest run must not change other tests' answers
        TestTabs.runOnEdt(() -> { });
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        assertEquals(List.of(), UNCAUGHT, "no exception (e.g. HeadlessException from a dialog) may escape on any thread");
        for (Window w : Window.getWindows()) {
            assertFalse(w instanceof Dialog && w.isVisible(), "no dialog may be shown: " + w);
        }
    }

    private static void stopActiveRuns() throws Exception {
        for (var run : VerificationRunner.active().stream().toList()) {
            TestTabs.runOnEdt(() -> VerificationRunner.stop(run));
            run.await(10_000);
        }
    }

    private static File example(String name) {
        return new File("src/main/resources/Example nets/" + name).getAbsoluteFile();
    }

    /** The catalog's tools with no net open, called as the server calls them, the arguments checked against the schema. */
    @SuppressWarnings("unchecked")
    private static ToolResult call(String tool, String json) throws Exception {
        Tool t = ToolCatalog.build(new NoNet()).get(tool);
        Map<String, Object> args = (Map<String, Object>) Json.parse(json);
        assertEquals(List.of(), JsonSchema.validateArguments((Map<String, Object>) Json.parse(t.inputSchemaJson()), args));
        ToolResult result = t.handler().call(args);
        assertFalse(result.text().contains("HeadlessException"), result.text());
        return result;
    }

    private static String json(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String refused(Map<String, Object> args) {
        return assertThrows(ToolException.class, () -> BatchVerifying.batch(args)).getMessage();
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @Test
    void theFilesAreCheckedAsTheDialogTakesThem(@TempDir Path dir) throws Exception {
        String intro = example("intro-example.tapn").getPath();
        assertTrue(refused(args()).contains("paths is missing"));
        assertTrue(refused(args("paths", List.of("intro-example.tapn"))).contains("is not absolute"));
        assertTrue(refused(args("paths", List.of(dir.resolve("none.tapn").toString()))).contains("There is no file"));
        assertTrue(refused(args("paths", List.of(dir.toString()))).contains("is a folder; TAPAAL's batch processing takes model files"));
        Path text = Files.writeString(dir.resolve("notes.txt"), "x");
        assertTrue(refused(args("paths", List.of(text.toString()))).contains("is not a .tapn or .xml file"));
        Path big = dir.resolve("big.tapn");
        try (RandomAccessFile f = new RandomAccessFile(big.toFile(), "rw")) {
            f.setLength(BatchVerifying.MAX_FILE_BYTES + 1);
        }
        assertTrue(refused(args("paths", List.of(big.toString()))).contains("more than the " + BatchVerifying.MAX_FILE_BYTES));
        List<String> many = Collections.nCopies(BatchVerifying.MAX_FILES + 1, intro);
        assertTrue(refused(args("paths", many)).contains("at most " + BatchVerifying.MAX_FILES));

        // a file is listed once, as in the dialog, also under another path
        File introFile = new File(intro);
        String other = introFile.getParentFile().getPath() + "/../" + introFile.getParentFile().getName() + "/" + introFile.getName();
        AgentBatch batch = BatchVerifying.batch(args("paths", List.of(intro, intro, other)));
        assertEquals(List.of(introFile.toPath().toRealPath().toFile()), batch.files);
    }

    @Test
    void theOptionsMirrorTheDialogsTableAndItsDefaults() throws Exception {
        String intro = example("intro-example.tapn").getPath();
        AgentBatch defaults = BatchVerifying.batch(args("paths", List.of(intro)));
        assertEquals(List.of(new AgentBatch.Option(0, "Default", true, null)), defaults.options);
        assertNull(defaults.timeoutSeconds, "the dialog's default: no timeout");
        assertNull(defaults.memoryMb, "the dialog's default: no memory limit");

        AgentBatch rows = BatchVerifying.batch(args("paths", List.of(intro), "timeoutSeconds", 30L, "memoryLimitMb", 2048L, "options", List.of(
            Map.of("options", "-s DFS -r 1", "engine", "VerifyPN"),
            Map.of("options", "default", "keepKBound", false, "engine", "VerifyDTAPN"),
            Map.of("engine", "VerifyTAPN"))));
        assertEquals(List.of(new AgentBatch.Option(0, "-s DFS -r 1", true, ReductionOption.VerifyPN),
            new AgentBatch.Option(1, "default", false, ReductionOption.VerifyDTAPN),
            new AgentBatch.Option(2, "Default", true, ReductionOption.VerifyTAPN)), rows.options);
        assertEquals(30, rows.timeoutSeconds);
        assertEquals(2048, rows.memoryMb);

        assertTrue(refused(args("paths", List.of(intro), "timeoutSeconds", 4L)).contains("timeoutSeconds must be from 5"));
        assertTrue(refused(args("paths", List.of(intro), "memoryLimitMb", 0L)).contains("memoryLimitMb must be from 1"));
        assertTrue(refused(args("paths", List.of(intro), "timeoutSeconds", 2.5)).contains("whole number"));
        assertTrue(refused(args("paths", List.of(intro), "options", List.of(Map.of("engine", "UPPAAL")))).contains("engine must be Default, VerifyPN"));
        assertTrue(refused(args("paths", List.of(intro), "options", List.of(Map.of("options", " ")))).contains("options is empty"));
        assertTrue(refused(args("paths", List.of(intro), "options", List.of(Map.of("speed", "fast")))).contains("`speed` is not a field"));
        for (String writing : List.of("--write-reduced out.pnml", "-s DFS --write-simplified=q.xml", "--strategy-output s.txt",
            "--write-unfolded-net x")) {
            String refusal = refused(args("paths", List.of(intro), "options", List.of(Map.of("options", writing, "engine", "VerifyPN"))));
            assertTrue(refusal.contains("makes the engine write a file"), refusal);
        }
        assertTrue(refused(args("paths", List.of(intro), "options", Collections.nCopies(BatchVerifying.MAX_OPTIONS + 1, Map.of())))
            .contains("at most " + BatchVerifying.MAX_OPTIONS));
    }

    @Test
    void aBatchRunsWithNoNetOpenAndReportsAModelItCannotLoad(@TempDir Path dir) throws Exception {
        Path broken = Files.writeString(dir.resolve("broken.tapn"), "<pnml>not a net", StandardCharsets.UTF_8);
        long modified = Files.getLastModifiedTime(broken).toMillis();
        ToolResult started = call("batchVerify", "{\"paths\": [" + json(broken.toString()) + "], \"waitSeconds\": 30}");
        String text = started.text();
        assertFalse(started.isError(), text);
        assertTrue(text.matches("(?s)Run r\\d+: batch processing of 1 model file \\(broken.tapn\\); 1 option row, no timeout, "
            + "no memory limit: finished in .*"), text);
        assertTrue(text.contains("Options: 0 = Default, engine Default.\n"), text);
        // as TAPAAL's batch, which lists no row for a file it cannot read as a net
        assertTrue(text.contains("No results.\nNote: no results for broken.tapn: TAPAAL could not read it as a net, or it has no queries.\n"), text);
        assertTrue(text.endsWith("The results are not saved anywhere; the model files are unchanged, and the engines' input "
            + "files in the temporary folder were removed.\n"), text);
        String runId = text.substring(4, text.indexOf(':'));

        // its results again, and stopping it, with no net open
        String again = call("getVerificationResults", "{\"runId\": \"" + runId + "\", \"waitSeconds\": 0}").text();
        assertTrue(again.contains("no results for broken.tapn"), again);
        String stop = call("stopVerification", "{\"runId\": \"" + runId + "\"}").text();
        assertTrue(stop.startsWith("Run " + runId + " had already finished; nothing was stopped.\n"), stop);
        // other runs still need a net
        ToolException noNet = assertThrows(ToolException.class, () -> call("verifyQueries", "{}"));
        assertTrue(noNet.getMessage().startsWith("No net is open"), noNet.getMessage());

        assertEquals(modified, Files.getLastModifiedTime(broken).toMillis());
        try (Stream<Path> listing = Files.list(dir)) {
            assertEquals(List.of(broken), listing.toList(), "nothing is written next to the model");
        }
    }

    /** In TAPAAL's chat, a batch run is the conversation's that started it: another one can neither read nor stop it. */
    @Test
    void aBatchRunIsItsConversations(@TempDir Path dir) throws Exception {
        Path broken = Files.writeString(dir.resolve("broken.tapn"), "<pnml>not a net", StandardCharsets.UTF_8);
        String mine = "BatchOwnerConversation01", other = "BatchOtherConversation01";
        String text = net.tapaal.mcp.tools.OnEdt.inConversation(mine,
            () -> call("batchVerify", "{\"paths\": [" + json(broken.toString()) + "], \"waitSeconds\": 30}").text());
        String runId = text.substring(4, text.indexOf(':'));

        for (String tool : List.of("getVerificationResults", "stopVerification")) {
            ToolException refused = assertThrows(ToolException.class, () -> net.tapaal.mcp.tools.OnEdt.inConversation(other,
                () -> call(tool, "{\"runId\": \"" + runId + "\"}")), tool);
            assertTrue(refused.getMessage().contains("Run " + runId + " is a batch run of another agent"), refused.getMessage());
        }
        ToolException none = assertThrows(ToolException.class, () -> net.tapaal.mcp.tools.OnEdt.inConversation(other,
            () -> call("getVerificationResults", "{}")));
        assertTrue(none.getMessage().contains("No verification has been run on your net yet"), "not another's latest run: " + none.getMessage());

        String own = net.tapaal.mcp.tools.OnEdt.inConversation(mine, () -> call("getVerificationResults", "{\"waitSeconds\": 0}").text());
        assertTrue(own.startsWith("Run " + runId + ": batch processing"), "without an id, its own batch run: " + own);
        ToolException finished = assertThrows(ToolException.class, () -> net.tapaal.mcp.tools.OnEdt.inConversation(mine,
            () -> call("stopVerification", "{}")));
        assertTrue(finished.getMessage().contains("its latest run, " + runId + ", has finished"), finished.getMessage());
        assertTrue(call("getVerificationResults", "{\"runId\": \"" + runId + "\", \"waitSeconds\": 0}").text().contains(runId),
            "outside the chat (terminal agents), as before");
    }

    @Test
    void filesOfTheSameNameAreToldApartByTheirFolder(@TempDir Path dir) throws Exception {
        Path a = Files.createDirectories(dir.resolve("a"));
        Path b = Files.createDirectories(dir.resolve("b"));
        Path first = Files.writeString(a.resolve("same.tapn"), "not a net");
        Path second = Files.writeString(b.resolve("same.tapn"), "not a net");
        String text = call("batchVerify", "{\"paths\": [" + json(first.toString()) + ", " + json(second.toString()) + "], \"waitSeconds\": 30}").text();
        assertTrue(text.contains("Note: no results for " + Path.of("a", "same.tapn")) && text.contains("Note: no results for "
            + Path.of("b", "same.tapn")), text);
    }

    @Test
    void theShortestEndOfThePathTellsFilesApart() {
        File x = new File("/m/one/models/net.tapn"), y = new File("/m/two/models/net.tapn"), z = new File("/m/two/other/net.tapn");
        File w = new File("/m/two/other/lone.tapn");
        AgentBatch b = new AgentBatch(List.of(x, y, z, w), List.of(new AgentBatch.Option(0, "Default", true, null)), null, null);
        assertEquals(Path.of("one", "models", "net.tapn").toString(), BatchVerifying.label(b, x));
        assertEquals(Path.of("two", "models", "net.tapn").toString(), BatchVerifying.label(b, y));
        assertEquals(Path.of("other", "net.tapn").toString(), BatchVerifying.label(b, z));
        assertEquals("lone.tapn", BatchVerifying.label(b, w));
    }

    @Test
    void aQueryWhoseOwnRawOptionsWriteAFileIsSkipped() throws Exception {
        pipe.gui.petrinet.PetriNetTab tab = TestTabs.load("intro-example.tapn");
        var query = TestTabs.onEdt(() -> tab.queries().iterator().next());
        assertNull(AgentBatch.rawOptionsRefusal(query, "Default"));
        query.setRawVerification(true);
        query.setRawVerificationPrompt("--k-bound 10 --strat /tmp/strategy.txt");
        String reason = AgentBatch.rawOptionsRefusal(query, "Default");
        assertEquals("the agent tools do not run it: the raw verification options contain --strat, which can make the engine "
            + "write a file; the agent tools never write files", reason);
        assertNull(AgentBatch.rawOptionsRefusal(query, "-s DFS"), "a row's own options replace the query's");
        assertNotNull(AgentBatch.rawOptionsRefusal(query, "--write-reduced x"));
    }

    @Test
    @Tag("engine")
    void theEnginesInputFilesAreRemoved() throws Exception {
        VerifyingToolsTest.useEngines();
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        java.util.Set<Path> before = engineFiles(tmp);
        File intro = example("intro-example.tapn");
        File locking = example("two-phase-locking.tapn");
        String text = call("batchVerify", "{\"paths\": [" + json(intro.getPath()) + ", " + json(locking.getPath()) + "], "
            + "\"waitSeconds\": 55}").text();
        assertTrue(text.contains(": finished in "), text);
        java.util.Set<Path> after = engineFiles(tmp);
        after.removeAll(before);
        assertEquals(java.util.Set.of(), after, "the batch's engine files are removed");

        // and those of verifyQueries
        pipe.gui.petrinet.PetriNetTab tab = TestTabs.load("two-phase-locking.tapn");
        Tool verify = ToolCatalog.build(TestTabs.workspace(tab)).get("verifyQueries");
        String verified = verify.handler().call(Map.of("waitSeconds", 55L)).text();
        assertFalse(verified.contains("still running"), verified);
        after = engineFiles(tmp);
        after.removeAll(before);
        assertEquals(java.util.Set.of(), after, "verifyQueries' engine files are removed");
    }

    /** TAPAAL's engine input files in {@code tmp}: the exported model and queries, and unfolded nets. */
    private static java.util.Set<Path> engineFiles(Path tmp) throws Exception {
        try (Stream<Path> listing = Files.list(tmp)) {
            return listing.filter(p -> {
                String n = p.getFileName().toString();
                return n.startsWith("verifyta") || n.startsWith("unfolded-") || n.startsWith("unfoldedQueries-");
            }).collect(java.util.stream.Collectors.toCollection(java.util.HashSet::new));
        }
    }

    @Test
    @Tag("engine")
    void twoExampleNetsWithTheEngines() throws Exception {
        VerifyingToolsTest.useEngines();
        File intro = example("intro-example.tapn");
        File locking = example("two-phase-locking.tapn");
        String text = call("batchVerify", "{\"paths\": [" + json(intro.getPath()) + ", " + json(locking.getPath()) + "], "
            + "\"timeoutSeconds\": 60, \"waitSeconds\": 55}").text();
        String runId = text.substring(4, text.indexOf(':'));
        for (int i = 0; i < 10 && text.contains("still running"); i++) {
            text = call("getVerificationResults", "{\"runId\": \"" + runId + "\", \"waitSeconds\": 30}").text();
        }
        assertTrue(text.contains("batch processing of 2 model files (intro-example.tapn, two-phase-locking.tapn)"), text);
        assertTrue(text.contains(": finished in "), text);
        assertTrue(text.contains("0 | intro-example.tapn | Target Reachable | Satisfied | "), text);
        assertTrue(text.contains("0 | two-phase-locking.tapn | lock_A_and_B_free | "), text);
        assertTrue(text.contains("0 | two-phase-locking.tapn | Deadlock freedom | "), text);
        long rows = text.lines().filter(l -> l.startsWith("0 | ")).count();
        assertEquals(5, rows, text);
        assertFalse(text.contains("Error"), text);
    }

    /** A workspace with no net open. */
    private static final class NoNet implements Workspace {
        @Override public net.tapaal.mcp.model.NetDocument selected() throws ToolException {
            throw new ToolException(net.tapaal.mcp.tools.reading.ReadingTools.NO_NET);
        }
        @Override public net.tapaal.mcp.model.IdSource ids(net.tapaal.mcp.model.NetDocument doc) { return null; }
        @Override public EditorContext context() throws ToolException {
            throw new ToolException(net.tapaal.mcp.tools.reading.ReadingTools.NO_NET);
        }
    }
}
