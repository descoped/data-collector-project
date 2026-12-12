---
title: "Documentation"
description: >-
  The documentation of Data Collector, for those who run it and write specifications and for those who build on it
  or change it, with the reference of its specification language and a glossary of its terms.
order: 0
---

# Data Collector: documentation

Data Collector (dc) collects from APIs and web sites. You describe a source in a
[specification](glossary.md#specification), a short text that says where to start, where the entries are and how to
find the next page. dc checks the text, runs it as a [task](glossary.md#task) on its server, and stores each entry as a
[position](glossary.md#position) in a [topic](glossary.md#topic), once and in the order of the source. When a run
stops, the next run of the same specification goes on where it stopped.

This documentation is in two parts, for two kinds of reader, with the reference of the specification language and
of the [extension languages](extensions/README.md) that plug-ins add between them, and a [glossary](glossary.md) of
the terms all of them use. Every document is written from the code as
it is. What is unfinished is said where a reader meets it, in a paragraph that starts with "Not finished:". dc is not
released yet; [What's new](whats-new.md) says what its first release gives.

| Document | What it is |
|---|---|
| [What's new](whats-new.md) | What the coming release gives you, and what to do when moving to it. |
| [Roadmap](roadmap.md) | What dc is to do next, and what is being considered. |
| [Releasing](releasing.md) | How a release is made: the image on Docker Hub, the GitHub release, and the SNAPSHOTs of the libraries. |
| [Glossary](glossary.md) | The terms of this documentation, each with one meaning. |

## For those who use dc

You run the server, write specifications and run them. You do not need to read the code.

| Document | What it is |
|---|---|
| [Getting started](user/getting-started.md) | From nothing to a first topic: build and start the server, check and run a specification against a public API, follow the task, read what was stored. |
| [Concepts](user/concepts.md) | The ideas: specification and its features, functions and steps, task, topic and position, pages and resume, the collection modes, logins, limits per host, content stores, plug-ins. |
| [Writing a specification](user/specifications.md) | A specification for an API, step by step: requests, paging, items, queries, values, settings and secrets; then check it, try one page and run it. |
| [Crawling a site](user/crawling.md) | A crawl: its scope, sitemaps and links, `robots.txt`, the browser, the limits, resume and recrawl, and what it stores. |
| [Drafting from an API document](user/drafts.md) | A first specification from an OData `$metadata` or an OpenAPI document, for a person to review: the command, and how to read its comments. |
| [Logins](user/logins.md) | Logins by requests, OAuth 2.0 with its grants and bound tokens, and a login in a real browser. |
| [The REST API](user/rest-api.md) | Every endpoint of the server, with its parameters, bodies, answers and status codes. |
| [Configuration](user/configuration.md) | How a key is set, and every key with its default and meaning. |
| [Running dc](user/operations.md) | The image and its variants, the compose setups, plug-ins, the browsers, the store of host state, health, metrics, logs, integrity check and recovery. |
| [Security](user/security.md) | What dc protects and what you set: the server's token, secrets and where they may go, the address guard, encryption, client certificates. |

## The specification language

The rules of the language, for those who write specifications: a small core and versioned features, each a
reference of its own, with the JSON document of each feature that tools read.

| Document | What it is |
|---|---|
| [The specification language](language/README.md) | How the language is made of a core and features, and how they are versioned. |
| [core 1](language/core.md) | What every text is: its form, names, values, comments, and the grammar. |
| [api 1](language/api.md) | Collecting from an API: sources, requests, feeds, items, storing, limits. |
| [crawl 1](language/crawl.md) | Crawling a web site. |
| [journey 1](language/journey.md) | Steps in a real browser. |
| [auth 1](language/auth.md) | Logins. |
| [jq 1](language/jq.md), [xpath 1](language/xpath.md), [regex 1](language/regex.md) | The query languages. |

## Extension languages

The words that plug-ins add to the language, each a versioned feature that a text names on its `uses` line, with a
reference of its own that the plug-in keeps in its module.

| Document | What it is |
|---|---|
| [Extension languages](extensions/README.md) | What an extension language is, and the reference of each plug-in this repository ships, among them the query language `css`, the fetcher `browser` and the connector `sharepoint`. |

## For those who build on dc or change it

You write a plug-in, run dc inside your own application, or change dc's code. Start with
[the architecture](developer/architecture.md): the modules, the path of a specification from text to topic, and the
rules a change keeps.

| Document | What it is |
|---|---|
| [Architecture](developer/architecture.md) | The map of the code: the modules, the path of a specification, the server, the rules a change keeps. |
| [The SDK](developer/sdk.md) | The artifacts, the plug-in API and its stable packages, and what a plug-in must know when the server loads it. |
| [Writing a plug-in](developer/plugins.md) | Each kind of plug-in, how dc calls it, how it is registered, and the contract its tests extend. |
| [Embedding dc](developer/embedding.md) | Running specifications inside your own Java application. |
| [The test kit](developer/testkit.md) | Testing a specification or a plug-in against a scripted or recorded source. |
| [The engine](developer/engine.md) | How a run works: the compile, feeds and resume, logins, the crawl, the host limiter, the HTTP client. |
| [The language in code](developer/language.md) | The parser, the tables of the features, the model, and the documents written from the tables. |
| [The server](developer/server.md) | The application, its parts, extending it, and how the image is built. |
| [The build](developer/build.md) | The reactor, the rules of the build, the tests, CI, Renovate, releases and this site. |

See also the [examples](../examples/README.md), the [changelog](../CHANGELOG.md) and the
[project README](../README.md).
