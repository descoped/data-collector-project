package io.descoped.dc.core.certificate;

/**
 * The secrets of a business certificate bundle: its certificates and private key in PEM, with the key's passphrase.
 * It is closed once the bundle is loaded, so an implementation can clear the secrets.
 */
public interface BusinessSSLResource extends AutoCloseable {

    /**
     * The bundle's name.
     *
     * @return the name
     */
    String bundleName();

    /**
     * The certificate of the private key, in PEM, with the certificates of its issuers, in any order.
     *
     * @return the certificate
     */
    char[] publicCertificate();

    /**
     * The private key, in PEM.
     *
     * @return the private key
     */
    char[] privateCertificate();

    /**
     * The passphrase of the key, or empty for a key that is not encrypted.
     *
     * @return the passphrase
     */
    char[] passphrase();

    /**
     * The bundle's trust anchors: CA certificates in PEM, added to the JDK's {@code cacerts} to verify the servers the
     * bundle is used with, whose chains are not in {@code cacerts}.
     *
     * @return the certificates, or empty for {@code cacerts} only
     */
    default char[] trustCertificates() {
        return new char[0];
    }

    /**
     * Closes the resource, without a checked exception.
     */
    @Override
    void close();
}
