# Toll Tvinn

> **Deprecated.** Prior art, kept for reference: not run against the source since it came with the code dc was built
> from, for want of access. Its golden runs run against its simulator on every build. See [the collectors](../README.md#active-and-deprecated).

Tolletaten's Tvinn: the clearance feed of customs declarations. Access needs an agreement with Tolletaten.

| Specification | Needs |
|---|---|
| `toll-tvinn-test-spec.dc` | Maskinporten, a grant a business certificate signs (`ssb-test-certs`) |
| `toll-tvinn-api-test-spec.dc` | a business certificate (`toll-test-certs`) |

Tolletaten does not document the feed, so `TollSimulator` follows the shape the specifications expect and its runs
are regression only.

## The Maskinporten login

A specification with an `oauth` login to Maskinporten needs the settings it reads, each as `spec.<name>` in the
configuration, the certificate bundle whose key signs its grant, and the operator's binding of that bundle to the
issuer; without the binding it goes to none:

```properties
data.collector.credentials.ssb-test-certs.issuers=https://test.maskinporten.no/
```
