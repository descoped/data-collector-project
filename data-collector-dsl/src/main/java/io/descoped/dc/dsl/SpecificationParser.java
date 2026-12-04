package io.descoped.dc.dsl;

import java.util.Objects;

/**
 * Reads a specification written in the text language into its syntax tree, and reports the mistakes in the text.
 * <p>
 * It never throws for a mistake in the text, whatever the text is: it reports it, goes on, and gives as much of the
 * tree as it could read. It reads the text once, in time linear in its length, with no recursion that the text can
 * make deeper than {@value #MAX_NESTING} nested blocks, and reports at most {@value #MAX_DIAGNOSTICS} mistakes and
 * then one that says the rest are not reported. A message never shows the text of a string, a raw literal or an
 * expression, since a specification may hold a secret there: such a token is named by its kind. A word, a name, a
 * number or a sign is shown, at most 40 characters of it.
 */
public final class SpecificationParser {

    /**
     * The most items and each blocks that can be nested in one another.
     */
    public static final int MAX_NESTING = 64;

    /**
     * The most mistakes reported for one text, before the one that says the rest are not reported.
     */
    public static final int MAX_DIAGNOSTICS = 100;

    private SpecificationParser() {
    }

    /**
     * Reads a text.
     *
     * @param file the name of the file the text comes from, for the origin of each diagnostic
     * @param text the text
     * @return the syntax tree and the mistakes
     * @throws NullPointerException if the file or the text is {@code null}
     */
    public static ParseResult parse(String file, String text) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(text, "text");
        Reporter reporter = new Reporter(file);
        Parser parser = new Parser(new Lexer(text, reporter), reporter, text.length());
        return new ParseResult(parser.file(), reporter.diagnostics());
    }
}
