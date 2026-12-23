---
title: "Collectors"
description: >-
  dc's real specifications for real sources: the collectors, active and deprecated, and how to run one.
order: 0
---

# Collectors

A collector is the collection of one domain's data: its specifications in `specs/`, its tests, and a simulator of
its source with fictional data, so that its golden runs run on every build without the source. The collectors are
not part of dc. They build on its specification language and its engine as any user's specifications do, and they
are never published.

Each collector is a separate Maven module. Its golden runs replay its specifications against its simulator, or
against responses recorded from its source, and compare what they publish with the files in `src/test/resources/golden`,
as dc's own golden runs do. Only a public source is called by a collector's tests: those tests are tagged `live` and
run weekly (`live.yml`); a source that needs an agreement or a login is never called by a test.

Each collector's tests are a named module (`src/test/java/module-info.java`, `io.descoped.dc.collectors.<name>.tests`),
a module of tests only on dc's test kit, read in its one folder: its README, its `specs/`, its tests by feature, its
recordings or simulator (package `simulator`) and its golden files. It depends on dc's test kit, the simulators of
`simulators/` and, in its tests, dc's plug-ins, and enforces that with the kit's `PluginBoundary`; each test creates
its own simulated sources, which its case serves.
[Writing a collector](../docs/developer/collectors.md) is the developer's guide to a collector's folder, its tests
and how to add one.

| Collector | Source | Status |
|---|---|---|
| [`brreg`](brreg/README.md) | Brønnøysundregistrene, Enhetsregisteret, a public register | active |
| [`graph`](graph/README.md) | Microsoft Graph, the changes of a drive by its delta | active |
| [`moveit`](moveit/README.md) | MOVEit Transfer, a product with a public REST API | active |
| [`confluence`](confluence/README.md) | Confluence Cloud, a product with a public REST API | active |
| [`freg`](freg/README.md) | Skatteetaten, Folkeregisteret (FREG) | deprecated |
| [`sirius`](sirius/README.md) | Skatteetaten, Sirius tax return sharing | deprecated |
| [`toll-tvinn`](toll-tvinn/README.md) | Tolletaten, Tvinn clearance feed | deprecated |
| [`altinn3`](altinn3/README.md) | Altinn 3 storage | deprecated |

## Active and deprecated

An active collector is kept working: when dc changes, its specifications and tests change with it.

A deprecated collector is kept for reference only. Its source is an API of a public register (Skatteetaten's
Folkeregisteret and Sirius, Tolletaten's Tvinn, an Altinn 3 app) that responds only to the organisations the agency has
given access, and dc's project has none, so the collector is not run against its source. It still compiles and its
golden runs still run against its simulator on every build, so a change to dc that breaks it is detected. Its simulator
follows the source's public documentation where there is some, and the structure its specifications expect where there
is none, so it shows what the specification expects, not what the source does today.

## Simulators of closed sources

A closed source cannot be reached from dc's tests, so a simulator replaces it, written from the provider's
public documentation. A simulator that the tests of more than one unit need lives in `simulators/`; one that a single
collector needs stays in that collector's `simulator` package.

| Simulator | What it simulates | Used by |
|---|---|---|
| [`maskinporten`](../simulators/maskinporten) | Digdir's Maskinporten, in its two environments | [altinn3](altinn3/README.md), [freg](freg/README.md), [toll-tvinn](toll-tvinn/README.md), core's tests |
| [`entra`](../simulators/entra) | a tenant of Microsoft Entra ID's v2.0 endpoints | the `sharepoint` connector, core's tests |
| [`helseid`](../simulators/helseid) | HelseID | core's tests |
| [`graph`](../simulators/graph) | SharePoint Online as Microsoft Graph v1.0 exposes it | [graph](graph/README.md), the `sharepoint` connector |

Each issuer is built on the test kit's `OAuthIssuer`. [The test kit](../docs/developer/testkit.md) describes how a case
serves a simulated source.

## Running one against its source

A specification is the body of `PUT /tasks`, as [Getting started](../docs/user/getting-started.md) shows. Each
collector's README states what its source needs: the agreement with its owner, the client certificate or the login, and
the settings.
