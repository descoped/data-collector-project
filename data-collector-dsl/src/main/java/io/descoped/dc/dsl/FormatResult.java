package io.descoped.dc.dsl;

import io.descoped.dc.dsl.language.SyntaxCodes;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;

import java.util.List;

/**
 * What {@link SpecificationFormatter} made of a text: the formatted text, or, when the text has mistakes, the mistakes
 * and no text. A text with a mistake is never formatted, since its tree can lack parts and printing it would lose what
 * the author wrote.
 *
 * @param text        the formatted text, or {@code null} when the text has mistakes
 * @param diagnostics the mistakes, in the order of the text, each with a code of {@link SyntaxCodes}; empty when there
 *                    is a formatted text
 */
public record FormatResult(String text, List<SyntaxDiagnostic> diagnostics) {

    /**
     * Creates the result; the list is copied.
     *
     * @param text        the formatted text, or {@code null}
     * @param diagnostics the mistakes
     * @throws IllegalArgumentException if there is both a text and a mistake, or neither
     */
    public FormatResult {
        diagnostics = List.copyOf(diagnostics);
        if ((text == null) == diagnostics.isEmpty()) {
            throw new IllegalArgumentException("a format result has either a text or mistakes");
        }
    }

    /**
     * Whether the text has a mistake, so that it was not formatted.
     *
     * @return {@code true} when there is a diagnostic and no text
     */
    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }
}
