package io.descoped.dc.api.node.builder;

import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.StringBodyPublisherProducer;
import io.descoped.dc.api.node.Template;

/**
 * Builds a {@link StringBodyPublisherProducer}, which gives a request body a fixed text.
 */
public class StringBodyPublisherProducerBuilder extends BodyPublisherProducerBuilder {

    String data;

    /**
     * Creates the builder.
     *
     * @param data the text of the request body
     */
    public StringBodyPublisherProducerBuilder(String data) {
        this.data = data;
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    public <R extends Base> R build(BuildContext buildContext) {
        return (R) new StringBodyPublisherProducer(data == null ? null : new Template(data));
    }
}
