package dk.aau.cs.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.PetriNetObject;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A net file is read without fetching external entities: a net from anywhere cannot pull a local file into the net. */
class ExternalEntitiesTest {

    @Test
    void anExternalEntityInANetIsNotRead(@TempDir Path dir) throws Exception {
        Path secret = Files.writeString(dir.resolve("secret.txt"), "TOP-SECRET-CONTENT");
        String net = """
            <?xml version="1.0" encoding="UTF-8" standalone="no"?>
            <!DOCTYPE pnml [<!ENTITY x SYSTEM "URI">]>
            <pnml xmlns="http://www.informatik.hu-berlin.de/top/pnml/ptNetb">
              <net active="true" id="C" type="P/T net">
                <labels border="true" height="50" positionX="10" positionY="10" width="200">note &x; end</labels>
                <place displayName="true" id="P" initialMarking="1" invariant="&lt; inf" name="P" nameOffsetX="0" nameOffsetY="0" positionX="90" positionY="90"/>
              </net>
              <feature isColored="false" isGame="false" isStochastic="false" isTimed="false"/>
            </pnml>
            """.replace("URI", secret.toUri().toString());
        PetriNetTab tab = TestTabs.fromXml(net, "entity.tapn");
        StringBuilder notes = new StringBuilder();
        TestTabs.runOnEdt(() -> {
            for (var template : tab.allTemplates()) {
                for (PetriNetObject o : template.guiModel().getPetriNetObjects()) {
                    if (o instanceof AnnotationNote note) notes.append(note.getText());
                }
            }
        });
        assertTrue(notes.toString().contains("note"), notes.toString());
        assertFalse(notes.toString().contains("TOP-SECRET-CONTENT"), notes.toString());
    }
}
