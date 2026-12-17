package com.strims.openapi.processor;

import java.util.ArrayList;
import java.util.List;
import javax.lang.model.element.Element;

/**
 * Reads the Swagger ({@code io.swagger.v3.oas.annotations}) and MicroProfile OpenAPI annotations people already
 * use with springdoc or SmallRye, so switching needs no code changes. None of them are required.
 */
final class Swagger {

    static final String SWAGGER = "io.swagger.v3.oas.annotations.";
    static final String MICROPROFILE = "org.eclipse.microprofile.openapi.annotations.";

    private final Annotations annotations;

    Swagger(Annotations annotations) {
        this.annotations = annotations;
    }

    private Annotations.View find(Element element, String swaggerName, String microprofileName) {
        Annotations.View view = annotations.get(element, SWAGGER + swaggerName);
        if (view == null && microprofileName != null) {
            view = annotations.get(element, MICROPROFILE + microprofileName);
        }
        return view;
    }

    Annotations.View operation(Element element) {
        return find(element, "Operation", "Operation");
    }

    Annotations.View parameter(Element element) {
        return find(element, "Parameter", "parameters.Parameter");
    }

    Annotations.View requestBody(Element element) {
        return find(element, "parameters.RequestBody", "parameters.RequestBody");
    }

    Annotations.View schema(Element element) {
        return find(element, "media.Schema", "media.Schema");
    }

    Annotations.View definition(Element element) {
        return find(element, "OpenAPIDefinition", "OpenAPIDefinition");
    }

    /** {@code @Hidden}, or {@code hidden = true} on {@code @Operation}, {@code @Parameter} or {@code @Schema}. */
    boolean hidden(Element element) {
        if (annotations.has(element, SWAGGER + "Hidden")) {
            return true;
        }
        for (Annotations.View view : new Annotations.View[] {operation(element), parameter(element), schema(element)}) {
            if (view != null && view.bool("hidden", false)) {
                return true;
            }
        }
        return false;
    }

    /** {@code @Tag} annotations, repeated or in their {@code @Tags} container. */
    List<Annotations.View> tags(Element element) {
        List<Annotations.View> tags = new ArrayList<>();
        for (String prefix : new String[] {SWAGGER, MICROPROFILE}) {
            Annotations.View tag = annotations.get(element, prefix + "tags.Tag");
            if (tag != null) {
                tags.add(tag);
            }
            Annotations.View container = annotations.get(element, prefix + "tags.Tags");
            if (container != null) {
                tags.addAll(container.annotations("value"));
            }
        }
        return tags;
    }

    /** {@code @ApiResponse} / {@code @APIResponse} annotations, repeated, in containers, or inside {@code @Operation}. */
    List<Annotations.View> responses(Element element) {
        List<Annotations.View> responses = new ArrayList<>();
        Annotations.View operation = operation(element);
        if (operation != null) {
            responses.addAll(operation.annotations("responses"));
        }
        String[][] names = {{SWAGGER + "responses.ApiResponse", SWAGGER + "responses.ApiResponses"},
                {MICROPROFILE + "responses.APIResponse", MICROPROFILE + "responses.APIResponses"}};
        for (String[] pair : names) {
            Annotations.View single = annotations.get(element, pair[0]);
            if (single != null) {
                responses.add(single);
            }
            Annotations.View container = annotations.get(element, pair[1]);
            if (container != null) {
                responses.addAll(container.annotations("value"));
            }
        }
        return responses;
    }
}
