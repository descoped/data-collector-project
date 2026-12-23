---
title: "Documentation"
description: >-
  The documentation of Data Collector: where to start, which pages to read for each task, and what each section of the
  docs contains.
order: 0
---

# Data Collector: documentation

Data Collector (dc) is a server that collects data from APIs and web sites and stores it unchanged. You declare what to
collect in a [specification](glossary.md#specification), a short text that dc validates before it sends a request. dc
runs the specification as a [task](glossary.md#task), and writes each entry to a [topic](glossary.md#topic) once, in the
source's order, also after a stop.

## Start here

Read these two pages first, whatever you plan to do with dc:

- [What dc can do](user/overview.md) lists every capability of dc, by area, with a link to the page that explains it.
- [Getting started](user/getting-started.md) is a first run on your machine, against a stand-in for the Acme orders
  API.

[Key concepts](user/concepts.md) then explains dc's model, which every other page builds on.

## Pages by task

Each row lists a task and the pages to read for it, in order:

| Task | Read |
|---|---|
| Collect from an API | [Key concepts](user/concepts.md), [Collecting from an API](user/specifications.md), [Logins](user/logins.md) |
| Start from an API document | [Drafting from an API document](user/drafts.md) |
| Crawl a web site | [Key concepts](user/concepts.md), [Crawling a site](user/crawling.md) |
| Run a job or a login first | [Running a journey](user/journeys.md), [Logins](user/logins.md) |
| Stay within a host's limits | [Rate limits per host](user/limits.md) |
| Collect from a product | [Collecting with a connector](user/connectors.md), then the connector's reference |
| Look up a keyword | [The specification language](language/README.md), [Extension languages](extensions/README.md) |
| Run the server | [Running dc](user/operations.md), [Security](user/security.md), [Configuration](user/configuration.md), [The REST API](user/rest-api.md) |
| Work in the browser | [The operator UI](user/ui.md) |
| See real specifications | [Collectors](../collectors/README.md) |
| Write a plug-in | [The SDK](developer/sdk.md), [Writing a plug-in](developer/plugins.md), [The test kit](developer/testkit.md) |
| Embed dc | [The SDK](developer/sdk.md), [Embedding dc](developer/embedding.md) |
| Change dc | [Architecture](developer/architecture.md), [The engine](developer/engine.md), [The build](developer/build.md) |

## The sections

The sidebar has six sections, in reading order:

- **Start here** contains this page, [What's new](whats-new.md), the [Roadmap](roadmap.md), [Releasing](releasing.md)
  and the [Glossary](glossary.md).
- **Using dc** is for those who write specifications and run the server: what dc can do, the concepts, a first run, a
  guide for each task, and the server reference ([What dc can do](user/overview.md)).
- **The specification language** is the reference of every keyword of dc's own features: the core, `api`, `crawl`,
  `journey` and `auth`, and the query languages `jq`, `xpath` and `regex` ([its home](language/README.md)).
- **Extension languages** are the keywords that plug-ins add, such as the query language `css` and the fetcher
  `browser`, each with a reference maintained with the plug-in ([its home](extensions/README.md)).
- **Collectors** are dc's real specifications for real sources, each with its tests and a simulator of its source ([its
  home](../collectors/README.md)).
- **Developing with dc** is for those who build on dc with the SDK, plug-ins, embedding and the test kit ([The
  SDK](developer/sdk.md)), and for those who change its code ([Architecture](developer/architecture.md)).

The repository also has [examples](../examples/README.md) to run and extend dc, and a [changelog](../CHANGELOG.md).
