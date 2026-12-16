package net.tapaal.mcp.json;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonTest {
    @Test
    void parsesAllValueTypes() throws Exception {
        Object v = Json.parse(" {\"s\":\"x\",\"i\":-42,\"d\":1.5,\"e\":2e3,\"t\":true,\"f\":false,\"n\":null,\"a\":[1,[]],\"o\":{}} ");
        Map<?, ?> m = assertInstanceOf(LinkedHashMap.class, v);
        assertEquals("x", m.get("s"));
        assertEquals(-42L, m.get("i"));
        assertEquals(1.5, m.get("d"));
        assertEquals(2000.0, m.get("e"));
        assertEquals(Boolean.TRUE, m.get("t"));
        assertEquals(Boolean.FALSE, m.get("f"));
        assertTrue(m.containsKey("n"));
        assertNull(m.get("n"));
        assertEquals(List.of(1L, List.of()), m.get("a"));
        assertEquals(Map.of(), m.get("o"));
        assertEquals(List.of("s", "i", "d", "e", "t", "f", "n", "a", "o"), new ArrayList<>(m.keySet()));
    }

    @Test
    void integerTooBigForLongBecomesDouble() throws Exception {
        assertInstanceOf(Double.class, Json.parse("123456789012345678901234567890"));
        assertEquals(Long.MAX_VALUE, Json.parse(String.valueOf(Long.MAX_VALUE)));
    }

    @Test
    void parsesEscapesAndUnicode() throws Exception {
        assertEquals("a\"b\\c/d\b\f\n\r\t", Json.parse("\"a\\\"b\\\\c\\/d\\b\\f\\n\\r\\t\""));
        assertEquals("\u00e6\u00f8\u00e5 \ud83d\ude00", Json.parse("\"\\u00e6\u00f8\\u00E5 \\ud83d\\ude00\""));
    }

    @Test
    void writesAndRoundTrips() throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("text", "line\n\"quoted\" \\ tab\t \u0001 \u00e6 \ud83d\ude00");
        m.put("n", 7L);
        m.put("i", 3);
        m.put("d", 2.5);
        m.put("whole", 4.0);
        m.put("b", true);
        m.put("z", null);
        m.put("list", List.of(1L, "two"));
        String json = Json.write(m);
        assertEquals("{\"text\":\"line\\n\\\"quoted\\\" \\\\ tab\\t \\u0001 \u00e6 \ud83d\ude00\",\"n\":7,\"i\":3,\"d\":2.5,\"whole\":4.0,\"b\":true,\"z\":null,\"list\":[1,\"two\"]}", json);
        Map<?, ?> back = (Map<?, ?>) Json.parse(json);
        assertEquals(m.get("text"), back.get("text"));
        assertEquals(4.0, back.get("whole"));
    }

    @Test
    void rejectsNonFiniteNumbers() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> Json.write(Double.NaN));
        // a number beyond a double is a parse error, not an Infinity that writing back would fail on
        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse("1e400")).getMessage().startsWith("Number too large"));
        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse("{\"x\": -1e400}")).getMessage().startsWith("Number too large"));
        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse("1" + "0".repeat(400))).getMessage().startsWith("Number too large"));
        assertEquals(0.0, Json.parse("1e-400"));
    }

    @Test
    void errorsSayWhatAndWhere() {
        Json.ParseException e = assertThrows(Json.ParseException.class, () -> Json.parse("{\"a\":1,\n \"b\": tru}"));
        assertEquals(14, e.position());
        assertEquals("Expected 'true' but found character 't' at position 14 (line 2, column 7).", e.getMessage());

        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse("[1,2")).getMessage().startsWith("Expected ',' or ']' but found end of input"));
        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse("{} x")).getMessage().startsWith("Unexpected character 'x' after the JSON value"));
        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse("\"abc")).getMessage().startsWith("Unterminated string"));
        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse("\"a\nb\"")).getMessage().startsWith("Unescaped control character U+000A"));
        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse("01")).getMessage().startsWith("Numbers cannot have leading zeros"));
        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse("{\"a\":1,\"a\":2}")).getMessage().startsWith("Duplicate key \"a\""));
        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse("")).getMessage().startsWith("Expected a JSON value but found end of input"));
        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse("\"\\x\"")).getMessage().startsWith("Invalid escape"));
    }

    @Test
    void rejectsDeepNesting() {
        String deep = "[".repeat(10_000) + "]".repeat(10_000);
        assertTrue(assertThrows(Json.ParseException.class, () -> Json.parse(deep)).getMessage().contains("nested more than"));
    }
}
