# FREG

> **Deprecated.** Prior art, kept for reference: not run against the source since it came with the code dc was built
> from, for want of access. Its golden runs run against its simulator on every build. See [the collectors](../README.md#active-and-deprecated).

Skatteetaten's Folkeregisteret: the population register's events, persons and complete extracts, under two rights
packages, *offentlig med hjemmel* and the Svalbard register (BRSV). Access needs an agreement with Skatteetaten.

| Specification | Source | Needs |
|---|---|---|
| `ske-freg-playground-spec.dc` | the playground's event feed | a business certificate (`ske-test-certs`) |
| `ske-freg-konsument-test-spec.dc` | the consumer test's event feed | a business certificate (`ske-test-certs`) |
| `ske-freg-bulk-uttrekk-spec.dc` | the complete extract | a business certificate (`ske-p12-certs`) |
| `ske-freg-brsv-konsument-test-spec.dc` | the Svalbard register's event feed | Maskinporten, a grant a business certificate signs (`ssb-test-certs`) |
| `ske-freg-brsv-bulk-uttrekk-spec.dc` | the Svalbard register's complete extract | Maskinporten, a grant a business certificate signs (`ske-p12-certs`) |

`FregSimulator` is built from Skatteetaten's public documentation of the API; the Svalbard register is not publicly
documented, so its runs are regression only.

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

## The Maskinporten login

A specification with an `oauth` login to Maskinporten needs the settings it reads, each as `spec.<name>` in the
configuration, the certificate bundle whose key signs its grant, and the operator's binding of that bundle to the
issuer; without the binding it goes to none:

```properties
data.collector.credentials.ssb-test-certs.issuers=https://test.maskinporten.no/
```
