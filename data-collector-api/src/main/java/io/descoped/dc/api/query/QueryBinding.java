package io.descoped.dc.api.query;

import java.util.Objects;

/**
 * A binding of a query, with its value: the query reads the variable of the run under the binding's name as
 * {@code $name}. The engine gives a query only bindings whose variable the run has set; the value keeps its type, and
 * may be {@code null}. A language that cannot hold a value fails the query with a message that names the binding and
 * the variable, never the value.
 *
 * @param name     the name the query reads, {@code $name}
 * @param variable the name of the variable of the run
 * @param value    its value, or {@code null}
 */
public record QueryBinding(String name, String variable, Object value) {

    /**
     * Creates the binding.
     *
     * @param name     the name the query reads
     * @param variable the name of the variable
     * @param value    its value, or {@code null}
     * @throws NullPointerException if a name is {@code null}
     */
    public QueryBinding {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(variable, "variable");
    }

    /**
     * The names, without the value: it may be a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "QueryBinding[$" + name + " = " + variable + "]";
    }
}
