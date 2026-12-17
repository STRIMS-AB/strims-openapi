package com.strims.openapi.processor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;

/**
 * Builds JSON Schemas from Java types the way Jackson serializes them: records, fields, getters and setters
 * (including Lombok's), with Jackson, Bean Validation, JSpecify and Swagger annotations applied. Named types become
 * {@code #/components/schemas} entries; generic instances get their own entry ({@code Page<User>} is {@code PageUser}).
 */
final class SchemaGenerator {

    static final String JACKSON = "com.fasterxml.jackson.annotation.";
    private static final List<String> JSON_NAMING = List.of(
            "com.fasterxml.jackson.databind.annotation.JsonNaming", "tools.jackson.databind.annotation.JsonNaming");
    private static final List<String> VALIDATION = List.of("jakarta.validation.constraints.", "javax.validation.constraints.");
    private static final String HIBERNATE = "org.hibernate.validator.constraints.";
    private static final String NULL_MARKED = "org.jspecify.annotations.NullMarked";
    private static final String NULL_UNMARKED = "org.jspecify.annotations.NullUnmarked";

    private static final Map<String, Map<String, Object>> KNOWN = new HashMap<>();
    private static final Set<String> SINGLE_WRAPPERS = Set.of(
            "java.util.Optional", "java.util.concurrent.atomic.AtomicReference", "reactor.core.publisher.Mono",
            "java.util.concurrent.CompletableFuture", "java.util.concurrent.CompletionStage", "io.smallrye.mutiny.Uni");
    private static final Set<String> STREAMS = Set.of(
            "java.lang.Iterable", "java.util.Iterator", "java.util.Enumeration", "java.util.stream.Stream",
            "reactor.core.publisher.Flux", "io.smallrye.mutiny.Multi");

    static {
        known(map("type", "string"), "java.lang.String", "java.lang.CharSequence", "java.lang.StringBuilder",
                "java.lang.StringBuffer", "java.lang.Character", "java.time.YearMonth", "java.time.MonthDay",
                "java.time.ZoneId", "java.time.ZoneOffset", "java.util.Locale", "java.util.Currency",
                "java.util.TimeZone", "java.nio.file.Path", "java.io.File", "java.lang.Class",
                "java.util.regex.Pattern", "java.nio.charset.Charset");
        known(map("type", "boolean"), "java.lang.Boolean", "java.util.concurrent.atomic.AtomicBoolean");
        known(map("type", "integer", "format", "int32"), "java.lang.Byte", "java.lang.Short", "java.lang.Integer",
                "java.util.concurrent.atomic.AtomicInteger", "java.time.Year", "java.util.OptionalInt");
        known(map("type", "integer", "format", "int64"), "java.lang.Long", "java.util.concurrent.atomic.AtomicLong",
                "java.util.concurrent.atomic.LongAdder", "java.util.OptionalLong");
        known(map("type", "number", "format", "float"), "java.lang.Float");
        known(map("type", "number", "format", "double"), "java.lang.Double", "java.util.OptionalDouble",
                "java.util.concurrent.atomic.DoubleAdder");
        known(map("type", "number"), "java.math.BigDecimal", "java.lang.Number");
        known(map("type", "integer"), "java.math.BigInteger");
        known(map("type", "string", "format", "uuid"), "java.util.UUID");
        known(map("type", "string", "format", "uri"), "java.net.URI", "java.net.URL");
        known(map("type", "string", "format", "date"), "java.time.LocalDate", "java.sql.Date");
        known(map("type", "string", "format", "date-time"), "java.time.LocalDateTime", "java.time.OffsetDateTime",
                "java.time.ZonedDateTime", "java.time.Instant", "java.util.Date", "java.util.Calendar",
                "java.util.GregorianCalendar", "java.sql.Timestamp");
        known(map("type", "string", "format", "partial-time"), "java.time.LocalTime");
        known(map("type", "string", "format", "time"), "java.time.OffsetTime");
        known(map("type", "string", "format", "duration"), "java.time.Duration", "java.time.Period");
        known(map("type", "string", "format", "binary"), "org.springframework.web.multipart.MultipartFile",
                "jakarta.servlet.http.Part", "javax.servlet.http.Part", "org.springframework.core.io.Resource",
                "org.springframework.http.codec.multipart.FilePart", "org.springframework.http.codec.multipart.Part",
                "java.io.InputStream", "java.nio.ByteBuffer", "jakarta.ws.rs.core.EntityPart",
                "org.jboss.resteasy.reactive.multipart.FileUpload",
                "org.glassfish.jersey.media.multipart.FormDataBodyPart");
        known(map(), "java.lang.Object", "com.fasterxml.jackson.databind.JsonNode", "tools.jackson.databind.JsonNode",
                "com.fasterxml.jackson.databind.node.ValueNode", "tools.jackson.databind.node.ValueNode");
        known(map("type", "object"), "com.fasterxml.jackson.databind.node.ObjectNode",
                "tools.jackson.databind.node.ObjectNode");
        known(map("type", "array"), "com.fasterxml.jackson.databind.node.ArrayNode",
                "tools.jackson.databind.node.ArrayNode");
    }

    private final Context ctx;
    private final Map<String, Map<String, Object>> components = new TreeMap<>();
    private final Map<String, String> componentByType = new HashMap<>();
    private final Map<String, String> typeByComponent = new HashMap<>();
    private int depth;

    SchemaGenerator(Context ctx) {
        this.ctx = ctx;
    }

    private static void known(Map<String, Object> schema, String... names) {
        // well-known schemas are copied on use, so the shared instances are never modified
        for (String name : names) {
            KNOWN.put(name, schema);
        }
    }

    /** The component schemas created so far, sorted by name. */
    Map<String, Map<String, Object>> components() {
        return components;
    }

    /** The schema of a type: inline for simple types, a {@code $ref} for named ones. Always a fresh, mutable map. */
    Map<String, Object> schema(TypeMirror type) {
        if (depth > 40) {
            return new LinkedHashMap<>();
        }
        depth++;
        try {
            return schemaOf(type);
        } finally {
            depth--;
        }
    }

    private Map<String, Object> schemaOf(TypeMirror type) {
        return switch (type.getKind()) {
            case BOOLEAN -> map("type", "boolean");
            case BYTE, SHORT, INT -> map("type", "integer", "format", "int32");
            case LONG -> map("type", "integer", "format", "int64");
            case FLOAT -> map("type", "number", "format", "float");
            case DOUBLE -> map("type", "number", "format", "double");
            case CHAR -> map("type", "string");
            case ARRAY -> {
                TypeMirror component = ((ArrayType) type).getComponentType();
                yield component.getKind() == TypeKind.BYTE ? map("type", "string", "format", "byte") : array(schema(component), false);
            }
            case TYPEVAR -> TypeSupport.isUnknown(type) ? new LinkedHashMap<>() : schema(((TypeVariable) type).getUpperBound());
            case WILDCARD -> {
                TypeMirror bound = ((WildcardType) type).getExtendsBound();
                yield bound == null ? new LinkedHashMap<>() : schema(bound);
            }
            case INTERSECTION -> schema(((IntersectionType) type).getBounds().get(0));
            case DECLARED -> declared((DeclaredType) type);
            default -> new LinkedHashMap<>();
        };
    }

    private Map<String, Object> declared(DeclaredType type) {
        TypeElement element = (TypeElement) type.asElement();
        String name = element.getQualifiedName().toString();
        Map<String, Object> known = KNOWN.get(name);
        if (known != null) {
            return copy(known);
        }
        if (SINGLE_WRAPPERS.contains(name)) {
            TypeMirror arg = TypeSupport.arg(type, 0);
            return arg == null ? new LinkedHashMap<>() : schema(arg);
        }
        DeclaredType mapType = ctx.typeSupport.asSuper(type, "java.util.Map");
        if (mapType != null) {
            Map<String, Object> schema = map("type", "object");
            TypeMirror value = TypeSupport.arg(mapType, 1);
            if (value != null && !TypeSupport.isUnknown(value)) {
                schema.put("additionalProperties", schema(value));
            }
            return schema;
        }
        if (STREAMS.contains(name) || ctx.typeSupport.asSuper(type, "java.util.Collection") != null) {
            DeclaredType iterable = ctx.typeSupport.asSuper(type, "java.lang.Iterable");
            TypeMirror item = TypeSupport.arg(iterable != null ? iterable : type, 0);
            boolean unique = ctx.typeSupport.asSuper(type, "java.util.Set") != null;
            return array(item == null || TypeSupport.isUnknown(item) ? new LinkedHashMap<>() : schema(item), unique);
        }
        if (isOpaque(name)) {
            return new LinkedHashMap<>();
        }
        if (name.equals(Errors.PROBLEM_DETAIL)) {
            return reference(type, t -> problemDetail());
        }
        Annotations.View typeSchema = ctx.swagger.schema(element);
        TypeMirror implementation = typeSchema == null ? null : typeSchema.type("implementation");
        if (implementation != null && !ctx.typeSupport.isVoid(implementation) && !TypeSupport.name(implementation).equals(name)) {
            return schema(implementation);
        }
        if (element.getKind() == ElementKind.ENUM) {
            return reference(type, this::enumSchema);
        }
        return reference(type, this::objectSchema);
    }

    private static boolean isOpaque(String name) {
        return name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jakarta.")
                || name.startsWith("jdk.") || name.startsWith("sun.") || name.startsWith("com.sun.");
    }

    private Map<String, Object> reference(DeclaredType type, Function<DeclaredType, Map<String, Object>> generator) {
        String key = TypeSupport.key(type);
        String name = componentByType.get(key);
        if (name == null) {
            name = componentName(type);
            componentByType.put(key, name);
            typeByComponent.put(name, key);
            components.put(name, new LinkedHashMap<>());
            components.put(name, generator.apply(type));
        }
        return map("$ref", "#/components/schemas/" + name);
    }

    private String componentName(DeclaredType type) {
        TypeElement element = (TypeElement) type.asElement();
        String name = sanitize(baseName(type));
        String existing = typeByComponent.get(name);
        if (existing == null) {
            return name;
        }
        String qualified = sanitize(element.getQualifiedName() + name.substring(element.getSimpleName().length()));
        String unique = qualified;
        for (int i = 2; typeByComponent.containsKey(unique); i++) {
            unique = qualified + "_" + i;
        }
        ctx.linter.report(Linter.Rule.SCHEMA_NAME_COLLISION, element, "Two types would publish the schema \"" + name
                + "\": " + existing + " and " + TypeSupport.key(type) + ". This one is published as \"" + unique
                + "\"; rename it or give it a name with @Schema(name = \"...\")");
        return unique;
    }

    private String baseName(DeclaredType type) {
        TypeElement element = (TypeElement) type.asElement();
        Annotations.View schema = ctx.swagger.schema(element);
        String explicit = schema == null ? null : schema.string("name");
        StringBuilder name = new StringBuilder(explicit == null ? element.getSimpleName().toString() : explicit);
        for (TypeMirror arg : type.getTypeArguments()) {
            name.append(fragment(arg));
        }
        return name.toString();
    }

    private static String fragment(TypeMirror type) {
        return switch (type.getKind()) {
            case DECLARED -> {
                DeclaredType declared = (DeclaredType) type;
                StringBuilder name = new StringBuilder(declared.asElement().getSimpleName());
                for (TypeMirror arg : declared.getTypeArguments()) {
                    name.append(fragment(arg));
                }
                yield name.toString();
            }
            case ARRAY -> fragment(((ArrayType) type).getComponentType()) + "Array";
            case WILDCARD -> {
                TypeMirror bound = ((WildcardType) type).getExtendsBound();
                yield bound == null ? "Object" : fragment(bound);
            }
            case TYPEVAR -> "Object";
            default -> Text.upperFirst(type.getKind().name().toLowerCase(Locale.ROOT));
        };
    }

    private static String sanitize(String name) {
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /** RFC 9457 problem details, as Spring writes {@code ProblemDetail} (extra properties sit next to the standard ones). */
    private static Map<String, Object> problemDetail() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("type", map("type", "string", "format", "uri", "description", "Identifies the problem type."));
        properties.put("title", map("type", "string", "description", "Short summary of the problem type."));
        properties.put("status", map("type", "integer", "format", "int32", "description", "The HTTP status code."));
        properties.put("detail", map("type", "string", "description", "Explanation specific to this occurrence."));
        properties.put("instance", map("type", "string", "format", "uri", "description", "Identifies this occurrence."));
        return map("type", "object", "description", "Problem details (RFC 9457).", "properties", properties);
    }

    // ----------------------------------------------------------------------------------------------- enums

    private Map<String, Object> enumSchema(DeclaredType type) {
        TypeElement element = (TypeElement) type.asElement();
        Javadoc.Doc doc = ctx.javadoc.of(element);
        Annotations.View typeSchema = ctx.swagger.schema(element);
        String description = Text.firstNonBlank(typeSchema == null ? null : typeSchema.string("description"), doc.text());
        for (Element member : element.getEnclosedElements()) {
            boolean accessor = member.getKind() == ElementKind.METHOD || member.getKind() == ElementKind.FIELD;
            if (accessor && ctx.annotations.has(member, JACKSON + "JsonValue")) {
                // Jackson writes whatever this returns, so the constant names are not the values
                TypeMirror valueType = member instanceof ExecutableElement method ? method.getReturnType() : member.asType();
                Map<String, Object> schema = schema(valueType);
                if (description != null) {
                    schema.put("description", description);
                }
                return schema;
            }
        }
        List<String> values = new ArrayList<>();
        List<String> documented = new ArrayList<>();
        for (Element member : element.getEnclosedElements()) {
            if (member.getKind() != ElementKind.ENUM_CONSTANT || ctx.annotations.has(member, JACKSON + "JsonIgnore")) {
                continue;
            }
            Annotations.View property = ctx.annotations.get(member, JACKSON + "JsonProperty");
            String value = property == null ? null : property.string("value");
            value = value == null ? member.getSimpleName().toString() : value;
            values.add(value);
            Javadoc.Doc constantDoc = ctx.javadoc.of(member);
            if (constantDoc.text() != null) {
                documented.add("- `" + value + "`: " + Text.firstNonBlank(constantDoc.summary(), constantDoc.text()));
            }
        }
        if (!documented.isEmpty()) {
            description = (description == null ? "" : description + "\n\n") + String.join("\n", documented);
        }
        Map<String, Object> schema = map("type", "string");
        if (description != null) {
            schema.put("description", description);
        }
        schema.put("enum", values);
        if (ctx.isDeprecated(element)) {
            schema.put("deprecated", true);
        }
        return schema;
    }

    // ----------------------------------------------------------------------------------------------- objects

    /** A property as Jackson sees it, with every element that declares it (for annotations and Javadoc). */
    record Property(String javaName, String jsonName, TypeMirror type, List<Element> elements) {
    }

    /** A schema plus whether the property (or parameter) it describes is required. */
    record Resolved(Map<String, Object> schema, boolean required) {
    }

    private Map<String, Object> objectSchema(DeclaredType type) {
        TypeElement element = (TypeElement) type.asElement();
        Javadoc.Doc doc = ctx.javadoc.of(element);
        Annotations.View typeSchema = ctx.swagger.schema(element);
        Map<String, Object> schema = map("type", "object");
        String description = Text.firstNonBlank(typeSchema == null ? null : typeSchema.string("description"), doc.text());
        if (description != null) {
            schema.put("description", description);
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        for (Property property : properties(type)) {
            Resolved resolved = property(property, doc);
            if (resolved == null) {
                continue;
            }
            properties.put(property.jsonName(), resolved.schema());
            if (resolved.required()) {
                required.add(property.jsonName());
            }
        }
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        if (!properties.isEmpty()) {
            schema.put("properties", properties);
        }
        if (ctx.isDeprecated(element)) {
            schema.put("deprecated", true);
        }
        return schema;
    }

    private static final class Accessors {
        final String javaName;
        RecordComponentElement component;
        VariableElement field;
        ExecutableElement getter;
        ExecutableElement setter;
        boolean visible;

        Accessors(String javaName) {
            this.javaName = javaName;
        }

        List<Element> elements() {
            List<Element> elements = new ArrayList<>();
            for (Element e : new Element[] {component, field, getter, setter}) {
                if (e != null) {
                    elements.add(e);
                }
            }
            return elements;
        }
    }

    /** The properties Jackson would serialize, in declaration order (or {@code @JsonPropertyOrder}). */
    List<Property> properties(DeclaredType type) {
        TypeElement element = (TypeElement) type.asElement();
        Map<String, Accessors> found = new LinkedHashMap<>();
        if (element.getKind() == ElementKind.RECORD) {
            for (RecordComponentElement component : element.getRecordComponents()) {
                Accessors a = found.computeIfAbsent(component.getSimpleName().toString(), Accessors::new);
                a.component = component;
                a.getter = component.getAccessor();
                a.field = field(element, a.javaName);
                a.visible = true;
            }
        } else {
            for (TypeElement cls : classChain(element)) {
                boolean lombokClass = hasLombokGetters(cls);
                for (VariableElement field : ElementFilter.fieldsIn(cls.getEnclosedElements())) {
                    Set<Modifier> modifiers = field.getModifiers();
                    if (modifiers.contains(Modifier.STATIC)) {
                        continue;
                    }
                    boolean lombok = lombokClass || ctx.annotations.has(field, "lombok.Getter");
                    String name = lombok ? lombokPropertyName(field) : field.getSimpleName().toString();
                    Accessors a = found.computeIfAbsent(name, Accessors::new);
                    a.field = field;
                    if (!modifiers.contains(Modifier.TRANSIENT) && (modifiers.contains(Modifier.PUBLIC) || lombok
                            || ctx.annotations.has(field, JACKSON + "JsonProperty"))) {
                        a.visible = true;
                    }
                }
            }
            for (ExecutableElement method : ctx.methods(element)) {
                String name = method.getSimpleName().toString();
                boolean annotated = ctx.annotations.has(method, JACKSON + "JsonProperty")
                        || ctx.annotations.has(method, JACKSON + "JsonGetter");
                boolean visible = method.getModifiers().contains(Modifier.PUBLIC) || annotated;
                if (!visible || ctx.annotations.has(method, JACKSON + "JsonAnyGetter")) {
                    continue;
                }
                if (method.getParameters().isEmpty() && method.getReturnType().getKind() != TypeKind.VOID) {
                    String property = getterProperty(method);
                    if (property == null && annotated) {
                        property = name;
                    }
                    if (property != null) {
                        Accessors a = found.computeIfAbsent(property, Accessors::new);
                        a.getter = method;
                        a.visible = true;
                    }
                } else if (method.getParameters().size() == 1 && name.length() > 3 && name.startsWith("set")
                        && Character.isUpperCase(name.charAt(3))) {
                    Accessors a = found.computeIfAbsent(mangle(name.substring(3)), Accessors::new);
                    a.setter = method;
                    a.visible = true;
                }
            }
        }

        Set<String> ignoredNames = Set.copyOf(ignoredNames(element));
        String naming = naming(element);
        List<Property> result = new ArrayList<>();
        for (Accessors a : found.values()) {
            if (!a.visible) {
                continue;
            }
            List<Element> elements = a.elements();
            if (ignored(elements)) {
                continue;
            }
            String jsonName = explicitName(elements);
            if (jsonName == null) {
                jsonName = applyNaming(a.javaName, naming);
            }
            if (ignoredNames.contains(jsonName) || ignoredNames.contains(a.javaName)) {
                continue;
            }
            TypeMirror propertyType = propertyType(type, a);
            TypeElement propertyElement = TypeSupport.element(propertyType);
            if (propertyElement != null && ctx.annotations.has(propertyElement, JACKSON + "JsonIgnoreType")) {
                continue;
            }
            result.add(new Property(a.javaName, jsonName, propertyType, elements));
        }
        return order(element, result);
    }

    private List<TypeElement> classChain(TypeElement element) {
        List<TypeElement> chain = new ArrayList<>();
        for (TypeElement current = element; current != null; ) {
            if (current.getQualifiedName().contentEquals("java.lang.Object")) {
                break;
            }
            chain.add(0, current);
            TypeMirror superclass = current.getSuperclass();
            current = superclass.getKind() == TypeKind.DECLARED ? TypeSupport.element(superclass) : null;
        }
        return chain;
    }

    private static VariableElement field(TypeElement element, String name) {
        for (VariableElement field : ElementFilter.fieldsIn(element.getEnclosedElements())) {
            if (field.getSimpleName().contentEquals(name)) {
                return field;
            }
        }
        return null;
    }

    private boolean hasLombokGetters(TypeElement type) {
        return ctx.annotations.has(type, "lombok.Getter") || ctx.annotations.has(type, "lombok.Data")
                || ctx.annotations.has(type, "lombok.Value");
    }

    private static String lombokPropertyName(VariableElement field) {
        String name = field.getSimpleName().toString();
        boolean booleanIs = field.asType().getKind() == TypeKind.BOOLEAN && name.length() > 2 && name.startsWith("is")
                && Character.isUpperCase(name.charAt(2));
        return mangle(Text.upperFirst(booleanIs ? name.substring(2) : name));
    }

    private static String getterProperty(ExecutableElement method) {
        String name = method.getSimpleName().toString();
        if (name.equals("getClass")) {
            return null;
        }
        if (name.length() > 3 && name.startsWith("get") && !Character.isLowerCase(name.charAt(3))) {
            return mangle(name.substring(3));
        }
        if (name.length() > 2 && name.startsWith("is") && !Character.isLowerCase(name.charAt(2))
                && method.getReturnType().getKind() == TypeKind.BOOLEAN) {
            return mangle(name.substring(2));
        }
        return null;
    }

    /** Jackson's default naming: lower-cases the leading upper-case run ({@code URL} becomes {@code url}). */
    static String mangle(String suffix) {
        StringBuilder name = new StringBuilder();
        int i = 0;
        while (i < suffix.length() && Character.isUpperCase(suffix.charAt(i))) {
            name.append(Character.toLowerCase(suffix.charAt(i)));
            i++;
        }
        return name.append(suffix.substring(i)).toString();
    }

    private boolean ignored(List<Element> elements) {
        for (Element e : elements) {
            Annotations.View ignore = ctx.annotations.get(e, JACKSON + "JsonIgnore");
            if ((ignore != null && ignore.bool("value", true)) || ctx.annotations.has(e, JACKSON + "JsonBackReference")
                    || ctx.swagger.hidden(e)) {
                return true;
            }
        }
        return false;
    }

    private String explicitName(List<Element> elements) {
        for (Element e : elements) {
            for (String annotation : new String[] {"JsonProperty", "JsonGetter", "JsonSetter"}) {
                Annotations.View view = ctx.annotations.get(e, JACKSON + annotation);
                String name = view == null ? null : view.string("value");
                if (name != null) {
                    return name;
                }
            }
        }
        for (Element e : elements) {
            Annotations.View schema = ctx.swagger.schema(e);
            String name = schema == null ? null : schema.string("name");
            if (name != null) {
                return name;
            }
        }
        return null;
    }

    private List<String> ignoredNames(TypeElement element) {
        Annotations.View view = ctx.annotations.get(element, JACKSON + "JsonIgnoreProperties");
        return view == null ? List.of() : view.strings("value");
    }

    private String naming(TypeElement element) {
        for (TypeElement type : classChain(element)) {
            Annotations.View view = ctx.annotations.any(type, JSON_NAMING);
            TypeMirror strategy = view == null ? null : view.type("value");
            if (strategy != null) {
                String simple = TypeSupport.element(strategy) == null ? strategy.toString() : TypeSupport.element(strategy).getSimpleName().toString();
                for (Map.Entry<String, String> entry : Options.NAMING.entrySet()) {
                    if (entry.getValue().equals(simple)) {
                        return entry.getKey();
                    }
                }
            }
        }
        return ctx.options.jacksonNaming;
    }

    static String applyNaming(String name, String naming) {
        if (naming == null) {
            return name;
        }
        return switch (naming) {
            case "SNAKE_CASE" -> separated(name, '_', false);
            case "UPPER_SNAKE_CASE" -> separated(name, '_', true);
            case "KEBAB_CASE" -> separated(name, '-', false);
            case "LOWER_DOT_CASE" -> separated(name, '.', false);
            case "LOWER_CASE" -> name.toLowerCase(Locale.ROOT);
            case "UPPER_CAMEL_CASE" -> Text.upperFirst(name);
            default -> name;
        };
    }

    private static String separated(String name, char separator, boolean upper) {
        StringBuilder out = new StringBuilder();
        boolean previousUpper = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isUpperCase(c)) {
                if (!previousUpper && out.length() > 0 && out.charAt(out.length() - 1) != separator) {
                    out.append(separator);
                }
                out.append(Character.toLowerCase(c));
                previousUpper = true;
            } else {
                out.append(c);
                previousUpper = false;
            }
        }
        return upper ? out.toString().toUpperCase(Locale.ROOT) : out.toString();
    }

    private List<Property> order(TypeElement element, List<Property> properties) {
        Annotations.View order = ctx.annotations.get(element, JACKSON + "JsonPropertyOrder");
        if (order == null) {
            return properties;
        }
        List<Property> remaining = new ArrayList<>(properties);
        if (order.bool("alphabetic", false)) {
            remaining.sort((a, b) -> a.jsonName().compareTo(b.jsonName()));
        }
        List<Property> result = new ArrayList<>();
        for (String name : order.strings("value")) {
            for (Property property : List.copyOf(remaining)) {
                if (property.jsonName().equals(name) || property.javaName().equals(name)) {
                    result.add(property);
                    remaining.remove(property);
                }
            }
        }
        result.addAll(remaining);
        return result;
    }

    private TypeMirror propertyType(DeclaredType owner, Accessors a) {
        if (a.getter != null) {
            return memberType(owner, a.getter);
        }
        if (a.field != null) {
            return memberType(owner, a.field);
        }
        try {
            return ((ExecutableType) ctx.types.asMemberOf(owner, a.setter)).getParameterTypes().get(0);
        } catch (IllegalArgumentException e) {
            return a.setter.getParameters().get(0).asType();
        }
    }

    /** The type of a field or getter as seen from {@code owner}, so {@code T content} reads as {@code User content} in a {@code Page<User>}. */
    TypeMirror memberType(DeclaredType owner, Element member) {
        try {
            TypeMirror type = ctx.types.asMemberOf(owner, member);
            return type instanceof ExecutableType executable ? executable.getReturnType() : type;
        } catch (IllegalArgumentException e) {
            return member instanceof ExecutableElement method ? method.getReturnType() : member.asType();
        }
    }

    // ----------------------------------------------------------------------------------------------- properties

    private Resolved property(Property property, Javadoc.Doc ownerDoc) {
        List<Element> elements = property.elements();
        Annotations.View swaggerSchema = null;
        for (Element e : elements) {
            swaggerSchema = ctx.swagger.schema(e);
            if (swaggerSchema != null) {
                break;
            }
        }
        Resolved resolved = resolve(property.type(), elements, swaggerSchema);
        Map<String, Object> schema = resolved.schema();
        if (!schema.containsKey("description")) {
            String description = describe(property, ownerDoc);
            if (description != null) {
                schema.put("description", description);
            }
        }
        for (Element e : elements) {
            Annotations.View json = ctx.annotations.get(e, JACKSON + "JsonProperty");
            String access = json == null ? null : json.enumName("access");
            if ("READ_ONLY".equals(access)) {
                schema.put("readOnly", true);
            } else if ("WRITE_ONLY".equals(access)) {
                schema.put("writeOnly", true);
            }
            if (ctx.isDeprecated(e)) {
                schema.put("deprecated", true);
            }
        }
        boolean required = resolved.required();
        if (!required && !elements.isEmpty() && nullMarked(elements.get(0)) && !isNullable(schema)
                && !isOptional(property.type()) && !explicitlyOptional(swaggerSchema)) {
            required = true;
        }
        for (Element e : elements) {
            Annotations.View json = ctx.annotations.get(e, JACKSON + "JsonProperty");
            if (json != null && json.bool("required", false)) {
                required = true;
            }
        }
        return new Resolved(schema, required);
    }

    private String describe(Property property, Javadoc.Doc ownerDoc) {
        for (Element e : property.elements()) {
            if (e instanceof RecordComponentElement) {
                continue;
            }
            Javadoc.Doc doc = ctx.javadoc.of(e);
            if (doc.text() != null) {
                return doc.text();
            }
            if (e instanceof ExecutableElement method && method.getParameters().isEmpty() && doc.returns() != null) {
                return doc.returns();
            }
        }
        String fromParam = ownerDoc.params().get(property.javaName());
        return fromParam == null ? null : Text.upperFirst(fromParam);
    }

    /**
     * The schema of a property or parameter: its type, then validation, nullness, {@code @JsonFormat} and
     * {@code @Schema} from the elements that declare it.
     */
    Resolved resolve(TypeMirror type, List<? extends Element> elements, Annotations.View swaggerSchema) {
        TypeMirror implementation = swaggerSchema == null ? null : swaggerSchema.type("implementation");
        Map<String, Object> schema = implementation != null && !ctx.typeSupport.isVoid(implementation)
                ? schema(implementation) : schema(type);
        boolean required = false;
        boolean nullable = false;
        for (AnnotationMirror mirror : annotations(elements, type)) {
            String name = Annotations.nameOf(mirror);
            String simple = name.substring(name.lastIndexOf('.') + 1);
            Annotations.View view = new Annotations.View(mirror);
            if (VALIDATION.stream().anyMatch(name::startsWith) || name.startsWith(HIBERNATE)) {
                required |= constrain(schema, simple, view);
            } else if (simple.equals("Nullable") || simple.equals("CheckForNull")) {
                nullable = true;
            } else if (simple.equals("NonNull") || simple.equals("Nonnull")) {
                required = true;
            } else if (name.equals(JACKSON + "JsonFormat")) {
                jsonFormat(schema, view);
            }
        }
        if (swaggerSchema != null) {
            Boolean swaggerRequired = applySwagger(schema, swaggerSchema);
            if (swaggerRequired != null) {
                required = swaggerRequired;
            }
            if (swaggerSchema.bool("nullable", false)) {
                nullable = true;
            }
        }
        if (nullable) {
            makeNullable(schema);
        }
        return new Resolved(schema, required);
    }

    private List<AnnotationMirror> annotations(List<? extends Element> elements, TypeMirror type) {
        List<AnnotationMirror> mirrors = new ArrayList<>(type.getAnnotationMirrors());
        for (Element e : elements) {
            mirrors.addAll(e.getAnnotationMirrors());
            TypeMirror declared = e instanceof ExecutableElement method ? method.getReturnType() : e.asType();
            mirrors.addAll(declared.getAnnotationMirrors());
        }
        return mirrors;
    }

    /** Applies one Bean Validation (or Hibernate Validator) constraint; returns true when it makes the value required. */
    private static boolean constrain(Map<String, Object> schema, String constraint, Annotations.View view) {
        boolean reference = schema.containsKey("$ref");
        Object type = schema.get("type");
        switch (constraint) {
            case "NotNull" -> {
                return true;
            }
            case "NotBlank" -> {
                if ("string".equals(type)) {
                    schema.putIfAbsent("minLength", 1);
                }
                return true;
            }
            case "NotEmpty" -> {
                size(schema, 1L, null);
                return true;
            }
            case "Size", "Length" -> {
                if (!reference) {
                    Long min = view.number("min");
                    Long max = view.number("max");
                    size(schema, min != null && min > 0 ? min : null, max != null && max < Integer.MAX_VALUE ? max : null);
                }
            }
            case "Min" -> numeric(schema, "minimum", view.number("value"));
            case "Max" -> numeric(schema, "maximum", view.number("value"));
            case "Range" -> {
                Long min = view.number("min");
                Long max = view.number("max");
                numeric(schema, "minimum", min != null && min != 0 ? min : null);
                numeric(schema, "maximum", max != null && max != Long.MAX_VALUE ? max : null);
            }
            case "DecimalMin", "DecimalMax" -> {
                String value = view.string("value");
                if (value != null && !reference) {
                    try {
                        BigDecimal number = new BigDecimal(value);
                        boolean min = constraint.equals("DecimalMin");
                        boolean inclusive = view.bool("inclusive", true);
                        schema.put(inclusive ? (min ? "minimum" : "maximum") : (min ? "exclusiveMinimum" : "exclusiveMaximum"), number);
                    } catch (NumberFormatException ignored) {
                        // not a number we can publish
                    }
                }
            }
            case "Positive" -> numeric(schema, "exclusiveMinimum", 0L);
            case "PositiveOrZero" -> numeric(schema, "minimum", 0L);
            case "Negative" -> numeric(schema, "exclusiveMaximum", 0L);
            case "NegativeOrZero" -> numeric(schema, "maximum", 0L);
            case "Pattern" -> {
                String regexp = view.string("regexp");
                if (regexp != null && "string".equals(type)) {
                    schema.put("pattern", regexp);
                }
            }
            case "Email" -> {
                if ("string".equals(type)) {
                    schema.putIfAbsent("format", "email");
                }
            }
            case "URL" -> {
                if ("string".equals(type)) {
                    schema.putIfAbsent("format", "uri");
                }
            }
            default -> {
            }
        }
        return false;
    }

    private static void numeric(Map<String, Object> schema, String keyword, Long value) {
        Object type = schema.get("type");
        if (value != null && ("integer".equals(type) || "number".equals(type))) {
            schema.put(keyword, value);
        }
    }

    private static void size(Map<String, Object> schema, Long min, Long max) {
        Object type = schema.get("type");
        String prefix;
        if ("string".equals(type)) {
            prefix = "Length";
        } else if ("array".equals(type)) {
            prefix = "Items";
        } else if ("object".equals(type)) {
            prefix = "Properties";
        } else {
            return;
        }
        if (min != null) {
            schema.put("min" + prefix, min);
        }
        if (max != null) {
            schema.put("max" + prefix, max);
        }
    }

    private static void jsonFormat(Map<String, Object> schema, Annotations.View view) {
        String shape = view.enumName("shape");
        if ("STRING".equals(shape) && !"string".equals(schema.get("type")) && !schema.containsKey("$ref")) {
            schema.put("type", "string");
            schema.remove("format");
        } else if (("NUMBER".equals(shape) || "NUMBER_INT".equals(shape)) && "string".equals(schema.get("type"))) {
            schema.put("type", "integer");
            schema.put("format", "int64");
        } else if (view.string("pattern") != null && "string".equals(schema.get("type"))) {
            schema.remove("format");
        }
    }

    /** Applies {@code @Schema} attributes; returns the explicit required flag when it sets one. */
    private Boolean applySwagger(Map<String, Object> schema, Annotations.View view) {
        String description = view.string("description");
        if (description != null) {
            schema.put("description", description);
        }
        String title = view.string("title");
        if (title != null) {
            schema.put("title", title);
        }
        String format = view.string("format");
        if (format != null && !schema.containsKey("$ref")) {
            schema.put("format", format);
        }
        String pattern = view.string("pattern");
        if (pattern != null) {
            schema.put("pattern", pattern);
        }
        List<String> allowed = view.strings("allowableValues", "enumeration");
        if (!allowed.isEmpty()) {
            List<Object> values = new ArrayList<>();
            for (String value : allowed) {
                values.add(typed(schema, value));
            }
            schema.put("enum", values);
        }
        String defaultValue = view.string("defaultValue");
        if (defaultValue != null) {
            schema.put("default", typed(schema, defaultValue));
        }
        String example = view.string("example");
        if (example != null) {
            schema.put("examples", new ArrayList<>(List.of(typed(schema, example))));
        }
        for (String keyword : new String[] {"minimum", "maximum"}) {
            String value = view.isSet(keyword) ? view.string(keyword) : null;
            if (value != null) {
                try {
                    schema.put(keyword, new BigDecimal(value));
                } catch (NumberFormatException ignored) {
                    // keep the schema valid
                }
            }
        }
        for (String keyword : new String[] {"minLength", "maxLength"}) {
            if (view.isSet(keyword)) {
                schema.put(keyword, view.number(keyword));
            }
        }
        if (view.bool("deprecated", false)) {
            schema.put("deprecated", true);
        }
        String access = view.enumName("accessMode");
        if ("READ_ONLY".equals(access) || view.bool("readOnly", false)) {
            schema.put("readOnly", true);
        } else if ("WRITE_ONLY".equals(access) || view.bool("writeOnly", false)) {
            schema.put("writeOnly", true);
        }
        String mode = view.enumName("requiredMode");
        if ("REQUIRED".equals(mode)) {
            return true;
        }
        if ("NOT_REQUIRED".equals(mode)) {
            return false;
        }
        if (view.isSet("required")) {
            return view.bool("required", false);
        }
        return null;
    }

    private static boolean explicitlyOptional(Annotations.View view) {
        return view != null && ("NOT_REQUIRED".equals(view.enumName("requiredMode"))
                || (view.isSet("required") && !view.bool("required", false)));
    }

    /** Converts an annotation string to the schema's type, so {@code example = "42"} is published as the number 42. */
    static Object typed(Map<String, Object> schema, String value) {
        Object type = schema.get("type");
        try {
            if ("integer".equals(type)) {
                return Long.parseLong(value.strip());
            }
            if ("number".equals(type)) {
                return new BigDecimal(value.strip());
            }
        } catch (NumberFormatException e) {
            return value;
        }
        if ("boolean".equals(type) && (value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false"))) {
            return Boolean.parseBoolean(value);
        }
        return value;
    }

    /** Lets the schema also accept {@code null} (JSON Schema 2020-12 style; {@link Downgrade} rewrites it for 3.0). */
    static void makeNullable(Map<String, Object> schema) {
        Object type = schema.get("type");
        if (type instanceof String single) {
            schema.put("type", new ArrayList<>(List.of(single, "null")));
        } else if (schema.containsKey("$ref")) {
            Map<String, Object> rest = new LinkedHashMap<>(schema);
            Object ref = rest.remove("$ref");
            schema.clear();
            List<Object> anyOf = new ArrayList<>();
            anyOf.add(map("$ref", ref));
            anyOf.add(map("type", "null"));
            schema.put("anyOf", anyOf);
            schema.putAll(rest);
        }
    }

    private static boolean isNullable(Map<String, Object> schema) {
        return (schema.get("type") instanceof List<?> types && types.contains("null")) || schema.containsKey("anyOf");
    }

    private boolean isOptional(TypeMirror type) {
        return ctx.typeSupport.is(type, "java.util.Optional", "java.util.OptionalInt", "java.util.OptionalLong",
                "java.util.OptionalDouble");
    }

    /** True inside JSpecify {@code @NullMarked} code (class, package or module), where unannotated types are non-null. */
    boolean nullMarked(Element element) {
        for (Element e = element; e != null; e = e.getEnclosingElement()) {
            if (ctx.annotations.has(e, NULL_UNMARKED)) {
                return false;
            }
            if (ctx.annotations.has(e, NULL_MARKED)) {
                return true;
            }
        }
        return false;
    }

    // ----------------------------------------------------------------------------------------------- helpers

    static Map<String, Object> array(Map<String, Object> items, boolean unique) {
        Map<String, Object> schema = map("type", "array", "items", items);
        if (unique) {
            schema.put("uniqueItems", true);
        }
        return schema;
    }

    static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    static <T> T copy(T value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put((String) k, copy(v)));
            return (T) copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            list.forEach(v -> copy.add(copy(v)));
            return (T) copy;
        }
        return value;
    }
}
