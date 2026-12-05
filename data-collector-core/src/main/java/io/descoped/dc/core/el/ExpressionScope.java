package io.descoped.dc.core.el;

import io.descoped.dc.api.ConfigurationMap;
import org.apache.commons.jexl3.JexlContext;
import org.apache.commons.jexl3.MapContext;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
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

    private static final String ENV = "ENV";
    private static final String CAST = "cast";
    private static final String CONVERT = "convert";
    private static final String CONTENT_STREAM = "contentStream";

    private final ConfigurationMap configuration;
    private final Map<String, Object> variables;
    private final EvaluateLastContentStreamPosition evaluateLastContentStreamPosition;

    private ExpressionScope(ConfigurationMap configuration, Map<String, ?> variables,
                            EvaluateLastContentStreamPosition positions) {
        this.configuration = configuration;
        this.variables = new LinkedHashMap<>(variables);
        this.evaluateLastContentStreamPosition = positions;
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

    /**
     * The names an expression reads that are bound objects, not variables: {@code cast}, {@code convert},
     * {@code contentStream} and the names of the registered {@link io.descoped.dc.api.el.ExpressionFunctions}, and
     * {@code ENV} in a scope with a configuration.
     *
     * @param environment whether the scope has a configuration, so that {@code ENV} is bound
     * @return the names
     */
    public static Set<String> boundNames(boolean environment) {
        Set<String> names = new LinkedHashSet<>();
        if (environment) {
            names.add(ENV);
        }
        names.addAll(Sandbox.functions().keySet());
        names.addAll(List.of(CAST, CONVERT, CONTENT_STREAM));
        return Collections.unmodifiableSet(names);
    }

    // the JEXL context of one evaluation: the copied variables with the bound objects set over them
    // doc: http://commons.apache.org/proper/commons-jexl/reference/examples.html
    JexlContext jexlContext() {
        JexlContext jexlContext = new MapContext(variables);
        if (configuration != null) {
            jexlContext.set(ENV, Sandbox.environment(configuration.asMap()));
        }
        Sandbox.functions().forEach(jexlContext::set);
        jexlContext.set(CAST, new ELCast());
        jexlContext.set(CONVERT, new ELConvert());
        jexlContext.set(CONTENT_STREAM, new ELContentStream(evaluateLastContentStreamPosition));
        return jexlContext;
    }

    // the names in the scope, for a log line: never the values, which may be secrets
    Set<String> names() {
        return variables.keySet();
    }
}
