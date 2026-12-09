package io.descoped.dc.test.closed;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.IOException;
import java.io.StringWriter;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;

/**
 * Certificate bundles for tests: an RSA key pair with a self-signed certificate valid from a day ago to a day ahead, or
 * one an issuer signs, written as the bundle folders dc's certificate scanner reads ({@code secret.properties} beside
 * PEM files). The business certificates the specifications of closed sources name, and the client certificates of
 * dc's own tests, are made here, so that every test makes its bundles the same way.
 */
public final class TestCertificates {

    /**
     * The passphrase every bundle names.
     */
    public static final String PASSPHRASE = "changeit";

    private TestCertificates() {
    }

    /**
     * A key pair with its certificate, and both in PEM.
     *
     * @param keyPair        the key pair
     * @param certificate    the certificate of its public key
     * @param privateKeyPem  the private key in PEM
     * @param certificatePem the certificate in PEM
     */
    public record Material(KeyPair keyPair, X509Certificate certificate, String privateKeyPem, String certificatePem) {
    }

    /**
     * A key pair with a self-signed certificate.
     *
     * @param commonName the certificate's common name
     * @return the key pair and its certificate
     * @throws GeneralSecurityException when the key or the certificate cannot be made
     * @throws IOException              when the PEM cannot be written
     */
    public static Material generate(String commonName) throws GeneralSecurityException, IOException {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair keyPair = generator.generateKeyPair();

            X500Name subject = new X500Name("CN=" + commonName);
            Instant now = Instant.now();
            X509v3CertificateBuilder certificateBuilder = new JcaX509v3CertificateBuilder(subject, BigInteger.ONE,
                    Date.from(now.minus(Duration.ofDays(1))), Date.from(now.plus(Duration.ofDays(1))), subject, keyPair.getPublic());
            X509Certificate certificate = new JcaX509CertificateConverter()
                    .getCertificate(certificateBuilder.build(new JcaContentSignerBuilder("SHA256withRSA").build(keyPair.getPrivate())));

            return new Material(keyPair, certificate, pem(keyPair.getPrivate()), pem(certificate));
        } catch (org.bouncycastle.operator.OperatorCreationException e) {
            throw new GeneralSecurityException(e);
        }
    }

    /**
     * A key pair with a certificate the issuer signs.
     *
     * @param commonName the certificate's common name
     * @param issuer     the issuer's key pair and certificate
     * @return the key pair and its certificate
     * @throws GeneralSecurityException when the key or the certificate cannot be made
     * @throws IOException              when the PEM cannot be written
     */
    public static Material issue(String commonName, Material issuer) throws GeneralSecurityException, IOException {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair keyPair = generator.generateKeyPair();

            Instant now = Instant.now();
            X509v3CertificateBuilder certificateBuilder = new JcaX509v3CertificateBuilder(
                    X500Name.getInstance(issuer.certificate().getSubjectX500Principal().getEncoded()), BigInteger.TWO,
                    Date.from(now.minus(Duration.ofDays(1))), Date.from(now.plus(Duration.ofDays(1))),
                    new X500Name("CN=" + commonName), keyPair.getPublic());
            X509Certificate certificate = new JcaX509CertificateConverter().getCertificate(certificateBuilder
                    .build(new JcaContentSignerBuilder("SHA256withRSA").build(issuer.keyPair().getPrivate())));

            return new Material(keyPair, certificate, pem(keyPair.getPrivate()), pem(certificate));
        } catch (org.bouncycastle.operator.OperatorCreationException e) {
            throw new GeneralSecurityException(e);
        }
    }

    /**
     * An object in PEM.
     *
     * @param object a key or a certificate
     * @return its PEM
     * @throws IOException when it cannot be written
     */
    public static String pem(Object object) throws IOException {
        StringWriter writer = new StringWriter();
        try (JcaPEMWriter pemWriter = new JcaPEMWriter(writer)) {
            pemWriter.writeObject(object);
        }
        return writer.toString();
    }

    /**
     * Writes a bundle folder: its {@code secret.properties} and its files.
     *
     * @param scanDir    the folder the scanner reads
     * @param bundleName the bundle's name, its folder
     * @param secrets    the lines of its {@code secret.properties}
     * @param files      its files by name
     * @return the bundle's folder
     * @throws IOException when it cannot be written
     */
    public static Path bundle(Path scanDir, String bundleName, Map<String, String> secrets, Map<String, byte[]> files) throws IOException {
        Path bundleDir = Files.createDirectories(scanDir.resolve(bundleName));
        StringBuilder properties = new StringBuilder();
        secrets.forEach((key, value) -> properties.append(key).append('=').append(value).append('\n'));
        Files.writeString(bundleDir.resolve("secret.properties"), properties.toString());
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            Files.write(bundleDir.resolve(file.getKey()), file.getValue());
        }
        return bundleDir;
    }

    /**
     * Writes a bundle of a key and its certificate in PEM.
     *
     * @param scanDir    the folder the scanner reads
     * @param bundleName the bundle's name, its folder
     * @param material   the key pair and its certificate
     * @return the bundle's folder
     * @throws IOException when it cannot be written
     */
    public static Path pemBundle(Path scanDir, String bundleName, Material material) throws IOException {
        return bundle(scanDir, bundleName,
                Map.of("secret.passphrase", PASSPHRASE, "private.key", "key.pem", "public.certificate", "cert.pem"),
                Map.of("key.pem", material.privateKeyPem().getBytes(StandardCharsets.UTF_8),
                        "cert.pem", material.certificatePem().getBytes(StandardCharsets.UTF_8)));
    }
}
