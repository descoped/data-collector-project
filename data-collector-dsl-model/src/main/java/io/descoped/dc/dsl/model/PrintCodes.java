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
     * A line break in a text written as a raw literal: the text of a query, a setting's name, or a text argument of a
     * call, also of a call in a template. A string holds a line break as the escape <code>\n</code>.
     */
    public static final String LINE_BREAK = "print.line-break";

    /**
     * A text that the lexer would not read back as itself from a string, or from a raw literal for a reason other
     * than a line break; and a call as the URL of a request of a login, where the text reads a method word and a name
     * as a function: the URL is written as a string there, <code>"${provider.function(...)}"</code>.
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
     * Two <code>next</code> values of one login with the same name.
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
     * A feature the model uses that its {@code uses} does not name: {@code api}, which every specification uses, a
     * query language of a query, or a provider of a call; or the core named, which the text never names. The text
     * would be refused at the word.
     */
    public static final String NOT_IN_USES = "print.not-in-uses";

    /**
     * One status twice in the <code>busy when status</code> or the <code>blocked when status</code> of a block of
     * limits: the text names each status once in each.
     */
    public static final String DUPLICATE_LIMIT = "print.duplicate-limit";

    /**
     * A connector the language does not have, or a line of a connector that its words cannot write: a line that is
     * not a word of its block, a field, a mark or a block of lines its word's parts do not have, a slot without its
     * field or with a field of another kind, or lines that break the rules of their block (a required word left out,
     * a word that stands once written twice, the order of the sections, a word with one it excludes, none of the
     * group the block has one of).
     */
    public static final String NOT_IN_GRAMMAR = "print.not-in-grammar";

    /**
     * A note ({@link PrintNotes}) with a line end (CR, LF, U+2028, U+2029) or another character that does not show: a
     * note is lines of a comment, and can never add a statement.
     */
    public static final String NOTE_LINE = "print.note-line";

    /**
     * A note at a place the model does not have: a parameter, a login, a function, a step or a line it lacks.
     */
    public static final String NOTE_PLACE = "print.note-place";

    /**
     * Every code, in the order above.
     */
    public static final List<String> ALL = List.of(NOT_A_NAME, LINE_BREAK, NOT_WRITABLE, INEXACT_DURATION,
            OUT_OF_RANGE, EMPTY_MULTIPART, NO_FUNCTION, UNKNOWN_START, DUPLICATE_NEXT,
            DUPLICATE_AUTH, TOO_DEEP, NOT_IN_USES, DUPLICATE_LIMIT, NOT_IN_GRAMMAR, NOTE_LINE, NOTE_PLACE);

    private PrintCodes() {
    }
}
