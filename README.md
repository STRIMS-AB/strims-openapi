# strims-openapi

[![Maven Central](https://img.shields.io/maven-central/v/com.strims/strims-openapi)](https://central.sonatype.com/artifact/com.strims/strims-openapi)
[![Build](https://github.com/STRIMS-AB/strims-openapi/actions/workflows/build.yml/badge.svg)](https://github.com/STRIMS-AB/strims-openapi/actions/workflows/build.yml)

**Your OpenAPI document, written by the Java compiler.**

strims-openapi is an annotation processor for Spring MVC, Spring WebFlux and Jakarta REST (JAX-RS). Add one line to
your build, and every compilation writes `openapi.json` and `openapi.yaml` next to your classes, documented from the
Javadoc you already write.

- **One line of setup.** No build plugin, no configuration file, no annotations to learn, no application to start.
- **Javadoc is the documentation.** Summaries, descriptions, parameters, responses and error codes come from your doc
  comments, including Markdown `///` comments.
- **The compiler reviews your API.** A path variable with a typo, two methods on one route, a GET that reads a body:
  you get a warning on the exact line, saying how to fix it.
- **Same sources, same bytes.** Output is sorted and stable, so build caches hit and diffs mean something.
- **Nothing at runtime.** The processor runs inside `javac` and adds no dependency to your application.

## Quick start

Gradle:

```groovy
dependencies {
    annotationProcessor 'com.strims:strims-openapi:0.1.0'
}
```

Gradle Kotlin DSL:

```kotlin
dependencies {
    annotationProcessor("com.strims:strims-openapi:0.1.0")
}
```

Maven:

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-compiler-plugin</artifactId>
    <version>3.16.0</version>
    <configuration>
        <annotationProcessorPaths>
            <path>
                <groupId>com.strims</groupId>
                <artifactId>strims-openapi</artifactId>
                <version>0.1.0</version>
            </path>
            <!-- Maven runs only the processors listed here: add Lombok, MapStruct... too if you use them. -->
        </annotationProcessorPaths>
    </configuration>
</plugin>
```

Compile. The document is now part of your classes, and of your jar:

```
build/classes/java/main/META-INF/openapi/openapi.json    (Maven: target/classes/META-INF/openapi/)
build/classes/java/main/META-INF/openapi/openapi.yaml
```

## From Javadoc to OpenAPI

This code:

```java
/** Everything about the pets in the store. */
@RestController
@RequestMapping("/pets")
public class PetController {

    /**
     * Finds a pet by id.
     *
     * @param id the pet's id
     * @return the pet
     * @throws PetNotFoundException if no pet has this id
     */
    @GetMapping("/{id}")
    public Pet get(@PathVariable long id) { ... }
}

/**
 * A pet in the store.
 *
 * @param id the pet's id
 * @param name what the pet answers to
 * @param birthDate when the pet was born, if known
 */
@NullMarked
public record Pet(long id, @NotBlank @Size(max = 50) String name, @Nullable LocalDate birthDate) {}

@ResponseStatus(HttpStatus.NOT_FOUND)
public class PetNotFoundException extends RuntimeException {}
```

compiles to this `openapi.yaml`:

```yaml
openapi: 3.1.0
info:
  title: API
  version: v0
tags:
  - name: Pet
    description: Everything about the pets in the store.
paths:
  /pets/{id}:
    get:
      tags:
        - Pet
      summary: Finds a pet by id
      operationId: get
      parameters:
        - name: id
          in: path
          description: The pet's id
          required: true
          schema:
            type: integer
            format: int64
      responses:
        "200":
          description: The pet
          content:
            application/json:
              schema:
                $ref: "#/components/schemas/Pet"
        "404":
          description: If no pet has this id
components:
  schemas:
    Pet:
      type: object
      description: A pet in the store.
      required:
        - id
        - name
      properties:
        id:
          type: integer
          format: int64
          description: The pet's id
        name:
          type: string
          minLength: 1
          maxLength: 50
          description: What the pet answers to
        birthDate:
          type:
            - string
            - "null"
          format: date
          description: When the pet was born, if known
```

The 404 comes from `@throws` and the exception's `@ResponseStatus`. `required` and the `null` type come from JSpecify,
and the length limits from Bean Validation. Set the title and version with [options](#options), or let the title
follow your application class: `PetstoreApplication` becomes "Petstore API".

## What your Javadoc becomes

| Javadoc                                                       | OpenAPI                                                       |
|---------------------------------------------------------------|---------------------------------------------------------------|
| First sentence of a method's comment                          | `summary`                                                     |
| The rest of it                                                | `description`                                                 |
| `@param`                                                      | Parameter or request body `description`                       |
| `@return`                                                     | Success response `description`                                |
| `@throws`, and `throws` clauses                               | Error responses, with the status your handlers give (below)   |
| `@deprecated`, `@Deprecated`                                  | `deprecated: true`                                            |
| Controller or resource class comment                          | Tag `description`                                             |
| Record `@param`, field and getter comments                    | Property `description`                                        |
| Enum constant comments                                        | A list of the values in the enum's `description`              |
| `@SpringBootApplication` or JAX-RS `Application` comment      | `info.description`                                            |

HTML becomes Markdown (`<b>` → `**`, `<ul>` → lists, `<pre>` → code blocks), `{@code x}` becomes `` `x` ``, and
`{@link Pet#name()}` becomes `` `Pet.name` ``. On JDK 23 and later, Markdown documentation comments (`///`) are used
as written. A method without a comment still gets a summary derived from its name.

The status of an error response comes from the first match among:

1. an `@ExceptionHandler` in the controller, then in a `@ControllerAdvice`, with its `@ResponseStatus` (a handler
   returning `ProblemDetail` documents an `application/problem+json` body, as in RFC 9457);
2. `@ResponseStatus` on the exception class or a superclass;
3. the standard JAX-RS exceptions: `NotFoundException` is 404, `BadRequestException` is 400, and so on.

## The compiler reviews your API

Mistakes that would only surface when someone calls the endpoint are reported while you compile, on the right line:

```
src/com/example/PetController.java:11: warning: @PathVariable("petid") doesn't match a variable in "/pets/{petId}"; did you mean "petId"? [openapi:path-variable-missing]
    public Pet get(@PathVariable("petid") long id) {
                                               ^
src/com/example/PetController.java:17: warning: GET /pets/search reads a request body, but clients, proxies and caches may drop the body of a GET request. Use POST, or bind the values with @RequestParam. [openapi:get-with-body]
    public java.util.List<Pet> search(@RequestBody String query) {
                                                          ^
```

| Rule                             | Default | Reports                                                                          |
|----------------------------------|---------|----------------------------------------------------------------------------------|
| `path-variable-unbound`          | warn    | A `{variable}` in a path that no parameter binds                                 |
| `path-variable-missing`          | warn    | A path parameter whose name isn't in the path, usually a typo                    |
| `duplicate-endpoint`             | warn    | Two methods mapped to the same HTTP method and path                              |
| `duplicate-operation-id`         | warn    | Two operations given the same `operationId`                                      |
| `schema-name-collision`          | warn    | Two model classes with the same simple name                                      |
| `request-mapping-without-method` | warn    | `@RequestMapping` without `method`, which answers every HTTP method              |
| `get-with-body`                  | warn    | A GET that reads a request body                                                  |
| `unresolved-placeholder`         | warn    | A `${property}` in a path with no default and no value                           |
| `missing-docs`                   | off     | An endpoint without Javadoc                                                      |
| `untyped-response`               | off     | A response body the compiler can't see, such as `ResponseEntity<?>` or `Response` |

Silence a rule where you mean it with `@SuppressWarnings("openapi:get-with-body")` on the method or class, or every
rule with `@SuppressWarnings("openapi")`. To change levels for the whole build:

```groovy
tasks.withType(JavaCompile).configureEach {
    options.compilerArgs += [
        '-Aopenapi.lint.error=duplicate-endpoint,path-variable-missing', // fail the build
        '-Aopenapi.lint.warn=missing-docs',                              // turn on an optional rule
        '-Aopenapi.lint.off=get-with-body',                              // turn one off
    ]
}
```

`-Aopenapi.lint=all` turns every rule on, `-Aopenapi.lint=none` turns them all off, and `-Aopenapi.strict` turns
every rule's warnings into errors. Options are checked too: `-Aopenapi.titel` gets you "did you mean -Aopenapi.title?" rather than
silence.

## Serving the document

Spring Boot serves files under `META-INF/resources` on the classpath, so writing the document there publishes it at
`/openapi.json` and `/openapi.yaml`:

```groovy
tasks.withType(JavaCompile).configureEach {
    options.compilerArgs += ['-Aopenapi.output.dir=META-INF/resources']
}
```

Add `server.mime-mappings.yaml=application/yaml` to `application.properties` so browsers show the YAML instead of
downloading it. Quarkus serves `META-INF/resources` too. Anywhere else, read it from the classpath:

```java
InputStream spec = getClass().getResourceAsStream("/META-INF/openapi/openapi.json");
```

## Options

Options are compiler arguments. In Gradle:

```groovy
tasks.withType(JavaCompile).configureEach {
    options.compilerArgs += [
        "-Aopenapi.version=${project.version}",
        '-Aopenapi.servers=https://api.example.com',
    ]
}
```

In Maven, inside the `maven-compiler-plugin` configuration:

```xml
<compilerArgs>
    <arg>-Aopenapi.version=${project.version}</arg>
    <arg>-Aopenapi.servers=https://api.example.com</arg>
</compilerArgs>
```

| Option                    | Default                                       | What it does                                                        |
|---------------------------|-----------------------------------------------|---------------------------------------------------------------------|
| `openapi.title`           | From the application class, else `API`        | `info.title`                                                        |
| `openapi.version`         | `v0`                                          | `info.version`; pass your project's version                         |
| `openapi.description`     | The application class's Javadoc               | `info.description`                                                  |
| `openapi.servers`         |                                               | Comma-separated server URLs                                         |
| `openapi.basePath`        |                                               | Prefix for every path, such as your `server.servlet.context-path`   |
| `openapi.specVersion`     | `3.1`                                         | `3.0` writes OpenAPI 3.0.3, for tools that don't read 3.1           |
| `openapi.output.dir`      | `META-INF/openapi`                            | Folder in the class output; empty for its root                      |
| `openapi.output.name`     | `openapi`                                     | File name, without extension                                        |
| `openapi.output.formats`  | `json,yaml`                                   | `json`, `yaml` or both                                              |
| `openapi.jackson.naming`  |                                               | Your global Jackson naming strategy, such as `SNAKE_CASE`           |
| `openapi.property.<name>` |                                               | The value of a `${name}` placeholder in a mapping                   |
| `openapi.lint`            |                                               | `all`, `none`, or rules to turn on                                  |
| `openapi.lint.off`, `openapi.lint.warn`, `openapi.lint.error` |           | Comma-separated rules to set to that level                          |
| `openapi.strict`          | `false`                                       | Turn every rule's warnings into errors                              |
| `openapi.verbose`         | `false`                                       | Print what was written                                              |

javac doesn't accept dashes in option names, so property names match the way Spring Boot binds them:
`-Aopenapi.property.api.basePath=/v2` fills in `${api.base-path}`. The title, description, version, contact, license
and servers can also come from an `@OpenAPIDefinition` annotation.

## What it understands

**Spring MVC and WebFlux.** `@RestController`, and `@Controller` with `@ResponseBody`. `@GetMapping` and friends,
including your own composed annotations and `@AliasFor`. Mappings inherited from interfaces and generic base classes,
`consumes` and `produces`, `${...}` placeholders. `@PathVariable`, `@RequestParam`, `@RequestHeader`,
`@CookieValue`, `@MatrixVariable`, `@RequestBody`, `@RequestPart` and `@ModelAttribute`, whose fields become
parameters. `MultipartFile` and `FilePart` uploads, and `Pageable` (as `page`, `size` and `sort`, with
`@PageableDefault`). `ResponseEntity`, `Optional`, `Mono`, `Flux`, `CompletableFuture`, `Callable` and streaming
media types. `@ResponseStatus`, `@ExceptionHandler`, `@ControllerAdvice` and `ProblemDetail`.

**Jakarta REST (JAX-RS)**, in both `jakarta.ws.rs` and `javax.ws.rs`. `@ApplicationPath`, `@Path` on classes,
interfaces and methods, regular expressions in templates (`{id: \d+}` becomes a `pattern`), sub-resource locators,
and custom `@HttpMethod` annotations. `@PathParam`, `@QueryParam`, `@HeaderParam`, `@CookieParam`, `@MatrixParam`,
`@FormParam`, `@BeanParam` and `@DefaultValue`. Multipart with `EntityPart`, Jersey's `@FormDataParam` and RESTEasy's
`FileUpload`. RESTEasy Reactive's `@RestPath`, `@RestQuery` and the like, `RestResponse`, `Uni` and `Multi`. The
standard exceptions, and 204 for `void`.

**Models.** Records, JavaBeans and public fields, Lombok's `@Data`, `@Value` and `@Getter`, enums, generics (a
`Page<User>` is the schema `PageUser`), collections, maps, `java.time`, `UUID`, `BigDecimal`, `byte[]` and recursive
types. Jackson's `@JsonProperty`, `@JsonIgnore`, `@JsonIgnoreProperties`, `@JsonIgnoreType`, `@JsonNaming`,
`@JsonPropertyOrder`, `@JsonFormat` and `@JsonValue`. Bean Validation (`jakarta` and `javax`, plus Hibernate
Validator's `@Length`, `@Range` and `@URL`) becomes `minLength`, `maximum`, `pattern`, `format: email` and the like.
Nullness: under JSpecify's `@NullMarked`, properties are required unless `@Nullable`; any `@Nullable` (JSpecify,
Spring, JSR-305, Jakarta) makes a value nullable.

**When Javadoc isn't enough**, the swagger-annotations (`io.swagger.v3.oas.annotations`) and MicroProfile OpenAPI
annotations are honored: `@Operation`, `@Parameter`, `@RequestBody`, `@ApiResponse`, `@Schema`, `@Tag`, `@Hidden` and
`@OpenAPIDefinition`. You don't need them, and the processor doesn't depend on them.

## How it compares

[springdoc-openapi](https://springdoc.org) builds the document from the running application; to produce a file at
build time, its Maven and Gradle plugins start your application during the build. strims-openapi reads your source
code while it compiles, for Spring and JAX-RS alike: it never starts anything, it sees your Javadoc, and it can point
at the line that's wrong. It needs nothing but `javac`, so it works the same with Gradle, Maven or anything else.

## Limitations

- It knows what the compiler knows. Routes registered at runtime (Spring's `RouterFunction`, programmatic resources)
  and runtime Jackson setup (custom serializers, modules, mix-ins) are invisible. `-Aopenapi.jackson.naming` covers a
  global naming strategy.
- Polymorphic models (`@JsonTypeInfo`, `@JsonSubTypes`) and `@JsonUnwrapped` aren't modeled yet.
- One document per compilation: in a multi-module build, each module with endpoints gets its own.
- The processor isn't registered for Gradle's incremental annotation processing yet, so Gradle recompiles the whole
  module when a file changes.
- Java sources only; compiling needs JDK 17 or later.

## Building

```bash
./gradlew build
```

This runs the tests and builds the two samples, [`samples/spring-boot`](samples/spring-boot) and
[`samples/jaxrs`](samples/jaxrs). Their documents end up in `samples/*/build/classes/java/main/META-INF/`.

[CONTRIBUTING.md](CONTRIBUTING.md) explains how the code is organized, [CHANGELOG.md](CHANGELOG.md) lists what changed
in each version, and [RELEASING.md](RELEASING.md) describes how releases are made. Please report vulnerabilities as
[SECURITY.md](SECURITY.md) explains.

## License

[Apache License 2.0](LICENSE)
