package io.descoped.dc.core.query;

import io.descoped.dc.api.query.QueryBinding;
import io.descoped.dc.api.query.QueryException;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.value.SecretText;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The values a query's bindings give it: each binding names a variable of the run, and the query reads the variable's
 * value as {@code $name}, with its type, as its language holds it. A binding whose variable the run has not set fails
 * the evaluation ({@link QueryException}) with a message that names the binding and the variable, never a value.
 */
public final class QueryBindings {

    private QueryBindings() {
    }

    /**
     * The bindings of a query, with the values of their variables.
     *
     * @param language  the query's language
     * @param bindings  the query's bindings: a name in the query to the name of a variable of the run, in order
     * @param variables the run's variables
     * @return the bindings with their values, in order
     * @throws QueryException if a bound variable is not set
     */
    public static List<QueryBinding> of(QueryLanguage language, Map<String, String> bindings,
                                        Map<String, Object> variables) {
        List<QueryBinding> bound = new ArrayList<>(bindings.size());
        bindings.forEach((name, variable) -> {
            if (!variables.containsKey(variable)) {
                throw new QueryException("The binding $" + name + " of the " + language.title()
                        + " is the variable " + variable + ", which the run has not set");
            }
            if (variables.get(variable) instanceof SecretText) {
                throw new QueryException("The binding $" + name + " of the " + language.title()
                        + " is the variable " + variable + ", which contains a secret: "
                        + "a secret goes only into a request");
            }
            bound.add(new QueryBinding(name, variable, variables.get(variable)));
        });
        return List.copyOf(bound);
    }
}
