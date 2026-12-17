package com.strims.openapi.processor;

import static com.strims.openapi.processor.Fixtures.names;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class OutputTest {

    /** A small API that uses most features, to check what the writers and the 3.0 conversion produce. */
    static final List<String> SAMPLE = List.of("""
            package com.example.shop;

            import java.math.BigDecimal;
            import java.util.*;
            import jakarta.validation.constraints.*;
            import io.swagger.v3.oas.annotations.media.Schema;
            import org.jspecify.annotations.*;

            /**
             * An order.
             *
             * @param id the order's id
             * @param note anything the customer added
             */
            @NullMarked
            public record Order(UUID id, @Nullable String note, @Nullable Order previous, List<Line> lines,
                                @Positive BigDecimal total, @Schema(example = "3") int items, Status status) {
                /** One line of an order. */
                public record Line(@NotBlank String sku, @Min(1) int quantity) {}
                public enum Status { OPEN, PAID }
            }
            """, """
            package com.example.shop;

            import java.util.List;
            import java.util.UUID;
            import org.springframework.http.HttpStatus;
            import org.springframework.web.bind.annotation.*;
            import org.springframework.web.multipart.MultipartFile;

            /** Orders. */
            @RestController
            @RequestMapping("/orders")
            public class OrderController {
                /**
                 * Lists orders.
                 *
                 * @param status only orders with this status
                 */
                @GetMapping
                public List<Order> list(@RequestParam(required = false) Order.Status status) { return List.of(); }

                /** Gets an order. */
                @GetMapping("/{id}")
                public Order get(@PathVariable UUID id) { return null; }

                /** Places an order. */
                @PostMapping
                @ResponseStatus(HttpStatus.CREATED)
                public Order create(@RequestBody Order order) { return order; }

                /** Attaches an invoice. */
                @PutMapping("/{id}/invoice")
                public void invoice(@PathVariable UUID id, @RequestPart MultipartFile file) {}
            }
            """, """
            package com.example.shop;

            import jakarta.ws.rs.*;

            /** Health. */
            @Path("/health")
            public class HealthResource {
                /** Is the shop up? */
                @GET @Produces("text/plain")
                public String health() { return "ok"; }
            }
            """);

    @Test
    void writesJsonAndYamlWithTheSameContent() throws Exception {
        TestCompiler.Result result = TestCompiler.compile(SAMPLE);

        assertThat(result.success()).as(result.report()).isTrue();
        assertThat(result.warnings()).isEmpty();
        JsonNode json = new ObjectMapper().readTree(result.json());
        JsonNode yaml = new YAMLMapper().readTree(result.yaml());
        assertThat(yaml).isEqualTo(json);
        assertThat(result.json()).startsWith("{\n  \"openapi\": \"3.1.0\",\n  \"info\": {\n");
        assertThat(result.yaml()).startsWith("openapi: 3.1.0\ninfo:\n  title: API\n  version: v0\n");
    }

    @Test
    void generatesValidOpenApi31And30() {
        TestCompiler.Result v31 = TestCompiler.compile(SAMPLE);
        TestCompiler.Result v30 = TestCompiler.compile(SAMPLE, "-Aopenapi.specVersion=3.0");

        for (TestCompiler.Result result : List.of(v31, v30)) {
            for (String content : List.of(result.json(), result.yaml())) {
                ParseOptions options = new ParseOptions();
                options.setResolve(true);
                SwaggerParseResult parsed = new OpenAPIV3Parser().readContents(content, null, options);
                assertThat(parsed.getMessages()).as(content).isEmpty();
                assertThat(parsed.getOpenAPI().getPaths()).containsKeys("/orders", "/orders/{id}", "/health");
            }
        }
        JsonNode spec = v30.spec();
        assertThat(spec.path("openapi").asText()).isEqualTo("3.0.3");
        JsonNode order = spec.at("/components/schemas/Order/properties");
        assertThat(order.path("note").toString())
                .isEqualTo("{\"type\":\"string\",\"description\":\"Anything the customer added\",\"nullable\":true}");
        assertThat(order.path("previous").toString())
                .isEqualTo("{\"allOf\":[{\"$ref\":\"#/components/schemas/Order\"}],\"nullable\":true}");
        assertThat(order.path("total").toString())
                .isEqualTo("{\"type\":\"number\",\"exclusiveMinimum\":true,\"minimum\":0}");
        assertThat(order.path("items").toString()).isEqualTo("{\"type\":\"integer\",\"format\":\"int32\",\"example\":3}");
        assertThat(order.path("id").toString()).isEqualTo("{\"type\":\"string\",\"format\":\"uuid\",\"description\":\"The order's id\"}");
        assertThat(order.path("status").toString()).isEqualTo("{\"$ref\":\"#/components/schemas/Status\"}");
    }

    @Test
    void outputLocationAndFormatsAreConfigurable() {
        TestCompiler.Result yamlOnly = TestCompiler.compile(SAMPLE, "-Aopenapi.output.dir=static/docs",
                "-Aopenapi.output.name=shop-api", "-Aopenapi.output.formats=yml");
        assertThat(yamlOnly.exists("static/docs/shop-api.yaml")).isTrue();
        assertThat(yamlOnly.exists("static/docs/shop-api.json")).isFalse();
        assertThat(yamlOnly.exists("META-INF/openapi/openapi.yaml")).isFalse();

        TestCompiler.Result root = TestCompiler.compile(SAMPLE, "-Aopenapi.output.dir=", "-Aopenapi.output.formats=json");
        assertThat(root.exists("openapi.json")).isTrue();
        assertThat(root.exists("openapi.yaml")).isFalse();
    }

    @Test
    void infoServersAndBasePathComeFromOptions() {
        TestCompiler.Result result = TestCompiler.compile(SAMPLE, "-Aopenapi.title=Shop", "-Aopenapi.version=1.4.0",
                "-Aopenapi.description=Buy things.", "-Aopenapi.servers=https://shop.example.com, http://localhost:8080",
                "-Aopenapi.basePath=/api/");

        JsonNode spec = result.spec();
        assertThat(spec.path("info").toString())
                .isEqualTo("{\"title\":\"Shop\",\"description\":\"Buy things.\",\"version\":\"1.4.0\"}");
        assertThat(spec.path("servers").toString())
                .isEqualTo("[{\"url\":\"https://shop.example.com\"},{\"url\":\"http://localhost:8080\"}]");
        assertThat(names(spec.path("paths"))).containsExactly("/api/health", "/api/orders", "/api/orders/{id}",
                "/api/orders/{id}/invoice");
    }

    @Test
    void outputDoesNotDependOnSourceOrder() {
        List<String> reversed = new ArrayList<>(SAMPLE);
        Collections.reverse(reversed);
        assertThat(TestCompiler.compile(reversed).json()).isEqualTo(TestCompiler.compile(SAMPLE).json());
    }

    @Test
    void writesNothingWithoutEndpoints() {
        TestCompiler.Result result = TestCompiler.compile("""
                package com.example;
                public record JustData(String value) {}
                """, "-Aopenapi.verbose");

        assertThat(result.success()).isTrue();
        assertThat(result.exists("META-INF/openapi/openapi.json")).isFalse();
        assertThat(result.notes()).containsExactly("strims-openapi: no Spring or JAX-RS endpoints in this compilation; nothing to write.");
    }

    @Test
    void verboseModeSummarizesTheOutput() {
        TestCompiler.Result result = TestCompiler.compile(SAMPLE, "-Aopenapi.verbose");
        assertThat(result.notes()).singleElement().asString()
                .startsWith("strims-openapi: wrote META-INF/openapi/openapi.json and META-INF/openapi/openapi.yaml (4 paths, 3 schemas) in ");
    }
}
