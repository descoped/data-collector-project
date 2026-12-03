package io.descoped.dc.core.executor;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Headers;
import io.descoped.dc.api.node.FlowContext;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.core.el.CompiledExpression;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.EvaluationException;
import io.descoped.dc.core.el.ExpressionScope;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What one run reads of the specification it runs beside its plan: the topic, the security, and the context the
 * specification declares (request headers, variables and global state), and the variables given to the worker. The
 * worker registers it in the services of the run's context and the handlers read it there. The specification itself
 * is never written to, so many runs can share it.
 *
 * @param topic           the run's topic: the worker's when it was given one, else the specification's
 * @param security        the specification's security
 * @param headers         the specification's request headers, or {@code null} when it has none
 * @param variables       the specification's variables, unevaluated
 * @param globalState     the specification's global state
 * @param workerVariables the variables given to the worker ({@code WorkerBuilder.variable}), as they were given
 */
public record SpecificationRun(String topic, Security security, Headers headers,
                               Map<String, Object> variables, Map<Object, Object> globalState,
                               Map<String, Object> workerVariables) {

    private static final String GLOBAL_TOPIC = "global.topic";

    /**
     * Creates the run value, with an unmodifiable copy of the worker's variables, which may hold {@code null}.
     *
     * @param topic           the run's topic
     * @param security        the specification's security
     * @param headers         the specification's request headers, or {@code null}
     * @param variables       the specification's variables
     * @param globalState     the specification's global state
     * @param workerVariables the variables given to the worker
     */
    public SpecificationRun {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(variables, "variables");
        Objects.requireNonNull(globalState, "globalState");
        workerVariables = Collections.unmodifiableMap(
                new LinkedHashMap<>(Objects.requireNonNull(workerVariables, "workerVariables")));
    }

    /**
     * The run value of a specification. The request headers are copied into a {@link Headers} of the run's own.
     *
     * @param specification   the specification
     * @param topic           the run's topic: the worker's, or else the specification's
     * @param workerVariables the variables given to the worker
     * @return the run value
     */
    public static SpecificationRun of(Specification specification, String topic, Map<String, Object> workerVariables) {
        FlowContext context = specification.flowContext();
        Headers headers = null;
        if (!context.headers().isEmpty()) {
            headers = new Headers();
            for (Map.Entry<String, List<String>> header : context.headers().entrySet()) {
                headers.asMap().put(header.getKey(), new ArrayList<>(header.getValue()));
            }
        }
        return new SpecificationRun(topic, specification.security(), headers,
                context.variables(), context.globalState(), workerVariables);
    }

    /**
     * The variables of a run's first context, evaluated when the run starts. Each variable the specification declares
     * is evaluated once, in the written order: a text that holds an expression becomes the typed value of its first
     * expression, and a value without one, or one that is not text, is kept as it is. A variable given to the worker
     * is a value: it is never evaluated, and it wins over the specification's variable of the same name, which is then
     * not evaluated at all. An expression reads the specification's variables, each written earlier with its
     * evaluated value, the variables given to the worker, {@code ENV}, the functions, and {@code contentStream} on
     * the run's topic.
     *
     * @param context the run's context, whose services the evaluation uses: the compiled texts, the configuration and
     *                the content store
     * @return the variables: the specification's in the written order, then the worker's the specification does not
     * have
     * @throws EvaluationException if an expression fails; the message names the variable and shows no value
     */
    public Map<String, Object> evaluateVariables(ExecutionContext context) {
        Map<String, Object> evaluated = new LinkedHashMap<>(variables);
        evaluated.putAll(workerVariables);
        Map<Object, Object> scopeGlobalState = new LinkedHashMap<>();
        scopeGlobalState.put(GLOBAL_TOPIC, topic);
        ExecutionContext scopeContext = new ExecutionContext.Builder()
                .services(context)
                .globalState(scopeGlobalState)
                .variables(evaluated)
                .build();
        CompiledTexts texts = CompiledTexts.of(context);
        variables.forEach((name, value) -> {
            if (!workerVariables.containsKey(name) && value instanceof String text) {
                CompiledExpression expression = texts.expression(text);
                if (expression.isExpression()) {
                    evaluated.put(name, evaluate(name, expression, scopeContext));
                }
            }
        });
        return evaluated;
    }

    // a scope is made for each variable, so that it reads the values evaluated before it
    private static Object evaluate(String name, CompiledExpression expression, ExecutionContext scopeContext) {
        try {
            return expression.value(ExpressionScope.of(scopeContext));
        } catch (RuntimeException e) {
            throw new EvaluationException("The specification's variable '" + name
                    + "' could not be evaluated when the run started", e);
        }
    }

    /**
     * Lays the specification's context under a node's context, as every flow node but a paginate and an addContent
     * does before it runs: the request headers in the state and a global state entry the node's context does not
     * have are added, so the node's context wins over the specification's. The specification's variables are not
     * laid: the run's first context holds them, evaluated ({@link #evaluateVariables(ExecutionContext)}), and every
     * context of the run is made from it.
     *
     * @param context the node's context
     * @return the same context
     */
    public ExecutionContext configure(ExecutionContext context) {
        // a context that shares the node's global state, so the join adds the state only
        context.join(new ExecutionContext.Builder()
                .services(context)
                .globalState(context)
                .state(headersState())
                .build());
        globalState.forEach((key, value) -> {
            if (value != null) {
                context.globalStateIfAbsent(key, () -> value);
            }
        });
        return context;
    }

    /**
     * The topic and the names the run value holds: the header names, the variable names, the global state keys and the
     * names of the worker's variables. A header's or a variable's value may be a secret and is not printed.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "SpecificationRun[topic=" + topic
                + ", headers=" + (headers == null ? Set.of() : headers.asMap().keySet())
                + ", variables=" + variables.keySet() + ", globalState=" + globalState.keySet()
                + ", workerVariables=" + workerVariables.keySet() + "]";
    }

    private Map<Object, Object> headersState() {
        Map<Object, Object> state = new LinkedHashMap<>();
        if (headers != null) {
            state.put(Headers.class, headers);
        }
        return state;
    }
}
