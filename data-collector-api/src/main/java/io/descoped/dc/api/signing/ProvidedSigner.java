package io.descoped.dc.api.signing;

import io.descoped.dc.api.function.ProvidedFunction;

import java.util.List;
import java.util.Objects;

/**
 * A signer of a {@link SignerProvider}: what it does, its arguments, the headers it adds, and its code. A
 * specification gives each argument by its name, every one and no other, which the check of a specification holds
 * before a run. The headers it adds are secret wherever a run masks a secret header, whatever their names, and a dry
 * run shows each as masked; a signer that gives a header it does not name here fails the request.
 *
 * @param meaning   what the signer does, in one sentence
 * @param arguments its arguments, each with its name, its type and what it is, in order; a text gives each by its
 *                  name
 * @param headers   the names of the headers it adds; at least one
 * @param code      the signer itself
 */
public record ProvidedSigner(String meaning, List<ProvidedFunction.Argument> arguments, List<String> headers,
                             RequestSigner code) {

    /**
     * Creates the signer; the lists are copied.
     *
     * @param meaning   what it does
     * @param arguments its arguments
     * @param headers   the names of the headers it adds
     * @param code      the signer itself
     * @throws NullPointerException if any of them is {@code null}, or a list holds {@code null}
     */
    public ProvidedSigner {
        Objects.requireNonNull(meaning, "meaning");
        arguments = List.copyOf(arguments);
        headers = List.copyOf(headers);
        Objects.requireNonNull(code, "code");
    }
}
