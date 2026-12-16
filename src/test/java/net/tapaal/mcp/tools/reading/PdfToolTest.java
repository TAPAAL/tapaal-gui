package net.tapaal.mcp.tools.reading;

import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** readPdf: the text of a downloaded PDF, and which files it refuses. */
class PdfToolTest {
    @TempDir
    Path dir;
    private Path temp;
    private Path home;
    private Path work;

    @BeforeEach
    void folders() throws IOException {
        temp = Files.createDirectory(dir.resolve("temp"));
        home = Files.createDirectory(dir.resolve("home"));
        work = Files.createDirectory(temp.resolve("tapaal-agent-1"));
    }

    /** A PDF with one page per text ("" for a page without text), each text repeated on {@code lines} lines. */
    private static Path pdf(Path file, int lines, String... pages) throws IOException {
        Files.createDirectories(file.getParent());
        try (PDDocument document = new PDDocument()) {
            for (String text : pages) {
                PDPage page = new PDPage();
                document.addPage(page);
                if (text.isEmpty()) continue;
                try (PDPageContentStream out = new PDPageContentStream(document, page)) {
                    out.beginText();
                    out.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 1);
                    out.setLeading(1);
                    out.newLineAtOffset(10, 780);
                    for (int i = 0; i < lines; i++) {
                        out.showText(text);
                        out.newLine();
                    }
                    out.endText();
                }
            }
            document.save(file.toFile());
        }
        return file;
    }

    private String read(Path file, String pages) throws ToolException {
        return PdfTool.read(file.toString(), pages, false, temp, home).text();
    }

    private String refusal(Path file, String pages) {
        return assertThrows(ToolException.class, () -> read(file, pages)).getMessage();
    }

    @Test
    void givesTheTextPageByPage() throws Exception {
        Path file = pdf(home.resolve(".claude/projects/x/tool-results/webfetch.pdf"), 1, "Reverse flow", "Lateral first", "Counter first");
        assertEquals("--- Page 1 of 3 ---\nReverse flow\n\n--- Page 2 of 3 ---\nLateral first\n\n--- Page 3 of 3 ---\nCounter first\n\n",
            read(file, null));
        assertEquals("--- Page 2 of 3 ---\nLateral first\n\n", read(file, "2"));
        assertTrue(read(file, "2-9").endsWith("Counter first\n\n"));
        assertTrue(refusal(file, "4").contains("pages 1-3"));
        assertTrue(refusal(file, "3-2").contains("pages 1-3"));
        assertTrue(refusal(file, "all").contains("5-12"));
    }

    @Test
    void aLongDocumentGoesOnWithPages() throws Exception {
        Path file = pdf(work.resolve("long.pdf"), 300, "x".repeat(80), "y".repeat(80), "z".repeat(80));
        String first = read(file, null);
        assertTrue(first.length() < PdfTool.MAX_CHARS + 1000, "length " + first.length());
        assertTrue(first.endsWith("call readPdf with pages \"3-3\".\n"), first.substring(first.length() - 100));
        assertTrue(read(file, "3-3").contains("zzz"));
    }

    @Test
    void anImageOnlyCoverDoesNotHideALongSecondPage() throws Exception {
        String text = read(pdf(work.resolve("cover.pdf"), 700, "", "x".repeat(80)), null);
        assertTrue(text.contains("(no text)") && text.contains("xxx") && text.contains("too long"), text.substring(0, 100));
    }

    @Test
    void stopsWhenThePdfTakesTooLong() throws Exception {
        Path file = pdf(work.resolve("slow.pdf"), 10, "text");
        try (PDDocument document = org.apache.pdfbox.Loader.loadPDF(file.toFile())) {
            assertThrows(IOException.class, () -> PdfTool.text(document, null, -1));
            assertThrows(IOException.class, () -> PdfTool.images(document, null, -1));
        }
    }

    @Test
    void givesPagesAsImagesToSeeFigures() throws Exception {
        Path file = pdf(work.resolve("figures.pdf"), 300, "a", "b", "c", "d", "e", "f");
        ToolResult some = PdfTool.read(file.toString(), "2-6", true, temp, home);
        assertEquals("Pages 2-5 of 6 as images, in order. For the next, call readPdf with images true and pages \"6-6\".", some.text());
        assertEquals(PdfTool.MAX_IMAGES, some.images().size());
        assertEquals("image/png", some.images().get(0).mimeType());
        var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(some.images().get(0).data()));
        assertEquals(PdfTool.IMAGE_PIXELS, Math.max(image.getWidth(), image.getHeight()), 1);
        boolean drawn = false;
        for (int y = 0; y < image.getHeight() && !drawn; y++) {
            for (int x = 0; x < image.getWidth(); x++) drawn |= (image.getRGB(x, y) & 0xFF) < 250;
        }
        assertTrue(drawn, "the page's text is drawn");
        assertEquals("Page 1 of 6 as images, in order.", PdfTool.read(file.toString(), "1", true, temp, home).text());
    }

    @Test
    void aScannedPdfHasNoText() throws Exception {
        assertTrue(read(pdf(work.resolve("scan.pdf"), 1, "", ""), null).contains("scanned"));
    }

    @Test
    void readsOnlyDownloads() throws Exception {
        Path own = pdf(home.resolve("Documents/private.pdf"), 1, "Private");
        assertTrue(refusal(own, null).contains("dropping it"));
        assertTrue(refusal(temp.resolve("../home/Documents/private.pdf"), null).contains("dropping it"));
        for (Path other : new Path[] {home.resolve(".hidden.pdf"), home.resolve(".local/share/Trash/files/contract.pdf"),
            home.resolve(".Trash/contract.pdf"), home.resolve(".claude/contract.pdf"), home.resolve("tool-results/contract.pdf"),
            temp.resolve("opened-in-browser.pdf"), temp.resolve("mail/contract.pdf")}) {
            assertFalse(PdfTool.isDownload(other, temp, home), other.toString());
        }
        assertTrue(PdfTool.isDownload(home.resolve(".claude-work/projects/x/y/tool-results/a.pdf"), temp, home));
        Path link = work.resolve("link.pdf");
        try {
            Files.createSymbolicLink(link, own);
        } catch (IOException | UnsupportedOperationException e) {
            return; // Windows without the right to make links
        }
        assertTrue(refusal(link, null).contains("dropping it"));
    }

    @Test
    void saysWhyAFileCannotBeRead() throws Exception {
        assertTrue(refusal(work.resolve("none.pdf"), null).contains("There is no file"));
        assertTrue(refusal(Path.of("paper.pdf"), null).contains("not absolute"));
        assertTrue(refusal(Files.writeString(work.resolve("text.pdf"), "no PDF at all"), null).contains("as a PDF"));
    }
}
