---
title: "Documentation"
description: >-
  The documentation of Data Collector: where to start, which pages to read for what you want to do, and what each
  section of the docs holds.
order: 0
---

# Data Collector: documentation

Data Collector (dc) is a server that collects data from APIs and web sites and stores it as it came. You write what
to collect in a [specification](glossary.md#specification), a short text that dc checks before it sends a request.
dc runs the text as a [task](glossary.md#task), and writes each entry to a [topic](glossary.md#topic) once, in the
source's order, also after a stop.

## Start here

Two pages come first, whatever you want to do with dc:

- [What dc can do](user/overview.md) lists every capability of dc, by area, with a link to the page that explains it.
- [Getting started](user/getting-started.md) is a first run on your machine, against a stand-in for the Acme orders
  API.

[Key concepts](user/concepts.md) then explains the model of dc that every other page builds on.

## Pages by task

Each row names a task and the pages to read for it, in order:

| You want to | Read |
|---|---|
| Collect from an API | [Key concepts](user/concepts.md), [Collecting from an API](user/specifications.md), [Logins](user/logins.md) |
| Start from an API document | [Drafting from an API document](user/drafts.md) |
| Crawl a web site | [Key concepts](user/concepts.md), [Crawling a site](user/crawling.md) |
| Run a job or a login first | [Walking a journey](user/journeys.md), [Logins](user/logins.md) |
| Keep within a host's limits | [Being gentle with hosts](user/limits.md) |
| Collect from a product | [Collecting with a connector](user/connectors.md), then the connector's reference |
| Look up a word | [The specification language](language/README.md), [Extension languages](extensions/README.md) |
| Run the server | [Running dc](user/operations.md), [Security](user/security.md), [Configuration](user/configuration.md), [The REST API](user/rest-api.md) |
| See real specifications | [Collectors](../collectors/README.md) |
| Write a plug-in | [The SDK](developer/sdk.md), [Writing a plug-in](developer/plugins.md), [The test kit](developer/testkit.md) |
| Embed dc | [The SDK](developer/sdk.md), [Embedding dc](developer/embedding.md) |
| Change dc | [Architecture](developer/architecture.md), [The engine](developer/engine.md), [The build](developer/build.md) |

## The sections

The sidebar has six sections, in reading order:

- **Start here** holds this page, [What's new](whats-new.md), the [Roadmap](roadmap.md),
  [Releasing](releasing.md) and the [Glossary](glossary.md).
- **Using dc** is for those who write specifications and run the server: what dc can do, the concepts, a first run,
  a guide for each task, and the reference of the server ([What dc can do](user/overview.md)).
- **The specification language** is the reference of every word of dc's own features: the core, `api`, `crawl`,
  `journey` and `auth`, and the query languages `jq`, `xpath` and `regex` ([its home](language/README.md)).
- **Extension languages** are the words that plug-ins add, such as the query language `css` and the fetcher
  `browser`, each with a reference the plug-in keeps ([its home](extensions/README.md)).
- **Collectors** are dc's real specifications for real sources, each with its tests and a simulator of its source
  ([its home](../collectors/README.md)).
- **Developing with dc** is for those who build on dc with the SDK, plug-ins, embedding and the test kit
  ([The SDK](developer/sdk.md)), and for those who change its code ([Architecture](developer/architecture.md)).

The repository also has [examples](../examples/README.md) to run and extend dc, and a [changelog](../CHANGELOG.md).
