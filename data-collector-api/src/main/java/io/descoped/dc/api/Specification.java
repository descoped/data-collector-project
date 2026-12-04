package io.descoped.dc.api;

import io.descoped.dc.api.node.FlowContext;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.node.builder.SpecificationBuilder;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A built specification: its id, name, context and security, its functions and the id of the one it starts at. It is
 * immutable, so one specification can be run any number of times, also by several workers at once.
 *
 * @param id              the specification id
 * @param name            the specification's name
 * @param flowContext     the context: the request headers, variables and global state, the topic among it
 * @param security        the security: the SSL bundle and the identities
 * @param startFunctionId the id of the function the specification starts at
 * @param functions       the functions by id, in the order they were declared
 */
public record Specification(String id, String name, FlowContext flowContext, Security security, String startFunctionId,
                            Map<String, Node> functions) {

    /**
     * Creates a specification, with an unmodifiable copy of the functions, in the order given.
     *
     * @param id              the specification id
     * @param name            the name
     * @param flowContext     the context: headers, variables and global state
     * @param security        the security
     * @param startFunctionId the id of the function the specification starts at
     * @param functions       the functions by id, in the order they were declared
     * @throws NullPointerException if {@code functions} is {@code null}
     */
    public Specification {
        functions = Collections.unmodifiableMap(new LinkedHashMap<>(functions));
    }

    /**
     * Starts a specification builder.
     *
     * @param specificationId the specification id
     * @param name            the name
     * @param startFunction   the id of the node the specification starts from
     * @return the builder
     */
    public static SpecificationBuilder start(String specificationId, String name, String startFunction) {
        return new SpecificationBuilder(specificationId, name, startFunction);
    }

    /**
     * The function the specification starts at.
     *
     * @return the function, or {@code null} if the specification has no function with the start function's id
     */
    public Node startFunction() {
        return functions.get(startFunctionId);
    }

    /**
     * The id, the name, the start function's id and the ids of the functions, never a node: a node holds URLs,
     * header values and bodies.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "Specification[id=" + id + ", name=" + name + ", startFunctionId=" + startFunctionId
                + ", functions=" + functions.keySet() + "]";
    }
}
