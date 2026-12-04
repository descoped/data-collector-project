package io.descoped.dc.core.lower;

import io.descoped.dc.api.ModelDump;
import io.descoped.dc.core.SpecificationSource;
import io.descoped.dc.test.stream.StreamSnapshot;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Dump for dump: each of the 15 example specifications, read into the model and lowered, dumps ({@link ModelDump}) as
 * its golden file in {@code src/test/resources/lowering}. Run with {@code -Dgolden.update=true} to rewrite the golden
 * files after a deliberate change, and read their diff.
 */
class ExampleLoweringTest {

    static final Path GOLDEN = Path.of("src/test/resources/lowering");

    static String name(Path document) {
        String file = document.getFileName().toString();
        return file.substring(0, file.length() - ".dc".length());
    }

    @Test
    void thereAreFifteenExamples() {
        assertEquals(15, SpecificationSource.documents().size());
    }

    @TestFactory
    Stream<DynamicTest> eachExampleLowersToItsGoldenDump() {
        return SpecificationSource.documents().stream().map(document -> DynamicTest.dynamicTest(name(document),
                () -> StreamSnapshot.assertGolden(ModelDump.dump(SpecificationSource.lowered(document)),
                        GOLDEN.resolve(name(document) + ".txt"))));
    }

    @Test
    void everyGoldenDumpIsOfAnExample() {
        List<String> examples = SpecificationSource.documents().stream().map(ExampleLoweringTest::name).sorted().toList();
        try (Stream<Path> files = Files.list(GOLDEN)) {
            assertEquals(examples, files.map(file -> file.getFileName().toString().replace(".txt", "")).sorted().toList());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // lowering holds nothing back: the same model lowered twice dumps the same. Today's nodes are records whose
    // lists and maps cannot be changed, so two lowerings share nothing that can change
    @TestFactory
    Stream<DynamicTest> theSameModelLowersTheSameTwice() {
        return SpecificationSource.documents().stream().map(document -> DynamicTest.dynamicTest(name(document), () -> {
            var model = SpecificationSource.model(document);
            assertEquals(ModelDump.dump(Lowering.lower(model).orElseThrow()),
                    ModelDump.dump(Lowering.lower(model).orElseThrow()));
        }));
    }
}
