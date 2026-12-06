package io.descoped.dc.api.signing;

import java.util.Map;

/**
 * The code of a {@link ProvidedSigner}: a request as it will be sent, and the values of the signer's arguments, to the
 * headers that sign it. It is called before each attempt of the request, so a signature that holds a time or a nonce is
 * made again for each, and what it gives is added after every other header of the request.
 * <p>
 * The arguments are the values the specification gives, by their names: a text is a {@code String}, a whole number a
 * {@code Long}, a boolean a {@code Boolean}, a name the value it holds (as a query gave it), and a setting that is not
 * set is {@code null}. They are secret: a signer never logs them, nor puts them in an exception's message.
 * <p>
 * A signer that throws, or gives a header it does not name, or a header without a value, fails the request before it
 * is sent. The message names the provider and the signer and the class of what was thrown, never its message or a
 * value, since they may hold a secret.
 */
@FunctionalInterface
public interface RequestSigner {

    /**
     * The headers that sign a request.
     *
     * @param request   the request as it will be sent
     * @param arguments the values of the arguments by their names; an unmodifiable map, which may hold {@code null}
     * @return the headers to add, each a name the signer names and its value
     */
    Map<String, String> sign(SignedRequest request, Map<String, Object> arguments);
}
