package io.descoped.dc.api.node.builder;

import io.descoped.dc.api.node.Security;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a build of nodes reads and records: the security whose identities a node refers to, and the functions built so
 * far.
 * <p>
 * The context is ignored by leaf nodes, except an identity's token producer, which reads the security.
 */
public class BuildContext {
    private final Security security;
    private final Map<String, Object> nodeInstanceById = new LinkedHashMap<>();

    private BuildContext(Security security) {
        this.security = security;
    }

    /**
     * Creates a context without security.
     *
     * @return the context
     */
    public static BuildContext empty() {
        return new BuildContext(null);
    }

    /**
     * Creates a context with the security whose identities a node may refer to.
     *
     * @param security the security
     * @return the context
     */
    public static BuildContext of(Security security) {
        return new BuildContext(security);
    }

    Security security() {
        return security;
    }

    // the functions built so far, by id: the specification's function table
    @SuppressWarnings("unchecked") // the caller names the type of the instances
    <R> Map<String, R> nodeInstanceById() {
        return (Map<String, R>) Collections.unmodifiableMap(nodeInstanceById);
    }

    void cacheInstance(String id, Object instance) {
        nodeInstanceById.put(id, instance);
    }
}
