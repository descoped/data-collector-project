package io.descoped.dc.core.value;

import java.util.Objects;

/**
 * The value of a name that holds a secret ({@code parameter password = secret 'name'}): the secret by its name, not
 * its text. The run's variables hold this, never the secret: {@link Values#fill} reads the secret where a text of a
 * request is filled in, and {@link ValueText} refuses to write it anywhere else, so a secret never reaches the stream,
 * a page mark, a query or a log.
 *
 * @param name the name of the secret in the secrets provider
 */
public record SecretText(String name) {

    /**
     * Creates the value.
     *
     * @param name the name
     * @throws NullPointerException if the name is {@code null}
     */
    public SecretText {
        Objects.requireNonNull(name, "name");
    }
}
