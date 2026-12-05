package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.Expression;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.StringPart;
import io.descoped.dc.dsl.syntax.TextPart;

/**
 * Values: a string is a {@link Template}, its parts joined, the text as cooked and each expression as
 * <code>${source}</code>; an expression alone is an {@link io.descoped.dc.api.model.Expression}; a whole number and
 * <code>true</code> or <code>false</code> are a {@link Literal} of a {@code Long} or a {@code Boolean}. A string where the
 * model holds plain text is its text, without an expression.
 */
final class ValueReader {

    private static final String EXPRESSION_START = "${";
    // what a field the model needs a name in takes after a diagnostic, so that the reading goes on
    private static final String STAND_IN = "-";

    private ValueReader() {
    }

    static Value value(Reading reading, io.descoped.dc.dsl.syntax.Value value) {
        return switch (value) {
            case StringLiteral string -> template(reading, string);
            case Expression expression -> new io.descoped.dc.api.model.Expression(expression.source());
            case IntegerLiteral number -> new Literal(number.value());
            case BooleanLiteral bool -> new Literal(bool.value());
        };
    }

    static Template template(Reading reading, StringLiteral string) {
        StringBuilder text = new StringBuilder();
        for (StringPart part : string.parts()) {
            switch (part) {
                case TextPart textPart -> {
                    // the lexer gives the text between two expressions as one part, so an escaped '${' is never
                    // split over two parts
                    if (textPart.text().contains(EXPRESSION_START)) {
                        reading.report(ModelCodes.ESCAPED_EXPRESSION, textPart.span(), "a string holds an escaped"
                                + " '${', which a template cannot hold yet");
                    }
                    text.append(textPart.text());
                }
                case Expression expression -> text.append(EXPRESSION_START).append(expression.source()).append('}');
            }
        }
        return new Template(text.toString());
    }

    /**
     * The text of a string where the model holds plain text, which may be empty.
     *
     * @param what what the string is, for the message ("the topic")
     */
    static String plain(Reading reading, StringLiteral string, String what) {
        StringBuilder text = new StringBuilder();
        boolean reported = false;
        for (StringPart part : string.parts()) {
            switch (part) {
                case TextPart textPart -> text.append(textPart.text());
                case Expression expression -> {
                    if (!reported) {
                        reading.report(ModelCodes.NOT_PLAIN_TEXT, expression.span(), what
                                + " is plain text and cannot hold an expression");
                        reported = true;
                    }
                }
            }
        }
        return text.toString();
    }

    /**
     * The text of a string where the model needs a name: plain text that is not blank.
     *
     * @param what what the string is, for the message ("the topic")
     */
    static String name(Reading reading, StringLiteral string, String what) {
        String text = plain(reading, string, what);
        if (text.isBlank()) {
            if (string.parts().stream().noneMatch(Expression.class::isInstance)) {
                reading.report(ModelCodes.BLANK_TEXT, string.span(), what + " is empty or blank");
            }
            return STAND_IN;
        }
        return text;
    }
}
