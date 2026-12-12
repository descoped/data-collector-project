package io.descoped.dc.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.module.ModuleDescriptor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Core opens one package to every module, io.descoped.dc.core, for its tests, which are compiled into it
 * (module-info.java): the test server makes their controllers and services by reflection. An unqualified opens lets
 * any module, a plug-in's among them, reach by reflection what is there, so the main code of that package holds the
 * tests' anchor class alone, and no other package is open to every module.
 */
class OpenPackagesTest {

    private static final Path CLASSES = Path.of("target", "classes");
    private static final Set<String> OPEN = Set.of("io.descoped.dc.core");
    private static final Set<String> ANCHOR = Set.of("CircumventIllegalModulePackage.class", "package-info.class");

    @Test
    void thatOnlyTheTestsPackagesAreOpenToEveryModule() throws IOException {
        ModuleDescriptor descriptor;
        try (InputStream in = Files.newInputStream(CLASSES.resolve("module-info.class"))) {
            descriptor = ModuleDescriptor.read(in);
        }
        Set<String> open = descriptor.opens().stream().filter(opens -> !opens.isQualified())
                .map(ModuleDescriptor.Opens::source).collect(Collectors.toCollection(TreeSet::new));
        assertEquals(new TreeSet<>(OPEN), open);
    }

    @Test
    void thatAnOpenPackageHoldsTheTestsAnchorAlone() throws IOException {
        for (String pkg : OPEN) {
            Path folder = CLASSES.resolve(pkg.replace('.', '/'));
            List<String> held;
            try (Stream<Path> files = Files.list(folder)) {
                held = files.filter(Files::isRegularFile).map(file -> file.getFileName().toString())
                        .filter(name -> !ANCHOR.contains(name)).sorted().toList();
            }
            assertEquals(List.of(), held, pkg + " is open to every module and holds no class of dc's");
        }
    }
}
