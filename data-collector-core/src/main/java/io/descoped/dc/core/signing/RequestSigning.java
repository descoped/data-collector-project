package io.descoped.dc.core.signing;

import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.signing.ProvidedSigner;
import io.descoped.dc.api.signing.SignedRequest;
import io.descoped.dc.api.signing.SigningKey;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.value.EvaluationException;
import io.descoped.dc.core.value.Values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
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
    private final Function<String, SigningKey> keys;
    // each key by its name, as it was read once for the run: what it is (its algorithms, key id, public key and
    // certificates), never its private bytes, which the key reads again inside each signature
    private final Map<String, SigningKey> read = new ConcurrentHashMap<>();

    /**
     * The signing of a run. Each key is read once for the run, to learn what it is.
     *
     * @param signers the signers of the providers
     * @param values  what the arguments are read with: the settings of the run
     * @param keys    the key of a name in the worker's secrets provider, for an argument of the type {@code key}
     */
    public RequestSigning(SignerProviders signers, Values values, Function<String, SigningKey> keys) {
        this.signers = signers;
        this.values = values;
        this.keys = keys;
    }

    /**
     * The headers that sign a request.
     *
     * @param signer  the signer of the specification
     * @param names   the names the request sees, which an argument may read
     * @param request the request as it will be sent
     * @param read    told the name of each secret an argument reads, before it is read; it may throw to refuse it
     * @param signs   told the name of each key an argument of the type {@code key} names, before it is read; it may
     *                throw to refuse it
     * @return the headers, in the order the signer gave them
     * @throws EvaluationException when the signer cannot be had, an argument reads a name that is not set, or the
     *                             signer fails or gives what it does not name
     */
    public Map<String, String> sign(Signer signer, Map<String, ?> names, SignedRequest request,
                                    Consumer<String> read, Consumer<String> signs) {
        String called = signer.provider() + "." + signer.name();
        ProvidedSigner provided = provided(signer);
        Map<String, Object> arguments = new LinkedHashMap<>();
        Map<String, ArgumentType> types = new LinkedHashMap<>();
        provided.arguments().forEach(argument -> types.put(argument.name(), argument.type()));
        signer.arguments().forEach((name, argument) -> arguments.put(name, types.get(name) == ArgumentType.KEY
                ? key(called, name, argument, signs) : values.argument(argument, names, "the signer " + called, read)));
        Map<String, String> headers;
        try {
            headers = provided.code().sign(request, Collections.unmodifiableMap(arguments));
        } catch (RuntimeException e) {
            // the signer's message is not shown, nor kept as the cause: it may hold an argument
            throw new EvaluationException("The signer " + called + " failed with " + e.getClass().getName());
        }
        if (headers == null || headers.isEmpty()) {
            throw new EvaluationException("The signer " + called + " returned no header");
        }
        Set<String> named = provided.headers().stream().map(name -> name.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        Map<String, String> signed = new LinkedHashMap<>();
        headers.forEach((name, value) -> {
            if (name == null || !named.contains(name.toLowerCase(Locale.ROOT))) {
                throw new EvaluationException("The signer " + called + " returned a header it does not name: "
                        + (name == null ? "none" : name));
            }
            if (value == null) {
                throw new EvaluationException("The signer " + called + " returned the header " + name
                        + " without a value");
            }
            signed.put(name, value);
        });
        return signed;
    }

    /**
     * The keys a signer's arguments of the type {@code key} name, by the argument.
     *
     * @param signer the signer of the specification
     * @return the names of the keys, by the name of the argument
     * @throws EvaluationException when the signer cannot be had, or a key argument is not plain text
     */
    public Map<String, String> keys(Signer signer) {
        String called = signer.provider() + "." + signer.name();
        Map<String, String> named = new LinkedHashMap<>();
        provided(signer).arguments().stream().filter(argument -> argument.type() == ArgumentType.KEY)
                .forEach(argument -> {
                    FunctionArgument given = signer.arguments().get(argument.name());
                    if (given != null) {
                        named.put(argument.name(), keyName(called, argument.name(), given));
                    }
                });
        return named;
    }

    // the name a key argument gives: plain text
    private static String keyName(String called, String name, FunctionArgument argument) {
        if (!(argument instanceof Template(var text))) {
            throw new EvaluationException("The argument " + name + " of the signer " + called + " is a key: the name"
                    + " of a private key in the worker's secrets provider, as plain text");
        }
        return text;
    }

    // a key argument: the name of a private key in the secrets provider, as plain text, given as a SigningKey once the
    // key may sign this request
    private SigningKey key(String called, String name, FunctionArgument argument, Consumer<String> signs) {
        String text = keyName(called, name, argument);
        signs.accept(text);
        try {
            return read.computeIfAbsent(text, keys);
        } catch (IllegalStateException e) {
            throw new EvaluationException("The key of the argument " + name + " of the signer " + called + " cannot"
                    + " sign: " + e.getMessage());
        }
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
                    + " signer no installed provider has");
        }
        return provided;
    }
}
