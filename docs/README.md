---
title: "Documentation"
description: >-
  The documentation of Data Collector, for those who run it and write specifications and for those who build on it
  or change it, with the reference of its specification language and a glossary of its terms.
order: 0
---

# Data Collector: documentation

Data Collector (dc) collects from APIs and web sites. You describe a source in a
[specification](glossary.md#specification), a short text that says where to start, where the entries are and how to find
the next page. dc checks the text, runs it as a [task](glossary.md#task) on its server, and stores each entry as a
[position](glossary.md#position) in a [topic](glossary.md#topic), once and in the order of the source. When a run stops,
the next run of the same specification goes on where it stopped, and a later run can read only what changed.

This documentation is in two parts, for two kinds of reader, with the reference of the specification language and
of the [extension languages](extensions/README.md) that plug-ins add between them, and a [glossary](glossary.md) of
the terms all of them use. Every document is written from the code as it is. What is unfinished is said where a
reader meets it, in a paragraph that starts with "Not finished:". dc is not released yet;
[What's new](whats-new.md) says what its first release gives.

| Document | What it is |
|---|---|
| [What's new](whats-new.md) | What the coming release gives those who run dc, write specifications and build on it. |
| [Roadmap](roadmap.md) | What dc is to do next and later, and what is to be evaluated: the first release, keys in guarded memory, work in processes of its own, runs on a schedule, and the questions only a real source answers. |
| [Releasing](releasing.md) | How a release of dc is made: the server image on Docker Hub and the GitHub release, from CI, and the SNAPSHOTs of the libraries between releases. |
| [Glossary](glossary.md) | The terms of this documentation, each with one meaning. |

## For those who use dc

You run the server, write specifications and run them. You do not need to read the code.

| Document | What it is |
|---|---|
| [Getting started](user/getting-started.md) | From nothing to a first topic: build the image, start the server with its token, check and run a specification against Enhetsregisteret, follow the task, read what was stored, stop. |
| [Concepts](user/concepts.md) | The ideas dc is built on: specification, features, functions and steps, values, task, topic and position, the stream and its guarantees, pages and resume, the collection modes and drafts, logins, limits per host with budgets, content stores, plug-ins. |
| [Writing a specification](user/specifications.md) | How to write a specification for an API step by step, check it, try one page and run it as a task. |
| [Crawling a site](user/crawling.md) | Write and run a crawl of a web site: scope, `robots.txt`, sitemaps, links, the browser, logins, limits, resume, recrawl and what is stored. |
| [Collecting with a connector](user/connectors.md) | Collect one product through a connector, a plug-in's feature: how a text names it and its logins, how to check and run it, what a walk stores, and how it stops, resumes and reads what changed. |
| [Drafting from an API document](user/drafts.md) | Make a first specification from an API's own document (an OData `$metadata` or an OpenAPI document): what a draft is and is not, the command, and how to read its comments before it runs. |
| [Logins](user/logins.md) | How a specification logs in to a source: by requests, by OAuth 2.0, or in a real browser on a journey. |
| [The REST API](user/rest-api.md) | Every endpoint of the server: its method, parameters, body, answers and status codes. |
| [Configuration](user/configuration.md) | How a key is set, the files the image ships, and every key with its default and meaning. |
| [Running dc](user/operations.md) | The image, the stack, plug-ins, browsers, the store of host state, health, metrics, logs, a topic as files, checks and the draft command. |
| [Security](user/security.md) | What dc protects and what the operator sets: the token, secrets, credentials, the address guard. |

## The specification language

The rules of the language, for those who write specifications: a small core and versioned features, each a
reference of its own, with the JSON document of each feature that tools read.

| Document | What it is |
|---|---|
| [The specification language](language/README.md) | How the language is made of a core and versioned features, and its documents for people and tools. |
| [core 1](language/core.md) | What every specification is: tokens, blocks, the uses line, parameters, values, mistakes, layout. |
| [api 1](language/api.md) | The source, requests and feeds, the steps that split an answer into items and store them, and the queries that read it. |
| [crawl 1](language/crawl.md) | The feature that crawls a web site. |
| [journey 1](language/journey.md) | A path through a web site in a browser or an API by requests, its steps and logins. |
| [auth 1](language/auth.md) | Logins by requests, OAuth 2.0 logins and logins from a journey, word by word. |
| [jq 1](language/jq.md) | Queries in jq on JSON documents: what a query reads and gives, its bindings and its codes. |
| [xpath 1](language/xpath.md) | Queries in XPath 1.0 on XML documents: what a query reads and gives, its bindings and its codes. |
| [regex 1](language/regex.md) | Java regular expressions on the text of the query before them in a pipeline. |

## Extension languages

The words that plug-ins add to the language, each a versioned feature that a text names on its `uses` line, with a
reference of its own that the plug-in keeps in its module.

| Document | What it is |
|---|---|
| [Extension languages](extensions/README.md) | The languages that plug-ins add to the specification language, each a versioned feature with its own reference, kept in the plug-in's module. |
| [css 1](../plugins/query-css/docs/css.md) | The query language `css`: CSS selectors on the HTML of a page, as a split or as a value, and an attribute read with `::attr(name)`. |
| [browser 1](../plugins/fetcher-browser/docs/browser.md) | The fetcher `browser`: a page rendered in a headless browser before its steps read it, its options, the page's own requests under dc's guard and host limiter, and the browser session of a journey. |
| [sharepoint 1](../plugins/connector-sharepoint/docs/sharepoint.md) | The connector `sharepoint`: the sites, document libraries, files, lists and pages of SharePoint Online through Microsoft Graph, who has access to them, how to set it up, and its words. |

## Collectors

dc's real specifications for real sources, each with its tests and a simulator of its source.

| Document | What it is |
|---|---|
| [Collectors](../collectors/README.md) | The collectors this repository keeps, active and deprecated, each with what it collects and how to run it against its source. |

## For those who build on dc or change it

You write a plug-in or a collector, run dc inside your own application, or change dc's code. Start with
[the architecture](developer/architecture.md): the modules, the path of a specification from text to topic, and the
rules a change keeps.

| Document | What it is |
|---|---|
| [Architecture](developer/architecture.md) | The map of the code: the modules, the path of a specification from text to stream, the server, the ideas that hold the code together and the rules a change keeps. |
| [The SDK](developer/sdk.md) | The plug-in API, the embedding API, the test kit and the contracts, and how to build on them. |
| [Writing a plug-in](developer/plugins.md) | How to write each kind of plug-in of dc, register it, and hold it to the contract of its kind. |
| [Embedding dc](developer/embedding.md) | Running specifications inside a Java application: reading, checking, running and dry-running them. |
| [The test kit](developer/testkit.md) | How to test a specification or a plug-in against dc itself, with a scripted source or a simulator of its own. |
| [Writing a collector](developer/collectors.md) | How a collector keeps the specifications of one source and their tests on the test kit, and how they run. |
| [The engine](developer/engine.md) | How a run works in data-collector-core, from the compile to the stream, the limiter and the client. |
| [The language in code](developer/language.md) | How the code reads, formats and prints a specification, the tables of the language, and how it changes. |
| [The server](developer/server.md) | The Undertow application, the parts of the server, its plug-in layers and the build of its image. |
| [The build](developer/build.md) | The reactor, the rules of the build, the test tiers, CI, Renovate, SNAPSHOTs, releases, the site and the VS Code extension. |

See also the [examples](../examples/README.md), the [collectors](../collectors/README.md), the
[changelog](../CHANGELOG.md) and the [project README](../README.md).
