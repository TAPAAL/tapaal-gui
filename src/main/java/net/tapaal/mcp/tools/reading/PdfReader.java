package net.tapaal.mcp.tools.reading;

import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.apache.pdfbox.text.PDFTextStripper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads one PDF for {@link PdfTool}, in a process of its own: a small file can unpack to a page that takes minutes or
 * all memory, which must not be TAPAAL's, where the user has unsaved nets. {@link #main} gets the PDF on its standard
 * input and writes the answer, as {@link #write} does, to its standard output.
 */
final class PdfReader {
    private PdfReader() {}

    private static final Pattern PAGES = Pattern.compile("(\\d{1,6})(?:\\s*-\\s*(\\d{1,6}))?");
    /** A page larger than this as PNG (one with photos) goes as JPEG. */
    private static final int MAX_PNG_BYTES = 1024 * 1024;
    /** An answer begins with this: Java itself writes to the standard output when it runs out of memory. */
    private static final int ANSWER = 0x50444641;
    /** No text or image of an answer is larger. */
    private static final int MAX_PART_BYTES = 32 * 1024 * 1024;
    /** Pages without text are named one by one up to about this much text before the first page that has some. */
    private static final int MAX_EMPTY_CHARS = 1000;

    /** PDFBox warns about every odd font; kept here, since the log manager holds loggers only weakly. */
    private static final Logger PDFBOX_LOG = Logger.getLogger("org.apache.pdfbox");
    private static final Logger FONTBOX_LOG = Logger.getLogger("org.apache.fontbox");

    /** @param args whether to give images ("true" or "false"), the pages ("" for all), and the milliseconds it may take */
    public static void main(String[] args) throws IOException {
        // TAPAAL kills this process when its time is up; this is for when TAPAAL itself has ended
        Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(Long.parseLong(args[2]) + 5000);
            } catch (InterruptedException ignored) {
                // ends now
            }
            Runtime.getRuntime().halt(1);
        });
        watchdog.setDaemon(true);
        watchdog.start();
        PDFBOX_LOG.setLevel(Level.SEVERE);
        FONTBOX_LOG.setLevel(Level.SEVERE);
        ImageIO.setUseCache(false); // its files would stay when this process is killed
        byte[] pdf = System.in.readAllBytes();
        ToolResult answer = read(pdf, args[1], Boolean.parseBoolean(args[0]));
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(FileDescriptor.out))) {
            write(answer, out);
        }
        Runtime.getRuntime().halt(0); // whatever threads the PDF's reading left
    }

    static ToolResult read(byte[] pdf, String pages, boolean images) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return images ? images(document, pages) : ToolResult.ok(text(document, pages));
        } catch (InvalidPasswordException e) {
            return ToolResult.error("The PDF is protected by a password, so TAPAAL cannot read it.");
        } catch (ToolException e) {
            return ToolResult.error(e.getMessage());
        } catch (IOException | RuntimeException e) {
            return ToolResult.error("TAPAAL could not read the file as a PDF (" + e.getMessage() + ").");
        }
    }

    static void write(ToolResult answer, DataOutputStream out) throws IOException {
        out.writeInt(ANSWER);
        out.writeBoolean(answer.isError());
        writeBytes(answer.text().getBytes(StandardCharsets.UTF_8), out);
        out.writeInt(answer.images().size());
        for (ToolResult.Image image : answer.images()) {
            out.writeUTF(image.mimeType());
            writeBytes(image.data(), out);
        }
    }

    private static void writeBytes(byte[] bytes, DataOutputStream out) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    /** The answer {@link #write} wrote; an IOException when the process ended before it had written all. */
    static ToolResult readAnswer(DataInputStream in) throws IOException {
        if (in.readInt() != ANSWER) throw new IOException("no answer");
        boolean error = in.readBoolean();
        String text = new String(readBytes(in), StandardCharsets.UTF_8);
        List<ToolResult.Image> images = new ArrayList<>();
        for (int left = in.readInt(); left > 0; left--) images.add(new ToolResult.Image(in.readUTF(), readBytes(in)));
        return new ToolResult(text, error, images);
    }

    private static byte[] readBytes(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX_PART_BYTES) throw new IOException("no answer");
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return bytes;
    }

    private static String text(PDDocument document, String pages) throws IOException, ToolException {
        int count = document.getNumberOfPages();
        int[] range = range(pages, count);
        int first = range[0];
        int last = range[1];
        // in the order of the file, not by position: the columns of a paper stay apart
        PDFTextStripper stripper = new PDFTextStripper();
        StringBuilder out = new StringBuilder();
        boolean any = false;
        int page = first;
        for (; page <= last; page++) {
            stripper.setStartPage(page);
            stripper.setEndPage(page);
            String text = stripper.getText(document).strip();
            // an empty cover does not keep a long second page out
            if ((any || out.length() > MAX_EMPTY_CHARS) && out.length() + text.length() > PdfTool.MAX_CHARS) break;
            any |= !text.isEmpty();
            out.append("--- Page ").append(page).append(" of ").append(count).append(" ---\n");
            if (text.length() > PdfTool.MAX_CHARS) {
                out.append(text, 0, PdfTool.MAX_CHARS).append("\n(The rest of this page is left out: it is too long.)");
            } else {
                out.append(text.isEmpty() ? "(no text)" : text);
            }
            out.append("\n\n");
        }
        String rest = page <= last ? "The document goes on: call readPdf with pages \"" + page + "-" + last + "\".\n" : "";
        if (!any) {
            return "Pages " + first + "-" + (page - 1) + " of " + count + " have no text: they are probably scanned images. "
                + "Call readPdf with images true to see them. " + rest;
        }
        return out + rest;
    }

    /** The first and last page {@code pages} names ("5" or "5-12"); all {@code count} when it is blank. */
    private static int[] range(String pages, int count) throws ToolException {
        if (pages.isBlank()) return new int[] {1, count};
        Matcher m = PAGES.matcher(pages.strip());
        if (!m.matches()) throw new ToolException("`pages` is \"" + pages + "\"; give one page or a range, like 5 or 5-12.");
        int first = Integer.parseInt(m.group(1));
        int last = m.group(2) == null ? first : Math.min(count, Integer.parseInt(m.group(2)));
        if (first < 1 || first > count || last < first) {
            throw new ToolException("There are no pages " + pages + "; the PDF has pages 1-" + count + ".");
        }
        return new int[] {first, last};
    }

    /** Draws pages, and notes when an image on them (or a form) could not be drawn: PDFBox only logs it and leaves it out. */
    private static final class Renderer extends PDFRenderer {
        private boolean imageMissing;

        Renderer(PDDocument document) {
            super(document);
            setSubsamplingAllowed(true); // a large photo is read at the size it is drawn
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            return new PageDrawer(parameters) {
                @Override
                protected void operatorException(Operator operator, List<COSBase> operands, IOException e) throws IOException {
                    if (operator.getName().equals("Do") || operator.getName().equals("BI")) imageMissing = true;
                    super.operatorException(operator, operands, e);
                }
            };
        }
    }

    private static ToolResult images(PDDocument document, String pages) throws IOException, ToolException {
        int count = document.getNumberOfPages();
        int[] range = range(pages, count);
        int first = range[0];
        int last = Math.min(range[1], first + PdfTool.MAX_IMAGES - 1);
        Renderer renderer = new Renderer(document);
        List<ToolResult.Image> images = new ArrayList<>();
        for (int page = first; page <= last; page++) {
            PDRectangle box = document.getPage(page - 1).getCropBox();
            float scale = PdfTool.IMAGE_PIXELS / Math.max(1, Math.max(box.getWidth(), box.getHeight()));
            images.add(encoded(renderer.renderImage(page - 1, scale, ImageType.RGB)));
        }
        String text = (first == last ? "Page " + first : "Pages " + first + "-" + last) + " of " + count + " as images, in order.";
        if (last < range[1]) text += " For the next, call readPdf with images true and pages \"" + (last + 1) + "-" + range[1] + "\".";
        if (renderer.imageMissing) {
            text += " Some images in the PDF are left out (blank) here: they are damaged, or in a format TAPAAL cannot read (such as JPEG 2000). Do not take them for empty.";
        }
        return ToolResult.ok(text, images);
    }

    private static ToolResult.Image encoded(BufferedImage image) throws IOException {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(image, "png", png);
        if (png.size() <= MAX_PNG_BYTES) return new ToolResult.Image("image/png", png.toByteArray());
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", jpeg);
        return new ToolResult.Image("image/jpeg", jpeg.toByteArray());
    }
}
