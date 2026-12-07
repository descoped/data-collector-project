package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.SpecificationDump;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The 16 documents of the language's design, the example specifications, read where they are: each reads with no
 * diagnostic, and the dump of its model ({@link SpecificationDump}) is the golden file
 * {@code src/test/resources/model/<name>.txt}. The models of two of them were built by hand in data-collector-api, line
 * by line from the same documents; the reader gives exactly those.
 */
class DocumentsTest {

    private static final Path MODEL = Texts.RESOURCES.resolve("model");
    private static final String TXT = ".txt";

    @Test
    void thereAreSixteenDocuments() {
        assertEquals(16, Texts.documents().size());
    }

    @TestFactory
    Stream<DynamicTest> everyDocumentReadsWithNoDiagnosticAsItsGoldenModel() {
        return Texts.documents().stream().map(document -> DynamicTest.dynamicTest(Texts.name(document), () -> {
            ReadResult result = Texts.valid(Texts.read(document));
            Texts.assertGolden(SpecificationDump.dump(result.specification()),
                    MODEL.resolve(Texts.name(document) + TXT));
        }));
    }

    @TestFactory
    Stream<DynamicTest> theModelsBuiltByHandAreTheModelsRead() {
        return Stream.of("enhetsregisteret-test-spec", "altinn3-test-spec").map(name ->
                DynamicTest.dynamicTest(name, () -> {
                    ReadResult result = Texts.valid(Texts.read(Texts.EXAMPLES.resolve(name + ".dc")));
                    assertEquals(Texts.read(Texts.PAGE_MODEL.resolve(name + TXT)),
                            SpecificationDump.dump(result.specification()));
                }));
    }

    @Test
    void theGoldenModelsAreTheDocuments() {
        List<String> models = Texts.files(MODEL, TXT).stream().map(Texts::name).toList();
        assertEquals(Texts.documents().stream().map(Texts::name).toList(), models);
    }
}
