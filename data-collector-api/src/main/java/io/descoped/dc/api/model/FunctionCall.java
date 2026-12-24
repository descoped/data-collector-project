package io.descoped.dc.api.model;

import io.descoped.dc.api.model.core.ModelCollections;
import io.descoped.dc.api.model.core.TemplateText;

import java.util.List;
import java.util.stream.Collectors;

/**
 * A call of a function a provider gives a deployment ({@code io.descoped.dc.api.function.FunctionProvider}), written
 * {@code provider.function(argument, ...)}: as a value, and in a text as {@code ${provider.function(...)}}. Its value
 * is what the function gives for the values of its arguments, in order. An argument is a name, a whole number,
 * {@code true}, {@code false}, plain text in quotes or a setting; never another call.
 *
 * @param provider  the name of the provider
 * @param function  the name of the function
 * @param arguments the arguments, in order
 */
public record FunctionCall(String provider, String function, List<FunctionArgument> arguments) implements Value {

    /**
     * Creates the call, with an unmodifiable copy of its arguments.
     *
     * @param provider  the name of the provider
     * @param function  the name of the function
     * @param arguments the arguments
     * @throws NullPointerException     if a part is {@code null}, or the arguments hold {@code null}
     * @throws IllegalArgumentException if a name is not one as {@link Template#isName} reads it, or a text argument
     *                                  holds a name or a call
     */
    public FunctionCall {
        ModelCollections.name(provider, "provider");
        ModelCollections.name(function, "function");
        if (!Template.isName(provider) || !Template.isName(function)) {
            throw new IllegalArgumentException("the provider and the function of a call are each a name: a letter or"
                    + " an underscore, then letters, digits, underscores and hyphens");
        }
        arguments = ModelCollections.list(arguments, "arguments");
        for (FunctionArgument argument : arguments) {
            if (argument instanceof Template template && template.hasPlaceholders()) {
                throw new IllegalArgumentException("a string argument of a call is a plain string: it contains no ${");
            }
        }
    }

    /**
     * The call as the text language writes it: {@code provider.function(a, 'text', 2, setting 'b')}.
     *
     * @return the text
     */
    @Override
    public String text() {
        return provider + "." + function + "(" + arguments.stream().map(FunctionCall::argument)
                .collect(Collectors.joining(", ")) + ")";
    }

    private static String argument(FunctionArgument argument) {
        return switch (argument) {
            case Reference(String name) -> name;
            case Literal literal -> literal.text();
            case Setting setting -> setting.text();
            case Template(String text) -> TemplateText.quote(text);
        };
    }

    /**
     * The provider and the function alone: an argument may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "FunctionCall[" + provider + "." + function + "]";
    }
}
