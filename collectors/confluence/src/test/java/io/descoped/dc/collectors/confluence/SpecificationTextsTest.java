package io.descoped.dc.collectors.confluence;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.dsl.FormatResult;
import io.descoped.dc.dsl.SpecificationFormatter;
import io.descoped.dc.dsl.model.PrintResult;
import io.descoped.dc.dsl.model.SpecificationPrinter;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The texts of the collector, held as the language's tests hold those of {@code examples/specs}: each is in the
 * formatter's layout, and its model prints to a text that reads back to the same model.
 */
class SpecificationTextsTest {

    @TestFactory
    Stream<DynamicTest> eachTextIsFormattedAndPrintsBackToItsModel() throws IOException {
        List<Path> texts;
        try (Stream<Path> files = Files.list(Path.of("specs"))) {
            texts = files.filter(file -> file.toString().endsWith(".dc")).sorted().toList();
        }
        assertFalse(texts.isEmpty(), "no text in specs");
        return texts.stream().map(file -> DynamicTest.dynamicTest(file.getFileName().toString(), () -> {
            String name = file.getFileName().toString();
            String text = Files.readString(file);
            FormatResult formatted = SpecificationFormatter.format(name, text);
            assertEquals(List.of(), formatted.diagnostics());
            assertEquals(text, formatted.text(), name + " is not in the formatter's layout");
            Specification model = Specifications.read(name, text);
            PrintResult printed = SpecificationPrinter.print(model);
            assertEquals(List.of(), printed.diagnostics());
            assertEquals(model, Specifications.read(name, printed.text()));
        }));
    }

    // the two texts of the Confluence collector are one text with two logins: what is left when each login's lines are
    // taken out is the same, so that a change to a listing cannot be made in one and left out of the other
    @Test
    void theTwoTextsDifferInTheirLoginOnly() throws IOException {
        List<String> oauth = new ArrayList<>();
        boolean inLogin = false;
        for (String line : Files.readAllLines(Path.of("specs/confluence-spec.dc"))) {
            if (line.equals("  auth atlassian oauth {")) {
                inLogin = true;
            } else if (inLogin) {
                inLogin = !line.equals("  }");
            } else if (!line.startsWith("specification ") && !line.startsWith("  uses ") && !line.equals("    auth atlassian")) {
                oauth.add(line);
            }
        }
        List<String> token = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of("specs/confluence-token-spec.dc"))) {
            if (!line.startsWith("specification ") && !line.startsWith("  uses ")
                    && !line.startsWith("  // the service account's scoped API token")
                    && !line.startsWith("  parameter token = ") && !line.startsWith("    header Authorization = ")) {
                token.add(line);
            }
        }
        assertEquals(withoutRepeatedBlanks(oauth), withoutRepeatedBlanks(token));
    }

    private static List<String> withoutRepeatedBlanks(List<String> lines) {
        List<String> kept = new ArrayList<>();
        for (String line : lines) {
            if (!line.isEmpty() || kept.isEmpty() || !kept.get(kept.size() - 1).isEmpty()) {
                kept.add(line);
            }
        }
        return kept;
    }
}
