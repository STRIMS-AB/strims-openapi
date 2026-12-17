package dev.strims.openapi.processor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;

/**
 * Finds Jakarta REST (JAX-RS) endpoints in both the {@code jakarta.ws.rs} and {@code javax.ws.rs} namespaces,
 * including RESTEasy Reactive's {@code @RestPath}/{@code @RestQuery} style and sub-resource locators.
 */
final class JaxRsScanner extends Scanner {

    private static final List<String> NS = List.of("jakarta.ws.rs.", "javax.ws.rs.");
    private static final String REACTIVE = "org.jboss.resteasy.reactive.";
    private static final List<String> PATH = names("Path");
    private static final List<String> PRODUCES = names("Produces");
    private static final List<String> CONSUMES = names("Consumes");
    private static final List<String> PATH_PARAM = with(names("PathParam"), REACTIVE + "RestPath");
    private static final List<String> QUERY_PARAM = with(names("QueryParam"), REACTIVE + "RestQuery");
    private static final List<String> HEADER_PARAM = with(names("HeaderParam"), REACTIVE + "RestHeader");
    private static final List<String> COOKIE_PARAM = with(names("CookieParam"), REACTIVE + "RestCookie");
    private static final List<String> FORM_PARAM = with(names("FormParam"), REACTIVE + "RestForm",
            "org.glassfish.jersey.media.multipart.FormDataParam");
    private static final List<String> MATRIX_PARAM = with(names("MatrixParam"), REACTIVE + "RestMatrix");
    private static final List<String> BEAN_PARAM = names("BeanParam");
    private static final List<String> DEFAULT_VALUE = names("DefaultValue");
    private static final List<String> CONTEXT = List.of("jakarta.ws.rs.core.Context", "javax.ws.rs.core.Context",
            "jakarta.ws.rs.container.Suspended", "javax.ws.rs.container.Suspended", "jakarta.inject.Inject");
    private static final List<String> INFRASTRUCTURE_PREFIXES = List.of(
            "jakarta.ws.rs.core.", "javax.ws.rs.core.", "jakarta.ws.rs.container.", "javax.ws.rs.container.",
            "jakarta.ws.rs.sse.", "javax.ws.rs.sse.", "jakarta.servlet.", "javax.servlet.", "io.vertx.",
            "org.jboss.resteasy.reactive.server.", "java.security.Principal");
    private static final String FORM_DATA_DISPOSITION = "org.glassfish.jersey.media.multipart.FormDataContentDisposition";
    private static final Set<String> HTTP_METHODS = Set.of("get", "put", "post", "delete", "options", "head", "patch", "trace");

    JaxRsScanner(Context ctx) {
        super(ctx);
    }

    private static List<String> names(String simpleName) {
        List<String> names = new ArrayList<>();
        for (String ns : NS) {
            names.add(ns + simpleName);
        }
        return names;
    }

    private static List<String> with(List<String> names, String... more) {
        List<String> all = new ArrayList<>(names);
        all.addAll(List.of(more));
        return all;
    }

    @Override
    List<ApiOperation> scan(List<TypeElement> types) {
        String applicationPath = applicationPath(types);
        List<TypeElement> concrete = new ArrayList<>();
        List<TypeElement> abstractOnes = new ArrayList<>();
        for (TypeElement type : types) {
            boolean isClass = type.getKind() == ElementKind.CLASS && !type.getModifiers().contains(Modifier.ABSTRACT);
            if (isClass && path(type) != null) {
                concrete.add(type);
            } else if ((type.getKind() == ElementKind.INTERFACE || type.getKind() == ElementKind.CLASS)
                    && ctx.annotations.any(type, PATH) != null) {
                abstractOnes.add(type);
            }
        }
        // An API interface is documented on its own only when no class here implements it.
        for (TypeElement candidate : abstractOnes) {
            boolean implemented = false;
            for (TypeElement type : concrete) {
                if (ctx.types.isAssignable(ctx.types.erasure(type.asType()), ctx.types.erasure(candidate.asType()))) {
                    implemented = true;
                    break;
                }
            }
            if (!implemented) {
                concrete.add(candidate);
            }
        }
        List<ApiOperation> operations = new ArrayList<>();
        for (TypeElement type : concrete) {
            if (!ctx.swagger.hidden(type)) {
                Annotations.View path = path(type);
                String base = Paths.join(applicationPath, path == null ? "" : path.string("value"));
                scanResource(type, type, base, List.of(), operations, 0);
            }
        }
        return operations;
    }

    private Annotations.View path(TypeElement type) {
        for (String name : PATH) {
            Annotations.View view = ctx.onType(type, name);
            if (view != null) {
                return view;
            }
        }
        return null;
    }

    private String applicationPath(List<TypeElement> types) {
        for (TypeElement type : types) {
            Annotations.View view = ctx.annotations.any(type, names("ApplicationPath"));
            if (view != null) {
                return view.string("value");
            }
        }
        return "";
    }

    /**
     * Documents a resource class's methods under {@code basePath}. Sub-resource locators are followed a few levels deep;
     * {@code inherited} carries the parameters their path declared.
     */
    private void scanResource(TypeElement type, TypeElement root, String basePath, List<ApiOperation.Parameter> inherited,
                              List<ApiOperation> operations, int depth) {
        for (ExecutableElement method : ctx.methods(type)) {
            List<ExecutableElement> chain = ctx.chain(type, method);
            ExecutableElement annotated = annotatedMethod(chain);
            if (annotated == null || hidden(type, chain)) {
                continue;
            }
            Annotations.View methodPath = ctx.annotations.any(annotated, PATH);
            String httpMethod = httpMethod(annotated);
            String raw = Paths.join(basePath, methodPath == null ? "" : methodPath.string("value"));
            Paths.Template template = Paths.parse(raw);
            ExecutableType executable = executable(type, method);
            if (httpMethod == null) {
                if (methodPath != null && depth < 3) {
                    subResource(type, root, method, chain, annotated, executable, template, inherited, operations, depth);
                }
                continue;
            }
            if (!HTTP_METHODS.contains(httpMethod)) {
                continue; // WebDAV and other methods OpenAPI 3.1 can't describe
            }
            ApiOperation op = new ApiOperation("jaxrs", type, method, chain, executable, httpMethod, template.path());
            op.tagOwner = root;
            op.produces.addAll(mediaTypes(annotated, type, PRODUCES));
            op.consumes.addAll(mediaTypes(annotated, type, CONSUMES));
            op.parameters.addAll(inherited);
            fieldParameters(op, type, template);
            parameters(op, chain, annotated, template);
            response(op, executable.getReturnType());
            op.status = status(op, annotated);
            operations.add(op);
        }
    }

    private void subResource(TypeElement type, TypeElement root, ExecutableElement method, List<ExecutableElement> chain,
                             ExecutableElement annotated, ExecutableType executable, Paths.Template template,
                             List<ApiOperation.Parameter> inherited, List<ApiOperation> operations, int depth) {
        TypeMirror returned = executable.getReturnType();
        if (ctx.typeSupport.is(returned, "java.lang.Class")) {
            returned = TypeSupport.arg(returned, 0);
        }
        TypeElement subType = returned == null ? null : TypeSupport.element(returned);
        if (subType == null) {
            return;
        }
        // Collect the locator's own parameters (typically path parameters) for every sub-resource operation.
        ApiOperation locator = new ApiOperation("jaxrs", type, method, chain, executable, "get", template.path());
        locator.parameters.addAll(inherited);
        parameters(locator, chain, annotated, template);
        Javadoc.Doc doc = ctx.doc(chain);
        List<ApiOperation.Parameter> parameters = new ArrayList<>();
        for (ApiOperation.Parameter p : locator.parameters) {
            String fromDoc = doc.params().get(p.javaName());
            String description = p.description() != null ? p.description() : fromDoc == null ? null : Text.upperFirst(fromDoc);
            parameters.add(new ApiOperation.Parameter(p.in(), p.name(), p.javaName(), p.type(), p.elements(), p.required(),
                    p.defaultValue(), p.pattern(), description, p.schema()));
        }
        scanResource(subType, root, template.path(), parameters, operations, depth + 1);
    }

    /** Per the JAX-RS rules, annotations count from the first method in the chain that has any JAX-RS annotation. */
    private ExecutableElement annotatedMethod(List<ExecutableElement> chain) {
        for (ExecutableElement method : chain) {
            if (httpMethod(method) != null || ctx.annotations.any(method, PATH) != null) {
                return method;
            }
        }
        return null;
    }

    /** The HTTP method of a resource method: its annotation meta-annotated with {@code @HttpMethod}, like {@code @GET}. */
    private String httpMethod(ExecutableElement method) {
        for (AnnotationMirror mirror : method.getAnnotationMirrors()) {
            Element annotationType = mirror.getAnnotationType().asElement();
            Annotations.View designator = ctx.annotations.any(annotationType, names("HttpMethod"));
            if (designator != null && designator.string("value") != null) {
                return designator.string("value").toLowerCase(Locale.ROOT);
            }
        }
        return null;
    }

    private List<String> mediaTypes(ExecutableElement method, TypeElement type, List<String> annotation) {
        Annotations.View view = ctx.annotations.any(method, annotation);
        if (view == null) {
            for (String name : annotation) {
                view = ctx.onType(type, name);
                if (view != null) {
                    break;
                }
            }
        }
        return view == null ? List.of() : mediaTypes(view.strings("value"));
    }

    private String status(ApiOperation op, ExecutableElement method) {
        Annotations.View status = ctx.annotations.get(method, REACTIVE + "ResponseStatus");
        Long code = status == null ? null : status.number("value");
        if (code != null) {
            return String.valueOf(code);
        }
        return op.responseType == null && !op.responseUnknown ? "204" : "200";
    }

    private void parameters(ApiOperation op, List<ExecutableElement> chain, ExecutableElement annotated, Paths.Template template) {
        List<? extends TypeMirror> types = op.executable.getParameterTypes();
        int index = chain.indexOf(annotated);
        List<ExecutableElement> annotatedChain = chain.subList(Math.max(index, 0), chain.size());
        for (int i = 0; i < op.method.getParameters().size(); i++) {
            List<VariableElement> elements = Context.parameters(annotatedChain, i);
            String javaName = Context.parameterName(Context.parameters(chain, i));
            parameter(op, elements, types.get(i), javaName, template, true);
        }
    }

    /**
     * Binds one parameter, bean field or setter. Returns without effect for injected values ({@code @Context}).
     * With {@code entity}, an unannotated element is the request body (as for method parameters).
     */
    private void parameter(ApiOperation op, List<? extends Element> elements, TypeMirror type, String javaName,
                           Paths.Template template, boolean entity) {
        if (hiddenParameter(elements) || ctx.onParameter(elements, CONTEXT) != null) {
            return;
        }
        Annotations.View defaults = ctx.onParameter(elements, DEFAULT_VALUE);
        String defaultValue = defaults == null ? null : defaults.rawString("value");
        Annotations.View view;
        if ((view = ctx.onParameter(elements, PATH_PARAM)) != null) {
            String name = Text.firstNonBlank(view.string("value"), javaName);
            if (!template.variables().contains(name)) {
                reportUnknownPathParameter(op, template, name, elements.get(0), "@" + view.simpleName());
                return;
            }
            op.parameters.add(new ApiOperation.Parameter("path", name, javaName, type, elements, true, null, template.pattern(name)));
        } else if ((view = ctx.onParameter(elements, QUERY_PARAM)) != null) {
            op.parameters.add(new ApiOperation.Parameter("query", Text.firstNonBlank(view.string("value"), javaName),
                    javaName, type, elements, false, defaultValue, null));
        } else if ((view = ctx.onParameter(elements, HEADER_PARAM)) != null) {
            op.parameters.add(new ApiOperation.Parameter("header", Text.firstNonBlank(view.string("value"), javaName),
                    javaName, type, elements, false, defaultValue, null));
        } else if ((view = ctx.onParameter(elements, COOKIE_PARAM)) != null) {
            op.parameters.add(new ApiOperation.Parameter("cookie", Text.firstNonBlank(view.string("value"), javaName),
                    javaName, type, elements, false, defaultValue, null));
        } else if ((view = ctx.onParameter(elements, FORM_PARAM)) != null) {
            if (ctx.typeSupport.is(type, FORM_DATA_DISPOSITION)) {
                return; // Jersey's FormDataContentDisposition describes another part
            }
            String name = Text.firstNonBlank(view.string("value"), javaName);
            for (ApiOperation.FormField field : op.formFields) {
                if (field.name().equals(name)) {
                    return;
                }
            }
            op.multipart |= isBinary(type) || view.name().endsWith("FormDataParam");
            op.formFields.add(new ApiOperation.FormField(name, javaName, type, elements, false));
        } else if (ctx.onParameter(elements, MATRIX_PARAM) != null) {
            return;
        } else if (ctx.onParameter(elements, BEAN_PARAM) != null) {
            beanParameters(op, type, template);
        } else if (entity && !infrastructure(type)) {
            if (isSimple(type) && template.variables().contains(javaName)) {
                // RESTEasy Reactive binds an unannotated parameter named like a path variable from the path
                op.parameters.add(new ApiOperation.Parameter("path", javaName, javaName, type, elements, true, null,
                        template.pattern(javaName)));
            } else if (op.body == null) {
                op.body = new ApiOperation.Body(type, elements, javaName, false);
            }
        }
    }

    /** Fields and setters of a {@code @BeanParam} class (or of the resource itself) annotated with parameter annotations. */
    private void beanParameters(ApiOperation op, TypeMirror type, Paths.Template template) {
        if (!(type instanceof DeclaredType declared) || !(declared.asElement() instanceof TypeElement bean)) {
            return;
        }
        for (TypeElement cls = bean; cls != null && !cls.getQualifiedName().contentEquals("java.lang.Object"); ) {
            for (Element member : cls.getEnclosedElements()) {
                if (member.getModifiers().contains(Modifier.STATIC)) {
                    continue;
                }
                if (member instanceof VariableElement field && member.getKind() == ElementKind.FIELD) {
                    parameter(op, List.of(field), ctx.schemas.memberType(declared, field), field.getSimpleName().toString(), template, false);
                } else if (member instanceof ExecutableElement setter && member.getKind() == ElementKind.METHOD
                        && setter.getParameters().size() == 1) {
                    TypeMirror parameterType;
                    try {
                        parameterType = ((ExecutableType) ctx.types.asMemberOf(declared, setter)).getParameterTypes().get(0);
                    } catch (IllegalArgumentException e) {
                        parameterType = setter.getParameters().get(0).asType();
                    }
                    String name = setter.getSimpleName().toString();
                    String javaName = name.startsWith("set") && name.length() > 3 ? SchemaGenerator.mangle(name.substring(3)) : name;
                    parameter(op, List.of(setter), parameterType, javaName, template, false);
                }
            }
            TypeMirror superclass = cls.getSuperclass();
            cls = superclass.getKind() == TypeKind.DECLARED ? TypeSupport.element(superclass) : null;
        }
    }

    /** Request-scoped resources can take parameters in fields: {@code @PathParam("id") long id;}. */
    private void fieldParameters(ApiOperation op, TypeElement resource, Paths.Template template) {
        boolean any = false;
        for (VariableElement field : ElementFilter.fieldsIn(resource.getEnclosedElements())) {
            for (List<String> annotation : List.of(PATH_PARAM, QUERY_PARAM, HEADER_PARAM, COOKIE_PARAM, BEAN_PARAM)) {
                if (ctx.annotations.any(field, annotation) != null) {
                    any = true;
                }
            }
        }
        if (any) {
            beanParameters(op, resource.asType(), template);
        }
    }

    private boolean infrastructure(TypeMirror type) {
        if (type.getKind() != TypeKind.DECLARED) {
            return false;
        }
        String name = TypeSupport.name(type);
        for (String prefix : INFRASTRUCTURE_PREFIXES) {
            if (name.startsWith(prefix) && !name.endsWith(".EntityPart")) {
                return true;
            }
        }
        return ctx.typeSupport.isSubtype(type, "java.security.Principal");
    }
}
