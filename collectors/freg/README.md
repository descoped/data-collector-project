---
title: "FREG"
description: >-
  Deprecated: Skatteetaten's population register, Folkeregisteret: its events, persons and complete extracts.
order: 1
deprecated: true
---

# FREG

> **Deprecated.** Kept for reference only: Folkeregisteret's API at Skatteetaten responds only to organisations that
> Skatteetaten has given access, and dc's project has none, so this collector is not run against its source. Its
> golden runs run against its simulator on every build. See [the collectors](../README.md#active-and-deprecated).

Skatteetaten's Folkeregisteret: the population register's events, persons and complete extracts, under two rights
packages, *offentlig med hjemmel* and the Svalbard register (BRSV). Access needs an agreement with Skatteetaten.

| Specification | Source | Needs |
|---|---|---|
| [`ske-freg-playground-spec.dc`](specs/ske-freg-playground-spec.dc) | the playground's event feed | a business certificate (`ske-test-certs`) |
| [`ske-freg-konsument-test-spec.dc`](specs/ske-freg-konsument-test-spec.dc) | the consumer test's event feed | a business certificate (`ske-test-certs`) |
| [`ske-freg-bulk-uttrekk-spec.dc`](specs/ske-freg-bulk-uttrekk-spec.dc) | the complete extract | a business certificate (`ske-p12-certs`) |
| [`ske-freg-brsv-konsument-test-spec.dc`](specs/ske-freg-brsv-konsument-test-spec.dc) | the Svalbard register's event feed | Maskinporten, a grant a business certificate signs (`ssb-test-certs`) |
| [`ske-freg-brsv-bulk-uttrekk-spec.dc`](specs/ske-freg-brsv-bulk-uttrekk-spec.dc) | the Svalbard register's complete extract | Maskinporten, a grant a business certificate signs (`ske-p12-certs`) |

Its simulator is built from Skatteetaten's public documentation of the API; the Svalbard register is not publicly
documented, so its runs are regression only.

## The certificate

The source requires an enterprise certificate, often delivered as a PKCS#12 archive (`.p12`). dc reads no such
archive: it is converted once, when the certificate is provisioned, into its private key and certificate chain in PEM,
as [Security](../../docs/user/security.md#a-pkcs12-archive) shows. The two PEM files are stored as secrets, and a bundle
names them. The specifications here name these bundles; with Google Secret Manager they were the secrets
`ssb-test-certificate` and `ssb-test-private-key` (test) and `ssb-prod-certificate` and `ssb-prod-private-key`
(production):

```properties
data.collector.ssl-bundle.secrets.provider=google-secret-manager
data.collector.ssl-bundle.secrets.project-id=
data.collector.ssl-bundle.secrets.credentials-path=/certs/application_default_credentials.json
data.collector.ssl-bundle.name=ssb-test-certs
data.collector.ssl-bundle.public-certificate=ssb-test-certificate
data.collector.ssl-bundle.private-certificate=ssb-test-private-key
```

A bundle can also be a folder of `secret.properties` and PEM files under the server's certificate folder
([Security](../../docs/user/security.md)).

## The Maskinporten login

A specification with an `oauth` login to Maskinporten needs the settings it reads, each as
`data.collector.settings.<name>` in the configuration, the certificate bundle whose key signs its grant, and the
operator's binding of that bundle to the issuer; without the binding it is sent to no issuer:

```properties
data.collector.credentials.ssb-test-certs.issuers=https://test.maskinporten.no/
```

## What its tests verify

The module is a module of tests only, on dc's test kit (`src/test/java/module-info.java`), and depends on nothing else
of dc except the simulated Maskinporten (`simulators/maskinporten`) (`FregBoundaryTest`).

- `SpecificationTextsTest`: each specification is in the formatter's layout, prints back to its model and passes dc's
  validation.
- The golden runs, a package for each of the register's interfaces: `hendelser.HendelserGoldenRunTest` (the event
  feeds: `ske-freg-konsument-test-spec.dc`, also as a stop and a resume on one store, `ske-freg-playground-spec.dc`
  and `ske-freg-brsv-konsument-test-spec.dc`) and `uttrekk.UttrekkGoldenRunTest` (the complete extracts:
  `ske-freg-bulk-uttrekk-spec.dc` and `ske-freg-brsv-bulk-uttrekk-spec.dc`, each as written and from the last event,
  the value a task gives its parameter `fromFeedSequence`), each compared with the files in
  `src/test/resources/golden/<specification>`, and a run from the last event with
  `src/test/resources/golden/<specification>-feedsekvensnr-25`; `-Dgolden.update=true` rewrites them; read their
  diff. The certificate bundles are created by the kit's `TestKey`, those of a Maskinporten grant bound to its issuer;
  plain HTTP on the kit's host does not use them. The extracts' golden runs compare the stream, not the page topic.
- `simulator.Folkeregisteret`: the simulated register at its three origins, from Skatteetaten's public documentation
  (10 fictional persons with synthetic identity numbers, 25 events), whose Svalbard register accepts the tokens the
  simulated Maskinporten issues, and `FolkeregisteretTest`, its responses the golden runs do not reach.
