package io.descoped.dc.core.handler;

/**
 * The type of a node: the type its handler is registered for in {@link Handlers}, and the name metrics and health
 * give a node. It has no state, so asking for a node's type loads nothing else.
 */
public final class NodeKinds {

    private NodeKinds() {
    }

    /**
     * The type of a node of the given class: a record is its own type; the type of a node class that is not a record
     * is the first interface it implements (the class itself if it implements none).
     *
     * @param nodeClass the class of a node, or a node type
     * @return the node type
     */
    public static Class<?> kindOf(Class<?> nodeClass) {
        if (nodeClass.isRecord() || nodeClass.isInterface()) {
            return nodeClass;
        }
        Class<?>[] interfaces = nodeClass.getInterfaces();
        return interfaces.length > 0 ? interfaces[0] : nodeClass;
    }
}
