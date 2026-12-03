package io.descoped.dc.api.node;

import java.util.List;
import java.util.Map;

/**
 * The specification's context, as data: the request headers, variables and global state it declares, and the topic.
 * The maps are unmodifiable, keep the order the specification gives them in, and may hold {@code null} values. A run
 * reads them and never writes to them.
 *
 * @param headers     the request headers every request of the specification sends, the values by header name
 * @param variables   the variables, as the specification gives them: an expression is not evaluated
 * @param globalState the global state, the topic ({@code global.topic}) among it
 */
public record FlowContext(Map<String, List<String>> headers, Map<String, Object> variables,
                          Map<Object, Object> globalState) implements Configuration {

    /**
     * Creates the context, with unmodifiable copies of the maps (and of each header's values), in the order given.
     *
     * @param headers     the request headers
     * @param variables   the variables
     * @param globalState the global state
     */
    public FlowContext {
        headers = NodeCollections.mapOfLists(headers);
        variables = NodeCollections.map(variables);
        globalState = NodeCollections.map(globalState);
    }

    /**
     * The name of the topic the specification publishes to: its global state {@code global.topic}. A worker given a
     * topic of its own publishes to that one instead.
     *
     * @return the topic name
     * @throws IllegalStateException if the global state has no topic
     */
    public String topic() {
        String topic = (String) globalState.get("global.topic");
        if (topic == null) {
            throw new IllegalStateException("Topic is NOT configured!");
        }
        return topic;
    }

    /**
     * The names and keys of the context, never its values: a header's or a variable's value may be a secret.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "FlowContext[headers=" + keys(headers) + ", variables=" + keys(variables)
                + ", globalState=" + keys(globalState) + "]";
    }

    private static Object keys(Map<?, ?> map) {
        return map == null ? null : map.keySet();
    }
}
