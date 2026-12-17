package dev.strims.openapi.processor;

import static dev.strims.openapi.processor.Fixtures.names;
import static dev.strims.openapi.processor.Fixtures.operation;
import static dev.strims.openapi.processor.Fixtures.schema;
import static dev.strims.openapi.processor.Fixtures.texts;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class SchemaTest {

    /** Compiles the types with a controller that returns each of them from {@code GET /<n>}. */
    private static TestCompiler.Result compile(List<String> types, String... returned) {
        StringBuilder controller = new StringBuilder("""
                package com.example;

                import org.springframework.web.bind.annotation.*;

                @RestController
                public class TestController {
                """);
        for (int i = 0; i < returned.length; i++) {
            controller.append("    @GetMapping(\"/").append(i).append("\") public ").append(returned[i])
                    .append(" get").append(i).append("() { return null; }\n");
        }
        controller.append("}\n");
        TestCompiler.Result result = TestCompiler.compile(Fixtures.with(types, controller.toString()));
        assertThat(result.success()).as(result.report()).isTrue();
        return result;
    }

    @Test
    void describesRecordsEnumsAndGenerics() {
        TestCompiler.Result result = compile(List.of("""
                package com.example;

                import java.util.List;

                /** A page of results. */
                public record Page<T>(List<T> items, long total) {}
                """, """
                package com.example;

                import java.util.*;

                /**
                 * A user.
                 *
                 * @param name the user's name
                 */
                public record User(String name, Role role, Map<String, Integer> scores, Set<String> tags,
                                   Optional<String> nickname, byte[] avatar, int[] numbers, User manager) {}
                """, """
                package com.example;

                import com.fasterxml.jackson.annotation.JsonProperty;

                /** What a user may do. */
                public enum Role {
                    /** Can do anything. */
                    ADMIN,
                    @JsonProperty("member") MEMBER
                }
                """, """
                package com.example;

                import com.fasterxml.jackson.annotation.JsonValue;

                public enum Level {
                    LOW(1), HIGH(2);
                    private final int code;
                    Level(int code) { this.code = code; }
                    @JsonValue public int code() { return code; }
                }
                """), "Page<User>", "Level", "java.util.Map<String, Page<Role>>");

        JsonNode spec = result.spec();
        assertThat(names(spec.at("/components/schemas"))).containsExactly("Level", "PageRole", "PageUser", "Role", "User");
        JsonNode page = schema(spec, "PageUser");
        assertThat(page.path("description").asText()).isEqualTo("A page of results.");
        assertThat(page.at("/properties/items/items/$ref").asText()).isEqualTo("#/components/schemas/User");
        assertThat(page.at("/properties/total").toString()).isEqualTo("{\"type\":\"integer\",\"format\":\"int64\"}");

        JsonNode user = schema(spec, "User");
        assertThat(names(user.path("properties")))
                .containsExactly("name", "role", "scores", "tags", "nickname", "avatar", "numbers", "manager");
        assertThat(user.at("/properties/name/description").asText()).isEqualTo("The user's name");
        assertThat(user.at("/properties/scores").toString())
                .isEqualTo("{\"type\":\"object\",\"additionalProperties\":{\"type\":\"integer\",\"format\":\"int32\"}}");
        assertThat(user.at("/properties/tags/uniqueItems").asBoolean()).isTrue();
        assertThat(user.at("/properties/nickname").toString()).isEqualTo("{\"type\":\"string\"}");
        assertThat(user.at("/properties/avatar").toString()).isEqualTo("{\"type\":\"string\",\"format\":\"byte\"}");
        assertThat(user.at("/properties/numbers/items/format").asText()).isEqualTo("int32");
        assertThat(user.at("/properties/manager/$ref").asText()).isEqualTo("#/components/schemas/User");
        assertThat(user.path("required").isMissingNode()).isTrue();

        JsonNode role = schema(spec, "Role");
        assertThat(texts(role.path("enum"))).containsExactly("ADMIN", "member");
        assertThat(role.path("description").asText()).isEqualTo("What a user may do.\n\n- `ADMIN`: Can do anything");
        assertThat(schema(spec, "Level").toString()).isEqualTo("{\"type\":\"integer\",\"format\":\"int32\"}");

        JsonNode map = operation(spec, "GET /2").at("/responses/200/content/application~1json/schema");
        assertThat(map.at("/additionalProperties/$ref").asText()).isEqualTo("#/components/schemas/PageRole");
    }

    @Test
    void followsJacksonAnnotations() {
        TestCompiler.Result result = compile(List.of("""
                package com.example;

                import com.fasterxml.jackson.annotation.*;
                import com.fasterxml.jackson.databind.PropertyNamingStrategies;
                import com.fasterxml.jackson.databind.annotation.JsonNaming;

                @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
                @JsonIgnoreProperties({"internalCode"})
                public class Account {
                    public String firstName;
                    @JsonProperty("mail") public String email;
                    @JsonIgnore public String password;
                    public transient String cache;
                    public String internalCode;
                    private String hidden;
                    private String secret;
                    private String url;

                    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
                    public String getSecret() { return secret; }
                    public String getURL() { return url; }
                    public static String getStatic() { return null; }
                }
                """, """
                package com.example;

                import com.fasterxml.jackson.annotation.JsonPropertyOrder;

                @JsonPropertyOrder({"b", "a"})
                public record Ordered(String a, String b, String c) {}
                """), "Account", "Ordered");

        JsonNode spec = result.spec();
        JsonNode account = schema(spec, "Account");
        assertThat(names(account.path("properties"))).containsExactly("first_name", "mail", "secret", "url");
        assertThat(account.at("/properties/secret/writeOnly").asBoolean()).isTrue();
        assertThat(names(schema(spec, "Ordered").path("properties"))).containsExactly("b", "a", "c");
    }

    @Test
    void turnsBeanValidationIntoConstraints() {
        TestCompiler.Result result = compile(List.of("""
                package com.example;

                import java.math.BigDecimal;
                import java.util.List;
                import jakarta.validation.constraints.*;

                public record Signup(
                        @NotNull @Size(min = 3, max = 20) String username,
                        @Email String email,
                        @Pattern(regexp = "[A-Z]{2}") String country,
                        @Min(18) @Max(120) int age,
                        @Positive BigDecimal amount,
                        @DecimalMin(value = "0.5", inclusive = false) double ratio,
                        @NotEmpty List<String> roles,
                        @Size(max = 5) List<String> tags,
                        @NegativeOrZero long balance,
                        @NotBlank String nickname) {}
                """), "Signup");

        JsonNode signup = schema(result.spec(), "Signup");
        assertThat(texts(signup.path("required"))).containsExactly("username", "roles", "nickname");
        JsonNode properties = signup.path("properties");
        assertThat(properties.path("username").toString()).isEqualTo("{\"type\":\"string\",\"minLength\":3,\"maxLength\":20}");
        assertThat(properties.at("/email/format").asText()).isEqualTo("email");
        assertThat(properties.at("/country/pattern").asText()).isEqualTo("[A-Z]{2}");
        assertThat(properties.at("/age/minimum").asInt()).isEqualTo(18);
        assertThat(properties.at("/age/maximum").asInt()).isEqualTo(120);
        assertThat(properties.at("/amount/exclusiveMinimum").asInt()).isZero();
        assertThat(properties.at("/ratio/exclusiveMinimum").asDouble()).isEqualTo(0.5);
        assertThat(properties.at("/roles/minItems").asInt()).isEqualTo(1);
        assertThat(properties.at("/tags/maxItems").asInt()).isEqualTo(5);
        assertThat(properties.at("/balance/maximum").asInt()).isZero();
        assertThat(properties.at("/nickname/minLength").asInt()).isEqualTo(1);
    }

    @Test
    void readsJSpecifyNullness() {
        TestCompiler.Result result = compile(List.of("""
                package com.example;

                import java.util.Optional;
                import org.jspecify.annotations.*;

                @NullMarked
                public record Profile(String name, @Nullable String bio, Optional<String> nick, @Nullable Profile parent) {}
                """, """
                package com.example;

                import org.jspecify.annotations.Nullable;

                public record Unmarked(String name, @Nullable String bio) {}
                """), "Profile", "Unmarked");

        JsonNode spec = result.spec();
        JsonNode profile = schema(spec, "Profile");
        assertThat(texts(profile.path("required"))).containsExactly("name");
        assertThat(profile.at("/properties/bio/type").toString()).isEqualTo("[\"string\",\"null\"]");
        assertThat(profile.at("/properties/parent").toString())
                .isEqualTo("{\"anyOf\":[{\"$ref\":\"#/components/schemas/Profile\"},{\"type\":\"null\"}]}");
        JsonNode unmarked = schema(spec, "Unmarked");
        assertThat(unmarked.path("required").isMissingNode()).isTrue();
        assertThat(unmarked.at("/properties/name/type").asText()).isEqualTo("string");
    }

    @Test
    void appliesSwaggerSchemaAnnotations() {
        TestCompiler.Result result = compile(List.of("""
                package com.example;

                import io.swagger.v3.oas.annotations.media.Schema;

                @Schema(name = "Article", description = "Something for sale")
                public record Item(
                        @Schema(description = "Stock keeping unit", example = "AB-1") String sku,
                        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", example = "3") int count,
                        @Schema(allowableValues = {"S", "M", "L"}) String size,
                        @Schema(hidden = true) String internal,
                        @Schema(name = "display_name") String displayName,
                        @Schema(implementation = String.class) Object anything,
                        @Schema(accessMode = Schema.AccessMode.READ_ONLY) long id) {}
                """), "Item");

        JsonNode spec = result.spec();
        assertThat(names(spec.at("/components/schemas"))).containsExactly("Article");
        JsonNode article = schema(spec, "Article");
        assertThat(article.path("description").asText()).isEqualTo("Something for sale");
        assertThat(texts(article.path("required"))).containsExactly("count");
        assertThat(names(article.path("properties"))).containsExactly("sku", "count", "size", "display_name", "anything", "id");
        assertThat(article.at("/properties/sku").toString())
                .isEqualTo("{\"type\":\"string\",\"description\":\"Stock keeping unit\",\"examples\":[\"AB-1\"]}");
        assertThat(article.at("/properties/count/minimum").asInt()).isEqualTo(1);
        assertThat(article.at("/properties/count/examples/0").isIntegralNumber()).isTrue();
        assertThat(texts(article.at("/properties/size/enum"))).containsExactly("S", "M", "L");
        assertThat(article.at("/properties/anything/type").asText()).isEqualTo("string");
        assertThat(article.at("/properties/id/readOnly").asBoolean()).isTrue();
    }

    @Test
    void namesGenericInstancesAndDisambiguatesCollisions() {
        TestCompiler.Result result = compile(List.of("""
                package com.example.a;
                public record Item(String a) {}
                """, """
                package com.example.b;
                public record Item(String b) {}
                """, """
                package com.example;
                public record Wrapper<T>(T value) {}
                """), "com.example.a.Item", "com.example.b.Item", "Wrapper<java.util.List<com.example.a.Item>>");

        JsonNode spec = result.spec();
        assertThat(names(spec.at("/components/schemas"))).containsExactly("Item", "WrapperListItem", "com.example.b.Item");
        assertThat(operation(spec, "GET /1").at("/responses/200/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/com.example.b.Item");
        assertThat(result.warnings()).singleElement().asString()
                .contains("Two types would publish the schema \"Item\"")
                .endsWith("[openapi:schema-name-collision]");
    }

    @Test
    void understandsLombokAccessors() {
        TestCompiler.Result result = compile(List.of("""
                package lombok;
                import java.lang.annotation.*;
                @Target(ElementType.TYPE) @Retention(RetentionPolicy.SOURCE)
                public @interface Data {}
                """, """
                package com.example;

                @lombok.Data
                public class Dto {
                    private String name;
                    private boolean active;
                    private boolean isEnabled;
                    private static String CONSTANT = "x";
                }
                """), "Dto");

        assertThat(names(schema(result.spec(), "Dto").path("properties"))).containsExactly("name", "active", "enabled");
    }
}
