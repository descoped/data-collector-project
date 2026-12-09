---
title: "What's new"
description: "What the coming release, 4.0.0, gives those who run dc and write specifications, and what to do when moving to it."
order: 1
---

# What's new

What each release of Data Collector (dc) gives you, told from your side: what you can do, what was fixed, and what to
do when you move up from the release before. Every change, item by item, is in the
[changelog](../CHANGELOG.md). This is the one document that names dc's versions; the others describe dc as it is.

## 4.0.0 (not yet released)

4.0.0 is the first release built from this repository, and a rebuild of dc 2.x around one job: collect from an API or
a web site as a [specification](glossary.md#specification) says, and keep each entry once and in the source's order.
It is not released yet. Until it is, you build the image yourself, as
[Getting started](user/getting-started.md) shows. From 4.0.0 on, the server image is on Docker Hub as
`descoped/data-collector` ([Releasing](releasing.md)). The SDK's jars are SNAPSHOTs under `io.descoped.dc` on
maven.descoped.io.

### What you can do

- **Write a specification as a short text.** A text names the parts of the language it uses on its first line
  (`uses api 1, jq 1`), and dc refuses a word those parts do not have. A text runs no code of its own: it has queries
  in jq, XPath, regular expressions or CSS selectors, values, settings and secrets, and the functions your deployment
  installs. [Writing a specification](user/specifications.md) builds one step by step; the
  [specification language](language/README.md) has every rule.
- **Check a specification before it runs.** `POST /specifications/validate` answers with each mistake, its code, line
  and column, and `POST /specifications/dry-run` tries one page against an answer you saved, sending and storing
  nothing. The image checks specification files without a server. See [the REST API](user/rest-api.md).
- **Resume without storing anything twice.** dc keeps each complete page of a feed under a
  [page mark](glossary.md#page-mark), and a later run of the same feed goes on after the last one. A specification
  says nothing about it. See [Concepts](user/concepts.md).
- **Crawl a web site.** A crawl reads sitemaps, follows links to a depth within the part of the site you choose,
  obeys `robots.txt`, and stores each URL once, in an order that does not depend on timing. A recrawl stores only
  what changed, and pages that need scripts are rendered in Lightpanda. See [Crawling a site](user/crawling.md).
- **Log in.** By requests the text writes, with OAuth 2.0 (client credentials, JWT bearer as Maskinporten uses,
  refresh token, authorization code), with DPoP or certificate-bound tokens and the FAPI 2.0 profile, or in a real
  browser when a person must sign in. See [Logins](user/logins.md).
- **Be gentle with every host.** A limiter for each host sets how many requests go at once and how far apart, waits
  when the host is busy, and stops when it blocks dc. Several servers can share a host's budget through PostgreSQL.
  See [Running dc](user/operations.md).
- **Add what your sources need as a plug-in**, without building dc: a query language, a fetcher, a function, a
  request signer, a processor, a content store, a store of host state or an engine observer. A Java application can
  run dc without the server, and a test kit runs a specification against a scripted source. See
  [the SDK](developer/sdk.md).

### What is safer

- Every endpoint requires the server's bearer token, and the server does not start without one.
- A secret goes only to the origins you bind it to, and a login's credentials only to the issuers you bind them to.
  A run that names an unbound one is refused before anything is sent.
- dc refuses private, loopback and cloud metadata addresses for hosts a specification does not write itself.
- Encryption of topics fails closed, its keys come from your secret store, and a key can be changed.
- Secrets never reach logs, error messages, health, manifests or a dry run's answer.

[Security](user/security.md) says what each of these means for you.

### What to do when moving from 2.x

- **Rewrite each specification as text.** The JSON and YAML forms, the Java builders, expressions (JEXL),
  `paginate` and loading a processor by class name are gone. A 2.x specification does not run on 4.0.0.
- **Start new topics.** 4.0.0 does not read topics that 2.x wrote, and its encrypted content is in a format no
  earlier version reads.
- **Move to JDK 27** where you run dc's jars yourself, with `--enable-preview`, and
  `--enable-native-access=io.descoped.safe` where secrets are used.
- **Give the server its token, and bind your credentials** to their origins and issuers, as
  [Security](user/security.md) shows.
- **Look over the configuration.** Keys, endpoints, health and metric names changed where that made dc simpler;
  [Configuration](user/configuration.md) lists every key there is.
