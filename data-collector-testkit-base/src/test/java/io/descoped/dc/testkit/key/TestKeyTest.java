package io.descoped.dc.testkit.key;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A test's key with a certificate: one it signs itself, one it issues to another key, each valid now, written as PEM
 * that the JDK reads back, and as a bundle folder as dc's certificate scanner reads it.
 */
class TestKeyTest {

    static X509Certificate read(String pem) throws GeneralSecurityException {
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void aCertifiedKeySignsItsOwnCertificateAndIssuesOthers() throws GeneralSecurityException {
        TestKey ca = TestKey.certified("dc-test-ca");
        TestKey leaf = ca.issue("dc-test-leaf");

        X509Certificate own = ca.certificate();
        assertEquals("CN=dc-test-ca", own.getSubjectX500Principal().getName());
        assertEquals(own.getSubjectX500Principal(), own.getIssuerX500Principal());
        own.verify(ca.publicKey());
        own.checkValidity(Date.from(Instant.now()));
        assertEquals(ca.publicKey(), own.getPublicKey());

        X509Certificate issued = leaf.certificate();
        assertEquals("CN=dc-test-leaf", issued.getSubjectX500Principal().getName());
        assertEquals(own.getSubjectX500Principal(), issued.getIssuerX500Principal());
        issued.verify(ca.publicKey());
        assertEquals(leaf.publicKey(), issued.getPublicKey());
        assertEquals(List.of("PS256", "RS256"), leaf.algorithms());

        assertEquals(issued, read(leaf.certificatePem()));
        assertEquals(own, read(TestKey.pem(own)));
        assertTrue(leaf.toString().contains("CN=dc-test-leaf"), leaf::toString);
    }

    @Test
    void aKeyWithoutACertificateHasNone() {
        TestKey key = TestKey.ec();
        assertThrows(IllegalStateException.class, key::certificate);
        assertThrows(IllegalStateException.class, () -> key.issue("dc-test"));
        Path unused = Path.of("unused");
        assertThrows(IllegalStateException.class, () -> key.bundle(unused, "none"));
    }

    @Test
    void aBundleIsTheFolderTheScannerReads(@TempDir Path folder) throws IOException, GeneralSecurityException {
        TestKey key = TestKey.certified("dc-collector");

        Path bundle = key.bundle(folder, "business-certs");

        assertEquals(folder.resolve("business-certs"), bundle);
        Properties secrets = new Properties();
        try (var in = Files.newBufferedReader(bundle.resolve("secret.properties"))) {
            secrets.load(in);
        }
        assertEquals(TestKey.PASSPHRASE, secrets.getProperty("secret.passphrase"));
        assertEquals("key.pem", secrets.getProperty("private.key"));
        assertEquals("cert.pem", secrets.getProperty("public.certificate"));
        assertEquals(key.certificate(), read(Files.readString(bundle.resolve("cert.pem"))));
        String pem = Files.readString(bundle.resolve("key.pem"));
        byte[] der = Base64.getMimeDecoder().decode(pem.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", ""));
        assertEquals(key.privateKey(), KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der)));
        assertThrows(IllegalArgumentException.class, () -> key.bundle(folder, "../outside"));
    }
}
