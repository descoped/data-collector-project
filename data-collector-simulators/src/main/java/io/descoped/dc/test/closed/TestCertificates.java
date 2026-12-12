package io.descoped.dc.test.closed;

import io.descoped.dc.testkit.key.TestKey;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.cert.X509Certificate;
import java.util.Map;

/**
 * Certificate bundles for tests, made by the test kit's {@link TestKey}: an RSA key with a certificate it signs itself
 * or one an issuer signs, and the bundle folders dc's certificate scanner reads. The tests that still name this class
 * move to {@link TestKey} with the layout of the repository.
 */
public final class TestCertificates {

    /**
     * The passphrase every bundle names.
     */
    public static final String PASSPHRASE = TestKey.PASSPHRASE;

    private TestCertificates() {
    }

    /**
     * A key pair with its certificate, and both in PEM.
     *
     * @param keyPair        the key pair
     * @param certificate    the certificate of its public key
     * @param privateKeyPem  the private key in PEM
     * @param certificatePem the certificate in PEM
     * @param key            the test kit's key, which issues others
     */
    public record Material(KeyPair keyPair, X509Certificate certificate, String privateKeyPem, String certificatePem,
                           TestKey key) {

        static Material of(TestKey key) {
            return new Material(new KeyPair(key.publicKey(), key.privateKey()), key.certificate(), key.pem(),
                    key.certificatePem(), key);
        }
    }

    /**
     * A key pair with a self-signed certificate.
     *
     * @param commonName the certificate's common name
     * @return the key pair and its certificate
     */
    public static Material generate(String commonName) {
        return Material.of(TestKey.certified(commonName));
    }

    /**
     * A key pair with a certificate the issuer signs.
     *
     * @param commonName the certificate's common name
     * @param issuer     the issuer's key pair and certificate
     * @return the key pair and its certificate
     */
    public static Material issue(String commonName, Material issuer) {
        return Material.of(issuer.key().issue(commonName));
    }

    /**
     * An object in PEM.
     *
     * @param object a key or a certificate
     * @return its PEM
     * @throws IOException when it cannot be written
     */
    public static String pem(Object object) throws IOException {
        if (object instanceof X509Certificate certificate) {
            return TestKey.pem(certificate);
        }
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
     */
    public static Path pemBundle(Path scanDir, String bundleName, Material material) {
        return material.key().bundle(scanDir, bundleName);
    }
}
