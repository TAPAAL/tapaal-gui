package net.tapaal.mcp.acp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Files the user attaches to a chat message: text files and images go as their content, other files are refused. */
class AttachmentTest {
    @TempDir
    Path dir;

    @Test
    void aTextFileGoesAsItsText() throws Exception {
        Path file = Files.writeString(dir.resolve("queries.xml"), "﻿<query>EF done</query>\n");
        Attachment a = Attachment.of(file.toFile());
        assertFalse(a.isImage());
        assertEquals("<query>EF done</query>\n", a.text(), "without the byte order mark");
        assertEquals("application/xml", a.mimeType());
        assertEquals("queries.xml", a.name());
        assertEquals("23 chars", a.sizeText());
        assertEquals(Map.of("type", "resource", "resource", Map.of("uri", "attachment:queries.xml", "mimeType", "application/xml",
            "text", "<query>EF done</query>\n")), a.block(true));
        assertEquals(Map.of("type", "text", "text", "Attached file queries.xml:\n```\n<query>EF done</query>\n```"), a.block(false),
            "named in the message's text for an agent that takes no embedded files");
    }

    @Test
    void imagesAreKnownByTheirFirstBytes() throws Exception {
        Path jpeg = Files.write(dir.resolve("photo.bin"), new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00});
        Attachment a = Attachment.of(jpeg.toFile());
        assertTrue(a.isImage());
        assertEquals("image/jpeg", a.mimeType());
        assertEquals("image", a.block(true).get("type"));
        assertEquals("image/gif", Attachment.imageType("GIF89a".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("image/webp", Attachment.imageType("RIFF\0\0\0\0WEBPVP8 ".getBytes(StandardCharsets.US_ASCII)));
        assertNull(Attachment.imageType("hello".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void aPdfGoesAsAnEmbeddedDocument() throws Exception {
        byte[] bytes = "%PDF-1.7\n%\u00e2\u00e3\n".getBytes(StandardCharsets.ISO_8859_1);
        Path file = Files.write(dir.resolve("paper.pdf"), bytes);
        Attachment a = Attachment.of(file.toFile());
        assertTrue(a.isPdf());
        assertFalse(a.isImage());
        assertEquals(Map.of("type", "resource", "resource", Map.of("uri", "attachment:paper.pdf", "mimeType", "application/pdf",
            "blob", java.util.Base64.getEncoder().encodeToString(bytes))), a.block(true));
        assertEquals("13 B", a.sizeText());
    }

    @Test
    void aPastedImageGoesAsPng() throws Exception {
        Attachment a = Attachment.of(new BufferedImage(4, 3, BufferedImage.TYPE_INT_RGB), "pasted-image-1.png");
        assertTrue(a.isImage());
        assertEquals("image/png", a.mimeType());
        assertEquals("image/png", Attachment.imageType(a.data()));
        assertEquals("attachment:pasted-image-1.png", a.uri());
    }

    @Test
    void otherFilesAreRefusedWithAReason() throws Exception {
        record Case(String name, byte[] bytes, String reason) {}
        byte[] tooLong = "x".repeat(Attachment.MAX_TEXT_CHARS + 1).getBytes(StandardCharsets.US_ASCII);
        for (Case c : List.of(
            new Case("engine.bin", new byte[]{1, 2, 0, 3, (byte) 0xC3, 0x28}, "engine.bin is not a text file, an image (PNG, JPEG, GIF or WebP) or a PDF"),
            new Case("nul.txt", new byte[]{'a', 0, 'b'}, "nul.txt is not a text file"),
            new Case("long.txt", tooLong, "long.txt is too large (more than 200k characters)"))) {
            Path file = Files.write(dir.resolve(c.name()), c.bytes());
            var e = assertThrows(Attachment.Refused.class, () -> Attachment.of(file.toFile()), c.name());
            assertTrue(e.getMessage().startsWith(c.reason()), e.getMessage());
        }
        var folder = assertThrows(Attachment.Refused.class, () -> Attachment.of(dir.toFile()));
        assertTrue(folder.getMessage().contains("is a folder"), folder.getMessage());
        var missing = assertThrows(Attachment.Refused.class, () -> Attachment.of(dir.resolve("gone.txt").toFile()));
        assertTrue(missing.getMessage().contains("cannot be read"), missing.getMessage());
    }

    @Test
    void aReopenedConversationShowsAttachedFilesByName() {
        ChatModel model = new ChatModel();
        model.apply(Map.of("sessionUpdate", "user_message_chunk", "messageId", "u1", "content", Map.of("type", "text", "text", "Model this")));
        model.apply(Map.of("sessionUpdate", "user_message_chunk", "messageId", "u1", "content",
            Map.of("type", "resource", "resource", Map.of("uri", "file:///Users/me/my%20spec.md", "text", "a long specification"))));
        model.apply(Map.of("sessionUpdate", "user_message_chunk", "messageId", "u1", "content",
            Map.of("type", "image", "mimeType", "image/png", "data", "AAAA", "uri", "attachment:pasted-image-1.png")));
        assertEquals("Model this\n[Attached: my spec.md]\n[Attached: pasted-image-1.png]", model.text(model.items().get(0)));
    }

    @Test
    void aFileSentInsideTheTextKeepsItsOwnBackticksAndIsShownByNameWhenReopened() throws Exception {
        Path file = Files.writeString(dir.resolve("notes.md"), "Use ```EF done``` here");
        String text = (String) Attachment.of(file.toFile()).block(false).get("text");
        assertEquals("Attached file notes.md:\n````\nUse ```EF done``` here\n````", text, "a longer fence than the text's");
        ChatModel model = new ChatModel();
        model.apply(Map.of("sessionUpdate", "user_message_chunk", "messageId", "u1", "content", Map.of("type", "text", "text", "Read it")));
        model.apply(Map.of("sessionUpdate", "user_message_chunk", "messageId", "u1", "content", Map.of("type", "text", "text", text)));
        assertEquals("Read it\n[Attached: notes.md]", model.text(model.items().get(0)));
    }

    @Test
    void anImageMayBeAtMostWhatFitsFiveMegabytesAsBase64() throws Exception {
        assertTrue(4L * ((Attachment.MAX_IMAGE_BYTES + 2) / 3) <= 5L * 1024 * 1024);
        byte[] big = new byte[Attachment.MAX_IMAGE_BYTES + 1];
        big[0] = (byte) 0xFF; big[1] = (byte) 0xD8; big[2] = (byte) 0xFF;
        Path file = Files.write(dir.resolve("huge.jpg"), big);
        var e = assertThrows(Attachment.Refused.class, () -> Attachment.of(file.toFile()));
        assertEquals("huge.jpg is larger than 3.75 MB.", e.getMessage());
    }
}
