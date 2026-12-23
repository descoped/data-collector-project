---
title: "Altinn 3"
description: >-
  Deprecated: the instances of an Altinn 3 app and their data, with a Maskinporten token exchanged for Altinn's.
order: 4
deprecated: true
---

# Altinn 3

> **Deprecated.** Kept for reference only: an Altinn 3 app's instances are open only to the app's owner and the
> organisations it gives access, and dc's project has none, so this collector is not run against its source. Its
> golden runs run against its simulator on every build. See [the collectors](../README.md#active-and-deprecated).

Altinn 3 storage: the instances of an app and their data. A Maskinporten token is exchanged for an Altinn token by a
login by requests, which the other requests use. Access needs an agreement with Digdir and the app's owner.

| Specification | Collects | Needs |
|---|---|---|
| [`altinn3-test-spec.dc`](specs/altinn3-test-spec.dc) | the instances of an app, each with its data elements | Maskinporten, a grant a business certificate signs (`ssb-test-certs`); the settings `maskinporten.clientId` and `ssb.altinn.appId` |

Its simulator is built from the public documentation of Altinn Authentication and Storage.

## The Maskinporten login

A specification with an `oauth` login to Maskinporten needs the settings it reads, each as
`data.collector.settings.<name>` in the configuration, the certificate bundle whose key signs its grant, and the
operator's binding of that bundle to the issuer; without the binding it goes to none:

```properties
data.collector.credentials.ssb-test-certs.issuers=https://test.maskinporten.no/
```

## What its tests verify

The module is a module of tests only, on dc's test kit (`src/test/java/module-info.java`), and depends on nothing else
of dc except the simulated Maskinporten (`simulators/maskinporten`) (`Altinn3BoundaryTest`). Its Java names follow its
folder (`altinn3`, `Altinn3`); its module is `io.descoped.dc.collectors.altinn.tests`, since javac's lint refuses a
component of a module name that ends in a digit.

- `SpecificationTextsTest`: the specification is in the formatter's layout, prints back to its model and passes dc's
  validation.
- `instances.InstancesGoldenRunTest`: the specification against the simulated platform and Maskinporten, compared with
  the stream in `src/test/resources/golden/altinn3-test`; `-Dgolden.update=true` rewrites it; read its diff. The
  certificate bundle is created by the kit's `TestKey`, and bound to the issuer. The golden run compares the stream,
  not the page topic.
- `simulator.Altinn3Platform`: the simulated platform, Altinn Authentication's exchange of a Maskinporten token and
  Altinn Storage's instances and data elements (12 fictional instances, one attachment gone and one failing, which the
  specification accepts), and `Altinn3PlatformTest`, its refusals the golden run does not reach.
