package io.descoped.dc.integration.signing;

import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.signing.ProvidedSigner;
import io.descoped.dc.api.signing.SignedRequest;
import io.descoped.dc.api.signing.SignerProvider;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Gives the signer {@code hmac.sha256}, registered in this module's test resources, as a deployment registers its own:
 * the feature {@code hmac 1}. It signs the method, the path with its query, a number used once and the body with
 * HMAC-SHA256 under the secret it is given, and adds {@code X-Key-Id}, {@code X-Nonce} and {@code X-Signature}. The
 * number is new on every call, so a request tried again carries a new signature.
 */
public final class TestSigners implements SignerProvider {

    /**
     * The header that names the key.
     */
    public static final String KEY_ID = "X-Key-Id";
    /**
     * The header with the number used once.
     */
    public static final String NONCE = "X-Nonce";
    /**
     * The header with the signature.
     */
    public static final String SIGNATURE = "X-Signature";

    private static final AtomicLong NONCES = new AtomicLong();

    @Override
    public String name() {
        return "hmac";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "Signs a request with HMAC-SHA256, as a sample of a deployment's own signers.";
    }

    @Override
    public Map<String, ProvidedSigner> signers() {
        Map<String, ProvidedSigner> signers = new LinkedHashMap<>();
        signers.put("sha256", new ProvidedSigner("Signs the method, the path with its query, a number used once and"
                + " the body with HMAC-SHA256.",
                List.of(new ProvidedFunction.Argument("keyId", ArgumentType.TEXT, "the name of the key"),
                        new ProvidedFunction.Argument("secret", ArgumentType.TEXT, "the key")),
                List.of(KEY_ID, NONCE, SIGNATURE),
                (request, arguments) -> {
                    String nonce = Long.toString(NONCES.incrementAndGet());
                    Map<String, String> headers = new LinkedHashMap<>();
                    headers.put(KEY_ID, String.valueOf(arguments.get("keyId")));
                    headers.put(NONCE, nonce);
                    headers.put(SIGNATURE, signature(String.valueOf(arguments.get("secret")), request.method(),
                            pathAndQuery(request), nonce, request.body()));
                    return headers;
                }));
        return signers;
    }

    /**
     * The signature of a request as the signer makes it, for a test to compare with what the source got.
     *
     * @param secret      the key
     * @param method      the method
     * @param pathAndQuery the path with its query, as sent
     * @param nonce       the number used once
     * @param body        the body
     * @return the signature, in lower case hex
     */
    public static String signature(String secret, String method, String pathAndQuery, String nonce, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((method + "\n" + pathAndQuery + "\n" + nonce + "\n").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String pathAndQuery(SignedRequest request) {
        String query = request.url().getRawQuery();
        return request.url().getRawPath() + (query == null ? "" : "?" + query);
    }
}
