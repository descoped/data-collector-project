package io.descoped.dc.api.node;

import java.util.List;
import java.util.Map;

/**
 * The specification's context, as data: the request headers, variables and global state it declares, and the topic.
 * The maps are unmodifiable, keep the order the specification gives them in, and may hold {@code null} values. A run
 * reads them and never writes to them.
 */
public interface FlowContext extends Configuration {

    /**
     * The name of the topic the specification publishes to: its global state {@code global.topic}. A worker given a
     * topic of its own publishes to that one instead.
     *
     * @return the topic name
     * @throws IllegalStateException if the global state has no topic
     */
    String topic();

    /**
     * The request headers every request of the specification sends.
     *
     * @return the values by header name; empty when the specification has none
     */
    Map<String, List<String>> headers();

    /**
     * The variables, as the specification gives them: an expression is not evaluated.
     *
     * @return the values by variable name
     */
    Map<String, Object> variables();

    /**
     * The global state, the topic ({@code global.topic}) among it.
     *
     * @return the values by key
     */
    Map<Object, Object> globalState();

}
