package pipe.gui.petrinet;

import dk.aau.cs.TCTL.Parsing.TAPAALQueryParser;
import dk.aau.cs.TCTL.TCTLAbstractProperty;
import net.tapaal.gui.petrinet.verification.InclusionPlaces;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.verification.TAPNQuery.QueryCategory;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.dataLayer.DataLayer;

import java.io.File;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A timed query made as the query dialog makes it (no hash table size, no extrapolation, category Default) is
 * saved with real values and reopens as the same query. Before, the file said hashTableSize="null" and
 * extrapolationOption="null", and the query came back as a CTL query.
 */
class DialogQueryReloadTest {

    /** A timed query with the arguments QueryDialog.getTimedQuery gives. */
    private static TAPNQuery asTheDialogMakesIt(String name, TCTLAbstractProperty property) {
        return new TAPNQuery(name, 3, property, TAPNQuery.TraceOption.NONE, TAPNQuery.SearchOption.HEURISTIC,
            dk.aau.cs.translations.ReductionOption.VerifyDTAPN, true, true, false, true, false, true,
            /* hashTableSizeToSet */ null, /* extrapolationOptionToSet */ null, new InclusionPlaces(),
            false, false, 2, false, false, false, false, false, false, "");
    }

    @Test
    void aDialogQueryIsSavedWithValuesAndReopensAsTheSameQuery() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TCTLAbstractProperty property = TAPAALQueryParser.parse("EF IntroExample.Target >= 1");
        TAPNQuery query = asTheDialogMakesIt("from the dialog", property);
        assertEquals(QueryCategory.Default, query.getCategory());
        TestTabs.runOnEdt(() -> tab.addQuery(query));

        File file = File.createTempFile("dialog-query", ".tapn");
        file.deleteOnExit();
        try {
            assertTrue(TestTabs.onEdt(() -> tab.writeNetToFile(file)), "the net was saved");
            String xml = Files.readString(file.toPath());
            int at = xml.indexOf("name=\"from the dialog\"");
            String element = xml.substring(xml.lastIndexOf("<query", at), xml.indexOf(">", at));
            assertFalse(element.contains("\"null\""), element);
            assertTrue(element.contains("hashTableSize=\"MB_16\""), element);
            assertTrue(element.contains("extrapolationOption=\"AUTOMATIC\""), element);

            PetriNetTab reopened = TestTabs.onEdt(() -> PetriNetTab.createNewTabFromFile(file));
            TAPNQuery again = null;
            for (TAPNQuery q : reopened.queries()) {
                if (q.getName().equals("from the dialog")) again = q;
            }
            assertNotNull(again, "the query was reopened");
            assertEquals(query.getCategory(), again.getCategory(), "the category over save and reopen");
            assertEquals(query.getHashTableSize(), again.getHashTableSize());
            assertEquals(query.getExtrapolationOption(), again.getExtrapolationOption());
            assertEquals(query.getProperty().toString(), again.getProperty().toString());
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }
}
