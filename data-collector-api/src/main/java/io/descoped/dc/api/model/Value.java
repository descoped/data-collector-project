package io.descoped.dc.api.model;

/**
 * A value of a specification: a {@link Template} gives text, with its names and calls filled in; a {@link Literal} is
 * a whole number or a boolean as written; a {@link Setting} is a value of the worker's configuration; a {@link Secret}
 * is a secret of the worker's secrets provider; a {@link FunctionCall} is the value a function of a provider gives. Which of them a field holds is what the author
 * wrote. A field that needs text writes a value that is not text as its text.
 */
public sealed interface Value permits Template, Literal, Setting, Secret, FunctionCall {

    /**
     * The value as the text language writes it outside a string: a template's text, a number in decimal,
     * {@code true} or {@code false}, {@code setting 'name'}, {@code secret 'name'} and {@code provider.function(...)}.
     *
     * @return the text
     */
    String text();
}
