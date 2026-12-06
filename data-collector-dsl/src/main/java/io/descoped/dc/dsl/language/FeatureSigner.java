package io.descoped.dc.dsl.language;

import java.util.List;
import java.util.Objects;

/**
 * A signer a feature of signers gives: a text signs requests with it as
 * {@code signed by provider.signer(name = argument, ...)}.
 *
 * @param name      the name of the signer
 * @param meaning   what it does, in one sentence
 * @param arguments its arguments, each given by its name, in order
 * @param headers   the names of the headers it adds
 */
public record FeatureSigner(String name, String meaning, List<FeatureFunction.Argument> arguments,
                            List<String> headers) {

    /**
     * Creates the signer; the lists are copied.
     *
     * @param name      the name
     * @param meaning   what it does
     * @param arguments its arguments
     * @param headers   the names of the headers it adds
     */
    public FeatureSigner {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(meaning, "meaning");
        arguments = List.copyOf(arguments);
        headers = List.copyOf(headers);
    }
}
