package net.tapaal.mcp.edit;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A component with 1500 places and transitions and 3000 arcs: improveLayout and a small editNet take seconds, not
 * minutes. The bound is generous, to catch a return of quadratic work rather than to time anything.
 */
class LargeNetSmokeTest {
    private static final int PAIRS = 750;
    private static final long BOUND_MILLIS = 10_000;

    @TempDir
    Path dir;

    /** Transition i takes from places i and i+7 and gives to places i+1 and i+13 (mod 750). */
    private static String net() {
        StringBuilder out = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n"
            + "<pnml xmlns=\"http://www.informatik.hu-berlin.de/top/pnml/ptNetb\">\n  <net active=\"true\" id=\"Big\" type=\"P/T net\">\n");
        for (int i = 0; i < PAIRS; i++) {
            out.append("    <place displayName=\"true\" id=\"P").append(i).append("\" initialMarking=\"").append(i == 0 ? 1 : 0)
                .append("\" invariant=\"&lt; inf\" name=\"P").append(i).append("\" nameOffsetX=\"-5\" nameOffsetY=\"35\" positionX=\"")
                .append(x(i)).append("\" positionY=\"").append(y(i)).append("\"/>\n");
        }
        for (int i = 0; i < PAIRS; i++) {
            out.append("    <transition angle=\"0\" displayName=\"true\" id=\"T").append(i).append("\" infiniteServer=\"false\" name=\"T").append(i)
                .append("\" nameOffsetX=\"-5\" nameOffsetY=\"35\" player=\"0\" positionX=\"").append(x(i) + 60).append("\" positionY=\"")
                .append(y(i)).append("\" priority=\"0\" urgent=\"false\"/>\n");
        }
        for (int i = 0; i < PAIRS; i++) {
            for (int from : new int[]{i, (i + 7) % PAIRS}) arc(out, "P" + from, "T" + i, "timed", "[0,inf)");
            for (int to : new int[]{(i + 1) % PAIRS, (i + 13) % PAIRS}) arc(out, "T" + i, "P" + to, "normal", "1");
        }
        out.append("  </net>\n  <feature isGame=\"false\" isTimed=\"true\" isColored=\"false\"/>\n</pnml>\n");
        return out.toString();
    }

    private static int x(int i) {
        return 30 + (i % 30) * 120;
    }

    private static int y(int i) {
        return 30 + (i / 30) * 90;
    }

    private static void arc(StringBuilder out, String source, String target, String type, String inscription) {
        out.append("    <arc id=\"").append(source).append(" to ").append(target).append("\" inscription=\"").append(inscription)
            .append("\" nameOffsetX=\"0\" nameOffsetY=\"0\" source=\"").append(source).append("\" target=\"").append(target)
            .append("\" type=\"").append(type).append("\" weight=\"1\"/>\n");
    }

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String tool, String json) throws Exception {
        return ToolCatalog.build(TestTabs.workspace(tab)).get(tool).handler().call((Map<String, Object>) Json.parse(json));
    }

    @Test
    void improveLayoutAndAnEditOfALargeComponentTakeSeconds() throws Exception {
        File file = dir.resolve("big.tapn").toFile();
        Files.writeString(file.toPath(), net(), StandardCharsets.UTF_8);
        PetriNetTab tab = TestTabs.onEdt(() -> PetriNetTab.createNewTabFromFile(file));
        TestTabs.runOnEdt(() -> {
            long start = System.currentTimeMillis();
            ToolResult layout = call(tab, "improveLayout", "{}");
            long layoutMillis = System.currentTimeMillis() - start;
            assertFalse(layout.isError(), layout.text());
            assertTrue(layout.text().contains("Moved "), layout.text());
            assertTrue(layoutMillis < BOUND_MILLIS, "improveLayout took " + layoutMillis + " ms");

            start = System.currentTimeMillis();
            ToolResult rename = call(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"P100\", \"name\": \"Renamed\"}]}");
            long editMillis = System.currentTimeMillis() - start;
            assertFalse(rename.isError(), rename.text());
            assertTrue(editMillis < BOUND_MILLIS, "editNet took " + editMillis + " ms");
        });
    }
}
