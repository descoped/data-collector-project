package io.descoped.dc.core.signing;

import io.descoped.dc.api.model.Signer;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.api.signing.ProvidedSigner;
import io.descoped.dc.api.signing.SignedRequest;
import io.descoped.dc.core.value.EvaluationException;
import io.descoped.dc.core.value.Values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The signing of one request by a {@code signed by} of its specification: the signer is found among the providers by
 * its provider's name and its own, its arguments are given their values with the names the request sees, and it is
 * called with the request as it will be sent. What it gives is checked: each header one it names, with a value. A
 * signer that throws, gives nothing, or gives a header it does not name or one without a value, fails the request
 * with a message that names the provider, the signer and, for a header, its name: never a value, nor what the signer
 * threw beside its class, since either may hold a secret.
 */
public final class RequestSigning {

    private final SignerProviders signers;
    private final Values values;

    /**
     * The signing of a run.
     *
     * @param signers the signers of the providers
     * @param values  what the arguments are read with: the settings of the run
     */
    public RequestSigning(SignerProviders signers, Values values) {
        this.signers = signers;
        this.values = values;
    }

    /**
     * The headers that sign a request.
     *
     * @param signer  the signer of the specification
     * @param names   the names the request sees, which an argument may read
     * @param request the request as it will be sent
     * @return the headers, in the order the signer gave them
     * @throws EvaluationException when the signer cannot be had, an argument reads a name that is not set, or the
     *                             signer fails or gives what it does not name
     */
    public Map<String, String> sign(Signer signer, Map<String, ?> names, SignedRequest request) {
        String called = signer.provider() + "." + signer.name();
        ProvidedSigner provided = provided(signer);
        Map<String, Object> arguments = new LinkedHashMap<>();
        signer.arguments().forEach((name, argument) -> arguments.put(name, values.argument(argument, names,
                "the signer " + called)));
        Map<String, String> headers;
        try {
            headers = provided.code().sign(request, Collections.unmodifiableMap(arguments));
        } catch (RuntimeException e) {
            // the signer's message is not shown, nor kept as the cause: it may hold an argument
            throw new EvaluationException("The signer " + called + " failed with " + e.getClass().getName());
        }
        if (headers == null || headers.isEmpty()) {
            throw new EvaluationException("The signer " + called + " gave no header");
        }
        Set<String> named = provided.headers().stream().map(name -> name.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        Map<String, String> signed = new LinkedHashMap<>();
        headers.forEach((name, value) -> {
            if (name == null || !named.contains(name.toLowerCase(Locale.ROOT))) {
                throw new EvaluationException("The signer " + called + " gave a header it does not name: "
                        + (name == null ? "none" : name));
            }
            if (value == null) {
                throw new EvaluationException("The signer " + called + " gave the header " + name
                        + " without a value");
            }
            signed.put(name, value);
        });
        return signed;
    }

    /**
     * The headers a signer adds, each masked, as a dry run shows them: it calls no signer.
     *
     * @param signer the signer of the specification
     * @return the headers by name, each {@link Masking#MASK}
     * @throws EvaluationException when the signer cannot be had
     */
    public Map<String, String> masked(Signer signer) {
        Map<String, String> masked = new LinkedHashMap<>();
        provided(signer).headers().forEach(name -> masked.put(name, Masking.MASK));
        return masked;
    }

    private ProvidedSigner provided(Signer signer) {
        ProvidedSigner provided = signers.find(signer.provider(), signer.name());
        if (provided == null) {
            throw new EvaluationException("The signer " + signer.provider() + "." + signer.name() + " names a"
                    + " signer no provider gives");
        }
        return provided;
    }
}
