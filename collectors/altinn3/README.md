# Altinn 3

> **Deprecated.** Prior art, kept for reference: not run against the source since it came with the code dc was built
> from, for want of access. Its golden runs run against its simulator on every build. See [the collectors](../README.md#active-and-deprecated).

Altinn 3 storage: the instances of an app and their data. A Maskinporten token is exchanged for an Altinn token by a
login by requests, which the other requests use. Access needs an agreement with Digdir and the app's owner.

`altinn3-test-spec.dc` reads the settings `maskinporten.clientId` and `ssb.altinn.appId`, and a business certificate
(`ssb-test-certs`) signs its grant.

`AltinnSimulator` is built from the public documentation of Altinn Authentication and Storage.

## The Maskinporten login

A specification with an `oauth` login to Maskinporten needs the settings it reads, each as `spec.<name>` in the
configuration, the certificate bundle whose key signs its grant, and the operator's binding of that bundle to the
issuer; without the binding it goes to none:

```properties
data.collector.credentials.ssb-test-certs.issuers=https://test.maskinporten.no/
```
