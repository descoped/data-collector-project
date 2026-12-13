---
title: "What's new"
description: "What the coming release, 4.0.0, gives those who run dc, write specifications and build on it."
order: 1
---

# What's new

What each release of Data Collector (dc) gives you, told from your side: what you can do and what is safer. Every
change, item by item, is in the [changelog](../CHANGELOG.md). This is the one document that names dc's versions; the
others describe dc as it is.

## 4.0.0 (not yet released)

4.0.0 is the first release built from this repository. It collects from an API, a web site or a product as a
[specification](glossary.md#specification) says, and keeps each entry once and in the source's order. It is not
released yet. Until it is, you build the image yourself, as [Getting started](user/getting-started.md) shows. From
4.0.0 on, the server image is on Docker Hub as `descoped/data-collector`, and the SDK's jars, under `io.descoped.dc`,
are on <https://maven.descoped.io/releases/> ([Releasing](releasing.md)); until then they are SNAPSHOTs on
maven.descoped.io. 4.0.0 reads no specification, topic or configuration of
dc 2.x, so you start with new specifications and new topics.

### What you can do

- **Write a specification as a short text.** A text names the parts of the language it uses on its first line
  (`uses api 1, jq 1`), and dc refuses a word those parts do not have. A text runs no code of its own. It has queries
  in jq, XPath, regular expressions or CSS selectors, values, settings and secrets, and what the plug-ins of your
  deployment add. [Writing a specification](user/specifications.md) builds one step by step; the
  [specification language](language/README.md) has every rule.
- **Edit it in VS Code.** An extension colours `.dc` files and the `dc` blocks of Markdown. CI builds it as a file to
  install by hand; it is not on a marketplace yet
  ([Editing in VS Code](user/specifications.md#editing-in-vs-code)).
- **Start from the API's own document.** The image drafts a specification from an OData `$metadata` or an OpenAPI
  document, for you to review, with a comment wherever the document is silent on what a collection needs. Nothing the
  document names is fetched ([Drafting from an API document](user/drafts.md)).
- **Check a specification before it runs.** `POST /specifications/validate` answers with each mistake, its code, line
  and column, and `POST /specifications/dry-run` tries one page against an answer you saved, sending and storing
  nothing. The image checks specification files without a server. See [the REST API](user/rest-api.md).
- **Resume without storing anything twice.** dc keeps records of each listing in the topic's page topic, and a later
  run goes on where the run before stopped, writing no entry twice. A specification says nothing about it. See
  [Concepts](user/concepts.md#pages-page-marks-and-resume).
- **Read only what changed.** A feed carries a value to its next pass, such as a delta link or the time the pass
  started (`carry`), and starts over when the source has forgotten where it was (`restart when status 410`)
  ([Carried values for the next pass](user/specifications.md#carried-values-for-the-next-pass)).
- **Make the source run a job first.** A journey by requests creates an export job, waits until it is ready
  (`wait for ... every ... up to ...`), and hands its id to the feed that reads it. A run that stops after the job
  was made goes on without making it again
  ([A journey by requests](user/specifications.md#a-journey-by-requests-for-a-job-the-source-runs-first)).
- **Crawl a web site.** A crawl reads sitemaps, follows links to a depth within the part of the site you choose,
  obeys `robots.txt`, and stores each URL once, in an order that does not depend on timing. A recrawl stores only
  what changed, pages that need scripts are rendered in Lightpanda, and a crawl can read a site behind a login that a
  browser journey makes. See [Crawling a site](user/crawling.md).
- **Collect a product with a connector.** A connector is a plug-in that walks one product's API in that product's
  words, and a later run writes only what changed since. The image has one, `sharepoint 1`, written from Microsoft's
  public documentation and not yet run against a real tenant. See [Collecting with a connector](user/connectors.md).
- **Log in.** By requests the text writes, with OAuth 2.0 (client credentials, JWT bearer as Maskinporten uses,
  refresh token, authorization code), with DPoP or certificate-bound tokens and the FAPI 2.0 profile, or in a real
  browser when a person must sign in. See [Logins](user/logins.md).
- **Be gentle with every host.** A limiter for each host sets how many requests go at once and how far apart, waits
  when the host is busy, and stops when it blocks dc. A text can state a host's quota as a budget of units and what
  each request costs, and dc spends the units evenly. The requests a rendered page makes of its own count too.
  Several servers can share a host's limits and budgets through PostgreSQL. See
  [Limits per host](user/concepts.md#limits-per-host) and [Running dc](user/operations.md#several-instances-postgres).
- **Get every plug-in in the image.** The server image ships the content stores, the query language `css`, the fetcher
  `browser`, the connector `sharepoint 1`, the OData and OpenAPI readers (`odata`, `openapi`), and the store of host
  state `postgres`. Each is used only where you choose it ([Running dc](user/operations.md#adding-plug-ins)).
- **Add what your sources need as a plug-in**, without building dc: a query language, a fetcher, a function, a
  request signer, a connector, a reader of API documents, a processor, a content store, a store of host state or an
  engine observer. A Java application can run dc without the server, and a test kit runs a specification against a
  scripted or simulated source. See [the SDK](developer/sdk.md).

### What is safer

- Every endpoint requires the server's bearer token, and the server does not start without one.
- A secret goes only to the origins you bind it to, and a login's credentials only to the issuers you bind them to.
  A run that names an unbound one is refused before anything is sent.
- dc refuses private, loopback and cloud metadata addresses for hosts a specification does not write itself.
- A redirect to another origin is stored and shown by its origin alone, since a pre-signed URL is a credential while
  it lasts.
- A connector never sees a credential. dc sends its requests with its logins, and only to the origins they are for.
- Encryption of topics fails closed, its keys come from your secret store, and a key can be changed.
- Secrets never reach logs, error messages, health, manifests or a dry run's answer.

[Security](user/security.md) says what each of these means for you.
