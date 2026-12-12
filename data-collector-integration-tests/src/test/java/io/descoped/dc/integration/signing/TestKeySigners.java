package io.descoped.dc.integration.signing;

import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.signing.ProvidedSigner;
import io.descoped.dc.api.signing.SignedRequest;
import io.descoped.dc.api.signing.SignerProvider;
import io.descoped.dc.api.signing.SigningKey;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Gives the signer {@code jws.sign}, registered in this module's test resources, as a deployment registers its own:
 * the feature {@code jws 1}, whose one argument, {@code key}, is of the type {@code key}. dc gives it a
 * {@link SigningKey}, a handle on a private key in the worker's secrets provider, and the signer signs the method, the
 * path with its query and the body with the key's algorithm, and adds {@code X-Key-Id}, {@code X-Alg} and
 * {@code X-Jws-Signature}. It keeps every argument it was given ({@link #given}), so that a test can see that what it
 * got is the handle and never the key.
 */
public final class TestKeySigners implements SignerProvider {

    /**
     * The header with the key's id.
     */
    public static final String KEY_ID = "X-Key-Id";
    /**
     * The header with the algorithm.
     */
    public static final String ALG = "X-Alg";
    /**
     * The header with the signature, Base64url without padding.
     */
    public static final String SIGNATURE = "X-Jws-Signature";

    private static final List<Object> GIVEN = new CopyOnWriteArrayList<>();

    @Override
    public String name() {
        return "jws";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "Signs a request with a private key of the worker's secrets provider, as a sample of a deployment's own"
                + " signers.";
    }

    @Override
    public Map<String, ProvidedSigner> signers() {
        Map<String, ProvidedSigner> signers = new LinkedHashMap<>();
        signers.put("sign", new ProvidedSigner("Signs the method, the path with its query and the body with the key's"
                + " algorithm.",
                List.of(new ProvidedFunction.Argument("key", ArgumentType.KEY, "the private key that signs")),
                List.of(KEY_ID, ALG, SIGNATURE),
                (request, arguments) -> {
                    Object argument = arguments.get("key");
                    GIVEN.add(argument);
                    SigningKey key = (SigningKey) argument;
                    String algorithm = key.algorithm();
                    Map<String, String> headers = new LinkedHashMap<>();
                    headers.put(KEY_ID, key.keyId());
                    headers.put(ALG, algorithm);
                    headers.put(SIGNATURE, Base64.getUrlEncoder().withoutPadding().encodeToString(key.sign(algorithm,
                            content(request.method(), pathAndQuery(request), request.body()))));
                    return headers;
                }));
        return signers;
    }

    /**
     * What the signer signs of a request: the method, the path with its query and the body, for a test to verify the
     * signature against.
     *
     * @param method       the method
     * @param pathAndQuery the path with its query, as sent
     * @param body         the body
     * @return the bytes
     */
    public static byte[] content(String method, String pathAndQuery, byte[] body) {
        byte[] head = (method + "\n" + pathAndQuery + "\n").getBytes(StandardCharsets.UTF_8);
        byte[] content = new byte[head.length + body.length];
        System.arraycopy(head, 0, content, 0, head.length);
        System.arraycopy(body, 0, content, head.length, body.length);
        return content;
    }

    /**
     * The arguments the signer was given, each call's {@code key}, since the last {@link #forget}.
     *
     * @return the arguments
     */
    public static List<Object> given() {
        return List.copyOf(GIVEN);
    }

    /**
     * Forgets the arguments it was given.
     */
    public static void forget() {
        GIVEN.clear();
    }

    private static String pathAndQuery(SignedRequest request) {
        String query = request.url().getRawQuery();
        return request.url().getRawPath() + (query == null ? "" : "?" + query);
    }
}
