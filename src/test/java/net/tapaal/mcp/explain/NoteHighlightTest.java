package net.tapaal.mcp.explain;

import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.model.NetDocument;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.undo.DeleteAnnotationNoteCommand;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** highlight on an annotation note, headless. */
class NoteHighlightTest {

    @Test
    void aNoteGetsABadgeAtItsTopRightCornerAndShowsAsDeletedOnceGone() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol.tapn");
        TestTabs.runOnEdt(() -> {
            Template template = tab.currentTemplate();
            AnnotationNote note = template.guiModel().getLabels()[0];
            String n = Ids.of(tab.network(), note);
            String answer = HighlightTools.highlight(tab, NetDocument.fromTab(tab), IdSource.forNetwork(tab.network()),
                List.of(Map.of("target", n, "note", "what the net models")), false);
            assertTrue(answer.contains("Highlighted 1 item: 1 " + n + " \"Classical Alternating Bit Protocol with timeouts for resend…\".\n"), answer);

            Highlights h = Highlights.existing(tab);
            Highlights.Item item = h.items().get(0);
            assertSame(note, item.target());
            assertEquals(new Highlights.Entry(1, "Classical Alternating Bit Protocol with timeouts for resend…", n + " · Protocol",
                "what the net models", false), h.entry(item));
            List<HighlightOverlay.Badge> badges = h.overlay().badges();
            assertEquals(1, badges.size());
            assertEquals(HighlightOverlay.noteAnchor(note.getOriginalX(), note.getOriginalY(), note.getNoteWidth(), tab.drawingSurface().getZoom()),
                badges.get(0).centre());
            // the corner is right of the text
            assertTrue(badges.get(0).centre().x > note.getX() + note.getNote().getX() + note.getNoteWidth() - 1);

            new DeleteAnnotationNoteCommand(note, template.guiModel()).redo();
            assertFalse(h.exists(item));
            assertTrue(h.entry(item).deleted());
            assertTrue(h.label(item).endsWith(" (deleted)"), h.label(item));
            assertEquals(List.of(), h.overlay().badges());
        });
    }
}
