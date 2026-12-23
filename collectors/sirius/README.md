---
title: "Sirius"
description: >-
  Deprecated: the tax returns Skatteetaten's Sirius shares with a consumer, by their events.
order: 2
deprecated: true
---

# Sirius

> **Deprecated.** Kept for reference only: Skatteetaten's sharing of tax returns responds only to the consumers
> Skatteetaten has given access, and dc's project has none, so this collector is not run against its source. Its
> golden runs run against its simulator on every build. See [the collectors](../README.md#active-and-deprecated).

Skatteetaten's Sirius: the tax returns shared with a consumer, by their events. One specification serves two events,
`utkast` by default and `fastsatt` with `PUT /tasks?event=fastsatt`, its parameter `event` in the topic and the
source. Access needs an agreement with Skatteetaten and a business certificate (`ske-test-certs`).

| Specification | Collects |
|---|---|
| [`ske-sirius-person-spec.dc`](specs/ske-sirius-person-spec.dc) | the events of a stage, a feed of 100 a page read with XPath, and each event's tax return, accepting the `404` and `410` the documentation specifies for an unknown person, a year without a tax return and a deleted one |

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

## What its tests verify

The module is a module of tests only, on dc's test kit (`src/test/java/module-info.java`), and depends on nothing else
of dc (`SiriusBoundaryTest`).

- `SpecificationTextsTest`: the specification is in the formatter's layout, prints back to its model and passes dc's
  validation.
- `skattemelding.SkattemeldingGoldenRunTest`: the specification for each event against the simulated source, `fastsatt`
  also as a stop and a resume on one store, compared with the streams in
  `src/test/resources/golden/ske-sirius-person-<event>`;
  `-Dgolden.update=true` rewrites them; read their diff. The certificate bundle is created by the kit's `TestKey`;
  plain HTTP on the kit's host does not use it. The golden runs compare the stream, not the page topic.
- `simulator.SiriusSource`: the simulated tax return sharing, from the event lists' OpenAPI 1.0.0 and the archived
  documentation of the tax return (40 fictional persons with synthetic identity numbers, 150 events a stage), and
  `SiriusSourceTest`, its responses the golden runs do not reach.
