package net.tapaal.mcp.edit;

import java.awt.Font;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The layout warning and label placement tests again, with labels measured in other fonts than TAPAAL's Dialog bold 10:
 * other systems (Linux on CI) have other fonts behind Dialog, so what the tests expect must follow from the measured
 * text, not from this machine's widths.
 */
class LayoutOtherFontsTest {

    static Stream<Font> fonts() {
        return Stream.of(new Font(Font.DIALOG, Font.BOLD, 12), new Font(Font.SERIF, Font.PLAIN, 11), new Font(Font.MONOSPACED, Font.BOLD, 10));
    }

    @ParameterizedTest
    @MethodSource("fonts")
    void theLabelTestsHoldWithOtherFonts(Font font) throws Throwable {
        Font was = LayoutWarnings.measuredFont;
        LayoutWarnings.measuredFont = font;
        try {
            // every test of LayoutWarningsTest
            LayoutWarningsTest warnings = new LayoutWarningsTest();
            for (Method m : LayoutWarningsTest.class.getDeclaredMethods()) {
                if (m.isAnnotationPresent(Test.class) && m.getParameterCount() == 0) run(warnings, m, font);
            }
            // and the placement tests of improveLayout
            LayoutAndReplaceToolsTest layout = new LayoutAndReplaceToolsTest();
            for (boolean on : new boolean[]{false, true}) layout.improveLayoutPutsLabelsBesideTheirArcsAndNearTheirElements(on);
            layout.improveLayoutPutsLabelsWhereTheyOverlapNothing("intro-example.tapn", "IntroExample");
            layout.improveLayoutPutsLabelsWhereTheyOverlapNothing("alternating-bit-protocol-components.tapn", "Sender");
            layout.improveLayoutKeepsAnArcLabelAtTheMiddleUnlessItsArcRunsThroughIt();
            layout.improveLayoutWithElementsPlacesAgainOnlyTheLabelsItDisturbs();
        } finally {
            LayoutWarnings.measuredFont = was;
        }
    }

    private static void run(Object test, Method m, Font font) throws Throwable {
        m.setAccessible(true);
        try {
            m.invoke(test);
        } catch (InvocationTargetException e) {
            throw new AssertionError(m.getName() + " with " + font, e.getCause());
        }
    }
}
