package net.tapaal.mcp.acp;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A file the user attached to a chat message (dropped on the chat, or an image pasted): its content goes to the agent
 * with the message, so that the agent needs no access to the user's files. A text file goes as its text, an image
 * (PNG, JPEG, GIF, WebP) as the image, a PDF as the document; other files are refused ({@link Refused}).
 *
 * @param name     the name shown to the user and the agent
 * @param uri      where it came from (a file: URI), or an attachment: URI for a pasted image
 * @param mimeType its media type
 * @param text     a text file's text, else null
 * @param data     an image's or a PDF's bytes, else null
 */
public record Attachment(String name, String uri, String mimeType, String text, byte[] data) {

    /** At most this many characters of text per file (as exportNet's answers): more would fill the agent's context. */
    public static final int MAX_TEXT_CHARS = 200_000;
    /** At most this many bytes per image: 5 MB, the size Claude takes, once encoded as base64 (4 characters per 3 bytes). */
    public static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024 / 4 * 3;
    private static final String IMAGE_LIMIT_TEXT = String.format(Locale.ROOT, "%.2f MB", MAX_IMAGE_BYTES / (1024.0 * 1024.0));
    /** At most this many bytes per PDF (Claude takes requests of up to 32 MB, base64 included, and up to 100 pages). */
    public static final int MAX_PDF_BYTES = 10 * 1024 * 1024;
    public static final String PDF = "application/pdf";
    /** At most this many attachments per message. */
    public static final int MAX_PER_MESSAGE = 10;

    /** Why a file cannot be attached, as a sentence for the user. */
    public static final class Refused extends Exception {
        public Refused(String message) {
            super(message);
        }
    }

    public boolean isImage() {
        return mimeType.startsWith("image/");
    }

    public boolean isPdf() {
        return PDF.equals(mimeType);
    }

    /** Its size for the user: an image's or a PDF's bytes, a text's characters. */
    public String sizeText() {
        if (data != null) {
            long n = data.length;
            if (n < 1024) return n + " B";
            if (n < 1024 * 1024) return Math.round(n / 1024.0) + " KB";
            return String.format(Locale.ROOT, "%.1f MB", n / (1024.0 * 1024.0));
        }
        int n = text.length();
        return n < 1000 ? n + " chars" : Math.round(n / 1000.0) + "k chars";
    }

    /** The file as an attachment: a text file's text or an image's bytes. */
    public static Attachment of(File file) throws Refused {
        String name = file.getName();
        if (file.isDirectory()) throw new Refused(name + " is a folder; drop the files in it instead.");
        if (!file.isFile() || !file.canRead()) throw new Refused(name + " cannot be read.");
        long size = file.length();
        // its name only: the folders it is in (the user's name among them) are not the agent's business
        String uri = "attachment:" + name;
        byte[] head;
        try (InputStream in = Files.newInputStream(file.toPath())) {
            head = in.readNBytes(16);
        } catch (IOException e) {
            throw new Refused(name + " cannot be read (" + e.getMessage() + ").");
        }
        String image = imageType(head);
        if (image != null) {
            if (size > MAX_IMAGE_BYTES) throw new Refused(name + " is larger than " + IMAGE_LIMIT_TEXT + ".");
            return new Attachment(name, uri, image, null, read(file));
        }
        if (startsWith(head, "%PDF")) {
            if (size > MAX_PDF_BYTES) throw new Refused(name + " is larger than " + MAX_PDF_BYTES / (1024 * 1024) + " MB.");
            return new Attachment(name, uri, PDF, null, read(file));
        }
        // UTF-8 takes at most 4 bytes a character: a larger file has too many characters for certain
        if (size > 4L * MAX_TEXT_CHARS) throw new Refused(name + " is too large (more than " + MAX_TEXT_CHARS / 1000 + "k characters).");
        String text = utf8(read(file));
        if (text == null) throw new Refused(name + " is not a text file, an image (PNG, JPEG, GIF or WebP) or a PDF.");
        if (text.length() > MAX_TEXT_CHARS) throw new Refused(name + " is too large (more than " + MAX_TEXT_CHARS / 1000 + "k characters).");
        return new Attachment(name, uri, textType(name), text, null);
    }

    /** A pasted image, as PNG. */
    public static Attachment of(BufferedImage image, String name) throws Refused {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            if (!javax.imageio.ImageIO.write(image, "png", out)) throw new Refused("The pasted image cannot be read.");
        } catch (IOException e) {
            throw new Refused("The pasted image cannot be read (" + e.getMessage() + ").");
        }
        if (out.size() > MAX_IMAGE_BYTES) throw new Refused("The pasted image is larger than " + IMAGE_LIMIT_TEXT + " as PNG.");
        return new Attachment(name, "attachment:" + name, "image/png", null, out.toByteArray());
    }

    /**
     * The attachment as an ACP content block. An image as an image block (only for an agent that takes images); a PDF as
     * an embedded resource with its bytes (only for an agent that takes embedded resources); a text as an embedded
     * resource when the agent takes them, else as a text block that names the file.
     */
    public Map<String, Object> block(boolean embeddedContext) {
        Map<String, Object> block = new LinkedHashMap<>();
        if (isPdf()) {
            Map<String, Object> resource = new LinkedHashMap<>();
            resource.put("uri", uri);
            resource.put("mimeType", mimeType);
            resource.put("blob", Base64.getEncoder().encodeToString(data));
            block.put("type", "resource");
            block.put("resource", resource);
        } else if (isImage()) {
            block.put("type", "image");
            block.put("mimeType", mimeType);
            block.put("data", Base64.getEncoder().encodeToString(data));
            block.put("uri", uri);
        } else if (embeddedContext) {
            Map<String, Object> resource = new LinkedHashMap<>();
            resource.put("uri", uri);
            resource.put("mimeType", mimeType);
            resource.put("text", text);
            block.put("type", "resource");
            block.put("resource", resource);
        } else {
            block.put("type", "text");
            String fence = fence(text);
            block.put("text", INLINE_PREFIX + name + ":\n" + fence + "\n" + text + (text.endsWith("\n") ? "" : "\n") + fence);
        }
        return block;
    }

    /** How a text file sent inside the message's text starts (for an agent that takes no embedded files). */
    public static final String INLINE_PREFIX = "Attached file ";

    /** A code fence longer than any run of backticks in the text, so that the text cannot end it. */
    private static String fence(String text) {
        int longest = 0, run = 0;
        for (int i = 0; i < text.length(); i++) {
            run = text.charAt(i) == '`' ? run + 1 : 0;
            longest = Math.max(longest, run);
        }
        return "`".repeat(Math.max(3, longest + 1));
    }

    private static byte[] read(File file) throws Refused {
        try {
            return Files.readAllBytes(file.toPath());
        } catch (IOException e) {
            throw new Refused(file.getName() + " cannot be read (" + e.getMessage() + ").");
        }
    }

    /** The bytes as UTF-8 text (a byte order mark dropped), or null when they are not text. */
    static String utf8(byte[] bytes) {
        try {
            String text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
            if (text.indexOf('\0') >= 0) return null;
            return text.startsWith("﻿") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** The image type the bytes start with, or null. */
    static String imageType(byte[] head) {
        if (head.length >= 8 && (head[0] & 0xFF) == 0x89 && startsWith(head, 1, "PNG")) return "image/png";
        if (head.length >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) return "image/jpeg";
        if (startsWith(head, "GIF8")) return "image/gif";
        if (startsWith(head, "RIFF") && startsWith(head, 8, "WEBP")) return "image/webp";
        return null;
    }

    private static String textType(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".md")) return "text/markdown";
        if (lower.endsWith(".xml") || lower.endsWith(".pnml") || lower.endsWith(".tapn")) return "application/xml";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".csv")) return "text/csv";
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
        return "text/plain";
    }

    private static boolean startsWith(byte[] bytes, String ascii) {
        return startsWith(bytes, 0, ascii);
    }

    private static boolean startsWith(byte[] bytes, int at, String ascii) {
        if (bytes.length < at + ascii.length()) return false;
        for (int i = 0; i < ascii.length(); i++) {
            if (bytes[at + i] != (byte) ascii.charAt(i)) return false;
        }
        return true;
    }
}
