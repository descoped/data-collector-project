---
title: "Developing with dc"
description: "dc in code: the path of a specification through the modules, the four modes in core, and where to start."
order: 0
---

# Developing with dc

These pages are for Java developers who build on dc: a plug-in, an application that embeds dc, tests of
specifications, or a collector. They are also for those who change dc itself. To write specifications and run the
server, read [Using dc](../user/concepts.md) instead.

## dc in code

dc is a Maven reactor of named Java modules, built for JDK 27. A specification is read from its text into a model, a
tree of Java records in the plug-in API. Core checks the model before anything is sent, then a `Worker` runs it. The
worker writes each entry to a content store, which writes the topic and its `<topic>-pages`. Plug-ins add query
languages, fetchers, connectors, content stores and more, and they see only the plug-in API.

![A text is read into a model, checked, and run by a worker that writes to a content store](images/code-path.svg)

The figure shows the classes an application calls, in order:

- **Read.** `SpecificationReader` (module `data-collector-dsl-model`) reads the text into a `Specification`, or gives
  diagnostics that point at a line.
- **Check.** `SpecificationCheck` (`data-collector-core`) checks the model before anything is sent.
- **Run.** A `Worker` runs the model and writes each entry once, in the source's order.
- **Store.** A `ContentStore` writes the entries to the topic, and the run's progress to `<topic>-pages`.

[Architecture](architecture.md#the-modules) lists every module and how the modules depend on each other.

## The modes in code

Each [collection mode](../user/concepts.md#collection-modes) is a feature of the language, and core runs it in a
package of its own:

| Mode | Feature | Package of core | Its run |
|---|---|---|---|
| api | `api 1` | `io.descoped.dc.core.api` | `FeedLoop` |
| crawl | `crawl 1` | `io.descoped.dc.core.crawl` | `CrawlLoop` |
| journey | `journey 1` | `io.descoped.dc.core.journey` | `JourneyRun`, `ApiJourneyRun` |
| connector | a plug-in's feature | `io.descoped.dc.core.connector` | `WalkLoop` |

[The engine](engine.md) explains each mode's run, what it keeps in `<topic>-pages`, and how it resumes.

## Pick your path

Each path is a few pages, read in this order:

- **Write a plug-in:** [the SDK](sdk.md), then [Writing a plug-in](plugins.md), which starts from the plug-in
  template, then [the test kit](testkit.md#testing-a-plug-in) for the contract of its kind.
- **Embed dc in an application:** [the SDK](sdk.md), then [Embedding dc](embedding.md).
- **Test specifications:** [the test kit](testkit.md). A collector of this repository is a module of such tests:
  [Writing a collector](collectors.md).
- **Change dc:** [Architecture](architecture.md), then the part you change: [the engine](engine.md),
  [the language in code](language.md) or [the server](server.md). [The build](build.md) says how the reactor and its
  tests run.
