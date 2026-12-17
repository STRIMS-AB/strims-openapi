package dev.strims.openapi.processor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;

/**
 * Reads annotations by their qualified name, so the processor never needs Spring, JAX-RS, Jackson or Swagger on its
 * own class path, and works with every version of them.
 */
final class Annotations {

    private static final String ALIAS_FOR = "org.springframework.core.annotation.AliasFor";

    /** The annotation of the given type declared directly on the element, or null. */
    AnnotationMirror mirror(Element element, String annotationType) {
        for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
            if (nameOf(mirror).equals(annotationType)) {
                return mirror;
            }
        }
        return null;
    }

    View get(Element element, String annotationType) {
        AnnotationMirror mirror = mirror(element, annotationType);
        return mirror == null ? null : new View(mirror);
    }

    boolean has(Element element, String annotationType) {
        return mirror(element, annotationType) != null;
    }

    /** The first annotation found among several types, e.g. the {@code jakarta.*} and {@code javax.*} variants. */
    View any(Element element, List<String> annotationTypes) {
        for (String type : annotationTypes) {
            View view = get(element, type);
            if (view != null) {
                return view;
            }
        }
        return null;
    }

    /**
     * The annotation of the given type, declared directly or through meta-annotations (for example
     * {@code @GetMapping} carries {@code @RequestMapping}), with Spring {@code @AliasFor} overrides applied.
     */
    View merged(Element element, String annotationType) {
        for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
            View found = search(new View(mirror), annotationType, new HashSet<>(), 0);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private View search(View current, String target, Set<String> visited, int depth) {
        String name = current.name();
        if (name.equals(target)) {
            return current;
        }
        if (depth > 6 || name.startsWith("java.lang.") || !visited.add(name)) {
            return null;
        }
        for (AnnotationMirror meta : current.type.getAnnotationMirrors()) {
            View metaView = new View(meta);
            applyAliases(current, metaView);
            View found = search(metaView, target, visited, depth + 1);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** Copies attribute values of a composed annotation onto the meta-annotation attributes they alias. */
    private void applyAliases(View from, View to) {
        for (ExecutableElement attribute : ElementFilter.methodsIn(from.type.getEnclosedElements())) {
            AnnotationMirror alias = mirror(attribute, ALIAS_FOR);
            if (alias == null) {
                continue;
            }
            View aliasView = new View(alias);
            TypeMirror annotation = aliasView.type("annotation");
            if (annotation == null || !TypeSupport.name(annotation).equals(to.name())) {
                continue;
            }
            String name = attribute.getSimpleName().toString();
            AnnotationValue value = from.explicit.get(name);
            if (value == null) {
                value = attribute.getDefaultValue();
                if (value == null || isEmpty(value)) {
                    continue;
                }
            }
            String target = Text.firstNonBlank(aliasView.string("attribute"), aliasView.string("value"), name);
            to.explicit.put(target, value);
        }
    }

    private static boolean isEmpty(AnnotationValue value) {
        Object v = value.getValue();
        return (v instanceof String s && s.isEmpty()) || (v instanceof List<?> l && l.isEmpty());
    }

    static String nameOf(AnnotationMirror mirror) {
        Element element = mirror.getAnnotationType().asElement();
        return element instanceof TypeElement type ? type.getQualifiedName().toString() : mirror.getAnnotationType().toString();
    }

    /** An annotation's attribute values, read by attribute name. Explicit values win over defaults. */
    static final class View {

        final AnnotationMirror mirror;
        final TypeElement type;
        final Map<String, AnnotationValue> explicit = new LinkedHashMap<>();

        View(AnnotationMirror mirror) {
            this.mirror = mirror;
            this.type = (TypeElement) mirror.getAnnotationType().asElement();
            mirror.getElementValues().forEach((key, value) -> explicit.put(key.getSimpleName().toString(), value));
        }

        String name() {
            return type.getQualifiedName().toString();
        }

        String simpleName() {
            return type.getSimpleName().toString();
        }

        boolean isSet(String attribute) {
            return explicit.containsKey(attribute);
        }

        private ExecutableElement attribute(String name) {
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                if (method.getSimpleName().contentEquals(name)) {
                    return method;
                }
            }
            return null;
        }

        private AnnotationValue defaultValue(String name) {
            ExecutableElement attribute = attribute(name);
            return attribute == null ? null : attribute.getDefaultValue();
        }

        /** The value of the first attribute set explicitly, else the first default. */
        AnnotationValue value(String... names) {
            for (String name : names) {
                AnnotationValue value = explicit.get(name);
                if (value != null) {
                    return value;
                }
            }
            for (String name : names) {
                AnnotationValue value = defaultValue(name);
                if (value != null) {
                    return value;
                }
            }
            return null;
        }

        /** The first non-empty string among the attributes (explicit values first), or null. */
        String string(String... names) {
            for (String name : names) {
                String s = asString(explicit.get(name));
                if (!Text.isBlank(s)) {
                    return s;
                }
            }
            for (String name : names) {
                String s = asString(defaultValue(name));
                if (!Text.isBlank(s)) {
                    return s;
                }
            }
            return null;
        }

        /** The raw string value of one attribute, even when blank, or null when it has none. */
        String rawString(String name) {
            return asString(value(name));
        }

        List<String> strings(String... names) {
            for (String name : names) {
                List<String> values = asStrings(explicit.get(name));
                if (!values.isEmpty()) {
                    return values;
                }
            }
            for (String name : names) {
                List<String> values = asStrings(defaultValue(name));
                if (!values.isEmpty()) {
                    return values;
                }
            }
            return List.of();
        }

        Boolean bool(String name) {
            AnnotationValue value = value(name);
            return value != null && value.getValue() instanceof Boolean b ? b : null;
        }

        boolean bool(String name, boolean fallback) {
            Boolean value = bool(name);
            return value == null ? fallback : value;
        }

        Long number(String... names) {
            AnnotationValue value = value(names);
            return value != null && value.getValue() instanceof Number n ? n.longValue() : null;
        }

        String enumName(String... names) {
            AnnotationValue value = value(names);
            if (value == null) {
                return null;
            }
            Object v = value.getValue();
            if (v instanceof List<?> list && !list.isEmpty()) {
                v = ((AnnotationValue) list.get(0)).getValue();
            }
            return v instanceof VariableElement constant ? constant.getSimpleName().toString() : null;
        }

        List<String> enumNames(String name) {
            AnnotationValue value = value(name);
            List<String> names = new ArrayList<>();
            if (value != null && value.getValue() instanceof List<?> list) {
                for (Object item : list) {
                    if (((AnnotationValue) item).getValue() instanceof VariableElement constant) {
                        names.add(constant.getSimpleName().toString());
                    }
                }
            } else if (value != null && value.getValue() instanceof VariableElement constant) {
                names.add(constant.getSimpleName().toString());
            }
            return names;
        }

        TypeMirror type(String name) {
            AnnotationValue value = value(name);
            return value != null && value.getValue() instanceof TypeMirror t ? t : null;
        }

        View annotation(String name) {
            AnnotationValue value = value(name);
            return value != null && value.getValue() instanceof AnnotationMirror m ? new View(m) : null;
        }

        List<View> annotations(String name) {
            AnnotationValue value = value(name);
            List<View> views = new ArrayList<>();
            if (value == null) {
                return views;
            }
            if (value.getValue() instanceof AnnotationMirror single) {
                views.add(new View(single));
            } else if (value.getValue() instanceof List<?> list) {
                for (Object item : list) {
                    if (((AnnotationValue) item).getValue() instanceof AnnotationMirror m) {
                        views.add(new View(m));
                    }
                }
            }
            return views;
        }

        private static String asString(AnnotationValue value) {
            if (value == null) {
                return null;
            }
            Object v = value.getValue();
            if (v instanceof String s) {
                return s;
            }
            if (v instanceof List<?> list) {
                return list.isEmpty() ? null : asString((AnnotationValue) list.get(0));
            }
            return null;
        }

        private static List<String> asStrings(AnnotationValue value) {
            List<String> values = new ArrayList<>();
            if (value == null) {
                return values;
            }
            Object v = value.getValue();
            if (v instanceof String s) {
                values.add(s);
            } else if (v instanceof List<?> list) {
                for (Object item : list) {
                    if (((AnnotationValue) item).getValue() instanceof String s) {
                        values.add(s);
                    }
                }
            }
            return values;
        }
    }
}
