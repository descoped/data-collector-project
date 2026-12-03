package io.descoped.dc.api.node.builder;

import io.descoped.dc.api.node.Security;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a build of nodes reads and records: the function builders by id, the security whose identities a node refers
 * to, the functions built so far, and the ids each function executes.
 * <p>
 * The context is ignored by leaf nodes, except an identity's token producer, which reads the security.
 */
public class BuildContext {
    private final Map<String, NodeBuilder> nodeBuilderById;
    private final Security security;
    private final Map<String, Object> nodeInstanceById = new LinkedHashMap<>();
    // the ids each function's Execute nodes name, in the order they are built, by the function's id
    private final Map<String, List<String>> executeIdsByFunctionId = new LinkedHashMap<>();
    private String functionId;

    private BuildContext(Map<String, NodeBuilder> nodeBuilderById, Security security) {
        this.nodeBuilderById = nodeBuilderById;
        this.security = security;
    }

    static BuildContext of(Map<String, NodeBuilder> nodeBuilderById, Security security) {
        return new BuildContext(nodeBuilderById, security);
    }

    /**
     * Creates a context without function builders and without security.
     *
     * @return the context
     */
    public static BuildContext empty() {
        return new BuildContext(new LinkedHashMap<>(), null);
    }

    /**
     * Creates a context without function builders, with the security whose identities a node may refer to.
     *
     * @param security the security
     * @return the context
     */
    public static BuildContext of(Security security) {
        return new BuildContext(new LinkedHashMap<>(), security);
    }

    Security security() {
        return security;
    }

    boolean containsBuilder(String id) {
        return nodeBuilderById.containsKey(id);
    }

    // the functions built so far, by id; the map an Execute node looks its function up in when it is traversed
    @SuppressWarnings("unchecked") // the caller names the type of the instances
    <R> Map<String, R> nodeInstanceById() {
        return (Map<String, R>) Collections.unmodifiableMap(nodeInstanceById);
    }

    void cacheInstance(String id, Object instance) {
        nodeInstanceById.put(id, instance);
    }

    // the nodes built from here on belong to this function
    void buildingFunction(String id) {
        functionId = id;
        executeIdsByFunctionId.putIfAbsent(id, new ArrayList<>());
    }

    // an Execute node of the function being built names a function
    void executes(String executeId) {
        if (functionId != null) {
            executeIdsByFunctionId.get(functionId).add(executeId);
        }
    }

    Map<String, List<String>> executeIdsByFunctionId() {
        return executeIdsByFunctionId;
    }
}
