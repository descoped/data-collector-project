---
title: "What's new"
description: "What the coming release, 4.0.0, offers to operators, specification authors and developers."
order: 1
---

# What's new

What each release of Data Collector (dc) offers its users: what you can do and what is more secure. The
[changelog](https://github.com/descoped/data-collector-project/blob/master/CHANGELOG.md) lists every change. This is the one document that names dc's versions; the others describe
dc as it is.

## 4.0.0 (not yet released)

4.0.0 is the first release built from this repository. It collects from an API, a web site or a product as a
[specification](glossary.md#specification) declares, and stores each entry once and in the source's order. It is not
released yet, so you build the image yourself, as [Getting started](user/getting-started.md) shows.

A release is the server image on Docker Hub, `descoped/data-collector`, and dc's jars, `io.descoped.dc`, on
`https://maven.descoped.io/releases/`, never on Maven Central ([Releasing](https://github.com/descoped/data-collector-project/blob/master/docs/releasing.md)). Until 4.0.0 is released, the
jars are SNAPSHOTs on `https://maven.descoped.io/` ([Depending on the SDK](https://github.com/descoped/data-collector-project/blob/master/docs/developer/sdk.md#depending-on-the-sdk)).
4.0.0 reads no specification, topic or configuration of dc 2.x, so you start with new specifications and new topics.

### What you can do

- **Write a specification as a short text.** A specification declares the language features it uses on its first line
  (`uses api 1, jq 1`), and dc refuses a keyword those features do not have. A specification runs no custom code. It
  contains queries in jq, XPath, regular expressions or CSS selectors, values, settings and secrets, and what the
  plug-ins of your deployment add ([Collecting from an API](user/specifications.md)).
- **Choose one of four collection modes.** api reads an API page by page, a crawl reads a web site, a journey runs steps
  in order before there is data, and a connector walks one product. All four write the same stream ([Collection
  modes](user/concepts.md#collection-modes)).
- **Try every example on your machine.** `just up acme` starts dc with a stand-in for the fictional Acme API, web site
  and OAuth issuer, and every example in the documentation runs against it ([Getting started](user/getting-started.md)).
- **Edit it in VS Code.** An extension provides syntax highlighting for `.dc` files and the `dc` blocks of Markdown. CI
  builds it as a package that you install manually, and it is not on a marketplace yet ([Editing in VS
  Code](user/specifications.md#editing-in-vs-code)).
- **Start from the API's own document.** The image drafts a specification from an OpenAPI document or an OData
  `$metadata`, for you to review, with a comment wherever the document lacks something that a collection needs. dc
  fetches nothing that the document references ([Drafting from an API document](user/drafts.md)).
- **Validate a specification before it runs.** `POST /specifications/validate` returns each error with its code, line
  and column. `POST /specifications/dry-run` tries one page against a response you saved, and sends and stores nothing.
  The image validates specification files without a server ([Check a
  specification](user/specifications.md#check-a-specification)).
- **Fetch one response while you write.** `POST /specifications/probe` sends one function's request, or fetches one page
  of a crawl, as a task sends it: through its login, the host limiter and the address guard, and returns the response
  without storing anything ([Fetch one response](user/rest-api.md#fetch-one-response)).
- **Store specifications on the server.** The server stores specifications as `<name>.dc` files in a directory you
  mount, and `If-Match` with the file's `ETag` prevents a lost update ([Stored
  specifications](user/rest-api.md#stored-specifications)).
- **Browse what a task collected.** `/topics` lists the topics, their messages and each message's contents, during and
  after a run ([Topics](user/rest-api.md#topics)).
- **Work in the browser.** The operator UI builds a specification step by step against real responses, manages the
  stored specifications, browses topic content and monitors tasks and hosts. An optional AI assistant writes
  validated specification text into the editor and proposes tasks and requests, which only your click sends ([The
  operator UI](user/ui.md)).
- **Resume without storing anything twice.** dc records each listing's progress in the topic's page topic, and a later
  run resumes where the previous run stopped, without writing an entry twice. A specification needs no keyword for this
  ([Pages, page marks and resume](user/concepts.md#pages-page-marks-and-resume)).
- **Read only what changed.** A feed carries a value to its next pass, such as a delta link or the time the pass started
  (`carry`), and restarts when the source no longer accepts that value (`restart when status 410`) ([Carried values for
  the next pass](user/specifications.md#carried-values-for-the-next-pass)).
- **Make the source run a job first.** A journey by requests starts an export job, polls until it is ready
  (`wait for ... every ... up to ...`), and passes the file to the steps that read it. A run that stops after the job
  was created resumes without creating it again, and `restart when status` starts again when the job no longer exists
  ([A journey by requests](user/journeys.md#a-journey-by-requests)).
- **Crawl a web site.** A crawl reads sitemaps, follows links to a depth within the scope you choose, obeys
  `robots.txt`, and stores each URL once, in an order that does not depend on timing. A recrawl stores only what
  changed, and pages that need scripts are rendered in a headless browser. A crawl can read a site behind a login that a
  browser journey performs ([Crawling a site](user/crawling.md)).
- **Collect from a product with a connector.** A connector is a plug-in that walks one product's API with keywords
  specific to that product, and a later run writes only what changed since ([Collecting with a
  connector](user/connectors.md)).
- **Log in.** Through requests that the specification declares, with OAuth 2.0 (client credentials, JWT bearer, refresh
  token, authorization code), with DPoP or certificate-bound tokens and the FAPI 2.0 profile, or in a real browser when
  the login is interactive ([Logins](user/logins.md)).
- **Rate limit every host.** A limiter for each host sets the concurrency limit and the minimum interval between
  requests, waits when the host is busy, and stops when the host blocks dc. A specification can declare a host's quota
  as a budget of units and the cost of each request, and dc spends the units evenly. Several servers can share a host's
  limits and budgets through PostgreSQL ([Rate limits per host](user/limits.md)).
- **Get every plug-in in the image.** The server image ships the content store `rawdata`, the query
  language `css`, the fetcher `browser`, the connector `sharepoint 1`, the OpenAPI and OData readers, and the host state
  store `postgres`. Each is used only where you select it ([The plug-ins the image
  ships](user/operations.md#the-plug-ins-the-image-ships)).
- **Add what your sources need as a plug-in**, without building dc: a query language, a fetcher, a function, a request
  signer, a connector, an API document reader, a processor, a content store, a host state store or an engine observer. A
  Java application can embed dc without the server, and a test kit runs a specification against a simulated source ([The
  SDK](https://github.com/descoped/data-collector-project/blob/master/docs/developer/sdk.md)).

### Security

- Every endpoint requires the server's bearer token, and the server does not start without one.
- A secret is sent only to the origins you bind it to, and a login's credentials only to the issuers you bind them to. A
  run that names an unbound one is refused before anything is sent.
- dc refuses private, loopback and cloud metadata addresses for hosts that a specification does not write itself, which
  protects against server-side request forgery (SSRF). It refuses a metadata address even for a host the specification
  writes, unless you allow the address.
- A redirect to another origin is stored and shown as its origin only, since a pre-signed URL is a credential as long as
  it is valid.
- A connector never sees a credential. dc sends the connector's requests with its logins, and only to the origins they
  are for.
- A connector never sees a credential. dc sends its requests with its logins, and only to the origins they are for.
- Encryption of topics fails closed, its keys come from your secret store, and a key can be changed.
- Secrets never reach logs, error messages, health, manifests or a dry run's response.

[Security](user/security.md) explains what each of these means for you.
