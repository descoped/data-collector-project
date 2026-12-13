---
title: "Concepts"
description: >-
  The ideas dc is built on: specification, features, functions and steps, values, task, topic and position, the
  stream and its guarantees, pages and resume, the collection modes and drafts, logins, limits per host with budgets,
  content stores, plug-ins.
order: 2
section: Start
---

# Concepts

This document explains what Data Collector (dc) is and the ideas it is built on: the specification and its `uses`
line, functions and steps, values, settings and secrets, the task, the topic, the position and the content stream
with its guarantees, pages, page marks and resume, the collection modes (api, crawl, journey and connector) and drafts
from an API's document, logins, the limits dc keeps for each host with their budgets of units, content stores and
plug-ins. It is for people who run dc and write specifications, and it is the document to
read before the guides and the references. A few requests are shown to make an idea concrete. The rules of each word
of the language are in [the specification language](../language/README.md), every endpoint is in
[the REST API](rest-api.md), and every configuration key is in [configuration](configuration.md). Each term has one
meaning, given in [the glossary](../glossary.md).

## What dc is

dc is a server that collects data from sources on the web and keeps it as it came. What to collect, and how, is
written in a [specification](../glossary.md#specification): a text that says where the source is, which requests to
send, how to page through the answers, how to split an answer into entries and what to store of each. The server runs
a specification as a [task](../glossary.md#task), and writes what it collects to a
[topic](../glossary.md#topic) of a [content store](../glossary.md#content-store). Four ideas make it what it is:

- **A specification is a value.** dc reads the text and checks it before anything is sent. A text that has a mistake
  is refused with [diagnostics](../glossary.md#diagnostic) that point at the place in the text. Nothing in a
  specification runs code but its queries and the plug-ins a deployment installs.
- **A stream with guarantees.** Each entry dc collects is one message under its
  [position](../glossary.md#position), in the order the source gives the entries, once. A run that stops and starts
  again goes on where it ended, and writes nothing twice.
- **Polite to every host.** Every request goes through the [host limiter](../glossary.md#host-limiter), which decides
  how many requests a host gets at once and how fast. It learns what the host can take, slows down when the host
  says it is busy, and stops when the host blocks dc.
- **Plug-ins.** Query languages, functions, signers, fetchers, connectors, content stores, readers of API documents
  and more are [plug-ins](../glossary.md#plug-in), found by name. The server ships with those of this repository, and
  an operator adds others.

dc stores what a source gives, raw. It converts nothing, and it never poses as a browser to a site it crawls.

Not finished: dc is not released yet. The documents describe the server as it is built from the repository.

## About the examples

The examples were run against the debug image built from the repository, started as
[Getting started](getting-started.md) starts it: with a bearer token, and the topics kept as files by the `rawdata`
content store. Without those keys the server writes to the `rawdata` content store with its `memory` provider, which
keeps the topics only as long as the server runs.

In the commands `$DC` stands for the address of the server, and `$DC_TOKEN` for its bearer token, which every
endpoint requires. Set them first:

```sh
export DC=http://localhost:9990
export DC_TOKEN="$(cat data-collector-server/local/secrets/bearer-token)"
```

The server sends JSON indented; here it is shown with two spaces, the fields in the order the server sent them.

## The specification

A specification is a text in dc's specification language. This one pages through the public Enhetsregisteret, the
Norwegian register of legal entities, and stores each organisation it lists:

```dc
specification Enhetsregisteret "Collect enhetsregiseret" {
  uses api 1, jq 1
  topic "enhetsregister"

  source "https://data.brreg.no/enhetsregisteret/api" {
    header accept = "application/json"
  }

  feed enheter "/enheter/?page=${page}&size=20" {
    start page = 0
    items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
      store enhet
    }
    next page = jq '.page.number' + 1
  }
}
```

| Line | What it says |
|---|---|
| `specification Enhetsregisteret "..."` | The name of the specification and what it does. |
| `uses api 1, jq 1` | The features the text uses, each with its version. |
| `topic "enhetsregister"` | The topic the run writes to. |
| `source "..." { ... }` | Where the requests go, and the headers they carry. |
| `feed enheter "..." { ... }` | A function that asks for the source page by page. |
| `start page = 0` | The paging value of the first page. |
| `items ... key ... { ... }` | Splits each page into entries, and reads the position of each. |
| `store enhet` | Stores the entry under its position, with the content key `enhet`. |
| `next page = ...` | The paging value of the next page, read from this one. |

A text holds one specification. Its first line inside the braces is the `uses` line, then the topic and the other
headers (parameters, the source, logins), then its functions. The text above is the Brreg collector's
`collectors/brreg/specs/enhetsregisteret-test-spec.dc`, which [Getting started](getting-started.md) runs. The
[core](../language/core.md) says how a text is written: its names, strings, comments and blocks.

### The uses line, the core and the features

The language is a small core and a set of [features](../glossary.md#feature), each with a name and a version, as a
standard has parts. The core is what every text is: the `specification` block, the `uses` line, `topic`,
`parameter` and the values. It knows no HTTP, no paging and no query language. Every other word belongs to a feature,
and the [`uses` line](../glossary.md#uses-line) names every feature the text uses:

| Feature | Kind | What it gives |
|---|---|---|
| [`api 1`](../language/api.md) | domain | Collecting from an API: the source, requests and feeds, the steps, the queries. |
| [`crawl 1`](../language/crawl.md) | domain | Crawling a web site. Builds on `api`. |
| [`journey 1`](../language/journey.md) | domain | A journey that prepares what `api` reads: steps in a real browser, such as a login a person approves, or requests in order, such as an export job. Builds on `api`. |
| [`auth 1`](../language/auth.md) | domain | Logins. Builds on `api`, `crawl` and `journey`. |
| [`jq 1`](../language/jq.md) | query language | Queries of JSON. |
| [`xpath 1`](../language/xpath.md) | query language | Queries of XML. |
| [`regex 1`](../language/regex.md) | query language | Regular expressions on a text. |
| [`css 1`](../../plugins/query-css/docs/css.md) | query language | CSS selectors on HTML. |
| [`browser 1`](../../plugins/fetcher-browser/docs/browser.md) | fetcher | Pages rendered in a browser. |
| [`sharepoint 1`](../../plugins/connector-sharepoint/docs/sharepoint.md) | connector | SharePoint Online through Microsoft Graph. Builds on `api` and `auth`. |

A plug-in a deployment installs is a feature too: a query language, a provider of functions, a provider of signers, a
fetcher or a connector. The server's image has the query language `css`, the fetcher `browser` and the connector
`sharepoint`, besides the features of dc itself. The server lists the features it has, and gives a document of each
for tools:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/language"
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "features": [
    {
      "feature": "core",
      "version": "1",
      "kind": "core",
      "title": "The core",
      "document": "/language/core/1"
    },
    {
      "feature": "api",
      "version": "1",
      "kind": "domain",
      "title": "Collecting from an API",
      "document": "/language/api/1"
    },
    ...
    {
      "feature": "sharepoint",
      "version": "1",
      "kind": "connector",
      "title": "SharePoint",
      "document": "/language/sharepoint/1"
    }
  ]
}
```

The list in between holds `crawl`, `journey`, `auth`, `css`, `jq`, `regex`, `xpath` and `browser`, in that order.

A feature may build on another and let its blocks take that one's words. The word stays its owner's, and a text that
writes it names the owner too: a login by requests uses `api`'s `get` and `header`, so a text with such a login says
`uses api 1, auth 1`. No feature takes a word of the core or of another feature as its own, and one thing has one way
to be said.

### Conformance is strict

dc collects data, and a guess is worse than a refusal. A text uses a feature only when its `uses` line names it, in a
version dc reads. A version is a major and a minor (`1` is `1.0`). A minor version only adds, so dc's `api 1.2` reads
a text written for `api 1` or `api 1.1`. A major version may change or remove words. dc refuses a text written for a
version it does not read.

The specification above without `jq` on its `uses` line, checked with `POST /specifications/validate`:

```console
$ curl -s -X POST -H "Authorization: Bearer $DC_TOKEN" \
    -H 'content-type: text/plain; charset=utf-8' \
    --data-binary @enheter.dc "$DC/specifications/validate"
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "spec.not-in-uses",
      "address": null,
      "field": null,
      "range": {"start": 277, "end": 279},
      "line": 11,
      "column": 11,
      "message": "a query in jq is a query of the feature jq, which the uses line does not name: a text names every feature it uses there, such as uses jq 1"
    }
  ]
}
```

The same text with `uses api 1.1, jq 1` is refused at its `uses` line, with the code `spec.unknown-version` and the
message `the language has api 1, which does not read api 1.1: a version reads a text of its major, written for its
minor or an earlier one`.

A diagnostic has a code, a place in the text (line, column and the range of characters) and a message. A message
never shows the text of a string or a query's quotes, since a specification may hold a secret there.
[The REST API](rest-api.md) describes the diagnostic object, and the documents of
[the language](../language/README.md) list every code.

## Functions and steps

A specification is made of [functions](../glossary.md#function). The first function of the text is the start
function, where a run starts. A function sends a request, or many, and runs its
[steps](../glossary.md#step) on each answer.

### The kinds of function

| Function | Feature | What it does |
|---|---|---|
| `get`, `post`, `put`, `delete` | `api` | Sends one request and runs its steps on the answer. |
| `feed` | `api` | Asks for a source page by page: a `start` value, the steps of each page, a `next` value, and an optional `stop when`. |
| `crawl` | `crawl` | Starts at a URL and the sitemaps it names, follows links within a scope, and stores the documents it keeps. |
| `journey` | `journey` | Opens a session in a browser and goes through pages step by step, or sends requests in order, each on what the one before left; then runs `api`'s steps on the page or the answer it ends on. |
| the connector's name, such as `sharepoint` | a connector | Walks one product, in the words its connector gives, and stores what the walk finds. |

A request's URL that starts with `/` goes to the source's URL; any other URL is used as it is. A request carries the
source's headers, its login's headers when it has a login, and its own. Where the text sets none, dc adds a
`User-Agent`, an `Accept` that fits what reads the answer, an `Accept-Encoding`, and an `Accept-Language` when one is
configured; [configuration](configuration.md) has the keys that set
them.

A feed ends at the first page whose `next` gives nothing, at the first page whose `items` step finds no entries, or
at the first page where its `stop when` holds. Its `carry` lines read values on the page where its pass ends, which
its next pass starts from ([carried values](../language/api.md#carried-values)), and `restart when status n` starts
it over when the source refuses the first request of a pass that goes on from an earlier one with that status
([starting over](../language/api.md#starting-over)).

### Steps

| Step | What it does |
|---|---|
| `items split key query { ... }` | Splits the answer into entries, and reads the position of each with `key`. The steps in its block run for each entry, many entries at once. |
| `store name` | Stores content under the position of the entry it is in, with the content key `name`. Directly in `items` it stores the entry itself; in a called function or an `each`, that function's answer. |
| `call function(name = query, ...)` | Runs another function with the values it takes, read from the document at hand. |
| `each split { ... }` | Runs its steps for each element of the document, one after the other. |
| `process "name" yields names` | Runs a processor a deployment gives, on the answer, and gives the names it sets to the later steps. |

A function that reads one entry's details from the source is called from `items`, and what it stores goes under that
entry's position. So one entry can be one message with several documents in it: the entry from the list, and the
answer of each request its steps made.

How many entries a run works on at once is the configuration key `data.collector.worker.threads`, whose default is the
number of processors plus two.

### Queries

A query reads a value or a list from a document. It is written as the name of its
[query language](../glossary.md#query-language) and the query's text in single quotes: `jq '.page.number'`,
`xpath '/feed/entry'`, `css 'a::attr(href)'`, `regex '[0-9]+'`. A pipeline `a | b` gives the result of `a` to `b`;
a regular expression reads the text that the query before it gave. `body` is the whole answer. `json-items` and
`xml-items` split a large JSON array or XML document as it is read, so the entries are never all in memory.

Each query language is a feature of its own, named on the `uses` line. dc compiles every query when it checks the
specification, and a query that does not compile is refused then.

## Values, settings and secrets

A [value](../glossary.md#value) is one of these, and nothing in it is run as code:

| Value | What it gives |
|---|---|
| `"text ${name}"` | A text, with the values of names and calls filled in. |
| `20`, `true`, `false` | A whole number, or a boolean. |
| `setting 'name'` | The configuration key `data.collector.settings.name` of the server, as text. No other key can be read. |
| `secret 'name'` | The secret of that name in the server's secrets provider. |
| `provider.function(...)` | What a function of a provider the deployment installs gives. |

A `parameter name = value` line gives a name a default value, which the rest of the text reads as `${name}`. A task
can give a parameter another value ([a task](#a-task)), and the topic may read parameters:
`topic "sirius-person-${event}"` collects to one topic for each value of `event`.

A [setting](../glossary.md#setting) is for what is not secret and differs between deployments, such as an
application id. It is read from the server's configuration, where every key can be set in a file, as an environment
variable with the prefix `DC_` or as a system property ([configuration](configuration.md)).

A [secret](../glossary.md#secret) is for a password, a key or a token. It is never in dc's configuration: dc reads it
from the secrets provider that `data.collector.secrets.provider` names, into guarded memory, only when a request needs
it. A secret goes only to the origins the operator binds it to, with `data.collector.credentials.<name>.origins`. A run
that names a secret bound to no origin is refused before anything is sent, and a request to another origin fails before
it is sent. A secret, and every value that reads one, never reaches the stream, a page mark, a log or a diagnostic.
[Security](security.md) tells how to set up the secrets provider and the bindings.

## A task

A task is a run of a specification on the server. A client starts it with `PUT /tasks`, the text of the specification
as the body. The server checks the text as `POST /specifications/validate` does, and answers a text with an error
`400` with its diagnostics. A text that passes starts a run, and the answer is `201` with no body.

The server runs one task on a topic at a time: a task holds its topic and its page topic while it runs. A second task
for the same topic is answered `409` and does not start. Two tasks of the specification above, sent one after the
other:

```console
$ curl -s -o /dev/null -w '%{http_code}\n' -X PUT -H "Authorization: Bearer $DC_TOKEN" \
    -H 'content-type: text/plain; charset=utf-8' \
    --data-binary @enheter.dc "$DC/tasks?limit=60"
201
$ curl -s -o /dev/null -w '%{http_code}\n' -X PUT -H "Authorization: Bearer $DC_TOKEN" \
    -H 'content-type: text/plain; charset=utf-8' \
    --data-binary @enheter.dc "$DC/tasks?limit=60"
409
```

`GET /tasks` lists the tasks that run, and `DELETE /tasks/<task-id>` stops one:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/tasks"
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

[
  {
    "task-id": "01a257d8-1fe5-7530-8650-c6c22afa3554",
    "specification-id": "Enhetsregisteret",
    "description": "Collect enhetsregiseret"
  }
]
```

### Task settings

The query parameters of `PUT /tasks` are the [task settings](../glossary.md#task-settings) and the values of the
specification's parameters. Four names are settings; every other name gives a value to a parameter of the
specification (`PUT /tasks?event=fastsatt`). A specification cannot have a parameter with the name of a setting.

| Setting | What it does | When it is not given |
|---|---|---|
| `limit` | Ends the stream early, after about that many entries; a whole number from 1. | `data.collector.task.limit` |
| `read-ahead` | How many positions a feed may read ahead of what is written, so that the next pages are fetched while entries run; a whole number from 0. | `data.collector.task.read-ahead`, 0 by default |
| `debug` | `true` logs each answer the run fetches, its body too, with secret values masked ([what reaches a log](security.md#what-never-reaches-a-log-or-an-answer)). | `data.collector.task.debug` |
| `previous` | For a crawl: the topic of an earlier crawl to compare with, a [recrawl](../glossary.md#recrawl). | none |

Not finished: the limit counts one for each `items` step that runs as well as one for each entry, so a run writes
fewer entries than its limit says. A limit of 26 on pages of 10 entries writes 24.

### How a run ends

A run ends in one of three ways, which the server's log tells when the task is removed from the list:

- **completed**: the source has no more to give (a feed's `next` gave nothing, a walk ended its pass), or the limit
  was reached, which ends a connector's walk without the end of its pass;
- **canceled**: the task was stopped with `DELETE /tasks/<task-id>`;
- **failed**: a request failed after its attempts, a host blocked dc, a step failed, a connector broke one of the rules
  dc holds its walk to, or the content store refused a write.

Whatever way a run ends, what it collected and had not yet written is dropped, so a later run never writes content of
an earlier one. A later task of the same specification and topic resumes where the run ended
([resume](#pages-page-marks-and-resume)).

## Topic, position and the content stream

A **topic** is a named stream of messages in the content store. Its name is 1 to 100 of the characters `A-Z`, `a-z`,
`0-9`, `_`, `.` and `-`, and starts with a letter or a digit. A topic that has pages has a second topic beside it,
`<topic>-pages`, so the name of such a topic is at most 94 characters.

A **position** names one entry in the topic: an organisation number, an event id, a sequence number. The `key` of an
`items` step reads it from the entry. A position is at most `rawdata.limits.max-position-bytes` long, 2,000 bytes of
UTF-8 by default.

The [content stream](../glossary.md#content-stream) is what a run writes to its topic. Each position is one message.
The message holds every document stored under the position, each under its [content key](../glossary.md#content-key),
and a [manifest](../glossary.md#manifest) (`manifest.json`): for each document, the URL that fetched it, the status
and headers of the answer, its content type and length, and for a document stored as the source gave it, such as an
answer, its kind, size and SHA-256 too. An item that `items` splits from a page is written anew, so it has none of
those three. The values of secret headers are masked in the manifest.

### What the stream guarantees

These hold for every run, also one that is stopped, fails or crashes, and one that resumes:

- **One message per position.** What the steps of an entry store under its position is written as one message.
- **In the source's order.** The entries of a page run at once, and finish in any order, but are written in the order
  the page gives them, and pages in the order they come. An entry that stored nothing is no message, and holds nothing
  back.
- **Each position once, also after a resume.** A position a run wrote is never written again by a later run of the
  same text. Each `items` step resumes by its own records ([resume](#pages-page-marks-and-resume)): a list or a feed
  that ended writes only what the source gained, the one the run stopped in goes on, and a pass with new values (a
  job created again) replaces the one that did not end and skips what it wrote. A crawl writes each URL once, and a
  connector's walk each position once in a pass.
- **Nothing after a refused publish.** When the content store refuses a write, the run writes nothing more and fails.
  The topic ends before the refused positions, with no gap, and a run that resumes writes them.

A position the source gives twice, on one page or on two, is written twice. So is a position a source gives again in
a new pass: one that starts after the pass before ended, with other values, as a job created again after one that
ended.

How the engine keeps these guarantees is in [the engine](../developer/engine.md).

## Pages, page marks and resume

Every `items` step a run reaches is a [listing](../glossary.md#listing): a feed's, or the items of a request function
or a journey, a list. Each listing writes records to `<topic>-pages`, in the stream's order: a `pass` before its first
entry, when it starts a pass, and an `end` after its last. A feed also keeps each [page](../glossary.md#page) it
completes. A page is complete when every entry of it, and of every page before it, is written. Its answer is then
written as a `page` record: the page under the content key `page`, and beside it, under the content key `mark`, its
[page mark](../glossary.md#page-mark), a JSON object that says where the feed is. A crawl writes its commit records
to `<topic>-pages` the same way, a connector's walk its commits and checkpoints, and a journey by requests a record
of each request it has done.

Every record of `<topic>-pages` has a position of one form, layout 1, which numbers it and says whose it is. No value
of the source or of the text is in it. The 47th record of the two tasks of [Getting started](getting-started.md):

```json
{"layout": 1, "n": 47, "kind": "page", "key": "bc4b81da6435407d"}
```

| Field | What it is |
|---|---|
| `layout` | 1, the form of the page topic. A run on a page topic of another form fails before it sends anything: give the run a new topic. |
| `n` | The record's number, from 1, one more than the record before it. |
| `kind` | `pass`, the start of a pass of a listing or a walk; `page`, a feed's page; `end`, the end of a pass; `commit`, a crawl's commit; `walk`, a walk's commit; `checkpoint`, every part of a walk's state; `journey`, what a journey by requests has done ([a later run](../language/journey.md#a-later-run)). |
| `key` | Whose record it is, as 16 hex digits: a hash of the listing's kind and its call path from the start function, of the crawl and its values, of `walk` and the name of the connector's function, or of `journey` and the journey's name. |

The mark holds the rest. The mark of that record, with its state cut short:

```json
{"layout": 1, "kind": "page", "key": "bc4b81da6435407d",
 "streamAt": {"after": "01a26d0d-3ffb-75bc-b7c7-c74b91b43ec8", "count": 444},
 "function": "enheter", "values": "e3b0c44298fc1c14", "page": 45, "next": 46, "last": "911634120",
 "state": {"bc4b81da6435407d": {"kind": "feed", "at": "page", "page": 45, "next": 46, "released": [...]}}}
```

| Field | What it is |
|---|---|
| `streamAt` | Where the topic was when the record was written: `after`, the id of the topic's last message when the run started, and `count`, the messages the run had written since. |
| `function` | The name of the feed. |
| `values` | A hash of the values of the feed's own parameters, so the same feed for another folder or account is another feed. A secret value is left out. A feed without parameters has the hash of nothing, `e3b0c44298fc1c14`. |
| `start` | Of a `pass`: the paging value of the pass's first page. |
| `page` | The paging value of the page. |
| `next` | The paging value of the page after it, or `null` when the feed ended at this page. |
| `from`, `carried`, `status` | Of a `pass`: where it is from (`start`, `end`, `carried`, `replaces`, `restart`), the values carried into it, and of a restart the status the source refused with ([starting over](../language/api.md#starting-over)). |
| `started` | Of a `pass` of a feed that carries a time: when it started, by the worker's clock. The state holds it, and where the pass started in the page topic (`passAt`), which a pass from a carried time with an overlap reads back. |
| `carry` | Of an `end`: the values the pass carries to the next, read by the feed's `carry` lines on the page it ended at. That page, when it had no items, is kept beside the record. |
| `last`, `released` | The last position of a page or of a list's `end`, and in the state a hash of each of its positions (128 bits each): what a later run that reads the page or the list again does not write again, wherever the source now puts them. |
| `state` | The latest of every key: so the last record of the page topic holds all a run needs. |

The paging values are in the mark, not in the position, so no limit of a position touches them: a feed may page by a
continuation token of any length. A store that encrypts its content encrypts the mark with it.

A page in flight, a page that failed, a page without entries and a page the limit cut are not kept. So the last record
of a feed is always that of its last complete page, and no entry of a page is written before the record of the page
before it. The topic is never more than one page past its last record: the page after it is the open page.

To [resume](../glossary.md#resume), a run reads the last record of `<topic>-pages` and the topic's last message when it
starts. Each listing resumes by its own key, from the state the last record holds:

| The listing's last record | Its values are the same | Its values are other |
|---|---|---|
| none | It starts from its start. | |
| its `pass`, or a `page` with a `next` | It goes on: a feed from the `next`, a list from its start. Its first page is the open page, whose entries up to the topic's last message it does not write again. | A new pass from the start replaces the one that did not end, and skips every position written to the topic since that one started, read back from the topic: those of other listings in that window too. |
| its `end` with carried values | A new pass from the carried values: a carried paging value is its first page, a carried parameter is seen in its place ([carried values](../language/api.md#carried-values)). | A new pass from the start. |
| its `end`, or a `page` without a `next` | A feed asks for its last page again to see whether the source has grown, and writes only the entries that page did not release, or asks for the page after it when the feed ended at a page without items; a list lists again and writes only the entries its `end` did not release. | A new pass from the start, which writes its positions again. |

An entry a run does not write again makes no request either: its detail or its file is not asked again. Only an
entry whose steps reach a feed still runs, so the feed's records go on.

A page or a list of more than 10,000 entries keeps no hashes: read again, it skips its entries up to the last one it
ended at, in the source's order, and writes those after it. So such a source that adds an entry anywhere but after the
last one loses it, and one whose last entry is gone writes every entry again.

The open page belongs to the listing the last record names, and stays its own until it writes a record of its own,
so a run that stops again before it reaches that listing leaves it as it was. The specification has no say in where a
run resumes, and needs nothing to do it. A crawl resumes from its commit records ([crawl](#crawl)), a connector's walk
from its last checkpoint and the commits after it ([connector](#connector)), and a journey by requests after the last
request it recorded ([journey](#journey)).

Resume needs a content store that keeps the topic. The `discarding` store keeps nothing, so a run on it starts from
nothing, and the `rawdata` store's `memory` provider keeps a topic only while the server runs
([content stores](#content-stores-and-encryption)).

## Collection modes

A run collects in one of four [collection modes](../glossary.md#collection-mode): api, crawl, journey and connector.
They differ in how the run decides its next request. One test tells them apart. Ask, in this order:

1. Is the source one product that a connector of the deployment knows? Then a **connector**
   walks it. The text says what to collect; the connector knows how.
2. Does the run find what to fetch in the links and sitemaps of what it fetched, within a scope? Then it is a
   **crawl**. A crawl discovers.
3. Must steps happen in order, each on what the step before left (a session, a page, a job's id), before there is
   anything to read? Then it is a **journey**. A journey prepares.
4. Otherwise it is **api**: the text says what to read and how to page. api reads.

The verb of a request is not the test. A text that reads an export creates its job with a `get`: that request
prepares, and reading the job's batches reads. So the text creates the job in a journey by requests and hands its id
over to the feed that reads the batches; a later run never creates the job twice.

Each of the first three modes is the feature of the same name: [`api 1`](../language/api.md),
[`crawl 1`](../language/crawl.md) and [`journey 1`](../language/journey.md). A connector is a feature a plug-in gives,
such as [`sharepoint 1`](../../plugins/connector-sharepoint/docs/sharepoint.md). A login
([`auth 1`](../language/auth.md)) is not a mode. It says how a request is allowed, not how it is chosen, and it works
the same in every mode that uses it. So do the fetchers, the limits per host, the queries, the values, the signers,
the processors and the content stores.

| | api: reads | crawl: discovers | journey: prepares | connector: walks |
|---|---|---|---|---|
| What decides the next request | The text: each request, its paging (`next`, `stop when`) and its calls. | dc: the [frontier](../glossary.md#frontier), from the start URL, the sitemaps and the links followed, within the scope, `robots.txt`, a page's `noindex` and `nofollow`, and the bound. | The next step of the text, once the step before is done: the browser's (a page, a wait), or a request's answer and its wait. | The connector, which knows the product's API: what to ask for, in what order, and what changed since its last pass. |
| What the text decides | Everything. | The start, the scope, the sitemaps, the depth, the kinds kept, the bound and the override. | The steps, and what each waits for. | What to collect of the product, in the connector's words, and the login of each part. |
| Ways to collect | A request (`get`, `post`, `put`, `delete`); a feed, paged by a number, a token or a link; a large file split as it is read (`json-items`, `xml-items`); a call for each entry (`call`, `each`); a wait on a status (`retry while`); values carried to the next pass (`carry`); processors. | The start URL and the sitemaps, from `robots.txt` or named; links followed to a depth, in a part of the page; the scope; the robots rules and their override; `keep`; `pages at most`; pages rendered in a browser (`fetch with browser()`); a recrawl (`previous`, `revisit after`). | Steps in a browser: `go to`, `type ... from secret`, `click`, `select`, `wait for` a URL, a text, a selector or a redirect. It ends on a page for `api`'s steps, or gives a login its cookies or its code. Or requests in order, each reading values from its answer (`next`) and perhaps sent again until the answer is ready (`wait for ... every ... up to ...`); `api`'s steps run on the last answer and see the values. | The connector's words. `sharepoint 1`: the sites, their drives and files with their versions, lists, pages, and who has access. |
| How many in a specification | Many, which call each other. | One, alone, or beside a browser journey that gives its login a session. | One, the start. | One, beside its logins. |
| Order of the stream | The source's: pages in order, the entries of a page in the page's order, calls in the order of the steps. | The frontier's, which depends on the text and the site alone. | None of its own: its steps write nothing, and `api`'s steps on its page write in their order. | The order the walk asks for its positions. |
| Position | The `key` of an `items` step. | The first 128 bits of the SHA-256 of the canonical URL. | `api`'s, in the steps on its page. | The connector's, one for each thing of the product it stores. |
| What it gives | One message per entry: the documents its steps store, and a manifest. | One message per URL: dc's record of it, and the document when it is kept. | A page or an answer for `api`'s steps, with the values its requests read, or a login's session. | One message per position, with the documents the walk stores, once in a pass. |
| What a later run reads | The last record of the topic's page topic, whose state holds each feed's last page ([resume](#pages-page-marks-and-resume)). | The commit records of its batches, under its fingerprint. | In a browser, nothing: it runs again from its first step. By requests, its `journey` records: it goes on after the last request done ([a later run](../language/journey.md#a-later-run)). | Its last checkpoint and the commits after it: a pass that did not end goes on after its last commit, and a pass after one that ended writes what changed. |
| Rules of its own | `retry while`, `accept`. A request through a plug-in fetcher has no login and no signer. | `robots.txt`; the scope on every redirect; no secret in any value; a login only on its origins. | In a browser: the origins the operator allows, the egress proxy, an encrypted topic for a session or a typed secret, a person's login never run again in a run. By requests: `api`'s rules for each request, a wait's bound, and no secret in a value it reads. | No `secret '...'` in its block; requests only to the source's origin or the origins of their login; the rules dc holds a walk to; a dry run refuses it. |

A run passes from one mode to another at one place only: the end of a journey's steps. There `api`'s steps take over
on the page the browser ends on, or on the answer to the journey's last request, and a login from the journey gives
the requests after it its cookies, a crawl's among them. Every other mix is refused when the text is checked: a crawl
is the only function of its specification but for a browser journey that gives its login a session, a connector is
the one function beside its logins, and a journey is the start.

### api

A source that answers requests with documents: JSON, XML, HTML, files. Its functions are requests and feeds, and it
pages, splits and stores as the sections above say. Most specifications are in this mode, and
[writing a specification](specifications.md) shows how to write one.

### crawl

A [crawl](../glossary.md#crawl) reads a web site. It starts at a URL and at the sitemaps it names, follows the links
of its pages to a depth, and keeps to a [scope](../glossary.md#scope) the text declares (`within` and `except`). It
obeys each origin's `robots.txt` and each page's `noindex` and `nofollow`, and stores the kinds of document it keeps
(`keep html, pdf, xlsx`), raw. dc decides the kind of a document from its `Content-Type` and its first bytes, never
from its URL.

```dc
specification SITE-CRAWL "Crawl a web site and its file server from their sitemaps and links" {
  uses api 1, crawl 1, css 1
  topic "site"

  source "https://www.example.test" {
    limits {
      at most 2 at once
      blocked when body under 1 KB
    }
    limits for "https://files.example.test" {
      at most 1 at once
    }
  }

  crawl site "/" {
    within "/" except "/search"
    within "https://files.example.test/"
    sitemaps from robots, "/extra-sitemap.txt"
    follow links in css 'main' to depth 2
    keep html, pdf, xlsx
    pages at most 100
  }
}
```

The URLs a crawl will fetch are its [frontier](../glossary.md#frontier), in the order they are found: the start URL,
then the sitemaps' entries, then the links followed. Each URL is one message, in the frontier's order. Its position is
the first 128 bits of the SHA-256 of the URL in its canonical form, as 32 hex digits. The message holds a record of
what came of the URL (`stored`, `not-kept`, `noindex`, `gone`, `refused`, `failed` and others) and, when it was
stored, the document.

A crawl writes its entries in batches of 16. When every entry of a batch is written, a commit record goes to
`<topic>-pages`, and plays the part a page mark plays for a feed: a resumed crawl reads the records back, rebuilds the
frontier, and goes on at the batch after the last commit. The topic is never more than one batch past its last commit
record. The order of the stream depends on the text and the site alone, never on how many threads run or how fast the
site answers.

A crawl renders its HTML pages in a browser when it names a fetcher (`fetch with browser()`): Lightpanda, run in a
container of its own. A later crawl given the earlier one's topic (the task setting `previous`) is a recrawl, which
stores only what changed and marks the rest `unchanged`. A crawl may send a login's session with every request
(`auth name`), then without a fetcher. The session may come from a browser journey, the start of the specification,
which logs in before the crawl in each run ([a site behind a login](crawling.md#a-site-behind-a-login)).
[Crawling a site](crawling.md) is the guide.

### journey

A [journey](../glossary.md#journey) runs steps in a real browser: it opens a page, selects, types a secret into a
field, clicks, and waits for a URL, perhaps while a person approves a login in an app. Then `api`'s steps read the page
the browser ends on. The browser is Chromium (`fetch with browser(engine = 'chromium')`), in a container of its own
behind the operator's egress proxy, without which no session opens.

The cookies the browser holds at the end can be a login's session for the requests that follow
(`auth name from journey`). dc runs a journey only to the origins the operator lists in
`data.collector.journey.allowed-origins`, and a journey that gives a login its session only to an encrypted topic. A
login that needed a person never runs again in the same run, and a dry run refuses a journey.
[Logins](logins.md) tells how to write one, and [operations](operations.md) how to run the browser.

A journey by requests needs no browser. It sends its requests in order, as `api` sends a request: to start a job, say,
then to ask for it every few seconds until it is done. Each request reads values from its answer (`next jobId = ...`)
that the requests after it and the steps of the journey see, and the steps then hand them over to the functions that
read what the job made (`call batches(jobId)`). It writes nothing to the stream itself; it keeps what it has
done in the page topic, so a later run goes on after the last request done and never makes a job twice
([a later run](../language/journey.md#a-later-run)). When the first request such a later run sends is answered with
the status of its `restart when status n`, as for a job that no longer exists, the journey starts again from its
first request, once; a second refusal fails the run. The reference of
[journey](../language/journey.md#a-journey-by-requests) has its words.

### connector

A [connector](../glossary.md#connector) is a plug-in that knows one product's API, and gives the language a feature of
its own, with words for what to collect of that product. Its function walks the product: the connector decides each
request, and dc sends it, through the login, the host limiter and the address guard, and writes what the walk stores.
The image has one, `sharepoint 1`, which reads SharePoint Online through Microsoft Graph. A text names its feature on
the `uses` line, and its function is the one function of the specification, beside its logins:

```dc
  sharepoint contoso {
    auth entra
    sites all
    drives all
    lists all
    site-pages all
    files up to 2048 MB
    versions latest
    permissions none
    site-permissions none
  }
```

`auth entra` is the login of the block. A word of a connector may name another login in a slot, as
`site-permissions items with auth sharepoint-rest` does; each request goes with the login it names, and only to the
origins that login may go to. A value in the block reads no `secret '...'`: a connector's credentials are its logins'.

A [walk](../glossary.md#walk) goes in passes. A pass reads the product from its start, or, after a pass that ended, what
changed since, where the product can say so: the walk keeps its state in parts, such as one for each drive with the link
of its changes. The walk commits its work in batches: after the entries of a batch, a `walk` record in `<topic>-pages`
holds the parts the batch changed, and now and then a `checkpoint` holds every part
(`data.collector.walk.checkpoint-records` and `.checkpoint-bytes`, in [configuration](configuration.md#connectors)). A
run reads the latest checkpoint and the commits after it: a pass that did not end goes on after its last commit, and
writes no position the pass wrote before. A part the source starts over (a link of changes that expired) is listed
again, and its record says so. The task's `limit` ends the walk, and the pass goes on in the next run. A dry run refuses
a connector. [Connectors](connectors.md) is the guide, and the connector's
[reference](../../plugins/connector-sharepoint/docs/sharepoint.md) has its words.

## Drafts from an API document

An API that publishes a document of itself, an OData `$metadata` or an OpenAPI document, says much of what a
specification needs: its collections, the key of each entry, its paging and its logins. The image has a command that
reads such a document with a reader of its format (the OData reader `odata` or the OpenAPI reader `openapi`, both
plug-ins) and prints a draft: a
specification with a comment at each place the document is silent on what a collection needs. A draft is for a person
to read, change and check. dc never runs a document in place of the text, and fetches nothing the document names.
[Drafting from an API document](drafts.md) is the guide.

## Logins

A [login](../glossary.md#login) gives a request the credentials a source asks for. A text declares it once, by a name,
and a request, a feed, a journey's request, a crawl or a connector uses it with `auth name`. There are three kinds:

| Login | What it is |
|---|---|
| `auth name { ... }` | By requests: requests the text writes that get a token, and the headers the token gives (`header Authorization = "Bearer ${token}"`). |
| `auth name oauth { ... }` | A standard OAuth 2.0 login, whose token dc gets from the [issuer](../glossary.md#issuer) itself: the client credentials, JWT bearer, refresh token or authorization code grant, with a client certificate, a key, a client secret or mutual TLS. |
| `auth name from journey` | The cookies a journey's browser holds when its steps end. |

A login runs before the first request that names it, and runs again when the source answers `401` and when its token
is about to expire. Its headers go only to the origin of the source's URL and the origins it lists with `for`. A
request with a login to any other origin fails before it is sent. A login may use another login, but no ring of
logins. The credentials of an `oauth` login go only to the issuers the operator binds them to
(`data.collector.credentials.<name>.issuers`). A connector's block has one login, and a word of the connector may
name another in a slot; such a login goes only to the origins it lists with `for`
([logins of a connector](../language/auth.md#logins-of-a-connector)).

[Logins](logins.md) is the guide, [`auth 1`](../language/auth.md) has the rules, and [security](security.md) tells
what the operator must bind.

## Limits per host

Every attempt of every request goes through the host limiter of its host before it is sent: from a page, an entry, a
login, a retry, a walk, any fetcher, and each request a page the `browser` fetcher renders makes of its own (a script, a
style, an image). Such a request to the page's host runs under the place its page holds there; one to another host takes
a place at that host. It counts against the host's spacing and budgets, and a block or a pause of the host holds for it;
one the limiter refuses is never sent. A host is its name in lower case; the scheme and the port do not make another
host. The limiter needs no word in the text to work. It starts a host at the run's places, learns how many requests at
once the host takes, grows while the host answers well and cuts when it does not. Requests to a host are spaced evenly,
never sent in a burst, and wait in the order they come.

### What a text says of a host

A text says only what is true of its source: what the owner allows, and how the source says "slow down" or "you are
blocked". `limits` in the source block speaks of the host of the source's URL, and `limits for "origin"` of another
host the run reaches:

| Line | What it says |
|---|---|
| `at most n at once` | The most requests to the host in flight at one time. |
| `at most n per second`, `at most n per minute` | The most requests started in that time, spaced evenly. |
| `start with n at once` | Where the limiter starts the host when it knows nothing of it yet. |
| `busy when status n` | A status the source answers to say it is busy, besides `429` and `503`. |
| `blocked when status n` | A status that means the source has blocked dc. |
| `blocked when body under n KB` | A `2xx` answer smaller than that is a block page, not content. |
| `budget n per window` | The host's quota: at most `n` units in any window of that length, or with `fixed` in each window from midnight UTC. |
| `left from header ...`, `renews from header ...` | In a `budget` block: the headers where the source says what is left of the budget and when it renews. |
| `cost n ...` | What a request costs of the budgets, 1 without a line: fixed, per item of the answer, or the number the answer gives; for every request, or with `for` for a method and a path (`cost 1 for get "/v1.0/drives/*/items/*/content"`). |

The caps are never passed, whatever the limiter learns. A text cannot call a `2xx`, a `3xx`, a `401`, a `404` or a
`410` busy or blocked, since dc reads those itself, and `busy when` does not name `429` or `503`, which are busy
already.

### When a host has a quota

Many APIs allow so many requests, or points, in an hour or a day. A `budget` says so, and dc then counts what every
task on the host spends, also across restarts. It spends the units evenly over the window, and a request whose units
are spent waits for them, at most `data.collector.limits.budget-wait` (1 hour). A request that would wait longer
fails, and the task's work on that host ends. When the source says what is left and when it renews (`left from
header`, `renews from header`), dc holds to the lower of its own count and the source's. A `429` or `503` whose
`Retry-After` is longer than `data.collector.http.retry-after.max`, from a host with a budget, holds the budget until
then instead of failing the request, at most the longest window of the host's budgets and never more than a day;
`DELETE /limits/<host>` ends a hold. The [language](../language/api.md#budgets-and-costs) has the details.

The units of a host are one count for every server that shares a [store of host
state](../glossary.md#store-of-host-state). Each server spends from its [allotment](../glossary.md#allotment) of each
budget, which it renews with its lease on the host's units, and reports what it spent at each renewal; the count and the
live allotments never pass the budget. A server that cannot reach the store spends only what is left of its allotment.
`GET /limits` shows each budget's allotment of this server and what the store counts ([a budget on a shared
store](rest-api.md#a-budget-on-a-shared-store)), and [why an instance waits for
units](operations.md#why-an-instance-waits-for-units) tells how to read it.

### When a host is busy

A `429`, a `503` or a status of `busy when` says the host is busy. With a `Retry-After` header the host is paused until
then: no request of any task starts to it before that time. A wait longer than `data.collector.http.retry-after.max`
(5 minutes) fails the request at once, and the host is still paused for that maximum. Without a `Retry-After`, the
request backs off, a random wait that doubles at each attempt, from `data.collector.http.backoff.first` up to
`data.collector.http.backoff.max`. A busy answer also lowers how many requests go to the host at once.

A failed attempt is tried again only while the host's retry budget allows: a tenth of the host's answers of the last
two minutes, plus 3 or the places of the tasks on the host, whichever is more. A retry the budget refuses fails the
request at once.

### When a host blocks dc

dc reads these answers as a [block](../glossary.md#block): a `cf-mitigated` header; an HTML page to a request whose
`Accept`, as the text writes it, takes only JSON or XML; a status of `blocked when`; a `2xx` answer under the size of
`blocked when body under`; and the third `401` or `403` in a short while from a host that answered before.

A block fails its request, and every later request to the host fails at once until the block's cool-down ends
(`data.collector.limits.block-cool-down`, 15 minutes), with a message that names the host and why. The run fails;
requests to other hosts are not held. A run that met two blocks of a host (`data.collector.limits.blocks-per-run`)
has ended its work there. After a block the host starts again at one request at once, under a ceiling that rises again
a week after the last block (`data.collector.limits.forget`).

An operator sees a host's state with `GET /limits/<host>` and clears a block in force with `DELETE /limits/<host>`.
Here the host of the specification above, after its run:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/limits/data.brreg.no"
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "host" : "data.brreg.no",
  "limit" : 26,
  "inFlight" : 0,
  "waiting" : 0,
  "spacingMillis" : 0,
  "pauseMillis" : 0,
  "block" : null,
  "tasks" : 0,
  "tasksEnded" : 0,
  "ceiling" : null,
  "stored" : false,
  "share" : null,
  "instances" : 1,
  "fallback" : false,
  "shared" : false,
  "egress" : null,
  "storeRead" : null,
  "budgets" : [ ]
}
```

[The REST API](rest-api.md#read-the-limits) says what each field means.

### Many tasks on one host

The tasks of a server share one limiter for each host. The caps combine to the strictest of the tasks that run on the
host now, and a task that ends takes its caps with it. A text's `busy when` and `blocked when` decide how its own
answers are read, but what they cause (a cut, a pause, a block) holds for the host, so every task on it slows or stops
together.

What the limiter learned of a host, and a block, outlive a restart of the server in the
[store of host state](../glossary.md#store-of-host-state): `local` by default, in the server's data directory. Several
servers that share one store, `postgres`, divide each host's places among them by [leases](../glossary.md#lease), and
spend one count of its units. [Operations](operations.md#the-store-of-host-state) tells how to set that up.

## Content stores and encryption

A content store is where the stream is written. The configuration key `data.collector.content.store` chooses it:

| Store | What it does |
|---|---|
| `rawdata` | Writes each position as one message to a topic of rawdata-client, whose provider (`filesystem`, `gcs`, `s3`, `postgres`, `memory`) `rawdata.client.provider` chooses. The server's default, with the provider `memory`. |
| `discarding` | Checks and counts everything as `rawdata` does, and drops the content. For trying a specification and for tests. No run resumes from it. |

Both stores behave the same to a run: the same topic names, the same limits of a position and of a write, the same
order. Only `rawdata` keeps what it is given.

The `rawdata` store encrypts the content and the manifest when the `data.collector.content.rawdata.encryption.*` keys
are set. The [encryption keys](../glossary.md#encryption-keys) are secrets that the secrets provider gives, never values
of the configuration. Each content is encrypted with the first key, bound to its topic, position and content key, so a
ciphertext moved to another place does not decrypt. Encryption fails closed: once a
`data.collector.content.rawdata.encryption.*` key is set, a missing provider or key stops the store from starting.
[Security](security.md) tells how to set it up, and [configuration](configuration.md) has the keys.

## Plug-ins

A plug-in adds to what dc can do. Each kind is found by its name, which a specification writes or the configuration
names:

| Kind | What it gives | Named by |
|---|---|---|
| Query language | A language of queries, such as `css`. | The `uses` line and each query. |
| Provider of functions | Functions a value calls, such as `${sign.hmac(body)}`. | The `uses` line and each call. |
| Provider of signers | Signers of requests, `signed by name.signer(...)`. | The `uses` line and `signed by`. |
| Fetcher | Another way to fetch a request, such as the `browser` fetcher. | The `uses` line and `fetch with`. |
| Connector | A walk of one product, such as `sharepoint`, and the words to say what to collect of it. | The `uses` line and its function. |
| Processor | A step that works on an answer, `process "name"`. | The `process` step. |
| Content store | Where the stream is written. | `data.collector.content.store` |
| Store of host state | Where the host limiter keeps what it learned. | `data.collector.limits.store` |
| Engine observer | What a run tells as it goes, such as metrics. | Found when the server starts. |
| Reader of API documents | A draft of a specification from an API's document of one format, such as `odata` and `openapi`. | The document's first bytes, or the draft command's `--reader`. |

The image ships every plug-in of this repository: the content stores `rawdata` and `discarding`, the query language
`css`, the fetcher `browser`, the connector `sharepoint`, the store of host state `postgres` and the OData and OpenAPI
readers of API documents (`odata`, `openapi`), besides `jq`, `xpath` and `regex`, which are part of dc. `discarding`,
`postgres` and `sharepoint` do nothing until the configuration or a specification names them. An operator installs a
plug-in of another as a folder in the plug-ins' folder (`data.collector.plugins.directory`, `/opt/dc/plugins` in the
image, empty there), and the server starts with all of its plug-ins or not at all. Every plug-in of a kind passes the
same tests, so a run sees no difference between two of them. [Operations](operations.md) tells how to add one, and [the
plug-ins](../developer/plugins.md) how to write one.

## From a specification to a topic

A specification goes this way from its text to the topic:

```mermaid
flowchart TB
    text["the text of a specification"] --> read{"read and checked:<br/>uses line, words, queries, names"}
    read -- "a mistake" --> refused["400 with diagnostics,<br/>nothing is sent"]
    read -- "no mistake" --> task["a task: one per topic,<br/>with its settings and parameters"]
    task --> resume["reads the last record of topic-pages<br/>and the topic's last message"]
    resume --> run["the start function runs:<br/>requests, feeds, a crawl,<br/>a journey or a walk"]
    run --> limiter["the host limiter of each host:<br/>caps, pauses, blocks"]
    limiter --> source[("the source")]
    source --> steps["steps on each answer:<br/>items, call, each, store"]
    steps --> order["written in the source's order,<br/>each position once"]
    order --> topic[("the topic")]
    order --> pages[("topic-pages:<br/>page marks, commit records,<br/>walk records")]
    classDef bad fill:#fee2e2,stroke:#dc2626,color:#0f172a
    class refused bad
    linkStyle default stroke:#64748b,stroke-width:2px
```

`POST /specifications/validate` runs the check alone, and `POST /specifications/dry-run` runs one page of a function
against a saved answer, with nothing sent and nothing stored: a [dry run](../glossary.md#dry-run). A dry run refuses a
journey and a connector.
[Writing a specification](specifications.md) shows both.

Before dc sends a request to a host the text does not write, the [address guard](../glossary.md#address-guard) refuses
loopback, private and metadata addresses, at every hop of a redirect; [security](security.md) tells more.

## Where to read next

- [Getting started](getting-started.md): build and start the server, and run a first specification.
- [Writing a specification](specifications.md): a specification for an API, step by step.
- [Crawling a site](crawling.md): a crawl, its scope, robots.txt, sitemaps and the browser.
- [Connectors](connectors.md): collecting with a connector, such as `sharepoint 1`.
- [Drafting from an API document](drafts.md): a first specification from an OData `$metadata` or an OpenAPI document.
- [Logins](logins.md): logins by requests, OAuth and journeys.
- [The specification language](../language/README.md): the rules of every word.
- [The REST API](rest-api.md): every endpoint.
- [Configuration](configuration.md): every key.
- [Operations](operations.md) and [security](security.md): running dc, and what it protects.
