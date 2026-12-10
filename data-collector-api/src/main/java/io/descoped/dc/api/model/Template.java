package io.descoped.dc.api.model;

import io.descoped.dc.api.model.core.ModelCollections;
import io.descoped.dc.api.model.core.TemplateText;

import java.util.List;
import java.util.Objects;

/**
 * Text that may hold names and calls, each written in <code>${</code> and <code>}</code>: {@code ${id}} is the value of
 * the name {@code id}, and {@code ${sign.hmac(body)}} the value of a call of a function ({@link FunctionCall}). It gives
 * text: each name and call replaced by the text of its value, and the text around it kept. A text without a
 * <code>${</code> gives itself. Every <code>${</code> of the text starts a name or a call, and nothing else can stand
 * there: a template that holds another <code>${</code> is refused.
 *
 * @param text the text, with its names and calls written <code>${...}</code>
 */
public record Template(String text) implements Value, FunctionArgument {

    /**
     * Creates the template.
     *
     * @param text the text
     * @throws NullPointerException     if the text is {@code null}
     * @throws IllegalArgumentException if a <code>${</code> of the text does not hold a name or a call and its
     *                                  <code>}</code>; the message gives its offset, never the text
     */
    public Template {
        Objects.requireNonNull(text, "text");
        TemplateText.parts(text);
    }

    /**
     * The parts of the text, in order: the plain text between the names and calls, and each name and call.
     *
     * @return the parts; empty for an empty text
     */
    public List<Part> parts() {
        return TemplateText.parts(text);
    }

    /**
     * Whether the text holds a name or a call, so that it is not plain text.
     *
     * @return {@code true} when it holds one
     */
    public boolean hasPlaceholders() {
        return text.contains(TemplateText.START);
    }

    /**
     * Whether a text is a name of the text language: an ASCII letter or {@code _}, then ASCII letters, digits,
     * {@code _} and {@code -}.
     *
     * @param text the text
     * @return {@code true} when it is one
     */
    public static boolean isName(String text) {
        return TemplateText.isName(text);
    }

    /**
     * The kind alone: the text may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Template[]";
    }

    /**
     * A part of a template.
     */
    public sealed interface Part permits Plain, Name, Call {
    }

    /**
     * Plain text, as it is given.
     *
     * @param text the text
     */
    public record Plain(String text) implements Part {

        /**
         * Creates the part.
         *
         * @param text the text
         * @throws NullPointerException if the text is {@code null}
         */
        public Plain {
            Objects.requireNonNull(text, "text");
        }

        /**
         * The kind alone: the text may hold a secret.
         *
         * @return the text for a log or a message
         */
        @Override
        public String toString() {
            return "Plain[]";
        }
    }

    /**
     * A name, written {@code ${name}}: the text of its value.
     *
     * @param name the name
     */
    public record Name(String name) implements Part {

        /**
         * Creates the part.
         *
         * @param name the name
         * @throws NullPointerException     if the name is {@code null}
         * @throws IllegalArgumentException if the name is blank
         */
        public Name {
            ModelCollections.name(name, "name");
        }
    }

    /**
     * A call of a function, written {@code ${provider.function(...)}}: the text of its value.
     *
     * @param call the call
     */
    public record Call(FunctionCall call) implements Part {

        /**
         * Creates the part.
         *
         * @param call the call
         * @throws NullPointerException if the call is {@code null}
         */
        public Call {
            Objects.requireNonNull(call, "call");
        }
    }
}
