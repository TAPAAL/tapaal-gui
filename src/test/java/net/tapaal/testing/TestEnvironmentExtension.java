package net.tapaal.testing;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import net.tapaal.Preferences;
import pipe.gui.canvas.Grid;

/**
 * Applied to every test (registered in META-INF/services, with autodetection on in junit-platform.properties): keeps
 * tests apart from the user's TAPAAL settings and from each other.
 * <ul>
 * <li>The preferences go to a test node ({@value #TEST_NODE}) when nothing else is set, as Gradle sets it, so a run
 * from an IDE never touches the real ones. Set when this class loads, before any test class makes the preferences.</li>
 * <li>TAPAAL's global grid setting is put back after each test.</li>
 * </ul>
 */
public final class TestEnvironmentExtension implements BeforeEachCallback, AfterEachCallback {
    static final String TEST_NODE = "tapaal-test";
    private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(TestEnvironmentExtension.class);

    static {
        String node = System.getProperty(Preferences.NODE_PROPERTY);
        if (node == null || node.isBlank()) System.setProperty(Preferences.NODE_PROPERTY, TEST_NODE);
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        context.getStore(NAMESPACE).put("grid", Grid.isEnabled());
    }

    @Override
    public void afterEach(ExtensionContext context) {
        Boolean grid = context.getStore(NAMESPACE).remove("grid", Boolean.class);
        if (grid == null || grid == Grid.isEnabled()) return;
        if (grid) Grid.enableGrid();
        else Grid.disableGrid();
    }
}
