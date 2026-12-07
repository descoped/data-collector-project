package io.descoped.dc.core.security;


import io.descoped.dc.core.certificate.BusinessSSLResource;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.security.Key;
import java.security.KeyManagementException;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.UnrecoverableKeyException;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Objects;

class SslP12KeyStore implements SslKeyStore {

    private final CertificateBundle certificateBundle;

    public SslP12KeyStore(CertificateBundle certificateBundle) {
        Objects.requireNonNull(certificateBundle);
        Objects.requireNonNull(certificateBundle.archiveCert);
        this.certificateBundle = certificateBundle;
    }

    @Override
    public CertificateContext buildSSLContext() {
        try {
            KeyManagerFactory keyManagerFactory = KeyManagerFactory.getInstance("SunX509");
            KeyStore keyStore = KeyStore.getInstance("PKCS12");

            try (ByteArrayInputStream bais = new ByteArrayInputStream(certificateBundle.archiveCert)) {
                keyStore.load(bais, certificateBundle.passphrase);
            }
            keyManagerFactory.init(keyStore, certificateBundle.passphrase);

            String alias = keyStore.aliases().nextElement();
            Key key = keyStore.getKey(alias, certificateBundle.passphrase);
            KeyPair keyPair;
            if (key instanceof PrivateKey privateKey) {
                Certificate cert = keyStore.getCertificate(alias);
                PublicKey publicKey = cert.getPublicKey();
                keyPair = new KeyPair(publicKey, privateKey);
            } else {
                final Path secretPropertiesPath = certificateBundle.secretPropertiesPath().map(Path::getParent).orElse(null);
                throw new IllegalStateException("Could not obtain PublicKey for bundle: " + (secretPropertiesPath == null ? "[" + BusinessSSLResource.class.getSimpleName() + "]" : secretPropertiesPath));
            }

            X509Certificate cert = (X509Certificate) keyStore.getCertificate(alias);
            TrustManager[] trustManagers = {TrustManagers.create(certificateBundle.trustCertificates)};

            SSLContext context = SSLContext.getInstance("TLSv1.2");
            context.init(
                    keyManagerFactory.getKeyManagers(),
                    trustManagers,
                    new SecureRandom()
            );

            return new CertificateContext(context, (X509TrustManager) trustManagers[0], keyPair, cert);

        } catch (IOException | NoSuchAlgorithmException | KeyStoreException | UnrecoverableKeyException |
                 KeyManagementException | CertificateException e) {
            throw new RuntimeException(e);
        }
    }

}
