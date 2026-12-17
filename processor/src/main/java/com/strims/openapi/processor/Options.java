package com.strims.openapi.processor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.Messager;
import javax.tools.Diagnostic;

/**
 * Processor options, passed as {@code -Aopenapi.<name>=<value>}. Every option is optional; unknown names are reported
 * with a suggestion instead of being silently ignored.
 */
final class Options {

    static final String PREFIX = "openapi.";
    static final String PROPERTY_PREFIX = "openapi.property.";

    static final String TITLE = "openapi.title";
    static final String VERSION = "openapi.version";
    static final String DESCRIPTION = "openapi.description";
    static final String SERVERS = "openapi.servers";
    static final String BASE_PATH = "openapi.basePath";
    static final String OUTPUT_DIR = "openapi.output.dir";
    static final String OUTPUT_NAME = "openapi.output.name";
    static final String OUTPUT_FORMATS = "openapi.output.formats";
    static final String SPEC_VERSION = "openapi.specVersion";
    static final String JACKSON_NAMING = "openapi.jackson.naming";
    static final String LINT = "openapi.lint";
    static final String LINT_OFF = "openapi.lint.off";
    static final String LINT_WARN = "openapi.lint.warn";
    static final String LINT_ERROR = "openapi.lint.error";
    static final String STRICT = "openapi.strict";
    static final String VERBOSE = "openapi.verbose";

    static final List<String> NAMES = List.of(TITLE, VERSION, DESCRIPTION, SERVERS, BASE_PATH, OUTPUT_DIR,
            OUTPUT_NAME, OUTPUT_FORMATS, SPEC_VERSION, JACKSON_NAMING, LINT, LINT_OFF, LINT_WARN, LINT_ERROR, STRICT,
            VERBOSE);

    static final Map<String, String> NAMING = new LinkedHashMap<>();

    static {
        NAMING.put("LOWER_CAMEL_CASE", "LowerCamelCaseStrategy");
        NAMING.put("UPPER_CAMEL_CASE", "UpperCamelCaseStrategy");
        NAMING.put("SNAKE_CASE", "SnakeCaseStrategy");
        NAMING.put("UPPER_SNAKE_CASE", "UpperSnakeCaseStrategy");
        NAMING.put("KEBAB_CASE", "KebabCaseStrategy");
        NAMING.put("LOWER_CASE", "LowerCaseStrategy");
        NAMING.put("LOWER_DOT_CASE", "LowerDotCaseStrategy");
    }

    final String title;
    final String version;
    final String description;
    final List<String> servers;
    final String basePath;
    final String outputDir;
    final String outputName;
    final List<String> formats;
    final boolean openApi30;
    /** One of the {@link #NAMING} keys, or null for Jackson's default (property names unchanged). */
    final String jacksonNaming;
    final boolean strict;
    final boolean verbose;
    final Map<String, String> properties;
    private final Map<String, Linter.Severity> lint;
    private final boolean lintAll;
    private final boolean lintNone;

    private Options(Map<String, String> raw, Messager messager) {
        title = blankToNull(raw.get(TITLE));
        version = blankToNull(raw.get(VERSION));
        description = blankToNull(raw.get(DESCRIPTION));
        servers = list(raw.get(SERVERS));
        basePath = blankToNull(raw.get(BASE_PATH));
        String dir = raw.containsKey(OUTPUT_DIR) ? raw.get(OUTPUT_DIR) : "META-INF/openapi";
        outputDir = dir == null ? "" : dir.replace('\\', '/').replaceAll("^/+|/+$", "");
        String name = blankToNull(raw.get(OUTPUT_NAME));
        outputName = name == null ? "openapi" : name;
        strict = flag(raw, STRICT);
        verbose = flag(raw, VERBOSE);

        List<String> requested = raw.containsKey(OUTPUT_FORMATS) ? list(raw.get(OUTPUT_FORMATS)) : List.of("json", "yaml");
        List<String> accepted = new ArrayList<>();
        for (String format : requested) {
            String f = format.toLowerCase(Locale.ROOT).equals("yml") ? "yaml" : format.toLowerCase(Locale.ROOT);
            if (f.equals("json") || f.equals("yaml")) {
                accepted.add(f);
            } else {
                warn(messager, "Unknown output format '" + format + "' in -A" + OUTPUT_FORMATS + "; use json, yaml or both.");
            }
        }
        formats = accepted.isEmpty() ? List.of("json", "yaml") : accepted;

        String spec = raw.getOrDefault(SPEC_VERSION, "3.1");
        spec = spec == null ? "3.1" : spec.strip();
        openApi30 = spec.startsWith("3.0");
        if (!spec.startsWith("3.0") && !spec.startsWith("3.1")) {
            warn(messager, "Unsupported -A" + SPEC_VERSION + "=" + spec + "; generating OpenAPI 3.1. Use 3.1 or 3.0.");
        }

        String naming = blankToNull(raw.get(JACKSON_NAMING));
        jacksonNaming = naming == null ? null : naming(naming, messager);

        properties = new LinkedHashMap<>();
        lint = new LinkedHashMap<>();
        Set<String> lintSetting = new LinkedHashSet<>(list(raw.get(LINT)));
        lintAll = lintSetting.contains("all");
        lintNone = lintSetting.contains("none");
        lintSetting.removeAll(List.of("all", "none"));
        // Rule ids contain dashes, which javac doesn't allow in option names: severities take lists of rules instead.
        rules(messager, LINT, lintSetting, Linter.Severity.WARN);
        rules(messager, LINT_OFF, list(raw.get(LINT_OFF)), Linter.Severity.OFF);
        rules(messager, LINT_WARN, list(raw.get(LINT_WARN)), Linter.Severity.WARN);
        rules(messager, LINT_ERROR, list(raw.get(LINT_ERROR)), Linter.Severity.ERROR);

        for (Map.Entry<String, String> entry : raw.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith(PREFIX) || NAMES.contains(key)) {
                continue;
            }
            if (key.startsWith(PROPERTY_PREFIX)) {
                properties.put(key.substring(PROPERTY_PREFIX.length()), entry.getValue() == null ? "" : entry.getValue());
            } else {
                String suggestion = Text.closest(key, NAMES);
                warn(messager, "Unknown option -A" + key + (suggestion == null ? "" : "; did you mean -A" + suggestion + "?")
                        + " Options are listed in the strims-openapi README.");
            }
        }
    }

    private void rules(Messager messager, String option, Iterable<String> ids, Linter.Severity severity) {
        for (String id : ids) {
            Linter.Rule rule = Linter.Rule.byId(id);
            if (rule == null) {
                warnUnknownRule(messager, option, id);
            } else {
                lint.put(rule.id, severity);
            }
        }
    }

    /**
     * The value of a {@code ${name}} placeholder. Names match the way Spring Boot binds them, ignoring case, dashes
     * and underscores, so {@code -Aopenapi.property.api.basePath} (javac rejects dashes in option names) resolves
     * {@code ${api.base-path}}.
     */
    String property(String name) {
        String value = properties.get(name);
        if (value != null) {
            return value;
        }
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (relaxed(entry.getKey()).equals(relaxed(name))) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static String relaxed(String name) {
        return name.replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
    }

    /** The option name to set a property with: {@code api.base-path} gives {@code openapi.property.api.basePath}. */
    static String propertyOption(String name) {
        StringBuilder out = new StringBuilder(PROPERTY_PREFIX);
        boolean upper = false;
        for (char c : name.toCharArray()) {
            if (c == '-' || c == '_') {
                upper = true;
            } else {
                out.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return out.toString();
    }

    static Options parse(Map<String, String> raw, Messager messager) {
        return new Options(raw, messager);
    }

    /** Every {@code openapi.*} option given is "supported", so javac doesn't warn; we validate them ourselves. */
    static Set<String> supported(Map<String, String> given) {
        Set<String> names = new LinkedHashSet<>(NAMES);
        for (String key : given.keySet()) {
            if (key.startsWith(PREFIX)) {
                names.add(key);
            }
        }
        return names;
    }

    Linter.Severity severity(Linter.Rule rule) {
        Linter.Severity severity = lint.get(rule.id);
        if (severity == null) {
            severity = lintNone ? Linter.Severity.OFF : lintAll ? Linter.Severity.WARN : rule.defaultSeverity;
        }
        if (strict && severity == Linter.Severity.WARN) {
            severity = Linter.Severity.ERROR;
        }
        return severity;
    }

    private static String naming(String value, Messager messager) {
        String normalized = value.strip().toUpperCase(Locale.ROOT).replace('-', '_');
        if (NAMING.containsKey(normalized)) {
            return normalized;
        }
        for (Map.Entry<String, String> entry : NAMING.entrySet()) {
            if (entry.getValue().equalsIgnoreCase(value.strip())) {
                return entry.getKey();
            }
        }
        warn(messager, "Unknown -A" + JACKSON_NAMING + "=" + value + "; use one of " + NAMING.keySet() + ".");
        return null;
    }

    private static void warnUnknownRule(Messager messager, String option, String id) {
        String suggestion = Text.closest(id, Linter.Rule.ids());
        warn(messager, "Unknown lint rule '" + id + "' in -A" + option
                + (suggestion == null ? "" : "; did you mean '" + suggestion + "'?") + " Rules: "
                + String.join(", ", Linter.Rule.ids()) + ".");
    }

    private static void warn(Messager messager, String message) {
        messager.printMessage(Diagnostic.Kind.WARNING, "strims-openapi: " + message);
    }

    private static boolean flag(Map<String, String> raw, String name) {
        if (!raw.containsKey(name)) {
            return false;
        }
        String value = raw.get(name);
        return value == null || value.isBlank() || value.equalsIgnoreCase("true");
    }

    private static List<String> list(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (String item : Arrays.asList(value.split(","))) {
            if (!item.isBlank()) {
                items.add(item.strip());
            }
        }
        return items;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
