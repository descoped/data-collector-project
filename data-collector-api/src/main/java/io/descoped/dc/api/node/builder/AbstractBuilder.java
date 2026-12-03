package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Base for node builder classes. Holds the {@link BuilderType} that is serialized as the builder's {@code type}
 * property. A builder is a mutable tool: it compares by identity and prints no settings; what it builds is the value
 * to compare.
 */
public abstract class AbstractBuilder {

    @JsonProperty
    final BuilderType type;

    AbstractBuilder(BuilderType type) {
        this.type = type;
    }
}
