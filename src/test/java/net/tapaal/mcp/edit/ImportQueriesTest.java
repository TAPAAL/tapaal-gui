package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.ReadFile;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pipe.gui.petrinet.PetriNetTab;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static net.tapaal.mcp.edit.EditQueriesTest.assertRefused;
import static net.tapaal.mcp.edit.EditQueriesTest.call;
import static net.tapaal.mcp.edit.TabEditing.assertOneUndoableStep;
import static org.junit.jupiter.api.Assertions.*;

/** importQueries (TAPAAL's MCC XML query import) on real tabs of the example nets, headless. */
class ImportQueriesTest {
    private static String property(String id, String formula) {
        return "<property><id>" + id + "</id><description>auto</description><formula>" + formula + "</formula></property>";
    }

    private static String propertySet(String... properties) {
        return "<?xml version=\"1.0\"?>\n<property-set xmlns=\"http://mcc.lip6.fr/\">" + String.join("", properties) + "</property-set>\n";
    }

    private static String ef(String place, int atLeast) {
        return "<exists-path><finally><integer-le><integer-constant>" + atLeast + "</integer-constant><tokens-count><place>"
            + place + "</place></tokens-count></integer-le></finally></exists-path>";
    }

    private static String json(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    @Test
    void importsTheQueriesTapaalCanReadAsOneUndoStepAndSkipsTheOthers() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        String xml = propertySet(property("ReachTarget", ef("Target", 1)), property("Unknown", ef("NoSuchPlace", 1)),
            property("Dead", "<exists-path><finally><deadlock/></finally></exists-path>"));
        TestTabs.runOnEdt(() -> {
            int before = EditQueriesTest.queries(tab).size();
            ToolResult[] result = new ToolResult[1];
            assertOneUndoableStep(tab, () -> result[0] = call(tab, "importQueries", "{\"xml\": " + json(xml) + "}"));
            String text = result[0].text();
            assertFalse(result[0].isError(), text);
            List<TAPNQuery> all = new java.util.ArrayList<>();
            tab.queries().forEach(all::add);
            assertEquals(before + 2, all.size(), text);
            TAPNQuery reach = all.get(before);
            TAPNQuery dead = all.get(before + 1);
            assertEquals("ReachTarget", reach.getName());
            assertEquals("Dead", dead.getName());
            String reachId = Ids.of(tab.network(), reach);
            assertTrue(text.startsWith("Net: " + tab.getTabTitle() + "\nImported 2 queries from the XML text; skipped 1.\n"), text);
            assertTrue(text.contains("Added query " + reachId + " \"ReachTarget\": EF 1 <= IntroExample.Target."), text);
            assertTrue(text.contains("Added query " + Ids.of(tab.network(), dead) + " \"Dead\": EF deadlock."), text);
            assertTrue(text.contains("Skipped \"Unknown\": place IntroExample.NoSuchPlace not found in model."), text);
            // the options TAPAAL's import gives an imported query
            assertEquals(9999, reach.getCapacity());
            assertEquals(TAPNQuery.SearchOption.DFS, reach.getSearchOption());
            assertTrue(reach.isActive());
        });
    }

    @Test
    void anUntimedNetAsksHowToImportQueriesThatCanBeCtlOrLtl() throws Exception {
        PetriNetTab tab = TestTabs.load("two-phase-locking.tapn");
        String xml = propertySet(property("Both", ef("haveAandB", 1)));
        TestTabs.runOnEdt(() -> {
            String refused = assertRefused(tab, "importQueries", "{\"xml\": " + json(xml) + "}");
            assertTrue(refused.contains("give ambiguousAs (CTL, LTL or HyperLTL)"), refused);

            ToolResult result = call(tab, "importQueries", "{\"xml\": " + json(xml) + ", \"ambiguousAs\": \"LTL\"}");
            assertFalse(result.isError(), result.text());
            TAPNQuery added = EditQueriesTest.query(tab, "Both");
            assertEquals(TAPNQuery.QueryCategory.LTL, added.getCategory());
            assertTrue(result.text().contains("Added query " + Ids.of(tab.network(), added) + " \"Both\": "), result.text());
            assertTrue(result.text().contains("(LTL)"), result.text());
        });
    }

    @Test
    void readsAFileItIsGivenAndRefusesWhatItCannotRead(@TempDir Path dir) throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Path file = dir.resolve("queries.xml");
        Files.writeString(file, propertySet(property("FromFile", ef("P1", 1))), StandardCharsets.UTF_8);
        long modified = Files.getLastModifiedTime(file).toMillis();
        TestTabs.runOnEdt(() -> {
            ToolResult result = call(tab, "importQueries", "{\"path\": " + json(file.toString()) + "}");
            assertFalse(result.isError(), result.text());
            assertTrue(result.text().contains("Imported 1 query from " + file + ".\n"), result.text());
            EditQueriesTest.query(tab, "FromFile");

            assertTrue(assertRefused(tab, "importQueries", "{}").contains("Give either xml"));
            assertTrue(assertRefused(tab, "importQueries", "{\"xml\": \"<a/>\", \"path\": " + json(file.toString()) + "}")
                .contains("Give either xml"));
            assertTrue(assertRefused(tab, "importQueries", "{\"path\": \"queries.xml\"}").contains("is not absolute"));
            assertTrue(assertRefused(tab, "importQueries", "{\"path\": " + json(dir.resolve("missing.xml").toString()) + "}")
                .contains("There is no file"));
            assertTrue(assertRefused(tab, "importQueries", "{\"path\": " + json(dir.toString()) + "}")
                .contains("is not a regular file"));
            String malformed = assertRefused(tab, "importQueries", "{\"xml\": \"<property-set><property>\"}");
            assertTrue(malformed.contains("TAPAAL imported no query from the XML text") && malformed.contains("Note: Parse Exception: "), malformed);
            String none = assertRefused(tab, "importQueries", "{\"xml\": " + json(propertySet(property("Unknown", ef("Nowhere", 1)))) + "}");
            assertTrue(none.contains("Skipped \"Unknown\": place IntroExample.Nowhere not found in model."), none);
        });
        Path big = dir.resolve("big.xml");
        Files.write(big, new byte[(int) ReadFile.MAX_BYTES + 1]);
        TestTabs.runOnEdt(() -> assertTrue(assertRefused(tab, "importQueries", "{\"path\": " + json(big.toString()) + "}")
            .contains("more than the " + ReadFile.MAX_BYTES)));
        assertEquals(modified, Files.getLastModifiedTime(file).toMillis(), "the file is only read");
    }

    @Test
    void eachSkippedQueryGetsItsOwnReason() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        String xml = propertySet(property("NoPlace", ef("Nowhere", 1)),
            property("NoTransition", "<exists-path><finally><is-fireable><transition>NoSuchT</transition></is-fireable></finally></exists-path>"),
            property("Fine", ef("Target", 1)));
        TestTabs.runOnEdt(() -> {
            ToolResult r = call(tab, "importQueries", "{\"xml\": " + json(xml) + "}");
            assertFalse(r.isError(), r.text());
            assertTrue(r.text().contains("Skipped \"NoPlace\": place IntroExample.Nowhere not found in model."), r.text());
            assertTrue(r.text().contains("Skipped \"NoTransition\": transition IntroExample.NoSuchT not found in model."), r.text());
        });
    }

    @Test
    void aBareNameOfASharedPlaceTheFirstComponentDoesNotUseNamesTheSharedPlace() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ToolResult shared = call(tab, "editNet", "{\"operations\": [{\"op\": \"share\", \"target\": \"Receiver.Receiver_A\", "
                + "\"sharedName\": \"RA\"}]}");
            assertFalse(shared.isError(), shared.text());
            ToolResult r = call(tab, "importQueries", "{\"xml\": " + json(propertySet(property("Shared", ef("RA", 1)))) + "}");
            assertFalse(r.isError(), r.text());
            assertTrue(r.text().contains("\"Shared\": EF 1 <= RA."), r.text());
        });
    }

    @Test
    void aBareNameOfASharedTransitionTheFirstComponentUsesIsImported() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            String first = tab.network().activeTemplates().get(0).name();
            String transition = tab.network().activeTemplates().get(0).transitions().get(0).name();
            ToolResult shared = call(tab, "editNet", "{\"operations\": [{\"op\": \"share\", \"target\": \"" + first + "." + transition
                + "\", \"sharedName\": \"Go\"}]}");
            assertFalse(shared.isError(), shared.text());
            assertNotNull(tab.network().getSharedTransitionByName("Go"));
            String fireable = "<exists-path><finally><is-fireable><transition>Go</transition></is-fireable></finally></exists-path>";
            ToolResult r = call(tab, "importQueries", "{\"xml\": " + json(propertySet(property("CanGo", fireable))) + "}");
            assertFalse(r.isError(), r.text());
            assertTrue(r.text().contains("Imported 1 query from the XML text."), r.text());
            TAPNQuery added = EditQueriesTest.query(tab, "CanGo");
            assertTrue(added.getProperty().toString().contains("Go"), added.getProperty().toString());
        });
    }

    @Test
    void externalEntitiesAreNotFetched(@TempDir Path dir) throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Path secret = dir.resolve("secret.txt");
        Files.writeString(secret, "Target", StandardCharsets.UTF_8);
        String xml = "<?xml version=\"1.0\"?>\n<!DOCTYPE property-set [<!ENTITY e SYSTEM \"" + secret.toUri() + "\">]>\n"
            + propertySet(property("Entity", ef("&e;", 1))).replaceFirst("<\\?xml[^>]*>\n", "");
        TestTabs.runOnEdt(() -> {
            String refused = assertRefused(tab, "importQueries", "{\"xml\": " + json(xml) + "}");
            assertTrue(refused.contains("Skipped \"Entity\""), refused);
        });
    }
}
