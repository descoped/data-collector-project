package io.descoped.dc.core.el;

import org.apache.commons.jexl3.JexlException;
import org.apache.commons.jexl3.JexlInfo;

import java.io.Serial;

/**
 * Thrown by {@link ExpressionCompiler} for a text that holds an expression that is not valid: a <code>${</code> that is
 * never closed ({@value ExpressionCompiler#UNTERMINATED}), an empty {@code ${}}, or an expression JEXL does not parse
 * ({@value ExpressionCompiler#SYNTAX}). It names where the problem is by offsets in the text. Its message holds no
 * part of the text, which may hold a secret; {@link #describe(String)} gives a message that shows the
 * expression, for a text of a specification or of a variable given to the worker.
 */
public final class ExpressionSyntaxException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * The code of the problem.
     */
    private final String code;
    /**
     * The offset in the text of the first character of the problem.
     */
    private final int start;
    /**
     * The offset in the text after the last character of the problem.
     */
    private final int end;
    /**
     * The offset in the text of the expression's first character: its <code>${</code>, or the start of the text.
     */
    private final int expressionStart;
    /**
     * The offset in the text after the expression: after its closing brace, or the end of the text.
     */
    private final int expressionEnd;
    /**
     * What is wrong, in plain words, without the text.
     */
    private final String problem;

    private static final String NOT_CLOSED = "is not closed: it has no closing brace";

    private ExpressionSyntaxException(String code, int start, int end, int expressionStart, int expressionEnd,
                                      String problem, Throwable cause) {
        super("The expression at offsets " + expressionStart + "-" + expressionEnd + " of the text " + problem, cause);
        this.code = code;
        this.start = start;
        this.end = end;
        this.expressionStart = expressionStart;
        this.expressionEnd = expressionEnd;
        this.problem = problem;
    }

    // a ${ at the offset that is never closed: the problem is the rest of the text
    static ExpressionSyntaxException unterminated(String text, int expressionStart) {
        return new ExpressionSyntaxException(ExpressionCompiler.UNTERMINATED, expressionStart, text.length(),
                expressionStart, text.length(), NOT_CLOSED, null);
    }

    // a ${} with nothing but blanks between the braces
    static ExpressionSyntaxException empty(int expressionStart, int expressionEnd) {
        return new ExpressionSyntaxException(ExpressionCompiler.SYNTAX, expressionStart, expressionEnd,
                expressionStart, expressionEnd, "is empty", null);
    }

    // JEXL's parsing error of the expression whose JEXL text starts at bodyStart: the problem is the character at
    // JEXL's line and column, or the whole expression when JEXL gives no position
    static ExpressionSyntaxException jexl(JexlException failure, String body, int bodyStart, int expressionStart,
                                          int expressionEnd) {
        JexlInfo info = failure.getInfo();
        if (info == null || info.getLine() < 1 || info.getColumn() < 1 || body.isEmpty()) {
            return new ExpressionSyntaxException(ExpressionCompiler.SYNTAX, expressionStart, expressionEnd,
                    expressionStart, expressionEnd, "does not parse: " + jexlProblem(failure, null), failure);
        }
        int at = bodyStart + offset(body, info.getLine(), info.getColumn());
        return new ExpressionSyntaxException(ExpressionCompiler.SYNTAX, at, at + 1, expressionStart, expressionEnd,
                "does not parse: " + jexlProblem(failure, info) + ", at line " + info.getLine() + ", column "
                        + info.getColumn() + " of the expression", failure);
    }

    // the offset in the JEXL text of a line and a column, both from 1; a position past the end is the last character
    private static int offset(String body, int line, int column) {
        int lineStart = 0;
        for (int current = 1; current < line; current++) {
            int newline = body.indexOf('\n', lineStart);
            if (newline < 0) {
                break;
            }
            lineStart = newline + 1;
        }
        return Math.min(lineStart + column - 1, body.length() - 1);
    }

    // JEXL's message without the Java caller and the position it starts with, such as: parsing error in '+'
    private static String jexlProblem(JexlException failure, JexlInfo info) {
        String message = failure.getMessage();
        if (info != null) {
            String position = "@" + info.getLine() + ":" + info.getColumn() + " ";
            int at = message.indexOf(position);
            if (at >= 0) {
                return message.substring(at + position.length());
            }
        }
        return failure.getDetail();
    }

    /**
     * The code of the problem: {@value ExpressionCompiler#UNTERMINATED} for a <code>${</code> that is never closed, or
     * else {@value ExpressionCompiler#SYNTAX}.
     *
     * @return the code
     */
    public String code() {
        return code;
    }

    /**
     * The offset in the text of the first character of the problem.
     *
     * @return the offset
     */
    public int start() {
        return start;
    }

    /**
     * The offset in the text after the last character of the problem.
     *
     * @return the offset
     */
    public int end() {
        return end;
    }

    /**
     * What is wrong, in plain words, with the text of the expression: for example
     * {@code The expression ${a +} does not parse: parsing error in '+', at line 1, column 3 of the expression}.
     *
     * @param text the text the exception was thrown for
     * @return the message
     */
    public String describe(String text) {
        if (ExpressionCompiler.UNTERMINATED.equals(code)) {
            // nothing says where the expression ends, so the rest of the field is not shown: it is text, not an
            // expression, and may be a credential (a header value written with a ${ that was never closed)
            return "The expression that starts at offset " + expressionStart + " " + problem;
        }
        return "The expression " + text.substring(expressionStart, expressionEnd) + " " + problem;
    }
}
