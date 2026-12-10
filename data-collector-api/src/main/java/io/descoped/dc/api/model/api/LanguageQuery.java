package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.Map;
import java.util.Objects;

/**
 * A query in a query language a provider gives ({@code jq}, {@code xpath}, {@code regex}, ...).
 *
 * @param language the name of the query language
 * @param text     the query, as the language reads it
 * @param input    the query whose result this one reads, or {@code null} for the document at hand
 * @param bindings the variables the query reads, the name of each variable by the name the query reads it by, in the
 *                 order written
 */
public record LanguageQuery(String language, String text, Query input, Map<String, String> bindings) implements Query {

    /**
     * Creates the query, with an unmodifiable copy of its bindings, in the order given.
     *
     * @param language the name of the query language
     * @param text     the query
     * @param input    the query whose result this one reads, or {@code null}
     * @param bindings the variables the query reads
     * @throws NullPointerException     if a part that is not optional is {@code null}, or the bindings hold
     *                                  {@code null}
     * @throws IllegalArgumentException if the language or a name of the bindings is blank
     */
    public LanguageQuery {
        ModelCollections.name(language, "language");
        Objects.requireNonNull(text, "text");
        bindings = ModelCollections.map(bindings, "bindings");
        bindings.values().forEach(variable -> ModelCollections.name(variable, "bindings"));
    }

    /**
     * The language, the input and the bindings, without the query's text: it may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "LanguageQuery[language=" + language + ", input=" + input + ", bindings=" + bindings + "]";
    }
}
