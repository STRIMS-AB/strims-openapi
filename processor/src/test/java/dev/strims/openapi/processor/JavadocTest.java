package dev.strims.openapi.processor;

import static dev.strims.openapi.processor.Fixtures.operation;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

class JavadocTest {

    private static Javadoc.Doc html(String comment) {
        return Javadoc.parse(comment, false);
    }

    @Test
    void firstSentenceIsTheSummary() {
        Javadoc.Doc doc = html(" Finds a pet. Sold pets too.\n\n Second paragraph.\n");
        assertThat(doc.summary()).isEqualTo("Finds a pet");
        assertThat(doc.body()).isEqualTo("Sold pets too.\n\nSecond paragraph.");
        assertThat(html(" Lists pets\n").summary()).isEqualTo("Lists pets");
        assertThat(html(" Version 1.2 of the API is here.\n").summary()).isEqualTo("Version 1.2 of the API is here");
        assertThat(html(" {@summary Short one.} The long story.\n").summary()).isEqualTo("Short one");
        assertThat(html(" {@summary Short one.} The long story.\n").body()).isEqualTo("The long story.");
    }

    @Test
    void readsBlockTags() {
        Javadoc.Doc doc = html("""
                 Gets one.

                 @param <T> the type, ignored
                 @param id the id,
                     on two lines
                 @return the item
                 @throws IllegalStateException when closed
                 @exception java.io.IOException on I/O errors
                 @deprecated use {@code find} instead
                 @since 1.0
                """);
        assertThat(doc.params()).containsOnlyKeys("id");
        assertThat(doc.params().get("id")).isEqualTo("the id, on two lines");
        assertThat(doc.returns()).isEqualTo("the item");
        assertThat(doc.throwsTags()).containsExactly(new Javadoc.Throws("IllegalStateException", "when closed"),
                new Javadoc.Throws("java.io.IOException", "on I/O errors"));
        assertThat(doc.deprecated()).isEqualTo("use `find` instead");
        assertThat(doc.text()).isEqualTo("Gets one.");
    }

    @Test
    void rendersInlineTags() {
        assertThat(html(" Uses {@code List<String>} and {@literal <b>}.\n").text()).isEqualTo("Uses `List<String>` and <b>.");
        assertThat(html(" See {@link Pet}, {@link Pet#name()}, {@link #find(long, String) find} and {@linkplain Pet pets}.\n").text())
                .isEqualTo("See `Pet`, `Pet.name`, find and pets.");
        assertThat(html(" At most {@value #MAX} items. {@inheritDoc}\n").text()).isEqualTo("At most `MAX` items.");
        assertThat(html(" Code with {@code a{b}c} braces.\n").text()).isEqualTo("Code with `a{b}c` braces.");
    }

    @Test
    void convertsHtmlToMarkdown() {
        assertThat(html("""
                 Intro <b>bold</b> and <i>italic</i>, <code>code</code>.
                 <p>Second &amp; last &lt;paragraph&gt;.
                 <ul>
                   <li>one</li>
                   <li>two</li>
                 </ul>
                 <a href="https://example.com">a link</a>
                """).text())
                .isEqualTo("Intro **bold** and *italic*, `code`.\n\nSecond & last <paragraph>.\n\n- one\n- two\n\n"
                        + "[a link](https://example.com)");
    }

    @Test
    void keepsCodeBlocks() {
        assertThat(html("""
                 Example:
                 <pre>{@code
                 if (a < b) {
                     run();
                 }
                 }</pre>
                 Done.
                """).text()).isEqualTo("Example:\n\n```\nif (a < b) {\n    run();\n}\n```\n\nDone.");
    }

    @Test
    void readsMarkdownComments() {
        Javadoc.Doc doc = Javadoc.parse("""
                Finds a *pet*. More.

                - one
                - two

                ```
                @NotATag inside code
                ```

                @param id the [id](https://example.com)
                """, true);
        assertThat(doc.summary()).isEqualTo("Finds a *pet*");
        assertThat(doc.body()).isEqualTo("More.\n\n- one\n- two\n\n```\n@NotATag inside code\n```");
        assertThat(doc.params().get("id")).isEqualTo("the [id](https://example.com)");
    }

    @Test
    void usesMarkdownDocCommentsOnNewJdks() {
        assumeTrue(Runtime.version().feature() >= 23, "/// comments are Javadoc since JDK 23");
        TestCompiler.Result result = TestCompiler.compile("""
                package com.example;

                import org.springframework.web.bind.annotation.*;

                @RestController
                public class HelloController {
                    /// Says **hello**.
                    ///
                    /// Politely.
                    ///
                    /// @param name who to greet
                    @GetMapping("/hello")
                    public String hello(@RequestParam String name) { return "hello " + name; }
                }
                """);
        JsonNode hello = operation(result.spec(), "GET /hello");
        assertThat(hello.path("summary").asText()).isEqualTo("Says **hello**");
        assertThat(hello.path("description").asText()).isEqualTo("Politely.");
        assertThat(hello.at("/parameters/0/description").asText()).isEqualTo("Who to greet");
    }
}
