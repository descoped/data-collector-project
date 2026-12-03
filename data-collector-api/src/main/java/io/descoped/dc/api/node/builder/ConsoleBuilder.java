package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Console;


/**
 * Builds a {@link Console} node; when the engine executes it, the console handler of the core logs the state.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class ConsoleBuilder extends NodeBuilder {

    /**
     * Creates the builder.
     */
    public ConsoleBuilder() {
        super(BuilderType.Console);
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        return (R) new ConsoleNode();
    }

    @Override
    public String toString() {
        return "ConsoleBuilder{}";
    }

    static class ConsoleNode implements Console {

        public ConsoleNode() {
        }


        @Override
        public String toString() {
            return "ConsoleNode{}";
        }
    }
}
