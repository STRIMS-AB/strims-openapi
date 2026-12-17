package com.strims.openapi.processor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/**
 * Turns exceptions into documented error responses: {@code @throws UserNotFoundException if ...} in Javadoc (or a
 * {@code throws} clause) becomes a 404 when the exception has {@code @ResponseStatus(NOT_FOUND)}, when an
 * {@code @ExceptionHandler} maps it, or when it is a JAX-RS {@code NotFoundException}.
 */
final class Errors {

    static final String PROBLEM_DETAIL = "org.springframework.http.ProblemDetail";
    private static final Map<String, Integer> JAXRS = Map.of(
            "BadRequestException", 400, "NotAuthorizedException", 401, "ForbiddenException", 403,
            "NotFoundException", 404, "NotAllowedException", 405, "NotAcceptableException", 406,
            "NotSupportedException", 415, "InternalServerErrorException", 500, "ServiceUnavailableException", 503);

    /** An {@code @ExceptionHandler} method: the exception it handles, its status (if declared) and its body type. */
    record Handler(TypeMirror exception, String status, TypeMirror body, String media) {
    }

    /** How an exception is answered. {@code body} and {@code media} are null when no handler gives a body type. */
    record Result(String status, String reason, TypeMirror body, String media) {
    }

    private final Context ctx;
    private final List<Handler> global = new ArrayList<>();
    private final Map<TypeElement, List<Handler>> local = new HashMap<>();
    private final Map<String, TypeElement> bySimpleName = new HashMap<>();

    Errors(Context ctx, List<TypeElement> types) {
        this.ctx = ctx;
        for (TypeElement type : types) {
            bySimpleName.putIfAbsent(type.getSimpleName().toString(), type);
            if (ctx.annotations.merged(type, SpringScanner.CONTROLLER_ADVICE) != null) {
                global.addAll(handlers(type));
            }
        }
    }

    private List<Handler> handlers(TypeElement type) {
        List<Handler> handlers = new ArrayList<>();
        for (ExecutableElement method : ctx.methods(type)) {
            Annotations.View handler = ctx.annotations.merged(method, SpringScanner.EXCEPTION_HANDLER);
            if (handler == null) {
                continue;
            }
            List<TypeMirror> exceptions = types(handler, "value");
            if (exceptions.isEmpty()) {
                exceptions = types(handler, "exception");
            }
            if (exceptions.isEmpty()) {
                for (VariableElement parameter : method.getParameters()) {
                    if (ctx.typeSupport.isSubtype(parameter.asType(), "java.lang.Throwable")) {
                        exceptions.add(parameter.asType());
                    }
                }
            }
            Annotations.View status = ctx.annotations.merged(method, SpringScanner.RESPONSE_STATUS);
            Integer code = status == null ? null : HttpStatus.code(status.enumName("code", "value"));
            TypeMirror body = body(method.getReturnType());
            List<String> produces = Scanner.mediaTypes(handler.strings("produces"));
            String media = !produces.isEmpty() ? produces.get(0)
                    : body != null && ctx.typeSupport.isSubtype(body, PROBLEM_DETAIL) ? "application/problem+json"
                    : Scanner.defaultMedia(ctx, body);
            for (TypeMirror exception : exceptions) {
                handlers.add(new Handler(exception, code == null ? null : code.toString(), body, media));
            }
        }
        return handlers;
    }

    private static List<TypeMirror> types(Annotations.View view, String name) {
        List<TypeMirror> types = new ArrayList<>();
        AnnotationValue value = view.value(name);
        if (value != null && value.getValue() instanceof List<?> list) {
            for (Object item : list) {
                if (((AnnotationValue) item).getValue() instanceof TypeMirror type) {
                    types.add(type);
                }
            }
        } else if (value != null && value.getValue() instanceof TypeMirror type) {
            types.add(type);
        }
        return types;
    }

    /** The body type an exception handler writes, unwrapping {@code ResponseEntity} and async wrappers. */
    private TypeMirror body(TypeMirror type) {
        TypeMirror current = type;
        for (int i = 0; i < 5 && current != null; i++) {
            if (current.getKind() == TypeKind.VOID || ctx.typeSupport.isVoid(current) || TypeSupport.isUnknown(current)) {
                return null;
            }
            if (!Scanner.SINGLE.contains(TypeSupport.name(current))) {
                return current.getKind() == TypeKind.DECLARED || current.getKind() == TypeKind.ARRAY ? current : null;
            }
            current = TypeSupport.arg(current, 0);
        }
        return null;
    }

    /** How the endpoint's exception is answered, or null when no status can be known at compile time. */
    Result resolve(TypeElement controller, TypeMirror exception) {
        Handler handler = closest(local.computeIfAbsent(controller, this::handlers), exception);
        if (handler == null) {
            handler = closest(global, exception);
        }
        String status = handler == null ? null : handler.status();
        String reason = null;
        for (TypeElement type = TypeSupport.element(exception); status == null && type != null; type = superclass(type)) {
            Annotations.View responseStatus = ctx.annotations.merged(type, SpringScanner.RESPONSE_STATUS);
            Integer code = responseStatus == null ? null : HttpStatus.code(responseStatus.enumName("code", "value"));
            if (code != null) {
                status = code.toString();
                reason = responseStatus.string("reason");
                break;
            }
            String name = type.getQualifiedName().toString();
            if (name.startsWith("jakarta.ws.rs.") || name.startsWith("javax.ws.rs.")) {
                Integer jaxrs = JAXRS.get(type.getSimpleName().toString());
                if (jaxrs != null) {
                    status = jaxrs.toString();
                }
            }
        }
        if (status == null) {
            return null;
        }
        return new Result(status, reason, handler == null ? null : handler.body(), handler == null ? null : handler.media());
    }

    private Handler closest(List<Handler> handlers, TypeMirror exception) {
        Handler best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (Handler handler : handlers) {
            int distance = distance(exception, handler.exception());
            if (distance >= 0 && distance < bestDistance) {
                best = handler;
                bestDistance = distance;
            }
        }
        return best;
    }

    /** How many superclass steps lead from {@code type} to {@code target}, or -1 when it isn't a subclass. */
    private int distance(TypeMirror type, TypeMirror target) {
        TypeElement targetElement = TypeSupport.element(target);
        int distance = 0;
        for (TypeElement current = TypeSupport.element(type); current != null; current = superclass(current)) {
            if (current.equals(targetElement)) {
                return distance;
            }
            distance++;
        }
        return -1;
    }

    private static TypeElement superclass(TypeElement type) {
        TypeMirror superclass = type.getSuperclass();
        return superclass.getKind() == TypeKind.DECLARED ? TypeSupport.element(superclass) : null;
    }

    /**
     * Finds the exception a {@code @throws} tag names. Javadoc may use a simple name, so this looks at the method's
     * {@code throws} clause, the types compiled here, the controller's package and the usual framework packages.
     */
    TypeMirror exceptionType(ApiOperation op, String name) {
        String simple = name.substring(name.lastIndexOf('.') + 1);
        for (ExecutableElement method : op.chain) {
            for (TypeMirror thrown : method.getThrownTypes()) {
                TypeElement element = TypeSupport.element(thrown);
                if (element != null && (element.getQualifiedName().contentEquals(name) || element.getSimpleName().contentEquals(simple))) {
                    return thrown;
                }
            }
        }
        TypeElement found = name.contains(".") ? ctx.elements.getTypeElement(name) : null;
        if (found == null) {
            found = bySimpleName.get(simple);
        }
        if (found == null) {
            Element pkg = op.owner;
            while (pkg != null && !(pkg instanceof javax.lang.model.element.PackageElement)) {
                pkg = pkg.getEnclosingElement();
            }
            String packageName = pkg == null ? "" : ((javax.lang.model.element.PackageElement) pkg).getQualifiedName().toString();
            for (String prefix : List.of(packageName.isEmpty() ? "" : packageName + ".", "java.lang.", "jakarta.ws.rs.",
                    "javax.ws.rs.", "org.springframework.web.server.")) {
                if (!prefix.isEmpty()) {
                    found = ctx.elements.getTypeElement(prefix + simple);
                    if (found != null) {
                        break;
                    }
                }
            }
        }
        return found == null ? null : found.asType();
    }
}
