package dev.strims.openapi.processor;

import static dev.strims.openapi.processor.Fixtures.names;
import static dev.strims.openapi.processor.Fixtures.operation;
import static dev.strims.openapi.processor.Fixtures.parameter;
import static dev.strims.openapi.processor.Fixtures.parameterNames;
import static dev.strims.openapi.processor.Fixtures.texts;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class SpringTest {

    private static final String PET = """
            package com.example.pets;

            import java.util.List;
            import jakarta.validation.constraints.*;

            /**
             * A pet in the store.
             *
             * @param id unique identifier
             * @param name the pet's name
             */
            public record Pet(long id, @NotBlank String name, List<String> tags) {}
            """;

    private static final String NOT_FOUND = """
            package com.example.pets;

            import org.springframework.http.HttpStatus;
            import org.springframework.web.bind.annotation.ResponseStatus;

            @ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No such pet")
            public class PetNotFoundException extends RuntimeException {}
            """;

    @Test
    void documentsRestControllersFromJavadoc() {
        TestCompiler.Result result = TestCompiler.compile(List.of(PET, NOT_FOUND, """
                package com.example.pets;

                import java.util.List;
                import org.springframework.http.HttpStatus;
                import org.springframework.web.bind.annotation.*;

                /** Manage the pets of the store. */
                @RestController
                @RequestMapping("/pets")
                public class PetController {

                    /**
                     * Finds a pet by id.
                     *
                     * <p>Pets that were sold are found too.
                     *
                     * @param id the pet's id
                     * @return the pet
                     * @throws PetNotFoundException if no pet has this id
                     */
                    @GetMapping("/{id}")
                    public Pet get(@PathVariable long id) { throw new PetNotFoundException(); }

                    /**
                     * Adds a pet.
                     *
                     * @param pet the pet to add
                     * @return the stored pet
                     */
                    @PostMapping
                    @ResponseStatus(HttpStatus.CREATED)
                    public Pet create(@RequestBody Pet pet) { return pet; }

                    /** Deletes a pet. */
                    @DeleteMapping("/{id}")
                    @ResponseStatus(HttpStatus.NO_CONTENT)
                    public void delete(@PathVariable("id") long petId) {}
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        assertThat(result.warnings()).isEmpty();
        JsonNode spec = result.spec();
        assertThat(spec.path("openapi").asText()).isEqualTo("3.1.0");
        assertThat(names(spec.path("paths"))).containsExactly("/pets", "/pets/{id}");

        JsonNode get = operation(spec, "GET /pets/{id}");
        assertThat(texts(get.path("tags"))).containsExactly("Pet");
        assertThat(get.path("summary").asText()).isEqualTo("Finds a pet by id");
        assertThat(get.path("description").asText()).isEqualTo("Pets that were sold are found too.");
        assertThat(get.path("operationId").asText()).isEqualTo("get");
        JsonNode id = parameter(get, "path", "id");
        assertThat(id.path("description").asText()).isEqualTo("The pet's id");
        assertThat(id.path("required").asBoolean()).isTrue();
        assertThat(id.path("schema").toString()).isEqualTo("{\"type\":\"integer\",\"format\":\"int64\"}");
        assertThat(get.at("/responses/200/description").asText()).isEqualTo("The pet");
        assertThat(get.at("/responses/200/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/Pet");
        assertThat(get.at("/responses/404/description").asText()).isEqualTo("If no pet has this id");

        JsonNode create = operation(spec, "POST /pets");
        assertThat(create.at("/requestBody/description").asText()).isEqualTo("The pet to add");
        assertThat(create.at("/requestBody/required").asBoolean()).isTrue();
        assertThat(create.at("/requestBody/content/application~1json/schema/$ref").asText()).isEqualTo("#/components/schemas/Pet");
        assertThat(names(create.path("responses"))).containsExactly("201");
        assertThat(create.at("/responses/201/description").asText()).isEqualTo("The stored pet");

        JsonNode delete = operation(spec, "DELETE /pets/{id}");
        assertThat(parameterNames(delete)).containsExactly("path:id");
        assertThat(delete.at("/responses/204/description").asText()).isEqualTo("No Content");
        assertThat(delete.at("/responses/204/content").isMissingNode()).isTrue();

        JsonNode pet = Fixtures.schema(spec, "Pet");
        assertThat(pet.path("description").asText()).isEqualTo("A pet in the store.");
        assertThat(texts(pet.path("required"))).containsExactly("name");
        assertThat(pet.at("/properties/id/description").asText()).isEqualTo("Unique identifier");
        assertThat(pet.at("/properties/name/minLength").asInt()).isEqualTo(1);
        assertThat(pet.at("/properties/tags/type").asText()).isEqualTo("array");

        assertThat(spec.at("/tags/0/name").asText()).isEqualTo("Pet");
        assertThat(spec.at("/tags/0/description").asText()).isEqualTo("Manage the pets of the store.");
    }

    @Test
    void bindsEveryKindOfParameter() {
        TestCompiler.Result result = TestCompiler.compile(List.of("""
                package com.example;

                public class Filter {
                    private String name;
                    private Integer minAge;
                    public String getName() { return name; }
                    public void setName(String name) { this.name = name; }
                    public Integer getMinAge() { return minAge; }
                    public void setMinAge(Integer minAge) { this.minAge = minAge; }
                }
                """, """
                package com.example;

                import java.security.Principal;
                import java.util.*;
                import org.springframework.data.domain.Pageable;
                import org.springframework.data.web.PageableDefault;
                import org.springframework.ui.Model;
                import org.springframework.web.bind.annotation.*;

                @RestController
                public class SearchController {

                    /**
                     * Searches.
                     *
                     * @param q the words to look for
                     * @param limit at most this many
                     */
                    @GetMapping("/search")
                    public String search(@RequestParam String q, @RequestParam(defaultValue = "10") int limit,
                                         @RequestParam Optional<String> lang, @RequestParam(required = false) List<String> tag,
                                         @RequestHeader("X-Request-Id") String requestId,
                                         @RequestHeader(required = false) String accept,
                                         @CookieValue("session") String session,
                                         @RequestHeader Map<String, String> headers, @RequestParam Map<String, String> all,
                                         String unannotated, int page, Principal principal, Locale locale, Model model) {
                        return "";
                    }

                    @GetMapping("/filter")
                    public String filter(@ModelAttribute Filter filter, Filter again) { return ""; }

                    @GetMapping("/paged")
                    public String paged(@PageableDefault(size = 50, sort = "name") Pageable pageable) { return ""; }

                    @GetMapping("/regex/{id:[a-z]+}/{version:\\\\d+}")
                    public String regex(@PathVariable String id, @PathVariable int version) { return ""; }
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        assertThat(result.warnings()).as(result.report()).isEmpty();
        JsonNode spec = result.spec();

        JsonNode search = operation(spec, "GET /search");
        assertThat(parameterNames(search)).containsExactly("query:q", "query:limit", "query:lang", "query:tag",
                "header:X-Request-Id", "header:accept", "cookie:session", "query:unannotated", "query:page");
        assertThat(parameter(search, "query", "q").path("required").asBoolean()).isTrue();
        assertThat(parameter(search, "query", "q").path("description").asText()).isEqualTo("The words to look for");
        JsonNode limit = parameter(search, "query", "limit");
        assertThat(limit.path("required").isMissingNode()).isTrue();
        assertThat(limit.at("/schema/default").asInt()).isEqualTo(10);
        assertThat(limit.at("/schema/default").isInt()).isTrue();
        assertThat(parameter(search, "query", "lang").path("required").isMissingNode()).isTrue();
        assertThat(parameter(search, "query", "lang").at("/schema/type").asText()).isEqualTo("string");
        assertThat(parameter(search, "query", "tag").at("/schema/type").asText()).isEqualTo("array");
        assertThat(parameter(search, "header", "X-Request-Id").path("required").asBoolean()).isTrue();
        assertThat(parameter(search, "header", "accept").path("required").isMissingNode()).isTrue();
        assertThat(parameter(search, "cookie", "session").path("required").asBoolean()).isTrue();
        assertThat(parameter(search, "query", "unannotated").path("required").isMissingNode()).isTrue();
        assertThat(parameter(search, "query", "page").path("required").asBoolean()).isTrue();

        assertThat(parameterNames(operation(spec, "GET /filter"))).containsExactly("query:name", "query:minAge");

        JsonNode paged = operation(spec, "GET /paged");
        assertThat(parameterNames(paged)).containsExactly("query:page", "query:size", "query:sort");
        assertThat(parameter(paged, "query", "size").at("/schema/default").asInt()).isEqualTo(50);
        assertThat(texts(parameter(paged, "query", "sort").at("/schema/default"))).containsExactly("name,asc");

        JsonNode regex = operation(spec, "GET /regex/{id}/{version}");
        assertThat(parameter(regex, "path", "id").at("/schema/pattern").asText()).isEqualTo("^[a-z]+$");
        assertThat(parameter(regex, "path", "version").at("/schema/pattern").isMissingNode()).isTrue();
    }

    @Test
    void unwrapsResponseTypes() {
        TestCompiler.Result result = TestCompiler.compile(List.of(PET, """
                package com.example.pets;

                import java.util.concurrent.CompletableFuture;
                import org.springframework.core.io.Resource;
                import org.springframework.http.ResponseEntity;
                import org.springframework.web.bind.annotation.*;
                import reactor.core.publisher.Flux;
                import reactor.core.publisher.Mono;

                @RestController
                public class ResponseController {
                    @GetMapping("/mono") public Mono<Pet> mono() { return null; }
                    @GetMapping("/flux") public Flux<Pet> flux() { return null; }
                    @GetMapping(path = "/stream", produces = "application/x-ndjson") public Flux<Pet> stream() { return null; }
                    @GetMapping("/entity") public ResponseEntity<Pet> entity() { return null; }
                    @GetMapping("/future") public CompletableFuture<ResponseEntity<Pet>> future() { return null; }
                    @GetMapping("/empty") public ResponseEntity<Void> empty() { return null; }
                    @GetMapping("/wildcard") public ResponseEntity<?> wildcard() { return null; }
                    @GetMapping("/text") public String text() { return null; }
                    @GetMapping("/bytes") public byte[] bytes() { return null; }
                    @GetMapping("/file") public Resource file() { return null; }
                    @PostMapping("/nothing") public void nothing() {}
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode spec = result.spec();
        String pet = "{\"$ref\":\"#/components/schemas/Pet\"}";
        assertThat(operation(spec, "GET /mono").at("/responses/200/content/application~1json/schema").toString()).isEqualTo(pet);
        assertThat(operation(spec, "GET /flux").at("/responses/200/content/application~1json/schema").toString())
                .isEqualTo("{\"type\":\"array\",\"items\":" + pet + "}");
        assertThat(operation(spec, "GET /stream").at("/responses/200/content/application~1x-ndjson/schema").toString()).isEqualTo(pet);
        assertThat(operation(spec, "GET /entity").at("/responses/200/content/application~1json/schema").toString()).isEqualTo(pet);
        assertThat(operation(spec, "GET /future").at("/responses/200/content/application~1json/schema").toString()).isEqualTo(pet);
        assertThat(operation(spec, "GET /empty").at("/responses/200/content").isMissingNode()).isTrue();
        assertThat(operation(spec, "GET /wildcard").at("/responses/200/content").isMissingNode()).isTrue();
        assertThat(operation(spec, "GET /text").at("/responses/200/content/text~1plain/schema/type").asText()).isEqualTo("string");
        assertThat(operation(spec, "GET /bytes").at("/responses/200/content/application~1octet-stream/schema").toString())
                .isEqualTo("{\"type\":\"string\",\"format\":\"binary\"}");
        assertThat(operation(spec, "GET /file").at("/responses/200/content/application~1octet-stream/schema/format").asText())
                .isEqualTo("binary");
        JsonNode nothing = operation(spec, "POST /nothing");
        assertThat(nothing.at("/responses/200/description").asText()).isEqualTo("OK");
        assertThat(nothing.at("/responses/200/content").isMissingNode()).isTrue();
    }

    @Test
    void describesMultipartUploads() {
        TestCompiler.Result result = TestCompiler.compile("""
                package com.example;

                import java.util.List;
                import org.springframework.web.bind.annotation.*;
                import org.springframework.web.multipart.MultipartFile;

                @RestController
                public class UploadController {
                    /**
                     * Uploads files.
                     *
                     * @param file the main file
                     */
                    @PostMapping("/upload")
                    public void upload(@RequestPart MultipartFile file, @RequestParam List<MultipartFile> attachments,
                                       @RequestPart(required = false) String caption) {}
                }
                """);

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode body = operation(result.spec(), "POST /upload").path("requestBody");
        assertThat(body.path("required").asBoolean()).isTrue();
        JsonNode schema = body.at("/content/multipart~1form-data/schema");
        assertThat(texts(schema.path("required"))).containsExactly("file", "attachments");
        assertThat(schema.at("/properties/file").toString())
                .isEqualTo("{\"type\":\"string\",\"format\":\"binary\",\"description\":\"The main file\"}");
        assertThat(schema.at("/properties/attachments/items/format").asText()).isEqualTo("binary");
        assertThat(schema.at("/properties/caption/type").asText()).isEqualTo("string");
    }

    @Test
    void skipsViewControllersButKeepsResponseBodies() {
        TestCompiler.Result result = TestCompiler.compile("""
                package com.example;

                import org.springframework.http.ResponseEntity;
                import org.springframework.stereotype.Controller;
                import org.springframework.web.bind.annotation.*;

                @Controller
                public class PageController {
                    @GetMapping("/home") public String home() { return "home"; }
                    @GetMapping("/api/status") @ResponseBody public String status() { return "ok"; }
                    @GetMapping("/api/health") public ResponseEntity<String> health() { return null; }
                }
                """);

        assertThat(result.success()).as(result.report()).isTrue();
        assertThat(names(result.spec().path("paths"))).containsExactly("/api/health", "/api/status");
    }

    @Test
    void inheritsMappingsAndJavadocFromInterfacesAndGenericBaseClasses() {
        TestCompiler.Result result = TestCompiler.compile(List.of(PET, """
                package com.example.pets;

                import java.util.List;
                import org.springframework.web.bind.annotation.*;

                public abstract class CrudController<T, ID> {
                    /**
                     * Finds one item.
                     *
                     * @param id the item's id
                     */
                    @GetMapping("/{id}")
                    public T get(@PathVariable ID id) { return null; }

                    /** Lists all items. */
                    @GetMapping
                    public List<T> list() { return List.of(); }
                }
                """, """
                package com.example.pets;

                import org.springframework.web.bind.annotation.*;

                @RestController
                @RequestMapping("/pets")
                public class PetController extends CrudController<Pet, Long> {}
                """, """
                package com.example.pets;

                import org.springframework.web.bind.annotation.*;

                public interface StoreApi {
                    /**
                     * Counts the pets in the store.
                     *
                     * @param species only this species
                     * @return how many pets there are
                     */
                    @GetMapping("/store/count")
                    long count(@RequestParam(required = false) String species);
                }
                """, """
                package com.example.pets;

                import org.springframework.web.bind.annotation.*;

                @RestController
                public class StoreController implements StoreApi {
                    @Override
                    public long count(String kind) { return 0; }
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode spec = result.spec();
        JsonNode get = operation(spec, "GET /pets/{id}");
        assertThat(get.path("summary").asText()).isEqualTo("Finds one item");
        assertThat(parameter(get, "path", "id").path("schema").toString()).isEqualTo("{\"type\":\"integer\",\"format\":\"int64\"}");
        assertThat(get.at("/responses/200/content/application~1json/schema/$ref").asText()).isEqualTo("#/components/schemas/Pet");
        assertThat(operation(spec, "GET /pets").at("/responses/200/content/application~1json/schema/items/$ref").asText())
                .isEqualTo("#/components/schemas/Pet");

        JsonNode count = operation(spec, "GET /store/count");
        assertThat(count.path("summary").asText()).isEqualTo("Counts the pets in the store");
        // Spring takes the name from the implementation; the description still comes from the interface's Javadoc.
        assertThat(parameter(count, "query", "kind").path("description").asText()).isEqualTo("Only this species");
        assertThat(count.at("/responses/200/description").asText()).isEqualTo("How many pets there are");
        assertThat(texts(count.path("tags"))).containsExactly("Store");
    }

    @Test
    void mapsExceptionsToErrorResponses() {
        TestCompiler.Result result = TestCompiler.compile(List.of(PET, NOT_FOUND, """
                package com.example.pets;

                /** What went wrong. */
                public record ApiError(String code, String message) {}
                """, """
                package com.example.pets;

                public class OutOfStockException extends Exception {}
                """, """
                package com.example.pets;

                import org.springframework.http.HttpStatus;
                import org.springframework.http.ProblemDetail;
                import org.springframework.http.ResponseEntity;
                import org.springframework.web.bind.annotation.*;

                @RestControllerAdvice
                public class Errors {
                    @ExceptionHandler
                    @ResponseStatus(HttpStatus.CONFLICT)
                    public ResponseEntity<ApiError> outOfStock(OutOfStockException e) { return null; }

                    @ExceptionHandler(IllegalStateException.class)
                    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
                    public ProblemDetail unavailable() { return null; }
                }
                """, """
                package com.example.pets;

                import org.springframework.http.HttpStatus;
                import org.springframework.web.bind.annotation.*;

                @RestController
                public class ShopController {
                    /**
                     * Buys a pet.
                     *
                     * @throws IllegalArgumentException if the id is negative
                     * @throws IllegalStateException when the shop is closed
                     */
                    @PostMapping("/buy/{id}")
                    public Pet buy(@PathVariable long id) throws OutOfStockException, PetNotFoundException { return null; }

                    @ExceptionHandler(IllegalArgumentException.class)
                    @ResponseStatus(HttpStatus.BAD_REQUEST)
                    public ApiError badRequest() { return null; }
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode responses = operation(result.spec(), "POST /buy/{id}").path("responses");
        assertThat(names(responses)).containsExactly("200", "400", "404", "409", "503");
        assertThat(responses.at("/400/description").asText()).isEqualTo("If the id is negative");
        assertThat(responses.at("/400/content/application~1json/schema/$ref").asText()).isEqualTo("#/components/schemas/ApiError");
        assertThat(responses.at("/404/description").asText()).isEqualTo("No such pet");
        assertThat(responses.at("/404/content").isMissingNode()).isTrue();
        assertThat(responses.at("/409/description").asText()).isEqualTo("Conflict");
        assertThat(responses.at("/409/content/application~1json/schema/$ref").asText()).isEqualTo("#/components/schemas/ApiError");
        assertThat(responses.at("/503/description").asText()).isEqualTo("When the shop is closed");
        assertThat(responses.at("/503/content/application~1problem+json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/ProblemDetail");
    }

    @Test
    void honorsSwaggerAnnotations() {
        TestCompiler.Result result = TestCompiler.compile(List.of(PET, """
                package com.example.pets;

                /** An error. */
                public record Problem(String title) {}
                """, """
                package com.example.pets;

                import io.swagger.v3.oas.annotations.OpenAPIDefinition;
                import io.swagger.v3.oas.annotations.info.*;
                import io.swagger.v3.oas.annotations.servers.Server;

                @OpenAPIDefinition(
                        info = @Info(title = "Pet API", version = "2.1", description = "Pets!",
                                contact = @Contact(name = "Pet Team", email = "pets@example.com"),
                                license = @License(name = "Apache 2.0", identifier = "Apache-2.0")),
                        servers = @Server(url = "https://api.example.com", description = "Production"))
                public class ApiConfig {}
                """, """
                package com.example.pets;

                import io.swagger.v3.oas.annotations.*;
                import io.swagger.v3.oas.annotations.media.*;
                import io.swagger.v3.oas.annotations.responses.ApiResponse;
                import io.swagger.v3.oas.annotations.tags.Tag;
                import org.springframework.web.bind.annotation.*;

                @RestController
                @RequestMapping("/pets")
                @Tag(name = "Pets", description = "Everything about pets")
                public class PetController {

                    @Operation(summary = "List pets", description = "All of them.", operationId = "listPets",
                               tags = {"Pets", "Public"}, deprecated = true)
                    @ApiResponse(responseCode = "200", description = "The pets",
                                 content = @Content(array = @ArraySchema(schema = @Schema(implementation = Pet.class))))
                    @ApiResponse(responseCode = "400", description = "Bad filter",
                                 content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = Problem.class)))
                    @GetMapping
                    public Object list(@Parameter(description = "At most this many", example = "10") @RequestParam int limit,
                                       @Parameter(hidden = true) @RequestParam(required = false) String debug) { return null; }

                    @GetMapping("/{id}")
                    public Pet get(@PathVariable long id) { return null; }

                    @Hidden
                    @GetMapping("/internal")
                    public String internal() { return ""; }

                    @Operation(hidden = true)
                    @GetMapping("/secret")
                    public String secret() { return ""; }
                }
                """, """
                package com.example.pets;

                import io.swagger.v3.oas.annotations.Hidden;
                import org.springframework.web.bind.annotation.*;

                @Hidden
                @RestController
                public class AdminController {
                    @GetMapping("/admin") public String admin() { return ""; }
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode spec = result.spec();
        assertThat(names(spec.path("paths"))).containsExactly("/pets", "/pets/{id}");
        assertThat(spec.path("info").toString()).isEqualTo("{\"title\":\"Pet API\",\"description\":\"Pets!\","
                + "\"contact\":{\"name\":\"Pet Team\",\"email\":\"pets@example.com\"},"
                + "\"license\":{\"name\":\"Apache 2.0\",\"identifier\":\"Apache-2.0\"},\"version\":\"2.1\"}");
        assertThat(spec.path("servers").toString()).isEqualTo("[{\"url\":\"https://api.example.com\",\"description\":\"Production\"}]");

        JsonNode list = operation(spec, "GET /pets");
        assertThat(texts(list.path("tags"))).containsExactly("Pets", "Public");
        assertThat(list.path("summary").asText()).isEqualTo("List pets");
        assertThat(list.path("description").asText()).isEqualTo("All of them.");
        assertThat(list.path("operationId").asText()).isEqualTo("listPets");
        assertThat(list.path("deprecated").asBoolean()).isTrue();
        assertThat(parameterNames(list)).containsExactly("query:limit");
        JsonNode limit = parameter(list, "query", "limit");
        assertThat(limit.path("description").asText()).isEqualTo("At most this many");
        assertThat(limit.path("example").isInt()).isTrue();
        assertThat(list.at("/responses/200/description").asText()).isEqualTo("The pets");
        assertThat(list.at("/responses/200/content/application~1json/schema/items/$ref").asText()).isEqualTo("#/components/schemas/Pet");
        assertThat(list.at("/responses/400/content/application~1problem+json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/Problem");

        assertThat(texts(operation(spec, "GET /pets/{id}").path("tags"))).containsExactly("Pets");
        assertThat(spec.path("tags").toString()).isEqualTo(
                "[{\"name\":\"Pets\",\"description\":\"Everything about pets\"},{\"name\":\"Public\"}]");
    }

    @Test
    void resolvesPlaceholdersAndCombinesMappings() {
        TestCompiler.Result result = TestCompiler.compile("""
                package com.example;

                import org.springframework.web.bind.annotation.*;

                @RestController
                @RequestMapping("${api.base:/api}/v${api.current-version}")
                public class ThingController {
                    @RequestMapping(path = {"/things", "/items"}, method = {RequestMethod.GET, RequestMethod.HEAD})
                    public String things() { return ""; }
                }
                """, "-Aopenapi.property.api.currentVersion=2");

        assertThat(result.success()).as(result.report()).isTrue();
        assertThat(result.warnings()).isEmpty();
        JsonNode spec = result.spec();
        assertThat(names(spec.path("paths"))).containsExactly("/api/v2/items", "/api/v2/things");
        assertThat(operation(spec, "GET /api/v2/items").path("operationId").asText()).isEqualTo("thingsGet");
        assertThat(operation(spec, "HEAD /api/v2/items").path("operationId").asText()).isEqualTo("thingsHead");
        assertThat(operation(spec, "GET /api/v2/things").path("operationId").asText()).isEqualTo("thingsGet_2");
    }

    @Test
    void prefixesOperationIdsThatWouldCollide() {
        TestCompiler.Result result = TestCompiler.compile(List.of("""
                package com.example;

                import java.util.List;
                import org.springframework.web.bind.annotation.*;

                @RestController
                public class UserController {
                    @GetMapping("/users") public List<String> list() { return null; }
                    @GetMapping("/users/me") public String me() { return null; }
                }
                """, """
                package com.example;

                import java.util.List;
                import org.springframework.web.bind.annotation.*;

                @RestController
                public class OrderItemController {
                    @GetMapping("/order-items") public List<String> list() { return null; }
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode spec = result.spec();
        assertThat(operation(spec, "GET /users").path("operationId").asText()).isEqualTo("userList");
        assertThat(operation(spec, "GET /order-items").path("operationId").asText()).isEqualTo("orderItemList");
        assertThat(operation(spec, "GET /users/me").path("operationId").asText()).isEqualTo("me");
        assertThat(texts(operation(spec, "GET /order-items").path("tags"))).containsExactly("Order Item");
    }

    @Test
    void titlesTheApiAfterTheApplicationClass() {
        TestCompiler.Result result = TestCompiler.compile(Fixtures.with(Fixtures.SPRING_BOOT, """
                package com.example;

                /**
                 * Sells pets.
                 *
                 * And their <b>food</b>.
                 */
                @org.springframework.boot.autoconfigure.SpringBootApplication
                public class PetstoreApplication {}
                """, """
                package com.example;

                import org.springframework.web.bind.annotation.*;

                @RestController
                public class PingController {
                    @GetMapping("/ping") public String ping() { return "pong"; }
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        assertThat(result.spec().path("info").toString())
                .isEqualTo("{\"title\":\"Petstore API\",\"description\":\"Sells pets.\\n\\nAnd their **food**.\",\"version\":\"v0\"}");
    }

    @Test
    void marksDeprecatedOperations() {
        TestCompiler.Result result = TestCompiler.compile("""
                package com.example;

                import org.springframework.web.bind.annotation.*;

                @RestController
                public class OldController {
                    /** Old. */
                    @Deprecated
                    @GetMapping("/old") public String old() { return ""; }

                    /**
                     * Older.
                     *
                     * @deprecated use {@code /new} instead
                     */
                    @GetMapping("/older") public String older() { return ""; }

                    @GetMapping("/new") public String current(@Deprecated @RequestParam(required = false) String legacy) { return ""; }
                }
                """);

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode spec = result.spec();
        assertThat(operation(spec, "GET /old").path("deprecated").asBoolean()).isTrue();
        assertThat(operation(spec, "GET /older").path("deprecated").asBoolean()).isTrue();
        JsonNode current = operation(spec, "GET /new");
        assertThat(current.path("deprecated").isMissingNode()).isTrue();
        assertThat(parameter(current, "query", "legacy").path("deprecated").asBoolean()).isTrue();
    }
}
