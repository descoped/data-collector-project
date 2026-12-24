package io.descoped.dc.core;

import io.descoped.dc.api.Processor;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.dsl.language.Language;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleReader;
import java.lang.module.ResolvedModule;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The embedding API of core (docs/developer/embedding.md): what an application that embeds dc reads of this module.
 * Core exports two packages to every module, which hold the types listed here and no other; every other export is for
 * dc's server alone; it requires the plug-in API and the tables of the language alone transitively; and no signature of
 * the embedding API has a type of another library, or one of core's own that an application cannot read, so a minor
 * version of dc can change everything else.
 */
class EmbeddingApiTest {

    static final Module CORE = Worker.class.getModule();

    static final String SERVER = " to [io.descoped.dc.server]";

    static final Set<String> SURFACE = Set.of("io.descoped.dc.core.certificate", "io.descoped.dc.core.executor");

    static final Set<String> TYPES = Set.of(
            "certificate.BusinessSSLResource",
            "certificate.SecretManagerSSLResource",
            "executor.DestinationCheck",
            "executor.DryRun",
            "executor.DryRun$CrawledEntry",
            "executor.DryRun$CrawledLink",
            "executor.DryRun$HostLimitsPreview",
            "executor.DryRun$Item",
            "executor.DryRun$ReportedCall",
            "executor.DryRun$Result",
            "executor.DryRun$SavedResponse",
            "executor.DryRun$SentRequest",
            "executor.DryRun$Stored",
            "executor.DryRunRefusedException",
            "executor.HostStatus",
            "executor.HostStatus$Allotment",
            "executor.HostStatus$Block",
            "executor.HostStatus$Budget",
            "executor.HostStatus$Sharing",
            "executor.HostStatus$Store",
            "executor.ParameterException",
            "executor.Probe",
            "executor.Probe$Answer",
            "executor.Probe$Result",
            "executor.Probe$Sent",
            "executor.ProbeRefusedException",
            "executor.SpecificationCheck",
            "executor.TerminationException",
            "executor.UnresolvedNameException",
            "executor.Worker",
            "executor.Worker$WorkerBuilder",
            "executor.WorkerException",
            "executor.WorkerObservable",
            "executor.WorkerObserver",
            "executor.WorkerStatus");

    // the plug-in API's exports to every module, which are its stable packages (PluginApiTest)
    static final Set<String> PLUG_IN_API = Processor.class.getModule().getDescriptor().exports().stream()
            .filter(export -> !export.isQualified())
            .map(ModuleDescriptor.Exports::source)
            .collect(Collectors.toSet());

    @Test
    void thatCoreExportsTheEmbeddingApiToEveryModuleAndTheRestToTheServerAlone() {
        ModuleDescriptor descriptor = CORE.getDescriptor();
        assertEquals(new TreeSet<>(SURFACE), descriptor.exports().stream()
                .filter(export -> !export.isQualified())
                .map(ModuleDescriptor.Exports::source)
                .collect(Collectors.toCollection(TreeSet::new)));
        assertEquals(Set.of(
                        "io.descoped.dc.core.admission" + SERVER,
                        "io.descoped.dc.core.health" + SERVER,
                        "io.descoped.dc.core.http" + SERVER,
                        "io.descoped.dc.core.language" + SERVER,
                        "io.descoped.dc.core.observer" + SERVER,
                        "io.descoped.dc.core.security" + SERVER,
                        "io.descoped.dc.core.util" + SERVER),
                descriptor.exports().stream()
                        .filter(ModuleDescriptor.Exports::isQualified)
                        .map(export -> export.source() + " to " + new TreeSet<>(export.targets()))
                        .collect(Collectors.toSet()));
        // opened to every module, for reflection at run time alone: the package the tests' controllers are compiled into
        assertEquals(Set.of(
                        "io.descoped.dc.core",
                        "io.descoped.dc.core.health to [com.fasterxml.jackson.databind, io.descoped.dc.server.base]"),
                descriptor.opens().stream()
                        .map(opens -> opens.source()
                                + (opens.isQualified() ? " to " + new TreeSet<>(opens.targets()) : ""))
                        .collect(Collectors.toSet()));
    }

    // the plug-in API, and the tables of the language, whose Language SpecificationCheck.language() gives
    @Test
    void thatCoreRequiresThePlugInApiAndTheLanguageAloneTransitively() {
        assertEquals(Set.of("io.descoped.dc.api", "io.descoped.dc.dsl"), CORE.getDescriptor().requires().stream()
                .filter(requires -> requires.modifiers().contains(ModuleDescriptor.Requires.Modifier.TRANSITIVE))
                .map(ModuleDescriptor.Requires::name)
                .collect(Collectors.toSet()));
    }

    @Test
    void thatTheEmbeddingApiHasTheseTypesAndNoOther() throws IOException {
        assertEquals(new TreeSet<>(TYPES), publicTypes().stream()
                .map(type -> type.getName().substring("io.descoped.dc.core.".length()))
                .collect(Collectors.toCollection(TreeSet::new)));
    }

    @Test
    void thatNoSignatureOrAnnotationOfTheEmbeddingApiHasATypeAnApplicationCannotRead() throws IOException {
        List<String> foreign = new ArrayList<>();
        for (Class<?> type : publicTypes()) {
            signatures(type).forEach(signature -> named(signature).stream()
                    .filter(Predicate.not(EmbeddingApiTest::allowed))
                    .forEach(name -> foreign.add(type.getName() + ": " + name)));
            annotations(type).stream()
                    .map(annotation -> annotation.annotationType().getName())
                    .filter(Predicate.not(EmbeddingApiTest::allowed))
                    .forEach(name -> foreign.add(type.getName() + ": @" + name));
        }
        assertEquals(List.of(), foreign);
    }

    // the public and protected types of the two packages, nested ones too; the module's reader lists the test's
    // classes too (patch mode), which are not the module's
    static List<Class<?>> publicTypes() throws IOException {
        ResolvedModule resolved = CORE.getLayer().configuration().findModule(CORE.getName()).orElseThrow();
        URL main = location(Worker.class);
        List<Class<?>> types = new ArrayList<>();
        try (ModuleReader reader = resolved.reference().open(); Stream<String> names = reader.list()) {
            for (String resource : names.filter(name -> name.endsWith(".class")
                    && !name.endsWith("module-info.class") && !name.endsWith("package-info.class")).toList()) {
                String name = resource.substring(0, resource.length() - ".class".length()).replace('/', '.');
                if (!SURFACE.contains(name.substring(0, name.lastIndexOf('.')))) {
                    continue;
                }
                Class<?> type = Class.forName(name, false, Worker.class.getClassLoader());
                if (visible(type) && location(type).toString().equals(main.toString())) {
                    types.add(type);
                }
            }
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
        return types;
    }

    static URL location(Class<?> type) {
        return type.getProtectionDomain().getCodeSource().getLocation();
    }

    static boolean visible(Class<?> type) {
        for (Class<?> at = type; at != null; at = at.getDeclaringClass()) {
            if (!seen(at.getModifiers())) {
                return false;
            }
        }
        return !type.isAnonymousClass() && !type.isLocalClass() && !type.isSynthetic();
    }

    static boolean seen(int modifiers) {
        return Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers);
    }

    // the fields, constructors and methods a caller sees of a type
    static List<Member> members(Class<?> type) {
        return Stream.<Member[]>of(type.getDeclaredFields(), type.getDeclaredConstructors(), type.getDeclaredMethods())
                .flatMap(Stream::of)
                .filter(member -> seen(member.getModifiers()) && !member.isSynthetic())
                .filter(member -> !(member instanceof Method method && method.isBridge()))
                .toList();
    }

    // what it extends, its members and its record components
    static List<Type> signatures(Class<?> type) {
        List<Type> signatures = new ArrayList<>();
        if (type.getGenericSuperclass() != null) {
            signatures.add(type.getGenericSuperclass());
        }
        signatures.addAll(List.of(type.getGenericInterfaces()));
        for (Member member : members(type)) {
            switch (member) {
                case Field field -> signatures.add(field.getGenericType());
                case Method method -> {
                    signatures.add(method.getGenericReturnType());
                    signatures.addAll(List.of(method.getGenericParameterTypes()));
                    signatures.addAll(List.of(method.getGenericExceptionTypes()));
                }
                case Constructor<?> constructor -> {
                    signatures.addAll(List.of(constructor.getGenericParameterTypes()));
                    signatures.addAll(List.of(constructor.getGenericExceptionTypes()));
                }
                default -> throw new IllegalStateException("A member of an unknown kind: " + member);
            }
        }
        if (type.isRecord()) {
            Stream.of(type.getRecordComponents()).map(RecordComponent::getGenericType).forEach(signatures::add);
        }
        return signatures;
    }

    // the annotations on a type, its members, their parameters and its record components
    static List<Annotation> annotations(Class<?> type) {
        List<Annotation> annotations = new ArrayList<>();
        List<AnnotatedElement> elements = new ArrayList<>();
        elements.add(type);
        for (Member member : members(type)) {
            elements.add((AnnotatedElement) member);
            if (member instanceof Executable executable) {
                Stream.of(executable.getParameterAnnotations()).forEach(each -> annotations.addAll(List.of(each)));
            }
        }
        if (type.isRecord()) {
            elements.addAll(List.of(type.getRecordComponents()));
        }
        elements.forEach(element -> annotations.addAll(List.of(element.getDeclaredAnnotations())));
        return annotations;
    }

    // the names of the classes a type is made of
    static Set<String> named(Type type) {
        Set<String> names = new TreeSet<>();
        collect(type, names, new HashSet<>());
        return names;
    }

    static void collect(Type type, Set<String> names, Set<Type> done) {
        if (!done.add(type)) {
            return;
        }
        List<Type> parts = new ArrayList<>();
        switch (type) {
            case Class<?> array when array.isArray() -> parts.add(array.getComponentType());
            case Class<?> plain -> {
                if (!plain.isPrimitive()) {
                    names.add(plain.getName());
                }
            }
            case ParameterizedType parameterized -> {
                parts.add(parameterized.getRawType());
                parts.addAll(List.of(parameterized.getActualTypeArguments()));
            }
            case GenericArrayType array -> parts.add(array.getGenericComponentType());
            case WildcardType wildcard -> {
                parts.addAll(List.of(wildcard.getUpperBounds()));
                parts.addAll(List.of(wildcard.getLowerBounds()));
            }
            case TypeVariable<?> variable -> parts.addAll(List.of(variable.getBounds()));
            default -> throw new IllegalStateException("A type of an unknown kind: " + type);
        }
        parts.forEach(part -> collect(part, names, done));
    }

    // a type of the JDK's java packages, of the plug-in API, of the embedding API itself, or the language a text is
    // read in (SpecificationCheck.language())
    static boolean allowed(String name) {
        if (name.startsWith("java.") || name.equals(Language.class.getName())) {
            return true;
        }
        String outer = name.contains("$") ? name.substring(0, name.indexOf('$')) : name;
        String packageName = outer.substring(0, outer.lastIndexOf('.'));
        return PLUG_IN_API.contains(packageName) || SURFACE.contains(packageName);
    }
}
