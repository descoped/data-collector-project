package io.descoped.dc.testkit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.module.ModuleReader;
import java.lang.module.ResolvedModule;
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
import java.util.function.Predicate;
import java.util.stream.Stream;

/*
 * The signatures of a module's API, read from the module as it was built: every class of an exported package that a
 * caller sees (public, or protected in a public class open to subclasses), with its supertypes, the bounds of its type
 * parameters, its fields, record components, methods and constructors, each type in them followed into its type
 * arguments, bounds and arrays. What a test gives as the allowed types decides what is reported.
 */
final class ApiSignatures {

    private ApiSignatures() {
    }

    // the classes of the module's exported packages, by name, as its built classes hold them (not its tests)
    static List<Class<?>> classes(String moduleName) {
        return classes(moduleName, true);
    }

    // every class the module's jar holds, in every package, nested, local and anonymous ones too (not its tests)
    static List<Class<?>> allClasses(String moduleName) {
        return classes(moduleName, false);
    }

    private static List<Class<?>> classes(String moduleName, boolean exportedOnly) {
        ResolvedModule resolved = ModuleLayer.boot().configuration().findModule(moduleName)
                .orElseThrow(() -> new AssertionError("The tests do not run in the module " + moduleName));
        Module module = ModuleLayer.boot().findModule(moduleName).orElseThrow();
        Set<String> exported = new TreeSet<>();
        module.getDescriptor().exports().stream().filter(export -> !export.isQualified())
                .forEach(export -> exported.add(export.source()));
        List<Class<?>> classes = new ArrayList<>();
        try (ModuleReader reader = resolved.reference().open(); Stream<String> names = reader.list()) {
            for (String name : names.filter(name -> name.endsWith(".class")).sorted().toList()) {
                String className = name.substring(0, name.length() - ".class".length()).replace('/', '.');
                int dot = className.lastIndexOf('.');
                if (className.endsWith("module-info")) {
                    continue;
                }
                if (!exportedOnly || dot > 0 && exported.contains(className.substring(0, dot))) {
                    classes.add(Class.forName(className, false, module.getClassLoader()));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (ClassNotFoundException e) {
            throw new AssertionError("A class of " + moduleName + " is not loaded: " + e.getMessage(), e);
        }
        if (classes.isEmpty()) {
            throw new AssertionError("The module " + moduleName + " has no class in an exported package: it is read"
                    + " from " + resolved.reference().location().orElse(null));
        }
        return classes;
    }

    // a class a caller of the module sees
    static boolean seen(Class<?> type) {
        if (type.isAnonymousClass() || type.isLocalClass() || type.isSynthetic()) {
            return false;
        }
        Class<?> enclosing = type.getEnclosingClass();
        if (enclosing == null) {
            return Modifier.isPublic(type.getModifiers());
        }
        return seen(enclosing) && (Modifier.isPublic(type.getModifiers())
                || Modifier.isProtected(type.getModifiers()) && !Modifier.isFinal(enclosing.getModifiers()));
    }

    // what of a type's signatures a caller sees and is not one of the allowed types
    static List<String> outside(List<Class<?>> classes, Predicate<Class<?>> allowed) {
        List<String> found = new ArrayList<>();
        for (Class<?> type : classes) {
            if (!seen(type)) {
                continue;
            }
            String name = type.getName();
            if (type.getGenericSuperclass() != null) {
                check(type.getGenericSuperclass(), name + " extends", allowed, found);
            }
            for (Type face : type.getGenericInterfaces()) {
                check(face, name + " implements", allowed, found);
            }
            for (TypeVariable<?> parameter : type.getTypeParameters()) {
                check(parameter, name + "<" + parameter.getName() + ">", allowed, found);
            }
            boolean subclassed = !Modifier.isFinal(type.getModifiers());
            for (Field field : type.getDeclaredFields()) {
                if (visible(field.getModifiers(), subclassed) && !field.isSynthetic()) {
                    check(field.getGenericType(), name + "." + field.getName(), allowed, found);
                }
            }
            if (type.isRecord()) {
                for (RecordComponent component : type.getRecordComponents()) {
                    check(component.getGenericType(), name + "." + component.getName() + "()", allowed, found);
                }
            }
            for (Method method : type.getDeclaredMethods()) {
                if (visible(method.getModifiers(), subclassed) && !method.isSynthetic() && !method.isBridge()) {
                    String where = name + "." + method.getName() + "()";
                    Stream.concat(Stream.of(method.getGenericReturnType()),
                                    Stream.concat(Stream.of(method.getGenericParameterTypes()),
                                            Stream.of(method.getGenericExceptionTypes())))
                            .forEach(of -> check(of, where, allowed, found));
                    for (TypeVariable<?> parameter : method.getTypeParameters()) {
                        check(parameter, where, allowed, found);
                    }
                }
            }
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                if (visible(constructor.getModifiers(), subclassed) && !constructor.isSynthetic()) {
                    Stream.concat(Stream.of(constructor.getGenericParameterTypes()),
                                    Stream.of(constructor.getGenericExceptionTypes()))
                            .forEach(of -> check(of, name + "(new)", allowed, found));
                }
            }
        }
        return found;
    }

    // what of the classes hands out a type the predicate names, whatever its visibility, as reflection on the class
    // path reaches every member: a field of the type, a method whose result is or holds it, and a parameter of a
    // method or constructor that holds it as a type argument (a callback the class would give it to)
    static List<String> handingOut(List<Class<?>> classes, Predicate<Class<?>> named) {
        List<String> found = new ArrayList<>();
        Predicate<Class<?>> allowed = named.negate();
        for (Class<?> type : classes) {
            String name = type.getName();
            for (Field field : type.getDeclaredFields()) {
                check(field.getGenericType(), name + "." + field.getName(), allowed, found);
            }
            for (Method method : type.getDeclaredMethods()) {
                String where = name + "." + method.getName() + "()";
                check(method.getGenericReturnType(), where, allowed, found);
                callbacks(method.getGenericParameterTypes(), where, allowed, found);
            }
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                callbacks(constructor.getGenericParameterTypes(), name + "(new)", allowed, found);
            }
        }
        return found;
    }

    private static void callbacks(Type[] parameters, String where, Predicate<Class<?>> allowed, List<String> found) {
        for (Type parameter : parameters) {
            if (parameter instanceof ParameterizedType generic) {
                Stream.of(generic.getActualTypeArguments()).forEach(of -> check(of, where, allowed, found));
            }
        }
    }

    private static boolean visible(int modifiers, boolean subclassed) {
        return Modifier.isPublic(modifiers) || subclassed && Modifier.isProtected(modifiers);
    }

    private static void check(Type type, String where, Predicate<Class<?>> allowed, List<String> found) {
        switch (type) {
            case Class<?> of when of.isArray() -> check(of.getComponentType(), where, allowed, found);
            case Class<?> of when of.isPrimitive() -> {
                // a primitive belongs to no library
            }
            case Class<?> of -> {
                if (!allowed.test(of)) {
                    found.add(where + " has " + of.getName());
                }
            }
            case ParameterizedType of -> {
                check(of.getRawType(), where, allowed, found);
                if (of.getOwnerType() != null) {
                    check(of.getOwnerType(), where, allowed, found);
                }
                Stream.of(of.getActualTypeArguments()).forEach(argument -> check(argument, where, allowed, found));
            }
            case GenericArrayType of -> check(of.getGenericComponentType(), where, allowed, found);
            case WildcardType of -> {
                Stream.of(of.getUpperBounds()).forEach(bound -> check(bound, where, allowed, found));
                Stream.of(of.getLowerBounds()).forEach(bound -> check(bound, where, allowed, found));
            }
            case TypeVariable<?> of -> Stream.of(of.getBounds())
                    .filter(bound -> bound != Object.class)
                    .forEach(bound -> check(bound, where, allowed, found));
            default -> found.add(where + " has the type " + type);
        }
    }
}
