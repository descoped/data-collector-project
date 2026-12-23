package io.descoped.dc.testkit;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.FormatResult;
import io.descoped.dc.dsl.SpecificationFormatter;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.model.PrintResult;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationPrinter;
import io.descoped.dc.dsl.model.SpecificationReader;
import org.junit.jupiter.api.DynamicTest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The texts of specifications a module keeps, such as a collector's {@code specs}, held to what dc's own examples are
 * held to: each is in the formatter's layout, reads without an error, prints to a text that reads back to the same
 * model, and passes dc's check of a model ({@code SpecificationCheck}), as the server checks a task's text. Each is read
 * in the language of the features dc has, those of the plug-ins on the test's path among them.
 * <pre>{@code
 * class SpecificationTextsTest {
 *
 *     @TestFactory
 *     Stream<DynamicTest> eachTextIsHeld() {
 *         return SpecificationTexts.eachIn(Path.of("specs"));
 *     }
 * }
 * }</pre>
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only adds
 * to it.
 */
public final class SpecificationTexts {

    private static final String DC = ".dc";

    private SpecificationTexts() {
    }

    /**
     * Holds the text of one file, and gives its model.
     *
     * @param file the file, such as {@code specs/events-spec.dc}
     * @return the model of the text
     */
    public static Specification assertHeld(Path file) {
        String text;
        try {
            text = Files.readString(Objects.requireNonNull(file, "file"));
        } catch (IOException e) {
            throw new UncheckedIOException("The specification " + file + " cannot be read", e);
        }
        return assertHeld(file.getFileName().toString(), text);
    }

    /**
     * Holds a text, and gives its model.
     *
     * @param name the text's name, for its diagnostics, such as {@code events-spec.dc}
     * @param text the text
     * @return the model of the text
     */
    public static Specification assertHeld(String name, String text) {
        Language language = SpecificationCheck.language();
        FormatResult formatted = SpecificationFormatter.format(name, text, language);
        assertEquals(List.of(), formatted.diagnostics(), () -> name + " has diagnostics");
        assertEquals(text, formatted.text(), () -> name + " is not in the formatter's layout");
        Specification model = read(name, text, language);
        PrintResult printed = SpecificationPrinter.print(model, language);
        assertEquals(List.of(), printed.diagnostics(), () -> name + " does not print");
        assertEquals(model, read(name, printed.text(), language), () -> name + " does not print to its model");
        SpecificationCheck check = SpecificationCheck.of(model);
        if (check.hasErrors()) {
            fail(name + " fails dc's validation: " + check.diagnostics());
        }
        return model;
    }

    /**
     * A test of each text of a folder, its files that end in {@code .dc} in the order of their names, which holds it
     * ({@link #assertHeld(Path)}): what a {@code @TestFactory} gives. A folder without one fails.
     *
     * @param folder the folder, such as {@code specs}
     * @return the tests, each named by its file
     */
    public static Stream<DynamicTest> eachIn(Path folder) {
        List<Path> texts;
        try (Stream<Path> files = Files.list(Objects.requireNonNull(folder, "folder"))) {
            texts = files.filter(file -> file.getFileName().toString().endsWith(DC) && Files.isRegularFile(file))
                    .sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("The folder " + folder + " cannot be read", e);
        }
        assertFalse(texts.isEmpty(), () -> "no specification in " + folder);
        return texts.stream().map(file -> DynamicTest.dynamicTest(file.getFileName().toString(),
                () -> assertHeld(file)));
    }

    private static Specification read(String name, String text, Language language) {
        ReadResult read = SpecificationReader.read(name, text, language);
        if (read.hasErrors()) {
            fail(name + " has diagnostics: " + read.diagnostics());
        }
        return read.specification();
    }
}
