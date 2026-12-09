# Sirius

> **Deprecated.** Prior art, kept for reference: not run against the source since it came with the code dc was built
> from, for want of access. Its golden runs run against its simulator on every build. See [the collectors](../README.md#active-and-deprecated).

Skatteetaten's Sirius: the tax returns shared with a consumer, by their events. One specification serves two events,
`utkast` by default and `fastsatt` with `PUT /tasks?event=fastsatt`, its parameter `event` in the topic and the
source. Access needs an agreement with Skatteetaten and a business certificate (`ske-test-certs`).

`SiriusSimulator` is built from the event lists' OpenAPI and the archived page of the tax return.

## The certificate

The source asks for an enterprise certificate, often delivered as a PKCS#12 archive (`.p12`). dc reads no such
archive: it is converted once, when the certificate is provisioned, into its private key and certificate chain in PEM,
as [Security](../../docs/user/security.md#a-pkcs12-archive) shows. The two PEM files are stored as secrets, and a bundle
names them. The specifications here name these bundles; with Google Secret Manager they were the secrets
`ssb-test-certificate` and `ssb-test-private-key` (test) and `ssb-prod-certificate` and `ssb-prod-private-key`
(production):

```properties
data.collector.sslBundle.secrets.provider=google-secret-manager
data.collector.sslBundle.secrets.project-id=
data.collector.sslBundle.secrets.credentials-path=/certs/application_default_credentials.json
data.collector.sslBundle.name=ssb-test-certs
data.collector.sslBundle.publicCertificate=ssb-test-certificate
data.collector.sslBundle.privateCertificate=ssb-test-private-key
```

A bundle can also be a folder of `secret.properties` and PEM files under the server's certificate folder
([Security](../../docs/user/security.md)).
