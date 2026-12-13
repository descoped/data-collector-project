---
title: "Glossary"
description: "The terms of this documentation, each with one meaning and a link to the page that explains it."
order: 4
---

# Glossary

The terms the documentation of Data Collector (dc) uses, each with one meaning in one or two sentences. Each term
links to the page that explains it, which is the place to read more. The terms are grouped by area, in the order a
reader meets them.

## The specification and its language

A specification is a text in dc's specification language. These are the words for its parts.

### Specification

A text that says what dc collects and how: the features it uses, its topic, its source, its logins and its functions.
dc checks it before anything is sent. See [A specification](user/concepts.md#a-specification).

### Model

The form a specification takes inside dc, which a text is read into and which can be printed back as the same text.
An application that embeds dc works with it. See [Embedding dc](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md#reading-a-text-into-the-model).

### Uses line

The first line of every specification, which names each feature the text uses with its version, such as
`uses api 1, jq 1`. dc refuses a word of a feature the line does not name. See
[The uses line and conformance](language/core.md#the-uses-line-and-conformance).

### Feature

A named and versioned part of the specification language that owns its words, such as `api 1`, `crawl 1` or `jq 1`.
A plug-in can add one. See [The specification language](language/README.md).

### Extension language

A feature that a plug-in adds to the language, such as the query language `css 1` or the fetcher `browser 1`, with a
reference of its own. See [Extension languages](extensions/README.md).

### Collection mode

How a run decides its next request: api (the text says each request), crawl (links and sitemaps), journey (steps in
order) or connector (a plug-in that knows one product). See [Collection modes](user/concepts.md#collection-modes).

### Function

A named part of a specification that a run starts at or that a step calls: a request, a feed, a crawl, a journey or
a connector's function. The first function is where a run starts. See
[Functions, steps and queries](user/concepts.md#functions-steps-and-queries).

### Feed

A function that asks a source for one page after another, from a `start` value to the last `next`. See
[Paging with a feed](user/specifications.md#paging-with-a-feed).

### Paging value

The one value that moves a feed from page to page, such as a page number or a cursor, which `start` and `next` give.
See [Paging with a feed](user/specifications.md#paging-with-a-feed).

### Step

A line of a function that runs on the answer at hand: `items`, `store`, `call`, `each` or `process`. See
[Steps](language/api.md#steps).

### Item

One part of an answer that an `items` step splits out, with the key that gives its position. Each item is one
[entry](#entry). See [Items, keys and what is stored](user/specifications.md#items-keys-and-what-is-stored).

### Source

The base URL a specification's requests go to, with the headers, signer and limits that hold for its origin. See
[The topic and the source](user/specifications.md#the-topic-and-the-source).

### Origin

The scheme, host and port of a URL, such as `https://api.example.com:443`. dc binds credentials to origins. See
[What dc protects](user/security.md#what-dc-protects).

### Value

What a field of a specification holds: a text with `${name}`, a whole number, `true` or `false`, a query, a setting,
a secret or a call of a plug-in's function. Nothing in a value runs as code. See [Values](language/core.md#values).

### Setting

A value of the server's configuration that a specification reads with `setting 'name'`, from the key
`data.collector.settings.<name>`. A setting is not for secrets. See
[Settings and secrets](user/specifications.md#settings-and-secrets).

### Secret

A value that a specification reads from the secrets provider with `secret 'name'`, when a request needs it. It goes
only to the origins the operator binds it to. See
[Secrets in a specification](user/security.md#secrets-in-a-specification).

### Secrets provider

The secret store dc reads secrets from: a local file, mounted files, Google Secret Manager or AWS Secrets Manager. See
[Secret stores](user/security.md#secret-stores).

### Query language

A language that reads values and lists from a document, written as its name and the query in single quotes:
`jq '.id'`, `xpath '//entry'`, `regex '[0-9]+'`, `css 'a::attr(href)'`. See
[Queries in jq, XPath, regex and CSS](user/specifications.md#queries-in-jq-xpath-regex-and-css).

### Signer

What signs each request to a source that asks for a signature of the request itself, named with `signed by` and
given by a plug-in. See [Signers](language/api.md#signers).

### Processor

Code of a deployment that a `process` step runs on an answer, giving names that the later steps see. See
[Steps](language/api.md#steps).

### Diagnostic

A finding of the check of a specification: an error or a warning, with a code, a message, and the line and column it
points at. See [Check a specification](user/specifications.md#check-a-specification).

## Running a specification

A specification runs as a task on the server, or in a worker of an application.

### Task

One run of a specification on the server, started with `PUT /tasks`. The server runs one task on a topic at a time.
See [A task](user/concepts.md#a-task).

### Task settings

How a task runs, given as query parameters of `PUT /tasks`: `limit`, `read-ahead`, `debug` and `previous`. Every
other query parameter gives a value to a parameter of the specification. See
[Start a task](user/rest-api.md#start-a-task).

### Entry limit

The task setting `limit`, which ends a run after about that many entries. A later run goes on from where it ended.
See [Task settings](user/rest-api.md#task-settings).

### Worker

What runs one specification: the server makes one for each task, and an application that embeds dc builds its own.
See [Building a worker](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md#building-a-worker).

### Resume

What a run does with a topic an earlier run wrote to: it goes on where that run stopped, and writes no position
twice. A specification needs no word for it. See
[Pages, page marks and resume](user/concepts.md#pages-page-marks-and-resume).

### Dry run

A try of one function against an answer you saved, with nothing sent and nothing stored. See
[Try one page with a dry run](user/specifications.md#try-one-page-with-a-dry-run).

### Stand-in

The made-up Acme API, web site and OAuth issuer in `examples/compose/acme`, which `just up acme` starts beside dc.
The examples of this documentation run against it. See
[How the examples were run](user/getting-started.md#how-the-examples-were-run).

## What is stored

A run writes what it collects to a topic, with records of its progress beside it.

### Entry

One thing a run collects, such as an order, stored as one message at its position in the topic. See
[Topic, position and the content stream](user/concepts.md#topic-position-and-the-content-stream).

### Content stream

What a run writes to its topic: one message for each position, in the source's order, each position once. See
[What the stream guarantees](user/concepts.md#what-the-stream-guarantees).

### Topic

A named stream of messages, one for each position, which a specification names with `topic`. See
[Topic, position and the content stream](user/concepts.md#topic-position-and-the-content-stream).

### Position

The name of one message of a topic, such as an order's id, which the key of an `items` step reads. A crawl's position is
a hash of the URL. See [Topic, position and the content stream](user/concepts.md#topic-position-and-the-content-stream).

### Content key

The name of one document in a message, such as `order` in `store order`. A message holds one or more documents and
its manifest. See [Topic, position and the content stream](user/concepts.md#topic-position-and-the-content-stream).

### Manifest

The document `manifest.json` of each message: for each document, its URL, the status and headers of the answer with
secret values masked, its type and length, and for a whole document its kind, size and SHA-256. See
[Topic, position and the content stream](user/concepts.md#topic-position-and-the-content-stream).

### Page

One answer of a feed. A page is complete when every entry of it, and of every page before it, is written. See
[Pages, page marks and resume](user/concepts.md#pages-page-marks-and-resume).

### Page topic

The topic `<topic>-pages` beside each topic, where dc keeps its records of a run's progress: pages, passes, a crawl's
commits, a journey's steps and a walk's state. See
[Pages, page marks and resume](user/concepts.md#pages-page-marks-and-resume).

### Page mark

The part of a page's record that says where a feed is and which page comes next, which a later run resumes from. See
[Pages, page marks and resume](user/concepts.md#pages-page-marks-and-resume).

### Listing

An `items` step as a run reaches it, with records of its own in the page topic, by which it resumes. A text with two
feeds has two listings. See [Resuming](language/api.md#resuming).

### Pass

One walk of a listing, or of a connector, from its start to its end, possibly over several runs. A later run after a
pass that ended starts a new one. See [Later runs](user/concepts.md#later-runs).

### Carried value

A value that a feed's pass ends with, such as a delta link or the time the pass started, which the next pass starts
from. It is written with `carry`. See
[Carried values for the next pass](user/specifications.md#carried-values-for-the-next-pass).

### Content store

Where dc writes the stream and reads a topic back: `rawdata`, which writes to files, PostgreSQL, Google Cloud Storage
or Amazon S3, or `discarding`, which keeps nothing. See [The content store](user/operations.md#the-content-store).

### Encryption keys

The keys the `rawdata` content store encrypts content and manifests with, read from a secret store. Once encryption
is configured, a missing key stops the store from starting. See
[Encryption of content](user/security.md#encryption-of-content).

## Crawls

A crawl reads a web site within a scope, in the order of its frontier.

### Crawl

A function of `crawl 1` that fetches a web site from a URL and its sitemaps, follows links to a depth within its scope,
and stores each URL once. See [Crawling a site](user/crawling.md).

### Scope

The URLs a crawl may fetch, written as `within` lines with their exceptions. See
[The scope](user/crawling.md#the-scope).

### Canonical URL

The one form of a URL that a crawl requests, compares and keeps, so two ways of writing a URL give one entry. See
[The canonical form of a URL](language/crawl.md#the-canonical-form-of-a-url).

### Robots rules

What a site's `robots.txt` and a page's `noindex`, `nofollow` and `X-Robots-Tag` say to a crawl. dc obeys them, except
where a crawl's `robots allow` names a host the operator lists. See
[robots.txt, noindex and nofollow](user/crawling.md#robotstxt-noindex-and-nofollow).

### Sitemap

A list of a site's URLs that a crawl starts from, named by `robots.txt` or by the text. See
[Sitemaps](user/crawling.md#sitemaps).

### Frontier

The list of a crawl's URLs in the order found, cut into batches of 16. Its order depends on the text and the site
alone. See [The frontier and positions](language/crawl.md#the-frontier-and-positions).

### Commit record

The record of a batch of a crawl's frontier in the page topic, from which a crawl resumes. See
[Batches and commit records](language/crawl.md#batches-and-commit-records).

### Fingerprint

A hash of what decides a crawl's frontier. A crawl resumes a topic only when the fingerprint is the same. See
[Resume](language/crawl.md#resume).

### Recrawl

A crawl that compares with an earlier crawl, named by the task setting `previous`, and stores an unchanged page
without its document. See [Recrawling](user/crawling.md#recrawling-storing-only-what-changed).

### Document kind

What a document is, such as HTML, JSON or PDF, read from its `Content-Type` or its first bytes and never from its URL.
See [The body of an answer](language/api.md#the-body-of-an-answer).

## Journeys

A journey does steps in order before there is data.

### Journey

A function of `journey 1` that does steps in order, each on what the step before left, by requests or in a browser.
See [Walking a journey](user/journeys.md).

### Journey by requests

A journey that sends its requests in order, each reading values for the next from its answer, such as an export job
that is started, asked for until it is done, then read. A later run goes on after the last step it recorded. See
[A journey by requests](user/journeys.md#a-journey-by-requests).

### Journey in a browser

A journey that opens pages in a real browser, types, clicks and waits, such as a person's login. See
[A journey in a browser](user/journeys.md#a-journey-in-a-browser).

### Hand-over

The one place a run passes from one mode to another: at the end of a journey, the api steps run on where it ended,
and a login from it gives its session to the requests after it. See
[Collection modes](user/concepts.md#collection-modes).

### Session

The browser a journey in a browser runs in, opened for the journey and closed at its end. See
[A journey in a browser](user/journeys.md#a-journey-in-a-browser).

### Egress proxy

The proxy the operator puts in front of a journey's browser, which refuses private and metadata addresses and allows
only listed hosts. Without it no session opens. See [A journey's network](user/security.md#a-journeys-network).

### Lightpanda

The headless browser that the fetcher `browser` renders a crawl's pages in, run in containers of its own. See
[browser 1](extensions/browser.md).

## Connectors

A connector is a plug-in that knows one product.

### Connector

A plug-in that reads one product's API, with words of its own for what to collect, and decides each request itself.
dc sends each request through the login, the host limiter and the address guard. See
[What a connector is](user/connectors.md#what-a-connector-is).

### Walk

The run of a connector, in passes: the first reads everything the text asks for, and each later one writes what
changed. See [Passes, stops and later runs](user/connectors.md#passes-stops-and-later-runs).

### Part

A piece of a walk's state that the connector names, such as one library and its delta link, committed after each
batch of entries. See [Parts and the page topic](user/connectors.md#parts-and-the-page-topic).

### Checkpoint

A record of every part of a walk's state, from which a later run starts. See
[Checkpoints](user/connectors.md#checkpoints).

## Drafts

A draft is a first specification made from an API's own document.

### Draft

A first specification that the image's draft command prints from an OpenAPI document or an OData `$metadata`, with
a comment wherever a person must decide. See [What a draft is](user/drafts.md#what-a-draft-is).

### Reader of API documents

A plug-in that reads API documents of one format for the draft command: the OpenAPI reader (`openapi`) and the OData
reader (`odata`) come with the image. See [Drafting from an API document](user/drafts.md).

## Logins and credentials

A login gives requests the credentials a source asks for. The operator decides where each credential may go.

### Login

What gives the requests that name it the credentials a source asks for: by requests the text writes, as an OAuth 2.0
client, or from a journey. Its headers go only to the source's origin and the origins it lists. See
[Logins](user/logins.md).

### Login slot

A place in a connector's words that names another login of the specification, so one connector can use more than one
login. See [The connector's logins](user/connectors.md#the-connectors-logins).

### Issuer

The OAuth 2.0 authorization server an `oauth` login gets its token from, found by its metadata. See
[The issuer's metadata](user/logins.md#the-issuers-metadata).

### Credential binding

The operator's list of the origins a secret may go to, or the issuers a login's client credential may go to. A run
that uses an unbound credential is refused before anything is sent. See
[Where credentials go](user/security.md#where-credentials-go).

### Server's token

The bearer token that every endpoint of the server requires. See [The server's
token](user/security.md#the-servers-token).

## Limits per host

Every request waits at the host limiter of its host before it is sent.

### Host limiter

The part of dc that decides when each request to a host is sent: how many at once, how far apart, and when to pause
or stop. The tasks of a server share it. See [Being gentle with hosts](user/limits.md).

### Gate

The limiter of one host name, where every attempt of every request to the host waits its turn. See
[What every request waits for](user/limits.md#what-every-request-waits-for).

### Place

What an attempt holds at its gate while it is in flight, and gives back when its answer is in. See
[What every request waits for](user/limits.md#what-every-request-waits-for).

### Budget

A number of units a host allows in a window, such as `budget 10000 per 24h`, which every task on the host spends from.
See [Budgets and costs](user/limits.md#budgets-and-costs).

### Unit

What a budget counts. A request costs one unit unless a `cost` line says otherwise, and every attempt spends: a retry,
a redirect hop and a login's request too. See [Budgets and costs](user/limits.md#budgets-and-costs).

### Cost

The units an attempt spends, written in a `cost` line, perhaps only for some requests or read from the answer. See
[Budgets and costs](user/limits.md#budgets-and-costs).

### Block

The state of a host that has blocked dc: every request to it fails at once until a cool-down ends. See
[A block](user/limits.md#a-block).

### Retry budget

How many retries a host may get, a share of its recent answers. A request is tried again only within it. See
[The retry budget](user/limits.md#the-retry-budget).

### Store of host state

Where dc keeps what the host limiter learned of each host, a block in force and what was spent of each budget, across
restarts. Servers that share the `postgres` store share each host. See
[What the limiter keeps](user/limits.md#what-the-limiter-keeps).

### Lease

A server's share of what a host takes, when several servers share one store of host state, renewed at a fixed
interval.
See [How the servers share](user/limits.md#how-the-servers-share).

### Allotment

The units of a host's budget that one server may spend until its next renewal, when several servers share a store.
See [Units an instance gets](user/limits.md#units-an-instance-gets).

### Redirect

An answer `301`, `302`, `303`, `307` or `308`, which dc follows itself, one hop at a time, each through its host's gate
and the address guard. See [Redirects](language/api.md#redirects).

### Address guard

The check that keeps dc from loopback, private and link-local addresses for a host the text does not write, and from a
metadata address even for a host it writes, unless the operator allows the address. See [The address
guard](user/security.md#the-address-guard).

### Host mapping

The configuration key `data.collector.http.host-mapping`, which sends an origin's requests to another base URL, such
as a stand-in, without a change to the text. See [The HTTP client](user/configuration.md#the-http-client).

## Plug-ins and the server

Plug-ins add to what dc can do, and the server runs dc's tasks.

### Plug-in

Code that adds to dc through the plug-in API, of one of ten kinds, such as a query language, a fetcher or a content
store. See [Adding plug-ins](user/operations.md#adding-plug-ins).

### Fetcher

What fetches a request and gives back the document: dc's own `http`, or a plug-in named with `fetch with`, such as
`browser`. See [Fetchers](language/api.md#fetchers).

### Engine observer

A plug-in that is told what a run does, such as the server's metrics. See
[An engine observer](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#an-engine-observer).

### Contract

The tests that every plug-in of a kind passes, so plug-ins of one kind behave the same. See
[The contracts](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#the-contracts).

### SDK

The parts of dc that others build on: the plug-in API, the embedding API, the test kit and the BOM. See
[The SDK](https://github.com/descoped/data-collector-project/blob/master/docs/developer/sdk.md).

### Test kit

The library that runs a specification on dc's engine against sources simulated on loopback, for authors of
specifications and plug-ins. See [The test kit](https://github.com/descoped/data-collector-project/blob/master/docs/developer/testkit.md).

### Integrity check

A job of the server that checks a topic for positions stored more than once. See
[Integrity check and recovery](user/operations.md#integrity-check-and-recovery).

### Recovery

A job of the server that copies a topic to a new one, each position once. See
[Recover a topic](user/operations.md#recover-a-topic).

## Collectors and tests

The collectors are dc's real specifications, held by tests.

### Collector

The specifications of one real source and their tests, kept under `collectors/<name>`. A collector is no part of dc
and is never published. See [Collectors](https://github.com/descoped/data-collector-project/blob/master/collectors/README.md).

### Deprecated collector

A collector kept for reference only, because its source answers only the organisations its owner has given access. Its
golden runs still run against its simulator on every build. See [Active and
deprecated](https://github.com/descoped/data-collector-project/blob/master/collectors/README.md#active-and-deprecated).

### Simulator

A source made for tests from its provider's public documentation, served on loopback. See
[The simulators of closed sources](https://github.com/descoped/data-collector-project/blob/master/docs/developer/testkit.md#the-simulators-of-closed-sources).

### Golden run

A test that runs a specification against a simulated or recorded source and compares what it publishes with files
kept beside it. See [Golden files](https://github.com/descoped/data-collector-project/blob/master/docs/developer/testkit.md#golden-files).

### Test tier

How much of dc's tests a build runs: fast, full or live. See [Test tiers](https://github.com/descoped/data-collector-project/blob/master/docs/developer/build.md#test-tiers).
