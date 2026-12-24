---
title: "Getting started"
description: >-
  A first run of dc on your machine: start the server beside a stand-in for the Acme orders API, validate a
  specification, collect every order into a topic, read what was stored, and run it again.
order: 2
---

# Getting started

In this tutorial you run a specification that collects every order of the Acme orders API into a topic, a named stream
of messages. Then you run it again and see that dc writes no order twice. The tutorial is for people who have not run
dc before. It demonstrates the concepts without explaining them: [Key concepts](concepts.md) does that.

## What you need

You need these tools on your machine:

- a clone of the dc repository: run every command on this page from its root;
- JDK 27, to build the server (`./mvnw` in the repository downloads Maven itself);
- Docker with `docker compose`;
- [`just`](https://just.systems), which runs the tasks of the repository's `justfile`;
- `curl`, `openssl` and `jq`.

Not finished: dc has no published image yet. You build the image from the repository, as the next step does.

## Start dc and the Acme API

The Acme orders API is a fictional API at `https://api.example.com`. That host is reserved for examples and does not
respond, so the repository has a stand-in that responds as the Acme API would
([`examples/compose/acme`](../../examples/compose/acme/README.md)). The setup `acme` of the server's compose file
starts it beside dc, and routes dc's requests for `https://api.example.com` to it.

Start both:

```sh
just up acme
```

This builds the server with Maven, builds its image, and generates the server's bearer token in
`data-collector-server/local/secrets/bearer-token`. Then it starts dc, the browser that some crawls use, and the
stand-in, and waits until dc is ready. The last line shows dc's address:

```
dc answers on http://localhost:9990; its token is in data-collector-server/local/secrets/bearer-token
```

Every dc endpoint requires the token. Set the address and the token in two variables, in the shell you use for the
rest of this page:

```sh
export DC=http://localhost:9990
export DC_TOKEN="$(cat data-collector-server/local/secrets/bearer-token)"
```

Check whether dc is ready:

```console
$ curl -si -H "Authorization: Bearer $DC_TOKEN" "$DC/health/ready"
HTTP/1.1 200 OK
Content-Length: 0
```

If another program uses port 9990, start with `DC_PORT=19990 just up acme` and set `DC` to that port.
[The stack](operations.md#the-stack) describes what the compose file starts and where it stores its files.

## Look at the Acme API

The stand-in also listens on `http://localhost:9980`, so you can see what dc will read. `GET /orders?page=1` returns
the first page of orders and the number of the next page. This command shows the next page and the order ids:

```console
$ curl -s "http://localhost:9980/orders?page=1" \
    | jq '{nextPage, orders: [.orders[].id]}'
{
  "nextPage": 2,
  "orders": [
    "A-1001",
    "A-1002",
    "A-1003",
    "A-1004"
  ]
}
```

The API has three pages of four orders each. Page 3 returns `"nextPage": null`, because it is the last page. Each
order is an object with its `id`, `status`, `customer`, `total` and `updatedAt`.

## Check the specification

A [specification](../glossary.md#specification) is a source text that declares what dc requests from a source and what
it stores. The specification of this tutorial is the file `examples/compose/acme/acme-orders.dc`. It requests the Acme
API's orders, page by page, and stores each order under its id:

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

[What you did](#what-you-did), at the end of this page, explains it line by line.

`POST /specifications/validate` validates a specification and runs nothing. It sends no request to the source:
```console
$ curl -s -X POST "$DC/specifications/validate" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-orders.dc
{
  "valid" : true,
  "diagnostics" : [ ]
}
```

Now validate a specification with an error. This command creates a copy without `jq 1` on the uses line, in a folder
that git ignores:

```sh
sed 's/uses api 1, jq 1/uses api 1/' examples/compose/acme/acme-orders.dc \
  > data-collector-server/local/no-jq.dc
```

dc refuses the copy, because its queries use jq and its uses line does not name jq:

```console
$ curl -s -X POST "$DC/specifications/validate" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @data-collector-server/local/no-jq.dc
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "spec.not-in-uses",
    "address" : null,
    "field" : null,
    "range" : {
      "start" : 249,
      "end" : 251
    },
    "line" : 11,
    "column" : 11,
    "message" : "a query in jq is a query of the feature jq, which the uses line does not name: a specification names every feature it uses there, such as uses jq 1"
  } ]
}
```

Each error is a [diagnostic](../glossary.md#diagnostic): a code, a message, and the line and column where it starts.
[The diagnostic object](rest-api.md#the-diagnostic-object) describes every field.

## Run it

`PUT /tasks` validates the specification again and starts it as a [task](../glossary.md#task), one run on the server:

```console
$ curl -si -X PUT "$DC/tasks" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-orders.dc
HTTP/1.1 201 Created
Location: /tasks/01a2a562-cf4f-7c9c-bf22-114b092bb01b
Content-Length: 0
```

The task completes within a second. `GET /tasks` lists only running tasks, so once the task has ended the list is
empty:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/tasks"
[ ]
```

`GET /health` retains a report of each task that ended. This command shows the main fields of the latest report:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
    | jq '."worker-history"[0] | {status, specificationId, started, ended,
          requests: ."request-info"."request-count",
          published: ."content-stream"."published-position-count"}'
{
  "status": "COMPLETED",
  "specificationId": "AcmeOrders",
  "started": "2026-12-13T12:15:08.446Z",
  "ended": "2026-12-13T12:15:08.555Z",
  "requests": 3,
  "published": 12
}
```

The task sent three requests, one for each page, and published 12 orders. `COMPLETED` means that the source had no
more data: page 3 returned `"nextPage": null`. [How a run ends](specifications.md#how-a-run-ends) lists the other
ways a task can end.

## See what dc stored

The task wrote the orders to the [topic](../glossary.md#topic) `acme-orders`. Each order is a
[position](../glossary.md#position) in the topic, the entry's identifier, which is the order's id. The topics are files
in `data-collector-server/local/rawdata/store`. The setup `acme` also writes each message of `acme-orders` as plain
files, one folder for each position ([A topic as files](operations.md#a-topic-as-files)):

```console
$ ls -1 data-collector-server/local/rawdata/dump/acme-orders
A-1001
A-1002
A-1003
A-1004
A-1005
A-1006
A-1007
A-1008
A-1009
A-1010
A-1011
A-1012
```

`order.json` is the order as the Acme API returned it:

```console
$ jq . data-collector-server/local/rawdata/dump/acme-orders/A-1001/order.json
{
  "id": "A-1001",
  "status": "paid",
  "customer": "C-101",
  "total": {
    "amount": "47.00",
    "currency": "EUR"
  },
  "updatedAt": "2026-11-01T09:13:00Z"
}
```

`manifest.json`, the metadata of the stored documents, records how dc retrieved the order. Its metadata contains the
URL of the page, the topic, the position and the name the order is stored under. The URL is the one the specification
requested, not the stand-in's:

```console
$ jq '.[0].metadata' \
    data-collector-server/local/rawdata/dump/acme-orders/A-1001/manifest.json
{
  "resource-type": "entry",
  "correlation-id": "",
  "url": "https://api.example.com/orders?page=1",
  "topic": "acme-orders",
  "position": "A-1001",
  "content-key": "order",
  "content-type": "application/json",
  "content-length": 129,
  "request-duration-nano-time": 35934667
}
```

The manifest also records the response status, and the request and response headers.
[What a position stores](concepts.md#topic-position-and-the-content-stream) describes it.

The task also wrote a second topic, `acme-orders-pages`, with a record of each page it completed. The next step uses it.

## Run it again

Send the same request again:

```console
$ curl -si -X PUT "$DC/tasks" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-orders.dc
HTTP/1.1 201 Created
Location: /tasks/01a2a562-d181-7af0-94a1-a42d96a258f5
Content-Length: 0
```

The new task does not start from page 1. It reads `acme-orders-pages`, finds that the feed, the function that paginates
the orders, ended at page 3, and requests page 3 again to see whether it has new orders. It has none, so the task writes
nothing:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
    | jq '."worker-history"[0] | {status, specificationId, started, ended,
          requests: ."request-info"."request-count",
          published: ."content-stream"."published-position-count"}'
{
  "status": "COMPLETED",
  "specificationId": "AcmeOrders",
  "started": "2026-12-13T12:15:25.328Z",
  "ended": "2026-12-13T12:15:25.340Z",
  "requests": 1,
  "published": 0
}
```

The topic still contains 12 orders. If page 3 had a new order, this task would have written only that order. A topic
contains each position once, also after a stop: [What the stream guarantees](concepts.md#what-the-stream-guarantees)
explains how.

## Stop dc

```sh
just down acme
```

This stops dc, the stand-in and the browser the stack starts for crawls, and removes their containers. The topics remain
in `data-collector-server/local/rawdata`, and a task you start after the next `just up acme` resumes from them.
`just clean acme` stops the containers and also removes the topics, so you start again from an empty state.

## What you did

You ran one specification twice. This table lists each part of the specification and what dc did with it:

| Part of the specification | What dc did with it |
|---|---|
| `specification` | Named the task `AcmeOrders`, the name in `GET /tasks` and `GET /health`. |
| `uses` | Parsed the specification with the features `api 1` and `jq 1`. The copy without `jq 1` was refused. |
| `topic` | Wrote the orders to `acme-orders`, and a record of each page to `acme-orders-pages`. |
| `source` | Sent every request to `https://api.example.com`, with the header `accept: application/json`. |
| `feed orders` | Fetched the orders page by page, from the path `/orders?page=${page}`. |
| `start page` | Requested page 1 first. |
| `items` | Split each page into its orders with the jq query `.orders[]`. |
| `key` | Made each order's `id` its position in the topic. |
| `store order` | Stored each order under the name `order`, the file `order.json`. |
| `next page` | Read the next page's number from `nextPage`. On page 3 it was `null`, and the feed ended. |

The first run sent three requests and wrote 12 orders. The second run sent one request and wrote nothing, because
every order was already in the topic.

## How the examples were run

The responses in this documentation come from dc built from this repository and started with `just up acme`, as on
this page, against the Acme stand-in of [`examples/compose/acme`](../../examples/compose/acme/README.md). A page that
shows a response names the command that produced it and links here. The responses keep the status line and the body,
and omit the headers `Date` and `Connection`. Times, durations, task ids and response validators (`etag`,
`last-modified`) differ from one run to the next. The positions, the counts and the bodies do not.

## Next

- [Key concepts](concepts.md): the collection modes, and what a specification, a task, a topic and a position are.
- [Collecting from an API](specifications.md): your own specification, with pagination, a request for each item,
  and a dry run of one page.
- [Crawling a site](crawling.md): collect the pages of a web site instead of an API.
- [Running dc](operations.md): the image, its storage, the other setups of the stack, health and metrics.
