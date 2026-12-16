package net.tapaal.testing;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import net.tapaal.Preferences;
import pipe.gui.canvas.Grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** The extension every test gets (autodetected): the grid comes back after a test changes it, and prefs are a test node. */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TestEnvironmentExtensionTest {
    private static Boolean gridAtStart;

    @Test
    @Order(1)
    void aTestThatTurnsTheGridAround() {
        gridAtStart = Grid.isEnabled();
        if (gridAtStart) Grid.disableGrid();
        else Grid.enableGrid();
    }

    @Test
    @Order(2)
    void theNextTestHasTheGridBack() {
        assertNotNull(gridAtStart, "runs after the first");
        assertEquals(gridAtStart, Grid.isEnabled());
    }

    @Test
    void thePreferencesAreATestNode() {
        assertNotNull(System.getProperty(Preferences.NODE_PROPERTY));
    }
}
