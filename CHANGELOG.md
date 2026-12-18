# Changelog

Notable changes to strims-openapi, newest first. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html). Each version's section becomes the notes of its GitHub
release.

## [Unreleased]

## [0.1.0] - 2026-12-17

The first release: an annotation processor that writes `openapi.json` and `openapi.yaml` while your code compiles,
on JDK 17 and later.

### Added

- Spring MVC and Spring WebFlux endpoints: mapping annotations, including composed ones and `@AliasFor`, mappings
  inherited from interfaces and base classes, `${...}` placeholders, parameter and body annotations, uploads,
  `Pageable`, reactive and asynchronous return types, and error responses from `@ResponseStatus`,
  `@ExceptionHandler`, `@ControllerAdvice` and `ProblemDetail`.
- Jakarta REST (JAX-RS) endpoints, in both `jakarta.ws.rs` and `javax.ws.rs`: path templates with regular
  expressions, sub-resource locators, custom `@HttpMethod` annotations, parameter annotations, multipart,
  RESTEasy Reactive, and the standard exceptions.
- Schemas from records, JavaBeans, public fields and Lombok, with generics, collections, `java.time` and recursive
  types, following Jackson's annotations. Bean Validation constraints become `minLength`, `pattern`, `format` and the
  like, and JSpecify's
  `@NullMarked` and any `@Nullable` decide what is required and what is nullable.
- Documentation from Javadoc: summaries, descriptions, parameters, responses, error codes and deprecation. Markdown
  `///` comments are read on JDK 23 and later.
- Ten warning rules for API mistakes, such as `[openapi:path-variable-missing]`, each reported on the exact line,
  silenced with `@SuppressWarnings("openapi:<rule>")` and configured with `-Aopenapi.lint.*`.
- swagger-annotations and MicroProfile OpenAPI annotations, for what Javadoc can't say.
- OpenAPI 3.1 by default, or 3.0.3 with `-Aopenapi.specVersion=3.0`. The same sources always give the same bytes.
- Options for the title, version, description, servers, base path, Jackson naming, and the output folder, name and
  formats.

[Unreleased]: https://github.com/STRIMS-AB/strims-openapi/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/STRIMS-AB/strims-openapi/releases/tag/v0.1.0
