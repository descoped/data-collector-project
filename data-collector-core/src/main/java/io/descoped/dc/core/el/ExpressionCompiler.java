package io.descoped.dc.core.el;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compiles the evaluated texts of a specification, each once, into the forms the handlers evaluate: a
 * {@link CompiledTemplate} gives text, a {@link CompiledExpression} gives a value. Each expression is parsed by the
 * sandbox's JEXL engine when the text is compiled. A text whose expression does not parse still compiles: the failure
 * is kept, and the evaluation throws it, when the step that evaluates the text is reached.
 * <p>
 * The scanner finds an expression as {@code $}, an opening brace, and the shortest text up to a closing brace, and
 * swallows the closing braces right after it; so an expression cannot hold a closing brace.
 */
public final class ExpressionCompiler {

    // an expression with at least one character between the braces, none of them a closing brace: whether a text
    // holds an expression, and the first one of a text compiled as one expression
    private static final Pattern EXPRESSION = Pattern.compile("\\$\\{([^}]+)}");
    // each expression of a template, with the closing braces right after it
    private static final Pattern TEMPLATE_EXPRESSION = Pattern.compile("\\$\\{(.*?)}+");

    private ExpressionCompiler() {
    }

    /**
     * Compiles a text as a template: the text between the expressions is kept, and each expression is parsed as the
     * first expression of its match ({@link #expression(String)}).
     *
     * @param text the text, or {@code null}
     * @return the template; for {@code null}, one that holds no expression and whose text is {@code null}
     */
    public static CompiledTemplate template(String text) {
        if (text == null) {
            return new CompiledTemplate(null, false, List.of(), List.of());
        }
        List<String> literals = new ArrayList<>();
        List<ParsedExpression> expressions = new ArrayList<>();
        Matcher matcher = TEMPLATE_EXPRESSION.matcher(text);
        int last = 0;
        while (matcher.find()) {
            literals.add(text.substring(last, matcher.start()));
            expressions.add(first(matcher.group()));
            last = matcher.end();
        }
        literals.add(text.substring(last));
        return new CompiledTemplate(text, holdsExpression(text), literals, expressions);
    }

    /**
     * Compiles a text as one expression: its first expression, or, when it holds none, the whole text.
     *
     * @param text the text, or {@code null}
     * @return the expression
     */
    public static CompiledExpression expression(String text) {
        return new CompiledExpression(text, holdsExpression(text), first(text));
    }

    // the first expression of a text, or the text itself when it holds none
    private static ParsedExpression first(String text) {
        Matcher matcher = text == null ? null : EXPRESSION.matcher(text);
        String expression = matcher != null && matcher.find() ? matcher.group(1) : text;
        return ParsedExpression.parse(text, expression);
    }

    private static boolean holdsExpression(String text) {
        return text != null && EXPRESSION.matcher(text).find();
    }
}
