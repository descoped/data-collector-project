package io.descoped.dc.core.executor;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Headers;
import io.descoped.dc.api.node.FlowContext;
import io.descoped.dc.api.node.Security;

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
     * The variables the run was given, as they were written: the specification's, in its order, and the variables
     * given to the worker, which win over a specification's variable of the same name as they do in the context of a
     * node; a worker's variable the specification does not have comes after the specification's.
     *
     * @return the variables, unmodifiable
     */
    public Map<String, Object> declaredVariables() {
        Map<String, Object> declared = new LinkedHashMap<>(variables);
        declared.putAll(workerVariables);
        return Collections.unmodifiableMap(declared);
    }

    /**
     * Lays the specification's context under a node's context, as every flow node but a paginate and an addContent
     * does before it runs: a variable, the request headers in the state, and a global state entry the node's context
     * does not have are added, so the node's context wins over the specification's.
     *
     * @param context the node's context
     * @return the same context
     */
    public ExecutionContext configure(ExecutionContext context) {
        // a context that shares the node's global state, so the join adds the variables and the state only
        context.join(new ExecutionContext.Builder()
                .services(context)
                .globalState(context)
                .variables(variables)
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
     * A new context that holds the specification's variables, request headers and global state, with the run's
     * services and the run's topic as {@code global.topic}: the context a paginate evaluates the specification's
     * variables in.
     *
     * @param context the run's context, whose services the new one shares
     * @return the new context
     */
    public ExecutionContext specificationContext(ExecutionContext context) {
        Map<Object, Object> specificationGlobalState = new LinkedHashMap<>(globalState);
        specificationGlobalState.put(GLOBAL_TOPIC, topic);
        return new ExecutionContext.Builder()
                .services(context)
                .globalState(specificationGlobalState)
                .variables(new LinkedHashMap<>(variables))
                .state(headersState())
                .build();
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
