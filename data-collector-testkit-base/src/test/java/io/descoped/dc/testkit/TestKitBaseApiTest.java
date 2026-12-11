package io.descoped.dc.testkit;

import io.descoped.dc.testkit.log.CapturedLog;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The signatures of the kit's base, which is stable (docs/developer/testkit.md): every class a caller sees in its
 * exported packages, with its supertypes, fields, nested types, methods and constructors, has only types of the JDK, of
 * the plug-in API (not its internal package), of JUnit, which a contract is written in, and of the kit. No type of a
 * logging library, of Undertow, of Jackson or of the language's tools is in it.
 */
class TestKitBaseApiTest {

    static final String MODULE = "io.descoped.dc.testkit.base";

    @Test
    void thatEverySignatureHasOnlyTypesOfTheJdkTheApiJUnitAndTheKit() {
        List<Class<?>> classes = ApiSignatures.classes(MODULE);
        assertEquals(List.of(), ApiSignatures.outside(classes, TestKitBaseApiTest::allowed));
    }

    @Test
    void thatEveryExportedPackageIsRead() {
        Set<String> packages = Set.of("io.descoped.dc.testkit.content", "io.descoped.dc.testkit.contract",
                "io.descoped.dc.testkit.golden", "io.descoped.dc.testkit.heap", "io.descoped.dc.testkit.key",
                "io.descoped.dc.testkit.language",
                "io.descoped.dc.testkit.log", "io.descoped.dc.testkit.plugin", "io.descoped.dc.testkit.simulator",
                "io.descoped.dc.testkit.stream");
        assertEquals(packages, Set.copyOf(ApiSignatures.classes(MODULE).stream().map(Class::getPackageName).toList()));
        assertTrue(ApiSignatures.classes(MODULE).contains(CapturedLog.class));
    }

    // the scan sees what it is to hold: with the JDK's types alone allowed, it reports a type of the API in a static
    // method, in a contract's protected hook, and in a nested type's signature
    @Test
    void thatTheScanReportsWhatIsNotAllowed() {
        List<String> found = ApiSignatures.outside(ApiSignatures.classes(MODULE),
                type -> type.getModule().getName() != null && type.getModule().getName().startsWith("java."));
        assertTrue(found.contains("io.descoped.dc.testkit.content.RefusingContentStore.refusingFrom() has"
                + " io.descoped.dc.api.content.ContentStore"), found::toString);
        assertTrue(found.contains("io.descoped.dc.testkit.contract.ContentStoreContract.store() has"
                + " io.descoped.dc.api.content.ContentStore"), found::toString);
        assertTrue(found.stream().anyMatch(line -> line.startsWith("io.descoped.dc.testkit.simulator.ScriptedSource$")),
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
