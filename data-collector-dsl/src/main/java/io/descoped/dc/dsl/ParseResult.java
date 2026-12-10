package io.descoped.dc.dsl;

import io.descoped.dc.dsl.language.SyntaxCodes;
import io.descoped.dc.dsl.syntax.SpecificationFile;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;

import java.util.List;

/**
 * What {@link SpecificationParser} read from a text: the syntax tree, as much of it as could be read, and the
 * mistakes in the text.
 *
 * @param tree        the syntax tree; after a mistake, a node may lack a part the grammar requires
 * @param diagnostics the mistakes, in the order of the text, each with a code of {@link SyntaxCodes}; empty when the
 *                    text is a specification
 */
public record ParseResult(SpecificationFile tree, List<SyntaxDiagnostic> diagnostics) {

    /**
     * Creates the result; the list is copied.
     *
     * @param tree        the syntax tree
     * @param diagnostics the mistakes
     */
    public ParseResult {
        diagnostics = List.copyOf(diagnostics);
    }

    /**
     * Whether the text has a mistake.
     *
     * @return {@code true} when there is a diagnostic
     */
    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }
}
