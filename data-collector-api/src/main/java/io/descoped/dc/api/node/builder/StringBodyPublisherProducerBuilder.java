package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.StringBodyPublisherProducer;
import io.descoped.dc.api.node.Template;

import java.util.Objects;

/**
 * Builds a {@link StringBodyPublisherProducer}, which gives a request body a fixed text.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class StringBodyPublisherProducerBuilder extends BodyPublisherProducerBuilder {

    @JsonProperty
    String data;

    /**
     * Creates the builder.
     *
     * @param data the text of the request body
     */
    public StringBodyPublisherProducerBuilder(String data) {
        super(BuilderType.StringBodyPublisherProducer);
        this.data = data;
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    public <R extends Base> R build(BuildContext buildContext) {
        return (R) new StringBodyPublisherProducer(data == null ? null : new Template(data));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        StringBodyPublisherProducerBuilder that = (StringBodyPublisherProducerBuilder) o;
        return Objects.equals(data, that.data);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), data);
    }
}
