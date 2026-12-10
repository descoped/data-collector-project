package io.descoped.dc.dsl;

import io.descoped.dc.dsl.core.Printer;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.syntax.SpecificationFile;

import java.util.List;
import java.util.Objects;

/**
 * Prints a specification in the one layout of the text language. The layout does not depend on how the text was laid
 * out: the same tokens give the same text. Every comment is kept, and a blank line where the author wrote one or more
 * between two statements. The rules are in {@code docs/language/core.md}, section "Formatting".
 * <p>
 * It has no options. It formats only a text without mistakes, in time linear in the length of the text, and its
 * recursion is no deeper than the {@value SpecificationParser#MAX_NESTING} nested blocks the parser allows.
 */
public final class SpecificationFormatter {

    private SpecificationFormatter() {
    }

    /**
     * Reads a text in the language of the built-in features and prints it in the layout. A text with a mistake is not formatted: the result has its mistakes
     * and no text.
     *
     * @param file the name of the file the text comes from, which each diagnostic names
     * @param text the text
     * @return the formatted text, or the mistakes
     * @throws NullPointerException if the file or the text is {@code null}
     */
    public static FormatResult format(String file, String text) {
        return format(file, text, BuiltIn.LANGUAGE);
    }

    /**
     * Reads a text in a language ({@link SpecificationParser#parse(String, String, Language)}) and prints it in the
     * layout. A text with a mistake is not formatted: the result has its mistakes and no text.
     *
     * @param file     the name of the file the text comes from, which each diagnostic names
     * @param text     the text
     * @param language the language
     * @return the formatted text, or the mistakes
     * @throws NullPointerException     if the file, the text or the language is {@code null}
     * @throws IllegalArgumentException if the parser cannot read the language
     */
    public static FormatResult format(String file, String text, Language language) {
        ParseResult result = SpecificationParser.parse(file, text, language);
        if (result.hasErrors()) {
            return new FormatResult(null, result.diagnostics());
        }
        return new FormatResult(Printer.print(result.tree(), BuiltIn.printings()), List.of());
    }

    /**
     * Prints a syntax tree in the layout. The tree must be one that {@link SpecificationParser} gave for a text
     * without mistakes, or one built to the same rules: every part the grammar requires is there, names, strings, raw
     * literals, numbers and durations are written as the parser keeps them, and items and each blocks
     * are nested at most {@value SpecificationParser#MAX_NESTING} deep. Its spans are not read. The text it gives
     * reads back to the same tree, but for the spans, and for the blank lines and the places of comments that the
     * layout decides.
     *
     * @param tree the syntax tree of a text without mistakes
     * @return the formatted text
     * @throws NullPointerException     if the tree is {@code null}
     * @throws IllegalArgumentException if the tree lacks a part the grammar requires, such as the URL of a request,
     *                                  or nests its blocks deeper than {@value SpecificationParser#MAX_NESTING}
     */
    public static String format(SpecificationFile tree) {
        Objects.requireNonNull(tree, "tree");
        return Printer.print(tree, BuiltIn.printings());
    }
}
