package dk.aau.cs.io;

import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.verification.TAPNComposer;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A colored trace exported from the simulator starts from the initial marking, not from the marking the simulator is
 * showing: for an untimed colored net the exported places come from the marking's tokens, not the places' expressions.
 */
class ColoredTraceInitialMarkingTest {

    @Test
    void theExportedMarkingIsTheSavedOneNotTheShownOne() throws Exception {
        PetriNetTab tab = TestTabs.load("referendum-colored.tapn");
        TestTabs.runOnEdt(() -> {
            assertFalse(tab.getLens().isTimed());
            NetworkMarking initial = tab.network().marking();
            TimedPlace ready = tab.network().allTemplates().get(0).getPlaceByName("ready");
            assertEquals(1, initial.getTokensFor(ready).size());

            // what the simulator does: a later marking is shown, and a place a transition took the token from is empty
            tab.network().setMarking(initial.clone());
            ready.updateTokens(java.util.List.of(), null);
            assertEquals(1, initial.getTokensFor(ready).size());

            Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
            TAPNComposer composer = new TAPNComposer(new pipe.gui.MessengerImpl(), tab.getGuiModels(), tab.getLens(), false, true);
            Element marking = initial.toXmlElement(document, composer);

            Element readyElement = null;
            NodeList places = marking.getElementsByTagName("place");
            for (int i = 0; i < places.getLength(); i++) {
                Element place = (Element) places.item(i);
                if (place.getAttribute("id").equals(composer.composedPlaceName(ready))) readyElement = place;
            }
            assertTrue(readyElement != null, "no place element for ready");
            assertEquals(1, readyElement.getElementsByTagName("numberof").getLength(), "ready keeps its initial token");
        });
    }
}
