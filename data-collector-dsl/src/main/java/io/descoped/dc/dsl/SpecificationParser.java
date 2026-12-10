package io.descoped.dc.dsl;

import io.descoped.dc.dsl.core.Lexer;
import io.descoped.dc.dsl.core.Parser;
import io.descoped.dc.dsl.core.Reporter;
import io.descoped.dc.dsl.language.Language;

import java.util.Objects;

/**
 * Reads a specification written in the text language into its syntax tree, and reports the mistakes in the text.
 * <p>
 * It never throws for a mistake in the text, whatever the text is: it reports it, goes on, and gives as much of the
 * tree as it could read. It reads the text once, in time linear in its length, with no recursion that the text can
 * make deeper than {@value #MAX_NESTING} nested blocks, and reports at most {@value #MAX_DIAGNOSTICS} mistakes and
 * then one that says the rest are not reported. A message never shows the text of a string or a raw literal,
 * since a specification may hold a secret there: such a token is named by its kind. A word, a name, a
 * number or a sign is shown, at most 40 characters of it.
 */
public final class SpecificationParser {

    /**
     * The most items and each blocks that can be nested in one another.
     */
    public static final int MAX_NESTING = Parser.MAX_NESTING;

    /**
     * The most mistakes reported for one text, before the one that says the rest are not reported.
     */
    public static final int MAX_DIAGNOSTICS = Reporter.MAX_DIAGNOSTICS;

    private SpecificationParser() {
    }

    /**
     * Reads a text in the language of the built-in features, {@link BuiltIn#LANGUAGE}.
     *
     * @param file the name of the file the text comes from, which each diagnostic names
     * @param text the text
     * @return the syntax tree and the mistakes
     * @throws NullPointerException if the file or the text is {@code null}
     */
    public static ParseResult parse(String file, String text) {
        return parse(file, text, BuiltIn.LANGUAGE);
    }

    /**
     * Reads a text in a language: the built-in features and the features an application has besides them, such as
     * its query languages, providers of functions and of signers, and fetchers. A feature the language does not have
     * is read as the built-in language reads it.
     *
     * @param file     the name of the file the text comes from, which each diagnostic names
     * @param text     the text
     * @param language the language: the core, the built-in domains as {@link BuiltIn#LANGUAGE} has them, and features
     *                 of the other kinds
     * @return the syntax tree and the mistakes
     * @throws NullPointerException     if the file, the text or the language is {@code null}
     * @throws IllegalArgumentException if the language has no core, or a domain that is not built in
     */
    public static ParseResult parse(String file, String text, Language language) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(text, "text");
        Reporter reporter = new Reporter(file);
        Parser parser = new Parser(new Lexer(text, reporter), reporter, text.length(), BuiltIn.readable(language),
                BuiltIn::grammars);
        return new ParseResult(parser.file(), reporter.diagnostics());
    }
}
