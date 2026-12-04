package net.tapaal.mcp.acp;

import java.io.StringReader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The agent's output read line by line, never keeping more of a line than the limit. */
class AcpConnectionLinesTest {

    @Test
    void readsLinesWithAnyLineBreak() throws Exception {
        AcpConnection.Lines lines = new AcpConnection.Lines(new StringReader("a\nb\r\nc\rd"), 100);
        assertEquals("a", lines.next());
        assertEquals("b", lines.next());
        assertEquals("c", lines.next());
        assertEquals("d", lines.next());
        assertNull(lines.next());
    }

    @Test
    void aLineOverTheLimitIsCutAndSaysSo() throws Exception {
        String longLine = "x".repeat(20_000);
        AcpConnection.Lines lines = new AcpConnection.Lines(new StringReader(longLine + "\n{\"ok\":1}\n"), 10);
        assertEquals("xxxxxxxxxx", lines.next());
        assertTrue(lines.cut());
        assertEquals("{\"ok\":1}", lines.next(), "the next line is read as usual");
        assertFalse(lines.cut());
        assertNull(lines.next());
    }
}
