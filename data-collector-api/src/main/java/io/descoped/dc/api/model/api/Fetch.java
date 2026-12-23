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
 * The fetcher a request or a feed fetches through, when it is not dc's own {@code http}, written
 * {@code fetch with name(option = value, ...)}: a fetcher a provider gives a deployment
 * ({@code io.descoped.dc.api.fetch.FetcherProvider}), with the values of its options. An option is a name, a whole
 * number, {@code true}, {@code false}, plain text in quotes or a setting, never a call; one that reads a setting is
 * secret, as every value that reads one is.
 *
 * @param fetcher the name of the fetcher, its provider's
 * @param options the options by their names, in the order written
 */
public record Fetch(String fetcher, Map<String, FunctionArgument> options) {

    /**
     * Creates the fetch, with an unmodifiable copy of its options, in the order given.
     *
     * @param fetcher the name of the fetcher
     * @param options the options by their names
     * @throws NullPointerException     if a part is {@code null}, or the options hold {@code null}
     * @throws IllegalArgumentException if a name is not one as {@link Template#isName} reads it, or a text option holds
     *                                  a name or a call
     */
    public Fetch {
        ModelCollections.name(fetcher, "fetcher");
        if (!Template.isName(fetcher)) {
            throw new IllegalArgumentException("the fetcher of a fetch with is a name: a letter or an underscore, then"
                    + " letters, digits, underscores and hyphens");
        }
        options = ModelCollections.map(options, "options");
        options.forEach((option, value) -> {
            if (!Template.isName(option)) {
                throw new IllegalArgumentException("the name of an option of a fetcher is a name");
            }
            if (value instanceof Template template && template.hasPlaceholders()) {
                throw new IllegalArgumentException("a string option of a fetcher is a plain string: it contains no ${");
            }
        });
    }

    /**
     * The fetch as the text language writes it after {@code fetch with}: {@code files(root = 'site', depth = 2)}.
     *
     * @return the text
     */
    public String text() {
        return fetcher + "(" + options.entrySet().stream()
                .map(option -> option.getKey() + " = " + option(option.getValue()))
                .collect(Collectors.joining(", ")) + ")";
    }

    private static String option(FunctionArgument option) {
        return switch (option) {
            case Reference(var referenced) -> referenced;
            case Literal literal -> literal.text();
            case Setting setting -> setting.text();
            case Template(var text) -> TemplateText.quote(text);
        };
    }

    /**
     * The fetcher and the names of the options, never their values: one may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Fetch[" + fetcher + ", options=" + options.keySet() + "]";
    }
}
