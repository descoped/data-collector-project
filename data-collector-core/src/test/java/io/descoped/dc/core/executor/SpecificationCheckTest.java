package io.descoped.dc.core.executor;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.SpecificationSource;
import io.descoped.dc.core.compile.VariableCodes;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The check of the model of a specification, and a worker built from a model: the check is the compile of the model,
 * the checks on the model first, and every diagnostic, also of a text, has an address in the model's terms; the
 * builder refuses what the check finds an error in, with the same diagnostics.
 */
class SpecificationCheckTest {

    // an unreachable function, the checks' warning, and a name no one sets, an error of the compile
    static final String WARNING_AND_ERROR = """
            specification checked "a warning and an error" {
              uses api 1
              topic "checked"

              get list "http://localhost/list?from=${unset}" {
              }

              get unused "http://localhost/unused" {
              }
            }
            """;

    // a call of a function the specification does not have, the checks' error; the URL is not compiled
    static final String CALL_OF_NOTHING = """
            specification refused "a call of nothing" {
              uses api 1
              topic "refused"

              get list "http://localhost/list?from=${unset}" {
                call missing()
              }
            }
            """;

    // a store's key that reads a name no one sets, in a step under the items
    static final String NESTED = """
            specification nested "a wrong key" {
              uses api 1, jq 1
              topic "nested"

              get list "http://localhost/list" {
                items jq '.items[]' key jq '.id' {
                  store "${unset}"
                }
              }
            }
            """;

    static Specification model(String text) {
        ReadResult read = SpecificationReader.read("test.dc", text);
        assertEquals(List.of(), read.diagnostics());
        return read.specification();
    }

    // the language dc reads a text in: the built-in features and those of the providers installed, the query languages
    // of core among them; a text reads in it as in the built-in language
    @Test
    void theLanguageIsTheBuiltInFeaturesAndThoseOfTheInstalledProviders() {
        Language language = SpecificationCheck.language();
        assertTrue(language.features().containsAll(BuiltIn.LANGUAGE.features()), language.features()::toString);
        for (String name : List.of("jq", "xpath", "regex")) {
            assertEquals(Feature.Kind.QUERY_LANGUAGE, language.ownerOf(name).kind(), name);
        }
        assertEquals(model(NESTED), SpecificationReader.read("test.dc", NESTED, language).specification());
    }

    // the language is made once for the installed providers: every read and check after the first is given the same
    @Test
    void theLanguageIsMadeOnceForTheInstalledProviders() {
        assertSame(SpecificationCheck.language(), SpecificationCheck.language());
    }

    static List<String> codes(List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(Diagnostic::code).toList();
    }

    @TestFactory
    Stream<DynamicTest> everyExampleChecksWithNoDiagnostic() {
        return SpecificationSource.documents().stream().map(document -> DynamicTest.dynamicTest(
                document.getFileName().toString(), () -> {
                    SpecificationCheck check = SpecificationCheck.of(SpecificationSource.model(document));
                    assertEquals(List.of(), check.diagnostics());
                }));
    }

    @Test
    void theDiagnosticsOfTheChecksComeFirstAndTheCompileOfTheTextsAfter() {
        SpecificationCheck check = SpecificationCheck.of(model(WARNING_AND_ERROR));

        assertTrue(check.hasErrors());
        assertEquals(Diagnostic.Severity.WARNING, check.diagnostics().getFirst().severity());
        assertEquals(List.of(ModelCheckCodes.UNREACHABLE_FUNCTION, VariableCodes.UNSET), codes(check.diagnostics()));
        Diagnostic call = check.diagnostics().getLast();
        assertEquals("list", call.address().toString());
        assertEquals("url", call.field());
    }

    // a text in a step has the address of the part of the model that holds it: the store's key
    @Test
    void aTextOfAStepHasTheAddressOfItsPartOfTheModel() {
        SpecificationCheck check = SpecificationCheck.of(model(NESTED));

        assertEquals(List.of(VariableCodes.UNSET), codes(check.diagnostics()));
        Diagnostic key = check.diagnostics().getFirst();
        assertEquals(StepAddress.of("list").step("steps", 0).step("steps", 0), key.address());
        assertEquals("key", key.field());
    }

    // the conformance of the specification comes first: a feature dc does not have, a version it does not read, or
    // the core named, hides every later finding, here the call of nothing
    @Test
    void theConformanceOfTheSpecificationComesFirst() {
        String unknown = CALL_OF_NOTHING.replace("uses api 1", "uses api 1, sign 1");
        assertEquals(List.of("spec.unknown-feature uses[sign]"), codesAndFields(SpecificationCheck.of(model(unknown))));
        // a model built in code: the parser refuses a text that names a version of api it does not read
        Specification read = model(CALL_OF_NOTHING);
        Specification later = new Specification(read.id(), read.name(), Map.of("api", new FeatureVersion(1, 1)),
                read.topic(), read.parameters(), read.source(), read.logins(), read.functions(), read.start());
        List<Diagnostic> version = SpecificationCheck.of(later).diagnostics();
        assertEquals(List.of("spec.unknown-version uses[api]"), codesAndFields(version));
        assertEquals("dc has api 1, which does not read api 1.1: a version reads a text of its major, written for its"
                + " minor or an earlier one", version.getFirst().message());
        Specification nextMajor = new Specification(read.id(), read.name(), Map.of("api", FeatureVersion.of(2)),
                read.topic(), read.parameters(), read.source(), read.logins(), read.functions(), read.start());
        assertEquals(List.of("spec.unknown-version uses[api]"), codesAndFields(SpecificationCheck.of(nextMajor)));
        assertEquals(List.of("spec.unknown-version"), SpecificationReader.read("test.dc", CALL_OF_NOTHING.replace(
                "uses api 1", "uses api 1.1")).diagnostics().stream().map(Diagnostic::code).toList());

        Specification withoutApi = new Specification(read.id(), read.name(), Map.of(), read.topic(), read.parameters(),
                read.source(), read.logins(), read.functions(), read.start());
        assertEquals(List.of("spec.not-in-uses uses"), codesAndFields(SpecificationCheck.of(withoutApi)));
        Specification withCore = new Specification(read.id(), read.name(), new TreeMap<>(Map.of("api",
                FeatureVersion.of(1), "core", FeatureVersion.of(1))), read.topic(), read.parameters(), read.source(),
                read.logins(), read.functions(), read.start());
        assertEquals(List.of("spec.core-named uses[core]"), codesAndFields(SpecificationCheck.of(withCore)));
    }

    private static List<String> codesAndFields(SpecificationCheck check) {
        return codesAndFields(check.diagnostics());
    }

    private static List<String> codesAndFields(List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(diagnostic -> diagnostic.code() + " " + diagnostic.field()).toList();
    }

    @Test
    void anErrorOfTheModelStopsTheCheckBeforeTheCompile() {
        SpecificationCheck check = SpecificationCheck.of(model(CALL_OF_NOTHING));

        assertTrue(check.hasErrors());
        assertEquals(List.of(ModelCheckCodes.UNKNOWN_FUNCTION), codes(check.diagnostics()));
    }

    @Test
    void theBuilderRefusesAModelWithTheDiagnosticsOfTheCheck() {
        for (String text : List.of(WARNING_AND_ERROR, CALL_OF_NOTHING)) {
            Specification model = model(text);
            Worker.WorkerBuilder builder = Worker.newBuilder().specification(model);

            PlanException refused = assertThrows(PlanException.class, builder::build);

            assertEquals(SpecificationCheck.of(model).diagnostics(), refused.diagnostics());
        }
    }

    @Test
    void theBuilderBuildsAWorkerOfAModel() {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.model(SpecificationSource.PAGE_TEST));
        Worker worker = builder.build();

        assertEquals("TEST", worker.getSpecificationId());
        assertEquals("paging", worker.getSpecificationName());
        assertEquals("topic", worker.topic());
    }
}
