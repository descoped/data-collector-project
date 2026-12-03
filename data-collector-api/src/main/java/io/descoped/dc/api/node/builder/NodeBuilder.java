package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.util.JsonParser;

/**
 * Base for the builders of flow nodes: the nodes of a specification's execution tree, which can have children.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public abstract class NodeBuilder extends AbstractBuilder {

    NodeBuilder(BuilderType type) {
        super(type);
    }

    /**
     * Serializes this builder to pretty-printed JSON.
     *
     * @return the JSON
     */
    public String serialize() {
        return JsonParser.createJsonParser().toPrettyJSON(this);
    }

    /**
     * Serializes this builder to YAML.
     *
     * @return the YAML
     */
    public String serializeAsYaml() {
        return JsonParser.createYamlParser().toPrettyJSON(this);
    }

    /**
     * Successor is responsible for its own creation and must add itself to nodeInstanceById.
     * Lazy initialization is done through nodeBuilderById.
     *
     * @param buildContext @return
     */
    abstract <R extends Base> R build(BuildContext buildContext);

    /**
     * Builds the node on its own, outside a specification: with an empty {@link BuildContext}, so it can neither
     * execute a function nor refer to an identity.
     *
     * @param <R> the node type the caller expects
     * @return the node
     */
    public <R extends Base> R build() {
        return build(BuildContext.empty());
    }
}
