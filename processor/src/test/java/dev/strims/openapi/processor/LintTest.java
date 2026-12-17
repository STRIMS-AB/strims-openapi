package dev.strims.openapi.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class LintTest {

    private static String controller(String body) {
        return """
                package com.example;

                import org.springframework.web.bind.annotation.*;

                @RestController
                public class PetController {
                %s
                }
                """.formatted(body);
    }

    @Test
    void pathVariableNameTyposPointAtTheParameter() {
        TestCompiler.Result result = TestCompiler.compile(controller("""
                    @GetMapping("/pets/{petId}")
                    public String get(@PathVariable("petid") String id) { return ""; }
                """));

        assertThat(result.success()).isTrue();
        assertThat(result.located()).containsExactly("PetController.java:8: WARNING: @PathVariable(\"petid\") doesn't match a "
                + "variable in \"/pets/{petId}\"; did you mean \"petId\"? [openapi:path-variable-missing]");
        assertThat(result.spec().at("/paths/~1pets~1{petId}/get/parameters/0/name").asText()).isEqualTo("petId");
    }

    @Test
    void unboundPathVariablesExplainWhatSpringDoes() {
        TestCompiler.Result result = TestCompiler.compile(controller("""
                    @GetMapping("/pets/{id}")
                    public String get(Long id) { return ""; }

                    @GetMapping("/owners/{ownerId}")
                    public String owner() { return ""; }
                """));

        assertThat(result.warnings()).containsExactlyInAnyOrder(
                "{id} in GET /pets/{id} isn't bound to any parameter: parameter id has no @PathVariable, so it is read "
                        + "from the query string. Annotate it with @PathVariable. [openapi:path-variable-unbound]",
                "{ownerId} in GET /owners/{ownerId} isn't bound to any parameter: add a parameter annotated with "
                        + "@PathVariable(\"ownerId\"). [openapi:path-variable-unbound]");
    }

    @Test
    void duplicatesAreReported() {
        TestCompiler.Result result = TestCompiler.compile(controller("""
                    @GetMapping("/pets/{id}") public String a(@PathVariable String id) { return ""; }
                    @GetMapping("/pets/{key}") public String b(@PathVariable String key) { return ""; }

                    @io.swagger.v3.oas.annotations.Operation(operationId = "same")
                    @GetMapping("/x") public String x() { return ""; }
                    @io.swagger.v3.oas.annotations.Operation(operationId = "same")
                    @GetMapping("/y") public String y() { return ""; }
                """));

        assertThat(result.warnings()).containsExactly(
                "GET /pets/{key} is also mapped by PetController.a(); only PetController.a() is documented. [openapi:duplicate-endpoint]",
                "operationId \"same\" is already used; this operation is published as \"same_2\". Operation ids must be "
                        + "unique. [openapi:duplicate-operation-id]");
    }

    @Test
    void reportsQuestionableMappings() {
        TestCompiler.Result result = TestCompiler.compile(controller("""
                    @RequestMapping("/any") public String any() { return ""; }
                    @GetMapping("/search") public String search(@RequestBody String query) { return ""; }
                    @GetMapping("${base-path}/x") public String x() { return ""; }
                """));

        assertThat(result.warnings()).containsExactly(
                "@RequestMapping without method= answers every HTTP method; documented as GET. Use @GetMapping (or set "
                        + "method=) to say which one it handles. [openapi:request-mapping-without-method]",
                "The path uses ${base-path}, which is only known at runtime; it is left out of the documented path. Pass "
                        + "-Aopenapi.property.basePath=<value> to the compiler to document it, or give it a default: "
                        + "${base-path:/value}. [openapi:unresolved-placeholder]",
                "GET /search reads a request body, but clients, proxies and caches may drop the body of a GET request. "
                        + "Use POST, or bind the values with @RequestParam. [openapi:get-with-body]");
    }

    @Test
    void optionalRulesAreOffUntilEnabled() {
        String source = controller("""
                    @GetMapping("/raw") public org.springframework.http.ResponseEntity<?> raw() { return null; }
                """);
        assertThat(TestCompiler.compile(source).warnings()).isEmpty();

        TestCompiler.Result result = TestCompiler.compile(source, "-Aopenapi.lint.warn=missing-docs,untyped-response");
        assertThat(result.warnings()).containsExactly(
                "GET /raw has no Javadoc, so its summary is derived from the method name. Add a doc comment: its first "
                        + "sentence becomes the summary. [openapi:missing-docs]",
                "GET /raw returns ResponseEntity, so its response body isn't documented. Return the body's type instead, "
                        + "or describe it with @ApiResponse(content = @Content(schema = @Schema(implementation = ...))). "
                        + "[openapi:untyped-response]");
        assertThat(TestCompiler.compile(source, "-Aopenapi.lint=all").warnings()).hasSize(2);
    }

    @Test
    void suppressWarningsSilencesRules() {
        TestCompiler.Result result = TestCompiler.compile(List.of(controller("""
                    @SuppressWarnings("openapi:get-with-body")
                    @GetMapping("/a") public String a(@RequestBody String body) { return ""; }

                    @SuppressWarnings("openapi:path-variable-unbound")
                    @GetMapping("/b") public String b(@RequestBody String body) { return ""; }
                """), """
                package com.example;

                import org.springframework.web.bind.annotation.*;

                @SuppressWarnings("openapi")
                @RestController
                public class QuietController {
                    @GetMapping("/c") public String c(@RequestBody String body) { return ""; }
                }
                """));

        assertThat(result.warnings()).singleElement().asString().startsWith("GET /b reads a request body");
    }

    @Test
    void rulesCanFailTheBuild() {
        String source = controller("""
                    @GetMapping("/search") public String search(@RequestBody String query) { return ""; }
                """);

        TestCompiler.Result error = TestCompiler.compile(source, "-Aopenapi.lint.error=get-with-body,duplicate-endpoint");
        assertThat(error.success()).isFalse();
        assertThat(error.errors()).singleElement().asString().endsWith("[openapi:get-with-body]");

        TestCompiler.Result strict = TestCompiler.compile(source, "-Aopenapi.strict=true");
        assertThat(strict.success()).isFalse();
        assertThat(strict.errors()).hasSize(1);

        TestCompiler.Result off = TestCompiler.compile(source, "-Aopenapi.strict", "-Aopenapi.lint=none");
        assertThat(off.success()).isTrue();
        assertThat(off.warnings()).isEmpty();

        TestCompiler.Result one = TestCompiler.compile(source, "-Aopenapi.strict", "-Aopenapi.lint.off=get-with-body");
        assertThat(one.success()).isTrue();
        assertThat(one.warnings()).isEmpty();
    }

    @Test
    void misspelledOptionsGetSuggestions() {
        TestCompiler.Result result = TestCompiler.compile(controller(""), "-Aopenapi.titel=Pets",
                "-Aopenapi.lint.of=get-with-body", "-Aopenapi.lint.off=get-with-bdy", "-Aopenapi.output.formats=json,xml");

        assertThat(result.warnings()).containsExactlyInAnyOrder(
                "strims-openapi: Unknown option -Aopenapi.titel; did you mean -Aopenapi.title? Options are listed in the "
                        + "strims-openapi README.",
                "strims-openapi: Unknown option -Aopenapi.lint.of; did you mean -Aopenapi.lint.off? Options are listed in "
                        + "the strims-openapi README.",
                "strims-openapi: Unknown lint rule 'get-with-bdy' in -Aopenapi.lint.off; did you mean 'get-with-body'? "
                        + "Rules: " + String.join(", ", Linter.Rule.ids()) + ".",
                "strims-openapi: Unknown output format 'xml' in -Aopenapi.output.formats; use json, yaml or both.");
    }
}
