package io.descoped.dc.dsl.language;

import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;

import java.util.List;

/**
 * The codes of the diagnostics about the grammar that {@code SpecificationParser} gives
 * ({@link SyntaxDiagnostic#code()}): each names what is wrong in the text. The parser gives the codes of conformance
 * too, {@link io.descoped.dc.dsl.language.SpecCodes}.
 */
public final class SyntaxCodes {

    /**
     * A character that starts no token, such as <code>#</code>, or a <code>$</code> outside a string.
     */
    public static final String UNEXPECTED_CHARACTER = "syntax.unexpected-character";

    /**
     * A string whose closing <code>"</code> is missing before the end of its line.
     */
    public static final String UNCLOSED_STRING = "syntax.unclosed-string";

    /**
     * A raw literal (a query) whose closing <code>'</code> is missing before the end of its line.
     */
    public static final String UNCLOSED_LITERAL = "syntax.unclosed-literal";

    /**
     * A backslash in a string that is not one of the escapes <code>\"</code>, <code>\\</code>, <code>\$</code>,
     * <code>\n</code>, <code>\r</code> and <code>\t</code>.
     */
    public static final String UNKNOWN_ESCAPE = "syntax.unknown-escape";

    /**
     * A duration whose unit is not <code>ms</code>, <code>s</code>, <code>m</code> or <code>h</code>.
     */
    public static final String UNKNOWN_UNIT = "syntax.unknown-unit";

    /**
     * A whole number larger than a {@code long} holds.
     */
    public static final String NUMBER_TOO_LARGE = "syntax.number-too-large";

    /**
     * Something else stands where the grammar expects a word, a name, a value or a sign.
     */
    public static final String EXPECTED = "syntax.expected";

    /**
     * A <code>${</code> in a string that does not hold one name, or one call of a function, and its <code>}</code>:
     * <code>${name}</code> or <code>${provider.function(argument, ...)}</code>, whose arguments are names, raw
     * literals, whole numbers, <code>true</code>, <code>false</code> and settings, each after a <code>,</code> and
     * spaces.
     */
    public static final String PLACEHOLDER = "syntax.placeholder";

    /**
     * A name written as a string that holds a placeholder: such a name (of a header, a claim, a part or an entry of
     * a store's state) is plain text, and a <code>$</code> before <code>{</code> in it is written <code>\$</code>.
     */
    public static final String PLACEHOLDER_IN_NAME = "syntax.placeholder-in-name";

    /**
     * A name written as a string that is empty or holds a control character, also one written as an escape.
     */
    public static final String INVALID_NAME = "syntax.invalid-name";

    /**
     * A block whose closing <code>}</code> is missing: reported where the next function or the end of the file starts.
     */
    public static final String UNCLOSED_BLOCK = "syntax.unclosed-block";

    /**
     * A line in the wrong order: a line of a later section of its block before a line of an earlier one, such as a
     * header after the first function, a request line after a step, or a line of a feed out of the order request
     * lines, start, steps, next, stop. The line is read all the same.
     */
    public static final String OUT_OF_ORDER = "syntax.out-of-order";

    /**
     * A block without a line it must have, such as a specification without a topic or a feed without a next, or
     * without any word of the group it has one of at least, such as a specification without a function.
     */
    public static final String MISSING = "syntax.missing";

    /**
     * A second line of a word that stands once in its block, such as a second topic, a second body of a request or a
     * second start of a feed. It is reported at the second.
     */
    public static final String REPEATED = "syntax.repeated";

    /**
     * Two lines of a block that may not stand together: a body and a part of one request. It is reported at the
     * later one.
     */
    public static final String EXCLUDED = "syntax.excluded";

    /**
     * A word kept for a later version of the language, where a statement is expected.
     */
    public static final String NOT_YET_SUPPORTED = "syntax.not-yet-supported";

    /**
     * A second specification in the file.
     */
    public static final String SECOND_SPECIFICATION = "syntax.second-specification";

    /**
     * Text after the closing <code>}</code> of the specification.
     */
    public static final String AFTER_END = "syntax.after-end";

    /**
     * Items and each blocks nested in one another deeper than the limit, {@code SpecificationParser.MAX_NESTING}.
     */
    public static final String TOO_DEEP = "syntax.too-deep";

    /**
     * The last diagnostic of a text with more mistakes than the limit, {@code SpecificationParser.MAX_DIAGNOSTICS}:
     * the rest are not reported.
     */
    public static final String TOO_MANY_MISTAKES = "syntax.too-many-mistakes";

    /**
     * Every code, in the order above.
     */
    public static final List<String> ALL = List.of(UNEXPECTED_CHARACTER, UNCLOSED_STRING, UNCLOSED_LITERAL,
            UNKNOWN_ESCAPE, UNKNOWN_UNIT, NUMBER_TOO_LARGE, EXPECTED, PLACEHOLDER, PLACEHOLDER_IN_NAME, INVALID_NAME,
            UNCLOSED_BLOCK, OUT_OF_ORDER, MISSING, REPEATED, EXCLUDED, NOT_YET_SUPPORTED, SECOND_SPECIFICATION,
            AFTER_END, TOO_DEEP, TOO_MANY_MISTAKES);

    private SyntaxCodes() {
    }
}
