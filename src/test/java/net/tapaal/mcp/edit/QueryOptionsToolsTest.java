package net.tapaal.mcp.edit;

import dk.aau.cs.io.TimedArcPetriNetNetworkWriter;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.SMCSettings;
import dk.aau.cs.verification.SMCTraceType;
import net.tapaal.gui.petrinet.verification.InclusionPlaces;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.NodeList;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import static net.tapaal.mcp.edit.EditQueriesTest.assertRefused;
import static net.tapaal.mcp.edit.EditQueriesTest.call;
import static net.tapaal.mcp.edit.EditQueriesTest.query;
import static org.junit.jupiter.api.Assertions.*;

/** getQueryOptions and setQueryOptions on real tabs of the example nets, headless. */
class QueryOptionsToolsTest {

    private static String options(PetriNetTab tab, String query) throws Exception {
        ToolResult result = call(tab, "getQueryOptions", "{\"query\": \"" + query + "\"}");
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static String set(PetriNetTab tab, String query, String optionsJson) throws Exception {
        ToolResult result = call(tab, "setQueryOptions", "{\"query\": \"" + query + "\", \"options\": " + optionsJson + "}");
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static String refused(PetriNetTab tab, String query, String optionsJson) throws Exception {
        return assertRefused(tab, "setQueryOptions", "{\"query\": \"" + query + "\", \"options\": " + optionsJson + "}");
    }

    private static void add(PetriNetTab tab, String operationJson) throws Exception {
        ToolResult result = call(tab, "editQueries", "{\"operations\": [" + operationJson + "]}");
        assertFalse(result.isError(), result.text());
    }

    /** traceNet is kept while an engine without it is chosen, as the dialog's radio buttons keep it, and saved as chosen. */
    @org.junit.jupiter.api.Test
    void theTraceNetChoiceSurvivesAnEngineWithoutIt(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        PetriNetTab tab = TestTabs.load("referendum-timed-colored.tapn");
        TestTabs.runOnEdt(() -> {
            assertTrue(options(tab, "Six voted no").contains("traceNet: original ("), options(tab, "Six voted no"));
            set(tab, "Six voted no", "{\"engine\": \"verifytapn\"}");
            String without = options(tab, "Six voted no");
            assertTrue(without.contains("traceNet: original (fixed: not available with verifytapn"), without);
        });
        java.io.File file = dir.resolve("saved.tapn").toFile();
        assertTrue(TestTabs.onEdt(() -> tab.writeNetToFile(file)));
        assertTrue(java.nio.file.Files.readString(file.toPath()).contains("traceInOriginalNet=\"true\""),
            "the choice is saved as it is (verifytapn ignores it), so it applies again after a reload");
        TestTabs.runOnEdt(() -> {
            set(tab, "Six voted no", "{\"engine\": \"verifydtapn\"}");
            String back = options(tab, "Six voted no");
            assertTrue(back.contains("traceNet: original (original | unfolded"), "the choice again: " + back);
        });
    }

    /** The option keys getQueryOptions lists (raw-unused ones included). */
    private static List<String> keys(String answer) {
        List<String> keys = new ArrayList<>();
        for (String line : answer.split("\n")) {
            int colon = line.indexOf(": ");
            if (colon > 0 && !line.startsWith("Net") && !line.startsWith("Query") && !line.startsWith("Not used")) keys.add(line.substring(0, colon));
        }
        return keys;
    }

    private static void assertHas(List<String> keys, String... expected) {
        for (String key : expected) assertTrue(keys.contains(key), key + " missing in " + keys);
    }

    private static void assertHasNot(List<String> keys, String... unexpected) {
        for (String key : unexpected) assertFalse(keys.contains(key), key + " listed in " + keys);
    }

    // ---------------------------------------------------------------- getQueryOptions

    @Test
    void listsOnlyTheOptionsOfTheNetTypeQueryAndEngine() throws Exception {
        PetriNetTab timed = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = options(timed, "Target Reachable");
            assertTrue(answer.startsWith("Net: intro-example"), answer);
            var missing = assertThrows(net.tapaal.mcp.tools.ToolException.class, () -> call(timed, "getQueryOptions", "{\"query\": \"Nope\"}"));
            assertTrue(missing.getMessage().startsWith("Net: intro-example") && missing.getMessage().contains("no query `Nope`"), missing.getMessage());
            assertTrue(answer.contains("engine: verifydtapn (verifydtapn | combi"), answer);
            assertTrue(answer.contains("; combi is an UPPAAL engine (not run by verifyQueries)"), answer);
            assertTrue(answer.contains("symmetry: on (fixed: not settable with verifydtapn)"), answer);
            assertTrue(answer.contains("trace: some (none | some | fastest)"), answer);
            List<String> keys = keys(answer);
            assertHas(keys, "engine", "raw", "trace", "search", "capacity", "approximation", "symmetry", "skeleton", "timeDarts", "stubborn", "gcd", "pTrie");
            assertHasNot(keys, "explicit", "siphonTrap", "tar", "partitioning", "traceNet", "smc.type", "discreteInclusion", "approximationDenominator");
            // the discrete-engine options go away with another engine
            set(timed, "Target Reachable", "{\"engine\": \"combi\"}");
            assertHasNot(keys(options(timed, "Target Reachable")), "gcd", "pTrie", "timeDarts", "stubborn");
        });

        PetriNetTab untimed = TestTabs.load("ERK.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = options(untimed, "Absence of deadlock");
            assertTrue(answer.contains("(untimed net, CTL query)"), answer);
            assertTrue(answer.contains("engine: verifypn (fixed: the only engine for untimed nets)"), answer);
            List<String> keys = keys(answer);
            assertHas(keys, "trace", "search", "capacity", "netReductions", "queryReduction", "stubborn", "tar", "siphonTrap");
            assertHasNot(keys, "symmetry", "gcd", "approximation", "explicit", "partitioning", "tarjan", "smc.type", "timeDarts");
        });

        PetriNetTab coloredUntimed = TestTabs.load("referendum-colored.tapn");
        TestTabs.runOnEdt(() -> assertHas(keys(options(coloredUntimed, "Six voted no")),
            "explicit", "coloredReductions", "partitioning", "colorFixpoint", "symmetricVars", "traceNet"));

        PetriNetTab coloredTimed = TestTabs.load("cpn-packet.tapn");
        TestTabs.runOnEdt(() -> {
            List<String> keys = keys(options(coloredTimed, "Query"));
            assertHas(keys, "traceNet", "gcd", "approximation");
            assertHasNot(keys, "explicit", "partitioning", "siphonTrap");
        });

        PetriNetTab game = TestTabs.load("game-harddisk.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = options(game, "Never Fail");
            assertTrue(answer.contains("trace: none (fixed: games are verified without a trace)"), answer);
            assertTrue(answer.contains("search: dfs (bfs | dfs | random; heuristic: not for games)"), answer);
            assertTrue(answer.contains("approximation: none (fixed: not for games)"), answer);
        });

        PetriNetTab stochastic = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            List<String> quantitative = keys(options(stochastic, "Stays under capacity"));
            assertHas(quantitative, "engine", "smc.type", "smc.timeBound", "smc.stepBound", "smc.confidence", "smc.precision", "smc.seed", "smc.parallel");
            assertHasNot(quantitative, "trace", "search", "capacity", "symmetry", "smc.falsePositives", "smc.traces");
            List<String> simulate = keys(options(stochastic, "Overflow trace"));
            assertHas(simulate, "smc.traces", "smc.traceType");
            assertHasNot(simulate, "smc.confidence", "smc.falsePositives");
        });
    }

    // ---------------------------------------------------------------- setQueryOptions

    @Test
    void aChangeIsOneUndoStepAndUndoRestoresTheOptionsExactly() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            UndoManager undo = tab.getUndoManager();
            TAPNQuery q = query(tab, "Target Reachable");
            SetQueriesCommand.Options before = SetQueriesCommand.Options.of(q);
            int steps = undo.undoableCount();

            String answer = set(tab, "Target Reachable", "{\"search\": \"dfs\", \"capacity\": 7, \"gcd\": false, \"approximation\": \"under\", \"approximationDenominator\": 5}");
            assertTrue(answer.contains("Changed query q"), answer);
            assertTrue(answer.contains("search bfs → dfs"), answer);
            assertTrue(answer.contains("capacity 3 → 7"), answer);
            assertTrue(answer.contains("gcd on → off"), answer);
            assertTrue(answer.contains("approximation none → under"), answer);
            assertTrue(answer.contains("approximationDenominator 2 → 5") || before.more().denominator() == 5, answer);
            assertEquals(steps + 1, undo.undoableCount());
            SetQueriesCommand.Options after = SetQueriesCommand.Options.of(q);
            assertEquals(TAPNQuery.SearchOption.DFS, q.getSearchOption());
            assertEquals(7, q.getCapacity());
            assertEquals(7, q.getOldCapacity());
            assertFalse(q.useGCD());
            assertTrue(q.isUnderApproximationEnabled());
            assertEquals(5, q.approximationDenominator());

            undo.undo();
            assertEquals(before, SetQueriesCommand.Options.of(q));
            undo.redo();
            assertEquals(after, SetQueriesCommand.Options.of(q));
            undo.undo();

            // setting what is there already changes nothing and adds no undo step
            String same = set(tab, "Target Reachable", "{\"search\": \"bfs\"}");
            assertTrue(same.contains("already had these options"), same);
            assertEquals(steps, undo.undoableCount());
        });
    }

    @Test
    void unknownKeysInvalidValuesAndFixedOptionsAreRefusedWithTheChoices() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String unknown = refused(tab, "Target Reachable", "{\"foo\": 1}");
            assertTrue(unknown.contains("`foo` is not an option") && unknown.contains("engine, raw, trace, search"), unknown);
            String value = refused(tab, "Target Reachable", "{\"search\": \"astar\"}");
            assertTrue(value.contains("`search` cannot be `astar`; it takes heuristic, bfs, dfs, random"), value);
            String engine = refused(tab, "Target Reachable", "{\"engine\": \"verifypn\"}");
            assertTrue(engine.contains("`engine` cannot be verifypn: verifypn does not support") && engine.contains("timed nets. The engines for this query, net and trace are verifydtapn, combi."), engine);
            String fixed = refused(tab, "Target Reachable", "{\"symmetry\": \"off\"}");
            assertTrue(fixed.contains("`symmetry` is on and cannot be changed now: not settable with verifydtapn"), fixed);
            String number = refused(tab, "Target Reachable", "{\"capacity\": -1}");
            assertTrue(number.contains("`capacity` must be integer ≥ 0"), number);
            String timeDarts = refused(tab, "Target Reachable", "{\"timeDarts\": true}");
            assertTrue(timeDarts.contains("not with urgent transitions"), timeDarts);
            String notApplicable = refused(tab, "Target Reachable", "{\"engine\": \"combi\", \"gcd\": \"off\"}");
            assertTrue(notApplicable.contains("`gcd` does not apply to query") && notApplicable.contains("after the other changes"), notApplicable);
            String smc = refused(tab, "Target Reachable", "{\"smc.confidence\": 0.9}");
            assertTrue(smc.contains("`smc.confidence` does not apply"), smc);
            // the dialog forces combi away when the trace is fastest
            String combination = refused(tab, "Target Reachable", "{\"engine\": \"combi\", \"trace\": \"fastest\"}");
            assertTrue(combination.contains("`engine` cannot be combi: combi does not support trace: fastest."), combination);
        });

        PetriNetTab stochastic = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            String bounds = refused(stochastic, "Stays under capacity", "{\"smc.timeBound\": \"unbounded\"}");
            assertTrue(bounds.contains("cannot be unbounded while smc.stepBound is unbounded"), bounds);
            String probability = refused(stochastic, "Stays under capacity", "{\"smc.confidence\": 1.5}");
            assertTrue(probability.contains("between 0 and 1"), probability);
        });
    }

    @Test
    void dependentOptionsChangeAsInTheDialog() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            // an UPPAAL engine with trace some unchecks symmetry reduction
            String combi = set(tab, "Target Reachable", "{\"engine\": \"combi\"}");
            assertTrue(combi.contains("engine verifydtapn → combi; symmetry on → off (not with over/under-approximation or trace: some on combi)"), combi);
            // fastest trace: combi does not support it, so the dialog selects the first engine that does; search is the engine's own
            String fastest = set(tab, "Target Reachable", "{\"trace\": \"fastest\"}");
            assertTrue(fastest.contains("trace some → fastest"), fastest);
            assertTrue(fastest.contains("engine combi → verifydtapn (only the engines that support this query, net and trace"), fastest);
            assertTrue(fastest.contains("search bfs → default (trace: fastest uses its own search)"), fastest);
            TAPNQuery q = query(tab, "Target Reachable");
            assertEquals(ReductionOption.VerifyDTAPN, q.getReductionOption());
            assertEquals(TAPNQuery.SearchOption.DEFAULT, q.getSearchOption());
            // leaving fastest: the dialog selects heuristic search again
            String some = set(tab, "Target Reachable", "{\"trace\": \"none\"}");
            assertTrue(some.contains("search default → heuristic"), some);
        });

        PetriNetTab coloredUntimed = TestTabs.load("referendum-colored.tapn");
        TestTabs.runOnEdt(() -> {
            // explicit search: heuristic is plain heuristic (not random heuristic), unfolding options are fixed
            String explicit = set(coloredUntimed, "Six voted no", "{\"explicit\": \"on\"}");
            assertTrue(explicit.contains("explicit off → on"), explicit);
            assertEquals(TAPNQuery.SearchOption.HEURISTIC, query(coloredUntimed, "Six voted no").getSearchOption());
            assertTrue(options(coloredUntimed, "Six voted no").contains("partitioning: off (fixed: not with explicit search)"));
            // trace some turns colored reductions off
            set(coloredUntimed, "Six voted no", "{\"explicit\": \"off\", \"coloredReductions\": \"on\"}");
            String trace = set(coloredUntimed, "Six voted no", "{\"trace\": \"some\"}");
            assertTrue(trace.contains("coloredReductions on → off (not with trace: some)"), trace);
            assertEquals(TAPNQuery.SearchOption.RANDOMHEURISTIC, query(coloredUntimed, "Six voted no").getSearchOption());
        });

        PetriNetTab untimed = TestTabs.load("ERK.tapn");
        TestTabs.runOnEdt(() -> {
            add(untimed, "{\"op\": \"add\", \"name\": \"Ltl\", \"category\": \"LTL\", \"text\": \"A F comp1.RKIP >= 1\"}");
            String ltl = options(untimed, "Ltl");
            assertTrue(ltl.contains("search: heuristic (heuristic | dfs | random; bfs: not for LTL queries)"), ltl);
            assertHas(keys(ltl), "tarjan");
            set(untimed, "Ltl", "{\"search\": \"random\"}");
            String noTarjan = set(untimed, "Ltl", "{\"tarjan\": \"off\", \"trace\": \"some\"}");
            assertTrue(noTarjan.contains("search random → heuristic"), noTarjan);
        });
    }

    @Test
    void rawOptionsOnANetWithAnOrphanTransitionShowNoDialog() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolResult orphan = call(tab, "editNet", "{\"operations\": [{\"op\": \"addTransition\", \"name\": \"Orphan\"}]}");
            assertFalse(orphan.isError(), orphan.text());
            // counting the tokens composes the net, which notes the orphan transition: not in a dialog (HeadlessException here)
            String on = set(tab, "Target Reachable", "{\"raw\": \"on\", \"rawOptions\": \"--k-bound 10\"}");
            assertTrue(on.contains("raw off → on"), on);
        });
        for (java.awt.Window w : java.awt.Window.getWindows()) assertFalse(w instanceof java.awt.Dialog && w.isVisible(), w.toString());
    }

    @Test
    void rawVerificationOptionsReplaceTheOthers() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TAPNQuery q = query(tab, "Target Reachable");
            SetQueriesCommand.Options before = SetQueriesCommand.Options.of(q);
            String missing = refused(tab, "Target Reachable", "{\"raw\": \"on\"}");
            assertTrue(missing.contains("raw: on needs rawOptions"), missing);

            String on = set(tab, "Target Reachable", "{\"raw\": \"on\", \"rawOptions\": \"--k-bound 10 --search-strategy DFS\"}");
            assertTrue(on.contains("raw off → on"), on);
            assertTrue(q.getRawVerification());
            assertEquals("--k-bound 10 --search-strategy DFS", q.getRawVerificationPrompt());
            int tokens = 10 - q.getCapacity();
            assertTrue(tokens > 0, "capacity " + q.getCapacity());
            assertEquals(3, q.getOldCapacity());

            String shown = options(tab, "Target Reachable");
            assertTrue(shown.contains("rawOptions: \"--k-bound 10 --search-strategy DFS\""), shown);
            assertTrue(shown.contains("Not used while raw is on (set raw: off to change them): engine verifydtapn, trace some, search bfs"), shown);
            String search = refused(tab, "Target Reachable", "{\"search\": \"dfs\"}");
            assertTrue(search.contains("not used while raw verification options are on"), search);

            String off = set(tab, "Target Reachable", "{\"raw\": \"off\", \"search\": \"dfs\"}");
            assertTrue(off.contains("raw on → off") && off.contains("search bfs → dfs") && off.contains("capacity " + (10 - tokens) + " → 3"), off);
            tab.getUndoManager().undo();
            tab.getUndoManager().undo();
            assertEquals(before, SetQueriesCommand.Options.of(q));
        });
    }

    // ---------------------------------------------------------------- saved like a dialog-made query

    private static String save(PetriNetTab tab, TAPNQuery query) throws Exception {
        TimedArcPetriNetNetworkWriter writer = new TimedArcPetriNetNetworkWriter(tab.network(), tab.allTemplates(), List.of(query),
            tab.network().constants(), tab.getLens());
        return writer.savePNML().toString(StandardCharsets.UTF_8);
    }

    /** The attributes of the saved query and of its child elements (smc), by element. */
    private static Map<String, String> saved(PetriNetTab tab, TAPNQuery query) throws Exception {
        String xml = save(tab, query);
        var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        Element element = (Element) document.getElementsByTagName("query").item(0);
        Map<String, String> attributes = new TreeMap<>();
        addAttributes(attributes, "query.", element);
        NodeList smc = element.getElementsByTagName("smc");
        if (smc.getLength() > 0) addAttributes(attributes, "smc.", (Element) smc.item(0));
        return attributes;
    }

    private static void addAttributes(Map<String, String> into, String prefix, Element element) {
        NamedNodeMap all = element.getAttributes();
        for (int j = 0; j < all.getLength(); j++) into.put(prefix + all.item(j).getNodeName(), all.item(j).getNodeValue());
    }

    /** As TAPAAL fills in what the dialog leaves unset when it opens the file (see NewQuery.loadedDefaults). */
    private static TAPNQuery loaded(TAPNQuery dialogMade, TAPNQuery agentMade) {
        dialogMade.setHashTableSize(TAPNQuery.HashTableSize.MB_16);
        dialogMade.setExtrapolationOption(TAPNQuery.ExtrapolationOption.AUTOMATIC);
        dialogMade.setCategory(agentMade.getCategory());
        return dialogMade;
    }

    @Test
    void optionsSetByTheAgentAreSavedLikeADialogMadeQuery() throws Exception {
        PetriNetTab timed = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            add(timed, "{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"AG IntroExample.P1 <= 2\"}");
            set(timed, "Agent", "{\"search\": \"dfs\", \"trace\": \"some\", \"capacity\": 7, \"gcd\": \"off\", \"pTrie\": \"off\", "
                + "\"stubborn\": \"off\", \"skeleton\": \"off\", \"approximation\": \"over\", \"approximationDenominator\": 3}");
            TAPNQuery made = query(timed, "Agent");
            // QueryDialog.getTimedQuery with these widget states
            TAPNQuery dialog = new TAPNQuery("Agent", 7, made.getProperty().copy(), TAPNQuery.TraceOption.SOME, TAPNQuery.SearchOption.DFS,
                ReductionOption.VerifyDTAPN, true, false, false, false, false, true, null, null, new InclusionPlaces(),
                true, false, 3, false, false, false, false, false, false, "");
            dialog.setOldCapacity(7);
            dialog.setUseStubbornReduction(false);
            dialog.setTraceInOriginalNet(false);
            dialog.setActive(made.isActive());
            assertEquals(saved(timed, loaded(dialog, made)), saved(timed, made));
        });

        PetriNetTab untimed = TestTabs.load("ERK.tapn");
        TestTabs.runOnEdt(() -> {
            add(untimed, "{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"EF comp1.RKIP >= 1\"}");
            set(untimed, "Agent", "{\"trace\": \"some\", \"search\": \"bfs\", \"capacity\": 2, \"siphonTrap\": \"on\", "
                + "\"stubborn\": \"off\", \"netReductions\": \"off\", \"queryReduction\": \"off\"}");
            TAPNQuery made = query(untimed, "Agent");
            // QueryDialog.getUntimedQuery with these widget states
            TAPNQuery dialog = new TAPNQuery("Agent", 2, made.getProperty().copy(), TAPNQuery.TraceOption.SOME, TAPNQuery.SearchOption.BFS,
                ReductionOption.VerifyPN, false, false, false, false, false, false, null, null, new InclusionPlaces(),
                false, false, 0, false, false, false, false, false, false, "");
            dialog.setCategory(TAPNQuery.QueryCategory.CTL);
            dialog.setUseSiphontrap(true);
            dialog.setUseQueryReduction(false);
            dialog.setUseStubbornReduction(false);
            dialog.setUseTarOption(false);
            dialog.setUseTarjan(true);
            dialog.setUseExplicitSearch(false);
            dialog.setTraceInOriginalNet(false);
            dialog.setActive(made.isActive());
            assertEquals(saved(untimed, loaded(dialog, made)), saved(untimed, made));
        });

        PetriNetTab stochastic = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            add(stochastic, "{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"F TAPN1.Store >= 3\"}");
            set(stochastic, "Agent", "{\"smc.type\": \"qualitative\", \"smc.falsePositives\": 0.05, \"smc.probability\": 0.7, "
                + "\"smc.seed\": 42, \"smc.parallel\": \"off\", \"smc.timeBound\": 50}");
            TAPNQuery made = query(stochastic, "Agent");
            // QueryDialog.getTimedQuery for a stochastic net with these widget states
            TAPNQuery dialog = new TAPNQuery("Agent", 4, made.getProperty().copy(), TAPNQuery.TraceOption.NONE, TAPNQuery.SearchOption.HEURISTIC,
                ReductionOption.VerifyDTAPN, true, false, false, true, false, true, null, null, new InclusionPlaces(),
                false, false, 2, false, false, false, false, false, false, "");
            dialog.setOldCapacity(4);
            dialog.setUseStubbornReduction(true);
            dialog.setTraceInOriginalNet(false);
            dialog.setCategory(TAPNQuery.QueryCategory.SMC);
            dialog.setParallel(false);
            SMCSettings settings = SMCSettings.Default();
            settings.compareToFloat = true;
            settings.timeBound = 50;
            settings.falsePositives = 0.05f;
            settings.geqThan = 0.7f;
            settings.setSmcSeed(Optional.of(42L));
            dialog.setSmcSettings(settings);
            dialog.setVerificationType(TAPNQuery.VerificationType.QUALITATIVE);
            dialog.setNumberOfTraces(1);
            dialog.setSmcTraceType(new SMCTraceType());
            dialog.setMaxGranularity(false);
            dialog.setActive(made.isActive());
            assertEquals(saved(stochastic, loaded(dialog, made)), saved(stochastic, made));
        });
    }
}
