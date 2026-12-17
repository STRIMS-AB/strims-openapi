package com.strims.openapi.processor;

import static com.strims.openapi.processor.Fixtures.names;
import static com.strims.openapi.processor.Fixtures.operation;
import static com.strims.openapi.processor.Fixtures.parameter;
import static com.strims.openapi.processor.Fixtures.parameterNames;
import static com.strims.openapi.processor.Fixtures.texts;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class JaxRsTest {

    private static final String BOOK = """
            package com.example.library;

            /** A book. */
            public record Book(String isbn, String title, int year) {}
            """;

    @Test
    void documentsResourceClasses() {
        TestCompiler.Result result = TestCompiler.compile(List.of(BOOK, """
                package com.example.library;

                import jakarta.ws.rs.ApplicationPath;
                import jakarta.ws.rs.core.Application;

                /** Lends books. */
                @ApplicationPath("/api")
                public class LibraryApplication extends Application {}
                """, """
                package com.example.library;

                import java.util.List;
                import jakarta.ws.rs.*;
                import jakarta.ws.rs.core.*;

                /** The books of the library. */
                @Path("books")
                @Produces(MediaType.APPLICATION_JSON)
                @Consumes(MediaType.APPLICATION_JSON)
                public class BookResource {

                    /**
                     * Searches books.
                     *
                     * @param query words in the title
                     * @param limit how many books to return at most
                     * @return the books found
                     */
                    @GET
                    public List<Book> search(@QueryParam("q") String query, @QueryParam("limit") @DefaultValue("20") int limit,
                                             @Context UriInfo uriInfo, @Context HttpHeaders headers) { return List.of(); }

                    /**
                     * Gets one book.
                     *
                     * @throws NotFoundException when there's no such book
                     */
                    @GET
                    @Path("{isbn: [0-9-]{10,17}}")
                    public Book get(@PathParam("isbn") String isbn) { return null; }

                    /** Adds a book. */
                    @POST
                    public Response add(Book book) { return Response.status(201).build(); }

                    /** Removes a book. */
                    @DELETE
                    @Path("{isbn}")
                    public void remove(@PathParam("isbn") String isbn, @HeaderParam("X-Reason") String reason,
                                       @CookieParam("session") String session) {}
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        assertThat(result.warnings()).isEmpty();
        JsonNode spec = result.spec();
        assertThat(spec.at("/info/title").asText()).isEqualTo("Library API");
        assertThat(spec.at("/info/description").asText()).isEqualTo("Lends books.");
        assertThat(names(spec.path("paths"))).containsExactly("/api/books", "/api/books/{isbn}");

        JsonNode search = operation(spec, "GET /api/books");
        assertThat(texts(search.path("tags"))).containsExactly("Book");
        assertThat(parameterNames(search)).containsExactly("query:q", "query:limit");
        assertThat(parameter(search, "query", "q").path("description").asText()).isEqualTo("Words in the title");
        assertThat(parameter(search, "query", "limit").at("/schema/default").asInt()).isEqualTo(20);
        assertThat(search.at("/responses/200/description").asText()).isEqualTo("The books found");
        assertThat(search.at("/responses/200/content/application~1json/schema/items/$ref").asText())
                .isEqualTo("#/components/schemas/Book");

        JsonNode get = operation(spec, "GET /api/books/{isbn}");
        assertThat(parameter(get, "path", "isbn").at("/schema/pattern").asText()).isEqualTo("^[0-9-]{10,17}$");
        assertThat(get.at("/responses/404/description").asText()).isEqualTo("When there's no such book");

        JsonNode add = operation(spec, "POST /api/books");
        assertThat(add.at("/requestBody/content/application~1json/schema/$ref").asText()).isEqualTo("#/components/schemas/Book");
        assertThat(add.at("/requestBody/required").isMissingNode()).isTrue();
        assertThat(add.at("/responses/200/content/application~1json").toString()).isEqualTo("{}");

        JsonNode remove = operation(spec, "DELETE /api/books/{isbn}");
        assertThat(parameterNames(remove)).containsExactly("path:isbn", "header:X-Reason", "cookie:session");
        assertThat(names(remove.path("responses"))).containsExactly("204");
    }

    @Test
    void followsSubResourceLocators() {
        TestCompiler.Result result = TestCompiler.compile(List.of("""
                package com.example.library;

                import jakarta.ws.rs.*;

                @Path("/books")
                public class BookResource {
                    /**
                     * The reviews of a book.
                     *
                     * @param isbn the book's ISBN
                     */
                    @Path("{isbn}/reviews")
                    public ReviewResource reviews(@PathParam("isbn") String isbn) { return new ReviewResource(); }
                }
                """, """
                package com.example.library;

                import java.util.List;
                import jakarta.ws.rs.*;

                public class ReviewResource {
                    /** Lists the reviews of a book. */
                    @GET
                    public List<String> list() { return List.of(); }

                    /** Gets one review. */
                    @GET
                    @Path("{reviewId}")
                    public String get(@PathParam("reviewId") long reviewId) { return ""; }
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode spec = result.spec();
        JsonNode list = operation(spec, "GET /books/{isbn}/reviews");
        assertThat(texts(list.path("tags"))).containsExactly("Book");
        assertThat(parameter(list, "path", "isbn").path("description").asText()).isEqualTo("The book's ISBN");
        JsonNode get = operation(spec, "GET /books/{isbn}/reviews/{reviewId}");
        assertThat(parameterNames(get)).containsExactly("path:isbn", "path:reviewId");
        assertThat(get.at("/responses/200/content/text~1plain/schema/type").asText()).isEqualTo("string");
    }

    @Test
    void expandsBeanParamsFormsAndMultipart() {
        TestCompiler.Result result = TestCompiler.compile(List.of("""
                package com.example;

                import jakarta.ws.rs.*;

                public class Filter {
                    @QueryParam("author") String author;
                    @QueryParam("year") Integer year;
                    @HeaderParam("Accept-Language") String language;
                    private String page;
                    @QueryParam("page") public void setPage(String page) { this.page = page; }
                }
                """, """
                package com.example;

                import jakarta.ws.rs.*;
                import jakarta.ws.rs.core.*;

                @Path("/")
                public class FormResource {
                    @PathParam("tenant") String tenant;

                    @GET @Path("{tenant}/books")
                    public String search(@BeanParam Filter filter) { return ""; }

                    @POST @Path("{tenant}/login")
                    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
                    public void login(@FormParam("user") String user, @FormParam("password") String password) {}

                    @PUT @Path("{tenant}/cover")
                    @Consumes(MediaType.MULTIPART_FORM_DATA)
                    public void cover(@FormParam("image") EntityPart image, @FormParam("title") String title) {}
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode spec = result.spec();
        assertThat(parameterNames(operation(spec, "GET /{tenant}/books")))
                .containsExactly("path:tenant", "query:author", "query:year", "header:Accept-Language", "query:page");
        JsonNode login = operation(spec, "POST /{tenant}/login").at("/requestBody/content");
        assertThat(names(login)).containsExactly("application/x-www-form-urlencoded");
        assertThat(names(login.at("/application~1x-www-form-urlencoded/schema/properties"))).containsExactly("user", "password");
        JsonNode cover = operation(spec, "PUT /{tenant}/cover").at("/requestBody/content/multipart~1form-data/schema/properties");
        assertThat(cover.at("/image/format").asText()).isEqualTo("binary");
        assertThat(cover.at("/title/type").asText()).isEqualTo("string");
    }

    @Test
    void supportsTheJavaxNamespace() {
        TestCompiler.Result result = TestCompiler.compile("""
                package com.example;

                import javax.ws.rs.*;

                @Path("/legacy")
                public class LegacyResource {
                    /**
                     * Says hello.
                     *
                     * @throws NotAuthorizedException if you are not logged in
                     */
                    @GET @Path("{name}") @Produces("text/plain")
                    public String hello(@PathParam("name") String name) { return "hello " + name; }
                }
                """);

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode hello = operation(result.spec(), "GET /legacy/{name}");
        assertThat(hello.path("summary").asText()).isEqualTo("Says hello");
        assertThat(hello.at("/responses/200/content/text~1plain/schema/type").asText()).isEqualTo("string");
        assertThat(hello.at("/responses/401/description").asText()).isEqualTo("If you are not logged in");
    }

    @Test
    void documentsInterfaceResourcesOnce() {
        TestCompiler.Result result = TestCompiler.compile(List.of(BOOK, """
                package com.example.library;

                import java.util.List;
                import jakarta.ws.rs.*;

                /** Books, as an interface. */
                @Path("/books")
                public interface BookApi {
                    /**
                     * Lists books.
                     *
                     * @param year only books from this year
                     */
                    @GET
                    List<Book> list(@QueryParam("year") Integer year);
                }
                """, """
                package com.example.library;

                import java.util.List;

                public class BookResource implements BookApi {
                    @Override
                    public List<Book> list(Integer year) { return List.of(); }
                }
                """, """
                package com.example.library;

                import jakarta.ws.rs.*;

                /** Health checks, implemented elsewhere. */
                @Path("/health")
                public interface HealthApi {
                    /** Is the service up? */
                    @GET
                    String health();
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode spec = result.spec();
        assertThat(names(spec.path("paths"))).containsExactly("/books", "/health");
        JsonNode list = operation(spec, "GET /books");
        assertThat(list.path("summary").asText()).isEqualTo("Lists books");
        assertThat(parameter(list, "query", "year").path("description").asText()).isEqualTo("Only books from this year");
        assertThat(operation(spec, "GET /health").path("summary").asText()).isEqualTo("Is the service up?");
    }

    @Test
    void supportsResteasyReactive() {
        TestCompiler.Result result = TestCompiler.compile(Fixtures.with(Fixtures.RESTEASY_REACTIVE, BOOK, """
                package com.example.library;

                import jakarta.ws.rs.*;
                import org.jboss.resteasy.reactive.*;

                @Path("/books")
                public class BookResource {
                    @POST
                    @ResponseStatus(201)
                    public Book add(Book book) { return book; }

                    @GET @Path("{isbn}")
                    public Book get(@RestPath String isbn, @RestQuery String lang) { return null; }

                    @GET @Path("{isbn}/title")
                    public String title(String isbn) { return ""; }
                }
                """));

        assertThat(result.success()).as(result.report()).isTrue();
        JsonNode spec = result.spec();
        assertThat(names(operation(spec, "POST /books").path("responses"))).containsExactly("201");
        assertThat(parameterNames(operation(spec, "GET /books/{isbn}"))).containsExactly("path:isbn", "query:lang");
        JsonNode title = operation(spec, "GET /books/{isbn}/title");
        assertThat(parameterNames(title)).containsExactly("path:isbn");
        assertThat(title.path("requestBody").isMissingNode()).isTrue();
    }
}
