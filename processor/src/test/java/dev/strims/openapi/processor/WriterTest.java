package dev.strims.openapi.processor;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WriterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final YAMLMapper YAML = new YAMLMapper();

    /** Strings a careless YAML writer turns into booleans, numbers, dates, comments or syntax errors. */
    private static final List<String> TRICKY = List.of(
            "", " ", "  two", "yes", "No", "ON", "off", "y", "n", "true", "False", "null", "Null", "~", "123", "1.5",
            "-1", "+1", ".5", "0x1F", "0o17", "017", "0b101", "1e3", "1_000", ".inf", "-.Inf", ".NaN", "12:30",
            "1:2:3", "2024-01-01", "2024-01-01T10:00:00Z", "@at", "`tick", "#hash", "a #comment", "a#b", "key: value",
            "trailing:", "- dash", "-", "?", "? q", ":", "[x]", "{x}", "a, b", "!tag", "&anchor", "*alias", "|", ">",
            "%", "'quote", "\"dq", "it's", "tab\there", "line\nbreak", "two\n\nlines", "ends\n", "\nstarts",
            " leading", "trailing ", "sep\u2028arator", "nel\u0085", "control\u0001", "bom\uFEFF", "c1\u0090",
            "emoji \uD83D\uDE42", "caf\u00e9", "100%", "x: y: z", "C:\\path", "<<", "=", "back\\slash",
            "#/components/schemas/Pet", "/pets/{id}", "application/json", "text/*", "a: b\nc: d", "  indented\nlines",
            "- item\n- item", "```\ncode\n```");

    @Test
    void yamlKeepsEveryStringAString() throws Exception {
        for (String value : TRICKY) {
            String yaml = Yaml.write(Map.of("value", value));
            JsonNode parsed = YAML.readTree(yaml);
            assertThat(parsed.path("value").isTextual()).as("%s written as %s", value, yaml).isTrue();
            assertThat(parsed.path("value").asText()).as("written as %s", yaml).isEqualTo(value);
        }
    }

    @Test
    void yamlQuotesKeysOnlyWhenNeeded() throws Exception {
        Map<String, Object> map = new LinkedHashMap<>();
        for (String key : List.of("200", "default", "/pets/{id}", "x-name", "yes", "#/x", "a: b", "<<")) {
            map.put(key, "v");
        }
        String yaml = Yaml.write(map);
        assertThat(yaml).contains("\n/pets/{id}: v\n").contains("\"200\": v").contains("default: v");
        assertThat(JsonNodes.names(YAML.readTree(yaml))).containsExactlyElementsOf(map.keySet());
    }

    @Test
    void jsonAndYamlDescribeTheSameTree() throws Exception {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("int", 1);
        document.put("long", 5_000_000_000L);
        document.put("decimal", new BigDecimal("0.5"));
        document.put("big", new BigDecimal("12345678901234567890.25"));
        document.put("bool", true);
        document.put("emptyMap", new LinkedHashMap<>());
        document.put("emptyList", new ArrayList<>());
        List<Object> items = new ArrayList<>();
        items.add(SchemaGenerator.map("name", "a", "nested", SchemaGenerator.map("deep", List.of(1, 2))));
        items.add(List.of("x", List.of()));
        items.add(SchemaGenerator.map());
        document.put("items", items);
        Map<String, Object> strings = new LinkedHashMap<>();
        for (int i = 0; i < TRICKY.size(); i++) {
            strings.put("s" + i, TRICKY.get(i));
        }
        document.put("strings", strings);

        JsonNode fromJson = JSON.readTree(Json.write(document));
        JsonNode fromYaml = YAML.readTree(Yaml.write(document));
        assertThat(fromYaml).isEqualTo(fromJson);
        assertThat(Json.write(document)).contains("\"big\": 12345678901234567890.25,");
        assertThat(Yaml.write(document)).contains("\nbig: 12345678901234567890.25\n");
    }

    @Test
    void writesReadableYaml() {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("description", "First line.\n\nSecond line.");
        document.put("tags", List.of(SchemaGenerator.map("name", "Pet", "description", "Pets")));
        assertThat(Yaml.write(document)).isEqualTo("""
                description: |-
                  First line.

                  Second line.
                tags:
                  - name: Pet
                    description: Pets
                """);
    }

    @Test
    void jsonIsPrettyAndEscaped() {
        assertThat(Json.write(SchemaGenerator.map("a", List.of(1, "x\u2028\"y\""), "b", SchemaGenerator.map())))
                .isEqualTo("""
                        {
                          "a": [
                            1,
                            "x\\u2028\\"y\\""
                          ],
                          "b": {}
                        }
                        """);
    }

    /** Small JsonNode helpers. */
    static final class JsonNodes {
        static List<String> names(JsonNode node) {
            return Fixtures.names(node);
        }
    }
}
