package com.strims.openapi.processor;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

/** Everything the scanners and generators share during one compilation. */
final class Context {

    final ProcessingEnvironment env;
    final Elements elements;
    final Types types;
    final Messager messager;
    final Options options;
    final Annotations annotations = new Annotations();
    final TypeSupport typeSupport;
    final Javadoc javadoc;
    final Linter linter;
    final Swagger swagger;
    final SchemaGenerator schemas;
    /** Qualified names of the types compiled from source in this run (as opposed to read from class files). */
    private final Set<String> sourceTypes;

    Context(ProcessingEnvironment env, Options options, Set<String> sourceTypes) {
        this.env = env;
        this.elements = env.getElementUtils();
        this.types = env.getTypeUtils();
        this.messager = env.getMessager();
        this.options = options;
        this.sourceTypes = sourceTypes;
        this.typeSupport = new TypeSupport(elements, types);
        this.javadoc = new Javadoc(elements);
        this.linter = new Linter(messager, options, this);
        this.swagger = new Swagger(annotations);
        this.schemas = new SchemaGenerator(this);
    }

    boolean isSource(Element element) {
        for (Element e = element; e != null; e = e.getEnclosingElement()) {
            if (e instanceof TypeElement type && sourceTypes.contains(type.getQualifiedName().toString())) {
                return true;
            }
            if (e instanceof PackageElement) {
                return false;
            }
        }
        return false;
    }

    /** Non-static, non-private methods of a type including inherited ones, without those of {@code Object}. */
    List<ExecutableElement> methods(TypeElement type) {
        List<ExecutableElement> all = new ArrayList<>();
        for (ExecutableElement method : ElementFilter.methodsIn(elements.getAllMembers(type))) {
            if (method.getModifiers().contains(Modifier.STATIC) || method.getModifiers().contains(Modifier.PRIVATE)) {
                continue;
            }
            if (((TypeElement) method.getEnclosingElement()).getQualifiedName().contentEquals("java.lang.Object")) {
                continue;
            }
            all.add(method);
        }
        List<ExecutableElement> result = new ArrayList<>();
        for (ExecutableElement method : all) {
            boolean overridden = false;
            for (ExecutableElement other : all) {
                if (other != method && other.getSimpleName().equals(method.getSimpleName())
                        && elements.overrides(other, method, type)) {
                    overridden = true;
                    break;
                }
            }
            if (!overridden) {
                result.add(method);
            }
        }
        return result;
    }

    /** The method followed by every method it overrides or implements, nearest first. */
    List<ExecutableElement> chain(TypeElement type, ExecutableElement method) {
        List<ExecutableElement> chain = new ArrayList<>();
        chain.add(method);
        for (TypeElement supertype : typeSupport.supertypes(type)) {
            for (ExecutableElement candidate : ElementFilter.methodsIn(supertype.getEnclosedElements())) {
                if (candidate.equals(method) || !candidate.getSimpleName().equals(method.getSimpleName())
                        || candidate.getParameters().size() != method.getParameters().size()) {
                    continue;
                }
                if (elements.overrides(method, candidate, type) && !chain.contains(candidate)) {
                    chain.add(candidate);
                }
            }
        }
        return chain;
    }

    /** An annotation on the type, its superclasses or its interfaces (merged, so meta-annotations count). */
    Annotations.View onType(TypeElement type, String annotation) {
        Annotations.View view = annotations.merged(type, annotation);
        if (view != null) {
            return view;
        }
        for (TypeElement supertype : typeSupport.supertypes(type)) {
            view = annotations.merged(supertype, annotation);
            if (view != null) {
                return view;
            }
        }
        return null;
    }

    record Found(Annotations.View view, ExecutableElement method) {
    }

    /** An annotation on the method or on a method it overrides. */
    Found onMethod(List<ExecutableElement> chain, String annotation) {
        for (ExecutableElement method : chain) {
            Annotations.View view = annotations.merged(method, annotation);
            if (view != null) {
                return new Found(view, method);
            }
        }
        return null;
    }

    /** The parameter at {@code index} of each method in the chain. */
    static List<VariableElement> parameters(List<ExecutableElement> chain, int index) {
        List<VariableElement> parameters = new ArrayList<>();
        for (ExecutableElement method : chain) {
            parameters.add(method.getParameters().get(index));
        }
        return parameters;
    }

    /** An annotation on any of the elements: a parameter and the parameters it overrides, or a bean field and its setter. */
    Annotations.View onParameter(List<? extends Element> parameters, String annotation) {
        for (Element parameter : parameters) {
            Annotations.View view = annotations.merged(parameter, annotation);
            if (view != null) {
                return view;
            }
        }
        return null;
    }

    /** The first of several annotation types found on the elements, e.g. the {@code jakarta} or the {@code javax} one. */
    Annotations.View onParameter(List<? extends Element> parameters, List<String> annotationTypes) {
        for (String annotation : annotationTypes) {
            Annotations.View view = onParameter(parameters, annotation);
            if (view != null) {
                return view;
            }
        }
        return null;
    }

    /** The source name of a parameter: the first in the chain that isn't a compiler placeholder like {@code arg0}. */
    static String parameterName(List<? extends Element> parameters) {
        for (Element parameter : parameters) {
            String name = parameter.getSimpleName().toString();
            if (!name.matches("arg\\d+")) {
                return name;
            }
        }
        return parameters.get(0).getSimpleName().toString();
    }

    /** The first non-empty doc comment along the chain, so implementations inherit their interface's Javadoc. */
    Javadoc.Doc doc(List<? extends Element> chain) {
        for (Element element : chain) {
            Javadoc.Doc doc = javadoc.of(element);
            if (!doc.isEmpty()) {
                return doc;
            }
        }
        return Javadoc.Doc.EMPTY;
    }

    boolean isDeprecated(Element element) {
        return annotations.has(element, "java.lang.Deprecated") || elements.isDeprecated(element);
    }

    boolean isEnum(TypeElement type) {
        return type.getKind() == ElementKind.ENUM;
    }
}
