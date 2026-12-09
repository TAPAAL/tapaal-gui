package net.tapaal.mcp.verify;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How a game is played, as the games guide's section 2 says, checked with verifydtapn (timed games) and verifypn
 * (untimed games) on small games built with editNet in their own component of the example games (their own components
 * made inactive): the environment may move first at any moment, it must move only when the controller can do nothing,
 * the controller must move when time cannot pass, an environment that can move forever without time passing keeps the
 * controller from moving, and a game that stops satisfies AG and loses AF. Also the example games' queries.
 */
@Tag("engine")
class GameGuideEngineTest {
    private PetriNetTab tab;
    private final Map<String, Tool> verifying = new HashMap<>();
    private int queries;

    @SuppressWarnings("unchecked")
    private String call(String tool, String json) throws Exception {
        Map<String, Object> args = (Map<String, Object>) Json.parse(json);
        return TestTabs.onEdt(() -> {
            var result = ToolCatalog.build(TestTabs.workspace(tab)).get(tool).handler().call(args);
            assertFalse(result.isError(), result.text());
            return result.text();
        });
    }

    private void load(String example) throws Exception {
        VerifyingToolsTest.useEngines();
        tab = TestTabs.load(example);
        var workspace = TestTabs.workspace(tab);
        verifying.clear();
        for (Tool t : VerifyingTools.all(workspace, new VerificationRunner(workspace))) verifying.put(t.name(), t);
    }

    /** A timed or untimed example game with its own components inactive and its query gone, and an empty component G. */
    private void emptyGame(boolean timed) throws Exception {
        load(timed ? "game-harddisk.tapn" : "untimedGame.tapn");
        String[] own = timed ? new String[] {"harddisk_drive", "stream_requests"} : new String[] {"switch_components", "injection_components"};
        call("editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + own[0] + "\", \"active\": false},"
            + "{\"op\": \"update\", \"target\": \"" + own[1] + "\", \"active\": false},"
            + "{\"op\": \"addComponent\", \"name\": \"G\"}]}");
        call("editQueries", "{\"operations\": [{\"op\": \"delete\", \"query\": \"" + (timed ? "Never Fail" : "Is p4 visited") + "\"}]}");
    }

    /** Whether the game query {@code text} is satisfied. */
    @SuppressWarnings("unchecked")
    private boolean satisfied(String text) throws Exception {
        String name = "Q" + (++queries);
        call("editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"" + name + "\", \"text\": \"" + text + "\"}]}");
        return verdict(name);
    }

    @SuppressWarnings("unchecked")
    private boolean verdict(String name) throws Exception {
        String out = verifying.get("verifyQueries").handler().call((Map<String, Object>) Json.parse("{\"queries\": [\"" + name + "\"]}")).text();
        var run = java.util.regex.Pattern.compile("Run (r\\d+):").matcher(out);
        assertTrue(run.find(), out);
        String id = run.group(1);
        while (out.contains("still running")) {
            out = verifying.get("getVerificationResults").handler().call(Map.of("runId", id, "waitSeconds", (long) VerifyingTools.MAX_WAIT_SECONDS)).text();
        }
        assertTrue(out.contains("\"" + name + "\": satisfied") || out.contains("\"" + name + "\": not satisfied"), out);
        return out.contains("\"" + name + "\": satisfied");
    }

    private void net(String... parts) throws Exception {
        call("editNet", "{\"operations\": [" + String.join(",", parts) + "]}");
    }

    private static String place(String name, int tokens) {
        return place(name, tokens, "");
    }

    private static String place(String name, int tokens, String invariant) {
        return "{\"op\": \"addPlace\", \"component\": \"G\", \"name\": \"" + name + "\", \"tokens\": " + tokens
            + (invariant.isEmpty() ? "" : ", \"invariant\": \"" + invariant + "\"") + "}";
    }

    private static String controller(String name) {
        return "{\"op\": \"addTransition\", \"component\": \"G\", \"name\": \"" + name + "\"}";
    }

    private static String environment(String name) {
        return "{\"op\": \"addTransition\", \"component\": \"G\", \"name\": \"" + name + "\", \"controllable\": false}";
    }

    private static String urgent(String transition) {
        return "{\"op\": \"update\", \"target\": \"G." + transition + "\", \"urgent\": true}";
    }

    private static String in(String place, String transition) {
        return in(place, transition, "");
    }

    private static String in(String place, String transition, String interval) {
        return "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"G." + place + "\", \"to\": \"G." + transition + "\""
            + (interval.isEmpty() ? "" : ", \"interval\": \"" + interval + "\"") + "}";
    }

    private static String out(String transition, String place) {
        return "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"G." + transition + "\", \"to\": \"G." + place + "\"}";
    }

    @Test
    void theEnvironmentMayMoveFirstAtAnyMoment() throws Exception {
        for (boolean timed : new boolean[] {true, false}) {
            // c and u both take the token in P: the controller cannot fire c before u gets its chance
            emptyGame(timed);
            net(place("P", 1), place("Good", 0), place("Bad", 0), controller("c"), environment("u"),
                in("P", "c"), in("P", "u"), out("c", "Good"), out("u", "Bad"));
            assertFalse(satisfied("AG G.Bad <= 0"), (timed ? "timed" : "untimed") + ": u may fire first");
            assertFalse(satisfied("AF G.Good >= 1"), (timed ? "timed" : "untimed") + ": u may take the token");
        }
        // timed: the controller wins by firing c at 3, before u's interval opens at 4; at the same moment (4) u may go first
        emptyGame(true);
        net(place("P", 1, "<= 5"), place("Good", 0), place("Bad", 0), controller("c"), environment("u"),
            in("P", "c", "[3,5]"), in("P", "u", "[4,inf)"), out("c", "Good"), out("u", "Bad"));
        assertTrue(satisfied("AG G.Bad <= 0"), "c at 3, before u can");
        emptyGame(true);
        net(place("P", 1, "<= 5"), place("Good", 0), place("Bad", 0), controller("c"), environment("u"),
            in("P", "c", "[4,5]"), in("P", "u", "[4,inf)"), out("c", "Good"), out("u", "Bad"));
        assertFalse(satisfied("AG G.Bad <= 0"), "both at 4: u may go first");
    }

    @Test
    void theEnvironmentMustMoveOnlyWhenTheControllerCanDoNothing() throws Exception {
        // timed: u alone would reach Goal, but the controller can always let time pass, so u never has to fire
        emptyGame(true);
        net(place("P", 1), place("Goal", 0), environment("u"), in("P", "u"), out("u", "Goal"));
        assertFalse(satisfied("AF G.Goal >= 1"), "u is never forced while time can pass");
        // ... unless time cannot pass: an invariant at its bound, or an enabled urgent transition
        emptyGame(true);
        net(place("P", 1, "<= 2"), place("Goal", 0), environment("u"), in("P", "u"), out("u", "Goal"));
        assertTrue(satisfied("AF G.Goal >= 1"), "at age 2 time cannot pass: u must fire");
        emptyGame(true);
        net(place("P", 1), place("Goal", 0), environment("u"), in("P", "u"), out("u", "Goal"), urgent("u"));
        assertTrue(satisfied("AF G.Goal >= 1"), "u urgent: time cannot pass, u must fire");
        // untimed: with no controllable transition enabled the environment must move; with one, it need not
        emptyGame(false);
        net(place("P", 1), place("Goal", 0), environment("u"), in("P", "u"), out("u", "Goal"));
        assertTrue(satisfied("AF G.Goal >= 1"), "untimed: the controller has nothing to do, u must fire");
        emptyGame(false);
        net(place("P", 1), place("Goal", 0), place("L", 1), environment("u"), controller("c"),
            in("P", "u"), out("u", "Goal"), in("L", "c"), out("c", "L"));
        assertFalse(satisfied("AF G.Goal >= 1"), "untimed: the controller can always fire c, so u never has to");
    }

    @Test
    void theControllerMustMoveWhenTimeCannotPass() throws Exception {
        // timed: c leads to Bad; without an invariant the controller just waits, with one it must fire c at 2
        emptyGame(true);
        net(place("P", 1), place("Bad", 0), controller("c"), in("P", "c"), out("c", "Bad"));
        assertTrue(satisfied("AG G.Bad <= 0"), "the controller lets time pass forever");
        emptyGame(true);
        net(place("P", 1, "<= 2"), place("Bad", 0), controller("c"), in("P", "c"), out("c", "Bad"));
        assertFalse(satisfied("AG G.Bad <= 0"), "at age 2 the controller must fire c");
        emptyGame(true);
        net(place("P", 1), place("Bad", 0), controller("c"), in("P", "c"), out("c", "Bad"), urgent("c"));
        assertFalse(satisfied("AG G.Bad <= 0"), "c urgent: the controller must fire it");
        // untimed: no time to let pass; the controller must fire one of its enabled transitions
        emptyGame(false);
        net(place("P", 1), place("Bad", 0), controller("c"), in("P", "c"), out("c", "Bad"));
        assertFalse(satisfied("AG G.Bad <= 0"), "untimed: c is the controller's only move");
        emptyGame(false);
        net(place("P", 1), place("Bad", 0), place("L", 1), controller("c"), controller("c2"),
            in("P", "c"), out("c", "Bad"), in("L", "c2"), out("c2", "L"));
        assertTrue(satisfied("AG G.Bad <= 0"), "untimed: the controller fires c2 for ever instead");
    }

    @Test
    void anEnvironmentThatCanMoveForeverWithoutTimePassingKeepsTheControllerFromMoving() throws Exception {
        for (boolean timed : new boolean[] {true, false}) {
            emptyGame(timed);
            net(place("P", 1), place("Good", 0), place("E", 1), controller("c"), environment("u"),
                in("P", "c"), out("c", "Good"), in("E", "u"), out("u", "E"));
            assertFalse(satisfied("AF G.Good >= 1"), (timed ? "timed" : "untimed") + ": u fires for ever, c never gets to");
        }
        // timed: when u must wait between its firings, the controller fires c in between
        emptyGame(true);
        net(place("P", 1), place("Good", 0), place("E", 1), controller("c"), environment("u"),
            in("P", "c"), out("c", "Good"), in("E", "u", "[1,inf)"), out("u", "E"));
        assertTrue(satisfied("AF G.Good >= 1"), "u needs age 1 each time: c fires first");
    }

    @Test
    void aGameThatStopsSatisfiesAgAndLosesAf() throws Exception {
        for (boolean timed : new boolean[] {true, false}) {
            emptyGame(timed);
            net(place("P", 1), place("Bad", 0));
            assertTrue(satisfied("AG G.Bad <= 0"), (timed ? "timed" : "untimed") + ": nothing ever happens");
            assertFalse(satisfied("AF G.Bad >= 1"), (timed ? "timed" : "untimed") + ": nothing ever happens");
        }
        // timed: the controller wins AG by stopping time before u's interval opens
        emptyGame(true);
        net(place("P", 1), place("Stop", 0, "<= 0"), place("Q", 1), place("Bad", 0), controller("c"), environment("u"),
            in("P", "c"), out("c", "Stop"), in("Q", "u", "[3,inf)"), out("u", "Bad"));
        assertTrue(satisfied("AG G.Bad <= 0"), "c puts a token where time cannot pass, so u never fires");
    }

    @Test
    void theExampleGamesQueries() throws Exception {
        // game-harddisk: Never Fail holds for the deadline D = 17 and fails for D = 16, as the net's note says; at 17 the
        // controller wins while the disk keeps running (not by stopping the net)
        load("game-harddisk.tapn");
        assertTrue(verdict("Never Fail"), "D = 17");
        assertTrue(satisfied("AG (stream_requests.Fail <= 0 and !(deadlock))"), "D = 17, never stuck");
        assertFalse(satisfied("AF deadlock"), "the controller cannot force the net to stop");
        call("editNet", "{\"operations\": [{\"op\": \"updateConstant\", \"name\": \"D\", \"value\": 16}]}");
        assertFalse(verdict("Never Fail"), "D = 16");
        call("setQueryOptions", "{\"query\": \"Never Fail\", \"options\": {\"capacity\": \"10\"}}");
        assertFalse(verdict("Never Fail"), "D = 16 also with capacity 10: not lost on the token bound");
        // untimedGame: the controller can order the switch updates so that every injected packet reaches p4
        load("untimedGame.tapn");
        assertTrue(verdict("Is p4 visited"));
    }
}
