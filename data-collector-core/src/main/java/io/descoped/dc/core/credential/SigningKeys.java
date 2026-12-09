package io.descoped.dc.core.credential;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.crypto.impl.ECDSA;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.jwk.OctetSequenceKey;
import com.nimbusds.jose.util.Base64URL;
import io.descoped.dc.api.signing.SigningKey;
import io.descoped.dc.core.security.CertificateContext;
import io.descoped.dc.core.value.EvaluationException;
import org.bouncycastle.asn1.nist.NISTNamedCurves;
import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.EdECPrivateKey;
import java.security.interfaces.EdECPublicKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.EdECPoint;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.EdECPublicKeySpec;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.NamedParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.PSSParameterSpec;
import java.security.spec.RSAPublicKeySpec;
import java.text.ParseException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * The {@link SigningKey}s of a run: the key of a certificate bundle, or a private key in the worker's secrets
 * provider by its name. A key in the secrets provider is a JWK (RSA, EC on P-256, or OKP on Ed25519, with its private
 * part) or PKCS#8, PEM ({@code -----BEGIN PRIVATE KEY-----}) or DER. It is read once when the key is made, to learn
 * its algorithms, its key id and its public key, and again for each signature, inside the secrets client's callback:
 * the parsed private key lives on the heap only for that signature, and the guarded copy is closed when it is made.
 * <p>
 * The rules of RFC 8725: an allow-list of algorithms ({@link SigningKey#ALGORITHMS}), never {@code none}; a shared
 * key (a JWK of type {@code oct}) is refused, as is an RSA key of fewer than 2048 bits, an EC key on another curve than
 * P-256, and a JWK whose {@code alg} is not on the list or not one its key signs with. A failure names the key, never
 * its bytes.
 */
public final class SigningKeys {

    private static final List<String> RSA = List.of("PS256", "RS256", "RS384", "RS512");
    private static final int RSA_BITS = 2048;
    // the JCA's name of the keys and signatures of Ed25519, and the JWS name of ECDSA on P-256 with SHA-256
    private static final String ED25519 = "Ed25519";
    private static final String ES256 = "ES256";
    private static final int ES256_LENGTH = 64;
    private static final X9ECParameters P256 = NISTNamedCurves.getByName("P-256");

    private SigningKeys() {
    }

    /**
     * The key of a certificate bundle, with its certificates.
     *
     * @param name   the name of the bundle, for a failure
     * @param bundle the loaded bundle
     * @return the key
     * @throws IllegalStateException when the bundle's key is not one dc signs with
     */
    public static SigningKey of(String name, CertificateContext bundle) {
        PrivateKey privateKey = bundle.keyPair().getPrivate();
        PublicKey publicKey = bundle.keyPair().getPublic();
        Parsed parsed = new Parsed(privateKey, publicKey, null, null);
        List<String> algorithms = algorithms("the certificate bundle '" + name + "'", parsed);
        return new Key("the certificate bundle '" + name + "'", algorithms, thumbprint(publicKey), publicKey,
                List.of(bundle.clientCertificates()), algorithm -> privateKey);
    }

    /**
     * A private key in the secrets provider: read now to learn what it is, and again for each signature.
     *
     * @param name  the name of the secret
     * @param store the worker's credentials
     * @return the key
     * @throws IllegalStateException when the secret is not a private key dc signs with
     */
    public static SigningKey of(String name, CredentialStore store) {
        String what = "the key '" + name + "'";
        Parsed parsed = store.withBytes(name, bytes -> parse(what, bytes));
        List<String> algorithms = algorithms(what, parsed);
        String keyId = parsed.keyId() != null ? parsed.keyId() : thumbprint(parsed.publicKey());
        return new Key(what, algorithms, keyId, parsed.publicKey(), List.of(),
                algorithm -> store.withBytes(name, bytes -> parse(what, bytes)).privateKey());
    }

    // what a secret holds: a JWK, or PKCS#8 as PEM or DER
    private static Parsed parse(String what, byte[] bytes) {
        int first = 0;
        while (first < bytes.length && Character.isWhitespace(bytes[first])) {
            first++;
        }
        try {
            if (first < bytes.length && bytes[first] == '{') {
                return jwk(what, JWK.parse(new String(bytes, StandardCharsets.UTF_8)));
            }
            return pkcs8(what, first < bytes.length && bytes[first] == '-' ? pem(what, bytes) : bytes);
        } catch (ParseException | JOSEException | GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException(what + " is not a private key dc reads, a JWK or PKCS#8: "
                    + e.getClass().getSimpleName());
        }
    }

    private static Parsed jwk(String what, JWK jwk) throws JOSEException, GeneralSecurityException {
        String alg = jwk.getAlgorithm() == null ? null : jwk.getAlgorithm().getName();
        if (jwk instanceof OctetSequenceKey) {
            throw new IllegalStateException(what + " is a shared key (HMAC), which dc never signs with");
        }
        if (!jwk.isPrivate()) {
            throw new IllegalStateException(what + " has no private part");
        }
        return switch (jwk) {
            case com.nimbusds.jose.jwk.RSAKey rsa -> new Parsed(rsa.toPrivateKey(), rsa.toPublicKey(), alg,
                    jwk.getKeyID());
            case ECKey ec -> {
                if (!Curve.P_256.equals(ec.getCurve())) {
                    throw new IllegalStateException(what + " is an EC key on another curve than P-256");
                }
                yield new Parsed(ec.toPrivateKey(), ec.toPublicKey(), alg, jwk.getKeyID());
            }
            case OctetKeyPair okp -> {
                if (!Curve.Ed25519.equals(okp.getCurve())) {
                    throw new IllegalStateException(what + " is an OKP key on another curve than Ed25519");
                }
                KeyFactory factory = KeyFactory.getInstance(ED25519);
                yield new Parsed(factory.generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519,
                        okp.getDecodedD())), ed25519(okp.getDecodedX()), alg, jwk.getKeyID());
            }
            default -> throw new IllegalStateException(what + " is a key of a type dc does not sign with");
        };
    }

    private static byte[] pem(String what, byte[] bytes) {
        String text = new String(bytes, StandardCharsets.US_ASCII);
        String begin = "-----BEGIN PRIVATE KEY-----";
        int start = text.indexOf(begin);
        int end = text.indexOf("-----END PRIVATE KEY-----");
        if (start < 0 || end < start) {
            throw new IllegalStateException(what + " is PEM without a PKCS#8 private key (BEGIN PRIVATE KEY)");
        }
        return Base64.getMimeDecoder().decode(text.substring(start + begin.length(), end));
    }

    private static Parsed pkcs8(String what, byte[] der) throws GeneralSecurityException {
        PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(der);
        for (String type : List.of("RSA", "EC", ED25519)) {
            PrivateKey key;
            try {
                key = KeyFactory.getInstance(type).generatePrivate(spec);
            } catch (GeneralSecurityException _) {
                continue;
            }
            return new Parsed(key, publicOf(what, key), null, null);
        }
        throw new IllegalStateException(what + " is PKCS#8 of a key that is not RSA, EC or Ed25519");
    }

    // the public key of a private key: RSA's from its CRT form, EC's and Ed25519's computed
    private static PublicKey publicOf(String what, PrivateKey key) throws GeneralSecurityException {
        return switch (key) {
            case RSAPrivateCrtKey rsa -> KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(
                    rsa.getModulus(), rsa.getPublicExponent()));
            case ECPrivateKey ec -> {
                if (!ec.getParams().getOrder().equals(P256.getN())) {
                    throw new IllegalStateException(what + " is an EC key on another curve than P-256");
                }
                org.bouncycastle.math.ec.ECPoint q = P256.getG().multiply(ec.getS()).normalize();
                yield KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(
                        q.getAffineXCoord().toBigInteger(), q.getAffineYCoord().toBigInteger()), ec.getParams()));
            }
            case EdECPrivateKey ed -> {
                byte[] raw = ed.getBytes().orElseThrow(() -> new IllegalStateException(what + " has no private"
                        + " part"));
                try {
                    yield ed25519(new Ed25519PrivateKeyParameters(raw, 0).generatePublicKey().getEncoded());
                } finally {
                    Arrays.fill(raw, (byte) 0);
                }
            }
            default -> throw new IllegalStateException(what + " is an RSA key without its public exponent");
        };
    }

    // an Ed25519 public key from its encoding: y little-endian, the top bit of the last byte the parity of x
    private static PublicKey ed25519(byte[] encoded) throws GeneralSecurityException {
        byte[] y = encoded.clone();
        boolean xOdd = (y[y.length - 1] & 0x80) != 0;
        y[y.length - 1] &= 0x7f;
        for (int i = 0, j = y.length - 1; i < j; i++, j--) {
            byte b = y[i];
            y[i] = y[j];
            y[j] = b;
        }
        return KeyFactory.getInstance(ED25519).generatePublic(new EdECPublicKeySpec(NamedParameterSpec.ED25519,
                new EdECPoint(xOdd, new BigInteger(1, y))));
    }

    private static byte[] ed25519Encoded(EdECPublicKey key) {
        byte[] y = key.getPoint().getY().toByteArray();
        byte[] encoded = new byte[32];
        for (int i = 0; i < y.length && i < 32; i++) {
            encoded[i] = y[y.length - 1 - i];
        }
        if (key.getPoint().isXOdd()) {
            encoded[31] |= (byte) 0x80;
        }
        return encoded;
    }

    // the algorithms of a key: of its type, or the one its JWK names, which must be on the list and fit the key
    private static List<String> algorithms(String what, Parsed parsed) {
        List<String> algorithms = switch (parsed.publicKey()) {
            case RSAPublicKey rsa -> {
                if (rsa.getModulus().bitLength() < RSA_BITS) {
                    throw new IllegalStateException(what + " is an RSA key of fewer than " + RSA_BITS + " bits");
                }
                yield RSA;
            }
            case ECPublicKey ec -> {
                if (!ec.getParams().getOrder().equals(P256.getN())) {
                    throw new IllegalStateException(what + " is an EC key on another curve than P-256");
                }
                yield List.of(ES256);
            }
            case EdECPublicKey _ -> List.of("EdDSA");
            default -> throw new IllegalStateException(what + " is a key of a type dc does not sign with");
        };
        if (parsed.algorithm() == null) {
            return algorithms;
        }
        if (!algorithms.contains(parsed.algorithm())) {
            throw new IllegalStateException(what + " names the algorithm " + parsed.algorithm() + ", which dc does"
                    + " not sign this key with; it signs it with " + String.join(", ", algorithms));
        }
        return List.of(parsed.algorithm());
    }

    // the JWK thumbprint of a public key (RFC 7638, SHA-256)
    private static String thumbprint(PublicKey key) {
        try {
            return switch (key) {
                case RSAPublicKey rsa -> new com.nimbusds.jose.jwk.RSAKey.Builder(rsa).build().computeThumbprint()
                        .toString();
                case ECPublicKey ec -> new ECKey.Builder(Curve.P_256, ec).build().computeThumbprint().toString();
                case EdECPublicKey ed -> new OctetKeyPair.Builder(Curve.Ed25519, Base64URL.encode(ed25519Encoded(ed)))
                        .build().computeThumbprint().toString();
                default -> throw new IllegalStateException("a key of a type dc does not sign with");
            };
        } catch (JOSEException e) {
            throw new IllegalStateException("The thumbprint of a key cannot be made: " + e.getClass().getSimpleName());
        }
    }

    // a key's private part, its public key, the algorithm its JWK names and its kid, each null when it has none
    private record Parsed(PrivateKey privateKey, PublicKey publicKey, String algorithm, String keyId) {
        @Override
        public String toString() {
            return "Parsed[algorithm=" + algorithm + ", keyId=" + keyId + "]";
        }
    }

    // where the private key comes from, for one signature
    @FunctionalInterface
    private interface PrivatePart {
        PrivateKey get(String algorithm);
    }

    private record Key(String what, List<String> algorithms, String keyId, PublicKey publicKey,
                       List<X509Certificate> certificates, PrivatePart privatePart) implements SigningKey {

        Key {
            algorithms = List.copyOf(algorithms);
            certificates = List.copyOf(certificates);
        }

        @Override
        public byte[] sign(String algorithm, byte[] content) {
            Objects.requireNonNull(content, "content");
            if (!algorithms.contains(algorithm)) {
                throw new IllegalArgumentException(what + " does not sign with " + algorithm);
            }
            try {
                Signature signature = signature(algorithm);
                signature.initSign(privateKey(algorithm));
                signature.update(content);
                byte[] signed = signature.sign();
                return algorithm.equals(ES256) ? ECDSA.transcodeSignatureToConcat(signed, ES256_LENGTH) : signed;
            } catch (GeneralSecurityException | JOSEException e) {
                throw new IllegalStateException(what + " could not sign with " + algorithm + ": "
                        + e.getClass().getSimpleName());
            }
        }

        // the private key, read now; a secret that cannot be read fails as the contract says, naming the key
        private PrivateKey privateKey(String algorithm) {
            try {
                return privatePart.get(algorithm);
            } catch (EvaluationException e) {
                throw new IllegalStateException(what + " cannot be read: " + e.getMessage());
            }
        }

        private static Signature signature(String algorithm) throws GeneralSecurityException {
            return switch (algorithm) {
                case "RS256" -> Signature.getInstance("SHA256withRSA");
                case "RS384" -> Signature.getInstance("SHA384withRSA");
                case "RS512" -> Signature.getInstance("SHA512withRSA");
                case "PS256" -> {
                    Signature pss = Signature.getInstance("RSASSA-PSS");
                    pss.setParameter(new PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1));
                    yield pss;
                }
                case ES256 -> Signature.getInstance("SHA256withECDSA");
                case "EdDSA" -> Signature.getInstance(ED25519);
                default -> throw new IllegalArgumentException("not an algorithm dc signs with");
            };
        }

        @Override
        public String toString() {
            return "SigningKey[" + what + ", algorithms=" + algorithms + ", keyId=" + keyId + "]";
        }
    }
}
