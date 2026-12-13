---
title: "Glossary"
description: "The terms of this documentation, each with one meaning."
order: 4
---

# Glossary

The terms the documentation of Data Collector (dc) uses, each with one meaning. It is for both readers: those who run
the server and write specifications, and those who build plug-ins, embed dc or change it. Where the code or the
language has its own name for the same thing, the name is given after the definition.

## The specification and its language

### Specification

A text that says what dc collects and how: the features it uses, the topic it writes to, the parameters a task may
give, the source its requests go to, its logins and its functions. dc reads the text into a model and checks it before
anything runs; a text that does not pass is refused with its [diagnostics](#diagnostic). The first function of the text
is the one a run starts at. A file holds one specification, and the examples of the repository end in `.dc`. See
[Concepts](user/concepts.md) and [Writing a specification](user/specifications.md). Code: `Specification`
(the model); the language word is `specification`.

### Model

The form of a specification inside dc: records that hold its functions, steps, values, logins and limits as an author
wrote them. A text is read into the model, and the model can be printed back as a text that reads to the same model.
dc compiles the model into what a run needs, with its checks. Code: `io.descoped.dc.api.model`; `SpecificationReader`
reads a text into it, `SpecificationPrinter` prints it.

### Uses line

The first line of every specification. It names each feature the text uses, with its version: `uses api 1, jq 1`.
dc refuses a text that uses a word of a feature its uses line does not name, and a version of a feature it does not
have. See [The specification language](language/README.md) and [core](language/core.md). The language word is
`uses`; the codes of conformance start with `spec.`.

### Feature

A named and versioned part of the specification language, which owns its words. Every text is the core (`core 1`,
never named on the uses line). The domains are `api 1` (collecting from an API), `crawl 1` (crawling a web site),
`journey 1` (steps in a browser, or requests in order) and `auth 1` (logins). Each query language is a feature
(`jq 1`, `xpath 1`, `regex 1`, `css 1`), and so is each provider of functions or of signers, each fetcher and each
[connector](#connector) that a plug-in adds; the server image ships `css 1`, `browser 1` and `sharepoint 1`. A feature
may build on another and let its blocks take that one's words, which stay their owner's. A version is a major and a
minor: a minor only adds, a major may change or remove. The server gives each feature it has as a JSON document for
tools (`GET /language`). See [The specification language](language/README.md). Code: `Feature`, `FeatureVersion`.

### Collection mode

How a run decides its next request. There are four. **api** reads: the text writes each request, how it pages and what
it calls. **crawl** discovers: dc decides the next request from its [frontier](#frontier), within the scope the text
writes, by `robots.txt`, sitemaps and links. **journey** prepares: steps in the order written, one at a time, each on
what the step before left, ending in a [hand-over](#hand-over) to api or a login. **connector** walks: a
[connector](#connector) decides each request from what it knows of one product's API and what changed since its last
pass. The first three are the features of the same name; a connector is a feature a plug-in gives. The verb of a
request does not decide the mode. A login (`auth`) is not a mode: it says how a request is allowed, not how it is
chosen, and works the same in every mode that uses it, as fetchers, limits, queries, values, signers, processors and
content stores do. See [Concepts](user/concepts.md#collection-modes). Code: `Function`, with `Request` and `Feed`
(api), `Crawl`, `Journey` and `Connector`.

### Function

A named part of a specification that a run starts at or that a step calls. There are five kinds: a request
(`get`, `post`, `put`, `delete`), which makes one request and runs its steps on the answer; a feed, which asks page by
page; a crawl; a journey; and a connector's function, which walks one product. A function sees its own parameters and
those of the specification, and nothing of the function that called it. It gives nothing back. See
[api](language/api.md). Code: `Function`, with `Request`, `Feed`, `Crawl`, `Journey` and `Connector`.

### Feed

A function that asks a source for one page after another. `start` gives the first paging value (or asks for it with a
request), the steps run on each page, and `next` reads the paging value of the next page. A feed ends when `next`
gives `null`, when a page has no items, or when its `stop when` holds. dc keeps each complete page of a feed and
resumes the feed from it. See [Writing a specification](user/specifications.md). The language word is `feed`.

### Paging value

The one value that moves a feed from page to page, such as a page number or a continuation token. Its name is the
one `start` and `next` give, and the feed's URL must read it. It keeps its type: a number stays a number.

### Step

A line of a function that runs on the document at hand: the answer of a request, a page of a feed, or one item. The
steps are `items`, `store`, `call`, `each` and `process`. See [api](language/api.md). Code: `Step`, with `Items`,
`StoreStep`, `Call`, `Each` and `ProcessStep`.

### Item

One part of a document that an `items` step splits out with a query, with a key that another query reads from it.
Each item is one entry of the stream, at the position its key gives, and runs its steps at the same time as other
items: at most `data.collector.worker.threads` at once in a run (the processors plus two by default). An item that
stores nothing is no message. Code: `Items`.

### Source

Where the requests of a specification go: `source "url" { ... }`. A request URL that starts with `/` is the source's
URL followed by it. The source's headers and its signer go only to the [origin](#origin) of its URL, and its `limits`
blocks say what the hosts of a run allow. Code: `Source`; the language word is `source`.

### Origin

The scheme, host and port of a URL, as the web compares them. A URL without a port has its scheme's (`80` for
`http`, `443` for `https`). Credentials are bound to origins: a header, a login's session, a signer and a secret go only
to the origins they are for. Code: `Origin`.

### Value

What a field of a specification holds: a text with placeholders (`"/enheter?page=${page}"`, and
`${provider.function(...)}`), a whole number, `true` or `false`, a query, a [setting](#setting), a
[secret](#secret), or a call of a function of a provider. A specification has no expression language: nothing in it
runs code but the query languages and the plug-ins a deployment installs. A value that reads a setting or a secret,
or makes a call, is secret, and is masked wherever dc shows it. See [core](language/core.md). Code: `Value`, with
`Template`, `Literal`, `Setting`, `Secret` and `FunctionCall`.

### Setting

A value of the server's configuration that a specification reads: `setting 'name'` is the value of the configuration
key `data.collector.settings.<name>`, as text, or nothing when the key is not set. No other key can be read. A setting
is not for secrets; those are [secrets](#secret). See [Configuration](user/configuration.md). The language word is
`setting`.

### Secret

A value that a specification reads from the secrets provider: `secret 'name'` reads the secret of that name into
guarded memory, outside the Java heap, when a request is made, and dc masks it wherever it goes. A secret goes only to
the origins the operator binds it to with `data.collector.credentials.<name>.origins`; a run that uses a secret bound
to no origin is refused at its start. See [Security](user/security.md). The language word is `secret`.

### Secrets provider

The store of secrets dc reads with the secrets client: `safe-configuration`, `mounted`, `google-secret-manager` or
`aws-secrets-manager`. The secrets of a run come from the provider `data.collector.secrets.provider` names; the
content keys and the server's token each have keys of their own that name a provider. See
[Security](user/security.md).

### Query language

A language a specification queries a document with, written as its name and a raw literal: `jq '.id'`,
`xpath '//entry'`, `regex '[0-9]+'`, `css 'a::attr(href)'`. dc has `jq`, `xpath` and `regex`, the server image adds
`css`, and a deployment may add more as plug-ins. Each is a feature that the uses line names. A query of a binary
document is refused, and a query's failure never shows the document. See the documents of each language under
[The specification language](language/README.md). Code: `QueryLanguage`.

### Signer

What signs each request to a service whose security scheme asks for a signature of the request itself, such as an
HMAC of the method, path and body. A deployment adds signers as a plug-in, and a text names one with
`signed by provider.signer(...)`, in its source or on one request. A signer's argument of type `key` names a private
key in the secrets provider, which the signer can sign with but never read. See [api](language/api.md). Code:
`SignerProvider`, `RequestSigner`, `SigningKey`.

### Processor

Code of a deployment's own that a `process "name" yields names` step runs. It is given the answer of the step's
function and the names the step sees, and gives back names that the later steps see. A processor is found by its name
among the providers installed; no class is loaded by a name in a specification. Code: `Processor`,
`ProcessorProvider`.

### Diagnostic

A finding of the check of a specification: an error, which stops it from running, or a warning. It has a code, a
message and its place in the text. The code says which check found it, by its first part: `specification.` (an empty
text), `syntax.` (the parser), `spec.` (the uses line), `model.` (what the model cannot hold), `check.`, `auth.` and
`limits.` (whether the parts fit together), `lower.` (dc's own limits), `variable.`, `signer.`, `fetch.`, `query.`,
`crawl.`, `journey.` and `connector.`, and a connector's own codes, which start with its name (`sharepoint.`). A
diagnostic never shows a value a run gives, a setting or a secret. `POST /specifications/validate` and `PUT /tasks`
answer with them. See [REST API](user/rest-api.md). Code: `Diagnostic`, with `StepAddress`; `TextPlaces` gives its
place in the file.

## Running a specification

### Worker

What runs one specification: it is built from the model, checks it, opens its topic and runs the start function
until the run ends. A run ends in one of three ways: it completes, it fails, or it is cancelled. A server starts one
worker for each task; an application that embeds dc builds its own. See [Embedding dc](developer/embedding.md). Code:
`Worker`, `WorkerBuilder`, `WorkerStatus`.

### Task

A specification that the server runs: `PUT /tasks` with the text in the body starts it, `GET /tasks` lists the tasks
that run, and `DELETE /tasks/<id>` cancels one. A task holds its topic and the topic's page topic while it runs, so a
second task on the same topic is refused with `409`. The query parameters of `PUT /tasks` are its
[task settings](#task-settings) and the values of the specification's parameters. See [REST API](user/rest-api.md).

### Task settings

How a task runs, as opposed to what it collects, given as query parameters of `PUT /tasks`: `limit`, the
[entry limit](#entry-limit); `read-ahead`, how many positions a feed may read ahead of what is published (0 by
default); `debug`, whether the run logs each answer it fetches; and `previous`, the topic of an earlier crawl that a
[recrawl](#recrawl) compares with. Every other query parameter gives a value to a parameter of the specification, and
a specification cannot have a parameter with one of these four names. The defaults are `data.collector.task.limit`,
`data.collector.task.read-ahead` and `data.collector.task.debug`. Code: `TaskSettings`.

### Entry limit

The task setting `limit`, which ends the stream early. The count adds one for each `items` step that runs and one for
each item started, and no item starts once the count has reached the limit. The page that the limit cuts is not kept,
so a later run writes the rest of it. A [walk](#walk) ends at the limit without ending its pass, which the next run
goes on with.

### Resume

What a run does with a topic that an earlier run wrote to. Before it sends anything, it reads the last record of the
page topic, whose mark holds the state of every key, and the last message of the topic. Each feed starts from the next
page of its last page mark, or asks its last page again when the feed ended there; each [listing](#listing) resumes
by its own records, so no position the earlier run committed is written again (see
[Concepts](user/concepts.md#what-the-stream-guarantees)). A crawl resumes from its commit records, and only when its
fingerprint is the same. A journey by requests goes on after the last request it recorded, and a [walk](#walk) from
its last [checkpoint](#checkpoint) and the commits after it. A specification says nothing about where it resumes. See
[Concepts](user/concepts.md). Code: `TopicState`, `CrawlReplay`.

### Dry run

A try of one function against a saved answer, with nothing sent and nothing stored: `POST /specifications/dry-run`.
A request function runs its steps on the answer, a feed runs its first page, and a crawl takes one entry and reads no
`robots.txt`. A call is reported and not followed, and no login runs. A journey, a connector's function and a function
with a `process` step are refused. The answer shows what the items would store, the requests with the headers dc
would add, and the limits of each host. See [REST API](user/rest-api.md). Code: `DryRun`, `Rehearsal`.

## What is stored

### Content stream

The stream of topics that a content store writes to and reads from. dc publishes each position to it with the
documents buffered there, in the order of the source, each position once, also after a resume (see
[Concepts](user/concepts.md#what-the-stream-guarantees)), and nothing after a publish that was refused. A topic holds
the entries; its page topic holds dc's records: the pages and records of each listing, a crawl's commit records, and
the records of a journey by requests and of a walk. See [Concepts](user/concepts.md). Code: `ContentStream`.

### Topic

A named sequence of messages in the content stream, one message per position. A specification names its topic with
`topic "name"`, which its parameters may fill in. A name is 1 to 100 of the characters `A-Z a-z 0-9 _ . -`, and starts
with a letter or a digit. Each topic has a page topic, `<topic>-pages`. Code: `ContentTopics`.

### Position

The name of one message of a topic. The position of an item is the key its `items` step reads (an id, a sequence
number); that of a crawl's entry is the first 128 bits of the SHA-256 of its canonical URL, as 32 hex digits; that of
a connector's entry is the connector's, one for each thing of the product it stores; that of a record of the page
topic names its number, kind and key ([page mark](#page-mark)). A position is at most
`rawdata.limits.max-position-bytes` long (2,000 bytes of UTF-8 by default).

### Page

One answer of a feed, the source's page. A page is complete when its steps are done and every item of it, and of every
page before it, is published. Each complete page with items is published to the page topic, `<topic>-pages`, with the
content key `page`, beside its page mark. A page without items, a failed page and a page the entry limit cut are not
kept.

### Listing

An `items` step as a run reaches it: a [feed](#feed)'s, which has many pages, or that of a request function or a
journey, a list of one page. Its positions are the keys of its items. Each listing has a key, made from its kind and
its call path from the start function, and its records in the page topic: a `pass` before its first entry, a `page`
after each page a feed keeps, and an `end` after its last entry. A later run resumes each listing by its own records.
See [Concepts](user/concepts.md#pages-page-marks-and-resume). Code: `Listing`.

### Pass

One traversal of a [listing](#listing), or of a [walk](#walk), from its start, or from what the pass before it left,
to its end, possibly over several runs: a run that stops in a pass leaves it open, and the next run goes on with it.
Its `pass` record says where it is from, and its `end` record holds what it carries. See
[Concepts](user/concepts.md#pages-page-marks-and-resume).

### Carried value

A value a feed's pass ends with, read by a `carry` line on the page where the pass ends and kept in its `end` record,
which the next pass starts from: a delta link as the first page, or a time as a parameter of the specification;
`carry name = started minus 10m` carries the time the pass started, less an overlap, whose positions the next pass
skips. A value the task gives the parameter wins for that run. See [api](language/api.md#carried-values). Code: `Carry`.

### Page mark

What says where a feed is: the mark of the record of a page in the page topic, under the content key `mark` beside the
page, from which a later run of the same feed resumes. Of the feed it holds: `function`, the id of the feed; `values`,
16 hex digits of a SHA-256 of the values of the feed's own parameters, secret ones left out; `page`, the paging value
of the page; and `next`, the paging value of the page after it, or `null` when the feed ended there. Every mark also
holds the state of every key, so the last record holds all a run reads. The record's position holds no value:
`{"layout":1,"n":7,"kind":"page","key":"3f2a9c41d07e5b18"}`.

```json
{"function":"enheter","values":"eb5f171d84bbe62d","page":4,"next":5}
```

Code: `PageTopic`, `RecordPosition`. A crawl's commit records have a mark of their own (`CrawlMark`).

### Content key

The name of one document in a message: a message holds one or more documents, each under its content key, and its
manifest. A `store key` step names the key of what it stores; dc names its own (`page`, `crawl`, `document`,
`commit`).

### Manifest

The document `manifest.json` in each message, which describes every other document of the message: its topic,
position, content key, resource type, content type, size and SHA-256, the URL it was fetched from and the final URL
after redirects, and the answer's headers (masked) or what a plug-in fetcher reports. A record dc writes of its own has
the resource type `record` and no URL. Code: `MetadataContent`, `FetchInfo`.

### Content store

Where dc buffers the documents of each position until it publishes them to the content stream, and from which it reads
a topic back. A content store is a plug-in, chosen with `data.collector.content.store`: `rawdata`, which writes to
rawdata-client topics (the default of the server), or `discarding`, which behaves as `rawdata` does and keeps
nothing (the default of a worker built without the setting). The server image ships both. See
[Operations](user/operations.md). Code: `ContentStore`, `ContentStoreProvider`, `BufferingContentStore`.

### Encryption keys

The keys the `rawdata` content store encrypts content with, named by
`data.collector.content.rawdata.encryption.keys`, newest first: the first encrypts, and each decrypts what names it.
The keys are secrets in the secrets provider that `data.collector.content.rawdata.encryption.secrets.provider` names,
and stay in guarded memory. Without any `data.collector.content.rawdata.encryption.*` key content is not encrypted;
once one is set, a missing or wrong key stops the store from starting. A journey that gives a login its session, or
types a secret, needs them. See [Security](user/security.md).

## Crawls and journeys

### Crawl

A function that crawls a web site, of the feature `crawl 1`: it starts at a URL and the sitemaps it names, follows
the links of its pages to a depth, keeps to its [scope](#scope), obeys `robots.txt` and a page's `noindex` and
`nofollow`, and stores the documents of the kinds it keeps (`keep html, pdf`). Each URL is one message, in the order
of the [frontier](#frontier). A crawl is the only function of its specification, but for a browser journey that gives
the crawl's login a session, and the [collection mode](#collection-mode) that discovers. See
[Crawling](user/crawling.md) and [crawl](language/crawl.md). Code: `Crawl`, `CrawlLoop`.

### Scope

The URLs a crawl may fetch, written as `within "prefix" except "prefix"` lines. A URL is in scope when its canonical
form starts with the prefix of a line and with none of that line's excepts. A prefix is plain text: `/docs` also takes
`/docs-old`. Code: `Scope`, `Within`.

### Canonical URL

The one form of a URL that a crawl requests, compares and keeps: the scheme and host in lower case, the default port
dropped, percent-encoding normalised and dot segments removed, among other rules. Two texts that name the same document
give one canonical URL. Code: `CanonicalUrl`.

### Robots rules

What `robots.txt` (RFC 9309) says to a crawl, origin by origin. A crawl reads it for each origin of its scope before
it fetches; a `429` or a `5xx` disallows for now. A crawl's `robots allow` lifts a disallow, and a page's directives,
only on a host the operator lists in `data.collector.crawl.robots-override-hosts`. Code: `RobotsTxt`, `RobotsRules`.

### Sitemap

A list of a site's URLs (sitemaps.org): XML, an index of sitemaps or a plain list, compressed or not. A crawl seeds its
frontier with the entries of the sitemaps it names (`sitemaps from robots, "/sitemap.xml"`), within the standard's
limits. Code: `SitemapReader`, `SitemapSeed`.

### Frontier

The list of a crawl's entries in the order found: the crawl's URL, the entries of its sitemaps, then the links it
follows. An entry is appended when it is in scope, allowed by robots, not seen before, and the frontier holds fewer
than `pages at most`. The frontier is cut into batches of 16 entries, and links join it only at their batch's commit,
so its order depends on the text and the site alone, never on threads or timing. Code: `Frontier`.

### Commit record

The record of a crawl's frontier in the page topic, under content key `commit`, written for the seeding and for each
batch before the entries of the next batch are written: what was appended, what was seen, and whether the crawl ended.
A resumed crawl replays them. Its position is a crawl mark: the crawl's id, its fingerprint and the number of the
commit. Code: `CommitRecord`, `CrawlMark`.

### Fingerprint

16 hex digits of a SHA-256 over what decides a crawl's frontier: its URL, scope, sitemaps, links, kinds, bound,
override and fetcher, and, for a recrawl, the earlier topic. A crawl resumes a topic only when the fingerprint is the
topic's; else the run fails and asks for a new topic. Code: `Fingerprint`.

### Recrawl

A crawl into a new topic that compares with an earlier, ended crawl of the same name, named by the task setting
`previous`. An entry whose document the earlier crawl had is `unchanged`, and stored without its document, when its
bytes have the same SHA-256, when the site answers `304` to the validators it gave, or, with `revisit after n days`,
when its sitemap gives the same `lastmod` and it was asked for fewer than `n` days before. See
[Crawling](user/crawling.md). Code: `EarlierCrawl`.

### Document kind

What a document is (HTML, XML, JSON, PDF and others), from its `Content-Type`, or from its first bytes when that is
missing or `application/octet-stream`; never from its URL. A crawl's `keep` names kinds, and the manifest holds the
kind. Code: `DocumentKind`.

### Journey

A function of the feature `journey 1` that walks a path through a source step by step. In a real browser, it opens a
[session](#session) at a URL, goes to pages, types a secret, clicks, selects and waits, then runs its steps on the
page the browser ends on; each URL it opens or waits for must have an origin in
`data.collector.journey.allowed-origins`, and a login from it takes the cookies the browser ends with and is never run
again in the run. By requests, it sends its requests in order, each reading values from its answer and perhaps waiting
until the answer is ready, then runs its steps on the last answer with those values. A journey is the start of its
specification, and the [collection mode](#collection-mode) that prepares. See [Logins](user/logins.md) and
[journey](language/journey.md). Code: `Journey`, `JourneyRun`, `ApiJourneyRun`.

### Hand-over

The one place a run passes from one [collection mode](#collection-mode) to another: the end of a journey's steps,
where `api`'s steps run on the page the browser ends on, or on the answer to a journey's last request with the values
its requests read, and a login from the journey gives the requests after it its cookies, a crawl's among them. Every
other mix of modes is refused: a crawl is the only function of its specification but for a browser journey that gives
its login a session, a connector's function is the one function beside its logins, and a journey is the start. Code:
`Functions.journey`.

### Session

A browser session that a fetcher opens for a journey. dc gives it the journey's steps one at a time, each under a
deadline, and reads the page and the cookies when they end. The `browser` fetcher opens a session in Chromium
(`fetch with browser(engine = 'chromium')`), one browser for each session, closed at its end. Nothing of a
session is logged. Code: `Session`, `ChromiumSession`.

### Egress proxy

The proxy the operator puts in front of a journey's Chromium, `data.collector.browser.chromium.egress-proxy`: it
refuses private, link-local and metadata addresses and allows only listed hosts. In a session the browser follows its
own redirects and loads what a page asks for, so this filter holds the browser's traffic; without it no session opens.
See [Operations](user/operations.md).

### Lightpanda

The headless browser the `browser` fetcher renders pages in for a crawl, over the Chrome DevTools Protocol, from its
own image in containers of its own (`data.collector.browser.endpoints`). dc's image holds no browser. See
[Operations](user/operations.md).

## Connectors

### Connector

A feature a plug-in gives to read one product's API in that product's words, such as `sharepoint 1`, which the server
image ships. Its function is written with the connector's name as its word and an id of the text's choosing
(`sharepoint hr { ... }`), and is the one function of its specification, beside its logins. The text says what to
collect; the connector decides each request, and dc sends it, through the login, the host limiter and the address
guard, and writes what the run stores. No value of its block reads a `secret '...'`. The run of a connector is a
[walk](#walk), the [collection mode](#collection-mode) that walks. A dry run refuses one. See
[Collecting with a connector](user/connectors.md). Code: `ConnectorProvider`, `Connector`; the kind of feature is
`connector`.

### Walk

The run of a [connector](#connector). A walk reads the product in [passes](#pass): the first reads everything the text
asks for, and each later one starts from the state the pass before left, such as a library's delta link, and writes
what changed. The connector asks dc for the place of each entry in the stream and commits its state in
[parts](#part) after each batch of entries. dc writes the entries, a `walk` record in `<topic>-pages` for each commit,
and now and then a [checkpoint](#checkpoint). A run that stops goes on from the last commit, and writes no position
the pass wrote before. See [Collecting with a connector](user/connectors.md#passes-stops-and-later-runs). Code:
`Walk`, `WalkContext`, `WalkLoop`.

### Part

A piece of a walk's state that the connector names itself, such as one SharePoint document library with its delta
link, kept as JSON of at most 64 KiB. A commit puts or removes the parts it changed, at most 1 MiB of them. A part the
source will not go on from, such as a delta link the source has forgotten, is listed again from its start with a code
the connector's words declare, and the next `walk` record names it. Code: `PartChanges`, `WalkState`.

### Checkpoint

A record of a walk in `<topic>-pages` that holds every [part](#part) of its state, so a run reads the latest
checkpoint and the `walk` records after it, and none before. dc writes one after
`data.collector.walk.checkpoint-records` `walk` records (256), when the commits since the last one wrote as much state
as the whole state, and at the end of each pass. One record holds at most `data.collector.walk.checkpoint-bytes` of
state (1 MiB), and a larger state takes more records. See
[Collecting with a connector](user/connectors.md#checkpoints).

## Drafts

### Draft

A first specification that the image's `draft` command makes from an API's own document, for a person to read, change
and check before it runs. It holds one resource of the document as a text, with a comment wherever the document is
silent on what a collection needs (the order, the version of an entry, the page size, the limits, a login it cannot
write), and a warning with a `draft.` code for each. dc never runs a document in place of the text, and fetches
nothing the document names. See [Drafting from an API document](user/drafts.md). Code: `SpecificationDrafts`,
`Draft`, `DraftSpecification`.

### Reader of API documents

A plug-in that reads the API documents of one format into an outline of resources, paging, keys, changes and logins,
which a [draft](#draft) is made from. The image ships the OData reader, `odata` (OData CSDL XML 4.0 and 4.01, a
`$metadata`), and the OpenAPI reader, `openapi` (OpenAPI 3.0 and 3.1, JSON or YAML). The command takes the reader that
knows the document by its first bytes, or the one `--reader` names. A reader fetches nothing a document names, refuses a
DOCTYPE or an external entity, and takes no part in a run. Code: `ApiDocumentReader`, `ApiOutline`.

## Logins and credentials

### Login

What gives the requests that name it the credentials a source asks for: its session, a set of headers (or cookies)
that hold for a time. A login of the feature `auth 1` is by requests the text writes, an `oauth` login whose requests
dc makes, or a login from a journey. It runs before the first request that uses it, one at a time, again on a `401`,
and again before its session ends. Its session goes only to the origin of the source and the origins it lists with
`for`. A connector's block names its login with `auth`, and may name others in [login slots](#login-slot). A login
that fails fails the run. See [Logins](user/logins.md) and [auth](language/auth.md). Code: `Login`, `Logins`; the
language word is `auth`.

### Login slot

A slot of a connector's word that names a login the specification declares, for what the word says it is for:
`site-permissions items with auth sharepoint-rest`. With it a connector sends with more than one login. A request
with a slot's login goes only to the origins that login lists with `for`, never to the source's, and a `401` renews
that login alone. A connector with a login slot builds on `auth 1`. See
[auth](language/auth.md#logins-of-a-connector). Code: `SlotKind.LOGIN`, `Field.Login`.

### Issuer

The OAuth 2.0 authorization server an `oauth` login names with `issuer`. dc reads its metadata (RFC 8414, or OpenID
Connect discovery when that is answered `404` or `410`), which must name the issuer exactly and give `https`
endpoints, and posts the token request to the token endpoint it names. A credential of the login goes to an issuer
only when the operator binds it there with `data.collector.credentials.<name>.issuers`. See [Logins](user/logins.md).

### Credential binding

The operator's list of where each credential may go: `data.collector.credentials.<name>.origins` for a secret and a
signer's key (the origins of the requests it goes into or signs), and `.issuers` for a login's client credential (the
issuers it may be sent to). A run whose credential is not bound is refused at its start, and each request is checked
against its origin before it is sent. See [Security](user/security.md). Code: `CredentialStore`, `SecretPlaces`.

### Server's token

The bearer token every endpoint of the server requires: `Authorization: Bearer <token>`. The token is a secret of at
least 32 bytes, which `data.collector.server.authentication.bearer.secret` names in the secrets provider; the server
keeps only its SHA-256 digest. See [Security](user/security.md). Code: `BearerTokenAuthenticator`.

## Limits and the reach of a run

### Host limiter

The part of dc that decides when each attempt of each request is sent. Every attempt to a host, from any function,
login or retry, and each request a fetcher makes of its own for a page, takes a [place](#place) at the [gate](#gate)
of that host first. The limiter needs no word of the language: it learns how much a host takes, grows while the host
is stable and backs off before a block. A text says only what a host allows (`at most 4 at once`,
`at most 5 per second`, a [budget](#budget)) and how it says "slow down" or "blocked" (`busy when status`,
`blocked when status`, `blocked when body under n KB`). The server's tasks share one limiter, so a host is pressed by
all of them together. `GET /limits` shows it. See [Concepts](user/concepts.md#limits-per-host). Code:
`HostLimiters`, `Controller`.

### Gate

The limiter of one host, shared by every run that reaches it. It holds the places of the host, how many attempts may
be in flight at once, the spacing between starts, a pause, and a block. The attempts that wait are served in the order
they came. A host is its name in lower case; scheme and port do not make another host. Code: `Gate`.

### Place

A slot an attempt holds while it is in flight. At a gate, an attempt takes a place before it is sent and gives it back
when its answer is in. A run also has places of its own: the items it works on at once
(`data.collector.worker.threads`), and a run never has more attempts in flight than its places. Code: `Gate`,
`Places`.

### Block

The state of a host that has stopped answering dc with content: an answer that the text calls blocked, or the third
`401` or `403` in a window on a host that answered before. While a block is in force no attempt starts and none is
retried; after its cool-down the host is probed with one attempt at once. A run that met
`data.collector.limits.blocks-per-run` blocks of a host has ended its work there. `DELETE /limits/<host>` clears a
block. Code: `Block`.

### Retry budget

How many retries a host may get: a share of its answers in a recent span, plus the larger of 3 and the places of the
runs on the host. A request is tried again only within it. A `429` or `503` with `Retry-After` pauses the host for that
long, bounded by `data.collector.http.retry-after.max`.

### Budget

A quota of units that a source allows in a window, written in a `limits` block: `budget 5000 per 1h` holds the units
of any hour, and `budget 100000 per 24h fixed` those of each day from midnight UTC. A request costs one unit unless a
[cost](#cost) line says otherwise, and every attempt spends: a retry, a redirect hop to the host, a login's request,
and a request a fetcher makes of its own for a page. A request whose units are spent waits for them within
`data.collector.limits.budget-wait` (1 hour), and a longer wait ends the run's work on the host. What was spent is the
host's. Every task on the host spends of one count, which the [store of host state](#store-of-host-state) keeps
across restarts. Instances of dc that share a store spend from [allotments](#allotment). See
[api](language/api.md#budgets-and-costs). Code: `UnitBudget`, `Spending`.

### Cost

What an attempt spends of a host's [budgets](#budget). `cost n` is spent before the attempt starts; with
`plus m per item query`, `m` more for each item its answer splits into; with `or header "name"` or `or query`, the
whole number the answer gives replaces `n`. With `for method "path"`, a line holds only for those requests, and the
first line that holds, in the order written, gives the cost. A login's answer is never read for its cost. See
[api](language/api.md#budgets-and-costs). Code: `Cost`.

### Store of host state

Where dc keeps what the host limiter learned of each host, a block in force, and what was spent of its budgets,
between runs and restarts. It is `memory` in a worker built alone, `local` in the server (LMDB, in
`_host-limits` under the directory of the integrity check's indexes), or a provider that `data.collector.limits.store`
names, such as `postgres`, which several instances of dc share. A store that fails never fails a run: the limiter
goes on in memory. See [Operations](user/operations.md). Code: `HostStateStore`, `HostStateStoreProvider`.

### Lease

An instance's share of what a host takes, its attempts at once and its spacing, when several instances of dc share a
store of host state. Each instance renews its lease every `data.collector.limits.lease`, the shares are divided fairly
by use and never add up to more than the host allows, and a block one instance meets reaches the others within one
lease period. An instance that cannot reach the store falls to one attempt at once for the host. The instances need
clocks in step (NTP). On the host's units, a lease carries an [allotment](#allotment) of each budget. Code: `Lease`,
`Budget`, `Leases`.

### Allotment

The units of a host's [budget](#budget) one instance of dc may spend until its next renewal, when several instances
share a store of host state. The allotments and what was spent never add up to more than the budget. An instance
spends only from its allotment, and what it spent reaches the store at its renewal. Each live instance is owed a small
floor of every budget, which the others leave free, so an instance that gets work starts at once. The allotment of an
instance that crashes counts as spent. Code: `Allotment`, `Allotments`.

### Redirect

An answer `301`, `302`, `303`, `307` or `308`. dc's HTTP client follows none by itself: dc follows each hop, at most
`data.collector.http.redirects.max` (10), each at its host's gate, through the address guard, and with only the
credentials bound to the hop's origin. A redirect that `accept` or `retry while` takes is not followed. See
[Security](user/security.md); the codes start with `redirect.`.

### Address guard

The check that keeps dc from reaching a loopback, private, link-local, shared, multicast or cloud metadata address for
a host the text does not write: a host a value or a call fills in, or a redirect to another host. It checks the
addresses a name resolves to, on every hop, before anything is sent. A host the text writes passes, except a metadata
address, and a host that is a number not in canonical IPv4 form is refused everywhere.
`data.collector.http.allowed-addresses` lets a deployment reach its own private services. See
[Security](user/security.md). Code: `AddressGuard`; the codes start with `address.`.

## Plug-ins and the server

### Plug-in

Code that adds to dc through the plug-in API: a query language, a provider of functions, a provider of signers, a
fetcher, a connector, a reader of API documents, a processor, a content store, a store of host state or an engine
observer. The server image ships the plug-ins of this repository beside dc's own code, and each is used only where it
is chosen. The server loads each folder of `data.collector.plugins.directory` as one more plug-in, in a module layer of
its own, and starts with all of them or none. A plug-in that gives words to the language is a feature that a text
names on its uses line. See [Operations](user/operations.md#adding-plug-ins) for installing one and
[Writing a plug-in](developer/plugins.md) for writing one. Code: the providers of `io.descoped.dc.api`.

### Fetcher

What fetches a request and gives back the document. dc's own is `http`, part of `api 1` and never named; a plug-in
fetcher is named with `fetch with name(option = value)` and a version on the uses line. The server image has the
`browser` fetcher, which renders a page in Lightpanda and opens journey sessions in Chromium. dc keeps everything
around a fetch (which requests, their order, headers, limits, retries, redirects and what is stored); a fetcher never
writes the stream. A request through a plug-in fetcher has no login and no signer. The requests a fetcher makes of its
own for a page, such as its scripts and images, wait for the host limiter of their host as dc's own do. See
[api](language/api.md#fetchers). Code: `Fetcher`, `FetcherProvider`, `FetcherContext.admit`.

### Engine observer

A plug-in that is told what the engine does: runs, requests, positions, content, hosts and the windows of the host
limiter. It is called on the thread that does the work, must not block, and gets no bodies or request headers. The
server's Prometheus metrics are one. Code: `EngineObserver`.

### Contract

The tests that every plug-in of a kind extends and passes, so that plug-ins of one kind behave the same. There is one
for fetchers, query languages, function providers, signers, engine observers, content stores, stores of host state,
processors, readers of API documents, and connectors (one for their words and one for their runs). See
[Writing a plug-in](developer/plugins.md#the-contracts). Code: `io.descoped.dc.testkit.contract`,
`io.descoped.dc.testkit.connector`, `io.descoped.dc.testkit.draft`.

### Integrity check

A job of the server that checks a topic for duplicate positions: it indexes every message, then writes a summary
and a report (`/check-integrity`). A [recovery](#recovery) reads that index. A job claims its topics, so a second job
on the same topic is refused. See [Operations](user/operations.md).

### Recovery

A job of the server that copies a topic to another, one message per position, from an integrity check's index:
`/recovery`. See [Operations](user/operations.md).

## Tests and collectors

### Collector

The specifications of one source and their tests, kept in this repository under `collectors/<name>`: a module of
tests alone on the test kit, with a README, its texts in `specs/`, a simulator of the source or answers recorded from
it, its golden runs and, for a public source, its live tests. A collector is no part of dc: no main code names one, and
none is published or installed. An active collector is kept working as dc changes; a deprecated one is prior art kept
for reference, whose golden runs still run on every build. See [Writing a collector](developer/collectors.md).

### Simulator

A source made for tests from its provider's public documentation, served on loopback by a case of the test kit for
the origins it answers for. Those that the tests of more than one module need are under `simulators/<provider>`:
Maskinporten, Microsoft Entra ID, HelseID and Microsoft Graph. One that a single collector needs is in that
collector's module. No test needs a closed source. See
[The test kit](developer/testkit.md#the-simulators-of-closed-sources). Code: `SimulatedSource`.

### Golden run

A test that runs a specification against a simulated or recorded source and compares what it publishes with files
kept in `src/test/resources/golden`. The golden runs of core's made-up specifications and of the collectors together
hold what dc can collect, so removing one can drop a feature. `-Dgolden.update=true` writes the files again. See
[Writing a collector](developer/collectors.md#golden-runs). Code: `Golden`, `StreamSnapshot`.

### Test tier

How much of dc's tests a build runs. **fast** is `./mvnw verify` and CI on a pull request: every test but those
tagged `load` or `live`, with a part of the made-up cases. **full** is `./mvnw verify -P full`: the made-up cases at
their full counts and the tests tagged `load`. **live** is `./mvnw verify -P live`: only the tests tagged `live`,
which call a public API. See [The build](developer/build.md#test-tiers).
