package io.github.beckettech.opentvhome;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal JSON reader for home.json. Avoids android.jar's stub org.json so SelfCheck can run on a plain JVM. */
final class Json {

    static Object read(String s) {
        if (s == null) throw new IllegalArgumentException("empty json");
        Json j = new Json(s);
        Object v = j.value();
        j.skip();
        if (j.i != j.s.length()) throw j.fail("trailing content");
        return v;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(String s) {
        Object v = read(s);
        if (!(v instanceof Map)) throw new IllegalArgumentException("expected an object");
        return (Map<String, Object>) v;
    }

    private final String s;
    private int i;

    private Json(String s) { this.s = s; }

    private Object value() {
        skip();
        if (i >= s.length()) throw fail("unexpected end");
        char c = s.charAt(i);
        if (c == '{') return object();
        if (c == '[') return array();
        if (c == '"') return string();
        if (c == 't' || c == 'f' || c == 'n' || c == '-' || (c >= '0' && c <= '9')) return literal();
        throw fail("unexpected " + c);
    }

    private Map<String, Object> object() {
        i++; // {
        Map<String, Object> m = new LinkedHashMap<>();
        skip();
        if (peek('}')) { i++; return m; }
        while (true) {
            skip();
            if (i >= s.length() || s.charAt(i) != '"') throw fail("expected key");
            String k = string();
            skip();
            if (!peek(':')) throw fail("expected ':'");
            i++;
            m.put(k, value());
            skip();
            if (peek('}')) { i++; return m; }
            if (!peek(',')) throw fail("expected ',' or '}'");
            i++;
        }
    }

    private List<Object> array() {
        i++; // [
        List<Object> a = new ArrayList<>();
        skip();
        if (peek(']')) { i++; return a; }
        while (true) {
            a.add(value());
            skip();
            if (peek(']')) { i++; return a; }
            if (!peek(',')) throw fail("expected ',' or ']'");
            i++;
        }
    }

    private String string() {
        i++; // "
        StringBuilder b = new StringBuilder();
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c == '\\') {
                if (i >= s.length()) throw fail("unterminated escape");
                char e = s.charAt(i++);
                switch (e) {
                    case '"': case '\\': case '/': b.append(e); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'u':
                        if (i + 4 > s.length()) throw fail("short unicode escape");
                        try { b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); }
                        catch (NumberFormatException ex) { throw fail("bad unicode escape"); }
                        i += 4;
                        break;
                    default: throw fail("bad escape");
                }
            } else if (c < 0x20) {
                throw fail("unescaped control");
            } else {
                b.append(c);
            }
        }
        throw fail("unterminated string");
    }

    private Object literal() {
        if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
        if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
        if (s.startsWith("null", i)) { i += 4; return null; }
        int start = i;
        if (s.charAt(i) == '-') i++;
        if (i >= s.length() || s.charAt(i) < '0' || s.charAt(i) > '9') throw fail("bad number");
        if (s.charAt(i) == '0') i++;
        else while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        if (i < s.length() && s.charAt(i) == '.') {
            i++;
            if (i >= s.length() || s.charAt(i) < '0' || s.charAt(i) > '9') throw fail("bad number");
            while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        }
        if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            i++;
            if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
            if (i >= s.length() || s.charAt(i) < '0' || s.charAt(i) > '9') throw fail("bad number");
            while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        }
        String n = s.substring(start, i);
        try {
            if (n.indexOf('.') >= 0 || n.indexOf('e') >= 0 || n.indexOf('E') >= 0) return Double.valueOf(n);
            long v = Long.parseLong(n);
            if (v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE) return (int) v;
            return v;
        } catch (NumberFormatException e) {
            throw fail("bad number");
        }
    }

    private void skip() {
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++;
            else break;
        }
    }

    private boolean peek(char c) { return i < s.length() && s.charAt(i) == c; }

    private IllegalArgumentException fail(String why) {
        return new IllegalArgumentException(why + " at " + i);
    }
}
