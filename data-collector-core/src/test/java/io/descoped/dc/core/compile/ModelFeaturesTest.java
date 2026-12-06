package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.language.TestFeatures;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.value.FunctionProviders;
import io.descoped.dc.dsl.language.SpecCodes;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The versions a feature reads: a provider at {@code 1.2} reads a text written for {@code 1}, {@code 1.0},
 * {@code 1.1} and {@code 1.2}, an earlier minor of its major, and refuses {@code 1.3}, a later minor, and {@code 2},
 * another major, at the uses line.
 */
class ModelFeaturesTest {

    static final String TEXT = """
            specification versions "versions" {
              uses api 1, sign %s
              topic "versions"

              get list "http://localhost/list" {
              }
            }
            """;

    static List<Diagnostic> check(String version) {
        QueryLanguages languages = QueryLanguages.installed();
        FunctionProviders functions = FunctionProviders.of(List.of(TextTableTest.sign(new FeatureVersion(1, 2))));
        return ModelFeatures.check(TextModels.read(TEXT.formatted(version)), TestFeatures.of(languages, functions));
    }

    @Test
    void thatAnEarlierMinorOfTheMajorIsRead() {
        for (String version : List.of("1", "1.0", "1.1", "1.2")) {
            assertEquals(List.of(), check(version), version);
        }
    }

    @Test
    void thatALaterMinorOrAnotherMajorIsRefused() {
        for (String version : List.of("1.3", "2")) {
            List<Diagnostic> diagnostics = check(version);
            assertEquals(1, diagnostics.size(), diagnostics::toString);
            assertEquals(SpecCodes.UNKNOWN_VERSION, diagnostics.getFirst().code());
            assertEquals("uses[sign]", diagnostics.getFirst().field());
            assertEquals("dc has sign 1.2, which does not read sign " + version + ": a version reads a text of its"
                    + " major, written for its minor or an earlier one", diagnostics.getFirst().message());
        }
    }
}
