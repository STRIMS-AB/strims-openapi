package com.strims.openapi.processor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/** Compiles Java sources in memory with the processor, the way a build tool would, and exposes what it produced. */
final class TestCompiler {

    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);
    private static final Pattern TYPE = Pattern.compile(
            "^(?:public\\s+|final\\s+|abstract\\s+|sealed\\s+|non-sealed\\s+)*(?:class|interface|enum|record|@interface)\\s+(\\w+)",
            Pattern.MULTILINE);
    private static final ObjectMapper JSON = new ObjectMapper();

    record Result(boolean success, List<Diagnostic<? extends JavaFileObject>> diagnostics, Path classes) {

        String file(String relative) {
            Path path = classes.resolve(relative);
            if (!Files.exists(path)) {
                throw new AssertionError("Not generated: " + relative + "\n" + report());
            }
            try {
                return Files.readString(path);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        boolean exists(String relative) {
            return Files.exists(classes.resolve(relative));
        }

        String json() {
            return file("META-INF/openapi/openapi.json");
        }

        String yaml() {
            return file("META-INF/openapi/openapi.yaml");
        }

        JsonNode spec() {
            try {
                return JSON.readTree(json());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        List<String> warnings() {
            return messages(Diagnostic.Kind.WARNING, Diagnostic.Kind.MANDATORY_WARNING);
        }

        List<String> errors() {
            return messages(Diagnostic.Kind.ERROR);
        }

        List<String> notes() {
            return messages(Diagnostic.Kind.NOTE);
        }

        private List<String> messages(Diagnostic.Kind... kinds) {
            List<String> messages = new ArrayList<>();
            for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics) {
                for (Diagnostic.Kind kind : kinds) {
                    if (diagnostic.getKind() == kind) {
                        messages.add(diagnostic.getMessage(Locale.ROOT));
                    }
                }
            }
            return messages;
        }

        /** The diagnostic with its source position, e.g. {@code UserController.java:12: message}. */
        List<String> located() {
            List<String> messages = new ArrayList<>();
            for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics) {
                String source = diagnostic.getSource() == null ? "" : Path.of(diagnostic.getSource().getName()).getFileName().toString();
                messages.add(source + ":" + diagnostic.getLineNumber() + ": " + diagnostic.getKind() + ": "
                        + diagnostic.getMessage(Locale.ROOT));
            }
            return messages;
        }

        String report() {
            return String.join("\n", located());
        }
    }

    private TestCompiler() {
    }

    static Result compile(List<String> sources, String... options) {
        try {
            Path dir = Files.createTempDirectory("strims-openapi-test");
            Path src = Files.createDirectories(dir.resolve("src"));
            Path classes = Files.createDirectories(dir.resolve("classes"));
            Path generated = Files.createDirectories(dir.resolve("generated"));
            List<Path> files = new ArrayList<>();
            for (String source : sources) {
                Matcher pkg = PACKAGE.matcher(source);
                Matcher type = TYPE.matcher(source);
                String name;
                if (type.find()) {
                    name = type.group(1);
                } else if (source.contains("package ")) {
                    name = "package-info";
                } else {
                    throw new IllegalArgumentException("No type declared in:\n" + source);
                }
                Path folder = pkg.find() ? src.resolve(pkg.group(1).replace('.', '/')) : src;
                Path file = Files.createDirectories(folder).resolve(name + ".java");
                Files.writeString(file, source, StandardCharsets.UTF_8);
                files.add(file);
            }
            JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
            DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
            try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
                List<String> arguments = new ArrayList<>(List.of(
                        "-d", classes.toString(), "-s", generated.toString(),
                        "-classpath", System.getProperty("java.class.path"), "-Xlint:-options"));
                if (Runtime.version().feature() >= 21) {
                    arguments.add("-proc:full");
                }
                arguments.addAll(List.of(options));
                JavaCompiler.CompilationTask task = compiler.getTask(null, fileManager, diagnostics, arguments, null,
                        fileManager.getJavaFileObjectsFromPaths(files));
                task.setProcessors(List.of(new OpenApiProcessor()));
                boolean success = task.call();
                return new Result(success, diagnostics.getDiagnostics(), classes);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Result compile(String source, String... options) {
        return compile(List.of(source), options);
    }
}
