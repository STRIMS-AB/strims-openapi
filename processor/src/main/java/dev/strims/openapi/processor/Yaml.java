package dev.strims.openapi.processor;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Writes the document tree as block-style YAML. Strings are only left unquoted when every YAML 1.1 and 1.2 parser
 * reads them back as the same string; multi-line text uses literal blocks so descriptions stay readable in diffs.
 */
final class Yaml {

    private static final Set<String> RESERVED = Set.of(
            "true", "false", "yes", "no", "on", "off", "y", "n", "null", "~", "<<", "=");
    private static final Pattern NUMBER_LIKE = Pattern.compile(
            "[-+]?(\\.[0-9]+|[0-9][0-9_]*(\\.[0-9_]*)?)([eE][-+]?[0-9]+)?"
                    + "|[-+]?\\.(inf|Inf|INF)|\\.(nan|NaN|NAN)|0x[0-9a-fA-F_]+|0o?[0-7_]+|0b[01_]+"
                    + "|[-+]?[0-9][0-9_]*(:[0-5]?[0-9])+(\\.[0-9_]*)?");
    private static final Pattern DATE_LIKE = Pattern.compile("[0-9]{4}-[0-9]{1,2}-[0-9]{1,2}.*");
    private static final String INDICATORS = "-?:,[]{}#&*!|>'\"%@`";

    private Yaml() {
    }

    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        if (value instanceof Map<?, ?> map && !map.isEmpty()) {
            mapping(out, map, 0);
        } else {
            scalar(out, value, 0);
            out.append('\n');
        }
        return out.toString();
    }

    private static void mapping(StringBuilder out, Map<?, ?> map, int indent) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            indent(out, indent);
            entry(out, entry, indent);
        }
    }

    private static void entry(StringBuilder out, Map.Entry<?, ?> entry, int indent) {
        out.append(key(String.valueOf(entry.getKey()))).append(':');
        value(out, entry.getValue(), indent);
    }

    /** Writes what follows {@code key:} for a key at the given indentation. */
    private static void value(StringBuilder out, Object value, int indent) {
        if (value instanceof Map<?, ?> map) {
            if (map.isEmpty()) {
                out.append(" {}\n");
            } else {
                out.append('\n');
                mapping(out, map, indent + 2);
            }
        } else if (value instanceof List<?> list) {
            if (list.isEmpty()) {
                out.append(" []\n");
            } else {
                out.append('\n');
                sequence(out, list, indent + 2);
            }
        } else {
            out.append(' ');
            scalar(out, value, indent + 2);
            out.append('\n');
        }
    }

    private static void sequence(StringBuilder out, List<?> list, int indent) {
        for (Object item : list) {
            indent(out, indent);
            out.append('-');
            if (item instanceof Map<?, ?> map && !map.isEmpty()) {
                boolean first = true;
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (first) {
                        out.append(' ');
                        first = false;
                    } else {
                        indent(out, indent + 2);
                    }
                    entry(out, entry, indent + 2);
                }
            } else if (item instanceof List<?> nested && !nested.isEmpty()) {
                out.append('\n');
                sequence(out, nested, indent + 2);
            } else if (item instanceof Map<?, ?>) {
                out.append(" {}\n");
            } else if (item instanceof List<?>) {
                out.append(" []\n");
            } else {
                out.append(' ');
                scalar(out, item, indent + 2);
                out.append('\n');
            }
        }
    }

    private static void scalar(StringBuilder out, Object value, int indent) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof Boolean || value instanceof Integer || value instanceof Long) {
            out.append(value);
        } else if (value instanceof Number n) {
            out.append(Json.number(n));
        } else {
            String s = value.toString();
            if (s.indexOf('\n') >= 0 && literalSafe(s)) {
                literal(out, s, indent);
            } else if (plainSafe(s)) {
                out.append(s);
            } else {
                quoted(out, s);
            }
        }
    }

    private static String key(String key) {
        if (plainSafe(key)) {
            return key;
        }
        StringBuilder out = new StringBuilder();
        quoted(out, key);
        return out.toString();
    }

    private static void literal(StringBuilder out, String s, int indent) {
        out.append("|-");
        for (String line : s.split("\n", -1)) {
            out.append('\n');
            if (!line.isEmpty()) {
                indent(out, indent);
                out.append(line);
            }
        }
    }

    private static boolean literalSafe(String s) {
        if (s.endsWith("\n") || s.startsWith(" ") || s.startsWith("\n") || s.startsWith("\t")) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\n' && c != '\t' && mustEscape(c)) {
                return false;
            }
        }
        return true;
    }

    static boolean plainSafe(String s) {
        if (s.isEmpty() || !s.equals(s.strip())) {
            return false;
        }
        if (INDICATORS.indexOf(s.charAt(0)) >= 0) {
            return false;
        }
        if (s.contains(": ") || s.contains(" #") || s.endsWith(":") || s.contains("\t")) {
            return false;
        }
        if (RESERVED.contains(s.toLowerCase(Locale.ROOT)) || NUMBER_LIKE.matcher(s).matches() || DATE_LIKE.matcher(s).matches()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (mustEscape(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Characters outside YAML's printable set, plus those YAML 1.1 parsers read as line breaks (NEL, U+2028, U+2029)
     * and the byte order mark: they are only safe as escapes in a double-quoted string.
     */
    private static boolean mustEscape(char c) {
        if (Character.isSurrogate(c)) {
            return false; // a pair encodes a printable supplementary character
        }
        return c < 0x20 || (c >= 0x7f && c <= 0x9f) || c == '\u2028' || c == '\u2029' || c == '\uFEFF'
                || c == '\uFFFE' || c == '\uFFFF';
    }

    private static void quoted(StringBuilder out, String s) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (mustEscape(c)) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    private static void indent(StringBuilder out, int spaces) {
        out.append(" ".repeat(spaces));
    }
}
