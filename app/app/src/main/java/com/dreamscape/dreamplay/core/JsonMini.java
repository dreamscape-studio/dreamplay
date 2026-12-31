package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal, safe JSON parser/serializer with no external dependencies.
 *
 * <p>Safety limits (compat profiles are untrusted input — users share them):
 * max 64 KiB input, max nesting depth 16, duplicate object keys rejected,
 * trailing content rejected, unescaped control characters rejected.
 * Numbers without fraction/exponent parse as Long, others as Double.
 */
public final class JsonMini {
    public static final int MAX_INPUT_CHARS = 64 * 1024;
    public static final int MAX_DEPTH = 16;

    private JsonMini() {}

    public static final class JsonException extends IllegalArgumentException {
        public JsonException(String message) { super(message); }
    }

    public static Object parse(String text) {
        if (text == null) throw new JsonException("JSON text is null");
        if (text.length() > MAX_INPUT_CHARS)
            throw new JsonException("JSON too large: " + text.length() + " chars (max " + MAX_INPUT_CHARS + ")");
        Parser p = new Parser(text);
        p.skipWs();
        Object value = p.parseValue(0);
        p.skipWs();
        if (!p.atEnd()) throw new JsonException("Trailing content after JSON value at index " + p.pos);
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object v = parse(text);
        if (!(v instanceof Map)) throw new JsonException("Top-level JSON value must be an object");
        return (Map<String, Object>) v;
    }

    public static String stringify(Object value) {
        StringBuilder sb = new StringBuilder();
        write(value, sb, 0);
        return sb.toString();
    }

    private static void write(Object v, StringBuilder sb, int depth) {
        if (depth > MAX_DEPTH) throw new JsonException("Value nested too deeply to serialize");
        if (v == null) { sb.append("null"); return; }
        if (v instanceof String s) { writeString(s, sb); return; }
        if (v instanceof Boolean || v instanceof Long || v instanceof Integer) { sb.append(v); return; }
        if (v instanceof Double d) {
            if (d.isNaN() || d.isInfinite()) throw new JsonException("Non-finite number cannot be JSON");
            sb.append(d);
            return;
        }
        if (v instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!(e.getKey() instanceof String k)) throw new JsonException("JSON object keys must be strings");
                if (!first) sb.append(',');
                first = false;
                writeString(k, sb);
                sb.append(':');
                write(e.getValue(), sb, depth + 1);
            }
            sb.append('}');
            return;
        }
        if (v instanceof List<?> list) {
            sb.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                write(list.get(i), sb, depth + 1);
            }
            sb.append(']');
            return;
        }
        throw new JsonException("Unsupported type for JSON: " + v.getClass().getName());
    }

    private static void writeString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    private static final class Parser {
        private final String s;
        private int pos;

        Parser(String s) { this.s = s; }
        boolean atEnd() { return pos >= s.length(); }

        void skipWs() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        private char peek() {
            if (atEnd()) throw new JsonException("Unexpected end of JSON");
            return s.charAt(pos);
        }

        private void expect(char c) {
            if (atEnd() || s.charAt(pos) != c)
                throw new JsonException("Expected '" + c + "' at index " + pos);
            pos++;
        }

        Object parseValue(int depth) {
            if (depth > MAX_DEPTH) throw new JsonException("JSON nested deeper than " + MAX_DEPTH);
            skipWs();
            char c = peek();
            return switch (c) {
                case '{' -> parseObject(depth);
                case '[' -> parseArray(depth);
                case '"' -> parseString();
                case 't' -> { literal("true"); yield Boolean.TRUE; }
                case 'f' -> { literal("false"); yield Boolean.FALSE; }
                case 'n' -> { literal("null"); yield null; }
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) yield parseNumber();
                    throw new JsonException("Unexpected character '" + c + "' at index " + pos);
                }
            };
        }

        private void literal(String lit) {
            if (!s.startsWith(lit, pos)) throw new JsonException("Invalid literal at index " + pos);
            pos += lit.length();
        }

        private Map<String, Object> parseObject(int depth) {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (!atEnd() && s.charAt(pos) == '}') { pos++; return map; }
            while (true) {
                skipWs();
                if (peek() != '"') throw new JsonException("Object key must be a string at index " + pos);
                String key = parseString();
                if (map.containsKey(key)) throw new JsonException("Duplicate JSON key: \"" + key + "\"");
                skipWs();
                expect(':');
                map.put(key, parseValue(depth + 1));
                skipWs();
                char c = peek();
                if (c == ',') { pos++; continue; }
                if (c == '}') { pos++; return map; }
                throw new JsonException("Expected ',' or '}' at index " + pos);
            }
        }

        private List<Object> parseArray(int depth) {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWs();
            if (!atEnd() && s.charAt(pos) == ']') { pos++; return list; }
            while (true) {
                list.add(parseValue(depth + 1));
                skipWs();
                char c = peek();
                if (c == ',') { pos++; continue; }
                if (c == ']') { pos++; return list; }
                throw new JsonException("Expected ',' or ']' at index " + pos);
            }
        }

        private String parseString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (atEnd()) throw new JsonException("Unterminated JSON string");
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c < 0x20) throw new JsonException("Unescaped control character in JSON string");
                if (c != '\\') { sb.append(c); continue; }
                if (atEnd()) throw new JsonException("Unterminated escape in JSON string");
                char e = s.charAt(pos++);
                switch (e) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (pos + 4 > s.length()) throw new JsonException("Truncated \\u escape");
                        String hex = s.substring(pos, pos + 4);
                        try {
                            sb.append((char) Integer.parseInt(hex, 16));
                        } catch (NumberFormatException ex) {
                            throw new JsonException("Invalid \\u escape: " + hex);
                        }
                        pos += 4;
                    }
                    default -> throw new JsonException("Invalid escape '\\" + e + "' in JSON string");
                }
            }
        }

        private Object parseNumber() {
            int start = pos;
            if (peek() == '-') pos++;
            while (!atEnd() && Character.isDigit(s.charAt(pos))) pos++;
            boolean floating = false;
            if (!atEnd() && s.charAt(pos) == '.') {
                floating = true;
                pos++;
                if (atEnd() || !Character.isDigit(s.charAt(pos)))
                    throw new JsonException("Invalid number at index " + start);
                while (!atEnd() && Character.isDigit(s.charAt(pos))) pos++;
            }
            if (!atEnd() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                floating = true;
                pos++;
                if (!atEnd() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                if (atEnd() || !Character.isDigit(s.charAt(pos)))
                    throw new JsonException("Invalid number exponent at index " + start);
                while (!atEnd() && Character.isDigit(s.charAt(pos))) pos++;
            }
            String num = s.substring(start, pos);
            if (num.isEmpty() || num.equals("-")) throw new JsonException("Invalid number at index " + start);
            try {
                return floating ? (Object) Double.valueOf(num) : (Object) Long.valueOf(num);
            } catch (NumberFormatException ex) {
                throw new JsonException("Invalid number: " + num);
            }
        }
    }
}
