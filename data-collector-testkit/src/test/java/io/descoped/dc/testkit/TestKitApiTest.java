package io.descoped.dc.testkit;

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
        assertEquals(Set.of("io.descoped.dc.testkit", "io.descoped.dc.testkit.connector"),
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

    static boolean allowed(Class<?> type) {
        String name = type.getName();
        return type.getModule().getName() != null && type.getModule().getName().startsWith("java.")
                || name.startsWith("io.descoped.dc.api.") && !name.startsWith("io.descoped.dc.api.internal.")
                || name.startsWith("org.junit.jupiter.api.")
                || name.startsWith("io.descoped.dc.testkit.");
    }
}
