---
title: "Data Collector"
description: >-
  Data Collector collects data from APIs and web sites as a short specification declares, and stores each entry
  exactly once and in order. Open source under the Apache License 2.0.
eyebrow: "Validated before it runs, resumed after it stops"
headline: "Collect data from APIs and web sites"
subline: >-
  Describe an API or a web site in a short specification. Data Collector validates it, stores each entry once and
  in order, and collects what changed on each later run.
primary-label: "Get started"
primary-href: "/docs/user/getting-started/"
secondary-label: "Read the concepts"
secondary-href: "/docs/user/concepts/"
---

## A whole specification

<!-- label: Every order of the Acme orders API, page by page -->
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

## Four collection modes

Data Collector has four collection modes, which differ in how the next request is chosen. In **api** the specification
declares each request and its pagination. A **crawl** follows a web site's links and sitemaps within the scope the
specification declares. A **journey** runs steps in order before any data is available, such as an export job or an
interactive login in a browser. A **connector** is a plug-in that knows one product and chooses each request itself.

All four write to a topic in the same format, with the same guarantees.

[The collection modes](/docs/user/concepts/#collection-modes)

![The four modes, each with its start and its next request, all ending in one topic](/docs/user/images/collection-modes.svg)

## Pagination and incremental runs

A feed requests a source page by page: by page number, position, cursor or next link. A later run stores only what
changed when the specification declares how: a carried value such as the previous pass's start time, a delta link, or
a recrawl that compares each page with an earlier crawl. When the source has expired the state of a pass,
`restart when status 410` restarts the feed.

[Collecting from an API](/docs/user/specifications/)

<!-- fragment -->
```dc
// the orders changed since the last pass started, less ten minutes
// (the parameter since and the source are left out)
feed orders "/orders?page=${page}&updatedSince=${since}" {
  start page = 1
  items jq '.orders[]' key jq '.id + "@" + .updatedAt' {
    store order
  }
  next page = jq '.nextPage'
  carry since = started minus 10m as "uuuu-MM-dd'T'HH:mm:ss'Z'" in "UTC"
}
```

## Every entry once, in order

Each entry is one message at its position in the topic, in the order the source returned it. Data Collector never
stores a position again once it is stored, including after a resume. A run that stopped requests the page it stopped
in again and skips the entries it already stored. A position that the source itself lists twice is stored twice.

[What the stream guarantees](/docs/user/concepts/#what-the-stream-guarantees)

![Run 1 marks pages 1 to 3 and stops in page 4; run 2 reads mark 3 and asks for page 4 again](/docs/user/images/resume.svg)

## The raw response and its manifest

Data Collector stores each response as the source sent it and converts nothing. Each entry has a manifest beside it:
the request URL, the response's status and headers with secret values masked, and the content type and length. A
document stored whole also gets its kind, size and SHA-256.

[Topic, position and the content stream](/docs/user/concepts/#topic-position-and-the-content-stream)

<!-- label: From the manifest of the order A-1001 -->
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
  "request-duration-nano-time": 42843583
}
```

## Queries in jq, XPath, regex and CSS

A query extracts a value or a list of entries from a response: jq for JSON (`jq '.orders[]'`), XPath for XML
(`xpath '/feed/entry'`), CSS selectors for HTML (`css 'li.order'`) and regular expressions for text
(`regex '[0-9]+$'`). Queries chain with `|`, and a plug-in can add another language. Data Collector compiles every
query when it validates the specification, and a query error never includes the document.

[Queries](/docs/user/specifications/#queries-in-jq-xpath-regex-and-css)

<!-- fragment -->
```dc
// an Atom feed, paged by the number at the end of its next link
feed entries "/feed?page=${page}" {
  start page = 1
  items xpath '/feed/entry' key xpath '/entry/id' {
    store entry
  }
  next page = xpath '/feed/link[@rel="next"]/@href' | regex '[0-9]+$'
}
```

## Logins by requests, OAuth and a browser

A login obtains the credentials a source requires, by requests the specification declares or as an OAuth 2.0 client.
Data Collector supports the client credentials, JWT bearer, refresh token and authorization code grants, with DPoP or
certificate-bound tokens and the FAPI 2.0 profile. For an interactive sign-in, a journey runs the login in a real
browser. A login runs again after a `401`, and before its token expires.

[Logins](/docs/user/logins/)

<!-- fragment -->
```dc
// a login at the Acme issuer, by the client credentials grant
auth acme oauth {
  issuer "https://login.example.com"
  client id "dc-collector"
  client secret "acme-client-secret"
  grant client credentials
  scope "orders:read"
}
```

## Rate limits per host

Every request is queued at its host's gate, which adapts the host's concurrency limit to the responses and spaces
requests evenly. A specification declares what the source allows: caps, budgets of units with the cost of each
request, and the responses that mean busy or blocked. A `429` or `503` pauses the host for its `Retry-After`, up to a
maximum the operator sets, and servers that share one host state store share each host's budget.

[Rate limits per host](/docs/user/limits/)

<!-- fragment -->
```dc
// what the Acme API allows, written in its source
limits {
  at most 4 at once
  at most 10 per second
  blocked when status 451
  budget 60 per 1m
  budget 10000 per 24h fixed
  cost 2 for get "/customers/*"
}
```

## Secrets bound to origins

A secret is read from your secret store at the moment a request needs it, into guarded memory, and is sent only to the
origins or issuers the operator binds it to. Data Collector refuses a run that names an unbound secret before it sends
any request. It refuses a cloud metadata address even for a host the specification names, keeps secrets out of its
logs and responses, and can encrypt what it stores.

[Security](/docs/user/security/)

<!-- label: The request headers kept in an order's manifest, without the User-Agent -->
```json
{
  "accept": "application/json",
  "Accept-Encoding": "gzip, deflate",
  "Authorization": "****"
}
```

## Validated before a request is sent

Data Collector validates a specification before it sends any request, and reports each error with a code, a line and a
column. Validation alone is `POST /specifications/validate`, or a command of the image. A dry run tries one page of a
function against a response you saved, and sends and stores nothing.

[Check a specification](/docs/user/specifications/#check-a-specification)

<!-- label: The orders specification without jq on its uses line -->
```console
$ curl -s -X POST "http://localhost:9990/specifications/validate" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @data-collector-server/local/no-jq.dc \
    | jq '.diagnostics[] | {severity, code, line, column}'
{
  "severity": "ERROR",
  "code": "spec.not-in-uses",
  "line": 11,
  "column": 11
}
```

## Drafts from an API document

The OpenAPI reader and the OData reader generate an initial specification from an API's own description document. The
command validates the draft it prints, with a comment at each decision that needs a person, such as an issuer the
document does not name. It reads only the file it is given and fetches nothing the document references.

[Drafting from an API document](/docs/user/drafts/)

<!-- label: The resources of Acme's OpenAPI document that can be drafted -->
```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme/acme-openapi.yaml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
/orders
/v2/orders
```

## Run it as a server

The server runs each specification as a task, started with `PUT /tasks`, one task per topic at a time. It exposes
health and Prometheus metrics, and stores topics in a folder, PostgreSQL, Google Cloud Storage or Amazon S3. The image
comes in a regular, a distroless and a debug variant, and includes every plug-in of the repository.

[Running dc](/docs/user/operations/)

## Build on it in Java

Ten kinds of plug-in extend Data Collector, including query languages, fetchers, connectors, content stores and API
document readers. A Java application can validate, dry-run and run a specification itself. The test kit runs a
specification against a source you simulate, and a VS Code extension highlights the language.

[The SDK](/docs/developer/sdk/)

## Run it on your machine

Build the image and start it beside a stand-in for the Acme API, then send it the specification above. You need Docker
with Compose, JDK 27, [`just`](https://just.systems) and `curl`. The task stores the 12 orders of the Acme API, and a
second run stores none of them again.

[Getting started](/docs/user/getting-started/)

<!-- label: Build the image and start it beside the Acme stand-in -->
```sh
git clone https://github.com/descoped/data-collector-project.git
cd data-collector-project
just up acme
```

<!-- label: Run the specification as a task -->
```console
$ export DC_TOKEN="$(cat data-collector-server/local/secrets/bearer-token)"
$ curl -si -X PUT "http://localhost:9990/tasks" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-orders.dc
HTTP/1.1 201 Created
Content-Length: 0
```

## When it fits

Data Collector fits when an analysis, a search index or an assistant needs the full contents of APIs or web sites,
kept current from run to run, with the provenance of each entry.

## When it does not

Data Collector stores what a source returns and converts nothing, so cleaning and shaping the data is the next step,
and yours. It runs a task only on request and has no scheduler. It is not released yet, so you build the image
yourself, and embedding it or writing a plug-in requires JDK 27.

[Roadmap](/docs/roadmap/)
