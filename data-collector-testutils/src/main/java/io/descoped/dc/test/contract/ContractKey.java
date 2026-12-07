package io.descoped.dc.test.contract;

import io.descoped.dc.api.signing.SigningKey;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The key a {@link SignerProviderContract} gives a signer for an argument of the type {@code key}: an EC key on P-256,
 * made for the test, that signs with {@code ES256} as a key of the worker's secrets provider does, and counts its
 * signatures. Its text and its private key are what a signer must never show.
 */
final class ContractKey implements SigningKey {

    private final KeyPair pair;
    private final String marker;
    private final AtomicInteger signatures = new AtomicInteger();

    ContractKey(String marker) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            this.pair = generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("an EC key on P-256 cannot be made", e);
        }
        this.marker = marker;
    }

    @Override
    public List<String> algorithms() {
        return List.of("ES256");
    }

    @Override
    public String keyId() {
        return "contract-key";
    }

    @Override
    public PublicKey publicKey() {
        return pair.getPublic();
    }

    @Override
    public List<X509Certificate> certificates() {
        return List.of();
    }

    @Override
    public byte[] sign(String algorithm, byte[] content) {
        if (!"ES256".equals(algorithm)) {
            throw new IllegalArgumentException("The key signs with ES256 only");
        }
        try {
            Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
            signature.initSign(pair.getPrivate());
            signature.update(content);
            byte[] signed = signature.sign();
            signatures.incrementAndGet();
            return signed;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The key contract-key cannot sign", e);
        }
    }

    /**
     * How many signatures the key made.
     *
     * @return the count
     */
    int signatures() {
        return signatures.get();
    }

    /**
     * What a signer must never show of the key: its text, and its private key as bytes in Base64 and hex.
     *
     * @return the texts
     */
    List<String> secrets() {
        byte[] encoded = pair.getPrivate().getEncoded();
        byte[] scalar = ((ECPrivateKey) pair.getPrivate()).getS().toByteArray();
        return List.of(marker, Base64.getEncoder().encodeToString(encoded),
                Base64.getUrlEncoder().withoutPadding().encodeToString(encoded),
                Base64.getUrlEncoder().withoutPadding().encodeToString(scalar), HexFormat.of().formatHex(scalar));
    }

    /**
     * The key's text, which names a marker a signer must never show.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "ContractKey[" + marker + "]";
    }
}
