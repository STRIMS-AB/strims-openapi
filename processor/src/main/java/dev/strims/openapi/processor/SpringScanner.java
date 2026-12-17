package dev.strims.openapi.processor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeMirror;

/** Finds Spring MVC and WebFlux endpoints: {@code @RestController} classes and {@code @Controller} methods with {@code @ResponseBody}. */
final class SpringScanner extends Scanner {

    static final String WEB = "org.springframework.web.bind.annotation.";
    static final String CONTROLLER = "org.springframework.stereotype.Controller";
    static final String CONTROLLER_ADVICE = WEB + "ControllerAdvice";
    static final String REQUEST_MAPPING = WEB + "RequestMapping";
    static final String RESPONSE_BODY = WEB + "ResponseBody";
    static final String RESPONSE_STATUS = WEB + "ResponseStatus";
    static final String EXCEPTION_HANDLER = WEB + "ExceptionHandler";
    private static final String PATH_VARIABLE = WEB + "PathVariable";
    private static final String REQUEST_PARAM = WEB + "RequestParam";
    private static final String REQUEST_HEADER = WEB + "RequestHeader";
    private static final String COOKIE_VALUE = WEB + "CookieValue";
    private static final String REQUEST_BODY = WEB + "RequestBody";
    private static final String REQUEST_PART = WEB + "RequestPart";
    private static final String MODEL_ATTRIBUTE = WEB + "ModelAttribute";
    private static final String PAGEABLE_DEFAULT = "org.springframework.data.web.PageableDefault";
    /** Spring's marker for "no default value" ({@code ValueConstants.DEFAULT_NONE}). */
    private static final String DEFAULT_NONE = "\n\t\t\n\t\t\n\uE000\uE001\uE002\n\t\t\t\t\n";
    private static final Set<String> IGNORED_ANNOTATIONS = Set.of(
            WEB + "RequestAttribute", WEB + "SessionAttribute", WEB + "MatrixVariable",
            "org.springframework.beans.factory.annotation.Value",
            "org.springframework.security.core.annotation.AuthenticationPrincipal",
            "org.springframework.security.core.annotation.CurrentSecurityContext",
            "org.springframework.messaging.handler.annotation.Payload");
    /** Spring types a handler method can declare that aren't bound from the request: they are left out of the spec. */
    private static final Set<String> INFRASTRUCTURE = Set.of(
            "java.security.Principal", "java.util.Locale", "java.util.TimeZone", "java.time.ZoneId",
            "java.io.InputStream", "java.io.Reader", "java.io.OutputStream", "java.io.Writer", "java.util.Map",
            "kotlin.coroutines.Continuation");
    private static final List<String> INFRASTRUCTURE_PREFIXES = List.of(
            "jakarta.servlet.", "javax.servlet.", "org.springframework.", "reactor.", "io.micrometer.");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}:]+)(?::([^}]*))?}");
    private static final List<String> HTTP_METHODS = List.of("get", "put", "post", "delete", "options", "head", "patch", "trace");

    SpringScanner(Context ctx) {
        super(ctx);
    }

    @Override
    List<ApiOperation> scan(List<TypeElement> types) {
        List<ApiOperation> operations = new ArrayList<>();
        for (TypeElement type : types) {
            if (isController(type) && !ctx.swagger.hidden(type)) {
                scanController(type, operations);
            }
        }
        return operations;
    }

    boolean isController(TypeElement type) {
        return type.getKind() == ElementKind.CLASS && !type.getModifiers().contains(Modifier.ABSTRACT)
                && ctx.annotations.merged(type, CONTROLLER) != null;
    }

    private void scanController(TypeElement type, List<ApiOperation> operations) {
        Annotations.View typeMapping = ctx.onType(type, REQUEST_MAPPING);
        List<String> typePaths = paths(typeMapping);
        boolean typeBody = ctx.onType(type, RESPONSE_BODY) != null;
        for (ExecutableElement method : ctx.methods(type)) {
            List<ExecutableElement> chain = ctx.chain(type, method);
            Context.Found mapping = ctx.onMethod(chain, REQUEST_MAPPING);
            if (mapping == null || hidden(type, chain)) {
                continue;
            }
            ExecutableType executable = executable(type, method);
            boolean body = typeBody || ctx.onMethod(chain, RESPONSE_BODY) != null || returnsEntity(executable.getReturnType());
            if (!body) {
                continue; // returns a view name or a ModelAndView, not an API response
            }
            List<String> httpMethods = new ArrayList<>();
            for (String name : mapping.view().enumNames("method")) {
                String lower = name.toLowerCase(Locale.ROOT);
                if (HTTP_METHODS.contains(lower) && !httpMethods.contains(lower)) {
                    httpMethods.add(lower);
                }
            }
            if (httpMethods.isEmpty()) {
                String guess = hasRequestBody(chain) ? "post" : "get";
                ctx.linter.report(Linter.Rule.REQUEST_MAPPING_WITHOUT_METHOD, mapping.method(),
                        "@RequestMapping without method= answers every HTTP method; documented as "
                                + guess.toUpperCase(Locale.ROOT) + ". Use @" + Text.upperFirst(guess)
                                + "Mapping (or set method=) to say which one it handles.");
                httpMethods.add(guess);
            }
            for (String typePath : typePaths) {
                for (String methodPath : paths(mapping.view())) {
                    String raw = Paths.join(resolve(typePath, type), resolve(methodPath, mapping.method()));
                    Paths.Template template = Paths.parse(raw);
                    for (String httpMethod : httpMethods) {
                        ApiOperation op = new ApiOperation("spring", type, method, chain, executable, httpMethod, template.path());
                        mediaTypes(op, mapping.view(), typeMapping);
                        conditions(op, mapping.view(), typeMapping);
                        parameters(op, template);
                        response(op, executable.getReturnType());
                        op.status = status(type, chain);
                        operations.add(op);
                    }
                }
            }
        }
    }

    private static List<String> paths(Annotations.View mapping) {
        List<String> paths = mapping == null ? List.of() : mapping.strings("path", "value");
        return paths.isEmpty() ? List.of("") : paths;
    }

    /** Resolves {@code ${...}} placeholders from {@code -Aopenapi.property.<name>} options or their defaults. */
    private String resolve(String path, Element element) {
        if (!path.contains("${")) {
            return path;
        }
        Matcher matcher = PLACEHOLDER.matcher(path);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1).strip();
            String value = ctx.options.property(key);
            if (value == null) {
                value = matcher.group(2);
            }
            if (value == null) {
                ctx.linter.report(Linter.Rule.UNRESOLVED_PLACEHOLDER, element, "The path uses ${" + key
                        + "}, which is only known at runtime; it is left out of the documented path. Pass -A"
                        + Options.propertyOption(key) + "=<value> to the compiler to document it, or give it a default: ${"
                        + key + ":/value}.");
                value = "";
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private boolean returnsEntity(TypeMirror type) {
        TypeMirror current = type;
        for (int i = 0; i < 5 && current != null; i++) {
            if (ctx.typeSupport.isSubtype(current, "org.springframework.http.HttpEntity")) {
                return true;
            }
            String name = TypeSupport.name(current);
            current = SINGLE.contains(name) || MANY.contains(name) ? TypeSupport.arg(current, 0) : null;
        }
        return false;
    }

    private boolean hasRequestBody(List<ExecutableElement> chain) {
        for (int i = 0; i < chain.get(0).getParameters().size(); i++) {
            if (ctx.onParameter(Context.parameters(chain, i), REQUEST_BODY) != null) {
                return true;
            }
        }
        return false;
    }

    private void mediaTypes(ApiOperation op, Annotations.View mapping, Annotations.View typeMapping) {
        List<String> produces = mediaTypes(mapping.strings("produces"));
        if (produces.isEmpty() && typeMapping != null) {
            produces = mediaTypes(typeMapping.strings("produces"));
        }
        List<String> consumes = mediaTypes(mapping.strings("consumes"));
        if (consumes.isEmpty() && typeMapping != null) {
            consumes = mediaTypes(typeMapping.strings("consumes"));
        }
        op.produces.addAll(produces);
        op.consumes.addAll(consumes);
    }

    private static void conditions(ApiOperation op, Annotations.View mapping, Annotations.View typeMapping) {
        List<String> conditions = new ArrayList<>(mapping.strings("params"));
        conditions.addAll(mapping.strings("headers"));
        if (typeMapping != null) {
            conditions.addAll(typeMapping.strings("params"));
            conditions.addAll(typeMapping.strings("headers"));
        }
        conditions.sort(null);
        op.conditions = String.join("&", conditions);
    }

    private String status(TypeElement type, List<ExecutableElement> chain) {
        Context.Found found = ctx.onMethod(chain, RESPONSE_STATUS);
        Annotations.View view = found != null ? found.view() : ctx.onType(type, RESPONSE_STATUS);
        if (view != null) {
            Integer code = HttpStatus.code(view.enumName("code", "value"));
            if (code != null) {
                return String.valueOf(code);
            }
        }
        return "200";
    }

    private void parameters(ApiOperation op, Paths.Template template) {
        List<? extends TypeMirror> types = op.executable.getParameterTypes();
        boolean form = op.consumes.contains("application/x-www-form-urlencoded") || op.consumes.contains("multipart/form-data");
        for (int i = 0; i < op.method.getParameters().size(); i++) {
            List<VariableElement> elements = Context.parameters(op.chain, i);
            TypeMirror type = types.get(i);
            String javaName = Context.parameterName(elements);
            if (hiddenParameter(elements)) {
                continue;
            }
            Annotations.View view;
            if ((view = ctx.onParameter(elements, PATH_VARIABLE)) != null) {
                if (isMap(type)) {
                    continue;
                }
                String name = Text.firstNonBlank(view.string("name", "value"), javaName);
                boolean required = view.bool("required", true) && !isOptional(type);
                if (!template.variables().contains(name)) {
                    if (required) {
                        reportUnknownPathParameter(op, template, name, elements.get(0), "@PathVariable");
                    }
                    continue;
                }
                op.parameters.add(new ApiOperation.Parameter("path", name, javaName, type, elements, true, null,
                        template.pattern(name)));
            } else if ((view = ctx.onParameter(elements, REQUEST_PARAM)) != null) {
                String name = Text.firstNonBlank(view.string("name", "value"), javaName);
                String defaultValue = defaultValue(view);
                boolean required = view.bool("required", true) && defaultValue == null && !isOptional(type);
                if (isBinary(type)) {
                    op.multipart = true;
                    op.formFields.add(new ApiOperation.FormField(name, javaName, type, elements, required));
                } else if (form && isSimpleOrCollection(type)) {
                    op.formFields.add(new ApiOperation.FormField(name, javaName, type, elements, required));
                } else if (!isMap(type) || view.string("name", "value") != null) {
                    op.parameters.add(new ApiOperation.Parameter("query", name, javaName, type, elements, required,
                            defaultValue, null));
                }
            } else if ((view = ctx.onParameter(elements, REQUEST_HEADER)) != null) {
                if (isMap(type) || ctx.typeSupport.is(type, "org.springframework.http.HttpHeaders")) {
                    continue;
                }
                String name = Text.firstNonBlank(view.string("name", "value"), javaName);
                String defaultValue = defaultValue(view);
                op.parameters.add(new ApiOperation.Parameter("header", name, javaName, type, elements,
                        view.bool("required", true) && defaultValue == null && !isOptional(type), defaultValue, null));
            } else if ((view = ctx.onParameter(elements, COOKIE_VALUE)) != null) {
                String name = Text.firstNonBlank(view.string("name", "value"), javaName);
                String defaultValue = defaultValue(view);
                op.parameters.add(new ApiOperation.Parameter("cookie", name, javaName, type, elements,
                        view.bool("required", true) && defaultValue == null && !isOptional(type), defaultValue, null));
            } else if ((view = ctx.onParameter(elements, REQUEST_BODY)) != null) {
                op.body = new ApiOperation.Body(type, elements, javaName, view.bool("required", true) && !isOptional(type));
            } else if ((view = ctx.onParameter(elements, REQUEST_PART)) != null) {
                String name = Text.firstNonBlank(view.string("name", "value"), javaName);
                op.multipart = true;
                op.formFields.add(new ApiOperation.FormField(name, javaName, type, elements,
                        view.bool("required", true) && !isOptional(type)));
            } else if (ctx.onParameter(elements, MODEL_ATTRIBUTE) != null) {
                expandModel(op, type, template, form);
            } else if (!ignored(elements)) {
                unannotated(op, template, elements, type, javaName, form);
            }
        }
    }

    /** Spring's rules for a parameter without annotations: simple values are query parameters, beans are model attributes. */
    private void unannotated(ApiOperation op, Paths.Template template, List<VariableElement> elements, TypeMirror type,
                             String javaName, boolean form) {
        if (ctx.typeSupport.isSubtype(type, "org.springframework.http.HttpEntity")) {
            TypeMirror body = TypeSupport.arg(ctx.typeSupport.asSuper(type, "org.springframework.http.HttpEntity"), 0);
            if (body != null) {
                op.body = new ApiOperation.Body(body, elements, javaName, true);
            }
        } else if (ctx.typeSupport.isSubtype(type, "org.springframework.data.domain.Pageable")) {
            pageable(op, elements);
        } else if (ctx.typeSupport.isSubtype(type, "org.springframework.data.domain.Sort")) {
            op.parameters.add(sort(elements, List.of()));
        } else if (isBinary(type) && !ctx.typeSupport.isSubtypeOfAny(type, List.of("java.io.InputStream"))) {
            op.multipart = true;
            op.formFields.add(new ApiOperation.FormField(javaName, javaName, type, elements, false));
        } else if (infrastructure(type)) {
            // injected by Spring, not sent by the client
        } else if (isSimpleOrCollection(type)) {
            boolean required = type.getKind().isPrimitive();
            if (form) {
                op.formFields.add(new ApiOperation.FormField(javaName, javaName, type, elements, required));
            } else {
                op.parameters.add(new ApiOperation.Parameter("query", javaName, javaName, type, elements, required, null, null));
            }
        } else {
            expandModel(op, type, template, form);
        }
    }

    private boolean ignored(List<VariableElement> elements) {
        for (String annotation : IGNORED_ANNOTATIONS) {
            if (ctx.onParameter(elements, annotation) != null) {
                return true;
            }
        }
        return false;
    }

    private boolean infrastructure(TypeMirror type) {
        if (type.getKind() != javax.lang.model.type.TypeKind.DECLARED) {
            return false;
        }
        String name = TypeSupport.name(type);
        for (String prefix : INFRASTRUCTURE_PREFIXES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return INFRASTRUCTURE.contains(name) || ctx.typeSupport.isSubtypeOfAny(type, INFRASTRUCTURE);
    }

    private static String defaultValue(Annotations.View view) {
        String value = view.rawString("defaultValue");
        return value == null || value.equals(DEFAULT_NONE) ? null : value;
    }

    /** Spring Data binds a {@code Pageable} from {@code page}, {@code size} and {@code sort}. */
    private void pageable(ApiOperation op, List<VariableElement> elements) {
        Annotations.View defaults = ctx.onParameter(elements, PAGEABLE_DEFAULT);
        long page = 0;
        long size = 20;
        List<String> sort = new ArrayList<>();
        if (defaults != null) {
            Long pageValue = defaults.number("page");
            Long sizeValue = defaults.isSet("size") ? defaults.number("size") : defaults.number("value");
            page = pageValue == null ? 0 : pageValue;
            size = sizeValue == null ? 10 : sizeValue;
            String direction = defaults.enumName("direction");
            for (String property : defaults.strings("sort")) {
                sort.add(property + "," + (direction == null ? "ASC" : direction).toLowerCase(Locale.ROOT));
            }
        }
        op.parameters.add(new ApiOperation.Parameter("query", "page", "page", null, elements, false, null, null,
                "Zero-based index of the page to return.",
                SchemaGenerator.map("type", "integer", "format", "int32", "minimum", 0L, "default", page)));
        op.parameters.add(new ApiOperation.Parameter("query", "size", "size", null, elements, false, null, null,
                "Number of items per page.",
                SchemaGenerator.map("type", "integer", "format", "int32", "minimum", 1L, "default", size)));
        op.parameters.add(sort(elements, sort));
    }

    private static ApiOperation.Parameter sort(List<VariableElement> elements, List<String> defaults) {
        Map<String, Object> schema = SchemaGenerator.array(SchemaGenerator.map("type", "string"), false);
        if (!defaults.isEmpty()) {
            schema.put("default", new ArrayList<Object>(defaults));
        }
        return new ApiOperation.Parameter("query", "sort", "sort", null, elements, false, null, null,
                "Sort order as `property,asc` or `property,desc`; repeat the parameter to sort by several properties.",
                schema);
    }
}
