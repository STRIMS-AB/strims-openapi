package dev.strims.openapi.processor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.Messager;
import javax.lang.model.element.Element;
import javax.tools.Diagnostic;

/**
 * Reports API mistakes as compiler warnings on the exact line. Every message ends with its rule id, e.g.
 * {@code [openapi:path-variable-unbound]}; silence one with {@code @SuppressWarnings("openapi:path-variable-unbound")}
 * (or {@code "openapi"} for all), or change its severity with {@code -Aopenapi.lint.off|warn|error=<rule>,<rule>}.
 */
final class Linter {

    enum Severity {
        OFF, WARN, ERROR
    }

    enum Rule {
        PATH_VARIABLE_UNBOUND("path-variable-unbound", Severity.WARN),
        PATH_VARIABLE_MISSING("path-variable-missing", Severity.WARN),
        DUPLICATE_ENDPOINT("duplicate-endpoint", Severity.WARN),
        DUPLICATE_OPERATION_ID("duplicate-operation-id", Severity.WARN),
        SCHEMA_NAME_COLLISION("schema-name-collision", Severity.WARN),
        REQUEST_MAPPING_WITHOUT_METHOD("request-mapping-without-method", Severity.WARN),
        GET_WITH_BODY("get-with-body", Severity.WARN),
        UNRESOLVED_PLACEHOLDER("unresolved-placeholder", Severity.WARN),
        MISSING_DOCS("missing-docs", Severity.OFF),
        UNTYPED_RESPONSE("untyped-response", Severity.OFF);

        final String id;
        final Severity defaultSeverity;

        Rule(String id, Severity defaultSeverity) {
            this.id = id;
            this.defaultSeverity = defaultSeverity;
        }

        static Rule byId(String id) {
            for (Rule rule : values()) {
                if (rule.id.equals(id)) {
                    return rule;
                }
            }
            return null;
        }

        static List<String> ids() {
            List<String> ids = new ArrayList<>();
            for (Rule rule : values()) {
                ids.add(rule.id);
            }
            return ids;
        }
    }

    private final Messager messager;
    private final Options options;
    private final Context context;
    private final Set<String> reported = new HashSet<>();
    private int warnings;
    private int errors;

    Linter(Messager messager, Options options, Context context) {
        this.messager = messager;
        this.options = options;
        this.context = context;
    }

    void report(Rule rule, Element element, String message) {
        Severity severity = options.severity(rule);
        if (severity == Severity.OFF || (element != null && suppressed(element, rule))) {
            return;
        }
        boolean located = element != null && context.isSource(element);
        if (!reported.add(rule.id + '|' + (located ? element.toString() + '@' + element.getEnclosingElement() : "") + '|' + message)) {
            return;
        }
        String text = message + " [openapi:" + rule.id + "]";
        Diagnostic.Kind kind = severity == Severity.ERROR ? Diagnostic.Kind.ERROR : Diagnostic.Kind.WARNING;
        if (located) {
            messager.printMessage(kind, text, element);
        } else {
            messager.printMessage(kind, "strims-openapi: " + text);
        }
        if (kind == Diagnostic.Kind.ERROR) {
            errors++;
        } else {
            warnings++;
        }
    }

    private static boolean suppressed(Element element, Rule rule) {
        for (Element e = element; e != null; e = e.getEnclosingElement()) {
            SuppressWarnings annotation = e.getAnnotation(SuppressWarnings.class);
            if (annotation != null) {
                for (String value : annotation.value()) {
                    if (value.equals("openapi") || value.equals("openapi:" + rule.id) || value.equals("all")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    int warnings() {
        return warnings;
    }

    int errors() {
        return errors;
    }
}
