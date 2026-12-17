package dev.strims.openapi.processor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** URL path helpers shared by the scanners. */
final class Paths {

    private Paths() {
    }

    /**
     * A path with its template variables. {@code /users/{id:\d+}} becomes {@code /users/{id}} with the pattern
     * {@code ^\d+$} for {@code id}; Spring's {@code {*rest}} becomes {@code {rest}}.
     */
    record Template(String path, List<String> variables, Map<String, String> patterns) {

        String pattern(String variable) {
            return patterns.get(variable);
        }
    }

    /** Joins path pieces with single slashes: {@code ("api/", "/users", "")} gives {@code /api/users}. */
    static String join(String... parts) {
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part == null) {
                continue;
            }
            String trimmed = part.strip();
            int start = 0;
            int end = trimmed.length();
            while (start < end && trimmed.charAt(start) == '/') {
                start++;
            }
            while (end > start && trimmed.charAt(end - 1) == '/') {
                end--;
            }
            if (start < end) {
                out.append('/').append(trimmed, start, end);
            }
        }
        return out.length() == 0 ? "/" : out.toString();
    }

    static Template parse(String path) {
        StringBuilder out = new StringBuilder();
        List<String> variables = new ArrayList<>();
        Map<String, String> patterns = new LinkedHashMap<>();
        int i = 0;
        while (i < path.length()) {
            char c = path.charAt(i);
            if (c != '{') {
                out.append(c);
                i++;
                continue;
            }
            int depth = 0;
            int end = -1;
            for (int j = i; j < path.length(); j++) {
                char d = path.charAt(j);
                if (d == '\\') {
                    j++;
                } else if (d == '{') {
                    depth++;
                } else if (d == '}' && --depth == 0) {
                    end = j;
                    break;
                }
            }
            if (end < 0) {
                out.append(path.substring(i));
                break;
            }
            String inner = path.substring(i + 1, end);
            int colon = inner.indexOf(':');
            String name = (colon < 0 ? inner : inner.substring(0, colon)).strip();
            if (name.startsWith("*")) {
                name = name.substring(1);
            }
            out.append('{').append(name).append('}');
            if (!variables.contains(name)) {
                variables.add(name);
            }
            String regex = colon < 0 ? "" : inner.substring(colon + 1).strip();
            if (!regex.isEmpty()) {
                patterns.put(name, (regex.startsWith("^") ? "" : "^") + regex + (regex.endsWith("$") ? "" : "$"));
            }
            i = end + 1;
        }
        return new Template(out.toString(), variables, patterns);
    }

    /** The path with every variable name blanked out, so {@code /a/{id}} and {@code /a/{key}} compare equal. */
    static String shape(String path) {
        return path.replaceAll("\\{[^/}]*}", "{}");
    }
}
