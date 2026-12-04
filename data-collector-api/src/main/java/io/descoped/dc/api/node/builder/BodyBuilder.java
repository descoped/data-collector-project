package io.descoped.dc.api.node.builder;

import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Body;

/**
 * Builds a {@link Body} query, which returns the response body unaltered.
 */
public class BodyBuilder extends QueryBuilder {

    /**
     * Creates the builder.
     */
    public BodyBuilder() {
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        return (R) new Body();
    }

}
