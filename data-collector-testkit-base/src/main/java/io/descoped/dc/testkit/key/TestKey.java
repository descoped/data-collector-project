package io.descoped.dc.testkit.key;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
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
 * <p>
 * A key may have a certificate: an RSA key whose certificate it signs itself ({@link #certified(String)}), or one a
 * certified key issues ({@link #issue(String)}), each valid from a day ago to a day ahead. Its certificate bundle
 * ({@link #bundle(Path, String)}) is the folder dc's certificate scanner reads, a {@code secret.properties} beside the
 * key and the certificate as PEM, which a case gives its workers with {@code SpecificationCase.certificates}:
 * <pre>{@code
 * TestKey business = TestKey.certified("dc-collector");
 * business.bundle(folder, "business-certs");
 * engineCase.certificates(folder);
 * }</pre>
 */
public final class TestKey {

    /**
     * The passphrase the {@code secret.properties} of every bundle names.
     */
    public static final String PASSPHRASE = "changeit";

    private static final int PEM_LINE = 64;
    private static final String SIGNED_WITH = "SHA256withRSA";
    private static final Duration VALID = Duration.ofDays(1);

    private final KeyPair pair;
    private final List<String> algorithms;
    // the key's certificate, or null for a key without one
    private final X509Certificate certificate;

    private TestKey(KeyPair pair, List<String> algorithms) {
        this(pair, algorithms, null);
    }

    private TestKey(KeyPair pair, List<String> algorithms, X509Certificate certificate) {
        this.pair = pair;
        this.algorithms = algorithms;
        this.certificate = certificate;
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
     * An RSA key of 2048 bits with a certificate it signs itself, for its common name, valid from a day ago to a day
     * ahead: a business certificate, a client certificate of TLS, or the certificate of an issuer of others.
     *
     * @param commonName the certificate's common name, its subject {@code CN=<commonName>}
     * @return the key
     */
    public static TestKey certified(String commonName) {
        Objects.requireNonNull(commonName, "commonName");
        TestKey key = rsa();
        X500Name subject = new X500Name("CN=" + commonName);
        return new TestKey(key.pair, key.algorithms, sign(subject, subject, key.pair.getPublic(),
                key.pair.getPrivate()));
    }

    /**
     * A new RSA key whose certificate this key issues: its issuer is this key's certificate's subject, and this key
     * signs it.
     *
     * @param commonName the new certificate's common name
     * @return the new key
     * @throws IllegalStateException when this key has no certificate
     */
    public TestKey issue(String commonName) {
        Objects.requireNonNull(commonName, "commonName");
        X509Certificate issuer = certificate();
        TestKey key = rsa();
        return new TestKey(key.pair, key.algorithms, sign(X500Name.getInstance(
                issuer.getSubjectX500Principal().getEncoded()), new X500Name("CN=" + commonName),
                key.pair.getPublic(), pair.getPrivate()));
    }

    // a certificate of a public key, signed with the issuer's private key, valid from a day ago to a day ahead
    private static X509Certificate sign(X500Name issuer, X500Name subject, PublicKey key, PrivateKey signer) {
        Instant now = Instant.now();
        try {
            return new JcaX509CertificateConverter().getCertificate(new JcaX509v3CertificateBuilder(issuer,
                    new BigInteger(64, new SecureRandom()).add(BigInteger.ONE), Date.from(now.minus(VALID)),
                    Date.from(now.plus(VALID)), subject, key)
                    .build(new JcaContentSignerBuilder(SIGNED_WITH).build(signer)));
        } catch (GeneralSecurityException | OperatorCreationException e) {
            throw new IllegalStateException("A certificate cannot be made", e);
        }
    }

    /**
     * The key's certificate.
     *
     * @return the certificate
     * @throws IllegalStateException when the key has none: it was not made with {@link #certified(String)} or
     *                               {@link #issue(String)}
     */
    public X509Certificate certificate() {
        if (certificate == null) {
            throw new IllegalStateException("The key has no certificate: make it with certified or issue");
        }
        return certificate;
    }

    /**
     * The key's certificate as PEM ({@code -----BEGIN CERTIFICATE-----}), with its line breaks.
     *
     * @return the text
     * @throws IllegalStateException when the key has no certificate
     */
    public String certificatePem() {
        return pem(certificate());
    }

    /**
     * A certificate as PEM ({@code -----BEGIN CERTIFICATE-----}), with its line breaks: the certificate of a key, or
     * one a test trusts, such as a simulated server's.
     *
     * @param certificate the certificate
     * @return the text
     */
    public static String pem(X509Certificate certificate) {
        try {
            return pem("CERTIFICATE", certificate.getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The certificate cannot be encoded", e);
        }
    }

    /**
     * Writes the key's certificate bundle, as an operator's folder of bundles holds it: the folder
     * {@code <folder>/<name>} with a {@code secret.properties} that names the passphrase ({@link #PASSPHRASE}), the
     * private key ({@code key.pem}, PKCS#8 as PEM) and the certificate ({@code cert.pem}), beside those two files.
     *
     * @param folder the folder of bundles, which dc's certificate scanner reads
     * @param name   the bundle's name, the name a text gives it
     * @return the bundle's folder
     * @throws IllegalStateException when the key has no certificate
     * @throws IllegalArgumentException when the name is not that of one folder
     */
    public Path bundle(Path folder, String name) {
        String certificateText = certificatePem();
        Path bundle = folder.resolve(Objects.requireNonNull(name, "name")).normalize();
        if (!folder.normalize().equals(bundle.getParent())) {
            throw new IllegalArgumentException("A bundle's name is that of one folder: " + name);
        }
        try {
            Files.createDirectories(bundle);
            Files.writeString(bundle.resolve("secret.properties"), "secret.passphrase=" + PASSPHRASE + "\n"
                    + "private.key=key.pem\n" + "public.certificate=cert.pem\n", StandardCharsets.UTF_8);
            Files.writeString(bundle.resolve("key.pem"), pem(), StandardCharsets.UTF_8);
            Files.writeString(bundle.resolve("cert.pem"), certificateText, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bundle;
    }

    /**
     * The key's text, as an operator's secret holds it: PKCS#8 as PEM, with its line breaks.
     *
     * @return the text
     */
    public String pem() {
        return pem("PRIVATE KEY", pair.getPrivate().getEncoded());
    }

    // DER as PEM: Base64 in lines of 64 characters between the label's lines
    private static String pem(String label, byte[] der) {
        String encoded = Base64.getEncoder().encodeToString(der);
        StringBuilder text = new StringBuilder("-----BEGIN ").append(label).append("-----\n");
        for (int at = 0; at < encoded.length(); at += PEM_LINE) {
            text.append(encoded, at, Math.min(encoded.length(), at + PEM_LINE)).append('\n');
        }
        return text.append("-----END ").append(label).append("-----\n").toString();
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
     * The private key, for a test that signs with it itself, as a simulated issuer of others does.
     *
     * @return the private key
     */
    public PrivateKey privateKey() {
        return pair.getPrivate();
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
        return "TestKey[" + pair.getPublic().getAlgorithm() + " " + algorithms
                + (certificate == null ? "" : " " + certificate.getSubjectX500Principal().getName()) + "]";
    }
}
