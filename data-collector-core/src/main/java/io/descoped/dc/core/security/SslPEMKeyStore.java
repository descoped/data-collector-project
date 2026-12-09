package io.descoped.dc.core.security;

import org.bouncycastle.asn1.pkcs.PrivateKeyInfo;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.openssl.PEMDecryptorProvider;
import org.bouncycastle.openssl.PEMEncryptedKeyPair;
import org.bouncycastle.openssl.PEMKeyPair;
import org.bouncycastle.openssl.PEMParser;
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter;
import org.bouncycastle.openssl.jcajce.JceOpenSSLPKCS8DecryptorProviderBuilder;
import org.bouncycastle.openssl.jcajce.JcePEMDecryptorProviderBuilder;
import org.bouncycastle.operator.InputDecryptorProvider;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.pkcs.PKCS8EncryptedPrivateKeyInfo;
import org.bouncycastle.pkcs.PKCSException;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.CharArrayReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyManagementException;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Security;
import java.security.Signature;
import java.security.UnrecoverableKeyException;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

class SslPEMKeyStore implements SslKeyStore {

    private final JcaX509CertificateConverter certificateConverter;
    private final JcaPEMKeyConverter privateKeyConverter;
    private final CertificateBundle certificateBundle;

    SslPEMKeyStore(CertificateBundle certificateBundle) {
        this.certificateBundle = certificateBundle;
        Security.addProvider(new BouncyCastleProvider());
        certificateConverter = new JcaX509CertificateConverter().setProvider("BC");
        privateKeyConverter = new JcaPEMKeyConverter().setProvider("BC");
    }

    // every certificate of the file, in its order; what is not a certificate is passed over
    private List<X509Certificate> loadPEMCertificates(char[] certCharArray) throws IOException, CertificateException {
        List<X509Certificate> certificates = new ArrayList<>();
        try (PEMParser pemParser = new PEMParser(new CharArrayReader(certCharArray))) {
            for (Object object = pemParser.readObject(); object != null; object = pemParser.readObject()) {
                if (object instanceof X509CertificateHolder holder) {
                    certificates.add(certificateConverter.getCertificate(holder));
                }
            }
        }
        if (certificates.isEmpty()) {
            throw new CertificateException("The bundle's certificate file holds no certificate");
        }
        return certificates;
    }

    /*
     * The chain the server is shown: the certificate of the private key first, whatever its place in the file (a chain
     * written from a PKCS#12 archive may put a CA certificate first), then the certificate of each one's issuer that the
     * file holds, up to a self-signed one or one whose issuer it does not hold. A certificate of the file that is on no
     * such path is left out. A file with no certificate of the key refuses the bundle.
     */
    static List<X509Certificate> chain(List<X509Certificate> certificates, PrivateKey privateKey) throws CertificateException {
        X509Certificate leaf = null;
        for (X509Certificate certificate : certificates) {
            if (isCertificateOf(certificate, privateKey)) {
                leaf = certificate;
                break;
            }
        }
        if (leaf == null) {
            throw new CertificateException("No certificate of the bundle is the certificate of its private key");
        }
        List<X509Certificate> chain = new ArrayList<>(certificates.size());
        chain.add(leaf);
        X509Certificate current = leaf;
        while (!current.getIssuerX500Principal().equals(current.getSubjectX500Principal())) {
            X509Certificate issuer = null;
            for (X509Certificate candidate : certificates) {
                if (!chain.contains(candidate) && candidate.getSubjectX500Principal().equals(current.getIssuerX500Principal())) {
                    issuer = candidate;
                    break;
                }
            }
            if (issuer == null) {
                break;
            }
            chain.add(issuer);
            current = issuer;
        }
        return chain;
    }

    // whether the certificate's public key verifies a signature the private key makes
    private static boolean isCertificateOf(X509Certificate certificate, PrivateKey privateKey) throws CertificateException {
        String algorithm = switch (privateKey.getAlgorithm()) {
            case "RSA" -> "SHA256withRSA";
            case "EC", "ECDSA" -> "SHA256withECDSA";
            case "Ed25519", "Ed448", "EdDSA" -> "EdDSA";
            default -> throw new CertificateException("The bundle's private key has an algorithm dc does not read");
        };
        try {
            byte[] challenge = "dc certificate bundle".getBytes(StandardCharsets.US_ASCII);
            Signature signer = Signature.getInstance(algorithm);
            signer.initSign(privateKey);
            signer.update(challenge);
            byte[] signature = signer.sign();
            Signature verifier = Signature.getInstance(algorithm);
            verifier.initVerify(certificate.getPublicKey());
            verifier.update(challenge);
            return verifier.verify(signature);
        } catch (GeneralSecurityException _) {
            // a key of another kind or curve: not this certificate
            return false;
        }
    }

    private PrivateKey loadPrivateKey() throws IOException {
        try (PEMParser pemParser = new PEMParser(new CharArrayReader(certificateBundle.privateKey))) {
            final Object pemObject = pemParser.readObject();
            return switch (pemObject) {
                case PEMEncryptedKeyPair encryptedKeyPair -> {
                    // Encrypted key - we will use provided password
                    final PEMDecryptorProvider decProv = new JcePEMDecryptorProviderBuilder().build(certificateBundle.passphrase);
                    yield privateKeyConverter.getKeyPair(encryptedKeyPair.decryptKeyPair(decProv)).getPrivate();
                }
                case PKCS8EncryptedPrivateKeyInfo encryptedInfo -> {
                    // Encrypted key - we will use provided password
                    try {
                        final InputDecryptorProvider provider = new JceOpenSSLPKCS8DecryptorProviderBuilder().build(certificateBundle.passphrase);
                        yield privateKeyConverter.getPrivateKey(encryptedInfo.decryptPrivateKeyInfo(provider));
                    } catch (PKCSException | OperatorCreationException e) {
                        throw new IOException("Unable to decrypt private key!", e);
                    }
                }
                case PrivateKeyInfo privateKeyInfo -> privateKeyConverter.getPrivateKey(privateKeyInfo);
                // Unencrypted key - no password needed
                case null, default -> privateKeyConverter.getKeyPair((PEMKeyPair) pemObject).getPrivate();
            };
        }
    }

    @Override
    public CertificateContext buildSSLContext() {
        try {
            // the private key, and the chain with its certificate first
            PrivateKey privateKey = loadPrivateKey();
            List<X509Certificate> chain = chain(loadPEMCertificates(certificateBundle.publicCert), privateKey);
            X509Certificate cert = chain.getFirst();

            // Client key and certificates are sent to server so it can authenticate the client
            KeyStore clientKeyStore = KeyStore.getInstance(KeyStore.getDefaultType());
            clientKeyStore.load(null, null);
            clientKeyStore.setCertificateEntry("certificate", cert);
            clientKeyStore.setKeyEntry("privateKey", privateKey, certificateBundle.passphrase, chain.toArray(new Certificate[0]));

            KeyManagerFactory keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keyManagerFactory.init(clientKeyStore, certificateBundle.passphrase);

            // Create SSL socket factory
            SSLContext context = SSLContext.getInstance(CertificateBundle.PROTOCOL);
            TrustManager[] trustManagers = {TrustManagers.create(certificateBundle.trustCertificates)};
            context.init(keyManagerFactory.getKeyManagers(), trustManagers, new SecureRandom());

            return new CertificateContext(context, (X509TrustManager) trustManagers[0], new KeyPair(cert.getPublicKey(), privateKey), cert);

        } catch (IOException | CertificateException | UnrecoverableKeyException | NoSuchAlgorithmException |
                 KeyStoreException | KeyManagementException e) {
            throw new RuntimeException(e);
        }
    }
}
