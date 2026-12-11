package io.descoped.dc.testkit.key;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * A private key made for a test, never stored, which a run of dc reads as an operator's key: its text is PKCS#8 as PEM
 * ({@code -----BEGIN PRIVATE KEY-----}, its lines of 64 characters), which a case gives as a secret
 * ({@code SpecificationCase.secrets}, where a value may have more than one line) for a signer's argument of type
 * {@code key} or a login's {@code client key}. The test checks what was signed with its public key:
 * <pre>{@code
 * TestKey key = TestKey.ec();
 * engineCase.secrets(directory, Map.of("signing-key", key.pem())).bindOrigins("signing-key", ORIGIN);
 * ...
 * assertTrue(TestKey.verifies(key.publicKey(), "ES256", signed, signature));
 * }</pre>
 * Each kind signs with the algorithms dc chooses for it: an EC key on P-256 with {@code ES256}, an RSA key of 2048 bits
 * with {@code PS256} and {@code RS256}, and an Ed25519 key with {@code EdDSA}.
 */
public final class TestKey {

    private static final int PEM_LINE = 64;

    private final KeyPair pair;
    private final List<String> algorithms;

    private TestKey(KeyPair pair, List<String> algorithms) {
        this.pair = pair;
        this.algorithms = algorithms;
    }

    /**
     * An EC key on P-256, which signs with {@code ES256}.
     *
     * @return the key
     */
    public static TestKey ec() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return new TestKey(generator.generateKeyPair(), List.of("ES256"));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("An EC key on P-256 cannot be made", e);
        }
    }

    /**
     * An RSA key of 2048 bits, which signs with {@code PS256} and {@code RS256}.
     *
     * @return the key
     */
    public static TestKey rsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return new TestKey(generator.generateKeyPair(), List.of("PS256", "RS256"));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("An RSA key cannot be made", e);
        }
    }

    /**
     * An Ed25519 key, which signs with {@code EdDSA}.
     *
     * @return the key
     */
    public static TestKey ed25519() {
        try {
            return new TestKey(KeyPairGenerator.getInstance("Ed25519").generateKeyPair(), List.of("EdDSA"));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("An Ed25519 key cannot be made", e);
        }
    }

    /**
     * The key's text, as an operator's secret holds it: PKCS#8 as PEM, with its line breaks.
     *
     * @return the text
     */
    public String pem() {
        String encoded = Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
        StringBuilder text = new StringBuilder("-----BEGIN PRIVATE KEY-----\n");
        for (int at = 0; at < encoded.length(); at += PEM_LINE) {
            text.append(encoded, at, Math.min(encoded.length(), at + PEM_LINE)).append('\n');
        }
        return text.append("-----END PRIVATE KEY-----\n").toString();
    }

    /**
     * The public key, which checks what the key signed.
     *
     * @return the public key
     */
    public PublicKey publicKey() {
        return pair.getPublic();
    }

    /**
     * The algorithms of JOSE the key signs with, the one dc prefers first.
     *
     * @return the algorithms
     */
    public List<String> algorithms() {
        return algorithms;
    }

    /**
     * Whether a signature of JOSE (RFC 7518; for {@code ES256} the two numbers of 32 bytes each, as JWS writes them) is
     * one the public key's private key made over the content. An HMAC or {@code none} is never one.
     *
     * @param key       the public key
     * @param algorithm {@code ES256}, {@code RS256}, {@code RS384}, {@code RS512}, {@code PS256} or {@code EdDSA}
     * @param content   what was signed
     * @param signature the signature
     * @return whether it holds
     */
    public static boolean verifies(PublicKey key, String algorithm, byte[] content, byte[] signature) {
        Objects.requireNonNull(key, "key");
        try {
            Signature verifier = switch (String.valueOf(algorithm)) {
                case "ES256" -> Signature.getInstance("SHA256withECDSAinP1363Format");
                case "RS256" -> Signature.getInstance("SHA256withRSA");
                case "RS384" -> Signature.getInstance("SHA384withRSA");
                case "RS512" -> Signature.getInstance("SHA512withRSA");
                case "PS256" -> {
                    Signature pss = Signature.getInstance("RSASSA-PSS");
                    pss.setParameter(new PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1));
                    yield pss;
                }
                case "EdDSA" -> Signature.getInstance("Ed25519");
                default -> null;
            };
            if (verifier == null) {
                return false;
            }
            verifier.initVerify(key);
            verifier.update(content);
            return verifier.verify(signature);
        } catch (GeneralSecurityException | IllegalArgumentException _) {
            return false;
        }
    }

    /**
     * The key's kind and algorithms, never its private part.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "TestKey[" + pair.getPublic().getAlgorithm() + " " + algorithms + "]";
    }
}
