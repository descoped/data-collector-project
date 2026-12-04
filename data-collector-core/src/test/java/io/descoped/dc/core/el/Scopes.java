package io.descoped.dc.core.el;

import io.descoped.dc.api.ConfigurationMap;

import java.util.Map;

/**
 * The scope of an expression made of plain values, as the engine that runs the model makes it: the variables, the
 * configuration that {@code ENV} reads, and no topic or content store for {@code contentStream}, which a read refuses.
 */
final class Scopes {

    private Scopes() {
    }

    /**
     * A scope of variables, without a configuration, so without {@code ENV}.
     *
     * @param variables the variables, which may hold {@code null}
     * @return the scope
     */
    static ExpressionScope of(Map<String, ?> variables) {
        return of(variables, null);
    }

    /**
     * A scope of variables and a configuration.
     *
     * @param variables     the variables, which may hold {@code null}
     * @param configuration the configuration, whose {@code spec.*} keys {@code ENV} reads, or {@code null} for none
     * @return the scope
     */
    static ExpressionScope of(Map<String, ?> variables, Map<String, String> configuration) {
        return ExpressionScope.of(configuration == null ? null : new ConfigurationMap(configuration), variables,
                new EvaluateLastContentStreamPosition(null, null, (_, _) -> {
                }));
    }
}
