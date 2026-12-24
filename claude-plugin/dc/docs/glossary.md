---
title: "Glossary"
description: "The terms of this documentation, each with one definition and a link to the page that explains it."
order: 4
---

# Glossary

This page defines the terms that the documentation of Data Collector (dc) uses, each in one or two sentences. Each
term links to the page that explains it in full. The terms are grouped by area, in the order a reader meets them.

## The specification and its language

A specification is written in dc's specification language. These terms name its parts.

### Specification

A text file that declares what dc collects and how: the features it uses, its topic, its source, its logins and its
functions. dc validates it before it sends any request. See [A specification](user/concepts.md#a-specification).

### Model

The in-memory representation of a specification. dc parses a specification into it and can print it back as the same
specification. An application that embeds dc works with it. See
[Embedding dc](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md#parsing-a-specification-into-the-model).

### Uses line

The first line of every specification. It declares each feature the specification uses, with its version, such as
`uses api 1, jq 1`. dc refuses a keyword of a feature that the line does not declare. See
[The uses line and conformance](language/core.md#the-uses-line-and-conformance).

### Feature

A named, versioned part of the specification language that owns its keywords, such as `api 1`, `crawl 1` or `jq 1`.
A plug-in can add one. See [The specification language](language/README.md).

### Extension language

A feature that a plug-in adds to the language, such as the query language `css 1` or the fetcher `browser 1`. Each
has its own reference. See [Extension languages](extensions/README.md).

### Collection mode

How a run chooses its next request: api (the specification declares each request), crawl (links and sitemaps),
journey (steps in order) or connector (a plug-in that knows one product). See
[Collection modes](user/concepts.md#collection-modes).

### Function

A named part of a specification that a run starts at or that a step calls: a request, a feed, a crawl, a journey or
a connector's function. A run starts at the first function. See
[Functions, steps and queries](user/concepts.md#functions-steps-and-queries).

### Feed

A function that requests one page after another from a source, from a `start` value to the last `next`. See
[Paging with a feed](user/specifications.md#paging-with-a-feed).

### Paging value

The single value that moves a feed from page to page, such as a page number or a cursor. `start` sets it and `next`
updates it. See [Paging with a feed](user/specifications.md#paging-with-a-feed).

### Step

A line of a function that runs on the current response: `items`, `store`, `call`, `each` or `process`. See
[Steps](language/api.md#steps).

### Item

One element of a response that an `items` step extracts, with the key that sets its position. Each item is one
[entry](#entry). See [Items, keys and stored content](user/specifications.md#items-keys-and-stored-content).

### Source

The base URL of a specification's requests, with the headers, signer and limits that apply to its origin. See
[The topic and the source](user/specifications.md#the-topic-and-the-source).

### Origin

The scheme, host and port of a URL, such as `https://api.example.com:443`. dc binds credentials to origins. See
[What dc protects](user/security.md#what-dc-protects).

### Value

The content of a field of a specification: a string with `${name}` placeholders, an integer, `true` or `false`, a
query, a setting, a secret or a call of a plug-in's function. dc never executes a value as code. See
[Values](language/core.md#values).

### Setting

A value from the server's configuration that a specification reads with `setting 'name'`, from the key
`data.collector.settings.<name>`. A setting is not for secrets. See
[Settings and secrets](user/specifications.md#settings-and-secrets).

### Secret

A value that a specification reads from the secrets provider with `secret 'name'`, at the moment a request needs it.
dc sends it only to the origins the operator binds it to. See
[Secrets in a specification](user/security.md#secrets-in-a-specification).

### Secrets provider

The secret store that dc reads secrets from: a local file, mounted files, Google Secret Manager or AWS Secrets
Manager. See [Secret stores](user/security.md#secret-stores).

### Query language

A language that extracts values and lists from a document. A query is written as the language's name and the query
in single quotes: `jq '.id'`, `xpath '//entry'`, `regex '[0-9]+'`, `css 'a::attr(href)'`. See
[Queries in jq, XPath, regex and CSS](user/specifications.md#queries-in-jq-xpath-regex-and-css).

### Signer

A plug-in component that signs each request to a source that requires request signing. A specification names it with
`signed by`. See [Signers](language/api.md#signers).

### Processor

Code of a deployment that a `process` step runs on a response. It returns named values that the later steps can read.
See [Steps](language/api.md#steps).

### Diagnostic

One result of validating a specification: an error or a warning, with a code, a message, and the line and column it
refers to. See [Check a specification](user/specifications.md#check-a-specification).

## Running a specification

A specification runs as a task on the server, or in a worker of an application.

### Task

One run of a specification on the server, started with `PUT /tasks`. The server runs one task per topic at a time.
See [A task](user/concepts.md#a-task).

### Task settings

The options of a task, passed as query parameters of `PUT /tasks`: `limit`, `read-ahead`, `debug` and `previous`.
Every other query parameter sets a parameter of the specification. See
[Start a task](user/rest-api.md#start-a-task).

### Entry limit

The task setting `limit`, which ends a run after about that many entries. A later run resumes from where it ended.
See [Task settings](user/rest-api.md#task-settings).

### Worker

The component that runs one specification. The server creates one for each task, and an application that embeds dc
builds its own. See [Building a worker](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md#building-a-worker).

### Resume

How a run continues on a topic that an earlier run wrote to: it continues where that run stopped, and writes no
position twice. A specification needs no keyword for it. See
[Pages, page marks and resume](user/concepts.md#pages-page-marks-and-resume).

### Dry run

A trial of one function against a response you saved. dc sends no request and stores nothing. See
[Try one page with a dry run](user/specifications.md#try-one-page-with-a-dry-run).

### Probe

One request of a function, or one page of a crawl, sent as a task sends it: through its login, the host limiter and the
address guard. dc returns the response and stores nothing. See [Fetch one
response](user/rest-api.md#fetch-one-response).

### Stored specification

A specification the server stores as a file `<name>.dc` in its specifications directory. Storing validates nothing
and starts no task. See [Stored specifications](user/rest-api.md#stored-specifications).

### Stand-in

The fictional Acme API, web site and OAuth issuer in `examples/compose/acme`, which `just up acme` starts beside dc.
The examples of this documentation run against it. See
[How the examples were run](user/getting-started.md#how-the-examples-were-run).

## What is stored

A run writes what it collects to a topic, and records its progress in a second topic beside it.

### Entry

One record that a run collects, such as an order, stored as one message at its position in the topic. See
[Topic, position and the content stream](user/concepts.md#topic-position-and-the-content-stream).

### Content stream

The output of a run on its topic: one message per position, in the source's order, each position exactly once. See
[What the stream guarantees](user/concepts.md#what-the-stream-guarantees).

### Topic

A named stream of messages, one per position. A specification names it with `topic`. See
[Topic, position and the content stream](user/concepts.md#topic-position-and-the-content-stream).

### Position

The identifier of one message in a topic, such as an order's id. The key of an `items` step sets it. A crawl's
position is a hash of the URL. See
[Topic, position and the content stream](user/concepts.md#topic-position-and-the-content-stream).

### Content key

The name of one document in a message, such as `order` in `store order`. A message contains one or more documents
and its manifest. See [Topic, position and the content stream](user/concepts.md#topic-position-and-the-content-stream).

### Manifest

The metadata document `manifest.json` of each message. For each document it records the URL, the response's status
and headers with secret values masked, the document's type and length, and for a whole document its kind, size and
SHA-256. See [Topic, position and the content stream](user/concepts.md#topic-position-and-the-content-stream).

### Page

One response of a feed. A page is complete when every entry of it, and of every page before it, is written. See
[Pages, page marks and resume](user/concepts.md#pages-page-marks-and-resume).

### Page topic

The topic `<topic>-pages` beside each topic, where dc records a run's progress: pages, passes, a crawl's commits, a
journey's steps and a walk's state. See
[Pages, page marks and resume](user/concepts.md#pages-page-marks-and-resume).

### Page mark

The part of a page's record that identifies the feed's current page and its next page. A later run resumes from it.
See [Pages, page marks and resume](user/concepts.md#pages-page-marks-and-resume).

### Listing

An `items` step as a run reaches it. Each listing has its own records in the page topic and resumes from them. A
specification with two feeds has two listings. See [Resuming](language/api.md#resuming).

### Pass

One traversal of a listing, or of a connector, from its start to its end, possibly across several runs. A run that
follows a completed pass starts a new one. See [Later runs](user/concepts.md#later-runs).

### Carried value

A value that a feed's pass ends with, such as a delta link or the pass's start time. The next pass starts from it.
The keyword is `carry`. See
[Carried values for the next pass](user/specifications.md#carried-values-for-the-next-pass).

### Content store

The storage back end that dc writes the stream to and reads a topic back from: `rawdata`, which writes to memory,
files, PostgreSQL, Google Cloud Storage or Amazon S3, or a store of a plug-in. See
[The content store](user/operations.md#the-content-store).

### Encryption keys

The keys that the `rawdata` content store encrypts content and manifests with, read from a secret store. Once
encryption is configured, the store fails to start when a key is missing. See
[Encryption of content](user/security.md#encryption-of-content).

## Crawls

A crawl fetches a web site within a scope, in the order of its frontier.

### Crawl

A function of `crawl 1` that fetches a web site from a URL and its sitemaps, follows links to a set depth within its
scope, and stores each URL once. See [Crawling a site](user/crawling.md).

### Scope

The set of URLs that a crawl may fetch, declared as `within` lines with their exceptions. See
[The scope](user/crawling.md#the-scope).

### Canonical URL

The normalized form of a URL that a crawl requests, compares and stores, so that two spellings of one URL produce one
entry. See [The canonical form of a URL](language/crawl.md#the-canonical-form-of-a-url).

### Robots rules

The directives for crawlers in a site's `robots.txt` and in a page's `noindex`, `nofollow` and `X-Robots-Tag`. dc
obeys them, except where a crawl's `robots allow` names a host that the operator lists. See
[robots.txt, noindex and nofollow](user/crawling.md#robotstxt-noindex-and-nofollow).

### Sitemap

A list of a site's URLs that seeds a crawl, named by `robots.txt` or by the specification. See
[Sitemaps](user/crawling.md#sitemaps).

### Frontier

The queue of a crawl's URLs in discovery order, divided into batches of 16. Its order depends only on the
specification and the site. See [The frontier and positions](language/crawl.md#the-frontier-and-positions).

### Commit record

The record of one batch of a crawl's frontier in the page topic. A crawl resumes from it. See
[Batches and commit records](language/crawl.md#batches-and-commit-records).

### Fingerprint

A hash of the inputs that determine a crawl's frontier. A crawl resumes a topic only when the fingerprint is
unchanged. See [Resume](language/crawl.md#resume).

### Recrawl

A crawl that compares each page with an earlier crawl, named by the task setting `previous`, and stores an unchanged
page without its document. See [Recrawling](user/crawling.md#recrawling-storing-only-what-changed).

### Document kind

The media type of a document, such as HTML, JSON or PDF, detected from its `Content-Type` or its first bytes and
never from its URL. See [The response body](language/api.md#the-response-body).

## Journeys

A journey runs steps in order before any data is available.

### Journey

A function of `journey 1` that runs steps in order, each on the result of the previous step, by requests or in a
browser. See [Running a journey](user/journeys.md).

### Journey by requests

A journey that sends its requests in order. Each request can read values from its response for the next request. An
example is an export job that is started, polled until it is done, then downloaded. A later run resumes after the
last step it recorded. See [A journey by requests](user/journeys.md#a-journey-by-requests).

### Journey in a browser

A journey that opens pages in a real browser, types, clicks and waits, such as an interactive login. See
[A journey in a browser](user/journeys.md#a-journey-in-a-browser).

### Hand-over

The single point where a run switches from one mode to another. At the end of a journey, the api steps run on the
journey's final response, and a login from the journey passes its session to the requests that follow. See
[Collection modes](user/concepts.md#collection-modes).

### Session

The browser instance that a journey in a browser runs in, opened for the journey and closed at its end. See
[A journey in a browser](user/journeys.md#a-journey-in-a-browser).

### Egress proxy

The forward proxy that the operator puts in front of a journey's browser. It blocks private and metadata addresses
and allows only listed hosts. Without it no session opens. See
[A journey's network](user/security.md#a-journeys-network).

### Lightpanda

The headless browser in which the fetcher `browser` renders a crawl's pages. It runs in separate containers. See
[browser 1](extensions/browser.md).

## Connectors

A connector is a plug-in that knows one product.

### Connector

A plug-in that reads one product's API. It has its own keywords for what to collect, and it chooses each request
itself. dc sends each request through the login, the host limiter and the address guard. See
[What a connector is](user/connectors.md#what-a-connector-is).

### Walk

The run of a connector, in passes: the first pass reads everything the specification selects, and each later pass
writes only what changed. See [Passes, stops and later runs](user/connectors.md#passes-stops-and-later-runs).

### Part

A unit of a walk's state that the connector names, such as one library and its delta link, committed after each
batch of entries. See [Parts and the page topic](user/connectors.md#parts-and-the-page-topic).

### Checkpoint

A snapshot of every part of a walk's state. A later run starts from it. See
[Checkpoints](user/connectors.md#checkpoints).

## Drafts

A draft is an initial specification generated from an API's own description document.

### Draft

An initial specification that the image's draft command generates from an OpenAPI document or an OData `$metadata`,
with a comment at each decision that needs a person. See [What a draft is](user/drafts.md#what-a-draft-is).

### API document reader

A plug-in that parses API documents of one format for the draft command. The OpenAPI reader (`openapi`) and the OData
reader (`odata`) ship with the image. See [Drafting from an API document](user/drafts.md).

## Logins and credentials

A login supplies the credentials that a source requires. The operator decides where each credential may be sent.

### Login

The authentication that supplies credentials to the requests that name it: requests declared in the specification,
an OAuth 2.0 client, or a journey. dc sends its headers only to the source's origin and the origins it lists. See
[Logins](user/logins.md).

### Login slot

A parameter of a connector's keywords that names another login of the specification, so one connector can use more
than one login. See [The connector's logins](user/connectors.md#the-connectors-logins).

### Issuer

The OAuth 2.0 authorization server that issues an `oauth` login's token, discovered from its metadata. See
[The issuer's metadata](user/logins.md#the-issuers-metadata).

### Credential binding

The operator's allowlist of the origins a secret may be sent to, or of the issuers a login's client credential may be
sent to. dc refuses a run that uses an unbound credential before it sends any request. See
[Credential scope](user/security.md#credential-scope).

### Server's token

The bearer token that every endpoint of the server requires. See [The server's
token](user/security.md#the-servers-token).

## Limits per host

Every request passes through its host's limiter before it is sent.

### Host limiter

The per-host rate limiter of dc. It decides when each request to a host is sent: the concurrency, the interval
between requests, and when to pause or stop. All tasks on a server share it. See
[Rate limits per host](user/limits.md).

### Gate

The limiter of one host name, where every attempt of every request to the host is queued. See
[Request admission](user/limits.md#request-admission).

### Permit

One unit of a host's concurrency limit. An attempt acquires a permit at its gate, holds it while it is in flight, and
releases it when its response arrives. See
[Request admission](user/limits.md#request-admission).

### Budget

A quota: the number of units a host allows in a time window, such as `budget 10000 per 24h`. Every task on the host
spends from it. See [Budgets and costs](user/limits.md#budgets-and-costs).

### Unit

What a budget counts. A request costs one unit unless a `cost` line sets another cost. Every attempt spends units,
including a retry, a redirect hop and a login's request. See [Budgets and costs](user/limits.md#budgets-and-costs).

### Cost

The number of units an attempt spends, declared in a `cost` line. A cost can apply to some requests only, or be read
from the response. See [Budgets and costs](user/limits.md#budgets-and-costs).

### Block

The state of a host that has blocked dc: every request to it fails immediately until a cool-down ends. See
[A block](user/limits.md#a-block).

### Retry budget

The number of retries a host may receive, as a fraction of its recent responses. dc retries a request only within it.
See [The retry budget](user/limits.md#the-retry-budget).

### Host state store

The store where dc persists each host's limiter state across restarts: the learned concurrency limit, an active
block and the units spent of each budget. Servers that share the `postgres` store share each host. See
[Persisted host state](user/limits.md#persisted-host-state).

### Lease

One server's share of a host's concurrency limit when several servers share one host state store, renewed at a fixed
interval.
See [How the servers divide a host's limits](user/limits.md#how-the-servers-divide-a-hosts-limits).

### Allotment

The units of a host's budget that one server may spend until its next renewal, when several servers share a store.
See [Unit allotment per instance](user/limits.md#unit-allotment-per-instance).

### Redirect

A response with status `301`, `302`, `303`, `307` or `308`. dc follows it itself, one hop at a time, each hop through
its host's gate and the address guard. See [Redirects](language/api.md#redirects).

### Address guard

dc's protection against server-side request forgery (SSRF). It blocks loopback, private and link-local addresses for
a host the specification does not name, and a metadata address even for a host it names, unless the operator allows
the address. See [The address guard](user/security.md#the-address-guard).

### Host mapping

The configuration key `data.collector.http.host-mapping`, which routes an origin's requests to another base URL, such
as a stand-in, without a change to the specification. See [The HTTP client](user/configuration.md#the-http-client).

## Plug-ins and the server

Plug-ins extend dc, and the server runs dc's tasks.

### Plug-in

Code that extends dc through the plug-in API. There are ten kinds, such as a query language, a fetcher or a content
store. See [Adding plug-ins](user/operations.md#adding-plug-ins).

### Fetcher

The component that sends a request and returns the document: dc's built-in `http`, or a plug-in named with
`fetch with`, such as `browser`. See [Fetchers](language/api.md#fetchers).

### Engine observer

A plug-in that receives the events of a run, such as the server's metrics. See
[An engine observer](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#an-engine-observer).

### Contract

The test suite that every plug-in of a kind passes, so that plug-ins of one kind behave the same. See
[The contracts](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#the-contracts).

### SDK

The parts of dc that others build on: the plug-in API, the embedding API, the test kit and the BOM. See
[The SDK](https://github.com/descoped/data-collector-project/blob/master/docs/developer/sdk.md).

### Test kit

The library that runs a specification on dc's engine against simulated sources on loopback, for authors of
specifications and plug-ins. See [The test kit](https://github.com/descoped/data-collector-project/blob/master/docs/developer/testkit.md).

### Integrity check

A server job that scans a topic for positions stored more than once. See
[Integrity check and recovery](user/operations.md#integrity-check-and-recovery).

### Recovery

A server job that copies a topic to a new one, each position once. See
[Recover a topic](user/operations.md#recover-a-topic).

## Collectors and tests

The collectors are dc's specifications for real sources, verified by tests.

### Collector

The specifications for one real source and their tests, kept under `collectors/<name>`. A collector is not part of dc
and is never published. See [Collectors](https://github.com/descoped/data-collector-project/blob/master/collectors/README.md).

### Deprecated collector

A collector kept for reference only, because its source serves only the organisations that its owner has granted
access. Its golden runs still run against its simulator on every build. See [Active and
deprecated](https://github.com/descoped/data-collector-project/blob/master/collectors/README.md#active-and-deprecated).

### Simulator

A test double of a source, written from its provider's public documentation and served on loopback. See
[The simulators of closed sources](https://github.com/descoped/data-collector-project/blob/master/docs/developer/testkit.md#the-simulators-of-closed-sources).

### Golden run

A test that runs a specification against a simulated or recorded source and compares the published output with
golden files kept beside it. See [Golden files](https://github.com/descoped/data-collector-project/blob/master/docs/developer/testkit.md#golden-files).

### Test tier

The scope of tests that a build runs: fast, full or live. See [Test tiers](https://github.com/descoped/data-collector-project/blob/master/docs/developer/build.md#test-tiers).
