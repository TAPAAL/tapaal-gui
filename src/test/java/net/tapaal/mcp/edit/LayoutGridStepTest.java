package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.PetriNetObject;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** With TAPAAL's grid at 30, the layout and the placement of new elements put elements on that grid, not between its lines. */
class LayoutGridStepTest {
    private boolean enabledWas;
    private int spacingWas;

    /** The grid is a global setting cycled by Grid.increment (15, 30, off, 7.5); each test sets it and it is restored. */
    @BeforeEach
    void gridAt30() {
        enabledWas = Grid.isEnabled();
        spacingWas = Grid.getGridSpacing();
        cycleTo(30);
    }

    @AfterEach
    void restoreGrid() {
        cycleTo(spacingWas);
        if (enabledWas) Grid.enableGrid();
        else Grid.disableGrid();
    }

    private static void cycleTo(int spacing) {
        for (int i = 0; i < 8 && !(Grid.isEnabled() && Grid.getGridSpacing() == spacing); i++) Grid.increment();
        assertEquals(spacing, Grid.getGridSpacing());
    }

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String tool, String json) throws Exception {
        ToolResult result = ToolCatalog.build(TestTabs.workspace(tab)).get(tool).handler().call((Map<String, Object>) Json.parse(json));
        assertFalse(result.isError(), result.text());
        return result;
    }

    private static void assertOnTheGrid(Template template) {
        for (PetriNetObject o : template.guiModel().getPlaceTransitionObjects()) {
            assertEquals(0, o.getOriginalX() % 30, o.getName() + " at x " + o.getOriginalX() + " is between the lines of the 30 grid");
            assertEquals(0, o.getOriginalY() % 30, o.getName() + " at y " + o.getOriginalY() + " is between the lines of the 30 grid");
        }
    }

    @Test
    void improveLayoutPutsEveryElementOnA30Grid() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            for (Template template : tab.allTemplates()) {
                call(tab, "improveLayout", "{\"component\": \"" + template.model().name() + "\"}");
                assertOnTheGrid(template);
            }
        });
    }

    @Test
    void newElementsWithoutCoordinatesGoOnA30Grid() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            call(tab, "improveLayout", "{\"component\": \"IntroExample\"}");
            call(tab, "editNet", "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"A\"}, {\"op\": \"addPlace\", \"name\": \"B\", \"near\": \"A\"}, "
                + "{\"op\": \"addTransition\", \"name\": \"TA\", \"near\": \"A\"}, {\"op\": \"addTransition\", \"name\": \"TB\", \"near\": \"A\"}, "
                + "{\"op\": \"addPlace\", \"name\": \"C\", \"near\": \"A\"}]}");
            assertOnTheGrid(tab.allTemplates().iterator().next());
        });
    }
}
