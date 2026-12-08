package io.descoped.dc.core.value;

import io.descoped.dc.core.security.Masking;

/**
 * Where the secrets a specification names with {@code secret 'name'} are read: the worker's secrets provider. A
 * secret is read into guarded memory and closed once its text is copied where it goes, a {@link WipedText}.
 */
public interface SecretSource {

    /**
     * A source that has no secrets provider: every read fails, so a specification that names a secret fails closed.
     */
    SecretSource NONE = (name, text) -> {
        throw new EvaluationException("The secret '" + name + "' cannot be read: the worker has no secrets provider"
                + " (data.collector.secrets.provider)");
    };

    /**
     * A source a dry run reads with: it reads no secret and writes the mask in its place, so a dry run shows where a
     * secret goes and never what it is.
     */
    SecretSource MASKED = (_, text) -> text.append(Masking.MASK);

    /**
     * Appends the text of a secret, read as strict UTF-8, to a text being filled in; the guarded copy is closed when
     * it returns.
     *
     * @param name the name of the secret
     * @param text the text it is appended to
     * @throws EvaluationException when the secret cannot be read; the message names it, never its value
     */
    void append(String name, WipedText text);

    /**
     * The text of a secret.
     *
     * @param name the name of the secret
     * @return the text
     * @throws EvaluationException when the secret cannot be read
     */
    default String text(String name) {
        try (WipedText text = new WipedText()) {
            append(name, text);
            return text.text();
        }
    }
}
