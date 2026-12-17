package com.strims.openapi.processor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

/** Type helpers on top of {@link Types}, matching types by qualified name. */
final class TypeSupport {

    private final Elements elements;
    private final Types types;

    TypeSupport(Elements elements, Types types) {
        this.elements = elements;
        this.types = types;
    }

    /** The qualified name of the type's erasure: {@code java.util.List} for {@code List<String>}. */
    static String name(TypeMirror type) {
        return switch (type.getKind()) {
            case DECLARED, ERROR -> {
                if (((DeclaredType) type).asElement() instanceof TypeElement element) {
                    yield element.getQualifiedName().toString();
                }
                yield type.toString();
            }
            case ARRAY -> name(((ArrayType) type).getComponentType()) + "[]";
            default -> type.getKind().isPrimitive() ? type.getKind().name().toLowerCase(Locale.ROOT) : type.toString();
        };
    }

    boolean is(TypeMirror type, String... names) {
        String name = name(type);
        for (String candidate : names) {
            if (candidate.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the type is the named type or a subtype of it. False when the named type isn't on the class path. */
    boolean isSubtype(TypeMirror type, String name) {
        if (type.getKind() != TypeKind.DECLARED) {
            return false;
        }
        if (name(type).equals(name)) {
            return true;
        }
        TypeElement target = elements.getTypeElement(name);
        return target != null && types.isAssignable(types.erasure(type), types.erasure(target.asType()));
    }

    boolean isSubtypeOfAny(TypeMirror type, Iterable<String> names) {
        for (String name : names) {
            if (isSubtype(type, name)) {
                return true;
            }
        }
        return false;
    }

    /** A type argument, or null when the type has fewer. */
    static TypeMirror arg(TypeMirror type, int index) {
        if (type instanceof DeclaredType declared && declared.getTypeArguments().size() > index) {
            return declared.getTypeArguments().get(index);
        }
        return null;
    }

    /** The named supertype as seen from {@code type}, with type arguments substituted: {@code Collection<User>} for a {@code List<User>}. */
    DeclaredType asSuper(TypeMirror type, String name) {
        Deque<TypeMirror> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(type);
        while (!queue.isEmpty()) {
            TypeMirror current = queue.poll();
            if (current.getKind() != TypeKind.DECLARED) {
                continue;
            }
            if (name(current).equals(name)) {
                return (DeclaredType) current;
            }
            if (seen.add(current.toString())) {
                queue.addAll(types.directSupertypes(current));
            }
        }
        return null;
    }

    boolean isVoid(TypeMirror type) {
        return type.getKind() == TypeKind.VOID || is(type, "java.lang.Void");
    }

    static boolean isObject(TypeMirror type) {
        return type.getKind() == TypeKind.DECLARED && name(type).equals("java.lang.Object");
    }

    /** True for {@code ?}, unbounded type variables and {@code Object}: types that say nothing about the content. */
    static boolean isUnknown(TypeMirror type) {
        return switch (type.getKind()) {
            case WILDCARD -> {
                TypeMirror bound = ((WildcardType) type).getExtendsBound();
                yield bound == null || isUnknown(bound);
            }
            case TYPEVAR -> isUnknown(((TypeVariable) type).getUpperBound());
            case DECLARED -> isObject(type);
            default -> false;
        };
    }

    static TypeElement element(TypeMirror type) {
        return type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement element ? element : null;
    }

    /** All supertypes (classes and interfaces, nearest first), excluding {@code java.lang.Object}. */
    List<TypeElement> supertypes(TypeElement type) {
        Set<TypeElement> result = new LinkedHashSet<>();
        Deque<TypeMirror> queue = new ArrayDeque<>(types.directSupertypes(type.asType()));
        while (!queue.isEmpty()) {
            TypeMirror current = queue.poll();
            TypeElement element = element(current);
            if (element == null || element.getQualifiedName().contentEquals("java.lang.Object")) {
                continue;
            }
            if (result.add(element)) {
                queue.addAll(types.directSupertypes(current));
            }
        }
        return new ArrayList<>(result);
    }

    /** A stable identity for a type, ignoring type annotations: {@code com.x.Page<com.x.User>}. */
    static String key(TypeMirror type) {
        return switch (type.getKind()) {
            case DECLARED -> {
                DeclaredType declared = (DeclaredType) type;
                StringBuilder key = new StringBuilder(name(type));
                if (!declared.getTypeArguments().isEmpty()) {
                    key.append('<');
                    for (int i = 0; i < declared.getTypeArguments().size(); i++) {
                        if (i > 0) {
                            key.append(',');
                        }
                        key.append(key(declared.getTypeArguments().get(i)));
                    }
                    key.append('>');
                }
                yield key.toString();
            }
            case ARRAY -> key(((ArrayType) type).getComponentType()) + "[]";
            case WILDCARD -> {
                TypeMirror bound = ((WildcardType) type).getExtendsBound();
                yield bound == null ? "?" : key(bound);
            }
            case TYPEVAR -> "?";
            default -> name(type);
        };
    }
}
