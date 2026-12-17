package dev.strims.openapi.processor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeMirror;

/** One endpoint found by a scanner, before it is turned into an OpenAPI operation. */
final class ApiOperation {

    /**
     * A path, query, header or cookie parameter. {@code schema} is set for parameters that don't come from one Java
     * type (such as Spring Data's {@code page}); otherwise the schema is built from {@code type}.
     */
    record Parameter(String in, String name, String javaName, TypeMirror type, List<? extends Element> elements,
                     boolean required, String defaultValue, String pattern, String description,
                     Map<String, Object> schema) {

        Parameter(String in, String name, String javaName, TypeMirror type, List<? extends Element> elements,
                  boolean required, String defaultValue, String pattern) {
            this(in, name, javaName, type, elements, required, defaultValue, pattern, null, null);
        }
    }

    /** A field of a form or multipart request body. */
    record FormField(String name, String javaName, TypeMirror type, List<? extends Element> elements, boolean required) {
    }

    /** A request body bound to one method parameter. */
    record Body(TypeMirror type, List<? extends Element> elements, String javaName, boolean required) {
    }

    final String framework;
    final TypeElement owner;
    /** The class whose name and Javadoc give the operation's default tag (the root resource for JAX-RS sub-resources). */
    TypeElement tagOwner;
    final ExecutableElement method;
    /** {@link #method} followed by the methods it overrides, for annotations and Javadoc declared on interfaces. */
    final List<ExecutableElement> chain;
    final ExecutableType executable;
    final String httpMethod;
    final String path;
    final List<Parameter> parameters = new ArrayList<>();
    final List<FormField> formFields = new ArrayList<>();
    final Set<String> consumes = new LinkedHashSet<>();
    final Set<String> produces = new LinkedHashSet<>();
    boolean multipart;
    Body body;
    String status = "200";
    /** The response body type after unwrapping {@code ResponseEntity}, {@code Mono} and friends; null when there is none. */
    TypeMirror responseType;
    /** True for {@code Flux<T>} and other streams of {@code T}. */
    boolean responseMany;
    /** True when the response has a body whose type isn't known at compile time (e.g. a JAX-RS {@code Response}). */
    boolean responseUnknown;
    /** Extra request conditions (Spring {@code params}/{@code headers}): mappings that differ only by them aren't duplicates. */
    String conditions = "";
    /** Path variables a scanner already warned about, so they aren't reported twice. */
    final Set<String> explained = new HashSet<>();

    ApiOperation(String framework, TypeElement owner, ExecutableElement method, List<ExecutableElement> chain,
                 ExecutableType executable, String httpMethod, String path) {
        this.framework = framework;
        this.owner = owner;
        this.tagOwner = owner;
        this.method = method;
        this.chain = chain;
        this.executable = executable;
        this.httpMethod = httpMethod;
        this.path = path;
    }

    boolean isSpring() {
        return framework.equals("spring");
    }

    String label() {
        return httpMethod.toUpperCase(Locale.ROOT) + " " + path;
    }

    String methodReference() {
        return owner.getSimpleName() + "." + method.getSimpleName() + "()";
    }
}
