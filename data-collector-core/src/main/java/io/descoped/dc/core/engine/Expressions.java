package io.descoped.dc.core.engine;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.core.el.CompiledExpression;
import io.descoped.dc.core.el.CompiledTemplate;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.ExpressionScope;

import java.util.Map;

/**
 * The expressions of a run: the texts compiled when the worker was built, and the scope an expression is evaluated
 * in, with the run's configuration ({@code ENV}). Every evaluation runs in the
 * sandbox of {@code io.descoped.dc.core.el}.
 * <p>
 * A value of the model is held as text, as the compiled texts hold it: a template as written, an expression between
 * <code>${</code> and <code>}</code>, a literal as its text.
 */
final class Expressions {

    private final CompiledTexts texts;
    private final ConfigurationMap configuration;

    Expressions(CompiledTexts texts, ConfigurationMap configuration) {
        this.texts = texts;
        this.configuration = configuration;
    }

    /**
     * A value as text: a template as written, an expression between <code>${</code> and <code>}</code>, a literal
     * as its text, which a template gives as it is.
     *
     * @param value the value, or {@code null}
     * @return the text, or {@code null}
     */
    static String text(Value value) {
        return switch (value) {
            case null -> null;
            case Template template -> template.text();
            case Expression expression -> "${" + expression.text() + "}";
            case Literal literal -> literal.text();
        };
    }

    /**
     * The scope of the run's variables.
     *
     * @param variables the variables
     * @return the scope
     */
    ExpressionScope scope(Map<String, ?> variables) {
        return ExpressionScope.of(configuration, variables);
    }

    /**
     * What {@code ENV} holds in the run: the configuration's keys under {@code spec.}, without the prefix.
     *
     * @return the keys and their values
     */
    Map<String, String> environment() {
        return ExpressionScope.environment(configuration);
    }

    /**
     * A text compiled as a template.
     *
     * @param text the text
     * @return the template
     */
    CompiledTemplate template(String text) {
        return texts.template(text);
    }

    /**
     * A text compiled as one expression.
     *
     * @param text the text
     * @return the expression
     */
    CompiledExpression expression(String text) {
        return texts.expression(text);
    }

    /**
     * A value filled as a template in the scope of the variables.
     *
     * @param value     the value
     * @param variables the variables
     * @param field     what the value is, named when a {@code null} fails it
     * @return the text
     */
    String fill(Value value, Map<String, ?> variables, String field) {
        return template(text(value)).text(scope(variables), field);
    }
}
