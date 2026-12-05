package io.descoped.dc.dsl.model;

import java.util.List;

/**
 * The codes of the diagnostics that {@link SpecificationPrinter} gives for a model that the text cannot say. Each
 * names what the text has no way to write; a model that prints reads back as itself.
 */
public final class PrintCodes {

    /**
     * A name or an id that is not a name of the language where the text writes a word, or a word that the grammar
     * reads as something else in its place: the query languages <code>body</code>, <code>json-items</code> and
     * <code>xml-items</code>, which are terms of a query. And a name of a header, a claim, a part or an entry of a
     * store's state, which the text may write as a string, that holds a control character, which such a string
     * cannot hold.
     */
    public static final String NOT_A_NAME = "print.not-a-name";

    /**
     * A line break in a text written as a raw literal (the text of a query) or as an expression, also an expression
     * of a template: neither can hold one. A string holds a line break as the escape <code>\n</code>.
     */
    public static final String LINE_BREAK = "print.line-break";

    /**
     * An expression that the lexer would not read back as itself: its braces do not balance, or a quote in it is not
     * closed. In a template, a <code>${</code> whose expression does not close.
     */
    public static final String UNBALANCED_EXPRESSION = "print.unbalanced-expression";

    /**
     * A text that the lexer would not read back as itself from a string, or from a raw literal for a reason other
     * than a line break. No text has such a reason today; the code keeps the printer from giving a wrong text should
     * the lexer change.
     */
    public static final String NOT_WRITABLE = "print.not-writable";

    /**
     * A duration that no unit of the language (<code>ms</code>, <code>s</code>, <code>m</code>, <code>h</code>)
     * gives in a whole number: a part of a millisecond.
     */
    public static final String INEXACT_DURATION = "print.inexact-duration";

    /**
     * A number larger than the language writes: a duration in milliseconds, its only exact unit, past the largest
     * {@code long}.
     */
    public static final String OUT_OF_RANGE = "print.out-of-range";

    /**
     * A multipart body without a part: the text writes a multipart body as its <code>part</code> lines.
     */
    public static final String EMPTY_MULTIPART = "print.empty-multipart";

    /**
     * A specification without a function: the text has at least one.
     */
    public static final String NO_FUNCTION = "print.no-function";

    /**
     * A start that is not a function of the specification: the text starts at its first function.
     */
    public static final String UNKNOWN_START = "print.unknown-start";

    /**
     * Two identities with the same id.
     */
    public static final String DUPLICATE_IDENTITY = "print.duplicate-identity";

    /**
     * Two <code>Next</code> steps of one function, or of one login, with the same name.
     */
    public static final String DUPLICATE_NEXT = "print.duplicate-next";

    /**
     * Two logins with the same id.
     */
    public static final String DUPLICATE_AUTH = "print.duplicate-auth";

    /**
     * <code>Items</code> and <code>Each</code> steps nested in one another deeper than the parser reads, 64.
     */
    public static final String TOO_DEEP = "print.too-deep";

    /**
     * Every code, in the order above.
     */
    public static final List<String> ALL = List.of(NOT_A_NAME, LINE_BREAK, UNBALANCED_EXPRESSION, NOT_WRITABLE,
            INEXACT_DURATION, OUT_OF_RANGE, EMPTY_MULTIPART, NO_FUNCTION, UNKNOWN_START, DUPLICATE_IDENTITY, DUPLICATE_NEXT, DUPLICATE_AUTH,
            TOO_DEEP);

    private PrintCodes() {
    }
}
