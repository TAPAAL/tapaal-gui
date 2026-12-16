package net.tapaal.mcp.model;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.mcp.tools.reading.ReadingTools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The building blocks on the shipped example nets, loaded with TapnXmlLoader; runs headless.
 */
class ExampleNetsTest {

    @Test
    void loadedIntroExampleMatchesTheGolden() throws Exception {
        // Loading puts notes on the grid when it is on. The grid is global, and TAPAAL's MovePetriNetObjectCommand
        // turns it on after every undo or redo of a move, so whether it is on here depends on which tests ran before.
        boolean grid = pipe.gui.canvas.Grid.isEnabled();
        pipe.gui.canvas.Grid.disableGrid();
        NetDocument doc;
        try {
            doc = TestNets.load("intro-example.tapn");
        } finally {
            if (grid) pipe.gui.canvas.Grid.enableGrid();
        }
        // the file also has an annotation note, which the net built from model classes has not. Its position and width
        // are the file's (plus the loader's 1 px); its height grows to fit the text, so it depends on the system's fonts.
        pipe.gui.petrinet.graphicElements.AnnotationNote note = doc.templates().get(0).guiModel().getLabels()[0];
        assertEquals(568, note.getOriginalX());
        assertEquals(60, note.getOriginalY());
        assertEquals(351, note.getNoteWidth());
        assertTrue(note.getNoteHeight() >= 769, String.valueOf(note.getNoteHeight()));
        // the file's transitions are also turned, which the drawn net shows
        String expected = NetSummaryTest.INTRO_EXAMPLE.replace("13 arcs\n", "13 arcs, 1 note\n")
            .replace("  t10 T0\n", "  t10 T0  angle 180\n").replace("  t11 T1\n", "  t11 T1  angle 90\n")
            .replace("  t12 T2\n", "  t12 T2  angle 90\n").replace("  t13 T3\n", "  t13 T3  angle 90\n")
            + "Notes (1):\n  n29 \"This is an example net to introduce the modelling, verifica…\" at (568, 60), 351x" + note.getNoteHeight()
            + ", box to (937, " + (60 + note.getNoteHeight() + 18) + ")\n";
        assertEquals(expected, NetSummary.model(doc, new TestNets.SequentialIds(doc)));
        assertEquals("No problems.\n", check(doc));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "alternating-bit-protocol-components.tapn",
        "alternating-bit-protocol-transport.tapn",
    })
    void cleanExamplesHaveNoProblems(String file) throws Exception {
        assertEquals("No problems.\n", check(TestNets.load(file)));
    }

    @Test
    void everyExampleSummaryListsEachElementOnceWithoutEmptyFields() throws Exception {
        File[] files = new File("src/main/resources/Example nets").listFiles((dir, name) -> name.endsWith(".tapn"));
        assertNotNull(files);
        assertTrue(files.length > 20);
        for (File file : files) {
            NetDocument doc = TestNets.load(file.getName());
            var ids = new TestNets.SequentialIds(doc);
            String documentText = NetSummary.document(doc, ids);
            assertClean(file.getName(), documentText);
            for (TimedArcPetriNet c : doc.components()) {
                String text = NetSummary.component(doc, ids, c);
                assertClean(file.getName(), text);
                List<String> uids = new ArrayList<>();
                c.places().forEach(p -> uids.add(ids.of(p)));
                c.transitions().forEach(t -> uids.add(ids.of(t)));
                c.inputArcs().forEach(a -> uids.add(ids.of(a)));
                c.outputArcs().forEach(a -> uids.add(ids.of(a)));
                c.inhibitorArcs().forEach(a -> uids.add(ids.of(a)));
                c.transportArcs().forEach(a -> uids.add(ids.of(a)));
                for (String uid : uids) {
                    long lines = text.lines().filter(line -> line.startsWith("  " + uid + " ")).count();
                    assertEquals(1, lines, file.getName() + " " + c.name() + " " + uid + "\n" + text);
                }
            }
            for (var q : doc.queries()) {
                assertTrue(documentText.contains("\n  " + ids.ofQuery(q) + " "), file.getName() + " query " + q.getName());
            }
            String problems = check(doc);
            assertFalse(problems.contains("internal check failed"), file.getName() + "\n" + problems);
        }
    }

    @Test
    void coloredStochasticAndGameExamplesShowTheirAttributes() throws Exception {
        String cpn = summary("cpn-packet.tapn");
        assertTrue(cpn.startsWith("Type: colored "), cpn);
        assertTrue(cpn.contains("Color types ("), cpn);
        assertTrue(cpn.contains(" type "), cpn);
        assertTrue(cpn.contains(" expr "), cpn);

        String stochastic = summary("stochastic-consumer-producer.tapn");
        assertTrue(stochastic.startsWith("Type: stochastic "), stochastic);
        assertTrue(stochastic.contains(" distribution "), stochastic);

        String game = summary("game-harddisk.tapn");
        assertTrue(game.startsWith("Type: timed-arc Petri net game"), game);
        assertTrue(game.contains(" uncontrollable"), game);
    }

    @Test
    void getModelXmlIsTheSavedFile() throws Exception {
        NetDocument doc = TestNets.load("intro-example.tapn");
        String text = ReadingTools.getModel(doc, new TestNets.SequentialIds(doc), "xml");
        assertTrue(text.startsWith("Net: intro-example\n<?xml"), text);
        assertTrue(text.contains("id=\"IntroExample\""), text);
        assertTrue(text.contains("<query "), text);
    }

    @Test
    void getComponentXmlIsOneNetElement() throws Exception {
        NetDocument doc = TestNets.load("alternating-bit-protocol-components.tapn");
        TimedArcPetriNet second = doc.components().get(1);
        String text = ReadingTools.getComponent(doc, new TestNets.SequentialIds(doc), second.name(), "xml");
        assertTrue(text.startsWith("Net: alternating-bit-protocol-components\n<net "), text);
        assertTrue(text.contains("id=\"" + second.name() + "\""), text);
        assertEquals(1, text.split("<net ", -1).length - 1, text);
        assertFalse(text.contains("<shared-place"), text);
        assertFalse(text.contains("<query"), text);
    }

    private static String summary(String file) throws Exception {
        NetDocument doc = TestNets.load(file);
        return NetSummary.model(doc, new TestNets.SequentialIds(doc));
    }

    private static String check(NetDocument doc) {
        return ProblemCollector.render(ProblemCollector.collect(doc, new TestNets.SequentialIds(doc)), doc.components().size() > 1);
    }

    private static void assertClean(String file, String text) {
        assertFalse(text.contains("null"), file + "\n" + text);
        for (String line : text.lines().toList()) {
            assertEquals(line.stripTrailing(), line, file + ": trailing space in: " + line);
            // Look only at the fields after "<uid> <name>", so an element named like a field (fireflies has a place "firing") passes
            String[] parts = line.strip().split("\\s+", 3);
            if (parts.length == 3) {
                assertFalse(parts[2].matches("(.*\\s)?(tokens|inv|guard|expr|weight|distribution|type|firing)"), file + ": empty field in: " + line);
            }
        }
    }
}
