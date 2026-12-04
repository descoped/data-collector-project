package io.descoped.dc.api.node.builder;

import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.JsonToken;

/**
 * Builds a {@link JsonToken} query, which reads a JSON response body as a stream of tokens, one object at a time,
 * instead of as one document. The query has no expression of its own.
 */
public class JsonTokenBuilder extends QueryBuilder {

    /**
     * Creates the builder.
     */
    public JsonTokenBuilder() {
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        return (R) new JsonToken();
    }
}
