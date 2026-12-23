---
title: "Roadmap"
description: >-
  What dc plans next and later, and what is to be evaluated: the first release, signing keys in guarded memory,
  processing in separate processes, scheduled runs, and the questions that only a real source can resolve.
order: 2
---

# Roadmap

The planned and considered features of Data Collector (dc). None of them is in dc yet: each item describes what dc does
today and links to where the documentation describes it. The items have no dates. [What's new](whats-new.md) lists what
each release contains.

## Next

These come first.

- **The first release.** dc builds from this repository and runs, but nothing is released. There is no image on Docker
  Hub, so you build it yourself ([Getting started](user/getting-started.md)). A release is the server image on Docker
  Hub, in three variants for amd64 and arm64, and dc's jars on `https://maven.descoped.io/releases/`
  ([Releasing](releasing.md)).
- **Signing keys in guarded memory.** Every other secret stays in guarded memory until dc uses it. Today a signing key
  (`client key`, a signer's `key`) is parsed on the Java heap for each signature, the DPoP key is generated on the heap
  for the run, and a client certificate's private key stays on the heap for the worker's lifetime ([Secrets in
  memory](developer/architecture.md#secrets-in-memory)). The plan is to sign with these keys from guarded memory too.
- **Processing in separate processes.** Today every step of a run, a `process` step's processor included, runs in the
  server process ([The engine](developer/engine.md)). The plan is to let dc process a page's entries in processes or
  containers that it starts, with the same stream: the same positions, in the same order, each once.

## Later

These come after the items above.

- **Scheduled runs.** The server runs a task only on request, with `PUT /tasks` ([Start a
  task](user/rest-api.md#start-a-task)). A scheduler would start a specification at configured times, one task per topic
  as today.
- **The VS Code extension on a marketplace.** CI builds the extension as a package that you install manually ([Editing
  in VS Code](user/specifications.md#editing-in-vs-code)). It is to be published once dc is released.

## To be evaluated

Only a real source can resolve these.

- **How a real tenant responds.** The connector `sharepoint 1` and one collector are written from their vendors' public
  documentation and tested against simulators. Where that documentation does not specify a behaviour, each states its
  current assumption until a tenant confirms it: the connector's [open
  questions](../plugins/connector-sharepoint/docs/sharepoint.md#open-questions), and the items to verify in the
  [Confluence collector](../collectors/confluence/README.md), whose later runs are not to be relied on before two of
  them are answered.
