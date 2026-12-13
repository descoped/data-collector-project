---
title: "Collecting from an API"
description: >-
  The api mode, step by step on the Acme orders API: one request, a feed with paging, items and keys, a request for
  each item, carried values and a later run, then checking, a dry run of one page, and how a run ends.
order: 3
---

# Collecting from an API

This guide shows how to write a [specification](../glossary.md#specification) in the api
[collection mode](concepts.md#collection-modes): the text says each request, how to page, and what to store. It is for
people who write specifications and run them on the server, and it assumes [Key concepts](concepts.md) and
[Getting started](getting-started.md). The rules of each word are in [`api 1`](../language/api.md) and
[the core](../language/core.md). A web site is collected in [Crawling a site](crawling.md), and a product that a
plug-in knows in [Collecting with a connector](connectors.md).

The guide grows one example, the Acme orders API, from one request to a specification that collects only what changed
since its last run. Each whole specification is a file in
[`examples/compose/acme`](../../assets/acme/README.md), and every answer shown came from the Acme stand-in
([How the examples were run](getting-started.md#how-the-examples-were-run)).

## One request

The smallest specification that stores something sends one request and splits its answer into items. This one is
`acme-orders-page.dc`. It asks for the first page of orders and stores each order under its id:

```dc
specification AcmeOrdersPage "Collect the first page of the Acme orders" {
  uses api 1, jq 1
  topic "acme-orders-page"

  source "https://api.example.com" {
    header accept = "application/json"
  }

  get orders "/orders?page=1" {
    items jq '.orders[]' key jq '.id' {
      store order
    }
  }
}
```

- **`get orders "/orders?page=1"`** is a request function: the method (`get`, `post`, `put` or `delete`), a name, and
  the URL. The run starts at the first function of the text.
- **`items jq '.orders[]' key jq '.id'`** splits the answer into items, one for each order. The `key` query reads
  each item's [position](../glossary.md#position) on the topic.
- **`store order`** stores the item under the position, with the content key `order`.

A run of it sends one request and writes four orders. The report of the run, from `GET /health` as Getting started
reads it:

```json
{
  "status": "COMPLETED",
  "specificationId": "AcmeOrdersPage",
  "started": "2026-12-13T13:09:11.242Z",
  "ended": "2026-12-13T13:09:11.305Z",
  "requests": 1,
  "published": 4
}
```

### The topic and the source

The lines before the functions say where the run writes and where its requests go:

- **`topic`** is the [topic](../glossary.md#topic) the run writes to. It may read a parameter of the specification,
  as `topic "acme-orders-${region}"` does, so one text collects to one topic for each value a task gives.
- **`source`** is the URL the requests go to. A URL that starts with `/` is joined to it. Any other URL is used as it
  is.
- **`header`** lines in the source go with every request to the origin of the source's URL, and to no other origin.
  `header` lines in a function go with its request only.

dc adds a `User-Agent`, an `Accept` and an `Accept-Encoding` header where the text sets none
([The headers dc adds](../language/api.md#the-headers-dc-adds)). [The source](../language/api.md#the-source) and
[Requests](../language/api.md#requests) have the rules, with `body text`, `body form` and `part` for the body of a
`post` or a `put`.

## Paging with a feed

Most APIs give their data in pages. A **`feed`** asks for one page after another. This is `acme-orders.dc`, which
Getting started runs:

```dc
specification AcmeOrders "Collect the orders of the Acme API" {
  uses api 1, jq 1
  topic "acme-orders"

  source "https://api.example.com" {
    header accept = "application/json"
  }

  feed orders "/orders?page=${page}" {
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = jq '.nextPage'
  }
}
```

- **`start page = 1`** gives the paging value of the first page. Its name, `page`, is what the URL reads as
  `${page}`. A feed whose URL does not read its paging value is refused, since every page would ask for the same URL.
- **The steps** run on each page, as in a `get`.
- **`next page = jq '.nextPage'`** reads the paging value of the next page from the page.

A feed ends at the first page where one of these holds:

1. `next` gives nothing: the query finds nothing, or `null`, as on page 3 of the Acme orders;
2. the page has no items;
3. its `stop when` holds ([A feed that says it is done](#a-feed-that-says-it-is-done)).

The next page is asked for once the page before it is complete. The task setting `read-ahead` lets a feed ask for
pages ahead while the items of earlier pages run ([Task settings](rest-api.md#task-settings)).

### Ways to page

The same lines page an API in each of the usual ways. Each way below gives its `start` line, then its `next` line:

- **The page's number:** `start page = 1`, then `next page = jq '.page' + 1`.
- **A next page the source names:** `start page = 1`, then `next page = jq '.nextPage'`.
- **A whole next link:** `start link = "/orders?page=1"`, then `next link = jq '.links.next'`.
- **A value in the next link:** `start cursor = "0"`, then
  `next cursor = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]cursor=)[^&]*'`.
- **A counter of its own:** `start batch = 0`, then `next batch = batch + 1`.
- **A value the source gives first:** `start id = get "/orders/first" jq '.id'`, then
  `next id = jq '.orders[-1].id' + 1`.

What these lines do:

- A whole link is the feed's URL: `feed orders "${link}"`. A link that starts with `/` goes to the source.
- `+ 1` adds one to a whole number. A text that reads as a number counts as one.
- `start id = get "url" query` asks the source for the first paging value, once, before the first page.

[Feeds](../language/api.md#feeds) has the rules.

### A feed that says it is done

Some APIs say on each page whether more pages follow, and still give a next link on the last. **`stop when`** ends
the feed at the page where a comparison holds. It is asked after the steps of the page, so the page's items are
stored:

<!-- fragment -->
```dc
    next page = jq '.page' + 1
    stop when jq '.page' >= jq '.totalPages'
```

The comparisons are `=`, `!=`, `<`, `<=`, `>` and `>=`. A number compares as a number, also when a query gives it as
text. The lines of a feed stand in one order: the request lines, `start`, the steps, `next`, `stop when`, `carry`,
`restart when status`.

## Items, keys and what is stored

**`items split key query { ... }`** splits an answer into items. Each item's `key` is its position on the topic, so
the key must name the item: an id, or an id with a version. Everything the steps of an item store becomes one message
at that position.

- **`store name`** directly in `items` stores the item itself. A `store` in a function the item calls stores that
  function's answer at the same position ([A request for each item](#a-request-for-each-item)).
- **One position holds several contents,** one for each `store`, each under its own content key. A content key may be
  a template, `store "invoice-${id}"`.
- **A `store` needs an item.** It must be inside `items` on every path from the start function, or the check refuses
  it (`check.store-outside-items`).
- **The items of a page run at once,** at most `data.collector.worker.threads` of them, and are still written in the
  order the page gives them.
- **An answer without items** runs no item, and the steps after `items` do not run.

**`var`** lines read values from the item, which the steps after them see. **`store ... with { ... }`** gives the
stored item a state, fields that dc writes to its manifest. Here each order keeps its status:

<!-- fragment -->
```dc
    items jq '.orders[]' key jq '.id' {
      var status = jq '.status'
      store order with {
        status = "${status}"
      }
    }
```

A large download, one JSON array or one XML document of many items, is split as it is read, without holding it in
memory: `items json-items` or `items xml-items`. **`each query { ... }`** runs its steps for each part of an item, one
after the other, without making items of them, for a list inside an item. A **`process "name"`** step gives the
answer to a [processor](../glossary.md#processor) that a plug-in adds; the image has none.
[Steps](../language/api.md#steps) has the rules, and
[Topic, position and the content stream](concepts.md#topic-position-and-the-content-stream) what a message and its
manifest hold.

## A request for each item

An order names its customer by id. **`call`** makes a request for each item, here for the order's customer. This is
`acme-orders-customers.dc`:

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

- **`get customer(id)`** is a function with a parameter, `id`. A function sees its own parameters and those of the
  specification, and nothing of the function that calls it.
- **`call customer(id = jq '.customer')`** gives the parameter a value, read from the item. A call gives every
  parameter of the function and no other. `call customer(id)` passes a name the step sees, and `id = key` the item's
  key.
- **`store customer`** stores the customer's answer at the position of the order the call came from. Each position
  then holds two contents, `order` and `customer`.

[Steps](../language/api.md#steps) has the rules of `call`.

## What is accepted and what is tried again

Without an `accept` line a request accepts a `200` only. Any other answer fails the attempt.

- **`accept 200, 410`** accepts each status it lists, and `accept 200..299` a range. A customer that was removed
  might answer `410 Gone`, and that answer is then stored as any other.
- **`accept 404 when jq '.code' is "NO-ORDERS"`** accepts a status only when a query of the body gives one of the
  values.
- **`retry while 202 every 10s`**, in a `get`, sends the request again after the wait for as long as the answer has
  that status: a source that answers "not ready yet".

dc tries a failed attempt again: no answer in time, a refused connection, or an answer `accept` does not take. After
`data.collector.http.attempts` attempts the request fails, and the run with it
([The HTTP client](configuration.md#the-http-client)). A `429` or a `503` makes the host's limiter wait before the
next attempt. [Requests](../language/api.md#requests) has the rules.

## Queries in jq, XPath, regex and CSS

A query reads a value, or a list of items, from a document. It is the name of a
[query language](../glossary.md#query-language) and its text in single quotes, and the uses line names each language
the text uses. Choose the language by what the source answers:

| The source answers | Use | Example |
|---|---|---|
| JSON | `jq` | `items jq '.orders[]' key jq '.id'` |
| XML, such as Atom | `xpath` | `items xpath '/feed/entry' key xpath '/entry/id'` |
| HTML | `css` | `items css 'li.order' key css 'li::attr(data-id)'` |
| a text a query gave | `regex`, after `\|` | `xpath '/feed/link/@href' \| regex '[0-9]+$'` |

- A query reads the document at hand: the answer, an item, or the part of an `each`.
- `a | b` gives what `a` gives to `b`.
- jq gives a value with its type. XPath, CSS and regex give text.
- The text of a query is never a template. A value of the run reaches a jq or XPath query as a binding, `$name`:
  `jq '.orders[] | select(.customer == $id)' with { id }`.

[Queries](../language/api.md#queries) has the rules they share, and each language its own document:
[`jq`](../language/jq.md), [`xpath`](../language/xpath.md), [`regex`](../language/regex.md) and
[`css`](../extensions/css.md).

## Values

A [value](../glossary.md#value) is what a URL, a header, a body or a parameter is made of: a string with `${name}` in
it, a whole number, `true` or `false`, `setting 'name'`, `secret 'name'`, or a call of a plug-in's function. Nothing in
a value runs as code. [Values](../language/core.md#values) has the rules.

### Parameters and their values from the task

A `parameter` line gives a name a default. A task gives it another value with a query parameter of `PUT /tasks` of the
same name, read as the type of the default. The check refuses a name the specification has no parameter of. Here
`POST /specifications/validate`, which takes the same query parameters as `PUT /tasks`, is given `region=north` for
`acme-orders.dc`, which has no parameters:

```console
$ curl -s -X POST "$DC/specifications/validate?region=north" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-orders.dc
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "variable.unknown-parameter",
    "address" : null,
    "field" : "parameters",
    "range" : null,
    "line" : null,
    "column" : null,
    "message" : "The value region is given, and the specification has no parameter of that name"
  } ]
}
```

A parameter cannot be named `key`, nor `limit`, `read-ahead`, `debug` or `previous`, the
[task settings](rest-api.md#task-settings) (`check.reserved-name`).

### Settings and secrets

**`setting 'name'`** reads the server's configuration key `data.collector.settings.name`, for what differs between
deployments and is not secret ([Values a specification reads](configuration.md#values-a-specification-reads)).
**`secret 'name'`** reads a password, a key or a token from the server's secrets provider. A secret goes only to the
origins the operator binds it to, and a run that names a secret bound to no origin fails before it sends anything:

<!-- fragment -->
```dc
  parameter region = setting 'acme.region'

  source "https://api.example.com" {
    header x-api-key = secret 'acme-api-key'
  }
```

A value that reads a setting, a secret or a call is secret wherever it goes: dc masks it in logs, messages, the
manifest and a dry run's answer. [Secrets in a specification](security.md#secrets-in-a-specification) tells how the
operator gives the server its secrets and binds them.

### Functions of a plug-in

A provider of functions is a plug-in that gives functions to call in a value, such as a signature:
`"${sign.hmac(region)}"`. The provider is a feature, so the uses line names it. The image ships none.
[Functions of a deployment](../language/core.md#functions-of-a-deployment) has the rules, and
[Adding plug-ins](operations.md#adding-plug-ins) tells how to add one.

## Carried values for the next pass

A feed that ends has made one [pass](../glossary.md#pass) over the source. A later run of the same text reads the
feed's last page again and writes only what is new on it, as [Getting started](getting-started.md#run-it-again)
shows. Many APIs instead take a time or a link, and give only what changed since. **`carry`** keeps such a value when
a pass ends, and the next pass starts from it: a [carried value](../glossary.md#carried-value).

This is `acme-order-changes.dc`. It asks for the orders changed since a time, and carries the time each pass started
to the next pass:

```dc
specification AcmeOrderChanges "The Acme orders changed since the last run" {
  uses api 1, jq 1
  topic "acme-order-changes"
  parameter since = "2026-11-01T00:00:00Z"

  source "https://api.example.com" {
    header accept = "application/json"
  }

  feed orders "/orders?page=${page}&updatedSince=${since}" {
    start page = 1
    items jq '.orders[]' key jq '.id + "@" + .updatedAt' {
      store order
    }
    next page = jq '.nextPage'
    carry since = started minus 10m as "uuuu-MM-dd'T'HH:mm:ss'Z'" in "UTC"
  }
}
```

- **`parameter since`** is the time the first pass asks from.
- **`carry since = started minus 10m`** carries the time the pass started, by the server's clock, less 10 minutes for
  a change the source shows late. The next pass asks from it, and skips every position the pass before listed, so
  an order the overlap gives again is not written twice.
- **`as "pattern"`** writes the time with a date pattern, and `in "zone"` in a time zone, `UTC` when it is left out.
  The pattern must give text of one width (`check.carry-pattern`). Write the default of the parameter in the same
  pattern.
- **The key holds the order's version,** `.id + "@" + .updatedAt`. The next pass skips what the pass before
  listed, so a changed order must be a new position.

`carry name = query` carries a value read on the page where the pass ends instead, such as a link to the changes:
`carry link = jq '.links.changes'`. The name is the feed's paging value or a parameter. A query that finds nothing
there fails the run (`carry.missing`), and a value the task gives the parameter wins over the carried one for that
run. [Carried values](../language/api.md#carried-values) and [A carried time](../language/api.md#a-carried-time) have
the rules.

### A later run

The first run of `acme-order-changes.dc` asks from the default of `since`, and writes the 12 orders.
[The stand-in's log](../../assets/acme/README.md#what-each-run-gives) shows its three requests:

```
"GET /orders?page=1&updatedSince=2026-11-01T00:00:00Z 200
"GET /orders?page=2&updatedSince=2026-11-01T00:00:00Z 200
"GET /orders?page=3&updatedSince=2026-11-01T00:00:00Z 200
```

The pass started at `13:10:11`, so it carries `2026-12-13T13:00:11Z`. A second run of the same text, a few seconds
later, asks from that time:

```
"GET /orders?page=1&updatedSince=2026-12-13T13:00:11Z 200
"GET /orders?page=2&updatedSince=2026-12-13T13:00:11Z 200
"GET /orders?page=3&updatedSince=2026-12-13T13:00:11Z 200
```

The stand-in reads only `page` and gives every order again, where a real API would give only the orders changed since.
The pass before listed all 12, so the second pass skips each one and writes nothing:

```json
{
  "status": "COMPLETED",
  "specificationId": "AcmeOrderChanges",
  "started": "2026-12-13T13:10:16.803Z",
  "ended": "2026-12-13T13:10:16.836Z",
  "requests": 3,
  "published": 0
}
```

An order that changed would have a new `updatedAt`, so a new position, and the second run would write it. The carried
time is kept in the `end` record of the pass, in the topic `acme-order-changes-pages`.

### When the source starts over

A source may no longer have what an earlier pass left: a link to the changes that expired, answered `410 Gone`.
**`restart when status 410`**, after `carry`, names such refusals. When the first request of a pass that starts from
what an earlier pass left is refused so, the feed starts a new pass from its `start` instead of failing the run:

<!-- fragment -->
```dc
    carry link = jq '.links.changes'
    restart when status 410
```

The new pass skips every position the refused pass wrote. A second refusal in the run fails it. The statuses are a
`4xx` or a `5xx` other than `401`, `429` and `503`, which dc answers itself (`check.restart-status`).
[Starting over](../language/api.md#starting-over) has the rules.

## Check a specification

`POST /specifications/validate` checks a specification as `PUT /tasks` does before it starts a task, and runs
nothing. It sends no request to the source. A copy of `acme-orders.dc` whose feed asks for `"/orders"`, without
`${page}`:

```console
$ sed 's|"/orders?page=${page}"|"/orders"|' \
    examples/compose/acme/acme-orders.dc \
    > data-collector-server/local/no-page.dc
$ curl -s -X POST "$DC/specifications/validate" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @data-collector-server/local/no-page.dc
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "variable.paging-unread",
    "address" : "orders",
    "field" : "url",
    "range" : null,
    "line" : 9,
    "column" : 15,
    "message" : "The URL of the feed orders does not read its paging value page: every page would ask for the same URL; write ${page} where the page goes"
  } ]
}
```

The answer is `200` whatever the text holds. `valid` says whether a task could start, and `diagnostics` lists each
[diagnostic](../glossary.md#diagnostic), an error or a warning:

- **`code`** names the rule. Its first part is the kind of check, such as `syntax.`, `spec.`, `check.` or
  `variable.`, and each document of the language lists its codes ([`api`'s codes](../language/api.md#codes)).
- **`line`** and **`column`** are its place in the text, from 1. **`address`** names the function, and **`field`**
  the part of it.
- **A message** never shows the text of a string or a query, since it may hold a secret.

A text with only warnings is valid. A text that does not keep to its uses line is checked no further, so the other
mistakes show once those are fixed. Some things are known only when a run starts, such as whether each secret is
bound to an origin. [The diagnostic object](rest-api.md#the-diagnostic-object) has every field.

The image also checks files without a server, and prints `valid` or one line for each diagnostic:

```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme:/acme:ro" \
    -v "$PWD/data-collector-server/local/no-page.dc:/no-page.dc:ro" \
    --entrypoint java data-collector:dev \
    @/opt/dc/check.args /acme/acme-orders.dc /no-page.dc; echo "exit $?"
/acme/acme-orders.dc: valid
/no-page.dc: ERROR variable.paging-unread orders (url) at /no-page.dc:9:15: The URL of the feed orders does not read its paging value page: every page would ask for the same URL; write ${page} where the page goes
exit 1
```

[Checking a specification file](operations.md#checking-a-specification-file) has its exit statuses.

## Try one page with a dry run

A [dry run](../glossary.md#dry-run) tries one function on an answer saved from the source. It sends nothing and
stores nothing, and tells what a run would do with that answer: the request, each item's position and what it would
store, the calls, and the next paging value. Save a page once, then change the text and try it again until the page
gives what it should.

Save page 2 of the orders, and make the body of the dry run with `jq`. A feed takes its paging value as an argument
of its name:

```console
$ curl -s -o data-collector-server/local/page-2.json \
    "http://localhost:9980/orders?page=2"
$ jq -n --rawfile spec examples/compose/acme/acme-orders-customers.dc \
    --rawfile body data-collector-server/local/page-2.json \
    '{specification: $spec,
      response: {status: 200,
                 headers: {"Content-Type": "application/json"},
                 body: $body},
      arguments: {page: 2}}' \
    > data-collector-server/local/dry-run.json
```

Try the feed `orders` of `acme-orders-customers.dc` on it. This `jq` filter keeps the request, each item's position,
what it stores and the URLs of its calls, the next page, and whether the feed ends:

```console
$ curl -s -X POST "$DC/specifications/dry-run?function=orders" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: application/json" \
       --data-binary @data-collector-server/local/dry-run.json \
    | jq '{request: .request.url,
           items: [.items[] | {position, stored: [.stored[].key],
                               calls: [.calls[].request.url]}],
           next, ends, failure}'
{
  "request": "https://api.example.com/orders?page=2",
  "items": [
    {
      "position": "A-1005",
      "stored": [
        "order"
      ],
      "calls": [
        "https://api.example.com/customers/C-102"
      ]
    },
    {
      "position": "A-1006",
      "stored": [
        "order"
      ],
      "calls": [
        "https://api.example.com/customers/C-103"
      ]
    },
    {
      "position": "A-1007",
      "stored": [
        "order"
      ],
      "calls": [
        "https://api.example.com/customers/C-101"
      ]
    },
    {
      "position": "A-1008",
      "stored": [
        "order"
      ],
      "calls": [
        "https://api.example.com/customers/C-102"
      ]
    }
  ],
  "next": 3,
  "ends": false,
  "failure": null
}
```

A call is shown with the request its function would send, and is not followed. A called function is tried on its
own, with `function=customer` and its `id` as the argument. A dry run tries no journey and no connector, runs no
login, and shows each secret as `****`. [Try one page](rest-api.md#try-one-page) has every field of the body and the
answer, and [A dry run of one page](../language/api.md#a-dry-run-of-one-page) what a dry run does.

## How a run ends

`PUT /tasks` starts a [task](../glossary.md#task), which runs the specification once
([Start a task](rest-api.md#start-a-task)). Its query parameters are the [task settings](rest-api.md#task-settings),
such as `limit`, and the values of the specification's parameters. A run ends in one of three ways, which
`GET /health` reports in `worker-history`:

| Status | When |
|---|---|
| `COMPLETED` | Every listing has ended, or the task's `limit` ended the stream. |
| `FAILED` | A request failed after its attempts, a step failed, a secret was unbound, a host blocked the run, or the store refused a write. |
| `CANCELED` | The task was stopped with `DELETE /tasks/<task-id>`, or the server stopped. |

This copy of `acme-orders-customers.dc` writes to another topic, and asks for each customer at `/customer/${id}`,
which the stand-in answers `404`:

```sh
sed 's|"/customers/${id}"|"/customer/${id}"|;
     s|topic "acme-orders"|topic "acme-orders-failed"|' \
    examples/compose/acme/acme-orders-customers.dc \
    > data-collector-server/local/wrong-path.dc
```

A task of the copy fails. It sent five requests, the first page and the customers of its four orders, each customer
tried three times. The request for each order's customer failed, so no order was written:

```json
{
  "status": "FAILED",
  "specificationId": "AcmeOrders",
  "started": "2026-12-13T13:10:30.662Z",
  "ended": "2026-12-13T13:10:31.148Z",
  "requests": 5,
  "published": 0
}
```

Its `failure-cause` says which request failed:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
    | jq -r '."worker-history"[0]."failure-cause"' \
    | grep '^Caused by' | tail -1
Caused by: io.descoped.dc.core.http.HttpErrorException: Error dealing with response: https://api.example.com/customer/C-102 [404] Not Found
```

Whatever way a run ends, what it wrote stays written, in the source's order, and it writes nothing after a failure.
[What the stream guarantees](concepts.md#what-the-stream-guarantees) has the guarantees.

### How a run resumes

A specification says nothing about where a run starts. dc decides it from the topic: a run of the same text on the
same topic [resumes](../glossary.md#resume) where the last one stopped. A feed starts from the page after its last
complete page, or reads its last page again when it ended there. A feed that carried a value starts its next pass from
it. A position the topic already has is never written again, and an item that is not written makes no request.

[Pages, page marks and resume](concepts.md#pages-page-marks-and-resume) explains it, and
[Resuming](../language/api.md#resuming) has the rules for each kind of listing.

## Logins, limits and journeys

The api mode works with the rest of dc:

- **A login** gives the requests of a feed or a function the credentials a source asks for, with `auth name`
  ([Logins](logins.md)).
- **The host limiter** spaces every request to a host, and a `limits` block in the source says what the source's owner
  allows ([Being gentle with hosts](limits.md)).
- **A journey** does steps in order before there is data, such as an export job the source runs first, and hands its
  result to api's steps ([Walking a journey](journeys.md)).

## Editing in VS Code

The repository has a VS Code extension for the specification language, in `editors/vscode`. It colours files that end
in `.dc` and Markdown code blocks named `dc`: the words of each feature and of the plug-ins the image ships, strings
with their `${...}` placeholders, queries, numbers and comments. It only colours, and shows no mistake: check a text
with the server ([Check a specification](#check-a-specification)).

Not finished: the extension is on no marketplace yet. Every build of
[CI](https://github.com/descoped/data-collector-project/actions/workflows/ci.yml) makes it as the artifact
`dc-language-0.0.0.vsix`, which CI keeps for 7 days. Download it from the page of a run on `master`, then install it:

```sh
code --install-extension dc-language-0.0.0.vsix --force
```

It needs VS Code 1.100 or later. With Node, pnpm and `just`, `just vscode-install` builds it from a checkout and
installs it, and `just vscode-uninstall` removes it ([the extension's README](https://github.com/descoped/data-collector-project/blob/master/editors/vscode/README.md)).
