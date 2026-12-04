package io.descoped.dc.core.lower;

import io.descoped.dc.api.ModelDump;
import io.descoped.dc.core.SpecificationSource;
import io.descoped.dc.dsl.model.SpecificationReader;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Dump for dump: each of the 15 documents, read into the model and lowered, dumps as its JSON example does
 * ({@link ModelDump}, against the golden dumps of data-collector-api, read where that module keeps them). Two things
 * are made alike on both sides before they are compared, each for its reason:
 * <ul>
 *   <li>{@link #withoutFailedCodes(String)}: the {@code failed} list of a status validation. The model has no such
 *       list (B33): it does nothing in the engine, which refuses every code that is not a success the same way;</li>
 *   <li>{@link #withSuccessCodesInOrder(String)}: the order of the success codes of a status validation. The engine
 *       looks a code up in them, so their order means nothing; altinn3's JSON writes 200, 500, 404 where its text
 *       writes 200, 404, 500.</li>
 * </ul>
 */
class ExampleLoweringTest {

    static final Path GOLDEN = Path.of("../data-collector-api/src/test/resources/model");
    private static final Pattern FAILED = Pattern.compile("(?m)^(\\s*)failed \\[.*]$");
    private static final String SUCCESS = "success";

    static List<Path> documents() {
        try (Stream<Path> files = Files.list(SpecificationSource.DOCUMENTS)) {
            return files.filter(file -> file.toString().endsWith(".dc")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String name(Path document) {
        String file = document.getFileName().toString();
        return file.substring(0, file.length() - ".dc".length());
    }

    @Test
    void thereAreFifteenDocuments() {
        assertEquals(15, documents().size());
    }

    @TestFactory
    Stream<DynamicTest> eachDocumentLowersToTheNodesOfItsJsonExample() {
        return documents().stream().map(document -> DynamicTest.dynamicTest(name(document), () -> {
            String expected = Files.readString(GOLDEN.resolve(name(document) + ".txt"));
            String actual = ModelDump.dump(SpecificationSource.lowered(document));
            assertEquals(normalised(expected), normalised(actual));
        }));
    }

    // lowering holds nothing back: the same model lowered twice dumps the same. Today's nodes are records whose
    // lists and maps cannot be changed, so two lowerings share nothing that can change
    @TestFactory
    Stream<DynamicTest> theSameModelLowersTheSameTwice() {
        return documents().stream().map(document -> DynamicTest.dynamicTest(name(document), () -> {
            var model = SpecificationReader.read(name(document), Files.readString(document)).specification();
            assertEquals(ModelDump.dump(Lowering.lower(model).orElseThrow()),
                    ModelDump.dump(Lowering.lower(model).orElseThrow()));
        }));
    }

    static String normalised(String dump) {
        return withSuccessCodesInOrder(withoutFailedCodes(dump));
    }

    // B33: the model has no failed list
    static String withoutFailedCodes(String dump) {
        return FAILED.matcher(dump).replaceAll("$1failed []");
    }

    // the success codes of each status validation, each with the lines under it, sorted by code
    static String withSuccessCodesInOrder(String dump) {
        List<String> lines = dump.lines().toList();
        StringBuilder text = new StringBuilder();
        int i = 0;
        while (i < lines.size()) {
            String line = lines.get(i++);
            text.append(line).append('\n');
            if (line.strip().equals(SUCCESS)) {
                int depth = indent(line);
                List<List<String>> codes = new ArrayList<>();
                while (i < lines.size() && indent(lines.get(i)) > depth) {
                    if (indent(lines.get(i)) == depth + 2) {
                        codes.add(new ArrayList<>());
                    }
                    codes.getLast().add(lines.get(i++));
                }
                codes.stream().sorted(Comparator.comparing(code -> code.getFirst().strip()))
                        .forEach(code -> code.forEach(codeLine -> text.append(codeLine).append('\n')));
            }
        }
        return text.toString();
    }

    private static int indent(String line) {
        return line.length() - line.stripLeading().length();
    }
}
