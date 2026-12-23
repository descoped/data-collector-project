---
title: "Collecting from an API"
description: >-
  The api mode, step by step on the Acme orders API: one request, a feed with pagination, items and keys, a request for
  each item, carried values and a later run, then validation, a dry run of one page, and how a run ends.
order: 3
---

# Collecting from an API

This guide shows how to write a [specification](../glossary.md#specification) in the api
[collection mode](concepts.md#collection-modes): the specification declares each request, the pagination and what to
store. It is for people who write specifications and run them on the server, and it assumes
[Key concepts](concepts.md) and [Getting started](getting-started.md). [`api 1`](../language/api.md) and
[the core](../language/core.md) define each keyword. To collect a web site, see [Crawling a site](crawling.md). To
collect a product that a plug-in supports, see [Collecting with a connector](connectors.md).

The guide grows one example, the Acme orders API, from one request to a specification that collects only what changed
since its last run. Each complete specification is a file in
[`examples/compose/acme`](../../assets/acme/README.md), and every response shown came from the Acme stand-in
([How the examples were run](getting-started.md#how-the-examples-were-run)).

## One request

The smallest specification that stores something sends one request and splits its response into items. This one is
`acme-orders-page.dc`. It requests the first page of orders and stores each order under its id:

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
  the URL. The run starts at the first function of the specification.
- **`items jq '.orders[]' key jq '.id'`** splits the response into items, one for each order. The `key` query reads
  each item's [position](../glossary.md#position), its identifier in the topic.
- **`store order`** stores the item under the position, with the content key `order`.

A run of it sends one request and writes four orders. The run's report, from `GET /health` as in Getting started:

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

The lines before the functions specify where the run writes and where its requests go:

- **`topic`** is the [topic](../glossary.md#topic), the named stream of messages, that the run writes to. It may read a
  parameter of the specification, as `topic "acme-orders-${region}"` does, so one specification collects to one topic
  for each value a task provides.
- **`source`** is the base URL of the requests. A URL that starts with `/` is appended to it. Any other URL is used
  unchanged.
- **`header`** lines in the source are sent with every request to the source URL's origin, and to no other origin. An
  origin is the scheme, host and port of a URL. `header` lines in a function are sent with its request only.

dc adds a `User-Agent`, an `Accept` and an `Accept-Encoding` header where the specification sets none
([The headers dc adds](../language/api.md#the-headers-dc-adds)). [The source](../language/api.md#the-source) and
[Requests](../language/api.md#requests) have the rules, with `body text`, `body form` and `part` for the body of a
`post` or a `put`.

## Paging with a feed

Most APIs return their data in pages. A **`feed`** is a function that requests one page after another. This is
`acme-orders.dc`, which Getting started runs:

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

- **`start page = 1`** sets the paging value of the first page. The URL reads its name, `page`, as `${page}`. dc
  refuses a feed whose URL does not read its paging value, since every page would request the same URL.
- **The steps** run on each page, as in a `get`.
- **`next page = jq '.nextPage'`** reads the paging value of the next page from the page.

A feed ends at the first page where one of these conditions is true:

1. `next` returns nothing: the query finds nothing, or `null`, as on page 3 of the Acme orders;
2. the page has no items;
3. its `stop when` condition is true ([Stop conditions](#stop-conditions)).

The feed requests the next page when the previous page is complete. The task setting `read-ahead` lets a feed request
pages ahead while the items of earlier pages run ([Task settings](rest-api.md#task-settings)).

### Pagination styles

The same lines paginate an API in each of the common styles. Each style below gives its `start` line, then its `next`
line:

- **The page's number:** `start page = 1`, then `next page = jq '.page' + 1`.
- **A next page the source names:** `start page = 1`, then `next page = jq '.nextPage'`.
- **A full next link:** `start link = "/orders?page=1"`, then `next link = jq '.links.next'`.
- **A value in the next link:** `start cursor = "0"`, then
  `next cursor = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]cursor=)[^&]*'`.
- **A local counter:** `start batch = 0`, then `next batch = batch + 1`.
- **A value fetched from the source first:** `start id = get "/orders/first" jq '.id'`, then
  `next id = jq '.orders[-1].id' + 1`.

How these lines work:

- A full link is the feed's URL: `feed orders "${link}"`. A link that starts with `/` is resolved against the source.
- `+ 1` adds one to a whole number. A string that parses as a number counts as one.
- `start id = get "url" query` requests the first paging value from the source, once, before the first page.

[Feeds](../language/api.md#feeds) has the rules.

### Stop conditions

Some APIs report on each page whether more pages follow, and still return a next link on the last. **`stop when`** ends
the feed at the page where a comparison is true. dc evaluates it after the page's steps, so the page's items are
stored:

<!-- fragment -->
```dc
    next page = jq '.page' + 1
    stop when jq '.page' >= jq '.totalPages'
```

The comparisons are `=`, `!=`, `<`, `<=`, `>` and `>=`. A number compares as a number, also when a query returns it as
a string. A feed's lines appear in a fixed order: the request lines, `start`, the steps, `next`, `stop when`, `carry`,
`restart when status`.

## Items, keys and stored content

**`items split key query { ... }`** splits a response into items. Each item's `key` is its position in the topic, so
the key must identify the item: an id, or an id with a version. Everything the steps of an item store becomes one
message at that position.

- **`store name`** directly in `items` stores the item itself. A `store` in a function the item calls stores that
  function's response at the same position ([A request for each item](#a-request-for-each-item)).
- **One position contains several contents,** one for each `store`, each under its own content key. A content key may
  be a template, `store "invoice-${id}"`.
- **A `store` requires an item.** It must be inside `items` on every path from the start function, or validation
  refuses it (`check.store-outside-items`).
- **The items of a page run concurrently,** at most `data.collector.worker.threads` of them, and are still written in
  the page's order.
- **A response without items** runs no item, and the steps after `items` do not run.

**`var`** lines read values from the item, which the later steps see. **`store ... with { ... }`** gives the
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

A large download, one JSON array or one XML document of many items, is split while it streams, without buffering it in
memory: `items json-items` or `items xml-items`. **`each query { ... }`** runs its steps sequentially for each part of
an item, without making items of them, for a list inside an item. A **`process "name"`** step passes the response to a
[processor](../glossary.md#processor) that a plug-in adds. The image has none.

[Steps](../language/api.md#steps) has the rules, and
[Topic, position and the content stream](concepts.md#topic-position-and-the-content-stream) describes what a message
and its manifest, the metadata of its documents, contain.

## A request for each item

An order names its customer by id. **`call`** sends a request for each item, here for the order's customer. This is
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
  specification, and nothing of the calling function.
- **`call customer(id = jq '.customer')`** gives the parameter a value, read from the item. A call passes every
  parameter of the function and no other. `call customer(id)` passes a name the step sees, and `id = key` the item's
  key.
- **`store customer`** stores the customer response at the position of the order that made the call. Each position
  then contains two contents, `order` and `customer`.

[Steps](../language/api.md#steps) has the rules of `call`.

## Accepted statuses and retries

Without an `accept` line a request accepts only a `200`. Any other response fails the attempt.

- **`accept 200, 410`** accepts each status it lists, and `accept 200..299` a range. A removed customer might return
  `410 Gone`, and dc then stores that response like any other.
- **`accept 404 when jq '.code' is "NO-ORDERS"`** accepts a status only when a query of the body returns one of the
  values.
- **`retry while 202 every 10s`**, in a `get`, resends the request after the delay while the response has that status,
  for a source that responds "not ready yet".

dc retries a failed attempt: a timeout with no response, a refused connection, or a response that `accept` does not
allow. After `data.collector.http.attempts` attempts the request fails, and the run with it
([The HTTP client](configuration.md#the-http-client)). A `429` or a `503` makes the host limiter delay the next
attempt. [Requests](../language/api.md#requests) has the rules.

## Queries in jq, XPath, regex and CSS

A query reads a value, or a list of items, from a document. It consists of a
[query language](../glossary.md#query-language) name and the query in single quotes, and the uses line names each
language the specification uses. Choose the language by the format of the source's response:

| The source returns | Use | Example |
|---|---|---|
| JSON | `jq` | `items jq '.orders[]' key jq '.id'` |
| XML, such as Atom | `xpath` | `items xpath '/feed/entry' key xpath '/entry/id'` |
| HTML | `css` | `items css 'li.order' key css 'li::attr(data-id)'` |
| a string returned by a query | `regex`, after `\|` | `xpath '/feed/link/@href' \| regex '[0-9]+$'` |

- A query reads the current document: the response, an item, or the part of an `each`.
- `a | b` passes the result of `a` to `b`.
- jq returns a typed value. XPath, CSS and regex return text.
- A query string is never a template. A run value reaches a jq or XPath query as a binding, `$name`:
  `jq '.orders[] | select(.customer == $id)' with { id }`.

[Queries](../language/api.md#queries) has the rules they share, and each language its own document:
[`jq`](../language/jq.md), [`xpath`](../language/xpath.md), [`regex`](../language/regex.md) and
[`css`](../extensions/css.md).

## Values

A [value](../glossary.md#value) is what a URL, a header, a body or a parameter is built from: a string with `${name}`
in it, a whole number, `true` or `false`, `setting 'name'`, `secret 'name'`, or a call of a plug-in's function.
Nothing in a value runs as code. [Values](../language/core.md#values) has the rules.

### Parameters and task values

A `parameter` line declares a name with a default. A task, one run on the server, overrides it with a query parameter
of `PUT /tasks` of the same name, parsed as the type of the default. Validation refuses a name that is not a parameter
of the specification. Here `POST /specifications/validate`, which takes the same query parameters as `PUT /tasks`, is
given `region=north` for `acme-orders.dc`, which has no parameters:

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

**`setting 'name'`** reads the server's configuration key `data.collector.settings.name`, for configuration that
differs between deployments and is not secret
([Values a specification reads](configuration.md#values-a-specification-reads)). **`secret 'name'`** reads a password,
a key or a token from the server's secrets provider. A secret goes only to the origins the operator binds it to, and a
run that names a secret bound to no origin fails before it sends anything:

<!-- fragment -->
```dc
  parameter region = setting 'acme.region'

  source "https://api.example.com" {
    header x-api-key = secret 'acme-api-key'
  }
```

A value that reads a setting, a secret or a call is secret wherever it goes: dc masks it in logs, messages, the
manifest and a dry run's response. [Secrets in a specification](security.md#secrets-in-a-specification) describes how
the operator supplies the server's secrets and binds them.

### Functions of a plug-in

A function provider is a plug-in that supplies functions to call in a value, such as a signature:
`"${sign.hmac(region)}"`. The provider is a feature, so the uses line names it. The image ships none.
[Plug-in features](../language/core.md#plug-in-features) has the rules, and
[Adding plug-ins](operations.md#adding-plug-ins) describes how to add one.

## Carried values for the next pass

A feed that ends has completed one [pass](../glossary.md#pass) over the source. A later run of the same specification
reads the feed's last page again and writes only what is new on it, as
[Getting started](getting-started.md#run-it-again) shows. Many APIs instead accept a time or a link, and return only
what changed since. **`carry`** saves such a value when a pass ends, and the next pass starts from it: a
[carried value](../glossary.md#carried-value).

This is `acme-order-changes.dc`. It requests the orders changed since a time, and carries the time each pass started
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

- **`parameter since`** is the start time of the first pass's query.
- **`carry since = started minus 10m`** carries the time the pass started, by the server's clock, minus 10 minutes for
  a change the source shows late. The next pass requests from that time, and skips every position the previous pass
  listed, so an order returned again by the overlap is not written twice.
- **`as "pattern"`** formats the time with a date pattern, and `in "zone"` in a time zone, `UTC` when it is left out.
  The pattern must produce fixed-width text (`check.carry-pattern`). Write the parameter's default in the same
  pattern.
- **The key includes the order's version,** `.id + "@" + .updatedAt`. The next pass skips what the previous pass
  listed, so a changed order must be a new position.

`carry name = query` instead carries a value read from the page where the pass ends, such as a link to the changes:
`carry link = jq '.links.changes'`. The name is the feed's paging value or a parameter. A query that finds nothing
on that page fails the run (`carry.missing`), and a value the task provides for the parameter overrides the carried one
for that run. [Carried values](../language/api.md#carried-values) and
[A carried time](../language/api.md#a-carried-time) have the rules.

### A later run

The first run of `acme-order-changes.dc` requests from the default of `since`, and writes the 12 orders.
[The stand-in's log](../../assets/acme/README.md#what-each-run-gives) shows its three requests:

```
"GET /orders?page=1&updatedSince=2026-11-01T00:00:00Z 200
"GET /orders?page=2&updatedSince=2026-11-01T00:00:00Z 200
"GET /orders?page=3&updatedSince=2026-11-01T00:00:00Z 200
```

The pass started at `13:10:11`, so it carries `2026-12-13T13:00:11Z`. A second run of the same specification, a few
seconds later, requests from that time:

```
"GET /orders?page=1&updatedSince=2026-12-13T13:00:11Z 200
"GET /orders?page=2&updatedSince=2026-12-13T13:00:11Z 200
"GET /orders?page=3&updatedSince=2026-12-13T13:00:11Z 200
```

The stand-in reads only `page` and returns every order again, where a real API would return only the orders changed
since. The previous pass listed all 12, so the second pass skips each one and writes nothing:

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

An order that changed would have a new `updatedAt`, so a new position, and the second run would write it. dc persists
the carried time in the pass's `end` record, in the topic `acme-order-changes-pages`.

### Restarting a pass

A source may no longer have what an earlier pass saved, such as an expired link to the changes, for which it returns
`410 Gone`. **`restart when status 410`**, after `carry`, lists such statuses. When the source rejects the first
request of a pass that starts from a saved value with one of them, the feed starts a new pass from its `start` instead
of failing the run:

<!-- fragment -->
```dc
    carry link = jq '.links.changes'
    restart when status 410
```

The new pass skips every position the rejected pass wrote. A second rejection in the run fails it. The statuses are a
`4xx` or a `5xx` other than `401`, `429` and `503`, which dc handles itself (`check.restart-status`).
[Starting over](../language/api.md#starting-over) has the rules.

## Check a specification

`POST /specifications/validate` validates a specification as `PUT /tasks` does before it starts a task, and runs
nothing. It sends no request to the source. Here is a copy of `acme-orders.dc` whose feed requests `"/orders"`, without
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
    "message" : "The URL of the feed orders does not read its paging value page: every page would request the same URL; write ${page} where the page goes"
  } ]
}
```

The response status is `200` regardless of the specification's content. `valid` reports whether a task could start, and
`diagnostics` lists each [diagnostic](../glossary.md#diagnostic), an error or a warning:

- **`code`** identifies the rule. Its first part is the category of rule, such as `syntax.`, `spec.`, `check.` or
  `variable.`, and each language document lists its codes ([`api`'s codes](../language/api.md#codes)).
- **`line`** and **`column`** are its location in the source text, from 1. **`address`** names the function, and
  **`field`** the part of it.
- **A message** never shows the content of a string or a query, since it may contain a secret.

A specification with only warnings is valid. dc stops validating a specification that does not conform to its uses
line, so other errors show once those are fixed. Some things are known only when a run starts, such as whether each
secret is bound to an origin. [The diagnostic object](rest-api.md#the-diagnostic-object) has every field.

The image also validates files without a server, and prints `valid` or one line for each diagnostic:

```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme:/acme:ro" \
    -v "$PWD/data-collector-server/local/no-page.dc:/no-page.dc:ro" \
    --entrypoint java data-collector:dev \
    @/opt/dc/check.args /acme/acme-orders.dc /no-page.dc; echo "exit $?"
/acme/acme-orders.dc: valid
/no-page.dc: ERROR variable.paging-unread orders (url) at /no-page.dc:9:15: The URL of the feed orders does not read its paging value page: every page would request the same URL; write ${page} where the page goes
exit 1
```

[Checking a specification file](operations.md#checking-a-specification-file) lists its exit statuses.

## Try one page with a dry run

A [dry run](../glossary.md#dry-run) runs one function against a response saved from the source. It sends nothing and
stores nothing, and reports what a run would do with that response: the request, each item's position and what it would
store, the calls, and the next paging value. Save a page once, then edit the specification and run it again until the
page produces the expected result.

Save page 2 of the orders, and build the dry run's request body with `jq`. A feed takes its paging value as an argument
of the same name:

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

Run the feed `orders` of `acme-orders-customers.dc` against it. This `jq` filter keeps the request, each item's
position, what it stores and the URLs of its calls, the next page, and whether the feed ends:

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

The dry run shows a call with the request its function would send, and does not follow it. Test a called function on
its own, with `function=customer` and its `id` as the argument. A dry run runs no journey and no connector, runs no
login, and shows each secret as `****`. [Try one page](rest-api.md#try-one-page) describes every field of the request
body and the response, and [A dry run of one page](../language/api.md#a-dry-run-of-one-page) what a dry run does.

## How a run ends

`PUT /tasks` starts a [task](../glossary.md#task), which runs the specification once
([Start a task](rest-api.md#start-a-task)). Its query parameters are the [task settings](rest-api.md#task-settings),
such as `limit`, and the values of the specification's parameters. A run ends with one of three statuses, which
`GET /health` reports in `worker-history`:

| Status | When |
|---|---|
| `COMPLETED` | Every listing has ended, or the task's `limit` ended the stream. |
| `FAILED` | A request failed after its attempts, a step failed, a secret was unbound, a host blocked the run, or the store refused a write. |
| `CANCELED` | The task was stopped with `DELETE /tasks/<task-id>`, or the server stopped. |

This copy of `acme-orders-customers.dc` writes to another topic, and requests each customer at `/customer/${id}`,
for which the stand-in returns `404`:

```sh
sed 's|"/customers/${id}"|"/customer/${id}"|;
     s|topic "acme-orders"|topic "acme-orders-failed"|' \
    examples/compose/acme/acme-orders-customers.dc \
    > data-collector-server/local/wrong-path.dc
```

A task of the copy fails. It sent five requests, the first page and the customers of its four orders, and attempted
each customer request three times. The request for each order's customer failed, so no order was written:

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

Its `failure-cause` reports the failed request:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
    | jq -r '."worker-history"[0]."failure-cause"' \
    | grep '^Caused by' | tail -1
Caused by: io.descoped.dc.core.http.HttpErrorException: Error dealing with response: https://api.example.com/customer/C-102 [404] Not Found
```

However a run ends, what it wrote remains, in the source's order, and it writes nothing after a failure.
[What the stream guarantees](concepts.md#what-the-stream-guarantees) lists the guarantees.

### How a run resumes

A specification does not declare where a run starts. dc determines it from the topic: a run of the same specification
on the same topic [resumes](../glossary.md#resume) where the previous one stopped. A feed starts from the page after its
last complete page, or reads its last page again when it ended there. A feed that carried a value starts its next pass
from it. dc never writes a position again that the topic already has, and an item that is not written makes no request.

[Pages, page marks and resume](concepts.md#pages-page-marks-and-resume) explains it, and
[Resuming](../language/api.md#resuming) has the rules for each kind of listing.

## Logins, limits and journeys

The api mode works with the rest of dc:

- **A login** supplies the credentials a source requires to the requests of a feed or a function, with `auth name`
  ([Logins](logins.md)).
- **The host limiter** rate-limits every request to a host, and a `limits` block in the source declares what the
  source's owner allows ([Rate limits per host](limits.md)).
- **A journey** runs steps in order before there is data, such as an export job the source runs first, and passes its
  result to api's steps ([Running a journey](journeys.md)).

## Editing in VS Code

The repository has a VS Code extension for the specification language, in `editors/vscode`. It highlights files that
end in `.dc` and Markdown code blocks named `dc`: the keywords of each feature and of the plug-ins the image ships,
strings with their `${...}` placeholders, queries, numbers and comments. It only highlights, and reports no errors:
validate a specification with the server ([Check a specification](#check-a-specification)).

Not finished: the extension is not on any marketplace yet. Every
[CI](https://github.com/descoped/data-collector-project/actions/workflows/ci.yml) build produces it as the artifact
`dc-language-0.0.0.vsix`, which CI retains for 7 days. Download it from the page of a run on `master`, then install it:

```sh
code --install-extension dc-language-0.0.0.vsix --force
```

It requires VS Code 1.100 or later. With Node, pnpm and `just`, `just vscode-install` builds it from a checkout and
installs it, and `just vscode-uninstall` removes it ([the extension's README](https://github.com/descoped/data-collector-project/blob/master/editors/vscode/README.md)).
