package dev.strims.openapi.processor;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;

/** What the Spring and JAX-RS scanners have in common: return types, simple values, media types. */
abstract class Scanner {

    /** Wrappers whose type argument is the response body. */
    static final Set<String> SINGLE = Set.of(
            "org.springframework.http.ResponseEntity", "org.springframework.http.HttpEntity",
            "org.jboss.resteasy.reactive.RestResponse", "reactor.core.publisher.Mono", "io.smallrye.mutiny.Uni",
            "java.util.concurrent.CompletableFuture", "java.util.concurrent.CompletionStage",
            "java.util.concurrent.Future", "java.util.concurrent.Callable", "java.util.Optional",
            "org.springframework.web.context.request.async.DeferredResult",
            "org.springframework.web.context.request.async.WebAsyncTask",
            "io.reactivex.rxjava3.core.Single", "io.reactivex.rxjava3.core.Maybe");
    /** Wrappers that stream many items of their type argument. */
    static final Set<String> MANY = Set.of(
            "reactor.core.publisher.Flux", "io.smallrye.mutiny.Multi", "org.reactivestreams.Publisher",
            "java.util.concurrent.Flow.Publisher", "io.reactivex.rxjava3.core.Flowable",
            "io.reactivex.rxjava3.core.Observable");
    /** Return types that write a body whose type the compiler can't see. */
    static final Set<String> UNTYPED = Set.of(
            "jakarta.ws.rs.core.Response", "javax.ws.rs.core.Response",
            "org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter",
            "org.springframework.web.servlet.mvc.method.annotation.SseEmitter",
            "org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody");
    static final Set<String> STREAMING_MEDIA = Set.of(
            "text/event-stream", "application/x-ndjson", "application/stream+json", "application/jsonl",
            "application/json-seq");

    private static final Set<String> SIMPLE = Set.of(
            "java.lang.String", "java.lang.Boolean", "java.lang.Character", "java.lang.Byte", "java.lang.Short",
            "java.lang.Integer", "java.lang.Long", "java.lang.Float", "java.lang.Double", "java.util.UUID",
            "java.net.URI", "java.net.URL", "java.util.Locale", "java.util.Currency", "java.lang.Class",
            "java.nio.charset.Charset", "java.util.regex.Pattern");
    private static final List<String> SIMPLE_SUPERTYPES = List.of(
            "java.lang.CharSequence", "java.lang.Number", "java.util.Date", "java.time.temporal.Temporal",
            "java.time.temporal.TemporalAmount", "java.time.ZoneId", "java.util.TimeZone", "java.time.MonthDay");
    static final List<String> BINARY = List.of(
            "org.springframework.web.multipart.MultipartFile", "jakarta.servlet.http.Part", "javax.servlet.http.Part",
            "org.springframework.http.codec.multipart.FilePart", "org.springframework.http.codec.multipart.Part",
            "org.springframework.core.io.Resource", "java.io.InputStream", "jakarta.ws.rs.core.EntityPart",
            "org.jboss.resteasy.reactive.multipart.FileUpload", "org.glassfish.jersey.media.multipart.FormDataBodyPart",
            "jakarta.ws.rs.core.StreamingOutput", "javax.ws.rs.core.StreamingOutput", "java.io.File", "java.nio.file.Path");

    final Context ctx;

    Scanner(Context ctx) {
        this.ctx = ctx;
    }

    abstract List<ApiOperation> scan(List<TypeElement> types);

    /** The method's signature as seen from {@code owner}, so a generic base controller's {@code T} reads as the real type. */
    ExecutableType executable(TypeElement owner, ExecutableElement method) {
        try {
            return (ExecutableType) ctx.types.asMemberOf((DeclaredType) owner.asType(), method);
        } catch (IllegalArgumentException e) {
            return (ExecutableType) method.asType();
        }
    }

    /** Sets the operation's response from the method's return type, unwrapping async and entity wrappers. */
    void response(ApiOperation op, TypeMirror returnType) {
        TypeMirror type = returnType;
        for (int i = 0; i < 10; i++) {
            if (type.getKind() == TypeKind.VOID || ctx.typeSupport.isVoid(type)) {
                op.responseType = null;
                return;
            }
            if (type.getKind() == TypeKind.WILDCARD || type.getKind() == TypeKind.TYPEVAR) {
                if (TypeSupport.isUnknown(type)) {
                    op.responseUnknown = true;
                    return;
                }
                type = type.getKind() == TypeKind.WILDCARD ? ((WildcardType) type).getExtendsBound()
                        : ((TypeVariable) type).getUpperBound();
                continue;
            }
            String name = TypeSupport.name(type);
            if (SINGLE.contains(name)) {
                TypeMirror arg = TypeSupport.arg(type, 0);
                if (arg == null) {
                    op.responseUnknown = true;
                    return;
                }
                type = arg;
                continue;
            }
            if (MANY.contains(name)) {
                op.responseMany = true;
                TypeMirror item = TypeSupport.arg(type, 0);
                if (item != null && ctx.typeSupport.is(item, "org.springframework.http.codec.ServerSentEvent")) {
                    item = TypeSupport.arg(item, 0);
                    if (op.produces.isEmpty()) {
                        op.produces.add("text/event-stream");
                    }
                }
                if (item == null || TypeSupport.isUnknown(item)) {
                    op.responseUnknown = true;
                } else {
                    op.responseType = item;
                }
                return;
            }
            if (UNTYPED.contains(name) || TypeSupport.isObject(type)) {
                op.responseUnknown = true;
                if (name.endsWith(".SseEmitter") && op.produces.isEmpty()) {
                    op.produces.add("text/event-stream");
                }
                return;
            }
            op.responseType = type;
            return;
        }
        op.responseUnknown = true;
    }

    /** True when the response streams items one by one (Server-Sent Events, NDJSON) rather than as one JSON array. */
    static boolean streams(ApiOperation op) {
        for (String media : op.produces) {
            if (STREAMING_MEDIA.contains(media)) {
                return true;
            }
        }
        return false;
    }

    /** A value that binds from a single string: a primitive, a boxed number, a {@code String}, an enum, a date, a UUID... */
    boolean isSimple(TypeMirror type) {
        TypeMirror t = unwrapOptional(type);
        if (t.getKind().isPrimitive()) {
            return true;
        }
        if (t.getKind() != TypeKind.DECLARED) {
            return false;
        }
        TypeElement element = TypeSupport.element(t);
        if (element.getKind() == ElementKind.ENUM || SIMPLE.contains(element.getQualifiedName().toString())) {
            return true;
        }
        return ctx.typeSupport.isSubtypeOfAny(t, SIMPLE_SUPERTYPES);
    }

    /** A simple value, or an array or collection of them (bound from a repeated query parameter). */
    boolean isSimpleOrCollection(TypeMirror type) {
        TypeMirror t = unwrapOptional(type);
        if (isSimple(t)) {
            return true;
        }
        TypeMirror item = itemType(t);
        return item != null && isSimple(item);
    }

    /** The item type of an array or collection, or null. */
    TypeMirror itemType(TypeMirror type) {
        if (type.getKind() == TypeKind.ARRAY) {
            return ((ArrayType) type).getComponentType();
        }
        DeclaredType collection = ctx.typeSupport.asSuper(type, "java.util.Collection");
        return collection == null ? null : TypeSupport.arg(collection, 0);
    }

    TypeMirror unwrapOptional(TypeMirror type) {
        if (ctx.typeSupport.is(type, "java.util.Optional")) {
            TypeMirror arg = TypeSupport.arg(type, 0);
            return arg == null ? type : arg;
        }
        return type;
    }

    boolean isOptional(TypeMirror type) {
        return ctx.typeSupport.is(type, "java.util.Optional", "java.util.OptionalInt", "java.util.OptionalLong",
                "java.util.OptionalDouble");
    }

    boolean isMap(TypeMirror type) {
        return ctx.typeSupport.asSuper(type, "java.util.Map") != null;
    }

    /** A file upload: {@code MultipartFile}, {@code Part}, {@code InputStream}... or an array or collection of them. */
    boolean isBinary(TypeMirror type) {
        TypeMirror t = unwrapOptional(type);
        if (t.getKind() == TypeKind.ARRAY && ((ArrayType) t).getComponentType().getKind() == TypeKind.BYTE) {
            return true;
        }
        if (ctx.typeSupport.isSubtypeOfAny(t, BINARY)) {
            return true;
        }
        TypeMirror item = itemType(t);
        return item != null && ctx.typeSupport.isSubtypeOfAny(item, BINARY);
    }

    /** The media type a body of this type is sent with when the code doesn't say. */
    String defaultMedia(TypeMirror type) {
        return defaultMedia(ctx, type);
    }

    static String defaultMedia(Context ctx, TypeMirror type) {
        if (type == null) {
            return "application/json";
        }
        if (type.getKind() == TypeKind.ARRAY && ((ArrayType) type).getComponentType().getKind() == TypeKind.BYTE) {
            return "application/octet-stream";
        }
        if (ctx.typeSupport.is(type, "java.lang.String", "java.lang.CharSequence")) {
            return "text/plain";
        }
        if (type.getKind() == TypeKind.DECLARED && ctx.typeSupport.isSubtypeOfAny(type, BINARY)) {
            return "application/octet-stream";
        }
        return "application/json";
    }

    /** Media types from {@code produces}/{@code consumes} values; splits comma lists and drops negations like {@code !text/plain}. */
    static List<String> mediaTypes(List<String> values) {
        List<String> result = new ArrayList<>();
        for (String value : values) {
            for (String part : value.split(",")) {
                String media = part.strip();
                if (!media.isEmpty() && !media.startsWith("!") && !result.contains(media)) {
                    result.add(media);
                }
            }
        }
        return result;
    }

    boolean hidden(TypeElement owner, List<ExecutableElement> chain) {
        if (ctx.swagger.hidden(owner)) {
            return true;
        }
        for (ExecutableElement method : chain) {
            if (ctx.swagger.hidden(method)) {
                return true;
            }
        }
        return false;
    }

    boolean hiddenParameter(List<? extends Element> elements) {
        for (Element element : elements) {
            if (ctx.swagger.hidden(element)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Expands a bean bound from request parameters (Spring's {@code @ModelAttribute}) into one parameter per simple
     * property. Properties named like a path variable are bound from the path, as Spring does.
     */
    void expandModel(ApiOperation op, TypeMirror type, Paths.Template template, boolean form) {
        if (!(type instanceof DeclaredType declared)) {
            return;
        }
        for (SchemaGenerator.Property property : ctx.schemas.properties(declared)) {
            if (!isSimpleOrCollection(property.type()) && !(form && isBinary(property.type()))) {
                continue;
            }
            String name = property.javaName();
            if (template.variables().contains(name)) {
                op.parameters.add(new ApiOperation.Parameter("path", name, name, property.type(), property.elements(),
                        true, null, template.pattern(name)));
            } else if (form) {
                op.formFields.add(new ApiOperation.FormField(name, name, property.type(), property.elements(), false));
                op.multipart |= isBinary(property.type());
            } else {
                op.parameters.add(new ApiOperation.Parameter("query", name, name, property.type(), property.elements(),
                        false, null, null));
            }
        }
    }

    /** Warns about a path parameter that isn't in the path template and suggests the closest variable. */
    void reportUnknownPathParameter(ApiOperation op, Paths.Template template, String name, Element element, String annotation) {
        String suggestion = Text.closest(name, template.variables());
        if (suggestion != null) {
            op.explained.add(suggestion);
        }
        String message = annotation + "(\"" + name + "\") doesn't match a variable in \"" + template.path() + "\""
                + (suggestion != null ? "; did you mean \"" + suggestion + "\"?"
                : template.variables().isEmpty() ? "; the path has no variables."
                : "; the path declares " + braces(template.variables()) + ".");
        ctx.linter.report(Linter.Rule.PATH_VARIABLE_MISSING, element, message);
    }

    static String braces(List<String> variables) {
        List<String> names = new ArrayList<>();
        for (String variable : variables) {
            names.add("{" + variable + "}");
        }
        return String.join(", ", names);
    }
}
