package io.descoped.dc.dsl;

import io.descoped.dc.dsl.syntax.SpecificationFile;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * What every valid text of the tests must hold when it is formatted ({@link Texts#valid} checks it for each): the
 * formatted text reads back without mistakes, to the same tree but for what {@link SyntaxDump#shape} leaves out, with
 * the same tokens and the same comments in the same order, and formatting it again gives it unchanged.
 */
final class FormatCheck {

    private static final String COMMENT = "//";

    private FormatCheck() {
    }

    /** Formats the tree of a valid text, checks the formatted text, and gives it. */
    static String assertFormats(String text, SpecificationFile tree) {
        String formatted = SpecificationFormatter.format(tree);
        ParseResult again = SpecificationParser.parse("formatted.dc", formatted);
        if (again.hasErrors()) {
            fail("the formatted text has mistakes:\n" + Texts.diagnostics(again) + "\n" + formatted);
        }
        assertEquals(SyntaxDump.shape(tree), SyntaxDump.shape(again.tree()), formatted);
        assertEquals(tokens(text), tokens(formatted));
        assertEquals(comments(text), comments(formatted));
        assertEquals(formatted, SpecificationFormatter.format(again.tree()), "formatting twice differs");
        return formatted;
    }

    /** The tokens of a text, in order, without its comments. */
    static List<String> tokens(String text) {
        return TokenWalk.lex(text).stream().filter(token -> !token.startsWith(COMMENT)).toList();
    }

    /** The comments of a text, in order, without the white space at their end. */
    static List<String> comments(String text) {
        return TokenWalk.lex(text).stream().filter(token -> token.startsWith(COMMENT)).map(String::stripTrailing)
                .toList();
    }
}
