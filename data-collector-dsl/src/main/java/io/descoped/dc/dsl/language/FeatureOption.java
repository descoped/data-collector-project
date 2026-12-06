package io.descoped.dc.dsl.language;

import java.util.Objects;

/**
 * An option a fetcher takes: a text gives it as {@code fetch with fetcher(name = value, ...)}.
 *
 * @param name     the name of the option
 * @param type     its type, as a text names it: {@code text}, {@code whole number}, {@code boolean} or {@code any}
 * @param meaning  what it is, in one sentence
 * @param required whether a text must give it
 */
public record FeatureOption(String name, String type, String meaning, boolean required) {

    /**
     * Creates the option.
     *
     * @param name     the name
     * @param type     the type
     * @param meaning  what it is
     * @param required whether a text must give it
     */
    public FeatureOption {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(meaning, "meaning");
    }
}
