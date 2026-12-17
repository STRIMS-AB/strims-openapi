package com.strims.openapi.processor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Rewrites the generated OpenAPI 3.1 document as OpenAPI 3.0.3 ({@code -Aopenapi.specVersion=3.0}), for tools that
 * don't read 3.1 yet: type arrays become {@code nullable}, numeric exclusive bounds become booleans, {@code examples}
 * becomes {@code example}, and {@code $ref} siblings move into an {@code allOf}.
 */
final class Downgrade {

    private Downgrade() {
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> to30(Map<String, Object> document) {
        Map<String, Object> doc = SchemaGenerator.copy(document);
        doc.put("openapi", "3.0.3");
        Object info = doc.get("info");
        if (info instanceof Map<?, ?> map) {
            map.remove("summary");
            if (map.get("license") instanceof Map<?, ?> license) {
                license.remove("identifier");
            }
        }
        if (doc.get("paths") instanceof Map<?, ?> paths) {
            for (Object item : paths.values()) {
                if (!(item instanceof Map<?, ?> pathItem)) {
                    continue;
                }
                for (Object operation : pathItem.values()) {
                    if (operation instanceof Map<?, ?> op) {
                        operation((Map<String, Object>) op);
                    }
                }
            }
        }
        if (doc.get("components") instanceof Map<?, ?> components && components.get("schemas") instanceof Map<?, ?> schemas) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) schemas).entrySet()) {
                ((Map<Object, Object>) schemas).put(entry.getKey(), schema(entry.getValue()));
            }
        }
        return doc;
    }

    @SuppressWarnings("unchecked")
    private static void operation(Map<String, Object> operation) {
        if (operation.get("parameters") instanceof List<?> parameters) {
            for (Object parameter : parameters) {
                if (parameter instanceof Map<?, ?> p && p.containsKey("schema")) {
                    ((Map<String, Object>) p).put("schema", schema(p.get("schema")));
                }
            }
        }
        if (operation.get("requestBody") instanceof Map<?, ?> body) {
            content(body.get("content"));
        }
        if (operation.get("responses") instanceof Map<?, ?> responses) {
            for (Object response : responses.values()) {
                if (response instanceof Map<?, ?> r) {
                    content(r.get("content"));
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void content(Object content) {
        if (!(content instanceof Map<?, ?> map)) {
            return;
        }
        for (Object media : map.values()) {
            if (media instanceof Map<?, ?> m && m.containsKey("schema")) {
                ((Map<String, Object>) m).put("schema", schema(m.get("schema")));
            }
        }
    }

    @SuppressWarnings("unchecked")
    static Object schema(Object value) {
        if (!(value instanceof Map<?, ?> input)) {
            return value;
        }
        Map<String, Object> schema = new LinkedHashMap<>((Map<String, Object>) input);
        if (schema.get("properties") instanceof Map<?, ?> properties) {
            Map<String, Object> converted = new LinkedHashMap<>();
            properties.forEach((name, property) -> converted.put((String) name, schema(property)));
            schema.put("properties", converted);
        }
        for (String key : new String[] {"items", "additionalProperties", "not"}) {
            if (schema.get(key) instanceof Map<?, ?>) {
                schema.put(key, schema(schema.get(key)));
            }
        }
        boolean nullable = false;
        for (String key : new String[] {"allOf", "anyOf", "oneOf"}) {
            if (schema.get(key) instanceof List<?> list) {
                List<Object> converted = new ArrayList<>();
                for (Object item : list) {
                    if (item instanceof Map<?, ?> m && m.size() == 1 && "null".equals(m.get("type"))) {
                        nullable = true;
                    } else {
                        converted.add(schema(item));
                    }
                }
                if (key.equals("anyOf") && converted.size() == 1 && converted.get(0) instanceof Map<?, ?> only
                        && only.containsKey("$ref")) {
                    schema.remove("anyOf");
                    schema.put("allOf", converted);
                } else {
                    schema.put(key, converted);
                }
            }
        }
        if (schema.get("type") instanceof List<?> types) {
            List<Object> rest = new ArrayList<>(types);
            nullable |= rest.remove("null");
            if (rest.size() == 1) {
                schema.put("type", rest.get(0));
            } else {
                schema.remove("type");
            }
        }
        for (String bound : new String[] {"Minimum", "Maximum"}) {
            Object exclusive = schema.get("exclusive" + bound);
            if (exclusive instanceof Number || exclusive instanceof BigDecimal) {
                schema.put(bound.toLowerCase(java.util.Locale.ROOT), exclusive);
                schema.put("exclusive" + bound, true);
            }
        }
        if (schema.get("examples") instanceof List<?> examples) {
            schema.remove("examples");
            if (!examples.isEmpty()) {
                schema.put("example", examples.get(0));
            }
        }
        if (schema.containsKey("const")) {
            schema.put("enum", new ArrayList<>(List.of(schema.remove("const"))));
        }
        if (schema.containsKey("$ref") && schema.size() > 1) {
            Object ref = schema.remove("$ref");
            Map<String, Object> wrapped = new LinkedHashMap<>();
            wrapped.put("allOf", new ArrayList<>(List.of(SchemaGenerator.map("$ref", ref))));
            wrapped.putAll(schema);
            schema = wrapped;
        }
        if (nullable) {
            schema.put("nullable", true);
        }
        return schema;
    }
}
