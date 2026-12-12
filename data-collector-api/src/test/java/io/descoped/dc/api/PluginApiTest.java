package io.descoped.dc.api;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleReader;
import java.lang.module.ResolvedModule;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The plug-in API module exports the stable packages to every module, and its internal package to
 * dc's own core and server alone, which a plug-in cannot read; it requires no module transitively, and has no
 * type of another library in a signature of a stable package, nor an annotation of one on what a plug-in sees: a
 * plug-in needs this module and its own libraries only.
 */
class PluginApiTest {

    static final Set<String> STABLE = Set.of(
            "io.descoped.dc.api",
            "io.descoped.dc.api.connector",
            "io.descoped.dc.api.content",
            "io.descoped.dc.api.draft",
            "io.descoped.dc.api.error",
            "io.descoped.dc.api.fetch",
            "io.descoped.dc.api.function",
            "io.descoped.dc.api.grammar",
            "io.descoped.dc.api.health",
            "io.descoped.dc.api.ids",
            "io.descoped.dc.api.limits",
            "io.descoped.dc.api.model",
            "io.descoped.dc.api.model.api",
            "io.descoped.dc.api.model.auth",
            "io.descoped.dc.api.model.connector",
            "io.descoped.dc.api.model.crawl",
            "io.descoped.dc.api.model.journey",
            "io.descoped.dc.api.observer",
            "io.descoped.dc.api.plan",
            "io.descoped.dc.api.query",
            "io.descoped.dc.api.signing");

    static final Module MODULE = Processor.class.getModule();

    // what finds and loads the providers for dc, and reads a duration of its configuration: exported to dc's own
    // modules and the test kit's base, which loads a plug-in under test as the server does, so no part of the plug-in
    // API
    static final String INTERNAL = "io.descoped.dc.api.internal";

    @Test
    void thatTheModuleExportsTheStablePackagesOnly() {
        ModuleDescriptor descriptor = MODULE.getDescriptor();
        assertEquals(List.of(INTERNAL + " to [io.descoped.dc.core, io.descoped.dc.server, io.descoped.dc.server.base,"
                        + " io.descoped.dc.testkit.base]"),
                descriptor.exports()
                .stream()
                .filter(ModuleDescriptor.Exports::isQualified)
                .map(export -> export.source() + " to " + new TreeSet<>(export.targets()))
                .toList());
        Set<String> exported = descriptor.exports().stream()
                .filter(export -> !export.isQualified())
                .map(ModuleDescriptor.Exports::source)
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(new TreeSet<>(STABLE), exported);
    }

    @Test
    void thatTheModuleRequiresNoModuleTransitively() {
        List<String> transitive = MODULE.getDescriptor().requires().stream()
                .filter(requires -> requires.modifiers().contains(ModuleDescriptor.Requires.Modifier.TRANSITIVE))
                .map(ModuleDescriptor.Requires::name)
                .toList();
        assertEquals(List.of(), transitive);
    }

    @Test
    void thatNoSignatureOfAStablePackageHasATypeOfAnotherLibrary() throws IOException {
        List<Class<?>> types = publicTypes();
        assertTrue(types.contains(Processor.Input.class) && types.contains(
                io.descoped.dc.api.fetch.FetchInfo.class), "the types of the stable packages are read");
        List<String> foreign = new ArrayList<>();
        for (Class<?> type : types) {
            signatures(type).forEach(signature -> named(signature).stream()
                    .filter(name -> !allowed(name))
                    .forEach(name -> foreign.add(type.getName() + ": " + name)));
        }
        assertEquals(List.of(), foreign);
    }

    @Test
    void thatNoAnnotationOnAStablePackageIsOfAnotherLibrary() throws IOException {
        List<Class<?>> types = publicTypes();
        assertTrue(annotations(io.descoped.dc.api.health.HealthResourceExclude.class).stream()
                .anyMatch(annotation -> annotation.annotationType() == java.lang.annotation.Retention.class),
                "the annotations of the stable packages are read");
        List<String> foreign = new ArrayList<>();
        for (Class<?> type : types) {
            annotations(type).stream()
                    .map(annotation -> annotation.annotationType().getName())
                    .filter(name -> !allowed(name))
                    .forEach(name -> foreign.add(type.getName() + ": @" + name));
        }
        assertEquals(List.of(), foreign);
    }

    // the annotations a plug-in sees on a type: on it, and on its fields, constructors, methods, their parameters,
    // and its record components
    static List<Annotation> annotations(Class<?> type) {
        List<AnnotatedElement> elements = new ArrayList<>();
        elements.add(type);
        for (Field field : type.getDeclaredFields()) {
            if (seen(field.getModifiers()) && !field.isSynthetic()) {
                elements.add(field);
            }
        }
        List<Annotation> annotations = new ArrayList<>();
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (seen(constructor.getModifiers()) && !constructor.isSynthetic()) {
                elements.add(constructor);
                Stream.of(constructor.getParameterAnnotations()).forEach(each -> annotations.addAll(List.of(each)));
            }
        }
        for (Method method : type.getDeclaredMethods()) {
            if (seen(method.getModifiers()) && !method.isSynthetic() && !method.isBridge()) {
                elements.add(method);
                Stream.of(method.getParameterAnnotations()).forEach(each -> annotations.addAll(List.of(each)));
            }
        }
        if (type.isRecord()) {
            elements.addAll(List.of(type.getRecordComponents()));
        }
        elements.forEach(element -> annotations.addAll(List.of(element.getDeclaredAnnotations())));
        return annotations;
    }

    // the public and protected types of the stable packages, nested ones too
    static List<Class<?>> publicTypes() throws IOException {
        ResolvedModule resolved = MODULE.getLayer().configuration().findModule(MODULE.getName()).orElseThrow();
        List<Class<?>> types = new ArrayList<>();
        try (ModuleReader reader = resolved.reference().open(); Stream<String> names = reader.list()) {
            for (String resource : names.filter(name -> name.endsWith(".class")
                    && !name.endsWith("module-info.class") && !name.endsWith("package-info.class")).toList()) {
                String name = resource.substring(0, resource.length() - ".class".length()).replace('/', '.');
                if (!STABLE.contains(name.substring(0, name.lastIndexOf('.')))) {
                    continue;
                }
                Class<?> type = Class.forName(name, false, PluginApiTest.class.getClassLoader());
                if (visible(type)) {
                    types.add(type);
                }
            }
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
        return types;
    }

    static boolean visible(Class<?> type) {
        for (Class<?> at = type; at != null; at = at.getDeclaringClass()) {
            int modifiers = at.getModifiers();
            if (!Modifier.isPublic(modifiers) && !Modifier.isProtected(modifiers)) {
                return false;
            }
        }
        return !type.isAnonymousClass() && !type.isLocalClass() && !type.isSynthetic();
    }

    // the types a plug-in sees of a type: what it extends, its fields, constructors, methods and record components
    static List<Type> signatures(Class<?> type) {
        List<Type> signatures = new ArrayList<>();
        if (type.getGenericSuperclass() != null) {
            signatures.add(type.getGenericSuperclass());
        }
        signatures.addAll(List.of(type.getGenericInterfaces()));
        for (Field field : type.getDeclaredFields()) {
            if (seen(field.getModifiers()) && !field.isSynthetic()) {
                signatures.add(field.getGenericType());
            }
        }
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (seen(constructor.getModifiers()) && !constructor.isSynthetic()) {
                signatures.addAll(List.of(constructor.getGenericParameterTypes()));
                signatures.addAll(List.of(constructor.getGenericExceptionTypes()));
            }
        }
        for (Method method : type.getDeclaredMethods()) {
            if (seen(method.getModifiers()) && !method.isSynthetic() && !method.isBridge()) {
                signatures.add(method.getGenericReturnType());
                signatures.addAll(List.of(method.getGenericParameterTypes()));
                signatures.addAll(List.of(method.getGenericExceptionTypes()));
            }
        }
        if (type.isRecord()) {
            for (RecordComponent component : type.getRecordComponents()) {
                signatures.add(component.getGenericType());
            }
        }
        return signatures;
    }

    static boolean seen(int modifiers) {
        return Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers);
    }

    // the names of the classes a type is made of
    static Set<String> named(Type type) {
        Set<String> names = new TreeSet<>();
        collect(type, names, new ArrayList<>());
        return names;
    }

    static void collect(Type type, Set<String> names, List<Type> seen) {
        if (seen.contains(type)) {
            return;
        }
        seen.add(type);
        switch (type) {
            case Class<?> plain when plain.isArray() -> collect(plain.getComponentType(), names, seen);
            case Class<?> plain when !plain.isPrimitive() -> names.add(plain.getName());
            case Class<?> _ -> {
                // a primitive
            }
            case ParameterizedType parameterized -> {
                collect(parameterized.getRawType(), names, seen);
                for (Type argument : parameterized.getActualTypeArguments()) {
                    collect(argument, names, seen);
                }
            }
            case GenericArrayType array -> collect(array.getGenericComponentType(), names, seen);
            case WildcardType wildcard -> {
                for (Type bound : wildcard.getUpperBounds()) {
                    collect(bound, names, seen);
                }
                for (Type bound : wildcard.getLowerBounds()) {
                    collect(bound, names, seen);
                }
            }
            case TypeVariable<?> variable -> {
                for (Type bound : variable.getBounds()) {
                    collect(bound, names, seen);
                }
            }
            default -> throw new IllegalStateException("A type of an unknown kind: " + type);
        }
    }

    // a type of the JDK's java packages, or of a stable package
    static boolean allowed(String name) {
        if (name.startsWith("java.")) {
            return true;
        }
        String outer = name.contains("$") ? name.substring(0, name.indexOf('$')) : name;
        return STABLE.contains(outer.substring(0, outer.lastIndexOf('.')));
    }
}
