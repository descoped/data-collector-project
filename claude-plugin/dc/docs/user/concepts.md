---
title: "Key concepts"
description: >-
  How dc works: the specification, the four collection modes, the task, the topic and what the stream guarantees,
  resume and later runs, logins, limits per host, content stores and plug-ins.
order: 1
---

# Key concepts

This page explains how Data Collector (dc) works: what a specification is, the four ways dc collects, and what dc
promises about what it stores. It is for people who write specifications and run the server, and it is the page to
read before [Getting started](getting-started.md) and the guides. The rules of each word are in
[the specification language](../language/README.md), the endpoints in [the REST API](rest-api.md), and the
configuration keys in [Configuration](configuration.md).

## What dc is

dc is a server that collects data from APIs and web sites and stores it as it came. You write what to collect in a
[specification](../glossary.md#specification), a short text. dc runs it, and writes each entry it collects to a
[topic](../glossary.md#topic), once and in the source's order. A run that stops goes on where it stopped the next
time.

![A specification is checked, run as a task, and its requests wait at the host limiter](https://github.com/descoped/data-collector-project/blob/master/docs/user/images/text-to-topic.svg)

The figure shows the path of a specification:

- **Check.** dc reads the text and checks it before it sends anything. A text with a mistake is refused with
  [diagnostics](../glossary.md#diagnostic) that point at the line.
- **Task.** A [task](../glossary.md#task) runs the specification on the server. One task writes to a topic at a time.
- **Host limiter.** Every request waits at the [host limiter](../glossary.md#host-limiter) of its host, which decides
  how many requests go to the host at once and how fast.
- **Steps.** The steps of the text split each answer into entries and store them. Each entry is one message in the
  topic. Beside it, the topic `<topic>-pages` records where the run got to.

dc stores what a source gives and converts nothing. Nothing in a specification runs code but its queries and the
plug-ins the deployment installs.

## Collection modes

A run collects in one of four [collection modes](../glossary.md#collection-mode). The modes differ in what decides
the next request:

| Mode | Use it when | What decides the next request | Example |
|---|---|---|---|
| api | an API lists its data in pages | the text: each request, and the next page it reads from the answer | the Acme orders API at `api.example.com` |
| crawl | the data is a web site | the links and sitemaps of the pages already fetched, within a scope | the Acme web site at `www.example.com` |
| journey | steps must happen in order before there is data | the steps of the journey, in order | an export job of the Acme API |
| connector | the source is one product that a plug-in knows | the connector, in the product's own terms | a connector of the deployment |

![The four modes, each with its start and its next request, all ending in one topic](https://github.com/descoped/data-collector-project/blob/master/docs/user/images/collection-modes.svg)

In each mode the run starts at its own place and finds its next request in its own way. All four write to a topic in
the same form, with the same guarantees ([what the stream guarantees](#what-the-stream-guarantees)).

To choose a mode, ask these questions in order:

1. Is the source one product that a connector of the deployment knows? Use a **connector**.
2. Is the data a web site, found by its links and sitemaps? Use a **crawl**.
3. Must steps happen in order before there is data to read, such as starting an export job or logging in through a
   browser? Use a **journey**.
4. Otherwise, use **api**.

The method of a request does not decide the mode. An export job may start with a `get`, and that request is still a
step of a journey: it prepares the data that the api steps then read.

Modes combine at one place only: the end of a journey. There, api's steps take over on the page or the answer the
journey ends on. A journey in a browser can also give a login its session, which the requests after it use, a
crawl's among them. dc refuses every other mix when it checks the text.

### api

The api mode reads a source that answers requests with documents: JSON, XML, HTML or files. The text says each
request, how to page, and what to store. Most specifications are in this mode. [Writing a
specification](specifications.md) is the guide, and [`api 1`](../language/api.md) has the words.

### crawl

A [crawl](../glossary.md#crawl) reads a web site. It starts at a URL and the sitemaps, follows links to a depth, and
keeps to the [scope](../glossary.md#scope) the text declares. It obeys each site's `robots.txt` and each page's
`noindex` and `nofollow`. A crawl may render its pages in a browser, through the `browser` fetcher. [Crawling a
site](crawling.md) is the guide, and [`crawl 1`](../language/crawl.md) has the words.

### journey

A [journey](../glossary.md#journey) does steps in order, each on what the step before left. A journey by requests
sends requests, such as one that starts an export job and one that asks until the job is done. A journey in a browser
opens pages, types, clicks and waits, for example while a person approves a login. [`journey 1`](../language/journey.md)
has the words, and [Logins](journeys.md#a-journey-in-a-browser) shows a login in a browser.

### connector

A [connector](../glossary.md#connector) is a plug-in that knows one product's API, and gives the language words for
what to collect of that product. The connector decides each request. dc sends it through the login, the host limiter
and the address guard, and writes what the walk stores. [Collecting with a connector](connectors.md) is the guide,
and [Extension languages](../extensions/README.md) lists the connectors.

## A specification

A specification is a text in dc's specification language. This one asks the Acme orders API for every order, page by
page, and stores each order with its customer. It is the file `examples/compose/acme/acme-orders-customers.dc`, which
grows the specification of [Getting started](getting-started.md) by one request for each order:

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

Each line says one thing:

| Line | What it says |
|---|---|
| `specification` | The specification's name, and what it does. |
| `uses` | The features the text uses, each with its version. |
| `topic` | The topic the run writes to. |
| `source` | Where the requests go, and the headers they carry. |
| `feed orders` | A function that asks for the orders page by page. It is the first function, so a run starts here. |
| `start page` | The paging value of the first page. |
| `items ... key` | Splits each page into entries, and reads each entry's position, its `id`. |
| `store order` | Stores the entry under its position, with the content key `order`. |
| `call customer` | Runs the function `customer` for the entry, with the entry's `customer`. |
| `next page` | The paging value of the next page, read from this one. |
| `get customer` | A function that sends one request and stores the answer under the same position. |

A text holds one specification. The `uses` line comes first, then the topic and the other headers (parameters, the
source, logins), then the functions. [The core](../language/core.md) says how a text is written.

dc checks a text before it runs it, and you can ask for the check alone. A [dry run](../glossary.md#dry-run) goes one
step further: it runs one page of a function against an answer you saved, and sends and stores nothing
([Check a specification](specifications.md#check-a-specification) and
[Try one page with a dry run](specifications.md#try-one-page-with-a-dry-run)).

### The uses line and features

The language is a small core and a set of [features](../glossary.md#feature), each with a name and a version. The
core is what every text has: the `specification` block, the `uses` line, the topic, parameters and values. Every
other word belongs to a feature, and the [`uses` line](../glossary.md#uses-line) names each feature the text uses.

dc's own features are these:

| Feature | Kind | What it gives |
|---|---|---|
| [`api 1`](../language/api.md) | domain | Requests, feeds, steps and limits for an API. |
| [`crawl 1`](../language/crawl.md) | domain | Crawling a web site. Builds on `api`. |
| [`journey 1`](../language/journey.md) | domain | Steps in order, by requests or in a browser. Builds on `api`. |
| [`auth 1`](../language/auth.md) | domain | Logins. Builds on `api`, `crawl` and `journey`. |
| [`jq 1`](../language/jq.md) | query language | Queries of JSON. |
| [`xpath 1`](../language/xpath.md) | query language | Queries of XML. |
| [`regex 1`](../language/regex.md) | query language | Regular expressions on text. |

A plug-in adds a feature of its own, such as the query language `css 1` or the fetcher `browser 1`. [Extension
languages](../extensions/README.md) lists those of this repository, and `GET /language` lists those a server has
([the language](rest-api.md#the-language)).

Conformance is strict: a text uses a feature only when its `uses` line names it, in a version dc reads. A minor
version only adds words, so a text written for an earlier minor version still reads. dc refuses a text that uses a
word of a feature its `uses` line does not name, or a version dc does not read.
[The uses line and conformance](../language/core.md#the-uses-line-and-conformance) has the rules.

## Functions, steps and queries

A specification is made of [functions](../glossary.md#function). The first function is the start function, where a
run starts. A function sends a request, or many, and runs its [steps](../glossary.md#step) on each answer. The kinds
of function follow the modes:

| Function | Feature | What it does |
|---|---|---|
| request | `api` | `get`, `post`, `put` or `delete`: sends one request and runs its steps on the answer. |
| `feed` | `api` | Asks for a source page by page, from a `start` value to the last `next`. |
| `crawl` | `crawl` | Crawls a site from a URL and its sitemaps, within a scope. |
| `journey` | `journey` | Does steps in order, then runs api's steps on where it ends. |
| connector | a connector | Named by its connector. Walks one product, in the words the connector gives. |

A feed ends at the first page whose `next` gives nothing, at the first page with no entries, or at the first page
where its `stop when` holds ([paging with a feed](specifications.md#paging-with-a-feed)).

The steps say what to do with an answer:

| Step | What it does |
|---|---|
| `items` | Splits the answer into entries, and reads each entry's position with `key`. |
| `store` | Stores content under the position of the entry it is in. |
| `call` | Runs another function with values read from the document at hand. |
| `each` | Runs its steps for each element of the document, one after the other. |
| `process` | Runs a processor the deployment gives on the answer. |

The steps inside `items` run for many entries at once, and what they store is still written in the source's order.
A function that `items` calls stores under that entry's position, so one entry can be one message with several
documents: the order and its customer, in the example above.

A query reads a value or a list from a document. It is written as the name of its
[query language](../glossary.md#query-language) and the query in single quotes: `jq '.nextPage'`,
`xpath '/feed/entry'`, `regex '[0-9]+'`. Each query language is a feature, named on the `uses` line, and dc compiles
every query when it checks the text. [Steps](../language/api.md#steps) and [queries](../language/api.md#queries) in
`api 1` have the details.

## Values, settings and secrets

A [value](../glossary.md#value) is one of the forms below. Nothing in a value runs as code.

| Value | What it gives |
|---|---|
| `"text ${name}"` | A text, with the values of names filled in. |
| `20`, `true` | A whole number, or `true` or `false`. |
| `setting 'name'` | The server's configuration key `data.collector.settings.name`, as text. |
| `secret 'name'` | The secret of that name, from the server's secrets provider. |
| `provider.function(...)` | What a function of a plug-in gives. |

A `parameter` line gives a name a default value, and a task can give it another. The topic may read parameters, as
`topic "acme-orders-${region}"` does, to collect to one topic for each region.

A [setting](../glossary.md#setting) holds what differs between deployments and is not secret, such as a client id.
A [secret](../glossary.md#secret) holds a password, a key or a token. dc reads a secret only when a request needs it,
and sends it only to the origins the operator binds it to. A secret never reaches the stream, a log or a diagnostic.
[Secrets in a specification](security.md#secrets-in-a-specification) tells the operator how to bind one.

## A task

A task is one run of a specification on the server. A client starts it with `PUT /tasks` and the text as the body.
The server checks the text first, and answers `400` with diagnostics when the text has a mistake. The server runs one
task on a topic at a time, and answers `409` to a second task for a topic that a task holds.

The query parameters of `PUT /tasks` give the task's settings, such as an entry limit, and the values of the
specification's parameters ([start a task](rest-api.md#start-a-task)). A run ends completed, canceled or failed
([how a run ends](specifications.md#how-a-run-ends)). Whatever way it ends, a later task of the same text and topic
goes on where it ended.

## Topic, position and the content stream

A **topic** is a named stream of messages in the [content store](../glossary.md#content-store).

A **position** names one entry in the topic, such as an order's id. The `key` of an `items` step reads it from the
entry.

The [content stream](../glossary.md#content-stream) is what a run writes to its topic: one message for each position.
The message holds every document stored under the position, each under its [content key](../glossary.md#content-key),
and a [manifest](../glossary.md#manifest), `manifest.json`.

The manifest says, for each document, the URL that fetched it, the status and headers of the answer, and its content
type and length. A document stored as the source gave it, such as the answer of `customer`, also has its kind, size
and SHA-256, and the answer's `etag` and `last-modified` when it had them. An entry that `items` split from a page is
written anew, so it has none of those. dc masks the values of secret headers in the manifest.

After a run of the specification above, the metadata of the manifest of the order `A-1001`, from the files of the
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

Beside `metadata`, each document's part of the manifest has `http-info`: the status of the answer and the headers of
the request and the answer.

### What the stream guarantees

These hold for every run, also one that is stopped, fails or crashes, and one that resumes:

- **One message per position.** What the steps of an entry store under its position is written as one message.
- **In the source's order.** The entries of a page run at once, but are written in the order the page gives them,
  and pages in the order they come. An entry that stores nothing is no message.
- **Each position once, also after a resume.** A position a run wrote is never written again by a later run of the
  same text.
- **Nothing after a refused publish.** When the content store refuses a write, the run writes nothing more and fails.
  The topic ends before the refused position, with no gap, and the next run writes it.

A position that the source gives twice, on one page or on two, is written twice. So is a position the source gives
again in a new pass: one that starts with other values after the pass before ended, such as a job created again.

## Pages, page marks and resume

A feed keeps each [page](../glossary.md#page) it completes. A page is complete when every entry of it, and of every
page before it, is written. dc then writes a record of the page to `<topic>-pages`, with its
[page mark](../glossary.md#page-mark): where the feed is, and which page comes next. A page that is not complete has
no mark.

![Run 1 marks pages 1 to 3 and stops in page 4; run 2 reads mark 3 and asks for page 4 again](https://github.com/descoped/data-collector-project/blob/master/docs/user/images/resume.svg)

To [resume](../glossary.md#resume), a run reads the last record of `<topic>-pages` and the last message of the topic
when it starts. In the figure, the first run stopped in page 4. The second run reads mark 3, asks for page 4 again,
skips the entries of page 4 that are already in the topic, and goes on to page 5. The specification needs no word
for this.

Every `items` step that a run reaches is a [listing](../glossary.md#listing), and each listing resumes by its own
records. A crawl resumes from its commit records, a connector's walk from its last checkpoint, and a journey by
requests after the last request it recorded. Resume needs a content store that keeps the topic: the `discarding`
store keeps nothing, and the server's default keeps a topic only while the server runs
([content stores](#content-stores-and-encryption)).

[How a run resumes](specifications.md#how-a-run-resumes) shows a resume, [Resuming](../language/api.md#resuming)
has the rules for each kind of listing, and [A feed](https://github.com/descoped/data-collector-project/blob/master/docs/developer/engine.md#a-feed) in the engine has the form of the
records.

### Later runs

A run after one that ended collects what the source gained since. Each mode does this its own way:

- **A list or a feed that ended** is read again, and dc writes only the entries it did not write before
  ([Resuming](../language/api.md#resuming)). [Getting started](getting-started.md#run-it-again) shows it.
- **A carried value** lets a feed's next pass ask only for what changed, such as the orders changed since the last
  pass started ([carried values](specifications.md#carried-values-for-the-next-pass)). When the source refuses
  where the pass starts from, `restart when status` starts the feed over
  ([when the source starts over](specifications.md#when-the-source-starts-over)).
- **A [recrawl](../glossary.md#recrawl)** compares with an earlier crawl and stores only the pages that changed
  ([recrawling](crawling.md#recrawling-storing-only-what-changed)).
- **A connector's walk** writes what changed in the product since its last pass
  ([passes, stops and later runs](connectors.md#passes-stops-and-later-runs)).

## Logins and where credentials go

A [login](../glossary.md#login) gives a request the credentials a source asks for. A text declares a login once, by
a name, and a request, a feed, a crawl or a connector uses it with `auth name`. There are three kinds:

| Login | What it is |
|---|---|
| `auth name` | Requests the text writes that get a token, and the headers the token gives. |
| `auth name oauth` | An OAuth 2.0 login: dc gets the token from the [issuer](../glossary.md#issuer) itself. |
| `auth name from journey` | The cookies a journey's browser holds when its steps end. |

A login runs before the first request that names it, and again when the source answers `401` or the token is about
to expire. Its headers go only to the origin of the source and the origins the login lists with `for`. A request with
a login to any other origin fails before it is sent. dc also refuses loopback, private and metadata addresses for a
host the text does not write ([the address guard](security.md#the-address-guard)).

[Logins](logins.md) is the guide, [`auth 1`](../language/auth.md) has the words, and
[where credentials go](security.md#where-credentials-go) has the rules.

## Limits per host

Every request goes through the host limiter of its host before it is sent: the requests of every function, login,
retry and fetcher. The limiter needs no word in the text. It learns how many requests at once a host takes: it sends
more while the host answers well, and fewer when it does not. Requests to a host are spaced evenly, and never sent in
a burst.

A text says only what is true of its source: what the owner allows, and how the source says "slow down" or "blocked".
This source allows 4 requests at once, 10 a second and 10,000 a day, and answers `451` when it has blocked a client:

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

The limiter reacts to what a host answers:

- **A cap**, `at most`, is never passed, whatever the limiter learns.
- **A budget** counts the units every task spends on the host, also across restarts and across servers that share a
  [store of host state](../glossary.md#store-of-host-state).
- **A busy answer**, a `429`, a `503` or a status of `busy when`, pauses the host until its `Retry-After`. Without
  one, the request waits and tries again.
- **A [block](../glossary.md#block)** fails the request, and every request to the host fails at once until the
  block's cool-down ends.

The tasks of a server share one limiter for each host, so they slow down or stop together.
[Being gentle with hosts](limits.md) is the guide, [Limits](../language/api.md#limits) in `api 1` has the words, and
[limits per host](rest-api.md#limits-per-host) shows the state of a host.

## Drafts from an API document

An API that publishes a document of itself, an OData `$metadata` or an OpenAPI document, says much of what a
specification needs. A command of the server reads such a document with the OData reader or the OpenAPI reader, and
prints a draft: a specification with a comment at each place that needs a person's decision. You read the draft,
change it and check it. [Drafting from an API document](drafts.md) is the guide.

## Content stores and encryption

A content store is where the stream is written. The configuration key `data.collector.content.store` chooses it:

| Store | What it does |
|---|---|
| `rawdata` | Writes each position as one message to a rawdata-client topic. The server's default keeps topics in memory only. |
| `discarding` | Checks and counts everything as `rawdata` does, then drops the content. For trying a text. |

The `rawdata` store can encrypt the content and the manifest. Its keys come from the secrets provider. Once
encryption is configured, a store whose provider or keys are missing does not start.
[Encryption of content](security.md#encryption-of-content) tells how to set it up, and
[the content store](configuration.md#the-content-store) has the keys.

## Plug-ins

A [plug-in](../glossary.md#plug-in) adds to what dc can do. Each kind is found by its name, which a specification
writes or the configuration names:

| Kind | What it gives | Named by |
|---|---|---|
| Query language | A language of queries, such as `css`. | The `uses` line and each query. |
| Functions | Functions a value calls. | The `uses` line and each call. |
| Signers | Signatures of requests, `signed by`. | The `uses` line and `signed by`. |
| Fetcher | Another way to fetch, such as `browser`. | The `uses` line and `fetch with`. |
| Connector | A walk of one product, and its words. | The `uses` line and its function. |
| Processor | A step that works on an answer. | The `process` step. |
| Content store | Where the stream is written. | `data.collector.content.store` |
| Store of host state | Where the host limiter keeps what it learned. | `data.collector.limits.store` |
| Engine observer | What a run tells as it goes, such as metrics. | Found when the server starts. |
| Reader of API documents | A draft from an API document of one format. | The document, or `--reader`. |

[Adding plug-ins](operations.md#adding-plug-ins) lists what the server's image ships and tells how to add one, and
[Writing plug-ins](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md) tells how to write one.

## Where to read next

- [Getting started](getting-started.md): start the server and run a first specification.
- [Collecting from an API](specifications.md): a specification for an API, step by step.
- [Crawling a site](crawling.md): a crawl, its scope, `robots.txt`, sitemaps and the browser.
- [Collecting with a connector](connectors.md): what every connector shares.
- [Logins](logins.md): logins by requests, OAuth and journeys.
- [Drafting from an API document](drafts.md): a first specification from an OData or OpenAPI document.
- [Running dc](operations.md) and [Security](security.md): the server, its storage and what it protects.
