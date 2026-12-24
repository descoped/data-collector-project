package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.core.ModelCollections;
import io.descoped.dc.api.model.core.TemplateText;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * A signer of requests that a provider gives a deployment ({@code io.descoped.dc.api.signing.SignerProvider}), written
 * {@code signed by provider.signer(name = argument, ...)}: in the block of the source it signs every request to the
 * origin of the source's URL; as a line of a request it signs that request, which must go to that origin. It is called
 * before each attempt, with the request as it will be sent and the values of its arguments, and the headers it gives
 * are added after every other header. An argument is a name, a whole number, {@code true}, {@code false}, plain text
 * in quotes or a setting, never a call; its value is secret, and so are the headers the signer gives.
 *
 * @param provider  the name of the provider
 * @param name      the name of the signer
 * @param arguments the arguments by their names, in the order written
 */
public record Signer(String provider, String name, Map<String, FunctionArgument> arguments) {

    /**
     * Creates the signer, with an unmodifiable copy of its arguments, in the order given.
     *
     * @param provider  the name of the provider
     * @param name      the name of the signer
     * @param arguments the arguments by their names
     * @throws NullPointerException     if a part is {@code null}, or the arguments hold {@code null}
     * @throws IllegalArgumentException if a name is not one as {@link Template#isName} reads it, or a text argument
     *                                  holds a name or a call
     */
    public Signer {
        ModelCollections.name(provider, "provider");
        ModelCollections.name(name, "name");
        if (!Template.isName(provider) || !Template.isName(name)) {
            throw new IllegalArgumentException("the provider and the signer of a signed by are each a name: a letter"
                    + " or an underscore, then letters, digits, underscores and hyphens");
        }
        arguments = ModelCollections.map(arguments, "arguments");
        arguments.forEach((argument, value) -> {
            if (!Template.isName(argument)) {
                throw new IllegalArgumentException("the name of an argument of a signer is a name");
            }
            if (value instanceof Template template && template.hasPlaceholders()) {
                throw new IllegalArgumentException("a string argument of a signer is a plain string: it contains no "
                        + "${");
            }
        });
    }

    /**
     * The signer as the text language writes it: {@code provider.signer(a = 'text', b = setting 'k', c = name)}.
     *
     * @return the text
     */
    public String text() {
        return provider + "." + name + "(" + arguments.entrySet().stream()
                .map(argument -> argument.getKey() + " = " + argument(argument.getValue()))
                .collect(Collectors.joining(", ")) + ")";
    }

    private static String argument(FunctionArgument argument) {
        return switch (argument) {
            case Reference(var referenced) -> referenced;
            case Literal literal -> literal.text();
            case Setting setting -> setting.text();
            case Template(var text) -> TemplateText.quote(text);
        };
    }

    /**
     * The provider, the signer and the names of the arguments, never their values: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Signer[" + provider + "." + name + ", arguments=" + arguments.keySet() + "]";
    }
}
