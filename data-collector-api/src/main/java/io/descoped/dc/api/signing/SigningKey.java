package io.descoped.dc.api.signing;

import java.security.PublicKey;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Optional;

/**
 * A key that signs, by its name: a private key in the worker's secrets provider, or the key of a certificate bundle.
 * It signs bytes and tells its algorithms, its key id, its public key and its certificate chain; it never gives the
 * private key. A key in the secrets provider is read into guarded memory for each signature and closed when it is
 * made. dc gives one to a signer of a provider for an argument of the type {@code key}
 * ({@link io.descoped.dc.api.function.ArgumentType#KEY}), and signs the client assertions and grants of an
 * {@code oauth} login with one.
 * <p>
 * The algorithms are the JOSE names of those dc signs with ({@link #ALGORITHMS}), never {@code none} and never a
 * shared key's (HMAC): an RSA key of 2048 bits or more signs with {@code PS256}, {@code RS256}, {@code RS384} and
 * {@code RS512}, an EC key on P-256 with {@code ES256}, an Ed25519 key with {@code EdDSA}. A key that names its own
 * algorithm (a JWK with {@code alg}) signs with that one only.
 */
public interface SigningKey {

    /**
     * The algorithms dc signs with, in the order it prefers them when an issuer takes several.
     */
    List<String> ALGORITHMS = List.of("PS256", "RS256", "RS384", "RS512", "ES256", "EdDSA");

    /**
     * The algorithms the key signs with, among {@link #ALGORITHMS}, in their order.
     *
     * @return the algorithms; at least one
     */
    List<String> algorithms();

    /**
     * The algorithm a signer uses when nothing asks for another: {@code RS256} for an RSA key that names none, which
     * every issuer takes, else the first of {@link #algorithms()}. An {@code oauth} login signs with it when the
     * issuer's metadata names no {@code token_endpoint_auth_signing_alg_values_supported}: an RSA key then signs with
     * {@code RS256}, never {@code PS256}, though {@code PS256} comes first when the issuer lists both.
     *
     * @return the algorithm
     */
    default String algorithm() {
        return algorithms().contains("RS256") ? "RS256" : algorithms().getFirst();
    }

    /**
     * The key id: a JWK's {@code kid}, or else the key's JWK thumbprint (RFC 7638, SHA-256).
     *
     * @return the key id
     */
    String keyId();

    /**
     * The public key.
     *
     * @return the public key
     */
    PublicKey publicKey();

    /**
     * The certificate chain of the key, its own certificate first; empty for a key without one.
     *
     * @return the certificates
     */
    List<X509Certificate> certificates();

    /**
     * The key's own certificate, the first of its chain.
     *
     * @return the certificate; empty for a key without one
     */
    default Optional<X509Certificate> certificate() {
        return certificates().stream().findFirst();
    }

    /**
     * Signs bytes: the signature as JOSE writes it, for ECDSA the two numbers concatenated, not DER.
     *
     * @param algorithm one of {@link #algorithms()}
     * @param content   the bytes to sign
     * @return the signature
     * @throws IllegalArgumentException when the key does not sign with the algorithm
     * @throws IllegalStateException    when the key cannot be read or the signature cannot be made; the message
     *                                  names the key, never its bytes
     */
    byte[] sign(String algorithm, byte[] content);
}
