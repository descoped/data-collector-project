package io.descoped.dc.core.security;

import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.certificate.BusinessSSLResource;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerInternals;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.testkit.key.TestKey;
import org.bouncycastle.openssl.PKCS8Generator;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.openssl.jcajce.JcaPKCS8Generator;
import org.bouncycastle.openssl.jcajce.JceOpenSSLPKCS8EncryptorBuilder;
import org.bouncycastle.openssl.jcajce.JcePEMEncryptorBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The bundles are made in a temporary directory from a key pair and a self-signed certificate generated for the test.
 */
class CertificateScannerTest {

    static final String PASSPHRASE = TestKey.PASSPHRASE;

    static KeyPair keyPair;
    static String privateKeyPem;
    static String publicCertPem;
    static TestKey material;

    @BeforeAll
    static void generateKeyMaterial() {
        material = TestKey.certified("dc-test");
        keyPair = new KeyPair(material.publicKey(), material.privateKey());
        privateKeyPem = material.pem();
        publicCertPem = material.certificatePem();
    }

    static Path bundle(Path scanDir, String bundleName, Map<String, String> secrets, Map<String, byte[]> files) throws IOException {
        Path bundleDir = Files.createDirectories(scanDir.resolve(bundleName));
        StringBuilder properties = new StringBuilder();
        secrets.forEach((key, value) -> properties.append(key).append('=').append(value).append('\n'));
        Files.writeString(bundleDir.resolve("secret.properties"), properties.toString());
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            Files.write(bundleDir.resolve(file.getKey()), file.getValue());
        }
        return bundleDir;
    }

    static Path pemBundle(Path scanDir, String bundleName) {
        return material.bundle(scanDir, bundleName);
    }

    static Map<String, CertificateBundle> scan(Path scanDir) {
        CertificateScanner scanner = new CertificateScanner(scanDir);
        scanner.scan();
        return scanner.getCertificateBundles();
    }

    @Test
    void thatPemBundleIsLoaded(@TempDir Path scanDir) {
        Path bundleDir = pemBundle(scanDir, "pem-bundle");

        Map<String, CertificateBundle> bundles = scan(scanDir);

        CertificateBundle bundle = bundles.get("pem-bundle");
        assertNotNull(bundle);
        assertEquals(bundleDir.resolve("secret.properties").toAbsolutePath(), bundle.secretPropertiesPath().orElseThrow());
        assertArrayEquals(PASSPHRASE.toCharArray(), bundle.passphrase);
        assertEquals(privateKeyPem, new String(bundle.privateKey));
        assertEquals(publicCertPem, new String(bundle.publicCert));
    }

    // a PKCS#12 archive is not read: the bundle is not added, and the scan ends as for an incomplete bundle
    @Test
    void thatAnArchiveBundleIsNotLoaded(@TempDir Path scanDir) throws IOException {
        bundle(scanDir, "p12-bundle", Map.of("secret.passphrase", PASSPHRASE, "archive.certificate", "cert.p12"),
                Map.of("cert.p12", new byte[]{0x30, (byte) 0x82}));

        assertTrue(scan(scanDir).isEmpty());
    }

    @Test
    void thatFactoryBuildsSslContextsFromScannedBundles(@TempDir Path scanDir) {
        pemBundle(scanDir.resolve("a"), "pem-bundle");
        pemBundle(scanDir.resolve("b"), "other-bundle");

        CertificateFactory factory = CertificateFactory.scanAndCreate(scanDir);

        assertEquals(2, factory.getBundleNames().size());
        for (String bundleName : factory.getBundleNames()) {
            CertificateContext context = factory.getCertificateContext(bundleName);
            assertNotNull(context.sslContext(), bundleName);
            assertNotNull(context.trustManager(), bundleName);
        }
        assertThrows(IllegalArgumentException.class, () -> factory.getCertificateContext("no-such-bundle"));
    }

    // the context of a bundle offers TLS 1.3 as a worker without a bundle does, and TLS 1.2
    @Test
    void thatTheContextOfABundleOffersTls13(@TempDir Path scanDir) {
        pemBundle(scanDir, "pem-bundle");

        CertificateContext context = CertificateFactory.scanAndCreate(scanDir).getCertificateContext("pem-bundle");

        List<String> protocols = List.of(context.sslContext().getDefaultSSLParameters().getProtocols());
        assertTrue(protocols.contains("TLSv1.3"), protocols.toString());
        assertTrue(protocols.contains("TLSv1.2"), protocols.toString());
    }

    // the four encodings SslPEMKeyStore reads a private key in
    static String privateKeyPem(String encoding) throws Exception {
        StringWriter writer = new StringWriter();
        try (JcaPEMWriter pemWriter = new JcaPEMWriter(writer)) {
            switch (encoding) {
                case "openssl" -> pemWriter.writeObject(keyPair.getPrivate());
                case "openssl-encrypted" -> pemWriter.writeObject(keyPair.getPrivate(),
                        new JcePEMEncryptorBuilder("AES-256-CBC").build(PASSPHRASE.toCharArray()));
                case "pkcs8" -> pemWriter.writeObject(new JcaPKCS8Generator(keyPair.getPrivate(), null));
                case "pkcs8-encrypted" -> pemWriter.writeObject(new JcaPKCS8Generator(keyPair.getPrivate(),
                        new JceOpenSSLPKCS8EncryptorBuilder(PKCS8Generator.AES_256_CBC).setPassword(PASSPHRASE.toCharArray()).build()));
                default -> throw new IllegalArgumentException(encoding);
            }
        }
        return writer.toString();
    }

    @ParameterizedTest
    @ValueSource(strings = {"openssl", "openssl-encrypted", "pkcs8", "pkcs8-encrypted"})
    void thatPemKeyIsReadInEachEncoding(String encoding, @TempDir Path scanDir) throws Exception {
        bundle(scanDir, "pem-bundle",
                Map.of("secret.passphrase", PASSPHRASE, "private.key", "key.pem", "public.certificate", "cert.pem"),
                Map.of("key.pem", privateKeyPem(encoding).getBytes(StandardCharsets.UTF_8), "cert.pem", publicCertPem.getBytes(StandardCharsets.UTF_8)));

        CertificateContext context = CertificateFactory.scanAndCreate(scanDir).getCertificateContext("pem-bundle");

        assertEquals(keyPair.getPublic(), context.keyPair().getPublic());
        assertEquals(keyPair.getPrivate(), context.keyPair().getPrivate());
    }

    // a key that is not encrypted needs no passphrase
    @Test
    void thatABundleWithoutPassphraseIsLoaded(@TempDir Path scanDir) throws IOException {
        bundle(scanDir, "pem-bundle",
                Map.of("private.key", "key.pem", "public.certificate", "cert.pem"),
                Map.of("key.pem", privateKeyPem.getBytes(StandardCharsets.UTF_8), "cert.pem", publicCertPem.getBytes(StandardCharsets.UTF_8)));

        CertificateContext context = CertificateFactory.scanAndCreate(scanDir).getCertificateContext("pem-bundle");

        assertEquals(keyPair.getPrivate(), context.keyPair().getPrivate());
    }

    // a chain written from a PKCS#12 archive may put the CA's certificate first: the key's own leads the chain, its
    // issuer's follows, and a certificate on no path from it is left out
    @Test
    void thatTheCertificateOfTheKeyLeadsTheChain(@TempDir Path scanDir) throws Exception {
        TestKey ca = TestKey.certified("dc-test-ca");
        TestKey leaf = ca.issue("dc-test-leaf");
        TestKey unrelated = TestKey.certified("dc-test-unrelated");
        bundle(scanDir, "pem-bundle",
                Map.of("private.key", "key.pem", "public.certificate", "chain.pem"),
                Map.of("key.pem", leaf.pem().getBytes(StandardCharsets.UTF_8),
                        "chain.pem", (ca.certificatePem() + unrelated.certificatePem() + leaf.certificatePem())
                                .getBytes(StandardCharsets.UTF_8)));

        CertificateContext context = CertificateFactory.scanAndCreate(scanDir).getCertificateContext("pem-bundle");

        assertEquals(leaf.certificate(), context.clientCertificates()[0]);
        assertEquals(List.of(leaf.certificate(), ca.certificate()), SslPEMKeyStore.chain(
                List.of(ca.certificate(), unrelated.certificate(), leaf.certificate()), leaf.privateKey()));
    }

    @Test
    void thatABundleWithoutTheCertificateOfItsKeyIsRefused(@TempDir Path scanDir) throws Exception {
        TestKey other = TestKey.certified("dc-test-other");
        bundle(scanDir, "pem-bundle",
                Map.of("private.key", "key.pem", "public.certificate", "cert.pem"),
                Map.of("key.pem", privateKeyPem.getBytes(StandardCharsets.UTF_8),
                        "cert.pem", other.certificatePem().getBytes(StandardCharsets.UTF_8)));

        RuntimeException e = assertThrows(RuntimeException.class, () -> CertificateFactory.scanAndCreate(scanDir));
        assertEquals("No certificate of the bundle is the certificate of its private key", e.getCause().getMessage());
    }

    @Test
    void thatMissingPrivateKeyFileSkipsTheBundle(@TempDir Path scanDir) throws IOException {
        bundle(scanDir, "pem-bundle",
                Map.of("secret.passphrase", PASSPHRASE, "private.key", "key.pem", "public.certificate", "cert.pem"),
                Map.of("cert.pem", publicCertPem.getBytes(StandardCharsets.UTF_8)));

        assertTrue(scan(scanDir).isEmpty());
    }

    @Test
    void thatMissingPublicCertificateFileSkipsTheBundle(@TempDir Path scanDir) throws IOException {
        bundle(scanDir, "pem-bundle",
                Map.of("secret.passphrase", PASSPHRASE, "private.key", "key.pem", "public.certificate", "cert.pem"),
                Map.of("key.pem", privateKeyPem.getBytes(StandardCharsets.UTF_8)));

        assertTrue(scan(scanDir).isEmpty());
    }

    @Test
    void thatBundleWithoutCertificatesSkipsTheBundle(@TempDir Path scanDir) throws IOException {
        bundle(scanDir, "empty-bundle", Map.of("secret.passphrase", PASSPHRASE), Map.of());

        assertTrue(scan(scanDir).isEmpty(), "a bundle that is not PEM is not added");
    }

    @Test
    void thatDuplicateBundleNameEndsTheScan(@TempDir Path scanDir) {
        pemBundle(scanDir.resolve("a"), "same-name");
        pemBundle(scanDir.resolve("b"), "same-name");

        Map<String, CertificateBundle> bundles = scan(scanDir);

        assertEquals(1, bundles.size());
        assertTrue(bundles.containsKey("same-name"));
    }

    static Worker.WorkerBuilder workerWithBundle(String bundleName) {
        return Worker.newBuilder()
                .specification(TextModels.read("""
                        specification test "secured" {
                          uses api 1, jq 1, xpath 1, regex 1
                          topic "topic"
                          source "https://localhost" {
                            certificate "%s"
                          }

                          get page "https://localhost/" {
                          }
                        }
                        """.formatted(bundleName)));
    }

    @Test
    void thatWorkerUsesTheBundleScannedFromItsDirectory(@TempDir Path scanDir) {
        pemBundle(scanDir, "pem-bundle");

        Worker worker = workerWithBundle("pem-bundle").buildCertificateFactory(scanDir).build();

        CertificateFactory factory = WorkerInternals.service(worker, CertificateFactory.class);
        assertEquals(Set.of("pem-bundle"), factory.getBundleNames());
        assertNotNull(WorkerInternals.service(worker, Client.class));
    }

    @Test
    void thatWorkerUsesTheBundleItsSupplierGives() {
        BusinessSSLResource resource = new BusinessSSLResource() {
            @Override
            public String bundleName() {
                return "supplied-bundle";
            }

            @Override
            public char[] publicCertificate() {
                return publicCertPem.toCharArray();
            }

            @Override
            public char[] privateCertificate() {
                return privateKeyPem.toCharArray();
            }

            @Override
            public char[] passphrase() {
                return PASSPHRASE.toCharArray();
            }

            @Override
            public void close() {
                // nothing to release: the key material is in memory
            }
        };

        Worker worker = workerWithBundle("supplied-bundle").useBusinessSSLResourceSupplier(() -> resource).build();

        CertificateFactory factory = WorkerInternals.service(worker, CertificateFactory.class);
        assertEquals(Set.of("supplied-bundle"), factory.getBundleNames());
    }
}
