package io.descoped.dc.api.fetch;

import io.descoped.dc.api.function.ArgumentType;

import java.util.Objects;

/**
 * An option a fetcher takes, as a text gives it in {@code fetch with name(option = value, ...)}: its name, its type,
 * what it is, and whether a text must give it.
 *
 * @param name     the name of the option: an ASCII letter or {@code _}, then ASCII letters, digits, {@code _} and
 *                 {@code -}
 * @param type     its type: a text in quotes, a whole number or a boolean the text writes is checked against it before
 *                 a run
 * @param meaning  what it is, in one sentence
 * @param required whether a text must give it
 */
public record FetcherOption(String name, ArgumentType type, String meaning, boolean required) {

    /**
     * Creates the option.
     *
     * @param name     the name
     * @param type     the type
     * @param meaning  what it is
     * @param required whether a text must give it
     * @throws NullPointerException if the name, the type or the meaning is {@code null}
     */
    public FetcherOption {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(meaning, "meaning");
    }
}
