package io.descoped.dc.core.el;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.context.ExecutionContext;
import org.apache.commons.jexl3.JexlContext;
import org.apache.commons.jexl3.MapContext;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * What an expression reads when it is evaluated: a copy of a context's variables, taken when the scope is made, and the
 * bound objects: {@code ENV} (the configuration keys under {@code spec.}, without the prefix; absent when the context
 * has no {@link ConfigurationMap}), the registered {@link io.descoped.dc.api.el.ExpressionFunctions} under their
 * names, and the built-in {@code cast}, {@code convert} and {@code contentStream}. A bound object hides a variable of
 * the same name. A scope belongs to one evaluation path on one thread; the compiled texts it is given are shared.
 */
public final class ExpressionScope {

    private final ConfigurationMap configuration;
    private final Map<String, Object> variables;
    private final EvaluateLastContentStreamPosition evaluateLastContentStreamPosition;

    private ExpressionScope(ExecutionContext context) {
        this.configuration = context.services().get(ConfigurationMap.class);
        this.variables = new LinkedHashMap<>(context.variables());
        this.evaluateLastContentStreamPosition = new EvaluateLastContentStreamPosition(context);
    }

    private ExpressionScope(ConfigurationMap configuration, Map<String, ?> variables,
                            EvaluateLastContentStreamPosition positions) {
        this.configuration = configuration;
        this.variables = new LinkedHashMap<>(variables);
        this.evaluateLastContentStreamPosition = positions;
    }

    /**
     * The scope of a context: a copy of its variables, with the configuration from its services, and
     * {@code contentStream} reading the topic and the content store of the context.
     *
     * @param context the context
     * @return the scope
     */
    public static ExpressionScope of(ExecutionContext context) {
        return new ExpressionScope(context);
    }

    /**
     * The scope of plain values: a copy of the variables, with the configuration, and {@code contentStream} reading
     * through a reader of positions.
     *
     * @param configuration the configuration, whose {@code spec.*} keys {@code ENV} reads, or {@code null} for a scope
     *                      without {@code ENV}
     * @param variables     the variables, which may hold {@code null}
     * @param positions     what {@code contentStream} reads the last positions with
     * @return the scope
     */
    public static ExpressionScope of(ConfigurationMap configuration, Map<String, ?> variables,
                                     EvaluateLastContentStreamPosition positions) {
        return new ExpressionScope(configuration, variables, positions);
    }

    // the JEXL context of one evaluation: the copied variables with the bound objects set over them
    // doc: http://commons.apache.org/proper/commons-jexl/reference/examples.html
    JexlContext jexlContext() {
        JexlContext jexlContext = new MapContext(variables);
        if (configuration != null) {
            jexlContext.set("ENV", Sandbox.environment(configuration.asMap()));
        }
        Sandbox.functions().forEach(jexlContext::set);
        jexlContext.set("cast", new ELCast());
        jexlContext.set("convert", new ELConvert());
        jexlContext.set("contentStream", new ELContentStream(evaluateLastContentStreamPosition));
        return jexlContext;
    }

    // the names in the scope, for a log line: never the values, which may be secrets
    Set<String> names() {
        return variables.keySet();
    }
}
