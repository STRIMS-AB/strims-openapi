package com.strims.openapi.processor;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/** Shared test sources and JSON helpers. */
final class Fixtures {

    /** Stand-ins for Spring Boot's annotations: the processor matches annotations by name, so these behave the same. */
    static final List<String> SPRING_BOOT = List.of(
            """
            package org.springframework.boot;
            import java.lang.annotation.*;
            @Target(ElementType.TYPE) @Retention(RetentionPolicy.RUNTIME)
            public @interface SpringBootConfiguration {}
            """,
            """
            package org.springframework.boot.autoconfigure;
            import java.lang.annotation.*;
            @Target(ElementType.TYPE) @Retention(RetentionPolicy.RUNTIME)
            @org.springframework.boot.SpringBootConfiguration
            public @interface SpringBootApplication {}
            """);

    /** Stand-ins for RESTEasy Reactive (Quarkus REST) annotations. */
    static final List<String> RESTEASY_REACTIVE = List.of(
            """
            package org.jboss.resteasy.reactive;
            import java.lang.annotation.*;
            @Target({ElementType.PARAMETER, ElementType.FIELD}) @Retention(RetentionPolicy.RUNTIME)
            public @interface RestPath { String value() default ""; }
            """,
            """
            package org.jboss.resteasy.reactive;
            import java.lang.annotation.*;
            @Target({ElementType.PARAMETER, ElementType.FIELD}) @Retention(RetentionPolicy.RUNTIME)
            public @interface RestQuery { String value() default ""; }
            """,
            """
            package org.jboss.resteasy.reactive;
            import java.lang.annotation.*;
            @Target(ElementType.METHOD) @Retention(RetentionPolicy.RUNTIME)
            public @interface ResponseStatus { int value(); }
            """);

    private Fixtures() {
    }

    static List<String> with(List<String> first, String... more) {
        List<String> all = new ArrayList<>(first);
        all.addAll(List.of(more));
        return all;
    }

    /** The operation for {@code "GET /pets/{id}"}, failing with the list of known paths when it is missing. */
    static JsonNode operation(JsonNode spec, String key) {
        String[] parts = key.split(" ", 2);
        JsonNode node = spec.path("paths").path(parts[1]).path(parts[0].toLowerCase(Locale.ROOT));
        assertThat(node.isMissingNode()).as("%s in %s", key, names(spec.path("paths"))).isFalse();
        return node;
    }

    /** The parameter with this name (and location) of an operation. */
    static JsonNode parameter(JsonNode operation, String in, String name) {
        for (JsonNode parameter : operation.path("parameters")) {
            if (parameter.path("name").asText().equals(name) && parameter.path("in").asText().equals(in)) {
                return parameter;
            }
        }
        throw new AssertionError("No " + in + " parameter " + name + " in " + operation.path("parameters"));
    }

    static List<String> parameterNames(JsonNode operation) {
        List<String> names = new ArrayList<>();
        for (JsonNode parameter : operation.path("parameters")) {
            names.add(parameter.path("in").asText() + ":" + parameter.path("name").asText());
        }
        return names;
    }

    static JsonNode schema(JsonNode spec, String name) {
        JsonNode schema = spec.path("components").path("schemas").path(name);
        assertThat(schema.isMissingNode()).as("schema %s in %s", name, names(spec.path("components").path("schemas"))).isFalse();
        return schema;
    }

    static List<String> names(JsonNode object) {
        List<String> names = new ArrayList<>();
        for (Iterator<String> it = object.fieldNames(); it.hasNext(); ) {
            names.add(it.next());
        }
        return names;
    }

    static List<String> texts(JsonNode array) {
        List<String> texts = new ArrayList<>();
        for (JsonNode node : array) {
            texts.add(node.asText());
        }
        return texts;
    }
}
