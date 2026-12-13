---
title: "Writing a specification"
description: "How to write a specification for an API step by step, check it, try one page and run it as a task."
order: 3
section: Write
---

# Writing a specification

This document tells how to write a [specification](../glossary.md#specification) that collects from an API, one step
at a time: the request, the items of an answer, paging, the requests made for each item, queries, values, the end of
a feed, what a feed carries to its next pass, a job the source runs first and the limits of the source. Then it tells
how to colour a text in VS Code, check it, try it on one saved page, run it as a [task](../glossary.md#task), and what
happens when a run ends and when the next one resumes. It is for people who write specifications and run them on the
server.

The guide shows how. The rules of each word are in the documents of the language, and every section links to its
rule: [the core](../language/core.md), [`api`](../language/api.md), [`journey`](../language/journey.md) and the
query languages [`jq`](../language/jq.md), [`xpath`](../language/xpath.md), [`regex`](../language/regex.md) and
[`css`](../../plugins/query-css/docs/css.md). A crawl of a web site is told in [Crawling](crawling.md), a login in
[Logins](logins.md), and a product that a plug-in's connector walks, in
[Collecting with a connector](connectors.md). A specification can also start as a draft that dc writes from an API
document ([Drafting from an API document](drafts.md)).

## About the examples

The guide builds one specification for the public API of Enhetsregisteret, the Norwegian register of legal entities.
It collects the updates of the register since a date, and for each update the entity it is about. It is drawn from
`collectors/brreg/specs/enhetsregisteret-updates-spec.dc` of the Brreg collector, with limits added. The build of dc
reads, checks and runs every specification of core's examples (`data-collector-core/src/test/specs`) and of the
collectors, so those files are correct; the guide links to them where they show more. The other specifications in
the guide are for APIs that are not public, and are marked so.

Every specification shown was checked with the server's `POST /specifications/validate`, and every command was run
against the server's image, started as [Getting started](getting-started.md) tells. The commands send the server's
bearer token from `DC_TOKEN` and reach the server at `DC_URL`:

```sh
export DC_TOKEN="$(cat data-collector-server/local/secrets/bearer-token)"
export DC_URL=http://localhost:9990
```

An answer is shown as its status line and its body, without the other headers. The server sends JSON formatted with a
space before each colon; here it is shown in the usual form, with the fields in the order the server sent them. Where
the server names its own version, the answer shows `<version>`.

## The specification and its uses line

A specification is a text. Its first word is `specification`, then its id, its name in quotes, and a block in braces:

```dc
specification ENHETSREGISTERET-UPDATES "Collect the updates of Enhetsregisteret" {
  uses api 1, jq 1
  topic "enhetsregister-updates"
  ...
}
```

- The **id** names the specification in the server's answers and logs. It is a name: it starts with a letter or `_`,
  followed by letters, digits, `_` and `-`.
- The **[uses line](../glossary.md#uses-line)** comes first in the block. It names each
  [feature](../glossary.md#feature) of the language the text uses, with its version. `api 1` is the feature of
  collecting from an API, which the other features build on, and every specification names it. `jq 1` is the query
  language the text reads JSON with. A text that uses a word of a feature its uses line does not name is refused at
  that word, so the line is always complete.
  [The uses line and conformance](../language/core.md#the-uses-line-and-conformance) has the rules.
- A file holds one specification. `//` starts a comment, which runs to the end of the line.

The server says which features and versions it has at `GET /language` ([The REST API](rest-api.md#the-language)).
The image has `api`, `crawl`, `journey` and `auth`, the query languages `jq`, `xpath`, `regex` and `css`, the fetcher
`browser` and the connector `sharepoint`. A [plug-in](../glossary.md#plug-in) may add more.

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

dc adds a `User-Agent`, an `Accept` and an `Accept-Encoding` header where the text sets none, and an
`Accept-Language` when the operator sets one. [The headers dc adds](../language/api.md#the-headers-dc-adds) tells
their values. Write `header Accept` when the source wants a media type of its own.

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
  its manifest ([What a position stores](#what-a-position-stores)).
  `data-collector-core/src/test/specs/html-list-spec.dc` shows both.
- The items of a page run at once, at most `data.collector.worker.threads` of them. They are still written to the
  topic in the order the page gives them, and the pages in the order they come.
- An answer without items runs no item, and the steps of its function after `items` do not run. In a feed, a page
  without items ends the feed.
- A large download, one JSON array or one XML document of many items, is split as it is read, without holding it in
  memory: `items json-items` or `items xml-items`, directly in a request or a feed.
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
  that status. It is for a source that answers "not ready yet". `data-collector-core/src/test/specs/extract-job-spec.dc`
  waits so, with `retry while 404 every 1s`, for a batch to be made.

A request that fails is tried again by dc. An attempt fails when no answer comes within
`data.collector.http.request-timeout`, when the connection is refused, or when `accept` does not take the
answer. dc makes at most `data.collector.http.attempts` attempts in all, then the request fails and the run
with it. A `429` or a `503` makes dc wait before the next attempt, for as long as `Retry-After` says or with a
back-off. [Configuration](configuration.md#the-http-client) tells the keys. [Requests](../language/api.md#requests)
and [Limits](../language/api.md#limits) have the rules.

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

This feed is the one of `collectors/brreg/specs/enhetsregisteret-test-spec.dc`. The same three lines page an API in
each of the usual ways:

| The source pages by | `start` | `next` |
|---|---|---|
| the number of the page | `start page = 0` | `next page = jq '.page.number' + 1` |
| the position after the last item | `start sequence = 1` | `next sequence = xpath '/hendelser/hendelse[last()]/sekvensnummer' + 1` |
| a link to the next page, used whole (the URL is `"${page}"`) | `start page = "/books?page=1"` | `next page = css 'a[rel=next]::attr(href)'` |
| a value inside the link to the next page | `start position = 1` | `next position = xpath '/feed/link[@rel="next"]/@href' \| regex '(?<=[?&]position=)[^&]*'` |
| a counter of its own | `start batch = 0` | `next batch = batch + 1` |
| a value the source gives first | `start id = get "/..." jq '...'` | `next id = jq '...' + 1` |

The rows come from `html-list-spec.dc` and `extract-job-spec.dc` of core's examples, the Brreg collector's
`enhetsregisteret-updates-spec.dc`, the server's `page-test.dc`, and the Sirius collector's
`ske-sirius-person-spec.dc`.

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

A **`process "name"`** step gives the answer to a [processor](../glossary.md#processor), code that a plug-in adds to
the server. The image has none. [Steps](../language/api.md#steps) tells what a processor is given and what it gives
back.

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
[`css`](../../plugins/query-css/docs/css.md#what-a-query-reads-and-gives). [Queries](../language/api.md#queries) has
the rules they share.

## Values

A [value](../glossary.md#value) is what a URL, a header, a body, a parameter or a stored state is made of. It is one
of these, and nothing in it is run as code:

- **A string**, `"..."`, with names in it: `"/enheter?page=${page}"`. `${name}` is the value of the name.
- **A whole number**, `true` or `false`: `parameter pageSize = 50`.
- **`setting 'name'`**: the value of the key `data.collector.settings.name` of the server's configuration, as text, or
  nothing when the key is not set. It is for what is not secret: a station, a region, an account name.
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

A parameter cannot be named `key`, the key of an item, nor `limit`, `read-ahead`, `debug` or `previous`, which are
the settings of a task ([Task settings](../language/api.md#task-settings)).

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

- The setting `weather.station` is the configuration key `data.collector.settings.weather.station`. On the server it
  is set as any key is, for example with the environment variable `DC_data.collector.settings.weather.station=SN18700`
  ([Values a specification reads](configuration.md#values-a-specification-reads)). A task can also give the parameter
  its value, `?station=SN18700`, and then the setting is not read.
- When neither is there, the topic cannot be filled in, and `PUT /tasks` refuses the task:

  ```http
  HTTP/1.1 400 Bad Request

  {
    "message": "The name station in topic is null: a null cannot be written into a text"
  }
  ```

- The secret `weather.api-key` goes only to the origins the operator binds it to, with the key
  `data.collector.credentials.weather.api-key.origins`. A run of a specification that names a secret bound to no
  origin fails when it starts, before anything is sent. `PUT /tasks?station=SN18700` starts the task, and the server's
  log says why its run failed (here cut where `...` stands):

  ```
  ... ERROR WorkManager - Worker failed: ... The secret 'weather.api-key' in source.headers[X-Api-Key][0] is bound to no origin: the operator binds a secret to the origins of the requests it may go into with data.collector.credentials.weather.api-key.origins
  ```

  [Secrets in a specification](security.md#secrets-in-a-specification) tells how the operator gives the server its
  secrets and binds them.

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
  "message": "The feature sign is not one dc has: it has api 1, crawl 1, journey 1, auth 1, css 1, jq 1, regex 1, xpath 1, browser 1, sharepoint 1"
}
```

[Functions of a deployment](../language/core.md#functions-of-a-deployment) has the rules of a call, and
[Adding plug-ins](operations.md#adding-plug-ins) tells how to add a plug-in to the server.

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
text, so `"10" >= "9"` holds. `stop when` stands after `next`, and the lines `carry` and `restart when status` of the
next sections after it. [Feeds](../language/api.md#feeds) has the rules.

## Carried values for the next pass

A feed that ends has made one [pass](../glossary.md#pass) over the source. A later run of the same specification on
the same topic asks the feed's last page again, to see whether the source grew
([How a run resumes](#how-a-run-resumes)). That suits a source whose last page grows, as the updates of
Enhetsregisteret. Many APIs give instead, on the last page, a link or a time to ask for what changed since.
**`carry`** keeps such a value when a pass ends, and the next pass starts from it: a
[carried value](../glossary.md#carried-value).

Microsoft Graph gives a delta link on the last page of the changes of a drive. The Graph collector's
`collectors/graph/specs/drive-delta-spec.dc` carries it:

```dc
  feed changes "${link}" {
    start link = "https://graph.microsoft.com/v1.0/drives/${drive}/root/delta"
    items jq '.value[]' key jq '.id + "@" + (.eTag // "deleted")' {
      store item
    }
    next link = jq '."@odata.nextLink"'
    carry link = jq '."@odata.deltaLink"'
    restart when status 410
  }
```

- **`carry link = query`** reads the value on the page where the pass ends: where `next` gives nothing, where
  `stop when` holds, or where the page has no items. dc keeps it in the page topic once every entry of the pass is
  written.
- The name is the feed's paging value or a parameter of the specification. A carried paging value is the first page
  of the next pass, and `start` is not asked. A carried parameter is seen by the feed in the parameter's place in the
  next pass.
- A query that finds nothing on the last page fails the run (`carry.missing`), so the next run reads that page again.
- A value the task gives the parameter wins over the carried value for that run. `PUT /tasks?since=...` runs a window
  again.
- A carried value is stored, so it is never secret. A parameter whose default reads a secret, a setting or a call
  cannot be carried (`check.carry-secret`).

The key of an item holds its version (`.id + "@" + (.eTag // "deleted")`), since a position the topic already has is
never written again. A changed item is then a new position, and a removed one too.

A source that lists what changed since a time needs the next pass to ask from when the pass before started.
**`carry name = started`** carries that time. Core's `data-collector-core/src/test/specs/changed-records-spec.dc`:

```dc
  parameter since = "2026-12-01T00:00:00Z"
  ...

  feed changed "/records?changed-since=${since}&page=${page}" {
    start page = 1
    items jq '.records[]' key jq '.id + "@" + (.version | tostring)' {
      store record
    }
    next page = jq '.nextPage'
    carry since = started minus 10m as "uuuu-MM-dd'T'HH:mm:ss'Z'" in "UTC"
  }
```

- `started` is the time the pass started, by the server's clock. The first pass asks from the default of `since`.
- `minus 10m` takes an overlap off the time, for a change the source shows late. The next pass skips the positions
  the pass before listed in the overlap, so they are not written twice.
- `as "pattern"` writes the time with the letters of a date pattern, `uuuu-MM-dd'T'HH:mm:ssxxx` when it is left out,
  and `in "zone"` in a time zone, `UTC` when it is left out. The pattern must give text of one width, so that two
  times compare as text as they compare as times (`check.carry-pattern`). Write the default of the parameter in the
  same pattern.

[Carried values](../language/api.md#carried-values) and [A carried time](../language/api.md#a-carried-time) have the
rules.

## When the source starts over

A source may no longer have what an earlier pass left: a delta link expires, and Microsoft Graph answers `410 Gone`.
**`restart when status 410`** names such refusals, as in the feed above. When the source refuses with one of them,
the feed starts a new pass instead of failing the run:

- It holds only for the first request of a pass that starts from what an earlier pass left: a carried value, the last
  page of a pass that ended, asked again, or the page a stopped pass goes on from. Any other request refused so fails
  as any refusal does.
- The new pass starts from the feed's `start`, without carried values. When a pass that goes on was refused at a later
  page, the new pass starts where that pass started, with the values it carried. Either way it skips every position
  the refused pass wrote.
- The statuses are a `4xx` or a `5xx`, each once. A `401`, a `429` and a `503` are refused (`check.restart-status`),
  since dc answers them itself: a `401` runs the login again, and a `429` or a `503` makes dc wait and ask again.
- A second refusal in the same run fails it.

The record of the new pass in the page topic says `"from":"restart"` and the status, so a reader sees where the
source started over. [Starting over](../language/api.md#starting-over) has the rules.

## A journey by requests for a job the source runs first

Some APIs make what they give in a job: a client starts the job, waits until it is done, and then reads what it
made. A [journey](../glossary.md#journey) by requests does the first two parts in order, and hands the job over to the
functions that read it. It is a function of the feature `journey`, so the uses line names `journey 1`. A made-up
register of customers:

```dc
specification ACME-EXTRACT "Collect Acme's customer register through an extract job" {
  uses api 1, journey 1, jq 1
  topic "acme-customers"
  parameter fromChange = 0

  source "https://api.acme.example.test" {
    header Accept = "application/json"
  }

  journey create-job {
    post "/v1/extracts?from-change=${fromChange}" {
      accept 201
      next jobId = jq '.jobId'
    }
    get "/v1/extracts/${jobId}" {
      next batches = jq '.batches'
      wait for jq '.status' = jq '"done"' every 10s up to 30m
    }
    restart when status 404, 410
    call batches(jobId, batches)
  }

  feed batches(jobId, batches) "/v1/extracts/${jobId}/batches/${batch}" {
    start batch = 0
    items jq '.customers[]' key jq '.id' {
      store customer
    }
    next batch = batch + 1
    stop when jq '$batch + 1' with { batch } = batches
  }
}
```

- **`journey create-job { ... }`** has a name and no URL. Its block holds its requests, then its steps. Each request
  is `get`, `post`, `put` or `delete`, its URL and a block, without a name. The requests are sent one at a time, in
  order, each as a request of a function is sent: with the source's headers, through the limits of its host.
- **`next jobId = jq '.jobId'`** reads a value of the journey from the answer. The requests after it and the steps of
  the journey see it by its name. Such a value never reads a secret, a setting or a call (`journey.secret`).
- **`wait for left = right every 10s up to 30m`** sends the request again every 10 seconds until the two values of its
  answer compare as the sign says, as `stop when` compares. A text is written as a query, `jq '"done"'`, which gives
  the text `done`. When the answer still does not match and the next look would start past 30 minutes, the run fails
  (`journey.timeout`). Only a `get` waits (`journey.wait-method`), since a `post` sent again would start another job.
- **The steps after the requests**, here `call batches(jobId, batches)`, run on the answer to the last request and
  see the journey's values. This is the [hand-over](../glossary.md#hand-over), and the feed reads the batches of the
  job. The batches count from 0, so the feed stops on the batch whose number plus one is `batches`. The sum is written
  in jq, with a binding.

The journey keeps what it has done in the page topic. A run that stops after the job was made goes on with that job
in the next run, and makes no new one, when the run has the same values of the parameters its requests read. Other
values, such as another `fromChange`, start a new job. Once its steps have ended, the next run starts a new job.
**`restart when status 404, 410`** says with which statuses the source refuses a job an earlier run left, such as one
that expired. The journey then starts over at its first request, once in a run.
[A journey by requests](../language/journey.md#a-journey-by-requests) and
[A later run](../language/journey.md#a-later-run) have the rules. Core's
`data-collector-core/src/test/specs/extract-job-spec.dc` starts a job with a journey, and its feed waits for each
batch with `retry while`.

A [dry run](#try-one-page-with-a-dry-run) tries no journey, since a journey reads one answer after another. It tries
the function the journey hands over to, with the journey's values as its arguments. A saved batch of two customers,
tried as batch 2 of 3:

```console
$ jq -n --rawfile specification journey.dc '{
    specification: $specification,
    response: {status: 200, headers: {"Content-Type": "application/json"},
      body: "{\"customers\":[{\"id\":\"c1\"},{\"id\":\"c2\"}]}"},
    arguments: {jobId: "j1", batches: 3, batch: 2}
  }' > db.json
$ curl -s -X POST -H "Authorization: Bearer $DC_TOKEN" -H 'Content-Type: application/json' \
    --data-binary @db.json "$DC_URL/specifications/dry-run?function=batches" \
    | jq '{request: .request.url, items: [.items[].position], next, ends, keptPage, failure}'
{
  "request": "https://api.acme.example.test/v1/extracts/j1/batches/2",
  "items": [
    "c1",
    "c2"
  ],
  "next": 3,
  "ends": true,
  "keptPage": "{\"kind\":\"page\",\"key\":\"e448afba443b0dc0\",\"function\":\"batches\",\"values\":\"956dd6c9fdc3ea02\",\"page\":2,\"next\":null}",
  "failure": null
}
```

The feed ends at batch 2, as `stop when` says.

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
  "you are blocked". dc reads `429` and `503` as busy already, and reads `401`, `404` and `410` itself, so neither line
  names them ([A busy source](../language/api.md#a-busy-source)).
- **`budget n per 1h`** and **`cost n`** lines say a quota: so many units in a window, and what a request costs. A
  request waits until the units of the budget allow it ([Budgets and costs](../language/api.md#budgets-and-costs)).
- **`limits for "origin" { ... }`** says the same of another host the run reaches, such as a host of files.

The limits hold for every task on the host together, and the strictest of the running tasks holds.
[Limits](../language/api.md#limits) has the rules, and [Limits per host](concepts.md#limits-per-host) tells how the
limiter works.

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
- **the manifest**, one entry for each content, with what dc knows of it. The entry of `unit` at the position
  `25524906`, with the headers of its `http-info` left out:

```json
{
  "metadata": {
    "resource-type": "document",
    "correlation-id": "",
    "url": "https://data.brreg.no/enhetsregisteret/api/enheter/970371087",
    "topic": "enhetsregister-updates",
    "position": "25524906",
    "content-key": "unit",
    "content-type": "application/json",
    "content-length": 1537,
    "request-duration-nano-time": 189219834,
    "kind": "json",
    "size": 1537,
    "sha-256": "3fb3cf0a0b078045f6b31b6e897a63d800e508283662549c33aff2ae3f865246"
  },
  "http-info": {
    "statusCode": 200,
    "request-headers": {},
    "response-headers": {}
  }
}
```

| In the manifest's `metadata` | What it is |
|---|---|
| `topic`, `position`, `content-key` | where the content is |
| `resource-type` | `entry` for an item of a page, `document` for the answer of a called function, `page` for a page, `record` for a record dc writes of its own |
| `url` | the URL of the request that fetched it; for an entry the URL of its page |
| `content-type`, `content-length` | the answer's `Content-Type`, and the length of the content as stored |
| `kind`, `size`, `sha-256` | of a document or a page: its kind (`json`, `xml`, `html`, `pdf` and others), its size and its SHA-256 |
| `last-modified`, `etag`, `content-encoding` | of a document or a page, when the answer gave them |
| `final-url`, `redirects` | when dc followed redirects: the URL of the last hop and how many there were; a last hop at another origin than the request's by its origin alone (`https://files.example/****`), but in a crawl |
| `request-duration-nano-time` | how long the request took, in nanoseconds |
| `correlation-id` | always empty |

Beside its `metadata`, each entry of the manifest has `http-info`, the status and the headers of the request and of
its answer, with the values of secret headers masked. A content that a fetcher of a plug-in fetched has `fetch-info`
in its place. An item stored with `store ... with { ... }` has `state` too, its fields.

**Every complete page of a feed** is written to a second topic, `<topic>-pages`, here
`enhetsregister-updates-pages`, under the content key `page`, as a record. Beside it, under the content key `mark`, is
its [page mark](../glossary.md#page-mark). The mark of the first page of the updates, with its state left out:

```json
{"layout":1,"kind":"page","key":"034c06bdef040292","streamAt":{"after":null,"count":20},"function":"updates","values":"e3b0c44298fc1c14","page":25524906,"next":25524944,"last":"25524943"}
```

It names the feed, a hash of the values of the feed's own parameters, the paging value of the page and that of the
next one. The page topic also has a `pass` record before the first entry of a pass and an `end` record after its
last. A record's position holds no value: this page's is `{"layout":1,"n":2,"kind":"page","key":"034c06bdef040292"}`,
after the `pass` record at `n` 1. A later run resumes from these records
([How a run resumes](#how-a-run-resumes)).
[Pages, page marks and resume](concepts.md#pages-page-marks-and-resume) tells every field of a record, and
[The body of an answer](../language/api.md#the-body-of-an-answer) how dc decides the kind of a document.

## Editing in VS Code

The repository has an extension of VS Code for the specification language, in `editors/vscode`. It colours files
that end in `.dc`, and Markdown code blocks named `dc` or `dcl`: the words of each feature, the names of functions
and features, strings with their `${...}` placeholders, queries with the name of their language, numbers, durations
and comments. It colours the words of the plug-ins the image ships too: a `css` query, the options of the fetcher
`browser` and the words of the connector `sharepoint`. It sets `//` as the comment of a line, and closes brackets and
quotes as they are typed.

It only colours. Its colours come from patterns of a line, not from the grammar of the language, so it shows no
mistake. Check a text with the server ([Check a specification](#check-a-specification)).

The extension is on neither the Visual Studio Marketplace nor Open VSX until dc's first release. Every build of CI
makes it as the file `dc-language-0.0.0.vsix`, and CI runs on `master` every night. Install it so:

1. Open a run of the workflow
   [CI](https://github.com/descoped/data-collector-project/actions/workflows/ci.yml) on `master`, and download the
   artifact `dc-language-0.0.0.vsix` at the bottom of its page. The download is the file itself, not a zip. CI keeps
   it for 7 days. `gh run download` unpacks it into a folder, so download it from the page.
2. Install it from a shell, or in VS Code under *Extensions*, the menu `...`, *Install from VSIX...*. `--force`
   replaces a build installed before, which has the same version:

   ```sh
   code --install-extension dc-language-0.0.0.vsix --force
   ```

It needs VS Code 1.100 or later. It can also be built from a checkout and installed in one step, with Node, pnpm
and `just`, from the root of the repository:

```sh
just vscode-install      # build it and install it, over the build installed before
just vscode-uninstall    # remove it
```

A plug-in of another author colours its words with an extension of its own, beside this one
([the extension's README](../../editors/vscode/README.md)).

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
  and values, `query.` for queries, `limits.` for limits, and a feature's own, such as `journey.`. Each document of the
  language lists its codes ([the core's codes](../language/core.md#codes), [`api`'s codes](../language/api.md#codes)).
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

The lines of a feed stand in one order: the request lines (such as `header`, `accept` and `retry while`), `start`,
the steps, `next`, `stop when`, `carry`, `restart when status`. A line out of its place is `syntax.out-of-order`, as
a `carry` after `restart when status`:

```json
{
  "severity": "ERROR",
  "code": "syntax.out-of-order",
  "address": null,
  "field": null,
  "range": {
    "start": 507,
    "end": 512
  },
  "line": 17,
  "column": 5,
  "message": "'carry' belongs before the restart line of the feed"
}
```

A text that does not keep to its uses line is checked no further, so its answer lists only those mistakes, and the
others show once they are fixed. The check does not reach the source, and some things are known only when a task
starts or its run begins: whether a setting the topic reads is set, whether the server has a certificate bundle the
source names, and whether each secret is bound to an origin.
[Mistakes](../language/core.md#mistakes), [A variable that is not set](../language/api.md#a-variable-that-is-not-set),
[A wrong query](../language/api.md#a-wrong-query) and [Checks on the model](../language/api.md#checks-on-the-model)
have the rules. [Check a specification](rest-api.md#check-a-specification) has the endpoint.

The image also checks a file without a server, as the server would, and runs nothing. It prints `valid`, or each
diagnostic on a line of its own and ends with the exit code 1:

```console
$ docker run --rm --volume "$PWD/updates.dc:/spec.dc:ro" --entrypoint java data-collector:dev @/opt/dc/check.args /spec.dc
/spec.dc: valid
$ docker run --rm --volume "$PWD/typo.dc:/spec.dc:ro" --entrypoint java data-collector:dev @/opt/dc/check.args /spec.dc
/spec.dc: ERROR syntax.expected (specification) [637-642] at /spec.dc:18:7: expected var, a step (call, items, each, store, process) or '}', found 'sotre'
```

[Checking a specification file](operations.md#checking-a-specification-file) tells more.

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
    "start": 2,
    "busyWhen": [],
    "blockedWhen": [],
    "blockedUnderBytes": null,
    "cost": null,
    "state": null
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
- **`limits`** are the limits that would hold for the host if a run sent the request now: the text's, where the
  limiter would start the host (`start`), the units a request would cost when the host has a budget (`cost`), and
  what the limiter holds for the host now (`state`). Here the server had sent nothing to the host yet, so `state` is
  `null`.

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
  "failure": "... https://data.brreg.no/enhetsregisteret/api/enheter/970371087 [404] Not Found ..."
}
```

A dry run tries a request function, one page of a feed or one entry of a crawl. It tries no journey and no connector,
and refuses a function with a `process` step. It runs no login, no signer and no fetcher, follows no redirect, reads
no setting of the server, and shows each secret as `****`.
[A dry run of one page](../language/api.md#a-dry-run-of-one-page) tells what it can and cannot do, and
[Try one page](rest-api.md#try-one-page) has the fields of the body and the answer.

## Run it as a task

`PUT /tasks` starts a task. Its body is the text of the specification, and its query parameters are the
[task settings](../glossary.md#task-settings) and the values of the specification's parameters:

| Query parameter | Value | What it does |
|---|---|---|
| `limit` | a whole number from 1 | ends the stream early, after about that many entries |
| `read-ahead` | a whole number from 0 | how many positions a feed may read ahead of what is written; 0 asks for the next page when the last is complete |
| `debug` | `true` or `false` | logs each answer the run fetches, with secrets masked |
| `previous` | a topic | of a crawl only: the earlier crawl to compare with ([Crawling](crawling.md)) |
| any other name | text | the value of the specification's parameter of that name |

A setting the task does not give takes its default from the configuration (`data.collector.task.limit`,
`data.collector.task.read-ahead`, `data.collector.task.debug`; [Tasks](configuration.md#tasks)).
[Task settings](../language/api.md#task-settings) has the rules.

```console
$ curl -s -i -X PUT -H "Authorization: Bearer $DC_TOKEN" -H 'Content-Type: text/plain; charset=utf-8' \
    --data-binary @updates.dc "$DC_URL/tasks?limit=5"
HTTP/1.1 201 Created

$ curl -s -i -X PUT -H "Authorization: Bearer $DC_TOKEN" -H 'Content-Type: text/plain; charset=utf-8' \
    --data-binary @updates.dc "$DC_URL/tasks?limit=5"
HTTP/1.1 409 Conflict
```

- `201 Created` says the task started. The answer has no body.
- A text the check refuses starts no task: the answer is `400` with the diagnostics, as `validate` gives them. A task
  setting with a wrong value is `400` too, with a message such as `The setting limit takes a whole number from 1`.
- A topic has one writer. While a task writes to `enhetsregister-updates`, a second `PUT` of a specification with
  that topic is answered `409 Conflict`, with no body. The server's log says why.
- `GET /tasks` lists the tasks that run, and `DELETE /tasks/<task-id>` stops one
  ([How a run ends](#how-a-run-ends)).

[Tasks](rest-api.md#tasks) has the endpoints.

## How a run ends

A run ends in one of three ways, which the server's log and `GET /health` tell:

| Status | When |
|---|---|
| `COMPLETED` | every feed and function has ended, or the task's `limit` ended the stream |
| `FAILED` | a request failed after its attempts, a step failed, a secret was not bound, a host blocked the run, or the content store refused a write |
| `CANCELED` | the task was stopped with `DELETE /tasks/<task-id>`, or the server was stopped |

The log says it at the end of each run:

```
... INFO  WorkerService - Completed worker: [COMPLETED] 01a26d17-518f-7336-b46a-806337b798d1
... ERROR WorkerService - Completed worker: [FAILED] 01a26d17-59af-76d0-aeda-7ce5e0bac5be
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
    "task-id": "01a26d17-79e0-7262-81f8-e22607e979f6",
    "specification-id": "ENHETSREGISTERET-UPDATES",
    "description": "Collect the updates of Enhetsregisteret"
  }
]
$ curl -s -i -X DELETE -H "Authorization: Bearer $DC_TOKEN" "$DC_URL/tasks/01a26d17-79e0-7262-81f8-e22607e979f6"
HTTP/1.1 200 OK
```

Not finished: a stopped run is logged at the level ERROR, `Completed worker: [CANCELED]`, and then as
`Worker failed`, with a stack trace, as a failure is.

`GET /health` keeps the last 25 runs that ended in `worker-history`, newest first, each with its status, its topic
and the first and last position it worked through. The history is in memory, and is empty when the server starts:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC_URL/health" \
    | jq '.["worker-history"][] | .["content-stream"] as $s
    | {status, "worker-id", topic: $s.topic,
       "start-position": $s["start-position"], "last-position": $s["last-position"]}'
{
  "status": "CANCELED",
  "worker-id": "01a26d17-79e0-7262-81f8-e22607e979f6",
  "topic": "enhetsregister-updates",
  "start-position": "25524944",
  "last-position": "25524996"
}
{
  "status": "COMPLETED",
  "worker-id": "01a26d17-75d5-706e-a63e-23f6eb9070b7",
  "topic": "enhetsregister-updates",
  "start-position": "25524944",
  "last-position": "25524960"
}
{
  "status": "COMPLETED",
  "worker-id": "01a26d17-5dbb-7131-b8d3-06e82ff3fe5c",
  "topic": "enhetsregister-updates",
  "start-position": "25524906",
  "last-position": "25524958"
}
{
  "status": "FAILED",
  "worker-id": "01a26d17-59af-76d0-aeda-7ce5e0bac5be",
  "topic": "observations-SN18700",
  "start-position": null,
  "last-position": null
}
{
  "status": "COMPLETED",
  "worker-id": "01a26d17-518f-7336-b46a-806337b798d1",
  "topic": "enhetsregister-updates",
  "start-position": "25524906",
  "last-position": "25524910"
}
```

Whatever way a run ends, what it wrote stays written, in the order of the source, and what it had not yet written is
dropped. A failed run writes nothing after the failure.
[What the stream guarantees](concepts.md#what-the-stream-guarantees) tells the guarantees of the
[content stream](../glossary.md#content-stream).

## How a run resumes

A specification says nothing about where a run starts. dc decides it from the topic, and a run of the same
specification on the same topic [resumes](../glossary.md#resume) where the last one stopped. Each `items` step, a list
or a feed, resumes by its own records in `<topic>-pages`:

- A feed starts from the page after its last complete page, or from that page itself when the feed ended there, to
  see whether the source has grown. A feed that carried a value starts its next pass from it
  ([Carried values for the next pass](#carried-values-for-the-next-pass)). A feed with no page mark, or with other
  values, starts from its `start`.
- A position the topic already has is never written again, and an item that is not written again makes no request
  either.
- A page the task's `limit` cut is not complete, and is not kept.

[Pages, page marks and resume](concepts.md#pages-page-marks-and-resume) has every case, and
[Resuming](../language/api.md#resuming) the rules.

The health above shows it, read from the bottom up. The tasks of `updates.dc` in this guide ran four times on one
topic, each page 20 updates long, with the weather API's run between the first two:

1. With `limit=5`, the run wrote the updates 25524906 to 25524910. The limit cut the first page, so no page was kept.
2. With `limit=30`, the run asked for the first page again, wrote only the updates after 25524910, and kept the first
   page. The limit cut the second page.
3. With `limit=10`, the run started at 25524944, the page after the kept one.
4. Without a limit, the run started at 25524944 again, since the third run kept no page, until it was stopped.

## Further examples

Each file of core's examples, `data-collector-core/src/test/specs`, is a specification against a made-up source
that the build of dc checks and runs. Those for an API:

| File | Shows |
|---|---|
| `html-list-spec.dc` | an HTML list read with CSS, `var` lines and the state of a `store`, and limits |
| `extract-job-spec.dc` | a journey by requests that starts a job once and hands its id over to a feed, `retry while`, a feed with a counter of its own, and an item's key given to a call |
| `changed-records-spec.dc` | the records changed since the pass before started, carried from pass to pass |

The [collectors](../../collectors/README.md) hold the specifications of one source each, with its recordings or a
simulator of it. Those marked deprecated are kept for reference:

| File | Shows |
|---|---|
| `brreg/specs/enhetsregisteret-test-spec.dc` | a JSON feed paged by the number of the page |
| `brreg/specs/enhetsregisteret-updates-spec.dc` | a feed whose start is a request, and a call for each item |
| `brreg/specs/enhetsregisteret-download-spec.dc` | one large JSON array split as it is read, with `json-items` |
| `graph/specs/drive-delta-spec.dc` | the changes of a drive by its delta link, carried from pass to pass, and `restart when status 410` |
| `moveit/specs/moveit-test-spec.dc` | a login, a setting and a secret, a binding of a query, and `stop when` |
| `confluence/specs/confluence-spec.dc` | an `oauth` login with a client secret, feeds paged by a next link, a time filter in the split by a time each feed carries from its pass before, six feeds in one topic, a detail request and a download called from each item, and an `each` that decides whether to download |
| `freg/specs/ske-freg-playground-spec.dc` | deprecated: an XML feed paged by a value in its next link, with XPath and regex |
| `sirius/specs/ske-sirius-person-spec.dc` | deprecated: a parameter in the topic and the source, and `accept ... when` |
| `altinn3/specs/altinn3-test-spec.dc` | deprecated: `oauth` logins, `each`, and a content key made of a value |

The specifications with a login are told in [Logins](logins.md), and `site-crawl-spec.dc` in
[Crawling](crawling.md).
