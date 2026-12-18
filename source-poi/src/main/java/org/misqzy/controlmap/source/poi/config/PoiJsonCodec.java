package org.misqzy.controlmap.source.poi.config;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiType;

/**
 * Dependency-free JSON serializer and recursive-descent parser for {@link PoiMarker} collections.
 */
public final class PoiJsonCodec {
    public static final String FORMAT_ID = "controlmap-poi";
    public static final int FORMAT_VERSION = 1;
    private static final String SAFE_ID = "[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}";

    private PoiJsonCodec() {
    }

    public record ParseResult(List<PoiMarker> markers, int invalidEntries) {
        public ParseResult {
            markers = List.copyOf(markers);
        }
    }

    public static String encode(Collection<PoiMarker> markers) {
        List<PoiMarker> ordered = markers.stream()
                .sorted(Comparator.comparing(PoiMarker::id))
                .toList();
        var sb = new StringBuilder(Math.max(128, ordered.size() * 256));
        sb.append("{\n");
        sb.append("  \"format\": ").append(quote(FORMAT_ID)).append(",\n");
        sb.append("  \"version\": ").append(FORMAT_VERSION).append(",\n");
        sb.append("  \"markers\": [");
        if (!ordered.isEmpty()) {
            sb.append('\n');
        }
        for (int i = 0; i < ordered.size(); i++) {
            PoiMarker m = ordered.get(i);
            sb.append("    {\n");
            field(sb, "id", quote(m.id()), true);
            field(sb, "type", quote(m.typeId()), true);
            field(sb, "ownerUuid", quote(m.ownerUuid().toString()), true);
            field(sb, "ownerName", quote(m.ownerName()), true);
            field(sb, "worldUuid", quote(m.worldUuid().toString()), true);
            field(sb, "worldName", quote(m.worldName()), true);
            field(sb, "x", formatDouble(m.x()), true);
            field(sb, "y", formatDouble(m.y()), true);
            field(sb, "z", formatDouble(m.z()), true);
            field(sb, "icon", quote(m.iconId()), true);
            field(sb, "name", m.customName() == null ? "null" : quote(m.customName()), true);
            field(sb, "description", m.description() == null ? "null" : quote(m.description()), true);
            sb.append("      \"locales\": ");
            appendStringMap(sb, m.locales());
            sb.append(",\n");
            field(sb, "createdAt", Long.toString(m.createdAt()), false);
            sb.append("    }");
            if (i + 1 < ordered.size()) {
                sb.append(',');
            }
            sb.append('\n');
        }
        sb.append(ordered.isEmpty() ? "]\n" : "  ]\n");
        sb.append("}\n");
        return sb.toString();
    }

    public static ParseResult decode(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("JSON payload is empty");
        }
        String sanitized = json.charAt(0) == '\uFEFF' ? json.substring(1) : json;
        if (sanitized.isBlank()) {
            throw new IllegalArgumentException("JSON payload is empty");
        }
        Object root = new Parser(sanitized).parseRoot();
        List<?> rawMarkers;
        if (root instanceof Map<?, ?> obj) {
            Object format = obj.get("format");
            if (format != null && !FORMAT_ID.equals(String.valueOf(format))) {
                throw new IllegalArgumentException("Unsupported export format: " + format);
            }
            Object markersNode = obj.get("markers");
            if (!(markersNode instanceof List<?> list)) {
                throw new IllegalArgumentException("Missing 'markers' array in POI JSON");
            }
            rawMarkers = list;
        } else if (root instanceof List<?> list) {
            rawMarkers = list;
        } else {
            throw new IllegalArgumentException("Expected a JSON object or array");
        }

        List<PoiMarker> parsed = new ArrayList<>();
        int invalid = 0;
        for (Object item : rawMarkers) {
            if (!(item instanceof Map<?, ?> map)) {
                invalid++;
                continue;
            }
            PoiMarker marker = parseMarker(map);
            if (marker == null) {
                invalid++;
            } else {
                parsed.add(marker);
            }
        }
        return new ParseResult(parsed, invalid);
    }

    private static @Nullable PoiMarker parseMarker(Map<?, ?> map) {
        String id = stringOrNull(map.get("id"));
        String type = stringOrNull(map.get("type"));
        String ownerUuidRaw = stringOrNull(map.get("ownerUuid"));
        String worldUuidRaw = stringOrNull(map.get("worldUuid"));
        Double x = doubleOrNull(map.get("x"));
        Double y = doubleOrNull(map.get("y"));
        Double z = doubleOrNull(map.get("z"));
        if (id == null || !id.matches(SAFE_ID)
                || type == null || type.isBlank()
                || ownerUuidRaw == null || worldUuidRaw == null
                || x == null || y == null || z == null
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return null;
        }
        try {
            UUID ownerUuid = UUID.fromString(ownerUuidRaw);
            UUID worldUuid = UUID.fromString(worldUuidRaw);
            String ownerName = stringOrDefault(map.get("ownerName"), ownerUuid.toString());
            String worldName = stringOrDefault(map.get("worldName"), worldUuid.toString());
            String iconId = stringOrDefault(map.get("icon"), "default").toLowerCase(Locale.ROOT);
            String name = blankToNull(stringOrNull(map.get("name")));
            String description = blankToNull(stringOrNull(map.get("description")));
            long createdAt = longOrDefault(map.get("createdAt"), System.currentTimeMillis());

            Map<String, String> locales = new TreeMap<>();
            Object rawLocales = map.get("locales");
            if (rawLocales instanceof Map<?, ?> locMap) {
                for (var entry : locMap.entrySet()) {
                    if (entry.getKey() instanceof String key && entry.getValue() instanceof String val && !val.isBlank()) {
                        locales.put(PoiType.normalizeLocale(key), val.strip());
                    }
                }
            }
            return new PoiMarker(
                    id.strip(),
                    type.strip().toLowerCase(Locale.ROOT),
                    ownerUuid,
                    ownerName,
                    worldUuid,
                    worldName,
                    x, y, z,
                    iconId,
                    name,
                    description,
                    Map.copyOf(locales),
                    createdAt
            );
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static void field(StringBuilder sb, String key, String rawJsonValue, boolean comma) {
        sb.append("      ").append(quote(key)).append(": ").append(rawJsonValue);
        if (comma) {
            sb.append(',');
        }
        sb.append('\n');
    }

    private static void appendStringMap(StringBuilder sb, Map<String, String> map) {
        if (map.isEmpty()) {
            sb.append("{}");
            return;
        }
        sb.append('{');
        int idx = 0;
        for (var entry : map.entrySet()) {
            if (idx++ > 0) {
                sb.append(", ");
            }
            sb.append(quote(entry.getKey())).append(": ").append(quote(entry.getValue()));
        }
        sb.append('}');
    }

    private static String formatDouble(double value) {
        return Double.isFinite(value) ? Double.toString(value) : "0.0";
    }

    private static String quote(String text) {
        var sb = new StringBuilder(text.length() + 2);
        sb.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static @Nullable String stringOrNull(@Nullable Object value) {
        return value instanceof String s ? s : null;
    }

    private static String stringOrDefault(@Nullable Object value, String fallback) {
        if (value instanceof String s && !s.isBlank()) {
            return s.strip();
        }
        return fallback;
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static @Nullable Double doubleOrNull(@Nullable Object value) {
        return value instanceof Number n ? n.doubleValue() : null;
    }

    private static long longOrDefault(@Nullable Object value, long fallback) {
        return value instanceof Number n ? n.longValue() : fallback;
    }

    private static final class Parser {
        private static final int MAX_DEPTH = 32;
        private final String input;
        private int pos;
        private int depth;

        Parser(String input) {
            this.input = input;
        }

        @Nullable Object parseRoot() {
            skipWhitespace();
            Object value = parseValue();
            skipWhitespace();
            if (pos != input.length()) {
                throw error("Unexpected trailing characters");
            }
            return value;
        }

        private @Nullable Object parseValue() {
            skipWhitespace();
            if (pos >= input.length()) {
                throw error("Unexpected end of JSON");
            }
            char c = input.charAt(pos);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> parseLiteral("true", Boolean.TRUE);
                case 'f' -> parseLiteral("false", Boolean.FALSE);
                case 'n' -> parseLiteral("null", null);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        yield parseNumber();
                    }
                    throw error("Unexpected character '" + c + "'");
                }
            };
        }

        private Map<String, @Nullable Object> parseObject() {
            enterDepth();
            expect('{');
            Map<String, @Nullable Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek('}')) {
                pos++;
                depth--;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (!peek('"')) {
                    throw error("Expected string key");
                }
                String key = parseString();
                skipWhitespace();
                expect(':');
                Object val = parseValue();
                map.put(key, val);
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek('}')) {
                    pos++;
                    depth--;
                    return map;
                } else {
                    throw error("Expected ',' or '}'");
                }
            }
        }

        private List<@Nullable Object> parseArray() {
            enterDepth();
            expect('[');
            List<@Nullable Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                pos++;
                depth--;
                return list;
            }
            while (true) {
                list.add(parseValue());
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek(']')) {
                    pos++;
                    depth--;
                    return list;
                } else {
                    throw error("Expected ',' or ']'");
                }
            }
        }

        private String parseString() {
            expect('"');
            var sb = new StringBuilder();
            while (pos < input.length()) {
                char c = input.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (pos >= input.length()) {
                        throw error("Unterminated escape sequence");
                    }
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > input.length()) {
                                throw error("Incomplete unicode escape");
                            }
                            String hex = input.substring(pos, pos + 4);
                            pos += 4;
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                            } catch (NumberFormatException exception) {
                                throw error("Invalid unicode escape: \\u" + hex);
                            }
                        }
                        default -> throw error("Invalid escape '\\" + esc + "'");
                    }
                } else if (c < 0x20) {
                    throw error("Unescaped control character in string");
                } else {
                    sb.append(c);
                }
            }
            throw error("Unterminated string");
        }

        private Number parseNumber() {
            int start = pos;
            if (peek('-')) {
                pos++;
            }
            int digitsStart = pos;
            while (pos < input.length() && isDigit(input.charAt(pos))) {
                pos++;
            }
            if (pos == digitsStart) {
                throw error("Invalid number");
            }
            boolean isFloat = false;
            if (peek('.')) {
                isFloat = true;
                pos++;
                int fracStart = pos;
                while (pos < input.length() && isDigit(input.charAt(pos))) {
                    pos++;
                }
                if (pos == fracStart) {
                    throw error("Invalid fractional number");
                }
            }
            if (peek('e') || peek('E')) {
                isFloat = true;
                pos++;
                if (peek('+') || peek('-')) {
                    pos++;
                }
                int expStart = pos;
                while (pos < input.length() && isDigit(input.charAt(pos))) {
                    pos++;
                }
                if (pos == expStart) {
                    throw error("Invalid exponent");
                }
            }
            String token = input.substring(start, pos);
            try {
                if (!isFloat) {
                    return Long.parseLong(token);
                }
                return Double.parseDouble(token);
            } catch (NumberFormatException exception) {
                try {
                    return Double.parseDouble(token);
                } catch (NumberFormatException nested) {
                    throw error("Malformed number: " + token);
                }
            }
        }

        private @Nullable Object parseLiteral(String expected, @Nullable Object value) {
            if (!input.startsWith(expected, pos)) {
                throw error("Expected '" + expected + "'");
            }
            pos += expected.length();
            return value;
        }

        private void enterDepth() {
            if (++depth > MAX_DEPTH) {
                throw error("JSON nesting depth exceeded");
            }
        }

        private void skipWhitespace() {
            while (pos < input.length()) {
                char c = input.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        private boolean peek(char expected) {
            return pos < input.length() && input.charAt(pos) == expected;
        }

        private void expect(char expected) {
            if (pos >= input.length() || input.charAt(pos) != expected) {
                throw error("Expected '" + expected + "'");
            }
            pos++;
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }

        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + " at index " + pos);
        }
    }
}
