---
title: "Key concepts"
description: >-
  How dc works: the specification, the four collection modes, the task, the topic and the stream's guarantees,
  resume and later runs, logins, limits per host, content stores and plug-ins.
order: 1
---

# Key concepts

This page explains how Data Collector (dc) works: what a specification is, the four collection modes, and what dc
guarantees about the data it stores. It is for people who write specifications and run the server. Read it before
[Getting started](getting-started.md) and the guides. [The specification language](../language/README.md) defines each
keyword, [the REST API](rest-api.md) describes the endpoints, and [Configuration](configuration.md) lists the
configuration keys.

## What dc is

dc is a server that collects data from APIs and web sites and stores it unchanged. You declare what to collect in a
[specification](../glossary.md#specification), a short source text. dc runs it, and writes each entry it collects to a
[topic](../glossary.md#topic), a named stream of messages, once and in the source's order. When a run stops, the next
run resumes where it stopped.

![A specification is checked, run as a task, and its requests wait at the host limiter](https://github.com/descoped/data-collector-project/blob/master/docs/user/images/text-to-topic.svg)

The figure shows the path of a specification:

- **Validation.** dc parses the specification and validates it before it sends anything. It refuses a specification
  with an error, and returns [diagnostics](../glossary.md#diagnostic), each with the line of the error.
- **Task.** A [task](../glossary.md#task), one run on the server, executes the specification. One task writes to a
  topic at a time.
- **Host limiter.** Every request is queued at its host's [host limiter](../glossary.md#host-limiter), which sets the
  host's concurrency limit and request rate.
- **Steps.** The specification's steps split each response into entries and store them. Each entry is one message in
  the topic. The page topic `<topic>-pages` records the run's progress.

dc stores what a source returns and converts nothing. A specification runs no code except its queries and the plug-ins
the deployment installs.

## Collection modes

A run collects in one of four [collection modes](../glossary.md#collection-mode). The modes differ in what determines
the next request:

| Mode | Use it when | What determines the next request | Example |
|---|---|---|---|
| api | an API returns its data in pages | the specification: each request, and the next page it reads from the response | the Acme orders API at `api.example.com` |
| crawl | the data is a web site | the links and sitemaps of the pages already fetched, within a scope | the Acme web site at `www.example.com` |
| journey | steps must run in order before there is data | the steps of the journey, in order | an export job of the Acme API |
| connector | the source is one product that a plug-in supports | the connector, in the product's own terms | a connector of the deployment |

![The four modes, each with its start and its next request, all ending in one topic](https://github.com/descoped/data-collector-project/blob/master/docs/user/images/collection-modes.svg)

Each mode has its own starting point and its own way to determine the next request. All four write to a topic in the
same format, with the same guarantees ([what the stream guarantees](#what-the-stream-guarantees)).

To choose a mode, ask these questions in order:

1. Does a connector of the deployment support the source's product? Use a **connector**.
2. Is the data a web site, found by its links and sitemaps? Use a **crawl**.
3. Must steps run in order before there is data to read, such as starting an export job or logging in through a
   browser? Use a **journey**.
4. Otherwise, use **api**.

A request's method does not determine the mode. An export job may start with a `get`, and that request is still a
step of a journey: it prepares the data that the api steps then read.

Modes combine only at the end of a journey. There, api's steps run on the journey's final page or response. A journey
in a browser can also provide the session of a login, which the later requests use, including a crawl's requests. dc
refuses every other combination when it validates the specification.

### api

The api mode reads a source that returns documents in response to requests: JSON, XML, HTML or files. The
specification declares each request, the pagination and what to store. Most specifications use this mode.
[Writing a specification](specifications.md) is the guide, and [`api 1`](../language/api.md) defines the keywords.

### crawl

A [crawl](../glossary.md#crawl) reads a web site. It starts at a URL and the sitemaps, follows links to a depth, and
stays within the [scope](../glossary.md#scope), the set of URLs the specification allows. It obeys each site's
`robots.txt` and each page's `noindex` and `nofollow`. A crawl may render its pages in a browser, through the
`browser` [fetcher](../glossary.md#fetcher), a plug-in that retrieves documents. [Crawling a site](crawling.md) is the
guide, and [`crawl 1`](../language/crawl.md) defines the keywords.

### journey

A [journey](../glossary.md#journey) runs steps in order, and each step builds on the result of the one before. A
journey by requests sends requests, such as one that starts an export job and one that polls until the job is done. A
journey in a browser opens pages, types, clicks and waits, for example while a person approves a login.
[`journey 1`](../language/journey.md) defines the keywords, and [Logins](journeys.md#a-journey-in-a-browser) shows a
login in a browser.

### connector

A [connector](../glossary.md#connector) is a plug-in that supports one product's API, and adds keywords to the language
for what to collect from that product. The connector determines each request. dc sends it through the login, the host
limiter and the address guard, which blocks server-side request forgery, and writes what the
[walk](../glossary.md#walk), the connector's run through the product, stores.
[Collecting with a connector](connectors.md) is the guide, and [Extension languages](../extensions/README.md) lists
the connectors.

## A specification

A specification is a source text in dc's specification language. This one requests every order of the Acme orders API,
page by page, and stores each order with its customer. It is the file
`examples/compose/acme/acme-orders-customers.dc`, which extends the specification of
[Getting started](getting-started.md) with one request for each order:

```dc
specification AcmeOrders "Every order of the Acme API, with its customer" {
  uses api 1, jq 1
  topic "acme-orders"

  source "https://api.example.com" {
    header accept = "application/json"
  }

  feed orders "/orders?page=${page}" {
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
      call customer(id = jq '.customer')
    }
    next page = jq '.nextPage'
  }

  get customer(id) "/customers/${id}" {
    store customer
  }
}
```

The lines mean the following:

| Line | Meaning |
|---|---|
| `specification` | The specification's name and description. |
| `uses` | The language features the specification uses, each with its version. |
| `topic` | The topic the run writes to. |
| `source` | The base URL of the requests, and the headers they carry. |
| `feed orders` | A function that fetches the orders page by page. It is the first function, so a run starts here. |
| `start page` | The paging value of the first page. |
| `items ... key` | Splits each page into entries, and reads each entry's position, its `id`. |
| `store order` | Stores the entry under its position, with the content key `order`. |
| `call customer` | Runs the function `customer` for the entry, with the entry's `customer`. |
| `next page` | The paging value of the next page, read from this one. |
| `get customer` | A function that sends one request and stores the response under the same position. |

A source text contains one specification. The `uses` line comes first, then the topic and the other headers
(parameters, the source, logins), then the functions. [The core](../language/core.md) describes the syntax.

dc validates a specification before it runs it, and you can run the validation on its own. A
[dry run](../glossary.md#dry-run) goes further: it runs one page of a function against a response you saved, and sends
and stores nothing ([Check a specification](specifications.md#check-a-specification) and
[Try one page with a dry run](specifications.md#try-one-page-with-a-dry-run)).

### The uses line and features

The language is a small core and a set of [features](../glossary.md#feature), each with a name and a version. The
core is what every specification has: the `specification` block, the `uses` line, the topic, parameters and values.
Every other keyword belongs to a feature, and the [`uses` line](../glossary.md#uses-line) names each feature the
specification uses.

dc's built-in features are these:

| Feature | Kind | What it provides |
|---|---|---|
| [`api 1`](../language/api.md) | domain | Requests, feeds, steps and limits for an API. |
| [`crawl 1`](../language/crawl.md) | domain | Crawling a web site. Builds on `api`. |
| [`journey 1`](../language/journey.md) | domain | Steps in order, by requests or in a browser. Builds on `api`. |
| [`auth 1`](../language/auth.md) | domain | Logins. Builds on `api`, `crawl` and `journey`. |
| [`jq 1`](../language/jq.md) | query language | Queries of JSON. |
| [`xpath 1`](../language/xpath.md) | query language | Queries of XML. |
| [`regex 1`](../language/regex.md) | query language | Regular expressions on text. |

A plug-in adds its own feature, such as the query language `css 1` or the fetcher `browser 1`.
[Extension languages](../extensions/README.md) lists the ones in this repository, and `GET /language` lists the ones a
server has ([the language](rest-api.md#the-language)).

Conformance is strict: a specification uses a feature only when its `uses` line names it, in a version dc supports. A
minor version only adds keywords, so dc still parses a specification written for an earlier minor version. dc refuses a
specification that uses a keyword of a feature its `uses` line does not name, or a version dc does not support.
[The uses line and conformance](../language/core.md#the-uses-line-and-conformance) has the rules.

## Functions, steps and queries

A specification consists of [functions](../glossary.md#function). The first function is the start function, where a
run starts. A function sends one request or many, and runs its [steps](../glossary.md#step) on each response. The kinds
of function follow the modes:

| Function | Feature | What it does |
|---|---|---|
| request | `api` | `get`, `post`, `put` or `delete`: sends one request and runs its steps on the response. |
| `feed` | `api` | Fetches a source page by page, from a `start` value to the last `next`. |
| `crawl` | `crawl` | Crawls a site from a URL and its sitemaps, within a scope. |
| `journey` | `journey` | Runs steps in order, then runs api's steps on the final page or response. |
| connector | a connector | Named by its connector. Walks one product, with the keywords the connector defines. |

A feed, a function that paginates a source, ends at the first page whose `next` returns nothing, at the first page with
no entries, or at the first page where its `stop when` condition is true
([paging with a feed](specifications.md#paging-with-a-feed)).

The steps specify how to process a response:

| Step | What it does |
|---|---|
| `items` | Splits the response into entries, and reads each entry's position with `key`. |
| `store` | Stores content under the position of the enclosing entry. |
| `call` | Runs another function with values read from the current document. |
| `each` | Runs its steps for each element of the document, sequentially. |
| `process` | Runs a processor, supplied by the deployment, on the response. |

The steps inside `items` run for many entries concurrently, and dc still writes the results in the source's order.
A function that `items` calls stores under that entry's position, so one entry can be one message with several
documents: in the example above, the order and its customer.

A query reads a value or a list from a document. You write it as the name of its
[query language](../glossary.md#query-language) and the query in single quotes: `jq '.nextPage'`,
`xpath '/feed/entry'`, `regex '[0-9]+'`. Each query language is a feature, named on the `uses` line, and dc compiles
every query when it validates the specification. [Steps](../language/api.md#steps) and
[queries](../language/api.md#queries) in `api 1` have the details.

## Values, settings and secrets

A [value](../glossary.md#value) has one of the forms below. Nothing in a value runs as code.

| Value | What it evaluates to |
|---|---|
| `"text ${name}"` | A string, with the named values substituted. |
| `20`, `true` | A whole number, or `true` or `false`. |
| `setting 'name'` | The server's configuration key `data.collector.settings.name`, as text. |
| `secret 'name'` | The secret of that name, from the server's secrets provider. |
| `provider.function(...)` | The return value of a plug-in's function. |

A `parameter` line declares a name with a default value, and a task can override it. The topic may read parameters, as
`topic "acme-orders-${region}"` does, to collect to one topic for each region.

A [setting](../glossary.md#setting) contains configuration that differs between deployments and is not secret, such as
a client id. A [secret](../glossary.md#secret) contains a password, a key or a token. dc reads a secret only when a
request needs it, and sends it only to the origins the operator binds it to. An
[origin](../glossary.md#origin) is the scheme, host and port of a URL.

A secret never reaches the stream, a log or a diagnostic.
[Secrets in a specification](security.md#secrets-in-a-specification) describes how the operator binds one.

## A task

A task is one run of a specification on the server. A client starts it with `PUT /tasks` and the specification as the
request body. The server validates the specification first, and returns `400` with diagnostics when it has an error.
The server runs one task per topic at a time, and returns `409` for a second task on a topic in use.

The query parameters of `PUT /tasks` set the task's settings, such as an entry limit, and the values of the
specification's parameters ([start a task](rest-api.md#start-a-task)). A run ends completed, canceled or failed
([how a run ends](specifications.md#how-a-run-ends)). However it ends, a later task with the same specification and
topic resumes where it ended.

## Topic, position and the content stream

A **topic** is a named stream of messages in the [content store](../glossary.md#content-store), the storage that dc
writes to.

A **position** identifies one entry in the topic, such as an order's id. The `key` of an `items` step reads it from the
entry.

The [content stream](../glossary.md#content-stream) is what a run writes to its topic: one message for each position.
The message contains every document stored under the position, each under its
[content key](../glossary.md#content-key), and a [manifest](../glossary.md#manifest), `manifest.json`, which holds the
metadata of those documents.

For each document, the manifest records the URL it was fetched from, the response's status and headers, and its
content type and length. A document stored as the source returned it, such as the response of `customer`, also has its
document kind, size and SHA-256, and the response's `etag` and `last-modified` when present. An entry that `items`
split from a page is re-serialized, so it has none of those. dc masks the values of secret headers in the manifest.

This is the manifest metadata of the order `A-1001` after a run of the specification above, from the files of the
Acme setup ([how the examples were run](getting-started.md#how-the-examples-were-run)):
```console
$ jq 'map(.metadata)' \
    data-collector-server/local/rawdata/dump/acme-orders/A-1001/manifest.json
[
  {
    "resource-type": "entry",
    "correlation-id": "",
    "url": "https://api.example.com/orders?page=1",
    "topic": "acme-orders",
    "position": "A-1001",
    "content-key": "order",
    "content-type": "application/json",
    "content-length": 129,
    "request-duration-nano-time": 42963958
  },
  {
    "resource-type": "document",
    "correlation-id": "",
    "url": "https://api.example.com/customers/C-101",
    "topic": "acme-orders",
    "position": "A-1001",
    "content-key": "customer",
    "content-type": "application/json",
    "content-length": 87,
    "request-duration-nano-time": 4109459,
    "kind": "json",
    "size": 87,
    "sha-256": "86e4c061d599fb91740c534377b439038a7f4bbadc26f9683b1fdbce84273017",
    "last-modified": "Sun, 13 Dec 2026 12:14:03 GMT",
    "etag": "\"6b1e8c0b-57\""
  }
]
```

Besides `metadata`, each document's part of the manifest has `http-info`: the response status, and the request and
response headers.

### What the stream guarantees

These guarantees hold for every run, including one that is stopped, fails or crashes, and one that resumes:

- **One message per position.** dc writes everything the steps of an entry store under its position as one message.
- **In the source's order.** The entries of a page run concurrently, but dc writes them in the page's order, and
  writes pages in the order they arrive. An entry that stores nothing produces no message.
- **Each position once, also after a resume.** A later run of the same specification never writes a position again
  that an earlier run wrote.
- **Nothing after a refused publish.** When the content store refuses a write, the run writes nothing more and fails.
  The topic ends before the refused position, with no gap, and the next run writes it.

dc writes a position twice when the source returns it twice, on one page or on two. It also writes it again when the
source returns it in a new [pass](../glossary.md#pass), one run through a listing from start to end, that starts with
other values after the previous pass ended, such as a job created again.

## Pages, page marks and resume

A feed records each [page](../glossary.md#page) it completes. A page is complete when every entry of it, and of every
page before it, is written. dc then writes a record of the page to `<topic>-pages`, the page topic, with its
[page mark](../glossary.md#page-mark): the feed's progress and the next page. An incomplete page has no mark.

![Run 1 marks pages 1 to 3 and stops in page 4; run 2 reads mark 3 and requests page 4 again](https://github.com/descoped/data-collector-project/blob/master/docs/user/images/resume.svg)

To [resume](../glossary.md#resume), a run reads the last record of `<topic>-pages` and the last message of the topic
when it starts. In the figure, the first run stopped in page 4. The second run reads mark 3, requests page 4 again,
skips the entries of page 4 that are already in the topic, and continues with page 5. The specification needs no
keyword for this.

Every `items` step that a run reaches is a [listing](../glossary.md#listing), and each listing resumes from its own
records. A crawl resumes from its commit records, a connector's walk from its last checkpoint, and a journey by
requests after the last request it recorded. Resume needs a content store that retains the topic: the
server's default retains a topic only while the server runs, and the provider `discard` retains nothing
([content stores](#content-stores-and-encryption)).

[How a run resumes](specifications.md#how-a-run-resumes) shows a resume, [Resuming](../language/api.md#resuming)
has the rules for each kind of listing, and [A feed](https://github.com/descoped/data-collector-project/blob/master/docs/developer/engine.md#a-feed) in the engine describes the record
format.

### Later runs

A run after a completed one collects the data the source has gained since. Each mode does this differently:

- **A list or a feed that ended** is read again, and dc writes only the entries it did not write before
  ([Resuming](../language/api.md#resuming)). [Getting started](getting-started.md#run-it-again) shows it.
- **A carried value**, a value saved for the next pass, lets a feed's next pass request only what changed, such as the
  orders changed since the last pass started
  ([carried values](specifications.md#carried-values-for-the-next-pass)). When the source rejects the point the pass
  starts from, `restart when status` restarts the feed
  ([restarting a pass](specifications.md#restarting-a-pass)).
- **A [recrawl](../glossary.md#recrawl)** compares with an earlier crawl and stores only the pages that changed
  ([recrawling](crawling.md#recrawling-storing-only-what-changed)).
- **A connector's walk** writes what changed in the product since its last pass
  ([passes, stops and later runs](connectors.md#passes-stops-and-later-runs)).

## Logins and where credentials go

A [login](../glossary.md#login) supplies the credentials a source requires. A specification declares a login once,
under a name, and a request, a feed, a crawl or a connector uses it with `auth name`. There are three kinds:

| Login | What it is |
|---|---|
| `auth name` | Requests the specification declares that obtain a token, and the headers built from the token. |
| `auth name oauth` | An OAuth 2.0 login: dc obtains the token from the [issuer](../glossary.md#issuer), the authorization server, itself. |
| `auth name from journey` | The cookies in a journey's browser when its steps end. |

A login runs before the first request that names it, and again when the source returns `401` or the token is about
to expire. dc sends its headers only to the source's origin and the origins the login lists with `for`. A request with
a login to any other origin fails before it is sent. To prevent server-side request forgery, dc also refuses loopback,
private and metadata addresses for a host the specification does not name
([the address guard](security.md#the-address-guard)).

[Logins](logins.md) is the guide, [`auth 1`](../language/auth.md) defines the keywords, and
[credential scope](security.md#credential-scope) has the rules.
## Limits per host

Every request goes through the host limiter of its host before it is sent: the requests of every function, login,
Every request passes through its host's host limiter before it is sent: the requests of every function, login, retry
and fetcher. The limiter needs no keyword in the specification. It adapts the host's concurrency limit: it raises the
limit while the host responds normally, and lowers it when the host does not. It paces requests to a host evenly, and
never sends them in a burst.

A specification declares only what is true of its source: what the owner allows, and how the source signals "slow
down" or "blocked". This source allows 4 concurrent requests, 10 a second and 10,000 a day, and returns `451` when it
has blocked a client:

<!-- fragment -->
```dc
source "https://api.example.com" {
  limits {
    at most 4 at once
    at most 10 per second
    blocked when status 451
    budget 10000 per 24h fixed
  }
}
```

The limiter reacts to the host's responses:

- **A cap**, `at most`, is never exceeded, whatever the limiter's adaptive limit.
- **A budget**, a quota of units per time window, counts the units every task spends on the host, also across restarts
  and across servers that share a [host state store](../glossary.md#host-state-store).
- **A busy response**, a `429`, a `503` or a status of `busy when`, pauses the host until its `Retry-After`. Without
  one, the request waits and retries.
- **A [block](../glossary.md#block)** fails the request, and every request to the host fails immediately until the
  block's cool-down ends.

A server's tasks share one limiter per host, so they slow down or stop together.
[Rate limits per host](limits.md) is the guide, [Limits](../language/api.md#limits) in `api 1` defines the keywords, and
[limits per host](rest-api.md#limits-per-host) shows a host's state.

## Drafts from an API document

An API that publishes an API document, such as an OData `$metadata` or an OpenAPI document, describes much of what a
specification needs. A server command parses such a document with the OData or OpenAPI API document reader, and prints
a [draft](../glossary.md#draft): a specification with a comment at each place that needs a person's decision. You
review the draft, edit it and validate it. [Drafting from an API document](drafts.md) is the guide.

## Content stores and encryption

A content store is where dc writes the stream. The configuration key `data.collector.content.store` selects it:

The image has one, `rawdata`, which writes each position as one message to a rawdata-client topic. The key
`rawdata.client.provider` selects where the client keeps the topics: in memory (the default), in files, in PostgreSQL,
in Google Cloud Storage or in Amazon S3. The provider `discard` validates and counts everything as the others do, then
drops the content, for testing a specification. A plug-in can add another content store.

The `rawdata` store can encrypt the content and the manifest. Its keys come from the secrets provider. When encryption
is configured, the store does not start if its provider or keys are missing.
[Encryption of content](security.md#encryption-of-content) describes the setup, and
[the content store](configuration.md#the-content-store) lists the keys.

## Plug-ins

A [plug-in](../glossary.md#plug-in) extends dc. dc finds each kind by its name, which the specification or the
configuration declares:

| Kind | What it provides | Named by |
|---|---|---|
| Query language | A query language, such as `css`. | The `uses` line and each query. |
| Functions | Functions that a value calls. | The `uses` line and each call. |
| Signers | Request signatures, `signed by`. | The `uses` line and `signed by`. |
| Fetcher | Another way to fetch, such as `browser`. | The `uses` line and `fetch with`. |
| Connector | A walk of one product, and its keywords. | The `uses` line and its function. |
| Processor | A step that processes a response. | The `process` step. |
| Content store | Where dc writes the stream. | `data.collector.content.store` |
| Host state store | Where the host limiter persists its state. | `data.collector.limits.store` |
| Engine observer | Reports a run's events as it progresses, such as metrics. | Found when the server starts. |
| API document reader | A draft from an API document of one format. | The document, or `--reader`. |

[Adding plug-ins](operations.md#adding-plug-ins) lists what the server's image ships and describes how to add one, and
[Writing plug-ins](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md) describes how to write one.

## Where to read next

- [Getting started](getting-started.md): start the server and run a first specification.
- [Collecting from an API](specifications.md): a specification for an API, step by step.
- [Crawling a site](crawling.md): a crawl, its scope, `robots.txt`, sitemaps and the browser.
- [Collecting with a connector](connectors.md): what all connectors share.
- [Logins](logins.md): logins by requests, OAuth and journeys.
- [Drafting from an API document](drafts.md): a first specification from an OData or OpenAPI document.
- [Running dc](operations.md) and [Security](security.md): the server, its storage and what it protects.
