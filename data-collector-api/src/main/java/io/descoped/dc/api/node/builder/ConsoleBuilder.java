package io.descoped.dc.api.node.builder;

import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Console;

/**
 * Builds a {@link Console} node; when the engine executes it, the console handler of the core logs the state.
 */
public class ConsoleBuilder extends NodeBuilder {

    /**
     * Creates the builder.
     */
    public ConsoleBuilder() {
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        return (R) new Console();
    }
}
