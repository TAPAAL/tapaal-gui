package net.tapaal.mcp.json;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small JSON parser and serializer with no dependencies.
 * <p>
 * Parsed values are String, Long (integral numbers that fit), Double (other numbers), Boolean,
 * List&lt;Object&gt;, LinkedHashMap&lt;String,Object&gt; (key order kept) or null.
 * {@link #write(Object)} accepts the same types, plus any other Number, Collection and Map.
 */
public final class Json {
    private static final int MAX_DEPTH = 256;

    private Json() {
    }

    /** Thrown when the input is not valid JSON. The message says what is wrong and where. */
    public static final class ParseException extends Exception {
        private final int position;

        ParseException(String message, int position) {
            super(message);
            this.position = position;
        }

        /** Zero-based character offset of the problem. */
        public int position() {
            return position;
        }
    }

    public static Object parse(String text) throws ParseException {
        Parser p = new Parser(text);
        p.skipWhitespace();
        Object value = p.readValue(0);
        p.skipWhitespace();
        if (p.pos < text.length()) {
            throw p.error("Unexpected " + p.describeCurrent() + " after the JSON value");
        }
        return value;
    }

    public static String write(Object value) {
        StringBuilder sb = new StringBuilder();
        write(value, sb);
        return sb.toString();
    }

    public static void write(Object value, StringBuilder sb) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String) {
            writeString((String) value, sb);
        } else if (value instanceof Boolean) {
            sb.append(value);
        } else if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw new IllegalArgumentException("JSON cannot represent " + d);
            }
            if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                sb.append((long) d).append(".0");
            } else {
                sb.append(d);
            }
        } else if (value instanceof Number) {
            sb.append(value);
        } else if (value instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(String.valueOf(e.getKey()), sb);
                sb.append(':');
                write(e.getValue(), sb);
            }
            sb.append('}');
        } else if (value instanceof Collection) {
            sb.append('[');
            boolean first = true;
            for (Object o : (Collection<?>) value) {
                if (!first) sb.append(',');
                first = false;
                write(o, sb);
            }
            sb.append(']');
        } else {
            throw new IllegalArgumentException("Cannot write a " + value.getClass().getName() + " as JSON");
        }
    }

    public static void writeString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20 || c == ' ' || c == ' ') {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    private static final class Parser {
        private final String text;
        private int pos;

        Parser(String text) {
            this.text = text;
        }

        ParseException error(String message) {
            return error(message, pos);
        }

        ParseException error(String message, int at) {
            int line = 1;
            int column = 1;
            for (int i = 0; i < at && i < text.length(); i++) {
                if (text.charAt(i) == '\n') {
                    line++;
                    column = 1;
                } else {
                    column++;
                }
            }
            return new ParseException(message + " at position " + at + " (line " + line + ", column " + column + ").", at);
        }

        String describeCurrent() {
            if (pos >= text.length()) return "end of input";
            char c = text.charAt(pos);
            if (c < 0x20) return String.format("control character U+%04X", (int) c);
            return "character '" + c + "'";
        }

        void skipWhitespace() {
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        Object readValue(int depth) throws ParseException {
            if (depth > MAX_DEPTH) {
                throw error("JSON is nested more than " + MAX_DEPTH + " levels deep");
            }
            if (pos >= text.length()) {
                throw error("Expected a JSON value but found end of input");
            }
            char c = text.charAt(pos);
            switch (c) {
                case '{': return readObject(depth);
                case '[': return readArray(depth);
                case '"': return readString();
                case 't': readLiteral("true"); return Boolean.TRUE;
                case 'f': readLiteral("false"); return Boolean.FALSE;
                case 'n': readLiteral("null"); return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        return readNumber();
                    }
                    throw error("Expected a JSON value but found " + describeCurrent());
            }
        }

        void readLiteral(String literal) throws ParseException {
            if (!text.startsWith(literal, pos)) {
                throw error("Expected '" + literal + "' but found " + describeCurrent());
            }
            pos += literal.length();
        }

        Map<String, Object> readObject(int depth) throws ParseException {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // '{'
            skipWhitespace();
            if (pos < text.length() && text.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (pos >= text.length() || text.charAt(pos) != '"') {
                    throw error("Expected a string key in object but found " + describeCurrent());
                }
                int keyStart = pos;
                String key = readString();
                if (map.containsKey(key)) {
                    throw error("Duplicate key \"" + key + "\" in object", keyStart);
                }
                skipWhitespace();
                expect(':');
                skipWhitespace();
                map.put(key, readValue(depth + 1));
                skipWhitespace();
                if (pos >= text.length()) {
                    throw error("Expected ',' or '}' but found end of input");
                }
                char c = text.charAt(pos);
                if (c == ',') {
                    pos++;
                } else if (c == '}') {
                    pos++;
                    return map;
                } else {
                    throw error("Expected ',' or '}' but found " + describeCurrent());
                }
            }
        }

        List<Object> readArray(int depth) throws ParseException {
            List<Object> list = new ArrayList<>();
            pos++; // '['
            skipWhitespace();
            if (pos < text.length() && text.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (true) {
                skipWhitespace();
                list.add(readValue(depth + 1));
                skipWhitespace();
                if (pos >= text.length()) {
                    throw error("Expected ',' or ']' but found end of input");
                }
                char c = text.charAt(pos);
                if (c == ',') {
                    pos++;
                } else if (c == ']') {
                    pos++;
                    return list;
                } else {
                    throw error("Expected ',' or ']' but found " + describeCurrent());
                }
            }
        }

        void expect(char c) throws ParseException {
            if (pos >= text.length() || text.charAt(pos) != c) {
                throw error("Expected '" + c + "' but found " + describeCurrent());
            }
            pos++;
        }

        String readString() throws ParseException {
            int start = pos;
            pos++; // opening quote
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (pos >= text.length()) {
                    throw error("Unterminated string starting", start);
                }
                char c = text.charAt(pos);
                if (c == '"') {
                    pos++;
                    return sb.toString();
                }
                if (c < 0x20) {
                    throw error("Unescaped " + describeCurrent() + " in string");
                }
                if (c != '\\') {
                    sb.append(c);
                    pos++;
                    continue;
                }
                pos++;
                if (pos >= text.length()) {
                    throw error("Unterminated string starting", start);
                }
                char e = text.charAt(pos);
                switch (e) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (pos + 4 >= text.length()) {
                            throw error("Incomplete \\u escape in string");
                        }
                        int code = 0;
                        for (int i = 1; i <= 4; i++) {
                            int digit = Character.digit(text.charAt(pos + i), 16);
                            if (digit < 0) {
                                throw error("Invalid hex digit in \\u escape", pos + i);
                            }
                            code = code * 16 + digit;
                        }
                        sb.append((char) code);
                        pos += 4;
                        break;
                    default:
                        throw error("Invalid escape '\\" + e + "' in string");
                }
                pos++;
            }
        }

        Object readNumber() throws ParseException {
            int start = pos;
            boolean integral = true;
            if (text.charAt(pos) == '-') pos++;
            if (pos >= text.length() || !isDigit(text.charAt(pos))) {
                throw error("Expected a digit but found " + describeCurrent());
            }
            if (text.charAt(pos) == '0') {
                pos++;
                if (pos < text.length() && isDigit(text.charAt(pos))) {
                    throw error("Numbers cannot have leading zeros", start);
                }
            } else {
                while (pos < text.length() && isDigit(text.charAt(pos))) pos++;
            }
            if (pos < text.length() && text.charAt(pos) == '.') {
                integral = false;
                pos++;
                if (pos >= text.length() || !isDigit(text.charAt(pos))) {
                    throw error("Expected a digit after the decimal point but found " + describeCurrent());
                }
                while (pos < text.length() && isDigit(text.charAt(pos))) pos++;
            }
            if (pos < text.length() && (text.charAt(pos) == 'e' || text.charAt(pos) == 'E')) {
                integral = false;
                pos++;
                if (pos < text.length() && (text.charAt(pos) == '+' || text.charAt(pos) == '-')) pos++;
                if (pos >= text.length() || !isDigit(text.charAt(pos))) {
                    throw error("Expected a digit in the exponent but found " + describeCurrent());
                }
                while (pos < text.length() && isDigit(text.charAt(pos))) pos++;
            }
            String number = text.substring(start, pos);
            if (integral) {
                try {
                    return Long.parseLong(number);
                } catch (NumberFormatException tooBig) {
                    return finite(Double.parseDouble(number), start);
                }
            }
            return finite(Double.parseDouble(number), start);
        }

        /** {@code value}, or a parse error when it is too large for a double (it could not be written back). */
        private Double finite(double value, int start) throws ParseException {
            if (Double.isInfinite(value)) throw error("Number too large", start);
            return value;
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }
    }
}
