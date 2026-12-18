# Contributing

Thanks for helping. A bug report with a small piece of code that shows the problem is one of the most useful things
you can send: the [bug report form](https://github.com/STRIMS-AB/strims-openapi/issues/new?template=bug_report.yml)
asks for what's needed. For a larger change, open an issue first, so we can agree on the approach before you write
the code.

## Building

You need JDK 17 or later.

```bash
./gradlew build
```

This compiles the processor, runs its tests and builds the two samples. CI runs the same command on JDK 17, 21, 25
and 27, because the processor runs inside whatever `javac` its users have.

## Where things are

- [`processor/src/main/java/com/strims/openapi/processor`](processor/src/main/java/com/strims/openapi/processor):
  the processor. `OpenApiProcessor` is the entry point. `SpringScanner` and `JaxRsScanner` find endpoints,
  `SchemaGenerator` builds schemas, `Javadoc` turns doc comments into descriptions, `Linter` holds the warning rules
  and `Options` the `-Aopenapi.*` options.
- [`processor/src/test/java/com/strims/openapi/processor`](processor/src/test/java/com/strims/openapi/processor):
  the tests. Each compiles a few sources with the real `javac` through `TestCompiler.compile(...)`, then checks the
  generated document (`result.spec()`, a Jackson tree) and the diagnostics (`result.warnings()`,
  `result.located()`).
- [`samples/spring-boot`](samples/spring-boot) and [`samples/jaxrs`](samples/jaxrs): small applications compiled with
  the processor. `./gradlew build` checks their documents.

## Conventions

- **The same sources give the same bytes.** Sort what you add to the document, and never depend on hash order, the
  time or the machine.
- **The processor has no dependencies.** It reads framework annotations by their names (see `Annotations`), so users
  need nothing besides their own libraries. Libraries are only ever added to the tests.
- **A warning teaches.** A rule is a constant in `Linter.Rule`, with a kebab-case id and a default level, reported
  through `Linter.report(...)`. Its message says what's wrong and how to fix it. A new rule also gets a row in the
  README's rule table and a test in `LintTest`.
- **An option** is a constant in `Options`, listed in `Options.NAMES`, with a row in the README's options table.
- **A bug in the processor doesn't break the user's build.** It's reported as a warning, and as an error only under
  `-Aopenapi.strict`.

## Pull requests

Keep a pull request to one change, with tests. When users will notice the change, add a line under *Unreleased* in
[CHANGELOG.md](CHANGELOG.md). CI has to pass on every JDK.

Contributions are licensed under the [Apache License 2.0](LICENSE), like the rest of the project.
