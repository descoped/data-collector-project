package io.descoped.dc.testkit;

import io.descoped.dc.core.executor.Worker;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The signatures of the kit, which is stable (docs/developer/testkit.md): every class a caller sees in its exported
 * packages, with its supertypes, fields, nested types, methods and constructors, has only types of the JDK, of the
 * plug-in API (not its internal package), of JUnit and of the kit and its base, and no class of dc's core, so a
 * plug-in's tests name only the API and the kit. The base's own test (TestKitBaseApiTest) holds the base.
 */
class TestKitApiTest {

    static final String MODULE = "io.descoped.dc.testkit";

    @Test
    void thatNoSignatureHasATypeOfCore() {
        assertEquals(List.of(), ApiSignatures.outside(ApiSignatures.classes(MODULE), TestKitApiTest::allowed));
    }

    @Test
    void thatEveryExportedPackageIsRead() {
        List<Class<?>> classes = ApiSignatures.classes(MODULE);
        assertEquals(Set.of("io.descoped.dc.testkit", "io.descoped.dc.testkit.connector",
                        "io.descoped.dc.testkit.draft"),
                Set.copyOf(classes.stream().map(Class::getPackageName).toList()));
        assertTrue(classes.containsAll(List.of(SpecificationCase.class, Run.class, Ending.class, Message.class,
                StreamGuarantees.class)), classes::toString);
    }

    // the scan sees what it is to hold: with the kit's own types left out, a case's run and its ending are reported
    @Test
    void thatTheScanReportsWhatIsNotAllowed() {
        List<String> found = ApiSignatures.outside(ApiSignatures.classes(MODULE),
                type -> allowed(type) && !type.getName().startsWith("io.descoped.dc.testkit."));
        assertTrue(found.contains("io.descoped.dc.testkit.SpecificationCase.start() has io.descoped.dc.testkit.Run"),
                found::toString);
        assertTrue(found.contains("io.descoped.dc.testkit.Ending.status() has io.descoped.dc.testkit.RunStatus"),
                found::toString);
    }

    // nothing in the kit's jars gives out a type of core, whatever its visibility, since on the class path (patch mode)
    // reflection reaches every member: what dc's own tests reach of a case's worker (CaseEngine, and the variant of
    // CaseWorkers that keeps the worker) is in data-collector-testkit/src/engine/java, which only dc's tests compile
    @Test
    void thatNoClassOfTheKitsJarsHandsOutATypeOfCore() {
        for (String module : List.of(MODULE, "io.descoped.dc.testkit.base")) {
            List<Class<?>> classes = ApiSignatures.allClasses(module);
            assertEquals(List.of(), ApiSignatures.handingOut(classes, TestKitApiTest::core), module);
            assertEquals(List.of(), classes.stream().map(Class::getName)
                    .filter(name -> name.startsWith("io.descoped.dc.testkit.engine.")).toList(), module);
        }
    }

    // the scan sees what it is to hold: dc's worker hands out its builder
    @Test
    void thatTheScanReportsWhatHandsOutATypeOfCore() {
        List<String> found = ApiSignatures.handingOut(List.of(Worker.class), TestKitApiTest::core);
        assertTrue(found.contains("io.descoped.dc.core.executor.Worker.newBuilder() has "
                + "io.descoped.dc.core.executor.Worker$WorkerBuilder"), found::toString);
    }

    static boolean core(Class<?> type) {
        return type.getName().startsWith("io.descoped.dc.core.");
    }

    static boolean allowed(Class<?> type) {
        String name = type.getName();
        return type.getModule().getName() != null && type.getModule().getName().startsWith("java.")
                || name.startsWith("io.descoped.dc.api.") && !name.startsWith("io.descoped.dc.api.internal.")
                || name.startsWith("org.junit.jupiter.api.")
                || name.startsWith("io.descoped.dc.testkit.");
    }
}
