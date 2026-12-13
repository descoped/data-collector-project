---
title: "Roadmap"
description: >-
  What dc is to do next and later, and what is to be evaluated: the first release, keys in guarded memory, work in
  processes of its own, runs on a schedule, and the questions only a real source answers.
order: 2
---

# Roadmap

What Data Collector (dc) is to do next, and what is being considered. Nothing on this page is in dc yet: each item
says what dc does today and links to where the documentation says so. The items have no dates. What each release
gives is in [What's new](whats-new.md).

## Next

- **The first release.** dc is built from this repository and runs, but no release is out: there is no image on
  Docker Hub, and you build it yourself ([Getting started](user/getting-started.md)). A release is the server image
  on Docker Hub, in three variants for amd64 and arm64 ([Releasing](releasing.md)).
- **Keys in guarded memory while they sign.** Every other secret stays in guarded memory until dc uses it. Today a
  signing key (`client key`, a signer's `key`) is parsed on the Java heap for each signature, the DPoP key is made on
  the heap for the run, and the private key of a client certificate is on the heap for as long as the worker
  ([Secrets in memory](developer/architecture.md#secrets-in-memory)). These keys are to sign from guarded memory too.
- **Work in processes of its own.** Today every step of a run, a `process` step's processor included, runs in the
  server's own process ([The engine](developer/engine.md)). The work on the entries of a page is to be able to run in
  processes or containers that dc starts, with the same stream: the same positions, in the same order, each once.

## Later

- **Runs on a schedule.** The server runs a task only when it is asked to, with `PUT /tasks`
  ([The REST API](user/rest-api.md#start-a-task)). A scheduler would start a specification at the times it is given,
  one task per topic as now.
- **The VS Code extension on a marketplace.** CI builds the extension as a file that you install by hand
  ([Editing in VS Code](user/specifications.md#editing-in-vs-code)). It is to be published once dc is released.

## To be evaluated

- **How the SDK's jars are released.** The SDK's jars (the plug-in API, the language, the engine, the test kit and
  the BOM) are SNAPSHOTs on maven.descoped.io ([The SDK](developer/sdk.md#the-artifacts)). A release is the server
  image alone, and how released versions of the jars reach those who build plug-ins or embed dc is not decided.
- **What a real tenant answers.** The connector `sharepoint 1` and the collector of Confluence Cloud are written from
  Microsoft's and Atlassian's public documentation and tested against simulators. Where the documentation is silent,
  each says what it does until a tenant answers: the connector's
  [open questions](../plugins/connector-sharepoint/docs/sharepoint.md#open-questions), and the items to verify in the
  [Confluence collector](../collectors/confluence/README.md), whose later runs are not to be relied on before two of
  them are answered.
