package net.tapaal.mcp.tools.reading;

import dk.aau.cs.io.PNMLWriter;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import pipe.gui.petrinet.Export;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.PetriNetObject;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** exportNet on real tabs of the example nets, headless: the text is what TAPAAL's File > Export writes, and nothing is written. */
class ExportToolTest {
    @TempDir
    Path temp;

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String argumentsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get("exportNet");
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        assertEquals(List.of(), JsonSchema.validateArguments((Map<String, Object>) Json.parse(tool.inputSchemaJson()), args));
        try {
            return tool.handler().call(args);
        } catch (ToolException e) { // the server answers it as an error
            return ToolResult.error(e.getMessage());
        }
    }

    private static String ok(PetriNetTab tab, String argumentsJson) throws Exception {
        ToolResult result = call(tab, argumentsJson);
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static String refused(PetriNetTab tab, String argumentsJson) throws Exception {
        ToolResult result = call(tab, argumentsJson);
        assertTrue(result.isError(), result.text());
        assertTrue(result.text().startsWith("Net: " + tab.getTabTitle() + "\n"), result.text());
        return result.text();
    }

    /** The exported text: what follows the blank line after the header, size line and notes. */
    private static String exported(String answer) {
        return answer.substring(answer.indexOf("\n\n") + 2);
    }

    private static Document xml(String text) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static int count(String text, String part) {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + 1)) n++;
        return n;
    }

    @Test
    void tikzIsTheShownComponentAsTapaalDrawsItAndTheDocumentWrapsTheFigure() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = ok(tab, "{\"format\": \"tikz\"}");
            String figure = exported(answer);
            String[] lines = answer.split("\n");
            assertEquals("Net: " + tab.getTabTitle(), lines[0]);
            assertEquals("TikZ figure of component c1 IntroExample: " + figure.length() + " characters, " + figure.lines().count()
                + " lines. Not saved anywhere; the user can save it.", lines[1]);
            TimedArcPetriNet net = tab.currentTemplate().model();
            assertTrue(figure.startsWith("%% TikZ style options %%"), figure);
            assertTrue(figure.contains("\\begin{tikzpicture}") && figure.strip().endsWith("\\end{tikzpicture}"), figure);
            assertEquals(net.places().size(), count(figure, "\\node[place"));
            assertEquals(net.transitions().size(), count(figure, "\\node[transition"));
            assertEquals(tab.currentTemplate().guiModel().getArcs().length, count(figure, "\\draw[")); // a transport arc is drawn as two
            assertTrue(figure.contains("$\\mathrm{Start}$") && figure.contains("$\\mathrm{Target}$"), figure);
            assertFalse(figure.contains("\\documentclass"), figure);

            String document = exported(ok(tab, "{\"format\": \"tikz\", \"tikzOutput\": \"document\", \"component\": \"IntroExample\"}"));
            assertTrue(document.startsWith("\\documentclass[a4paper]{article}"), document);
            assertTrue(document.contains(figure) && document.strip().endsWith("\\end{document}"), document);
            assertEquals(figure, exported(ok(tab, "{\"format\": \"tikz\", \"tikzOutput\": \"figure\", \"component\": \"c1\"}")));
        });
    }

    @Test
    void tikzOfAnotherComponentShowsSharedPlacesAndTheConstantsBox() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet receiver = tab.network().getTAPNByName("Receiver");
            String figure = exported(ok(tab, "{\"format\": \"tikz\", \"component\": \"Receiver\"}"));
            assertEquals(receiver.places().size(), count(figure, "\\node[place"));
            assertEquals(receiver.places().stream().filter(p -> p.isShared()).count(), count(figure, "\\node[sharedplace"));
            if (!tab.network().constants().isEmpty()) assertTrue(figure.contains("Constants:"), figure);
            assertTrue(ok(tab, "{\"format\": \"tikz\", \"component\": \"Receiver\"}").contains("of component c"), figure);
            String unknown = refused(tab, "{\"format\": \"tikz\", \"component\": \"Nobody\"}");
            assertTrue(unknown.contains("There is no component `Nobody`."), unknown);
        });
    }

    @Test
    void pnmlIsWhatTapaalsExportWritesToTheFileWithItsWarningForTimedNets() throws Exception {
        for (String example : List.of("intro-example.tapn", "alternating-bit-protocol-components.tapn", "referendum-colored.tapn")) {
            PetriNetTab tab = TestTabs.load(example);
            TestTabs.runOnEdt(() -> {
                String answer = ok(tab, "{\"format\": \"pnml\"}");
                String text = exported(answer);
                // Export.toPnml: the same writer, to a file
                File file = temp.resolve(example + ".pnml").toFile();
                new PNMLWriter(tab.network(), tab.getGuiModels(), tab.getLens()).savePNML(file);
                assertEquals(Files.readString(file.toPath(), StandardCharsets.UTF_8), text, example);
                assertEquals(tab.getLens().isTimed(), answer.contains("Note: " + ExportTool.PNML_WARNING), answer);
                Document pnml = xml(text);
                assertEquals("pnml", pnml.getDocumentElement().getTagName());
                assertTrue(pnml.getElementsByTagName("place").getLength() > 0, example);
                assertTrue(answer.split("\n")[1].startsWith("PNML: " + text.length() + " characters, "), answer);
            });
        }
    }

    @Test
    void queriesXmlIsWhatTapaalsExportWritesToTheFile() throws Exception {
        for (String example : List.of("intro-example.tapn", "alternating-bit-protocol-components.tapn", "ERK.tapn")) {
            PetriNetTab tab = TestTabs.load(example);
            TestTabs.runOnEdt(() -> {
                List<TAPNQuery> queries = NetDocument.fromTab(tab).queries();
                String answer = ok(tab, "{\"format\": \"queriesXml\"}");
                String text = exported(answer);
                File file = temp.resolve(example + "-queries.xml").toFile();
                Export.toQueryXML(tab.network(), file.getPath(), tab.queries(), tab.getLens());
                assertEquals(Files.readString(file.toPath(), Charset.defaultCharset()), text, example);
                assertTrue(answer.split("\n")[1].startsWith("XML of " + queries.size() + (queries.size() == 1 ? " query: " : " queries: ")), answer);
                assertEquals(queries.size(), xml(text).getElementsByTagName("property").getLength(), text);
                for (TAPNQuery q : queries) assertTrue(text.contains(q.getName()), q.getName());
            });
        }
    }

    @Test
    void queriesXmlSaysThatTapaalLeavesOutSmcQueries() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            int queries = NetDocument.fromTab(tab).queries().size();
            String answer = ok(tab, "{\"format\": \"queriesXml\"}");
            assertTrue(answer.contains("Note: TAPAAL's XML Queries export leaves out SMC queries: " + queries + " of the " + queries
                + " queries are not in it."), answer);
            File file = temp.resolve("smc-queries.xml").toFile();
            Export.toQueryXML(tab.network(), file.getPath(), tab.queries(), tab.getLens());
            assertEquals(Files.readString(file.toPath(), Charset.defaultCharset()), exported(answer));
        });
    }

    @Test
    void tapaalsMessagesBecomeNotesInsteadOfDialogs() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolResult added = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet").handler()
                .call(castArgs("{\"operations\": [{\"op\": \"addTransition\", \"name\": \"Lonely\"}]}"));
            assertFalse(added.isError(), added.text());
            String orphan = "Note: There are orphan transitions (no incoming and no outgoing arcs) in the model.\n";
            assertTrue(ok(tab, "{\"format\": \"pnml\"}").contains(orphan));
            assertTrue(ok(tab, "{\"format\": \"queriesXml\"}").contains(orphan));
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castArgs(String json) throws Exception {
        return (Map<String, Object>) Json.parse(json);
    }

    @Test
    void refusesWhatTapaalsExportMenuRefuses() throws Exception {
        PetriNetTab empty = TestTabs.onEdt(() -> PetriNetTab.createNewEmptyTab("Empty.tapn", true, false, false, false));
        TestTabs.runOnEdt(() -> {
            String tikz = refused(empty, "{\"format\": \"tikz\"}");
            assertTrue(tikz.contains("is empty; TAPAAL's TikZ export is disabled for an empty component."), tikz);
            String pnml = refused(empty, "{\"format\": \"pnml\"}");
            assertTrue(pnml.contains("The shown component c1 TAPN1 is empty; TAPAAL's PNML export is disabled then."), pnml);
            String queries = refused(empty, "{\"format\": \"queriesXml\"}");
            assertTrue(queries.contains("The net has no queries; TAPAAL's XML Queries export is disabled then."), queries);
        });

        PetriNetTab big = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            big.network().setPaintNet(false);
            try {
                assertTrue(refused(big, "{\"format\": \"tikz\"}").endsWith(ExportTool.TOO_BIG));
                assertTrue(refused(big, "{\"format\": \"pnml\"}").endsWith(ExportTool.TOO_BIG));
                assertFalse(call(big, "{\"format\": \"queriesXml\"}").isError()); // the GUI exports queries of a big net
            } finally {
                big.network().setPaintNet(true);
            }
            String option = refused(big, "{\"format\": \"pnml\", \"tikzOutput\": \"document\"}");
            assertTrue(option.contains("tikzOutput and component are only for format tikz."), option);
        });
    }

    @Test
    void pnmlNeedsAShownComponentThatIsNotEmptyAndActiveComponentsWithContent() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolResult added = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet").handler()
                .call(castArgs("{\"operations\": [{\"op\": \"addComponent\", \"name\": \"Blank\"}]}"));
            assertFalse(added.isError(), added.text());
            Template intro = tab.currentTemplate();
            Template blank = null;
            for (Template t : tab.allTemplates()) if (t.model().name().equals("Blank")) blank = t;
            tab.selectTemplate(blank);
            String shownEmpty = refused(tab, "{\"format\": \"pnml\"}");
            assertTrue(shownEmpty.contains("The shown component c") && shownEmpty.contains(" Blank is empty; TAPAAL's PNML export is disabled then."), shownEmpty);

            tab.selectTemplate(intro);
            ok(tab, "{\"format\": \"pnml\"}");
            ToolResult inactive = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet").handler()
                .call(castArgs("{\"operations\": [{\"op\": \"update\", \"target\": \"IntroExample\", \"active\": false}]}"));
            assertFalse(inactive.isError(), inactive.text());
            assertFalse(tab.network().getTAPNByName("IntroExample").isActive(), inactive.text());
            String noContent = refused(tab, "{\"format\": \"pnml\"}");
            assertTrue(noContent.contains("The active components have no places or transitions, so the PNML net would be empty."), noContent);
        });
    }

    @Test
    void exportingChangesNothing() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            String before = TestTabs.snapshot(tab);
            String xml = NetDocument.fromTab(tab).toXml();
            int drawn = 0;
            for (Template t : tab.allTemplates()) for (PetriNetObject ignored : t.guiModel().getPetriNetObjects()) drawn++;
            int steps = tab.getUndoManager().undoableCount();
            for (String format : List.of("tikz", "pnml", "queriesXml")) ok(tab, "{\"format\": \"" + format + "\"}");
            int after = 0;
            for (Template t : tab.allTemplates()) for (PetriNetObject ignored : t.guiModel().getPetriNetObjects()) after++;
            assertEquals(before, TestTabs.snapshot(tab));
            assertEquals(xml, NetDocument.fromTab(tab).toXml());
            assertEquals(drawn, after);
            assertEquals(steps, tab.getUndoManager().undoableCount());
        });
    }

    @Test
    void anExportLongerThanTheCapIsRefusedWithItsSize() throws Exception {
        assertEquals(200_000, ExportTool.MAX_CHARACTERS); // about 50k tokens
        Tool tool = ToolCatalog.build(TestTabs.workspace(null)).get("exportNet");
        assertTrue(tool.description().contains("An export longer than 200000 characters is refused with its size"), tool.description());
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            NetDocument doc = NetDocument.fromTab(tab);
            var ids = net.tapaal.mcp.model.IdSource.forNetwork(doc.network());
            int length = exported(ExportTool.export(doc, ids, null, "pnml", null, null)).length();
            ToolException e = assertThrows(ToolException.class, () -> ExportTool.export(doc, ids, null, "pnml", null, null, length - 1));
            assertEquals("Net: " + tab.getTabTitle() + "\nThe PNML is " + length + " characters, more than the " + (length - 1)
                + " exportNet answers with. Ask the user to export it from TAPAAL's File > Export menu instead.", e.getMessage());
            assertEquals(ExportTool.export(doc, ids, null, "pnml", null, null), ExportTool.export(doc, ids, null, "pnml", null, null, length));
        });
    }
}
