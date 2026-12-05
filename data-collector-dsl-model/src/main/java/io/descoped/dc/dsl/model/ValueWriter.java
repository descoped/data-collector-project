package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.Tokens;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.StringLiteral;

import java.util.Optional;

/**
 * Values, the mirror of {@link ValueReader}: a {@link Template} is a string, its text escaped where the lexer needs
 * it and each of its expressions as written; an {@link Expression} is <code>${...}</code>; a {@link Literal} is its
 * whole number, or <code>true</code> or <code>false</code>; plain text is a string
 * with each <code>${</code> escaped, so that it holds no expression. A string holds a line break as an escape, an
 * expression cannot hold one. A message names the field, never its text.
 */
final class ValueWriter {

    private static final String WHICH_NO_TOKEN = ", which no raw literal or expression of the language can hold";
    private static final String LINE_BREAK = " holds a line break" + WHICH_NO_TOKEN;
    private static final String LINE_BREAK_IN_EXPRESSION = " holds a line break in an expression" + WHICH_NO_TOKEN;
    private static final String UNBALANCED = ": its braces do not balance, or a quote in it is not closed";

    private ValueWriter() {
    }

    /**
     * A value of a field.
     *
     * @param what what the value is, for the message ("the URL of the function 'page'")
     */
    static io.descoped.dc.dsl.syntax.Value value(Printing printing, Value value, StepAddress address, String field,
                                                 String what) {
        return switch (value) {
            case Template template -> template(printing, template, address, field, what);
            case Expression expression -> expression(printing, expression, address, field, what);
            case Literal literal -> literal(literal);
        };
    }

    // a whole number as an integer of the text, a boolean as true or false
    private static io.descoped.dc.dsl.syntax.Value literal(Literal literal) {
        return switch (literal.value()) {
            case Long number -> Printing.integer(number);
            case Boolean bool -> new BooleanLiteral(Printing.NO_SPAN, bool);
            default -> throw new IllegalStateException("A literal is a Long or a Boolean");
        };
    }

    static StringLiteral template(Printing printing, Template template, StepAddress address, String field,
                                  String what) {
        Optional<StringLiteral> string = Tokens.template(template.text());
        if (string.isPresent()) {
            return string.get();
        }
        // a line break in the text of a template is an escape; one in an expression ends the expression there
        String text = template.text();
        if (text.indexOf('\n') >= 0 && Tokens.template(text.replace('\n', ' ')).isPresent()) {
            printing.report(PrintCodes.LINE_BREAK, address, field, what + LINE_BREAK_IN_EXPRESSION);
        } else {
            printing.report(PrintCodes.UNBALANCED_EXPRESSION, address, field, what + " holds a '${' whose expression"
                    + " does not close" + UNBALANCED);
        }
        return Printing.STAND_IN_STRING;
    }

    static io.descoped.dc.dsl.syntax.Expression expression(Printing printing, Expression expression,
                                                           StepAddress address, String field, String what) {
        Optional<io.descoped.dc.dsl.syntax.Expression> written = Tokens.expression(expression.text());
        if (written.isPresent()) {
            return written.get();
        }
        if (!lineBreak(printing, expression.text(), address, field, what)) {
            printing.report(PrintCodes.UNBALANCED_EXPRESSION, address, field, what + " cannot be written as ${...}"
                    + UNBALANCED);
        }
        return Printing.STAND_IN_EXPRESSION;
    }

    /**
     * Plain text, which the reader reads without an expression.
     *
     * @param what what the text is, for the message ("the topic")
     */
    static StringLiteral plain(Printing printing, String text, StepAddress address, String field, String what) {
        return plain(printing, Tokens.string(text), address, field, what);
    }

    /**
     * The string {@link Tokens#string(String)} gave for plain text, or, when it gave none, a stand-in and a
     * diagnostic that the text cannot be written as a string. A string holds every text, so no text gives one today.
     */
    static StringLiteral plain(Printing printing, Optional<StringLiteral> string, StepAddress address, String field,
                               String what) {
        if (string.isPresent()) {
            return string.get();
        }
        printing.report(PrintCodes.NOT_WRITABLE, address, field, what + " cannot be written as a string");
        return Printing.STAND_IN_STRING;
    }

    /** Whether the text holds a line break, which no raw literal or expression holds; reports it. */
    static boolean lineBreak(Printing printing, String text, StepAddress address, String field, String what) {
        if (text.indexOf('\n') < 0) {
            return false;
        }
        printing.report(PrintCodes.LINE_BREAK, address, field, what + LINE_BREAK);
        return true;
    }
}
