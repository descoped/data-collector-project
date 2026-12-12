---
title: "Writing a specification"
description: "How to write a specification for an API step by step, check it, try one page and run it as a task."
order: 3
section: Write
---

# Writing a specification

This document tells how to write a [specification](../glossary.md#specification) that collects from an API, one step
at a time: the request, the items of an answer, paging, the requests made for each item, queries, values, the end of
a feed and the limits of the source. Then it tells how to check the specification, try it on one saved page, run it
as a [task](../glossary.md#task), and what happens when a run ends and when the next one resumes. It is for people
who write specifications and run them on the server.

The guide shows how. The rules of each word are in the documents of the language, and every section links to its
rule: [the core](../language/core.md), [`api`](../language/api.md) and the query languages [`jq`](../language/jq.md),
[`xpath`](../language/xpath.md), [`regex`](../language/regex.md) and [`css`](../../plugins/query-css/docs/css.md). A crawl of a web
site is told in [Crawling](crawling.md), and a login in [Logins](logins.md).

## About the examples

The guide builds one specification for the public API of Enhetsregisteret, the Norwegian register of legal entities.
It collects the updates of the register since a date, and for each update the entity it is about. It is
`collectors/brreg/specs/enhetsregisteret-updates-spec.dc` of the Brreg collector, with limits added. The build of dc reads, checks and
runs every specification of core's examples (`data-collector-core/src/test/specs`) and of the collectors, so those files
are correct; the guide links to them where they show more.
Two other specifications in the guide are made up, for an API that is not public. They are marked so.

Every specification shown was checked with the server's `POST /specifications/validate`, and every command was run
against the image `data-collector:dev`, started as [Getting started](getting-started.md) tells. The commands send the
server's bearer token from `DC_TOKEN` and reach the server at `DC_URL`:

```sh
export DC_TOKEN="$(cat data-collector-server/local/secrets/bearer-token)"
export DC_URL=http://localhost:9990
```

An answer is shown as its status line and its body, without the other headers. The server sends JSON formatted with a
space before each colon; here it is shown in the usual form, with the fields in the order the server sent them. Where
the server names its own version, the answer shows `<version>`.

## The specification and its uses line

A specification is a text. Its first word is `specification`, then its id, its name in quotes, and a block in braces:

```text
specification ENHETSREGISTERET-UPDATES "Collect the updates of Enhetsregisteret" {
  uses api 1, jq 1
  topic "enhetsregister-updates"
  ...
}
```

- The **id** names the specification in the server's answers and logs. It is a name: letters, digits, `_` and `-`.
- The **[uses line](../glossary.md#uses-line)** comes first in the block. It names each
  [feature](../glossary.md#feature) of the language the text uses, with its version. `api 1` is the feature of
  collecting from an API, and every specification names it. `jq 1` is the query language the text reads JSON with.
  A text that uses a word of a feature its uses line does not name is refused at that word, so the line is always
  complete. [The uses line and conformance](../language/core.md#the-uses-line-and-conformance) has the rules.
- A file holds one specification. `//` starts a comment, which runs to the end of the line.

The server says which features and versions it has at `GET /language` ([The REST API](rest-api.md)). The image has
`api`, `crawl`, `journey` and `auth`, the query languages `jq`, `xpath`, `regex` and `css`, and the fetcher `browser`.
A [plug-in](../glossary.md#plug-in) may add more.

## The topic and the source

The next lines are the topic and the source:

```dc
  topic "enhetsregister-updates"
  parameter since = "2026-12-01T00:00:00.000Z"

  source "https://data.brreg.no/enhetsregisteret/api" {
    header Accept = "application/json"
  }
```

- **`topic`** is the [topic](../glossary.md#topic) the run writes to. Each item the specification stores becomes a
  [position](../glossary.md#position) on that topic. The topic can read the parameters of the specification
  (`topic "observations-${station}"`), so one text can collect to one topic for each value a task gives.
  [Parameters and the topic](../language/core.md#parameters-and-the-topic) has the rules.
- **`parameter`** gives the specification a value with a default, which a task can replace. The section
  [Values](#values) tells more.
- **`source`** is the URL the requests go to. A request whose URL starts with `/` goes to the source's URL followed
  by it; any other URL is used as it is. The source's `header` lines are sent with every request to the origin of
  the source's URL, and to no other origin. [The source](../language/api.md#the-source) has the rules, and
  [Where credentials go](../language/api.md#where-credentials-go) tells which origin gets what.

dc adds a `User-Agent`, an `Accept` and an `Accept-Encoding` header where the text sets none.
[The headers dc adds](../language/api.md#the-headers-dc-adds) tells their values. Write `header Accept` when the
source wants a media type of its own.

## The first request

A function is the part of a specification that makes a request. The run starts at the first function of the text,
the start function. The smallest specification that stores something is one `get` with an `items` step:

```dc
specification ENHETER "Units of Enhetsregisteret" {
  uses api 1, jq 1
  topic "enheter"

  source "https://data.brreg.no/enhetsregisteret/api" {
    header Accept = "application/json"
  }

  get enheter "/enheter?page=0&size=20" {
    items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
      store enhet
    }
  }
}
```

- A **request function** is `get`, `post`, `put` or `delete`, its name, and its URL in quotes. The query of the URL
  is written in the URL. dc writes a value into the URL as it is and encodes nothing, so a URL that is not a valid URI
  once filled in fails at once, before anything is sent.
- **`header`** lines in a function are sent with its request only, after the source's.
- **`body text`** and **`body form`** give a `post` or a `put` its body, and `part` lines a multipart body.
- The **steps** after the request lines run on the answer: `items`, `each`, `call`, `store` and `process`.

A `post` with a JSON body, from a made-up API of an archive:

```dc
  post search "/cases/search" {
    header Content-Type = "application/json"
    body text "{\"year\": ${year}, \"status\": \"closed\"}"
    accept 200, 204
    items jq '.cases[]' key jq '.caseId' {
      store case
    }
  }
```

A string is a template, and `\"` writes a quote in it. [Requests](../language/api.md#requests) has the rules of the
request lines, and the [lexical rules](../language/core.md#lexical-rules) those of strings.

## Items, keys and what is stored

**`items split key query { ... }`** splits the answer into items. Each item gets its key from the `key` query, and
the key is the item's position on the topic. In the example each entity of the page is an item, and its organisation
number is its position.

**`store name`** directly in `items` stores the item itself under the content key `name`. One position can hold
several contents, one for each `store` with its own key, and they become one message on the topic.

- **`var name = query`** lines at the top of an `items` block read values from the item, which the steps after them
  can use. `store name with { field = value }` gives the stored item a state of its own, a set of fields written to
  its manifest ([What a position stores](#what-a-position-stores)). `data-collector-core/src/test/specs/html-list-spec.dc` shows both.
- The items of a page run at once, at most `data.collector.worker.threads` of them. They are still written to the
  topic in the order the page gives them, and the pages in the order they come.
- A page with no items ends the stream.
- A large download, one JSON array or one XML document of many items, is split as it is read, without holding it in
  memory: `items json-items` or `items xml-items`, directly in a `get`.
  `collectors/brreg/specs/enhetsregisteret-download-spec.dc` shows it.

[Steps](../language/api.md#steps) has the rules of `items`, `store` and `var`, and
[Publishing order](../language/api.md#publishing-order) the order of the stream.

## What is accepted and what is tried again

Without an `accept` line a request accepts a `200` only. Any other answer fails the attempt.

- **`accept 200, 410`** accepts each status it lists, and `accept 200..299` a range. In the example a unit that was
  removed from the register answers `410 Gone`, and its answer is stored as any other.
- **`accept 404 when xpath '/feil/kode' is "SM-001", "SM-002"`** accepts a status only when a query of the body gives
  one of the values. The Sirius collector's `collectors/sirius/specs/ske-sirius-person-spec.dc` uses it.
- **`retry while 202 every 10s`**, in a `get`, sends the request again after the wait for as long as the answer has
  that status. It is for a source that answers "not ready yet". `data-collector-core/src/test/specs/extract-job-spec.dc` waits so,
  with `retry while 404 every 1s`, for a batch to be made.

A request that fails is tried again by dc. An attempt fails when no answer comes within
`data.collector.http.request.timeout.seconds`, when the connection is refused, or when `accept` does not take the
answer. dc makes at most `data.collector.http.request.retryCount` attempts in all, then the request fails and the run
with it. A `429` or a `503` makes dc wait before the next attempt, for as long as `Retry-After` says or with a
back-off. [Configuration](configuration.md) tells the keys. [Requests](../language/api.md#requests) and
[Limits](../language/api.md#limits) have the rules.

## Paging with a feed

Most APIs give their content in pages. A **`feed`** asks for one page after another. It is a function, as a `get` is,
with three lines of its own:

```dc
  feed enheter "/enheter/?page=${page}&size=20" {
    start page = 0
    items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
      store enhet
    }
    next page = jq '.page.number' + 1
  }
```

- **`start page = 0`** gives the paging value of the first page. Its name, here `page`, is the name the URL reads:
  `${page}`. A feed whose URL does not read its paging value is refused, since every page would ask for the same URL.
- **The steps** run on each page, as in a `get`.
- **`next page = query`** reads the paging value of the next page from the page. `+ 1` adds one to a whole number.

This feed is the one of `collectors/brreg/specs/enhetsregisteret-test-spec.dc`. The same three lines page an API in each of
the usual ways:

| The source pages by | `start` | `next` |
|---|---|---|
| the number of the page | `start page = 0` | `next page = jq '.page.number' + 1` |
| the position after the last item | `start sequence = 1` | `next sequence = xpath '/hendelser/hendelse[last()]/sekvensnummer' + 1` |
| a link to the next page, used whole (the URL is `"${page}"`) | `start page = "/books?page=1"` | `next page = css 'a[rel=next]::attr(href)'` |
| a value inside the link to the next page | `start position = 1` | `next position = xpath '/feed/link[@rel="next"]/@href' \| regex '(?<=[?&]position=)[^&]*'` |
| a counter of its own | `start batch = 0` | `next batch = batch + 1` |
| a value the source gives first | `start id = get "/..." jq '...'` | `next id = jq '...' + 1` |

The rows come from `html-list-spec.dc` and `extract-job-spec.dc` of core's examples, the Brreg collector's
`enhetsregisteret-updates-spec.dc`, the server's `page-test.dc`, and the Sirius collector's `ske-sirius-person-spec.dc`.

The updates of Enhetsregisteret page by the id of an update. The first id is not known. It is the id of the first
update since a date, and **`start id = get "url" query`** asks the source for it, once, before the first page:

```dc
  feed updates "/oppdateringer/enheter?oppdateringsid=${id}&page=0&size=20" {
    start id = get "/oppdateringer/enheter?dato=${since}&page=0&size=1" jq '._embedded.oppdaterteEnheter[0]?.oppdateringsid'
    items jq '._embedded.oppdaterteEnheter[]?' key jq '.oppdateringsid' {
      store entry
    }
    next id = jq '._embedded.oppdaterteEnheter[-1]?.oppdateringsid' + 1
  }
```

Each page starts at the id after the last update of the page before it.

**A feed ends** at the first page where one of these holds:

1. its `next` gives nothing, also when the query finds nothing;
2. it has no items;
3. its `stop when` holds ([A feed that says it is done](#a-feed-that-says-it-is-done)).

The next page is asked for when the page before it is complete. The task setting `read-ahead` lets a feed ask for
pages ahead while the items of earlier pages run ([Run it as a task](#run-it-as-a-task)).
[Feeds](../language/api.md#feeds) has the rules.

## A request for each item

An entry of the updates feed says that an entity changed, and links to the entity. **`call`** makes a request for
each item, here for the entity:

```dc
    items jq '._embedded.oppdaterteEnheter[]?' key jq '.oppdateringsid' {
      store entry
      call unit(url = jq '._links.enhet.href')
    }
    ...

  get unit(url) "${url}" {
    accept 200, 410
    store unit
  }
```

- **`get unit(url)`** is a function with a parameter, `url`. A function sees its own parameters and those of the
  specification, and nothing of the function that calls it.
- **`call unit(url = query)`** gives each parameter a value, read from the item. A call gives every parameter of the
  function and no other. `call person(id)` passes a name the step sees, and `call download(file = key)` the item's
  key.
- **`store unit`** in the called function stores the answer of its own request. It stores under the position of the
  item the call came from, so the position of an update holds two contents: `entry`, the update, and `unit`, the
  entity.
- The URL `"${url}"` is the link as the source gives it. A whole URL goes where it says, and a path to the source.

**`each query { ... }`** runs its steps for each part of the item, one after the other, without making items of them.
It is for a list inside an item, as the documents of a case in the made-up archive:

```dc
    items jq '.cases[]' key jq '.caseId' {
      store case
      each jq '.documents[]' {
        call document(id = jq '.documentId')
      }
    }
  ...

  get document(id) "/documents/${id}" {
    header Accept = "application/pdf"
    retry while 202 every 10s
    store "document-${id}"
  }
```

A content key is a template, so each document of a case is stored under a key of its own. A `store` must be inside
an `items` on every path from the start function, since a stored content needs the position of an item. The check
says so when it is not ([Check a specification](#check-a-specification)). The Altinn 3 collector's
`collectors/altinn3/specs/altinn3-test-spec.dc` uses `each`. [Steps](../language/api.md#steps) has the rules of `call`
and `each`.

A **`process "name"`** step gives the answer to a processor, code that a plug-in adds to the server.
[Steps](../language/api.md#steps) tells what it is given and what it gives back.

## Queries in jq, XPath, regex and CSS

A query reads a value, or a list of items, from a document. It is the name of a
[query language](../glossary.md#query-language) and its text in single quotes: `jq '.organisasjonsnummer'`. The uses
line names each language the text uses. Choose the language by what the source answers:

| The source answers | Use | Example |
|---|---|---|
| JSON | `jq` | `items jq '._embedded.enheter[]' key jq '.organisasjonsnummer'` |
| XML, such as an Atom feed | `xpath` | `items xpath '/feed/entry' key xpath '/entry/id'` |
| HTML | `css` | `items css 'ul.books > li.book' key css 'li::attr(data-id)'` |
| a text that another query gave | `regex`, after a `\|` | `xpath '/feed/link[@rel="next"]/@href' \| regex '(?<=[?&]seq=)[^&]*'` |

- A query reads the document at hand: the answer, an item, or the part of an `each`. A query on an item starts at the
  item: in XPath its root is the element of the item (`/entry/id`), in CSS the element itself.
- **`a | b`** gives what `a` gives to `b`. `regex` reads only the text of the query before it, and gives the whole
  first match, so a lookbehind such as `(?<=[?&]seq=)` cuts out a value.
- jq gives a value with its type: a number is a number, a text a text. XPath, CSS and regex give text. A text that
  reads as a number counts as one in a `next` and in a `stop when`.
- A query that finds nothing gives nothing, except in XPath, where a query that finds nothing fails.
- **The text of a query is never a template.** A `${` in it is refused. A value of the run reaches a jq or XPath
  query through a binding, which the query reads as `$name`:

  ```dc
  call files(folderId = jq '.items[] | select(.path == $rootFolder) | .id' with { rootFolder })
  ```

- `body` alone gives the whole answer as text.

What each language reads and gives, and its mistakes, is in its document:
[`jq`](../language/jq.md#what-a-query-reads-and-gives), [`xpath`](../language/xpath.md#what-a-query-reads-and-gives),
[`regex`](../language/regex.md#what-a-query-reads-and-gives) and
[`css`](../../plugins/query-css/docs/css.md#what-a-query-reads-and-gives). [Queries](../language/api.md#queries) has the rules they
share.

## Values

A [value](../glossary.md#value) is what a URL, a header, a body, a parameter or a stored state is made of. It is one
of these, and nothing in it is run as code:

- **A string**, `"..."`, with names in it: `"/enheter?page=${page}"`. `${name}` is the value of the name.
- **A whole number**, `true` or `false`: `parameter pageSize = 50`.
- **`setting 'name'`**: the value of the key `data.collector.settings.name` of the server's configuration, as text, or nothing when the
  key is not set. It is for what is not secret: a station, a region, an account name.
- **`secret 'name'`**: the [secret](../glossary.md#secret) of that name, which the server reads from its secrets
  provider. It is for a password, a key or a token.
- **A call**, `${provider.function(argument)}`: what a function of a plug-in gives.

[Values](../language/core.md#values) has the rules, and [Values of a run](../language/api.md#values-of-a-run) the
values `api` adds, such as a query and the `+ 1` of `next`.

### Parameters and their values from the task

A `parameter` line gives a name a default. A task gives it another value with a query parameter of `PUT /tasks` of the
same name: `PUT /tasks?since=2026-12-07T00:00:00.000Z`. The value is read as the type of the default, so a parameter
whose default is a whole number takes only a whole number. The check refuses a value of a parameter the specification
does not have:

```console
$ curl -s -i -X POST -H "Authorization: Bearer $DC_TOKEN" -H 'Content-Type: text/plain; charset=utf-8' \
    --data-binary @updates.dc "$DC_URL/specifications/validate?from=2026-12-01"
```

```http
HTTP/1.1 200 OK

{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "variable.unknown-parameter",
      "address": null,
      "field": "parameters",
      "range": null,
      "line": null,
      "column": null,
      "message": "The value from is given, and the specification has no parameter of that name: it has since"
    }
  ]
}
```

A parameter cannot be named `limit`, `read-ahead`, `debug` or `previous`, which are the settings of a task
([Task settings](../language/api.md#task-settings)).

### Settings and secrets

A made-up weather API shows a setting and a secret. The station is a setting, and the API key a secret:

```dc
specification WEATHER "Observations of a weather API" {
  uses api 1, jq 1
  topic "observations-${station}"
  parameter station = setting 'weather.station'
  parameter pageSize = 50

  source "https://api.weather.example.test/v2" {
    header Accept = "application/json"
    header X-Api-Key = secret 'weather.api-key'
  }

  feed observations "/stations/${station}/observations?cursor=${cursor}&limit=${pageSize}" {
    start cursor = "0"
    items jq '.observations[]' key jq '.id' {
      store observation
    }
    next cursor = jq '.next_cursor'
    stop when jq '.remaining' = 0
  }
}
```

- The setting `weather.station` is the configuration key `data.collector.settings.weather.station`. On the server it is set as any key
  is, for example with the environment variable `DC_data.collector.settings.weather.station=SN18700` ([Configuration](configuration.md)).
  A task can also give the parameter its value, `?station=SN18700`, and then the setting is not read.
- When neither is there, the topic cannot be filled in, and `PUT /tasks` refuses the task:

  ```http
  HTTP/1.1 400 Bad Request

  {
    "message": "The name station in topic is null: a null cannot be written into a text"
  }
  ```

- The secret `weather.api-key` goes only to the origins the operator binds it to, with the key
  `data.collector.credentials.weather.api-key.origins`. A run of a specification that names a secret bound to no
  origin fails when it starts, before anything is sent. The server's log says why:

  ```
  ... ERROR WorkManager - Worker failed: java.util.concurrent.CompletionException: io.descoped.dc.api.error.RunFailedException: The secret 'weather.api-key' in source.headers[X-Api-Key][0] is bound to no origin: the operator binds a secret to the origins of the requests it may go into with data.collector.credentials.weather.api-key.origins
  ```

  [Security](security.md) tells how the operator gives the server its secrets and binds them.

A value that reads a setting, a secret or a call is secret wherever it goes: dc masks it in logs, in messages, in the
manifest and in the answer of a dry run, and never writes a secret to the topic.

### Functions of a plug-in

A provider of functions is a plug-in that gives functions to call in a value, such as a signature or a hash:
`"${sign.hmac(station)}"`. The provider is a feature, so the uses line names it: `uses api 1, jq 1, sign 1`. The image
has no provider of functions, so the check refuses the text at its uses line:

```json
{
  "severity": "ERROR",
  "code": "spec.unknown-feature",
  "address": null,
  "field": "uses[sign]",
  "range": null,
  "line": 2,
  "column": 21,
  "message": "The feature sign is not one dc has: it has api 1, crawl 1, journey 1, auth 1, css 1, jq 1, regex 1, xpath 1, browser 1"
}
```

[Functions of a deployment](../language/core.md#functions-of-a-deployment) has the rules of a call, and
[Operations](operations.md) tells how to add a plug-in to the server.

## A feed that says it is done

Some APIs tell on each page whether more pages follow, a count of pages or a flag, without leaving out the next link.
**`stop when query op query`** ends the feed at the page where the comparison holds. It is asked after the steps of
the page, so the page's items are stored.

```dc
    next cursor = jq '.next_cursor'
    stop when jq '.remaining' = 0
```

The MOVEit collector's `collectors/moveit/specs/moveit-test-spec.dc` compares two values of the page:

```dc
    next page = jq '.paging.page' + 1
    stop when jq '.paging.page' >= jq '.paging.totalPages'
```

The comparisons are `=`, `!=`, `<`, `<=`, `>` and `>=`. A number compares as a number, also when a query gives it as
text, so `"10" >= "9"` holds. `stop when` is the last line of a feed. [Feeds](../language/api.md#feeds) has the rules.

## Limits of the source

dc's [host limiter](../glossary.md#host-limiter) decides when each request is sent. It is on for every source without
a word in the text: it learns how much a host takes, and backs off when the host answers that it is busy. A
`limits` block in the source says what the owner of the source allows, and the limiter never goes past it:

```dc
  source "https://data.brreg.no/enhetsregisteret/api" {
    header Accept = "application/json"

    limits {
      at most 2 at once
      at most 5 per second
    }
  }
```

- **`at most n at once`** is the most requests to the host at one time, and **`at most n per second`** (or
  `per minute`) the most started in that time, evenly spaced.
- **`start with n at once`** is where the limiter starts a host it knows nothing of.
- **`busy when status n`** and **`blocked when status n`** name the statuses with which a source says "slow down" and
  "you are blocked", where they are not `429`.
- **`limits for "origin" { ... }`** says the same of another host the run reaches, such as a host of files.

The limits hold for every task on the host together. [Limits](../language/api.md#limits) has the rules, and
[Concepts](concepts.md) tells how the limiter works.

## What a position stores

The finished specification:

```dc
specification ENHETSREGISTERET-UPDATES "Collect the updates of Enhetsregisteret" {
  uses api 1, jq 1
  topic "enhetsregister-updates"
  parameter since = "2026-12-01T00:00:00.000Z"

  source "https://data.brreg.no/enhetsregisteret/api" {
    header Accept = "application/json"

    limits {
      at most 2 at once
      at most 5 per second
    }
  }

  feed updates "/oppdateringer/enheter?oppdateringsid=${id}&page=0&size=20" {
    start id = get "/oppdateringer/enheter?dato=${since}&page=0&size=1" jq '._embedded.oppdaterteEnheter[0]?.oppdateringsid'
    items jq '._embedded.oppdaterteEnheter[]?' key jq '.oppdateringsid' {
      store entry
      call unit(url = jq '._links.enhet.href')
    }
    next id = jq '._embedded.oppdaterteEnheter[-1]?.oppdateringsid' + 1
  }

  get unit(url) "${url}" {
    accept 200, 410
    store unit
  }
}
```

Each update becomes one message on the topic `enhetsregister-updates`, at the position of its id. The message holds:

- **the contents**, one for each `store`, by its content key: `entry`, the update as the page gave it, and `unit`, the
  answer of the entity's request. dc stores what the source gives, raw, and converts nothing. A body that came
  compressed in transit is stored decoded;
- **the manifest**, one entry for each content, with what dc knows of it.

| In the manifest's `metadata` | What it is |
|---|---|
| `topic`, `position`, `content-key` | where the content is |
| `resource-type` | `entry` for an item of a page, `document` for the answer of a called function, `page` for a page |
| `url` | the URL of the request that fetched it; for an entry the URL of its page |
| `content-type`, `content-length` | the answer's `Content-Type`, and the length of the content as stored |
| `kind`, `size`, `sha-256` | of a document or a page: its kind (`json`, `xml`, `html`, `pdf` and others), its size and its SHA-256 |
| `last-modified`, `etag`, `content-encoding` | of a document or a page, when the answer gave them |
| `final-url`, `redirects` | when dc followed redirects: the URL of the last hop and how many there were; a last hop at another origin than the request's by its origin alone (`https://files.example/****`), but in a crawl |
| `request-duration-nano-time` | how long the request took, in nanoseconds |
| `correlation-id` | always empty |

Beside its `metadata`, each entry of the manifest has `http-info`, the status and the headers of the request and of
its answer, with the values of secret headers masked. An item stored with `store ... with { ... }` has `state` too,
its fields.

**Every complete page of a feed** is written to a second topic, `<topic>-pages`, here
`enhetsregister-updates-pages`, under the content key `page`, as a record. Beside it, under the content key `mark`, is
its [page mark](../glossary.md#page-mark):

```json
{"function":"updates","values":"e3b0c44298fc1c14","page":25524906,"next":25524907}
```

It names the feed, a hash of the values of the feed's own parameters, the paging value of the page and that of the
next one; the whole mark also holds the record's kind and key, where the stream was, and the state of every feed.
The record's position holds no value: `{"layout":1,"n":1,"kind":"page","key":"034c06bdef040292"}`. A later run resumes from it ([How a run resumes](#how-a-run-resumes)).
[Positions and the content stream](../language/api.md#positions-and-the-content-stream) has the rules, and
[The body of an answer](../language/api.md#the-body-of-an-answer) tells how dc decides the kind of a document.

## Check a specification

`POST /specifications/validate` checks a specification as `PUT /tasks` does before it starts a task, and runs
nothing. Its body is the text of the specification, and its query parameters are those of a task, so it checks the
values of the parameters too:

```console
$ curl -s -i -X POST -H "Authorization: Bearer $DC_TOKEN" -H 'Content-Type: text/plain; charset=utf-8' \
    --data-binary @updates.dc "$DC_URL/specifications/validate?since=2026-12-01T00:00:00.000Z"
```

```http
HTTP/1.1 200 OK

{
  "valid": true,
  "diagnostics": []
}
```

The answer is `200` whatever the text holds. `valid` says whether a task could start, and `diagnostics` lists each
[diagnostic](../glossary.md#diagnostic): a mistake or a warning, with its code, its place in the text and a message.
With `sotre entry` written for `store entry` on line 18:

```http
HTTP/1.1 200 OK

{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "syntax.expected",
      "address": null,
      "field": null,
      "range": {
        "start": 637,
        "end": 642
      },
      "line": 18,
      "column": 7,
      "message": "expected var, a step (call, items, each, store, process) or '}', found 'sotre'"
    }
  ]
}
```

- **`severity`** is `ERROR` or `WARNING`. A text with an error cannot run. A text with warnings only is valid.
- **`code`** names the rule. Its first part is the kind of check: `syntax.` and `spec.` for the text and its uses
  line, `model.` for what the model cannot hold, `check.` for parts that do not fit together, `variable.` for names
  and values, `query.` for queries, `limits.` for limits. Each document of the language lists its codes
  ([the core's codes](../language/core.md#codes), [`api`'s codes](../language/api.md#codes)).
- **`line`** and **`column`** are the place in the text, from 1, and **`range`** its offsets, where the check knows
  them. **`address`** names the function, and **`field`** the part of it.
- A **message** never shows the text of a string or a query of the specification, since it may hold a secret.

Two more diagnostics show the other parts of an answer. The first feed of this guide, written with the URL
`"/enheter?page=0&size=20"`, does not read its paging value:

```json
{
  "severity": "ERROR",
  "code": "variable.paging-unread",
  "address": "enheter",
  "field": "url",
  "range": null,
  "line": 9,
  "column": 16,
  "message": "The URL of the feed enheter does not read its paging value page: every page would ask for the same URL; write ${page} where the page goes"
}
```

A function that no path from the start function reaches is a warning. Here a function `unused` was added at the end
of `updates.dc`:

```json
{
  "severity": "WARNING",
  "code": "check.unreachable-function",
  "address": "unused",
  "field": null,
  "range": null,
  "line": 29,
  "column": 3,
  "message": "No call path from the start function updates reaches the function unused, so it never runs"
}
```

A text that does not keep to its uses line is checked no further, so its answer lists only those mistakes, and the
others show once they are fixed. The check does not reach the source, and some things are known only when a task
starts or its run begins: whether a setting the topic reads is set, whether the server has a certificate bundle the
source names, and whether each secret is bound to an origin.
[Mistakes](../language/core.md#mistakes), [A variable that is not set](../language/api.md#a-variable-that-is-not-set),
[A wrong query](../language/api.md#a-wrong-query) and [Checks on the model](../language/api.md#checks-on-the-model)
have the rules. [The REST API](rest-api.md) has the endpoint.

## Try one page with a dry run

A [dry run](../glossary.md#dry-run) tries one function on an answer saved from the source. It sends nothing and
stores nothing, and tells what a run would do with that answer: the request, each item's position and what it would
store, the calls, the next paging value and the page mark. Save a page once, then change the text and try it again
until the page gives what it should.

Save a page of updates. Here the page holds one update, to keep the answer short:

```console
$ curl -s -o page.json -H 'Accept: application/json' \
    'https://data.brreg.no/enhetsregisteret/api/oppdateringer/enheter?oppdateringsid=25524906&page=0&size=1'
```

The body of `POST /specifications/dry-run` is one JSON object: the text of the specification, the saved answer, the
values of the specification's parameters (`parameters`, which may be left out) and the arguments of the function. A
feed takes its paging value as an argument of its name, here `id`. Without it, the feed's `start` gives it, except a
start that is a request, since a dry run has one answer only. `jq` builds the body:

```console
$ jq -n --rawfile specification updates.dc --rawfile body page.json '{
    specification: $specification,
    response: {status: 200, headers: {"Content-Type": "application/json"}, body: $body},
    arguments: {id: 25524906}
  }' > dry-run.json
$ curl -s -i -X POST -H "Authorization: Bearer $DC_TOKEN" -H 'Content-Type: application/json' \
    --data-binary @dry-run.json "$DC_URL/specifications/dry-run?function=updates"
```

```http
HTTP/1.1 200 OK

{
  "function": "updates",
  "request": {
    "method": "GET",
    "url": "https://data.brreg.no/enhetsregisteret/api/oppdateringer/enheter?oppdateringsid=25524906&page=0&size=20",
    "headers": {
      "Accept": [
        "application/json"
      ]
    },
    "auth": null,
    "defaultHeaders": {
      "User-Agent": "data-collector/<version>",
      "Accept-Encoding": "gzip, deflate"
    }
  },
  "items": [
    {
      "position": "25524906",
      "stored": [
        {
          "key": "entry",
          "resourceType": "entry",
          "contentType": "application/json",
          "size": 211,
          "sha256": "7cfdea3bef5a3ce272478f29e3721db5566e207794733e67c5e75c68c4a80d5c",
          "text": "{\"_links\":{\"enhet\":{\"href\":\"https://data.brreg.no/enhetsregisteret/api/enheter/970371087\"}},\"dato\":\"2026-12-01T00:25:11.429Z\",\"endringstype\":\"Endring\",\"oppdateringsid\":25524906,\"organisasjonsnummer\":\"970371087\"}",
          "state": {}
        }
      ],
      "calls": [
        {
          "function": "unit",
          "arguments": {
            "url": "https://data.brreg.no/enhetsregisteret/api/enheter/970371087"
          },
          "request": {
            "method": "GET",
            "url": "https://data.brreg.no/enhetsregisteret/api/enheter/970371087",
            "headers": {
              "Accept": [
                "application/json"
              ]
            },
            "auth": null,
            "defaultHeaders": {
              "User-Agent": "data-collector/<version>",
              "Accept-Encoding": "gzip, deflate"
            }
          }
        }
      ]
    }
  ],
  "calls": [],
  "next": 25524907,
  "endOfStream": false,
  "ends": false,
  "keptPage": "{\"kind\":\"page\",\"key\":\"034c06bdef040292\",\"function\":\"updates\",\"values\":\"e3b0c44298fc1c14\",\"page\":25524906,\"next\":25524907}",
  "failure": null,
  "redirect": null,
  "crawl": null,
  "limits": {
    "host": "data.brreg.no",
    "atOnce": 2,
    "spacingMillis": 200,
    "start": null,
    "busyWhen": [],
    "blockedWhen": [],
    "blockedUnderBytes": null,
    "state": {
      "host": "data.brreg.no",
      "limit": 2,
      "inFlight": 0,
      "waiting": 0,
      "spacingMillis": 18,
      "pauseMillis": 0,
      "block": null,
      "tasks": 0,
      "tasksEnded": 0,
      "ceiling": null,
      "stored": false,
      "share": null,
      "instances": 1,
      "fallback": false
    }
  },
  "diagnostics": []
}
```

- **`request`** is the request the run would send, with its URL filled in. `defaultHeaders` are the headers dc would
  add.
- **`items`** are the items of the page, in order, each with its position, what it would store and its calls. A call
  is told with the request its function would send, and is not followed.
- **`next`** is the paging value of the next page, **`ends`** whether the feed ends at this page, and **`keptPage`**
  the page mark the page would be kept under.
- **`failure`** says why the page failed, when it did.
- **`limits`** are the limits that would hold for the host if a run sent the request now: the text's, and what the
  limiter has learned of the host from earlier runs (`state`).

A called function is tried alone, with its own arguments. The function `unit` on a saved `404`, which `accept` does
not take, fails:

```console
$ jq -n --rawfile specification updates.dc '{
    specification: $specification,
    response: {status: 404, headers: {"Content-Type": "application/json"}, body: "{}"},
    arguments: {url: "https://data.brreg.no/enhetsregisteret/api/enheter/970371087"}
  }' > dry-run-404.json
$ curl -s -X POST -H "Authorization: Bearer $DC_TOKEN" -H 'Content-Type: application/json' \
    --data-binary @dry-run-404.json "$DC_URL/specifications/dry-run?function=unit" | jq '{items, calls, failure}'
{
  "items": [],
  "calls": [],
  "failure": "IllegalStateException: No response received. An unhandled error occurred: https://data.brreg.no/enhetsregisteret/api/enheter/970371087\ncaused by HttpErrorException: Error dealing with response: https://data.brreg.no/enhetsregisteret/api/enheter/970371087 [404] Not Found\nBody: 2 bytes, application/json\nRequestHeaders:[\n\tAccept: application/json\n]\nResponseHeaders:[\n\tcontent-type: application/json\n]"
}
```

A dry run runs no login, no signer, no fetcher and no `process` step, follows no redirect, reads no setting of the
server, and shows each secret as `****`. [A dry run of one page](../language/api.md#a-dry-run-of-one-page) tells
what it can and cannot do, and [The REST API](rest-api.md) has the fields of the body and the answer.

## Run it as a task

`PUT /tasks` starts a task. Its body is the text of the specification, and its query parameters are the
[task settings](../glossary.md#task-settings) and the values of the specification's parameters:

| Query parameter | Value | What it does |
|---|---|---|
| `limit` | a whole number from 1 | ends the stream early, after about that many items and pages |
| `read-ahead` | a whole number from 0 | how many positions a feed may read ahead of what is written; 0 asks for the next page when the last is complete |
| `debug` | `true` or `false` | logs each answer the run fetches, with secrets masked |
| `previous` | a topic | of a crawl only: the earlier crawl to compare with ([Crawling](crawling.md)) |
| any other name | text | the value of the specification's parameter of that name |

A setting the task does not give takes its default from the configuration (`data.collector.task.limit`,
`data.collector.task.read-ahead`, `data.collector.task.debug`). [Task settings](../language/api.md#task-settings) has
the rules.

```console
$ curl -s -i -X PUT -H "Authorization: Bearer $DC_TOKEN" -H 'Content-Type: text/plain; charset=utf-8' \
    --data-binary @updates.dc "$DC_URL/tasks?limit=5"
HTTP/1.1 201 Created

$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC_URL/tasks"
```

```http
HTTP/1.1 200 OK

[
  {
    "task-id": "01a257d7-2781-7e52-b444-5f1a202fbd5e",
    "specification-id": "ENHETSREGISTERET-UPDATES",
    "description": "Collect the updates of Enhetsregisteret"
  }
]
```

- `201 Created` says the task started. The answer has no body.
- A text the check refuses starts no task: the answer is `400` with the diagnostics, as `validate` gives them.
- A topic has one writer. While a task writes to `enhetsregister-updates`, a second `PUT` of a specification with
  that topic is answered `409 Conflict`.
- `GET /tasks` lists the tasks that run, and `DELETE /tasks/<task-id>` stops one.

[The REST API](rest-api.md) has the endpoints.

## How a run ends

A run ends in one of three ways, which the server's log and `GET /health` tell:

| Status | When |
|---|---|
| `COMPLETED` | every feed and function has ended, or the task's `limit` ended the stream |
| `FAILED` | a request failed after its attempts, a step failed, a secret was not bound, or a host blocked the run |
| `CANCELED` | the task was stopped with `DELETE /tasks/<task-id>`, or the server was stopped |

The log says it at the end of each run:

```
... INFO  WorkerService - Completed worker: [COMPLETED] 01a257d7-2781-7e52-b444-5f1a202fbd5e
... ERROR WorkerService - Completed worker: [FAILED] 01a257d8-b571-70e0-a1a9-5e3aa35031dd
```

A failed run logs its cause after it, as for the weather API in [Settings and secrets](#settings-and-secrets).

A task without a `limit` runs until its feed ends. Stop it with its task id:

```console
$ curl -s -i -X PUT -H "Authorization: Bearer $DC_TOKEN" -H 'Content-Type: text/plain; charset=utf-8' \
    --data-binary @updates.dc "$DC_URL/tasks"
HTTP/1.1 201 Created

$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC_URL/tasks" | jq .
[
  {
    "task-id": "01a257da-dd14-7b26-bdad-0550beca3d8b",
    "specification-id": "ENHETSREGISTERET-UPDATES",
    "description": "Collect the updates of Enhetsregisteret"
  }
]
$ curl -s -i -X DELETE -H "Authorization: Bearer $DC_TOKEN" "$DC_URL/tasks/01a257da-dd14-7b26-bdad-0550beca3d8b"
HTTP/1.1 200 OK
```

`GET /health` keeps the last 25 runs that ended in `worker-history`, newest first, each with its status, its topic
and the first and last position it worked through. The history is in memory, and is empty when the server starts:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC_URL/health" | jq '.["worker-history"][] | .["content-stream"] as $s
    | {status, "worker-id", topic: $s.topic, "start-position": $s["start-position"], "last-position": $s["last-position"]}'
{
  "status": "CANCELED",
  "worker-id": "01a257da-dd14-7b26-bdad-0550beca3d8b",
  "topic": "enhetsregister-updates",
  "start-position": "25524944",
  "last-position": "25524955"
}
{
  "status": "FAILED",
  "worker-id": "01a257d8-b571-70e0-a1a9-5e3aa35031dd",
  "topic": "observations-SN18700",
  "start-position": null,
  "last-position": null
}
{
  "status": "COMPLETED",
  "worker-id": "01a257d7-c322-75bd-bb68-71f253f933fc",
  "topic": "enhetsregister-updates",
  "start-position": "25524944",
  "last-position": "25524960"
}
{
  "status": "COMPLETED",
  "worker-id": "01a257d7-731e-7675-b449-ecd274be9a6b",
  "topic": "enhetsregister-updates",
  "start-position": "25524906",
  "last-position": "25524958"
}
{
  "status": "COMPLETED",
  "worker-id": "01a257d7-2781-7e52-b444-5f1a202fbd5e",
  "topic": "enhetsregister-updates",
  "start-position": "25524906",
  "last-position": "25524910"
}
```

Whatever way a run ends, what it wrote stays written, in the order of the source, and what it had not yet written is
dropped. A failed run writes nothing after the failure. [Concepts](concepts.md) tells the guarantees of the
[content stream](../glossary.md#content-stream).

## How a run resumes

A specification says nothing about where a run starts. dc decides it from the topic, and a run of the same
specification on the same topic [resumes](../glossary.md#resume) where the last one stopped:

- Each feed starts from its last page mark, which the last record of `<topic>-pages` holds: from the page after its
  last complete page, or from that page itself when the feed ended there, to see whether the source has grown. A feed
  with no page mark, or with other values, starts from its `start`.
- A position the topic already has is never written again. Each `items` step, a list or a feed, resumes by its own
  records, so a run that asks for a page again writes only the items it has not written, and a list or a feed that
  ended writes only what the source gained ([what the stream guarantees](concepts.md#what-the-stream-guarantees)),
  wherever the source puts it. A page or a list of more than 10,000 entries is the exception: read again, it writes
  only its entries after the last one it ended at
  ([pages, page marks and resume](concepts.md#pages-page-marks-and-resume)).
- A page the task's `limit` cut is not complete, and is not kept.

The health above shows it, read from the bottom up. The tasks of `updates.dc` in this guide ran four times on one
topic, each page 20 updates long:

1. With `limit=5`, the run wrote the updates 25524906 to 25524910. The limit cut the first page, so no page was kept.
2. With `limit=30`, the run asked for the first page again, wrote only the updates after 25524910, and kept the first
   page. The limit cut the second page.
3. With `limit=10`, the run started at 25524944, the page after the kept one.
4. Without a limit, the run started at 25524944 again, since the third run kept no page, until it was stopped.

Each feed resumes by its own page mark, so a specification with two feeds resumes each where it was.
[Resuming](../language/api.md#resuming) has the rules, and [Concepts](concepts.md) tells what the stream guarantees
across runs.

## Further examples

Each file of core's examples, `data-collector-core/src/test/specs`, is a specification against a made-up source
that the build of dc checks and runs. Those for an API:

| File | Shows |
|---|---|
| `html-list-spec.dc` | an HTML list read with CSS, `var` lines and the state of a `store`, and limits |
| `extract-job-spec.dc` | a journey by requests that starts a job once and hands its id over to a feed, `retry while`, a feed with a counter of its own, and an item's key given to a call |
| `changed-records-spec.dc` | the records changed since the pass before started, carried from pass to pass |

The [collectors](../../collectors/README.md) hold the specifications of one source each, with its recordings or a
simulator of it:

| File | Shows |
|---|---|
| `brreg/specs/enhetsregisteret-test-spec.dc` | a JSON feed paged by the number of the page |
| `brreg/specs/enhetsregisteret-updates-spec.dc` | a feed whose start is a request, and a call for each item |
| `brreg/specs/enhetsregisteret-download-spec.dc` | one large JSON array split as it is read, with `json-items` |
| `graph/specs/drive-delta-spec.dc` | the changes of a drive by its delta link, carried from pass to pass, and `restart when status 410` |
| `freg/specs/ske-freg-playground-spec.dc` | an XML feed paged by a value in its next link, with XPath and regex |
| `sirius/specs/ske-sirius-person-spec.dc` | a parameter in the topic and the source, and `accept ... when` |
| `moveit/specs/moveit-test-spec.dc` | a login, a setting and a secret, a binding of a query, and `stop when` |
| `confluence/specs/confluence-spec.dc` | an `oauth` login with a client secret, feeds paged by a next link, a time filter in the split by a time each feed carries from its pass before, six feeds in one topic, a detail request and a download called from each item, and an `each` that decides whether to download |
| `altinn3/specs/altinn3-test-spec.dc` | `oauth` logins, `each`, and a content key made of a value |

The specifications with a login are told in [Logins](logins.md), and `site-crawl-spec.dc` in
[Crawling](crawling.md).
