---
title: "Toll Tvinn"
description: >-
  Deprecated: Tolletaten's Tvinn, the clearance feed of customs declarations.
order: 3
deprecated: true
---

# Toll Tvinn

> **Deprecated.** Kept for reference only: Tolletaten's Tvinn responds only to the organisations Tolletaten has given
> access, and dc's project has none, so this collector is not run against its source. Its golden runs run against its
> simulator on every build. See [the collectors](../README.md#active-and-deprecated).

Tolletaten's Tvinn: the clearance feed of customs declarations. Access needs an agreement with Tolletaten.

| Specification | Collects | Needs |
|---|---|---|
| [`toll-tvinn-test-spec.dc`](specs/toll-tvinn-test-spec.dc) | the clearance feed, ten entries a page, each page's marker read from its link forward | Maskinporten, a grant a business certificate signs (`ssb-test-certs`) |
| [`toll-tvinn-api-test-spec.dc`](specs/toll-tvinn-api-test-spec.dc) | the same feed, 25 entries a page | a business certificate (`toll-test-certs`) |

Tolletaten does not document the feed, so its simulator follows the structure the specifications expect and its runs are
regression only.

## The Maskinporten login

A specification with an `oauth` login to Maskinporten needs the settings it reads, each as
`data.collector.settings.<name>` in the configuration, the certificate bundle whose key signs its grant, and the
operator's binding of that bundle to the issuer; without the binding it is sent to no issuer:

```properties
data.collector.credentials.ssb-test-certs.issuers=https://test.maskinporten.no/
```

## What its tests verify

The module is a module of tests only, on dc's test kit (`src/test/java/module-info.java`), and depends on nothing else
of dc except the simulated Maskinporten (`simulators/maskinporten`) (`TollTvinnBoundaryTest`).

- `SpecificationTextsTest`: each specification is in the formatter's layout, prints back to its model and passes dc's
  validation.
- The golden runs, a package for each way the feed is reached: `maskinporten.MaskinportenGoldenRunTest`
  (`toll-tvinn-test-spec.dc`, a grant to the simulated Maskinporten, once and as a stop and a resume on one store)
  and `certificate.CertificateGoldenRunTest` (`toll-tvinn-api-test-spec.dc`, no token), each compared with the files
  in `src/test/resources/golden/<specification>`; `-Dgolden.update=true` rewrites them; read their diff. The
  certificate bundles are created by the kit's `TestKey`; plain HTTP on the kit's host does not use them, so mutual TLS
  is not covered here.
- `simulator.ClearanceFeed`: the simulated clearance feed, an Atom feed of 45 fictional declarations whose tokens the
  simulated Maskinporten issues, and `ClearanceFeedTest`, its responses the golden runs do not reach.
