package com.strims.openapi.processor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;

/** Assembles the OpenAPI document from the endpoints the scanners found. */
final class SpecBuilder {

    static final List<String> METHOD_ORDER = List.of("get", "put", "post", "delete", "options", "head", "patch", "trace");
    private static final List<String> SUFFIXES = List.of(
            "RestController", "Controller", "Resource", "Endpoints", "Endpoint", "Api", "API", "Rest", "Handler");
    private static final Comparator<String> RESPONSE_ORDER = (a, b) -> {
        boolean aDefault = a.equals("default");
        boolean bDefault = b.equals("default");
        if (aDefault || bDefault) {
            return aDefault == bDefault ? 0 : aDefault ? 1 : -1;
        }
        return a.compareTo(b);
    };

    private final Context ctx;
    private final List<TypeElement> types;
    private final Errors errors;
    private final Map<String, Map<String, Object>> tags = new TreeMap<>();

    SpecBuilder(Context ctx, List<TypeElement> types) {
        this.ctx = ctx;
        this.types = types;
        this.errors = new Errors(ctx, types);
    }

    Map<String, Object> build(List<ApiOperation> found) {
        List<ApiOperation> operations = deduplicate(sorted(found));
        Map<ApiOperation, String> ids = operationIds(operations);
        Map<String, Object> paths = new TreeMap<>();
        for (ApiOperation op : operations) {
            @SuppressWarnings("unchecked")
            Map<String, Object> item = (Map<String, Object>) paths.computeIfAbsent(
                    Paths.join(ctx.options.basePath, op.path), key -> new LinkedHashMap<String, Object>());
            item.put(op.httpMethod, operation(op, ids.get(op)));
        }
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("openapi", "3.1.0");
        document.put("info", info());
        List<Object> servers = servers();
        if (!servers.isEmpty()) {
            document.put("servers", servers);
        }
        if (!tags.isEmpty()) {
            document.put("tags", new ArrayList<Object>(tags.values()));
        }
        document.put("paths", paths);
        if (!ctx.schemas.components().isEmpty()) {
            document.put("components", SchemaGenerator.map("schemas", ctx.schemas.components()));
        }
        return document;
    }

    // ----------------------------------------------------------------------------------------------- ordering

    private static List<ApiOperation> sorted(List<ApiOperation> operations) {
        List<ApiOperation> sorted = new ArrayList<>(operations);
        sorted.sort(Comparator.<ApiOperation, String>comparing(op -> op.path)
                .thenComparingInt(op -> METHOD_ORDER.indexOf(op.httpMethod))
                .thenComparing(op -> op.owner.getQualifiedName().toString())
                .thenComparing(op -> op.method.getSimpleName().toString())
                .thenComparing(op -> op.conditions));
        return sorted;
    }

    private List<ApiOperation> deduplicate(List<ApiOperation> operations) {
        Map<String, ApiOperation> seen = new HashMap<>();
        List<ApiOperation> result = new ArrayList<>();
        for (ApiOperation op : operations) {
            String key = op.httpMethod + " " + Paths.shape(Paths.join(ctx.options.basePath, op.path));
            ApiOperation first = seen.putIfAbsent(key, op);
            if (first == null) {
                result.add(op);
            } else if (!(first.method.equals(op.method) && first.owner.equals(op.owner))) {
                String why = op.conditions.equals(first.conditions) ? ""
                        : " (they differ only in params/headers conditions, which OpenAPI can't express)";
                ctx.linter.report(Linter.Rule.DUPLICATE_ENDPOINT, op.method, op.label() + " is also mapped by "
                        + first.methodReference() + why + "; only " + first.methodReference() + " is documented.");
            }
        }
        return result;
    }

    /**
     * Operation ids are method names. When two endpoints share a name, both get their controller's name in front
     * ({@code userList}, {@code orderList}) so ids don't depend on which one was compiled first.
     */
    private Map<ApiOperation, String> operationIds(List<ApiOperation> operations) {
        Map<ApiOperation, String> ids = new HashMap<>();
        Set<String> taken = new HashSet<>();
        List<ApiOperation> generated = new ArrayList<>();
        for (ApiOperation op : operations) {
            Annotations.View annotation = first(op.chain, ctx.swagger::operation);
            String explicit = annotation == null ? null : annotation.string("operationId");
            if (explicit == null) {
                generated.add(op);
            } else if (taken.add(explicit)) {
                ids.put(op, explicit);
            } else {
                String unique = unique(explicit, taken);
                ctx.linter.report(Linter.Rule.DUPLICATE_OPERATION_ID, op.method, "operationId \"" + explicit
                        + "\" is already used; this operation is published as \"" + unique + "\". Operation ids must be unique.");
                ids.put(op, unique);
            }
        }
        Map<ApiOperation, String> candidates = new LinkedHashMap<>();
        for (ApiOperation op : generated) {
            candidates.put(op, op.method.getSimpleName().toString());
        }
        // Different methods with the same name: put the controller's name in front.
        Map<String, Set<String>> methodsByCandidate = new HashMap<>();
        for (Map.Entry<ApiOperation, String> entry : candidates.entrySet()) {
            methodsByCandidate.computeIfAbsent(entry.getValue(), k -> new HashSet<>()).add(javaMethod(entry.getKey()));
        }
        for (Map.Entry<ApiOperation, String> entry : candidates.entrySet()) {
            if (methodsByCandidate.get(entry.getValue()).size() > 1 || taken.contains(entry.getValue())) {
                entry.setValue(Text.lowerFirst(baseName(entry.getKey().owner)) + Text.upperFirst(entry.getValue()));
            }
        }
        // One method answering several HTTP methods: add the HTTP method.
        Map<String, Set<String>> httpMethods = new HashMap<>();
        for (ApiOperation op : generated) {
            httpMethods.computeIfAbsent(javaMethod(op), k -> new HashSet<>()).add(op.httpMethod);
        }
        for (Map.Entry<ApiOperation, String> entry : candidates.entrySet()) {
            if (httpMethods.get(javaMethod(entry.getKey())).size() > 1) {
                entry.setValue(entry.getValue() + Text.upperFirst(entry.getKey().httpMethod));
            }
        }
        for (Map.Entry<ApiOperation, String> entry : candidates.entrySet()) {
            ids.put(entry.getKey(), unique(entry.getValue(), taken));
        }
        return ids;
    }

    private static String javaMethod(ApiOperation op) {
        return op.owner.getQualifiedName() + "#" + op.method;
    }

    private static String unique(String id, Set<String> taken) {
        String candidate = id;
        for (int i = 2; taken.contains(candidate); i++) {
            candidate = id + "_" + i;
        }
        taken.add(candidate);
        return candidate;
    }

    /** A controller's name without its role suffix: {@code OrderItemController} gives {@code OrderItem}. */
    static String baseName(TypeElement type) {
        String name = type.getSimpleName().toString();
        if (name.endsWith("Impl") && name.length() > 4) {
            name = name.substring(0, name.length() - 4);
        }
        for (String suffix : SUFFIXES) {
            if (name.endsWith(suffix) && name.length() > suffix.length()) {
                return name.substring(0, name.length() - suffix.length());
            }
        }
        return name;
    }

    // ----------------------------------------------------------------------------------------------- operations

    private Map<String, Object> operation(ApiOperation op, String operationId) {
        Javadoc.Doc doc = ctx.doc(op.chain);
        Annotations.View annotation = first(op.chain, ctx.swagger::operation);
        Map<String, Object> operation = new LinkedHashMap<>();
        operation.put("tags", tags(op, annotation));
        String summary = annotation == null ? null : annotation.string("summary");
        String description = annotation == null ? null : annotation.string("description");
        if (summary == null) {
            summary = doc.summary();
            if (description == null) {
                description = doc.body();
            }
        } else if (description == null) {
            description = doc.text();
        }
        if (summary == null && description == null) {
            summary = Text.upperFirst(Text.words(op.method.getSimpleName().toString()).toLowerCase(Locale.ROOT));
            ctx.linter.report(Linter.Rule.MISSING_DOCS, op.method, op.label() + " has no Javadoc, so its summary is "
                    + "derived from the method name. Add a doc comment: its first sentence becomes the summary.");
        }
        put(operation, "summary", summary);
        put(operation, "description", description);
        operation.put("operationId", operationId);
        List<Object> parameters = parameters(op, doc);
        if (!parameters.isEmpty()) {
            operation.put("parameters", parameters);
        }
        Map<String, Object> requestBody = requestBody(op, doc);
        if (requestBody != null) {
            operation.put("requestBody", requestBody);
        }
        operation.put("responses", responses(op, doc));
        if (doc.deprecated() != null || deprecated(op.chain) || ctx.isDeprecated(op.owner)
                || (annotation != null && annotation.bool("deprecated", false))) {
            operation.put("deprecated", true);
        }
        return operation;
    }

    private List<String> tags(ApiOperation op, Annotations.View annotation) {
        List<String> names = new ArrayList<>();
        for (ExecutableElement method : op.chain) {
            for (Annotations.View tag : ctx.swagger.tags(method)) {
                addTag(names, tag);
            }
        }
        if (annotation != null) {
            for (String name : annotation.strings("tags")) {
                if (!names.contains(name)) {
                    names.add(name);
                    tags.computeIfAbsent(name, n -> SchemaGenerator.map("name", n));
                }
            }
        }
        if (names.isEmpty()) {
            List<TypeElement> owners = new ArrayList<>();
            owners.add(op.tagOwner);
            owners.addAll(ctx.typeSupport.supertypes(op.tagOwner));
            for (TypeElement owner : owners) {
                for (Annotations.View tag : ctx.swagger.tags(owner)) {
                    addTag(names, tag);
                }
                if (!names.isEmpty()) {
                    break;
                }
            }
        }
        if (names.isEmpty()) {
            String name = Text.words(baseName(op.tagOwner));
            names.add(name);
            Map<String, Object> definition = tags.computeIfAbsent(name, n -> SchemaGenerator.map("name", n));
            String description = ctx.javadoc.of(op.tagOwner).text();
            if (description != null) {
                definition.putIfAbsent("description", description);
            }
        }
        return names;
    }

    private void addTag(List<String> names, Annotations.View tag) {
        String name = tag.string("name");
        if (name == null) {
            return;
        }
        if (!names.contains(name)) {
            names.add(name);
        }
        Map<String, Object> definition = tags.computeIfAbsent(name, n -> SchemaGenerator.map("name", n));
        String description = tag.string("description");
        if (description != null) {
            definition.putIfAbsent("description", description);
        }
    }

    private List<Object> parameters(ApiOperation op, Javadoc.Doc doc) {
        List<Object> parameters = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ApiOperation.Parameter p : op.parameters) {
            if (!seen.add(p.in() + ":" + p.name())) {
                continue;
            }
            Map<String, Object> parameter = new LinkedHashMap<>();
            parameter.put("name", p.name());
            parameter.put("in", p.in());
            Annotations.View annotation = first(p.elements(), ctx.swagger::parameter);
            put(parameter, "description", Text.firstNonBlank(annotation == null ? null : annotation.string("description"),
                    paramDoc(doc, p.javaName(), p.elements()), p.description()));
            boolean required = p.in().equals("path") || p.required();
            Map<String, Object> schema;
            if (p.schema() != null) {
                schema = SchemaGenerator.copy(p.schema());
            } else {
                Annotations.View schemaAnnotation = annotation != null && annotation.isSet("schema")
                        ? annotation.annotation("schema") : first(p.elements(), ctx.swagger::schema);
                SchemaGenerator.Resolved resolved = ctx.schemas.resolve(p.type(), p.elements(), schemaAnnotation);
                schema = resolved.schema();
                required |= resolved.required();
            }
            if (p.defaultValue() != null) {
                schema.put("default", SchemaGenerator.typed(schema, p.defaultValue()));
            }
            if (p.pattern() != null && "string".equals(schema.get("type")) && !schema.containsKey("pattern")) {
                schema.put("pattern", p.pattern());
            }
            if (annotation != null && annotation.isSet("required")) {
                required = annotation.bool("required", false) || p.in().equals("path");
            }
            if (required) {
                parameter.put("required", true);
            }
            if (deprecated(p.elements()) || (annotation != null && annotation.bool("deprecated", false))) {
                parameter.put("deprecated", true);
            }
            parameter.put("schema", schema);
            String example = annotation == null ? null : annotation.string("example");
            if (example != null) {
                parameter.put("example", SchemaGenerator.typed(schema, example));
            }
            parameters.add(parameter);
        }
        declaredParameters(op, seen, parameters);
        for (String variable : Paths.parse(op.path).variables()) {
            if (seen.contains("path:" + variable)) {
                continue;
            }
            reportUnbound(op, variable);
            seen.add("path:" + variable);
            parameters.add(SchemaGenerator.map("name", variable, "in", "path", "required", true,
                    "schema", SchemaGenerator.map("type", "string")));
        }
        return parameters;
    }

    /** {@code @Parameter(name = "X-Request-Id", in = HEADER)} on the method documents a value read some other way. */
    private void declaredParameters(ApiOperation op, Set<String> seen, List<Object> parameters) {
        List<ExecutableElement> chain = new ArrayList<>(op.chain);
        for (ExecutableElement method : chain) {
            List<Annotations.View> declared = new ArrayList<>();
            Annotations.View single = ctx.swagger.parameter(method);
            if (single != null) {
                declared.add(single);
            }
            for (String container : List.of(Swagger.SWAGGER + "Parameters", Swagger.MICROPROFILE + "parameters.Parameters")) {
                Annotations.View view = ctx.annotations.get(method, container);
                if (view != null) {
                    declared.addAll(view.annotations("value"));
                }
            }
            for (Annotations.View view : declared) {
                String name = view.string("name");
                String in = view.enumName("in");
                if (name == null || in == null || in.equals("DEFAULT") || view.bool("hidden", false)) {
                    continue;
                }
                in = in.toLowerCase(Locale.ROOT);
                if (!seen.add(in + ":" + name)) {
                    continue;
                }
                Map<String, Object> parameter = SchemaGenerator.map("name", name, "in", in);
                put(parameter, "description", view.string("description"));
                if (view.bool("required", false) || in.equals("path")) {
                    parameter.put("required", true);
                }
                Annotations.View schema = view.annotation("schema");
                TypeMirror implementation = schema == null ? null : schema.type("implementation");
                parameter.put("schema", implementation != null && !ctx.typeSupport.isVoid(implementation)
                        ? ctx.schemas.schema(implementation) : SchemaGenerator.map("type", "string"));
                parameters.add(parameter);
            }
        }
    }

    private void reportUnbound(ApiOperation op, String variable) {
        if (op.explained.contains(variable)) {
            return;
        }
        String annotation = op.isSpring() ? "@PathVariable" : "@PathParam";
        VariableElement sameName = null;
        for (VariableElement parameter : op.method.getParameters()) {
            if (parameter.getSimpleName().contentEquals(variable)) {
                sameName = parameter;
            }
        }
        String message = "{" + variable + "} in " + op.label() + " isn't bound to any parameter: ";
        if (sameName != null) {
            message += "parameter " + variable + " has no " + annotation + ", so it is read from "
                    + (op.isSpring() ? "the query string" : "the request body") + ". Annotate it with " + annotation + ".";
        } else {
            message += "add a parameter annotated with " + annotation + "(\"" + variable + "\").";
        }
        ctx.linter.report(Linter.Rule.PATH_VARIABLE_UNBOUND, sameName != null ? sameName : op.method, message);
    }

    private Map<String, Object> requestBody(ApiOperation op, Javadoc.Doc doc) {
        if (op.body != null) {
            if (op.httpMethod.equals("get") || op.httpMethod.equals("head")) {
                ctx.linter.report(Linter.Rule.GET_WITH_BODY, op.body.elements().get(0), op.label() + " reads a request body, "
                        + "but clients, proxies and caches may drop the body of a " + op.httpMethod.toUpperCase(Locale.ROOT)
                        + " request. Use POST, or bind the values with " + (op.isSpring() ? "@RequestParam." : "@QueryParam."));
            }
            Annotations.View annotation = first(op.body.elements(), ctx.swagger::requestBody);
            if (annotation == null) {
                annotation = first(op.chain, ctx.swagger::requestBody);
            }
            SchemaGenerator.Resolved resolved = ctx.schemas.resolve(op.body.type(), op.body.elements(),
                    first(op.body.elements(), ctx.swagger::schema));
            Map<String, Object> body = new LinkedHashMap<>();
            put(body, "description", Text.firstNonBlank(annotation == null ? null : annotation.string("description"),
                    paramDoc(doc, op.body.javaName(), op.body.elements())));
            Map<String, Object> content = new LinkedHashMap<>();
            List<String> media = op.consumes.isEmpty() ? List.of(Scanner.defaultMedia(ctx, op.body.type())) : List.copyOf(op.consumes);
            for (String type : media) {
                content.put(type, SchemaGenerator.map("schema", forMedia(SchemaGenerator.copy(resolved.schema()), type)));
            }
            body.put("content", content);
            if (op.body.required() || resolved.required() || (annotation != null && annotation.bool("required", false))) {
                body.put("required", true);
            }
            return body;
        }
        if (op.formFields.isEmpty()) {
            return null;
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        for (ApiOperation.FormField field : op.formFields) {
            SchemaGenerator.Resolved resolved = ctx.schemas.resolve(field.type(), field.elements(),
                    first(field.elements(), ctx.swagger::schema));
            Map<String, Object> schema = resolved.schema();
            String description = paramDoc(doc, field.javaName(), field.elements());
            if (description != null && !schema.containsKey("description")) {
                schema.put("description", description);
            }
            properties.put(field.name(), schema);
            if (field.required() || resolved.required()) {
                required.add(field.name());
            }
        }
        Map<String, Object> schema = SchemaGenerator.map("type", "object", "properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        List<String> media = new ArrayList<>();
        for (String type : op.consumes) {
            if (type.startsWith("multipart/") || type.equals("application/x-www-form-urlencoded")) {
                media.add(type);
            }
        }
        if (media.isEmpty()) {
            media.add(op.multipart ? "multipart/form-data" : "application/x-www-form-urlencoded");
        }
        Map<String, Object> content = new LinkedHashMap<>();
        for (String type : media) {
            content.put(type, SchemaGenerator.map("schema", SchemaGenerator.copy(schema)));
        }
        Map<String, Object> body = SchemaGenerator.map("content", content);
        if (!required.isEmpty()) {
            body.put("required", true);
        }
        return body;
    }

    // ----------------------------------------------------------------------------------------------- responses

    private Map<String, Object> responses(ApiOperation op, Javadoc.Doc doc) {
        Map<String, Object> responses = new TreeMap<>(RESPONSE_ORDER);
        Map<String, Object> success = new LinkedHashMap<>();
        success.put("description", Text.firstNonBlank(upperFirst(doc.returns()), HttpStatus.reason(op.status)));
        Map<String, Object> content = responseContent(op);
        if (content != null) {
            success.put("content", content);
        }
        responses.put(op.status, success);
        errorResponses(op, doc, responses);
        annotatedResponses(op, responses);
        return responses;
    }

    private Map<String, Object> responseContent(ApiOperation op) {
        if (op.responseType == null) {
            if (!op.responseUnknown) {
                return null;
            }
            ctx.linter.report(Linter.Rule.UNTYPED_RESPONSE, op.method, op.label() + " returns "
                    + simpleName(op.executable.getReturnType()) + ", so its response body isn't documented. Return the "
                    + "body's type instead, or describe it with @ApiResponse(content = @Content(schema = @Schema(implementation = ...))).");
            if (op.produces.isEmpty()) {
                return null;
            }
            Map<String, Object> content = new LinkedHashMap<>();
            for (String media : op.produces) {
                content.put(media, new LinkedHashMap<String, Object>());
            }
            return content;
        }
        if (op.status.equals("204") || op.status.equals("304")) {
            return null;
        }
        Map<String, Object> item = ctx.schemas.resolve(op.responseType, List.of(), null).schema();
        List<String> media = op.produces.isEmpty() ? List.of(Scanner.defaultMedia(ctx, op.responseType)) : List.copyOf(op.produces);
        Map<String, Object> content = new LinkedHashMap<>();
        for (String type : media) {
            Map<String, Object> schema = op.responseMany && !Scanner.STREAMING_MEDIA.contains(type)
                    ? SchemaGenerator.array(SchemaGenerator.copy(item), false) : forMedia(SchemaGenerator.copy(item), type);
            content.put(type, SchemaGenerator.map("schema", schema));
        }
        return content;
    }

    private void errorResponses(ApiOperation op, Javadoc.Doc doc, Map<String, Object> responses) {
        Map<String, Errors.Result> results = new TreeMap<>();
        Map<String, Set<String>> descriptions = new HashMap<>();
        Set<String> handled = new HashSet<>();
        for (Javadoc.Throws tag : doc.throwsTags()) {
            TypeMirror type = errors.exceptionType(op, tag.type());
            if (type != null) {
                handled.add(TypeSupport.key(type));
                add(op, type, upperFirst(tag.text()), results, descriptions);
            }
        }
        for (ExecutableElement method : op.chain) {
            for (TypeMirror type : method.getThrownTypes()) {
                if (handled.add(TypeSupport.key(type))) {
                    add(op, type, null, results, descriptions);
                }
            }
        }
        for (Map.Entry<String, Errors.Result> entry : results.entrySet()) {
            String status = entry.getKey();
            if (responses.containsKey(status)) {
                continue;
            }
            Errors.Result result = entry.getValue();
            List<String> texts = new ArrayList<>(descriptions.getOrDefault(status, Set.of()));
            String description = texts.isEmpty() ? Text.firstNonBlank(result.reason(), HttpStatus.reason(status))
                    : texts.size() == 1 ? texts.get(0) : "- " + String.join("\n- ", texts);
            Map<String, Object> response = SchemaGenerator.map("description", description);
            if (result.body() != null) {
                response.put("content", SchemaGenerator.map(result.media(),
                        SchemaGenerator.map("schema", ctx.schemas.schema(result.body()))));
            }
            responses.put(status, response);
        }
    }

    private void add(ApiOperation op, TypeMirror exception, String text, Map<String, Errors.Result> results,
                     Map<String, Set<String>> descriptions) {
        Errors.Result result = errors.resolve(op.owner, exception);
        if (result == null) {
            return;
        }
        results.putIfAbsent(result.status(), result);
        if (text != null) {
            descriptions.computeIfAbsent(result.status(), k -> new LinkedHashSet<>()).add(text);
        }
    }

    /** {@code @ApiResponse} / {@code @APIResponse} annotations; the declaration nearest to the implementation wins. */
    private void annotatedResponses(ApiOperation op, Map<String, Object> responses) {
        List<ExecutableElement> chain = new ArrayList<>(op.chain);
        Collections.reverse(chain);
        for (ExecutableElement method : chain) {
            for (Annotations.View annotation : ctx.swagger.responses(method)) {
                String code = Text.firstNonBlank(annotation.string("responseCode"), "default");
                @SuppressWarnings("unchecked")
                Map<String, Object> response = (Map<String, Object>) responses.computeIfAbsent(code, k -> new LinkedHashMap<String, Object>());
                String description = annotation.string("description");
                if (description != null || !response.containsKey("description")) {
                    response.put("description", Text.firstNonBlank(description, HttpStatus.reason(code)));
                }
                List<Annotations.View> contents = annotation.annotations("content");
                if (contents.isEmpty()) {
                    continue;
                }
                Map<String, Object> content = new LinkedHashMap<>();
                for (Annotations.View item : contents) {
                    Map<String, Object> schema = contentSchema(item);
                    String media = item.string("mediaType");
                    if (media == null && schema == null) {
                        continue;
                    }
                    if (media == null) {
                        media = op.produces.isEmpty() ? "application/json" : op.produces.iterator().next();
                    }
                    content.put(media, schema == null ? new LinkedHashMap<String, Object>() : SchemaGenerator.map("schema", schema));
                }
                if (content.isEmpty()) {
                    response.remove("content");
                } else {
                    response.put("content", content);
                }
            }
        }
    }

    private Map<String, Object> contentSchema(Annotations.View content) {
        Annotations.View schema = content.annotation("schema");
        TypeMirror implementation = schema == null ? null : schema.type("implementation");
        if (implementation != null && !ctx.typeSupport.isVoid(implementation)) {
            Map<String, Object> result = ctx.schemas.schema(implementation);
            return "ARRAY".equals(schema.enumName("type")) ? SchemaGenerator.array(result, false) : result;
        }
        Annotations.View array = content.annotation("array");
        Annotations.View items = array == null ? null : array.annotation("schema");
        TypeMirror itemType = items == null ? null : items.type("implementation");
        if (itemType != null && !ctx.typeSupport.isVoid(itemType)) {
            return SchemaGenerator.array(ctx.schemas.schema(itemType), array.bool("uniqueItems", false));
        }
        return null;
    }

    // ----------------------------------------------------------------------------------------------- document

    private Map<String, Object> info() {
        Annotations.View definition = null;
        for (TypeElement type : types) {
            definition = ctx.swagger.definition(type);
            if (definition != null) {
                break;
            }
        }
        Annotations.View info = definition == null ? null : definition.annotation("info");
        TypeElement application = application();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("title", Text.firstNonBlank(ctx.options.title, info == null ? null : info.string("title"),
                application == null ? null : derivedTitle(application), "API"));
        put(result, "description", Text.firstNonBlank(ctx.options.description, info == null ? null : info.string("description"),
                application == null ? null : ctx.javadoc.of(application).text()));
        if (info != null) {
            put(result, "termsOfService", info.string("termsOfService"));
            Annotations.View contact = info.annotation("contact");
            if (contact != null) {
                Map<String, Object> map = new LinkedHashMap<>();
                put(map, "name", contact.string("name"));
                put(map, "url", contact.string("url"));
                put(map, "email", contact.string("email"));
                if (!map.isEmpty()) {
                    result.put("contact", map);
                }
            }
            Annotations.View license = info.annotation("license");
            if (license != null && license.string("name") != null) {
                Map<String, Object> map = SchemaGenerator.map("name", license.string("name"));
                put(map, "identifier", license.string("identifier"));
                if (!map.containsKey("identifier")) {
                    put(map, "url", license.string("url"));
                }
                result.put("license", map);
            }
        }
        result.put("version", Text.firstNonBlank(ctx.options.version, info == null ? null : info.string("version"), "v0"));
        return result;
    }

    private TypeElement application() {
        for (TypeElement type : types) {
            if (type.getKind() != javax.lang.model.element.ElementKind.CLASS) {
                continue;
            }
            if (ctx.annotations.merged(type, "org.springframework.boot.SpringBootConfiguration") != null
                    || ctx.typeSupport.isSubtype(type.asType(), "jakarta.ws.rs.core.Application")
                    || ctx.typeSupport.isSubtype(type.asType(), "javax.ws.rs.core.Application")) {
                return type;
            }
        }
        return null;
    }

    /** {@code PetstoreApplication} gives "Petstore API". */
    private static String derivedTitle(TypeElement application) {
        String name = application.getSimpleName().toString();
        for (String suffix : List.of("Application", "App", "Main", "Server", "Service")) {
            if (name.endsWith(suffix) && name.length() > suffix.length()) {
                name = name.substring(0, name.length() - suffix.length());
                break;
            }
        }
        return name.equals("Application") || name.equals("App") ? null : Text.words(name) + " API";
    }

    private List<Object> servers() {
        List<Object> servers = new ArrayList<>();
        for (String url : ctx.options.servers) {
            servers.add(SchemaGenerator.map("url", url));
        }
        if (!servers.isEmpty()) {
            return servers;
        }
        for (TypeElement type : types) {
            Annotations.View definition = ctx.swagger.definition(type);
            if (definition == null) {
                continue;
            }
            for (Annotations.View server : definition.annotations("servers")) {
                String url = server.string("url");
                if (url != null) {
                    Map<String, Object> map = SchemaGenerator.map("url", url);
                    put(map, "description", server.string("description"));
                    servers.add(map);
                }
            }
            break;
        }
        return servers;
    }

    // ----------------------------------------------------------------------------------------------- helpers

    private boolean deprecated(List<? extends Element> elements) {
        for (Element element : elements) {
            if (ctx.isDeprecated(element)) {
                return true;
            }
        }
        return false;
    }

    private static <E extends Element> Annotations.View first(List<E> elements, Function<Element, Annotations.View> lookup) {
        for (E element : elements) {
            Annotations.View view = lookup.apply(element);
            if (view != null) {
                return view;
            }
        }
        return null;
    }

    /**
     * The {@code @param} text of a parameter. An implementation may rename the parameters of the interface method
     * whose Javadoc is used, so every name along the override chain is tried.
     */
    private static String paramDoc(Javadoc.Doc doc, String javaName, List<? extends Element> elements) {
        String text = doc.params().get(javaName);
        for (int i = 0; text == null && i < elements.size(); i++) {
            text = doc.params().get(elements.get(i).getSimpleName().toString());
        }
        return upperFirst(text);
    }

    /** A {@code byte[]} body sent as raw bytes is binary, not the base64 string it is inside JSON. */
    private static Map<String, Object> forMedia(Map<String, Object> schema, String media) {
        if (!media.contains("json") && "string".equals(schema.get("type")) && "byte".equals(schema.get("format"))) {
            schema.put("format", "binary");
        }
        return schema;
    }

    private static void put(Map<String, Object> map, String key, String value) {
        if (value != null && !value.isBlank()) {
            map.put(key, value);
        }
    }

    private static String upperFirst(String text) {
        return text == null || text.isBlank() ? null : Text.upperFirst(text);
    }

    private static String simpleName(TypeMirror type) {
        TypeElement element = TypeSupport.element(type);
        return element == null ? type.toString() : element.getSimpleName().toString();
    }
}
