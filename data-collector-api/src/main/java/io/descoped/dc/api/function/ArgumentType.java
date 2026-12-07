package io.descoped.dc.api.function;

/**
 * The type of an argument of a {@link ProvidedFunction}, as the value of the argument comes to the function: what a
 * call's argument may be, and what the function is given.
 */
public enum ArgumentType {

    /**
     * A text: a raw literal, a setting, or a name whose value is text; the function is given a {@code String}.
     */
    TEXT("text"),

    /**
     * A whole number; the function is given a {@code Long}.
     */
    WHOLE_NUMBER("whole number"),

    /**
     * {@code true} or {@code false}; the function is given a {@code Boolean}.
     */
    BOOLEAN("boolean"),

    /**
     * Any value: a text, a whole number, a decimal, a boolean, or {@code null} for a name or a setting without one.
     */
    ANY("any"),

    /**
     * A key that signs, for a signer only: the text gives the name of a private key in the worker's secrets provider
     * as plain text, and the signer is given a {@link io.descoped.dc.api.signing.SigningKey}, never the key's bytes.
     */
    KEY("key");

    private final String written;

    ArgumentType(String written) {
        this.written = written;
    }

    /**
     * The type as people read it, and as the description of a feature writes it.
     *
     * @return the text, such as {@code whole number}
     */
    public String written() {
        return written;
    }
}
