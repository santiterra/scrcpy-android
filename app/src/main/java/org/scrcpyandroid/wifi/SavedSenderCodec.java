package org.scrcpyandroid.wifi;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-Java JSON serializer/deserializer for {@link SavedSender} lists.
 *
 * <p>Implemented without {@code org.json} so unit tests run directly on the JVM without Robolectric.
 */
public final class SavedSenderCodec {

    private static final String KEY_ID = "id";
    private static final String KEY_DISPLAY_NAME = "displayName";
    private static final String KEY_MDNS_SERVICE_NAME = "mdnsServiceName";
    private static final String KEY_LAST_IP = "lastIp";
    private static final String KEY_LAST_TCP_PORT = "lastTcpPort";
    private static final String KEY_LAST_TLS_PORT = "lastTlsPort";
    private static final String KEY_MODE = "mode";
    private static final String KEY_LAST_CONNECTED_MS = "lastConnectedMs";
    private static final String KEY_PINNED = "pinned";
    private static final String KEY_RESOLUTION_INDEX = "resolutionIndex";
    private static final String KEY_BITRATE_INDEX = "bitrateIndex";
    private static final String KEY_AUDIO_ENABLED = "audioEnabled";
    private static final String KEY_GAMEPAD_MODE = "gamepadMode";

    private static final Comparator<SavedSender> SENDER_ORDER = (a, b) -> {
        if (a.pinned != b.pinned) {
            return a.pinned ? -1 : 1;
        }
        return Long.compare(b.lastConnectedMs, a.lastConnectedMs);
    };

    private SavedSenderCodec() {
    }

    @NonNull
    public static String encodeList(@Nullable List<SavedSender> senders) {
        if (senders == null || senders.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        boolean first = true;
        for (SavedSender s : senders) {
            if (s == null) {
                continue;
            }
            if (!first) {
                sb.append(',');
            }
            first = false;
            appendSenderJson(sb, s);
        }
        sb.append(']');
        return sb.toString();
    }

    @NonNull
    public static List<SavedSender> decodeList(@Nullable String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            JsonParser parser = new JsonParser(json);
            List<Map<String, Object>> rawObjects = parser.parseArrayOfObjects();
            if (rawObjects.isEmpty()) {
                return Collections.emptyList();
            }
            List<SavedSender> result = new ArrayList<>(rawObjects.size());
            for (Map<String, Object> obj : rawObjects) {
                SavedSender sender = fromMap(obj);
                if (sender != null) {
                    result.add(sender);
                }
            }
            return Collections.unmodifiableList(result);
        } catch (IllegalArgumentException | StackOverflowError e) {
            return Collections.emptyList();
        }
    }

    /**
     * Inserts or replaces a {@link SavedSender} matching {@code sender.id}, returning a new list
     * sorted with pinned senders first, then {@code lastConnectedMs} descending.
     */
    @NonNull
    public static List<SavedSender> upsert(
            @Nullable List<SavedSender> existing,
            @NonNull SavedSender sender) {
        List<SavedSender> updated = new ArrayList<>();
        if (existing != null) {
            for (SavedSender item : existing) {
                if (item != null && !sender.id.equals(item.id)) {
                    updated.add(item);
                }
            }
        }
        updated.add(sender);
        updated.sort(SENDER_ORDER);
        return Collections.unmodifiableList(updated);
    }

    /** Returns a new unmodifiable list sorted with pinned senders first, then most recent first. */
    @NonNull
    public static List<SavedSender> sorted(@Nullable List<SavedSender> senders) {
        if (senders == null || senders.isEmpty()) {
            return Collections.emptyList();
        }
        List<SavedSender> copy = new ArrayList<>(senders.size());
        for (SavedSender s : senders) {
            if (s != null) {
                copy.add(s);
            }
        }
        copy.sort(SENDER_ORDER);
        return Collections.unmodifiableList(copy);
    }

    private static void appendSenderJson(StringBuilder sb, SavedSender s) {
        sb.append('{');
        appendStringField(sb, KEY_ID, s.id, true);
        appendStringField(sb, KEY_DISPLAY_NAME, s.displayName, false);
        appendStringField(sb, KEY_MDNS_SERVICE_NAME, s.mdnsServiceName, false);
        appendStringField(sb, KEY_LAST_IP, s.lastIp, false);
        appendLongField(sb, KEY_LAST_TCP_PORT, s.lastTcpPort);
        appendLongField(sb, KEY_LAST_TLS_PORT, s.lastTlsPort);
        appendStringField(sb, KEY_MODE, s.mode.name(), false);
        appendLongField(sb, KEY_LAST_CONNECTED_MS, s.lastConnectedMs);
        appendBooleanField(sb, KEY_PINNED, s.pinned);
        appendLongField(sb, KEY_RESOLUTION_INDEX, s.resolutionIndex);
        appendLongField(sb, KEY_BITRATE_INDEX, s.bitrateIndex);
        appendNullableBooleanField(sb, KEY_AUDIO_ENABLED, s.audioEnabled);
        appendStringField(sb, KEY_GAMEPAD_MODE, s.gamepadMode, false);
        sb.append('}');
    }

    private static void appendStringField(
            StringBuilder sb, String key, @Nullable String value, boolean first) {
        if (!first) {
            sb.append(',');
        }
        appendQuotedString(sb, key);
        sb.append(':');
        if (value == null) {
            sb.append("null");
        } else {
            appendQuotedString(sb, value);
        }
    }

    private static void appendLongField(StringBuilder sb, String key, long value) {
        sb.append(',');
        appendQuotedString(sb, key);
        sb.append(':').append(value);
    }

    private static void appendBooleanField(StringBuilder sb, String key, boolean value) {
        sb.append(',');
        appendQuotedString(sb, key);
        sb.append(':').append(value);
    }

    private static void appendNullableBooleanField(StringBuilder sb, String key, @Nullable Boolean value) {
        sb.append(',');
        appendQuotedString(sb, key);
        sb.append(':');
        if (value == null) {
            sb.append("null");
        } else {
            sb.append(value.booleanValue());
        }
    }

    private static void appendQuotedString(StringBuilder sb, String value) {
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\b':
                    sb.append("\\b");
                    break;
                case '\f':
                    sb.append("\\f");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                    break;
            }
        }
        sb.append('"');
    }

    @Nullable
    private static SavedSender fromMap(Map<String, Object> obj) {
        String id = asString(obj.get(KEY_ID));
        if (id == null || id.isEmpty()) {
            return null;
        }
        String displayName = asString(obj.get(KEY_DISPLAY_NAME));
        if (displayName == null || displayName.isEmpty()) {
            displayName = id;
        }
        String mdnsServiceName = asString(obj.get(KEY_MDNS_SERVICE_NAME));
        if (mdnsServiceName != null && mdnsServiceName.isEmpty()) {
            mdnsServiceName = null;
        }
        String lastIp = asString(obj.get(KEY_LAST_IP));
        if (lastIp != null && lastIp.isEmpty()) {
            lastIp = null;
        }
        int lastTcpPort = (int) asLong(obj.get(KEY_LAST_TCP_PORT), 0L);
        if (lastTcpPort < 0 || lastTcpPort > 65535) {
            lastTcpPort = 0;
        }
        int lastTlsPort = (int) asLong(obj.get(KEY_LAST_TLS_PORT), 0L);
        if (lastTlsPort < 0 || lastTlsPort > 65535) {
            lastTlsPort = 0;
        }
        String modeStr = asString(obj.get(KEY_MODE));
        SavedSender.Mode mode = parseMode(modeStr);
        long lastConnectedMs = asLong(obj.get(KEY_LAST_CONNECTED_MS), 0L);
        boolean pinned = asBoolean(obj.get(KEY_PINNED), false);
        int resolutionIndex = (int) asLong(obj.get(KEY_RESOLUTION_INDEX), -1L);
        int bitrateIndex = (int) asLong(obj.get(KEY_BITRATE_INDEX), -1L);
        Boolean audioEnabled = asNullableBoolean(obj.get(KEY_AUDIO_ENABLED));
        String gamepadMode = asString(obj.get(KEY_GAMEPAD_MODE));
        if (gamepadMode != null && gamepadMode.isEmpty()) {
            gamepadMode = null;
        }
        return new SavedSender(
                id,
                displayName,
                mdnsServiceName,
                lastIp,
                lastTcpPort,
                lastTlsPort,
                mode,
                lastConnectedMs,
                pinned,
                resolutionIndex,
                bitrateIndex,
                audioEnabled,
                gamepadMode);
    }

    private static SavedSender.Mode parseMode(@Nullable String modeStr) {
        if (SavedSender.Mode.TLS.name().equals(modeStr)) {
            return SavedSender.Mode.TLS;
        }
        return SavedSender.Mode.TCP_5555;
    }

    @Nullable
    private static String asString(@Nullable Object value) {
        return value instanceof String ? (String) value : null;
    }

    private static long asLong(@Nullable Object value, long defaultValue) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        return defaultValue;
    }

    private static boolean asBoolean(@Nullable Object value, boolean defaultValue) {
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        return defaultValue;
    }

    @Nullable
    private static Boolean asNullableBoolean(@Nullable Object value) {
        return value instanceof Boolean ? (Boolean) value : null;
    }

    /** Minimal recursive-descent parser for JSON arrays of objects. */
    private static final class JsonParser {
        private final String input;
        private int pos;

        JsonParser(String input) {
            this.input = input;
        }

        List<Map<String, Object>> parseArrayOfObjects() {
            skipWhitespace();
            expect('[');
            List<Map<String, Object>> list = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                pos++;
                skipWhitespace();
                if (pos < input.length()) {
                    throw new IllegalArgumentException("Trailing characters after JSON array at index " + pos);
                }
                return list;
            }
            while (true) {
                skipWhitespace();
                list.add(parseObject());
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek(']')) {
                    pos++;
                    break;
                } else {
                    throw new IllegalArgumentException("Expected ',' or ']' at index " + pos);
                }
            }
            skipWhitespace();
            if (pos < input.length()) {
                throw new IllegalArgumentException("Trailing characters after JSON array at index " + pos);
            }
            return list;
        }

        private Map<String, Object> parseObject() {
            expect('{');
            Map<String, Object> map = new HashMap<>();
            skipWhitespace();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                String key = parseString();
                skipWhitespace();
                expect(':');
                skipWhitespace();
                Object value = parseValue();
                map.put(key, value);
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek('}')) {
                    pos++;
                    break;
                } else {
                    throw new IllegalArgumentException("Expected ',' or '}' at index " + pos);
                }
            }
            return map;
        }

        @Nullable
        private Object parseValue() {
            if (pos >= input.length()) {
                throw new IllegalArgumentException("Unexpected end of JSON");
            }
            char c = input.charAt(pos);
            if (c == '"') {
                return parseString();
            } else if (c == 'n') {
                expectLiteral("null");
                return null;
            } else if (c == 't') {
                expectLiteral("true");
                return Boolean.TRUE;
            } else if (c == 'f') {
                expectLiteral("false");
                return Boolean.FALSE;
            } else if (c == '{') {
                return parseObject();
            } else if (c == '[') {
                return parseGenericArray();
            } else if (c == '-' || (c >= '0' && c <= '9')) {
                return parseNumber();
            }
            throw new IllegalArgumentException("Unexpected char '" + c + "' at index " + pos);
        }

        private List<Object> parseGenericArray() {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                skipWhitespace();
                list.add(parseValue());
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek(']')) {
                    pos++;
                    break;
                } else {
                    throw new IllegalArgumentException("Expected ',' or ']' at index " + pos);
                }
            }
            return list;
        }

        private String parseString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (pos < input.length()) {
                char c = input.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (pos >= input.length()) {
                        throw new IllegalArgumentException("Unterminated escape");
                    }
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"':
                        case '\\':
                        case '/':
                            sb.append(esc);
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
                            if (pos + 4 > input.length()) {
                                throw new IllegalArgumentException("Invalid unicode escape");
                            }
                            String hex = input.substring(pos, pos + 4);
                            pos += 4;
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                            } catch (NumberFormatException e) {
                                throw new IllegalArgumentException("Invalid unicode hex: " + hex);
                            }
                            break;
                        default:
                            throw new IllegalArgumentException("Invalid escape '\\" + esc + "'");
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated string");
        }

        private Number parseNumber() {
            int start = pos;
            if (input.charAt(pos) == '-') {
                pos++;
            }
            while (pos < input.length()) {
                char c = input.charAt(pos);
                if ((c >= '0' && c <= '9') || c == '.' || c == 'e' || c == 'E'
                        || c == '+' || c == '-') {
                    pos++;
                } else {
                    break;
                }
            }
            String token = input.substring(start, pos);
            try {
                if (token.indexOf('.') >= 0 || token.indexOf('e') >= 0 || token.indexOf('E') >= 0) {
                    return Double.parseDouble(token);
                }
                return Long.parseLong(token);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid number: " + token);
            }
        }

        private void expectLiteral(String literal) {
            if (!input.startsWith(literal, pos)) {
                throw new IllegalArgumentException("Expected '" + literal + "' at index " + pos);
            }
            pos += literal.length();
        }

        private void expect(char expected) {
            if (pos >= input.length() || input.charAt(pos) != expected) {
                throw new IllegalArgumentException("Expected '" + expected + "' at index " + pos);
            }
            pos++;
        }

        private boolean peek(char c) {
            return pos < input.length() && input.charAt(pos) == c;
        }

        private void skipWhitespace() {
            while (pos < input.length()) {
                char c = input.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                    pos++;
                } else {
                    break;
                }
            }
        }
    }
}
