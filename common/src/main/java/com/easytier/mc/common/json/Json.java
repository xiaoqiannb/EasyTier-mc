package com.easytier.mc.common.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal, dependency-free JSON parser (RFC 8259 subset sufficient for command
 * line tool output).
 *
 * <p>The common module deliberately has no external dependencies (it is shared
 * between loaders and must build offline), so this small recursive-descent
 * parser is used instead of Gson/Jackson. Mapping:
 * <ul>
 *   <li>object &rarr; {@link LinkedHashMap}&lt;String, Object&gt; (key order kept)</li>
 *   <li>array &rarr; {@link ArrayList}&lt;Object&gt;</li>
 *   <li>string &rarr; {@link String}, number &rarr; {@link Double}</li>
 *   <li>true/false &rarr; {@link Boolean}, null &rarr; {@code null}</li>
 * </ul>
 */
public final class Json {

    /** Guards against stack exhaustion on hostile or corrupted input. */
    private static final int MAX_DEPTH = 64;

    private final String text;
    private int pos;

    private Json(String text) {
        this.text = text;
    }

    /**
     * Parses a complete JSON document.
     *
     * @throws JsonException if the input is not well-formed JSON
     */
    public static Object parse(String text) {
        if (text == null) {
            throw new JsonException("no input");
        }
        Json parser = new Json(text);
        parser.skipWhitespace();
        Object value = parser.readValue(0);
        parser.skipWhitespace();
        if (parser.pos != text.length()) {
            throw new JsonException("unexpected trailing content at offset " + parser.pos);
        }
        return value;
    }

    private Object readValue(int depth) {
        if (depth > MAX_DEPTH) {
            throw new JsonException("nesting too deep");
        }
        if (pos >= text.length()) {
            throw new JsonException("unexpected end of input");
        }
        char c = text.charAt(pos);
        switch (c) {
            case '{':
                return readObject(depth);
            case '[':
                return readArray(depth);
            case '"':
                return readString();
            case 't':
                expectWord("true");
                return Boolean.TRUE;
            case 'f':
                expectWord("false");
                return Boolean.FALSE;
            case 'n':
                expectWord("null");
                return null;
            default:
                if (c == '-' || (c >= '0' && c <= '9')) {
                    return readNumber();
                }
                throw new JsonException("unexpected character '" + c + "' at offset " + pos);
        }
    }

    private Map<String, Object> readObject(int depth) {
        Map<String, Object> map = new LinkedHashMap<>();
        pos++; // '{'
        skipWhitespace();
        if (peek() == '}') {
            pos++;
            return map;
        }
        while (true) {
            skipWhitespace();
            if (peek() != '"') {
                throw new JsonException("expected a string key at offset " + pos);
            }
            String key = readString();
            skipWhitespace();
            if (peek() != ':') {
                throw new JsonException("expected ':' at offset " + pos);
            }
            pos++;
            skipWhitespace();
            map.put(key, readValue(depth + 1));
            skipWhitespace();
            char c = peek();
            if (c == ',') {
                pos++;
                continue;
            }
            if (c == '}') {
                pos++;
                return map;
            }
            throw new JsonException("expected ',' or '}' at offset " + pos);
        }
    }

    private List<Object> readArray(int depth) {
        List<Object> list = new ArrayList<>();
        pos++; // '['
        skipWhitespace();
        if (peek() == ']') {
            pos++;
            return list;
        }
        while (true) {
            skipWhitespace();
            list.add(readValue(depth + 1));
            skipWhitespace();
            char c = peek();
            if (c == ',') {
                pos++;
                continue;
            }
            if (c == ']') {
                pos++;
                return list;
            }
            throw new JsonException("expected ',' or ']' at offset " + pos);
        }
    }

    private String readString() {
        pos++; // opening quote
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos >= text.length()) {
                throw new JsonException("unterminated string");
            }
            char c = text.charAt(pos++);
            if (c == '"') {
                return sb.toString();
            }
            if (c == '\\') {
                if (pos >= text.length()) {
                    throw new JsonException("unterminated escape sequence");
                }
                char e = text.charAt(pos++);
                switch (e) {
                    case '"':
                        sb.append('"');
                        break;
                    case '\\':
                        sb.append('\\');
                        break;
                    case '/':
                        sb.append('/');
                        break;
                    case 'b':
                        sb.append('\b');
                        break;
                    case 'f':
                        sb.append('\f');
                        break;
                    case 'n':
                        sb.append('\n');
                        break;
                    case 'r':
                        sb.append('\r');
                        break;
                    case 't':
                        sb.append('\t');
                        break;
                    case 'u':
                        sb.append(readUnicodeEscape());
                        break;
                    default:
                        throw new JsonException("invalid escape '\\" + e + "' at offset " + (pos - 1));
                }
            } else if (c < 0x20) {
                throw new JsonException("unescaped control character in string at offset " + (pos - 1));
            } else {
                sb.append(c);
            }
        }
    }

    private char readUnicodeEscape() {
        if (pos + 4 > text.length()) {
            throw new JsonException("truncated unicode escape at offset " + pos);
        }
        int code = 0;
        for (int i = 0; i < 4; i++) {
            int digit = Character.digit(text.charAt(pos + i), 16);
            if (digit < 0) {
                throw new JsonException("invalid unicode escape at offset " + (pos + i));
            }
            code = (code << 4) | digit;
        }
        pos += 4;
        return (char) code;
    }

    private Double readNumber() {
        int start = pos;
        if (peek() == '-') {
            pos++;
        }
        if (skipDigits() == 0) {
            throw new JsonException("invalid number at offset " + start);
        }
        if (peek() == '.') {
            pos++;
            if (skipDigits() == 0) {
                throw new JsonException("invalid number fraction at offset " + start);
            }
        }
        if (peek() == 'e' || peek() == 'E') {
            pos++;
            if (peek() == '+' || peek() == '-') {
                pos++;
            }
            if (skipDigits() == 0) {
                throw new JsonException("invalid number exponent at offset " + start);
            }
        }
        try {
            return Double.valueOf(text.substring(start, pos));
        } catch (NumberFormatException e) {
            throw new JsonException("invalid number at offset " + start);
        }
    }

    private int skipDigits() {
        int start = pos;
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c < '0' || c > '9') {
                break;
            }
            pos++;
        }
        return pos - start;
    }

    private void expectWord(String word) {
        if (!text.startsWith(word, pos)) {
            throw new JsonException("unexpected token at offset " + pos);
        }
        pos += word.length();
    }

    private void skipWhitespace() {
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                pos++;
            } else {
                break;
            }
        }
    }

    private char peek() {
        return pos < text.length() ? text.charAt(pos) : '\0';
    }
}
