package net.supersonic.mesh;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Talks to the Supersonic launcher through two small JSON files (paths come from -D arguments):
 * <ul>
 *   <li>{@code supersonic.mesh.request}: written by the launcher before start (mode mesh/fallback, GPU info)</li>
 *   <li>{@code supersonic.mesh.state}: written here, read by the launcher after the game exited</li>
 * </ul>
 * Without the launcher (no -D arguments) the mod stays in fallback mode.
 */
public final class LauncherLink {
    public static final String REQUEST_PROPERTY = "supersonic.mesh.request";
    public static final String STATE_PROPERTY = "supersonic.mesh.state";

    private LauncherLink() {}

    /** Reads the request file. Empty map when missing or unreadable. */
    public static Map<String, Object> readRequest() {
        String path = System.getProperty(REQUEST_PROPERTY);
        if (path == null || path.isBlank()) return new LinkedHashMap<>();
        try {
            return parseFlat(Files.readString(Paths.get(path), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return new LinkedHashMap<>();
        }
    }

    /** Writes the state file atomically. Never throws. */
    public static void writeState(String state, String reason, boolean nativeLoaded) {
        String path = System.getProperty(STATE_PROPERTY);
        if (path == null || path.isBlank()) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("state", state);
        m.put("reason", reason == null ? "" : reason);
        m.put("native", nativeLoaded);
        m.put("time", System.currentTimeMillis() / 1000.0);
        try {
            Path target = Paths.get(path);
            if (target.getParent() != null) Files.createDirectories(target.getParent());
            Path tmp = Paths.get(path + ".tmp");
            Files.writeString(tmp, toJson(m), StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException ignored) {
            // the launcher just gets no answer; nothing else depends on this file
        }
    }

    // ---- tiny JSON (flat objects with string / number / boolean / null values only) ----

    public static String toJson(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(quote(e.getKey())).append(':');
            Object v = e.getValue();
            if (v == null) sb.append("null");
            else if (v instanceof Number || v instanceof Boolean) sb.append(v);
            else sb.append(quote(v.toString()));
        }
        return sb.append('}').toString();
    }

    private static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    public static Map<String, Object> parseFlat(String json) {
        Map<String, Object> out = new LinkedHashMap<>();
        int[] pos = {0};
        skipWs(json, pos);
        expect(json, pos, '{');
        skipWs(json, pos);
        if (peek(json, pos) == '}') return out;
        while (true) {
            skipWs(json, pos);
            String key = readString(json, pos);
            skipWs(json, pos);
            expect(json, pos, ':');
            skipWs(json, pos);
            out.put(key, readValue(json, pos));
            skipWs(json, pos);
            char c = json.charAt(pos[0]++);
            if (c == '}') return out;
            if (c != ',') throw new IllegalArgumentException("expected , or } at " + pos[0]);
        }
    }

    private static Object readValue(String s, int[] pos) {
        char c = peek(s, pos);
        if (c == '"') return readString(s, pos);
        if (s.startsWith("true", pos[0])) { pos[0] += 4; return Boolean.TRUE; }
        if (s.startsWith("false", pos[0])) { pos[0] += 5; return Boolean.FALSE; }
        if (s.startsWith("null", pos[0])) { pos[0] += 4; return null; }
        int start = pos[0];
        while (pos[0] < s.length() && "+-0123456789.eE".indexOf(s.charAt(pos[0])) >= 0) pos[0]++;
        if (start == pos[0]) throw new IllegalArgumentException("unsupported value at " + start);
        return Double.valueOf(s.substring(start, pos[0]));
    }

    private static String readString(String s, int[] pos) {
        expect(s, pos, '"');
        StringBuilder sb = new StringBuilder();
        while (true) {
            char c = s.charAt(pos[0]++);
            if (c == '"') return sb.toString();
            if (c != '\\') { sb.append(c); continue; }
            char e = s.charAt(pos[0]++);
            switch (e) {
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'u': sb.append((char) Integer.parseInt(s.substring(pos[0], pos[0] + 4), 16)); pos[0] += 4; break;
                default: sb.append(e);                           // \" \\ \/
            }
        }
    }

    private static void skipWs(String s, int[] pos) {
        while (pos[0] < s.length() && Character.isWhitespace(s.charAt(pos[0]))) pos[0]++;
    }

    private static char peek(String s, int[] pos) {
        return s.charAt(pos[0]);
    }

    private static void expect(String s, int[] pos, char c) {
        if (s.charAt(pos[0]) != c) throw new IllegalArgumentException("expected " + c + " at " + pos[0]);
        pos[0]++;
    }
}
