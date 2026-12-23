---
title: "api 1"
description: >-
  The feature api 1 of the specification language: the source, requests and feeds, the steps that split a response
  into items and store them, and the queries that read it.
order: 2
---

# api 1: collecting from an API

<!-- generated about -->
| | |
|---|---|
| Feature | `api` |
| Version | 1 |
| Kind | domain |
| Uses line | `uses api 1` |
| JSON document | [`api-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/api-1.json) |
<!-- end generated about -->

This document is the reference of the feature `api 1`. A specification uses it to collect from an API: it declares the
source and how to connect to it, the requests and the feeds that page through the source, the steps that split a
response into items and store them, and the queries that read a response. The document describes each block and keyword
with its rules and its behaviour when a task runs it, and lists the diagnostic codes of `api`. It is for people who
write specifications. [Collecting from an API](../user/specifications.md) builds one step by step, and
[Concepts](../user/concepts.md) explains the ideas behind it.

`api` builds on [the core](core.md), whose keywords, values and rules it uses. A specification that collects from an API
names it in its [uses line](../glossary.md#uses-line), with the query languages it reads responses with:
`uses api 1, jq 1`. Each [query language](../glossary.md#query-language) is its own feature, with its own
document: [`jq`](jq.md), [`xpath`](xpath.md), [`regex`](regex.md) and
[`css`](../extensions/css.md).

Other features build on `api` and use its source, the source's headers and its limits:

- [`auth`](auth.md), the logins, adds the line `auth name` to a request and a feed;
- [`crawl`](crawl.md) adds a function that crawls a web site;
- [`journey`](journey.md) adds a function that runs a journey, in a browser or by requests;
- a [connector](README.md#connectors), the plug-in feature that reads one product, adds a function with its own
  keywords.

## An example

This specification collects every order of the Acme API, page by page, and the customer of each order:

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

The first function, the feed `orders`, is where a run starts. Its first page is `page = 1`, and each page sends
`GET /orders?page=n` to the source. Each order on the page is an [item](../glossary.md#item), whose key, the order's
`id`, is its [position](../glossary.md#position) on the stream. The item stores the order under the content key
`order` and calls `customer`, which fetches the order's customer and stores it under the same position. The next page
is the page's `nextPage`, and the feed ends at the page whose `nextPage` is `null`.

[Key concepts](../user/concepts.md#a-specification) shows what it stores.

## Grammar

In the notation of [the core's grammar](core.md#grammar). `api` adds `source` to the core's `header`, and defines
`function`:

```ebnf
header     = source ;
source     = "source" value [ "{" { source-line } "}" ] ;
source-line
           = "header" data-name "=" value | signed | "certificate" string
           | "limits" [ "for" value ] "{" { limit-line } "}" ;
limit-line = "at" "most" integer ( "at" "once" | "per" ( "second" | "minute" ) )
           | "start" "with" integer "at" "once"
           | "busy" "when" "status" integer
           | "blocked" "when" ( "status" integer | "body" "under" integer "KB" )
           | "budget" integer "per" duration [ "fixed" ] [ "{" { budget-line } "}" ]
           | "cost" integer [ "plus" integer "per" "item" query | "or" ( "header" string | query ) ]
             [ "for" [ cost-method ] string ] ;
budget-line
           = "left" "from" header-read
           | "renews" "from" header-read "as" ( "seconds" | "epoch" "seconds" | "date" ) ;
header-read
           = "header" string [ "item" string "key" string ] ;
cost-method
           = "get" | "head" | "post" | "put" | "delete" ;
signed     = "signed" "by" name "." name "(" [ signer-arg { "," signer-arg } ] ")" ;
signer-arg = name [ "=" call-argument ] ;
fetch      = "fetch" "with" name "(" [ fetch-option { "," fetch-option } ] ")" ;
fetch-option
           = name [ "=" call-argument ] ;

function   = request | feed ;
request    = method name [ parameters ] value "{" { request-line } { step } "}" ;
parameters = "(" name { "," name } ")" ;
method     = "get" | "post" | "put" | "delete" ;
request-line
           = "header" data-name "=" value
           | signed
           | fetch
           | "body" ( "form" | "text" ) value
           | "part" data-name [ "file" value ] "=" value [ "charset" string ]
           | "retry" "while" integer "every" duration
           | "accept" codes [ "when" query "is" string { "," string } ] ;
codes      = code { "," code } ;
code       = integer [ ".." integer ] ;

feed       = "feed" name [ parameters ] value "{" { request-line } start { step } next [ stop ]
             { "carry" name "=" ( query | "started" [ "minus" duration ] [ "as" string ] [ "in" string ] ) }
             [ "restart" "when" "status" integer { "," integer } ] "}" ;
start      = "start" name "=" ( value | "get" value query ) ;
stop       = "stop" "when" query comparison query ;
comparison = "=" | "!=" | "<" | "<=" | ">" | ">=" ;

step       = call | items | each | store | process ;
call       = "call" name "(" [ argument { "," argument } ] ")" ;
argument   = name [ "=" query ] ;
items      = "items" query "key" query "{" { "var" name "=" query } { step } "}" ;
each       = "each" query "{" { step } "}" ;
store      = "store" ( name | value ) [ "with" "{" { data-name "=" value } "}" ] ;
next       = "next" name "=" query [ ( "+" | "-" ) integer ] ;
process    = "process" string [ "yields" name { "," name } ] ;

query      = term { "|" term } | integer | "true" | "false" ;
term       = "body" | "json-items" | "xml-items" | name ;
binding    = name [ "=" name ] ;
```

Other features add to these productions:

- A query language adds its own `term`: its name and a raw literal, and its bindings when it takes them
  (`jq '.id' with { name }`). `body`, `json-items` and `xml-items` are always those terms, never the name of a query
  language.
- A provider of [signers](../glossary.md#signer) adds the names after `signed by`: its own name and the names of its
  signers ([Signers](#signers)).
- A provider of a [fetcher](../glossary.md#fetcher) adds its name after `fetch with` ([Fetchers](#fetchers)).
- [`auth`](auth.md#grammar) adds a login to `header` and the line `auth name` to `request-line`.
- [`crawl`](crawl.md#grammar) adds `crawl` to `function`, and [`journey`](journey.md#grammar) adds `journey`.
- A [connector](README.md#connectors) adds its own keyword to `function`, with the lines its tables give.

`call-argument`, `value`, `data-name`, `string`, `integer` and `duration` are the core's.

## Syntax rules

The parser and the model reader enforce these rules. Each violation is a
[diagnostic](../glossary.md#diagnostic) with its code and its location in the source text.

**Order.** The grammar's order is mandatory. A line out of order is an error, `syntax.out-of-order`, and the
parser continues with the text after it.

- Headers appear before functions.
- In a source: the `header` lines, then `signed by`, then `certificate`, and the `limits` blocks last.
- In a request: the request lines, then the steps. In an items block: the `var` lines, then the steps.
- In a feed: the request lines, `start`, the steps, `next`, `stop`, the `carry` lines, and the `restart` line last.
- In a login: `api`'s request keywords in the order [`auth`](auth.md#grammar) gives.

**Required lines and repetition.**

- A feed has one `start` and one `next`, at most one `stop`, and any number of `carry` lines, each with a different
  name. One `restart` line lists every status on which the feed restarts.
- A source has at most one `certificate` and at most one `signed by`. It has at most one `limits` block without `for`
  (`model.duplicate-limits`) and one `limits for` block for each other host (`limits.duplicate-host`).
- A block of limits has at most one `at most n at once`, one `at most n per second` or `per minute`, one
  `start with` (`syntax.repeated`) and one `blocked when body under`. Each status stands once in its `busy when` lines
  and once in its `blocked when` lines (`model.duplicate-limit`).
- A request or a feed has at most one `signed by`, one `fetch with`, one `body` and one `retry while`. It has a `body`
  or `part` lines, never both.
- Steps may repeat. Two `items` steps in one request parse, and model validation rejects them
  (`check.more-than-one-items`).

The [table of keywords](#keywords) gives the rule of each keyword.

**Values and names in a statement.** In a `store`, `true` and `false` are values: `store true` stores under the key
`true`. A name followed by `.` starts a function call wherever a value is expected. So `sign.hmac(x)` after
`body text`, and `get.first()` after `start name =`, are calls and not requests.

**The sign of a `next`.** The `+ n` or `- n` of a `next` is a sign, a space and a whole number of 0 or more. `- 1` is
correct. `-1` is a negative number in the position of the sign and is rejected.

**Function keywords in a `with` block.** An entry of a `with` block starts its line with its name, and that name may be
`get`, `post`, `put`, `delete` or `feed`. Such a keyword first on its line starts a function only when no `=` follows
it, and then implicitly closes the preceding blocks that miss their `}`. So `get = "1"` in a `with` block is an entry.
In a feed, a `next`, `stop`, `carry` or `restart` first on its line, with no `=` after it, closes the preceding items or
each block that misses its `}`. No other block has a line that starts with a name.

**Nesting.** Items and each blocks nest in one another at most 64 deep (`syntax.too-deep`).

## How a specification runs

The server runs a specification as a [task](../glossary.md#task). The task's worker evaluates the specification's
parameters, fills in its [topic](../glossary.md#topic) (see [the core](core.md)), and runs the start function, the
first function in the specification. This section describes what each part of a specification does at run time.
[The engine](https://github.com/descoped/data-collector-project/blob/master/docs/developer/engine.md) describes how the engine implements it.

### The source

`source "url" { ... }` sets the destination of the functions' requests, its URL filled in once, when the worker is
built. A request URL that starts with `/`, after it is filled in, is appended to the source's URL. Any
other URL is used unchanged. So `"${url}"` is relative or absolute as its value is: an absolute next link from the
source is requested as written, and a path is requested from the source.

A URL written with `/` first in a specification without a source is rejected before the run (`check.no-source`). A URL
that is relative only after its value is filled in fails its request.

- Its `header` lines are sent with every function request to the source URL's [origin](../glossary.md#origin)
  ([Credential origins](#credential-origins)). Each value is a template that the parameters fill in. They are sent
  before the headers of the request's login and the request's own. A header that both the source and the request
  set is sent with both values, the source's first.
- Without a `header` line in the source, the headers the embedding application passes to the worker replace them,
  as written, to the same origin. A specification without a source sends those headers with every request.
- Its `signed by` names the signer of every function request to the source URL's origin
  ([Signers](#signers)).
- Its `certificate` names the certificate bundle that the HTTP client uses for TLS
  ([Client certificates](../user/security.md#client-certificates)). The client offers the bundle's certificate to any
  server that requests one in a TLS handshake. A certificate is not a secret, and its private key never leaves dc, so
  it is not bound to an origin.
- Its `limits` block declares the limits and signals of the source URL's host, and each `limits for "origin"` block
  declares those of another host the run reaches ([Limits](#limits)).

### Limits

Every attempt of every request is queued at its host's [gate](../glossary.md#gate) before it is sent: the pages, the
items' requests, a login's requests, the retries, the redirect hops, and the requests a [fetcher](#fetchers) makes of
its own for a page. The [host limiter](../glossary.md#host-limiter) is on for every source and needs no keyword. A
`limits` block declares only facts about the source: what its owner allows, and how it signals "slow down" or
"blocked". [Rate limits per host](../user/limits.md) describes what the limiter does with these keywords, and the
operator's keys are in [Limits per host](../user/configuration.md#limits-per-host).

<!-- fragment -->
```dc
source "https://api.example.com" {
  header accept = "application/json"

  limits {
    at most 4 at once
    at most 10 per second
    start with 1 at once
    busy when status 420
    blocked when status 451
    blocked when body under 2 KB
  }

  limits for "https://files.example.com" {
    at most 1 at once
  }
}
```

The blocks and their keywords:

| Words | Meaning |
|---|---|
| `limits` | The limits of the source URL's host. |
| `limits for "origin"` | The limits of another host the run reaches, such as a file host or a login's token endpoint. |
| `at most n at once` | A cap: the maximum number of in-flight requests to the host. |
| `at most n per second` | A cap: the maximum number of requests started per second, evenly spaced. |
| `at most n per minute` | The same, per minute. |
| `start with n at once` | The limiter's initial concurrency for a host it has no state for yet. |
| `busy when status n` | A status with which the source signals "slow down", besides `429` and `503`. |
| `blocked when status n` | A status that signals the source has blocked dc. |
| `blocked when body under n KB` | A `2xx` whose decoded body is under `n` KiB is a block page, not content. |

Their rules:

- A source has at most one `limits` block (`model.duplicate-limits`) and one `limits for` block for each other host
  (`limits.duplicate-host`). The origin of `limits for` is `http://` or `https://`, a host and an optional port, and
  the parameters may fill it in. One that is not an origin (`limits.not-an-origin`), or names the source's host
  (`limits.own-host`) or another block's host (`limits.duplicate-host`), is rejected. One whose origin reads a value is
  checked when the run fills it in, and fails the run before its first request.
- The limiter has one gate per host name, so the scheme and the port do not make a different host:
  `limits for "http://files.example.com"` applies to `https://files.example.com:8443/...`. A `limits for` gives no
  credential to its host, and limits a host only when the run sends to it.
- `n` is a whole number of 1 or more (`model.out-of-range`). A block has at most one `at most n at once`, one rate,
  one `start with` (`syntax.repeated`) and one `blocked when body under`. Each status appears once in its `busy when`
  lines and once in its `blocked when` lines (`model.duplicate-limit`), each on its own line.
- `start with n` is at most the block's `at most n at once` (`limits.start-above-cap`).
- The statuses apply to every request of the run to the host, a login's too. The size applies to every other request:
  never to a login's response, a `204` or a `205`.
- Some statuses are reserved for dc. One status is never both busy and blocked (`limits.busy-and-blocked`). A `2xx` or a
  `3xx` is content or a redirect (`limits.success-status`). A `401` renews the login, and a `404` or a `410` is a
  normal response (`limits.reserved-status`). `429` and `503` are already busy statuses (`limits.built-in-busy`).

When several tasks send to one host, the lowest `at most n at once` and the lowest rate of the tasks currently running
on it apply. Each specification's `busy when` and `blocked when` classify its own responses, and their effect applies
to the host ([Caps](../user/limits.md#caps)). A dry run sends nothing and waits for no limit. It shows the limits that
would apply to its request's host ([A dry run of one page](#a-dry-run-of-one-page)).

#### Budgets and costs

A budget is a quota of units per window, persisted per host across tasks, restarts and the instances that share a
[host state store](../glossary.md#host-state-store). How dc spends it, waits for it and shares it is described in
[Budgets and costs](../user/limits.md#budgets-and-costs) and
[Several servers on one store](../user/limits.md#several-servers-on-one-store).

<!-- fragment -->
```dc
limits {
  at most 4 at once
  budget 5000 per 1h {
    left from header "x-ratelimit-remaining"
    renews from header "x-ratelimit-reset" as epoch seconds
  }
  budget 100000 per 24h fixed
  cost 0 or jq '.data.rateLimit.cost' for post "/graphql"
  cost 5 for get "/v1/search/**"
  cost 1 plus 1 per item jq '.results[]'
}
```

| Words | Meaning |
|---|---|
| `budget n per window` | At most `n` units in any window of that length. |
| `fixed` | The windows start at whole multiples of their length from midnight UTC. |
| `cost n` | An attempt's cost, spent before it starts. Without a cost line, 1. |
| `plus m per item query` | `m` more for each item the query splits the response into, once the response has arrived. |
| `or header "name"` | The whole number in the header replaces `n` once the response has arrived. |
| `or query` | The whole number the query returns from the response replaces `n`. |
| `for [method] "path"` | The cost line applies only to that method, any without one, and a matching path. |
| `left from header "name"` | The remaining quota the source reports, a whole number. |
| `renews from header "name"` | When the budget renews: `as seconds`, `as epoch seconds` or `as date`. |
| `item "i" key "k"` | After a header's name: the parameter `k` of the item `i` of a structured list (RFC 9651). |

Their rules:

- The window is whole minutes from `1m` to `24h`, and a `fixed` window divides a day (`limits.budget-window`). A block
  has one budget for each window (`limits.duplicate-budget`), and every budget of a block applies.
- Every attempt spends: a retry, a redirect hop to the host, a login's request, and a request a fetcher makes of its
  own. A login's response is never read for its cost.
- In a path, `*` matches any characters within one segment and `**` the rest of the path. A URL's query is never
  matched (`limits.cost-path`). The first matching cost line, in the order written, gives the cost, so a line
  without `for` comes after those with one.
- A cost line needs a budget (`limits.cost-without-budget`), and no cost exceeds the smallest budget
  (`limits.cost-above-budget`).
- The remaining quota the source reports lowers what dc may spend until the budget renews, and never raises it.
- No budget or cost reads `Authorization`, `Cookie` or another header that carries credentials
  (`limits.secret-header`).

#### A busy source

A `429` or `503` response, or one with a `busy when` status of the specification, signals that the source is busy, and
dc waits before the next attempt: for the `Retry-After`, or a back-off with jitter
([A busy response](../user/limits.md#a-busy-response)). Either wait counts against the request's attempts. A busy status
the specification itself lists in `accept` or in `retry while` is not a busy source for that request: the
specification's rule decides whether the request is resent. The limiter still classifies the response, so a
`Retry-After` still pauses the host.

#### Retries and blocks

A failed attempt is retried only while the host's [retry budget](../glossary.md#retry-budget) allows
([The retry budget](../user/limits.md#the-retry-budget)). A [block](../glossary.md#block) is a response with a
`blocked when` status, a `2xx` under the `blocked when body under` size, a challenge (`cf-mitigated`), an HTML page to
a request whose `Accept`, as the specification declares it, accepts only JSON or XML, or the third `401` or `403`
within a short time. A block fails the request, and the host's requests fail immediately until its cool-down ends
([A block](../user/limits.md#a-block)). `DELETE /limits/<host>` ends it
([End a block](../user/rest-api.md#end-a-block)).

### Requests

A `get`, `post`, `put` or `delete` function sends one request, then runs its steps in order on the response. A step
that fails ends the function there, and the steps after it do not run.

- **URL and headers.** The URL and each header value are templates, filled in once before the first attempt. A URL
  that is not a URI fails the request immediately, without an attempt. A request sends the headers the specification
  declares, and those [dc adds](#the-headers-dc-adds) where it declares none.
- **`body text`** is a template filled in once and sent in the JVM's default charset, UTF-8, with no
  default `Content-Type`. A `header Content-Type` line sets one. **`body form`** is the same, with the
  `Content-Type` `application/x-www-form-urlencoded`. The values filled into a form are not URL-encoded, so write
  the form exactly as it is to be sent.
- **`part`** lines make one multipart body (`multipart/form-data`, with a random boundary). The value and the file
  name of a part are filled in as every value is. A text part is sent in UTF-8 regardless of the charset it names, and
  a file part is sent without a `Content-Type`. A charset the JDK does not have is rejected (`lower.unknown-charset`).
- A `put` sends its body as a `post` does. A `get` and a `delete` send none, and a body on one is rejected
  (`lower.body-not-sent`).
- **`accept`** declares which responses succeed. Without it, only a `200` succeeds. With it, each status code of its
  list and ranges succeeds, any whole number from 100 to 599 (`accept 200, 429`, `accept 200..299`). With
  `when query is "a", "b"`, a code succeeds only when the query of the body returns one of the values. A code that one
  `accept` line accepts without `when` succeeds regardless of other lines.
- **A response `accept` rejects** fails the attempt. The failure's message masks the URL's query and the secret
  headers, and describes the body by its size and type only. `accept` applies only to a response with a status: a fetch
  without one, which a plug-in fetcher may return ([Fetchers](#fetchers)), succeeds.
- **Attempts.** An attempt fails when no response arrives within `data.collector.http.request-timeout` (`PT15S`), when
  the connection is refused, or when `accept` rejects the response. A failed attempt is retried after
  `data.collector.http.retry-wait` (`PT0.15S`), up to
  `data.collector.http.attempts` attempts (3). Then the request fails with `No response received`, and the
  last failure as its cause. An abandoned attempt, after a timeout, a stop or a failure of the run, is aborted and its
  connection closed. Every attempt passes through its host's limiter
  ([Limits](#limits)).
- **`retry while status every duration`** resends a `get` after the wait while its response has that status, any
  from 100 to 599, with no limit on the count. The wait is a [duration](core.md) such as `5s`, and
  `lower.out-of-range` in [Codes](#codes) defines which waits dc rejects. `retry while` on any other method is rejected
  (`lower.retry-not-taken`). Like `accept`, it applies only to a response with a status.
- **Under a `retry while`**, every request of the `get`'s steps, to any depth and with any method, follows the
  rule of the nearest such `get`. A `retry while 429` or `retry while 503` removes that status from the busy-source
  rules, and each resend also waits for any host pause.
- **`signed by`** gives the request its own signer instead of the source's ([Signers](#signers)). Such a
  request must go to the source URL's origin.
- **`fetch with`** names the fetcher that the request goes through, with its options, instead of `http`, dc's own
  ([Fetchers](#fetchers)).
- **The response.** dc decodes every response body, enforces its maximum size and determines its document kind
  ([The response body](#the-response-body)). When a `get` splits its items with `json-items` or `xml-items`,
  its body is written to a temporary file, which the items are read from. The file is deleted when its function's
  steps have ended, successfully or not, and when the request fails.

### The headers dc adds

dc identifies itself honestly and sends the headers a well-behaved client sends. It never poses as a browser. It adds a
header only when no `header` line names it, case-insensitively: not the source's (or the worker's, where those apply),
not the request's login's and not the request's own. A header that a signer returns is not added either.
So one line in the specification sets any of them for one source.

| Header | What dc sends |
|---|---|
| `User-Agent` | `data-collector/<version>`, or `data-collector/<version> (+<contact>)` when `data.collector.http.contact` is set; `data.collector.http.user-agent` replaces the whole value when it is set |
| `Accept` | a media type determined by what reads the response (below) |
| `Accept-Encoding` | `gzip, deflate`, which dc [decodes](#the-response-body); only through `http`, never to a plug-in fetcher |
| `Accept-Language` | the value of `data.collector.http.accept-language`; none when it is not set |

dc sends neither `Cache-Control` nor `Pragma`.

dc determines `Accept` from the function's source text before anything is sent, by what reads the response. The
response readers are the splits of `items` and `each`, the arguments of a `call` outside them, `next`, `stop when`, the
`start` of a feed (for the request that fetches it), `accept ... when`, and the `next` and `expires` of a login's
request. A query of an item or of an element of `each` reads no response. `body` reads the response wherever it appears,
and `regex` reads what the previous query reads.

| Reader | `Accept` |
|---|---|
| `jq` | `application/json` |
| `xpath` | `application/xml, text/xml;q=0.9` |
| `css` | `text/html, application/xhtml+xml;q=0.9` |
| a plug-in's language | the type the language accepts ([the SDK](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#the-media-type-it-accepts)) |
| anything else | `*/*`: nothing reads the response (it is only stored), more than one of the above does, or `body`, a `process` step, `json-items` or `xml-items` does |

A source that returns `406` for the media type dc chose, such as one that serves its JSON only under its own media
type, needs a `header Accept = "..."` line with its type. An item stream reads a file, which a source often serves under
its own type, such as `application/gzip` for a compressed download, so dc accepts any type there. The limiter
classifies an HTML page as a block only by an `Accept` that the specification declares, never by one dc added
([Retries and blocks](#retries-and-blocks)). Declare the line to have such a page counted as a block.

Every attempt and every redirect hop sends these headers. A hop that leaves out the source's or the login's headers
gets dc's value in place of a header those set. A signer reads them with the other headers. A request through a
plug-in fetcher receives them too, except `Accept-Encoding`, since a fetcher negotiates and decodes its own
coding. A dry run shows the headers the specification declares, and beside them, as `defaultHeaders`, those a run would
add.

### The response body

**Content coding.** dc decodes a response's `Content-Encoding`, `gzip` (or `x-gzip`) or `deflate`, as it reads the
body. So queries, `store`, the size in the [manifest](../glossary.md#manifest) and `blocked when body under` all see
the decoded body. A response with another coding, or with more than one, fails the request immediately
(`response.coding`). A `header Accept-Encoding` line that requests another coding does not make dc decode it. A file
that is itself compressed (`Content-Type: application/gzip` and no `Content-Encoding`) is content: `store` stores it
unchanged, and only `json-items` and `xml-items` unzip it to read it.

**Maximum body size.** dc counts the decoded bytes as they arrive. A body over the maximum fails the request
immediately (`response.too-large`), is not retried, and stores nothing.

- A body dc buffers or stores whole: `data.collector.http.max-body-bytes`, 256 MiB.
- The file that `json-items` or `xml-items` reads, a gzip file unzipped: `data.collector.http.max-stream-bytes`,
  8 GiB.
- The response to a login's request, an `oauth` login's too: 1 MiB.

Each redirect hop has the same maximum, and so does the body a plug-in fetcher returns.

**The kind of a document** ([document kind](../glossary.md#document-kind)) comes from the response's `Content-Type`.
Only when there is none, or it is `application/octet-stream` or `binary/octet-stream`, dc reads the first bytes. It
looks for PDF, PNG, JPEG, GIF, WebP, gzip and ZIP (and identifies a Word, Excel or PowerPoint document by its entries),
then HTML, XML (`<?xml`), JSON (`{` or `[`), other text, and otherwise classifies it as unknown binary content. The URL
never decides.

| Kind | Which |
|---|---|
| `html` | HTML and XHTML |
| `xml` | XML and `+xml` |
| `json` | JSON, `+json` and lines of JSON |
| `text` | any other `text/*` |
| `other` | any other media type, which a query reads unchanged |
| `pdf`, `docx`, `xlsx` | those formats, binary; and so `pptx`, `png`, `jpeg`, `gif`, `webp`, `gzip` and `zip` |
| `binary` | other images, audio, video, fonts, the older Office and OpenDocument formats, and unknown binary content |

A query does not read a binary document. A split, a value, `body`, `accept ... when`, `json-items` and `xml-items` of
one fail before they run (`query.binary-document`), with a message that names the kind and never the content.

`store` stores a binary document unchanged. The manifest of a stored response (not of an item, which is re-serialized)
has its `kind`, `size` and `sha-256`, and the response's `Last-Modified`, `ETag` and `Content-Encoding` when it sent
them. The stored content is always decoded. Its `Content-Encoding` records the coding used in transfer, so the content
is never decoded again.

### Feeds

A `feed` collects from a source page by page. It sends one request for each [page](../glossary.md#page), runs its steps
on each page's response, and advances its [paging value](../glossary.md#paging-value), which its URL reads, from page
to page. A feed is a function, and it is called as any function is.

<!-- fragment -->
```dc
feed orders "/orders?page=${page}&size=${pageSize}" {
  start page = 0
  items jq '.orders[]' key jq '.id' {
    store order
  }
  next page = jq '.page' + 1
  stop when jq '.page + 1' >= jq '.totalPages'
}
```

- **The request lines** (`auth`, `header`, `signed by`, `fetch with`, `body` or `part`, `retry while`, `accept`) are
  those of a request, and every page sends them. A feed sends `get` requests. Its URL must read the paging value: a
  URL that does not would request the same page repeatedly, and is rejected (`variable.paging-unread`).
- **`start name = value`** sets the paging value of the first page, with its type: `start page = 0` is the number
  0. **`start name = get "url" query`** fetches it from the source. The request is sent once, with the feed's request
  lines, and the query reads the first paging value from its response, as in [the example](#an-example). A start reads
  the parameters, the specification's and the feed's, and never the paging value. A start that returns `null` requests
  no page, and the feed ends.
- **The steps** run on each page's response, as a request's steps do. A page sees the parameters and its paging value,
  under its name.
- **`next name = query`** reads the next page's paging value from the page, with its type. With `+ n` or `- n`
  after the query, it is the query's whole number plus or minus `n` ([Values of a run](#values-of-a-run)). The name
  is the start's. A feed has one paging value, and a `next` with another name is rejected (`check.next-name`).
- **`stop when query op query`** compares two values of the page with `=`, `!=`, `<`, `<=`, `>` or `>=`. One rule
  applies regardless of which query returned the values. A whole number, `true` or `false` alone is a query that
  evaluates to itself (`stop when jq '.last' = true`). A number is a number of any type (`2` equals `2.0`), and so is a
  text that parses as one: an optional minus, digits, and an optional decimal part after a point (`"10"`, `"-2.5"`),
  with surrounding spaces ignored. XPath, regex and CSS return text, and their `"10"` is the number 10, so `"10" >= "9"`
  is true and `"2" >= "10"` is false.
  - `<`, `<=`, `>` and `>=` compare numbers only. A value that is not a number (a text that does not parse as one, a
    boolean, `null`, a list) fails the page, with a message that names the feed and the side, never the value.
  - `=` and `!=` compare two numbers as numbers (`"2"` equals `2`), and any other two values unchanged. A text
    equals the same text, a boolean the same boolean, and `null` only `null`.

  A name that is not in the feed's scope is rejected before the run (`variable.unset`).
- **`carry name = query`** reads a value on the page where the [pass](../glossary.md#pass) ends, and the next pass with
  the same values starts from it ([Carried values](#carried-values)).
  **`carry name = started minus d as "pattern" in "zone"`** carries the time the pass started instead ([A carried
  time](#a-carried-time)). A feed may carry more than one value.
- **`restart when status n, ...`** lists the statuses with which the source rejects a starting point that
  an earlier pass left, so that the feed restarts ([Starting over](#starting-over)).

**A feed ends** at the first of these, and only there:

1. a page's `next` returns `null`, which a `jq` or `css` query also returns when it finds nothing (an `xpath` query that
   finds nothing fails the step, [xpath](xpath.md#input-and-result));
2. a page has no items, because its `items` step finds none (a feed without an `items` step continues until 1 or 3);
3. its `stop when` is true on a page.

The page that ends the feed is complete, and it is stored when it has items. `stop when` is evaluated after the page's
steps. A page without items ends the feed before `stop when` is evaluated.

**Pages complete in order.** The next page is requested once the previous page's steps are done and the feed
does not end there. The task's read-ahead setting limits how far ahead the feed reads ([Task settings](#task-settings)).
With 0, the default, the next page is requested when the previous page is complete. With `n`, the feed reads ahead
while fewer than `n` positions, counted over all pages so far, are still unpublished.

**Every complete page is stored.** Its response body is written to the topic `<topic>-pages` under the content key
`page`, with its [page mark](../glossary.md#page-mark) beside it. A later run resumes from it
([Resuming](#resuming)). A page that the entry limit cut is not stored.

#### Carried values

A feed's pass ends where its paging ends. A later run reads the feed's last page again to check whether the source
grew ([Resuming](#resuming)), which suits a source whose last page grows. A source that provides a link or a time for
fetching changes since then needs the next pass to start from a value the previous pass ended with. `carry` declares
which:

<!-- fragment -->
```dc
feed changes "${link}" {
  start link = "https://api.example.com/orders/delta"
  items jq '.orders[]' key jq '.id + "@" + (.version // "deleted")' {
    store order
  }
  next link = jq '.nextLink'
  carry link = jq '.deltaLink'
}
```

- The query is evaluated on the page where the pass ends: its `next` returns `null`, its `stop when` is true, or it has
  no items. A page that the entry limit cut ends no pass.
- The values are stored in the pass's `end` record ([Page documents](#page-documents)), once every entry of the pass is
  written. A query that finds nothing there fails the run (`carry.missing`), and no `end` is stored, so the next run
  reads that page again. A value longer than 64 KiB, as text in UTF-8, fails the run too (`carry.too-long`). A
  message names the feed and the value's name, never its content.
- The name is the feed's paging value, or a parameter of the specification (`check.carry-name`), and a feed carries a
  name once. A carried paging value is the first page of the next pass, and the start is not evaluated. A carried
  parameter replaces the parameter's value in the feed, and the start runs with it. The feed need not read it: a
  feed that carries a parameter it does not read lists every page again in each pass, as the first pass did.
- A value the task supplies for the parameter (`PUT /tasks?since=...`) overrides the carried value for that run. That is
  how a window is run again.
- A carried value is stored, so it is never secret: its value is a query of a response, and a carried parameter whose
  name is secret, or whose default reads a secret, a setting or a call, is rejected (`check.carry-secret`).
- Carried values are scoped to the values of the feed's parameters: a pass with other values starts from the start. A
  pass that a later run resumes keeps the values it started from.

#### A carried time

A source that lists what changed since a time needs the next pass to request changes from when the previous pass
started:

<!-- fragment -->
```dc
parameter since = "2026-12-01T00:00:00Z"

source "https://api.example.com"

feed changed "/records?changed-since=${since}&page=${page}" {
  start page = 1
  items jq '.records[]' key jq '.id + "@" + (.version | tostring)' {
    store record
  }
  next page = jq '.nextPage'
  carry since = started minus 10m as "uuuu-MM-dd'T'HH:mm:ss'Z'" in "UTC"
}
```

- `started` is the time the pass started, from the worker's clock. The `pass` record stores it (`"started"`), and a
  pass that a later run resumes keeps its original start time.
- `minus d` subtracts an overlap from it (`10m`; a duration as `retry while` writes it, more than zero), for a change
  the source shows late.
- `as "pattern"` formats it with a pattern of Java's `DateTimeFormatter`, `uuuu-MM-dd'T'HH:mm:ssxxx` when it is omitted
  (`2026-12-10T07:50:00+00:00`); `in "zone"` sets the zone, `UTC` when it is omitted. The pattern has a fixed width in
  its zone, so two values compare as text as they compare as times: a pattern that Java cannot parse, or whose text
  varies in width (the name of a month, or an offset written `Z` in one season and `+01:00` in another), is rejected
  (`check.carry-pattern`), and so is a zone Java does not know (`check.carry-zone`). Write the parameter's default
  in the same pattern.
- A pass from a carried time with an overlap lists again what the previous pass listed in the overlap, and skips
  those positions: every position the previous pass listed on its pages, both those it wrote and those it skipped in
  turn, read back from the page topic, from that pass's `pass` record to its `end`. A page of more than 10,000 entries
  stores no hashes, and its positions are not skipped.
- Only a `carry` line accepts the value `started`; a name `started` cannot be carried by name.

#### Starting over

A source may no longer have what an earlier pass left: a delta link that expired, for which it returns `410`, or a page
it removed. `restart when status 410` lists such rejection statuses, each a 4xx or a 5xx, each once
(`check.restart-status`). It cannot list the statuses dc handles itself: a `401` renews the login, and a `429` or a
`503` makes the host's limiter wait and retry ([A busy source](#a-busy-source)), so neither indicates that the pass's
starting point is gone.

- It applies to the first request of a pass that starts from what an earlier pass left: a carried value, the last
  page of an ended pass read again, or the start page of a pass that a later run resumes. Any other request
  rejected with such a status fails like any other rejection.
- The feed then starts a new pass, which replaces the rejected one: from the start of the pass, with the values it
  carried, when a resumed pass was rejected at a later page; otherwise from the feed's start, without carried values.
  The new pass skips every position the rejected pass wrote, read back from the topic. A position the source returns
  again in the new pass that the rejected pass did not write is written again, as in any new pass.
- Its `pass` record states this: `"from":"restart"` and `"status":410`, so a reader of the page topic sees where the
  source restarted.
- A second rejection in a run fails the run: the new pass's first request is not retried.
- A feed with a restart line stores the pass's starting paging value in every record of the pass (`start`), so a
  resumed pass knows where to restart.

A journey by requests uses the same line, once in its block, and restarts at its first request
([A journey by requests](journey.md#a-journey-by-requests)).

**A feed returns nothing** to its caller. The call passes it its parameters: the arguments are read once from the
caller's document, and they are the same on every page. A feed that is the start function takes no parameters
(`check.start-parameters`).

### Steps

A request or a feed runs its steps in order on its response: `items`, `store`, `call`, `each` and `process`.

**`items split key query { ... }`** splits the response into items. Each item gets its key, read by `key` from the item
and bound to the name `key`, and its own `var` lines, read from the item, each seeing those before it. A response
without items runs no item: the function's later steps do not run, and in a feed the feed ends. A request has at most
one `items` step directly in it (`check.more-than-one-items`), and an `items` step never appears inside another `items`
or an `each`, in its function or through calls (`check.nested-items`).

The items are counted first. Then each item's steps run on their own thread, at most
`data.collector.worker.threads` items concurrently (the number of processors plus two by default). For a response split
by a query, the run waits for the items after every `data.collector.worker.item-batch` items when that key is set, and
for `json-items` or `xml-items` after every thousand. Once an item has failed, or the task's entry limit has ended the
stream, no more items start, and the rest of the response is not read.

**`store key`** buffers content under the position of the enclosing item, with the
[content key](../glossary.md#content-key) `key`. A name is the key as written (`store entry` stores under `entry`),
and a string is a template that the item's values fill in. Directly in `items`, it stores the item itself, with the
state of its `with` block, each value a template.

In an `each`, or in a function called from the item, it stores its
function's response, without state. An item that stores nothing produces no message and blocks nothing. The content
key `manifest.json` is reserved for the store's message manifest: a `store` whose key is `manifest.json` fails the run
instead of replacing the manifest.

A `store` must be inside `items` on every call path from the start function (`check.store-outside-items`).

**`call function(name = query, ...)`** runs another function. The function declares its parameters:
`get customer(id) "/customers/${id}"`. A call passes each parameter of the function and nothing else
(`check.missing-argument`, `check.unknown-argument`). Each argument is read from the document of the calling step
(its function's response, the item, or the element of an `each`), with the names the step sees. A name alone,
`call customer(id)`, passes the value of that name, as `id = id` does, and `id = key` passes the item's key.

The called function sees its parameters, the specification's, its paging value when it is a feed, and the values its
login provides. It sees nothing of its caller and returns nothing. A request function fetches its own response, and its
steps read that response. So a call nested to any depth reads what its own function fetched, and a step after a call
reads its own function's response.

**`each split { ... }`** runs its steps for each element of its step's document, sequentially, on the
current thread. Its split, and every query under it, runs without the step's names, so it takes no binding
(`query.binding-out-of-scope`).

**`process "name" yields names`** runs a [processor](../glossary.md#processor) of the deployment, found by its name.
A new processor is instantiated for each step, and no class is loaded by a name from a specification. The processor
receives the response of the step's function and the names the step sees. The names it returns are visible to the later
steps of the function, and to the arguments of their calls. The step fails when a name it `yields` is missing from them.

A processor can return any name, so validation reports no name read after a `process` step in its function as
unset. Such a read is neither rejected nor warned about, and it fails the run when the processor did not set the name.
A function called by the step's function sees only the arguments of the call. How to write and install a processor
is in [A processor](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#a-processor).

The example below combines the steps. A `post` searches for open orders and splits them into items. Each order
is stored with a state value, its lines are fetched by a call, and each attachment of the order is fetched by
a call in an `each`. The token is a [secret](../glossary.md#secret) that the operator binds to the API's origin.

```dc
specification ORDERS "Orders and their lines" {
  uses api 1, jq 1
  topic "orders"
  parameter token = secret 'orders.token'

  source "https://api.example.com/v1" {
    header Authorization = "Bearer ${token}"
  }

  post orders "/orders/search" {
    header Content-Type = "application/json"
    body text "{\"status\": \"open\"}"
    accept 200, 404
    items jq '.orders[]' key jq '.id' {
      var customer = jq '.customer.id'
      store order with {
        customer = "${customer}"
      }
      call lines(id = key)
      each jq '.attachments[]' {
        call attachment(
          href = jq '.href',
          attachmentId = jq '.id'
        )
      }
    }
  }

  get lines(id) "/orders/${id}/lines" {
    retry while 202 every 5s
    store lines
  }

  get attachment(href, attachmentId) "${href}" {
    accept 200, 410
    store "attachment-${attachmentId}"
  }
}
```

Each order becomes one message at its position, the order's id. It contains the documents `order`, `lines`, and one
`attachment-<id>` for each attachment, since the content key of the last `store` is a template that the attachment's
id fills in. The function `lines` retries every 5 seconds while the source returns `202`, which means the lines are
not ready yet.

### Task settings

Four task settings control how a run executes, not what it collects: `limit`, `read-ahead`, `debug` and `previous`.
These [task settings](../glossary.md#task-settings) are passed as query parameters of `PUT /tasks`, never declared in
the specification, so a specification cannot have a parameter with one of those names (`check.reserved-name`). Every
other query parameter sets a parameter of the specification.
[Task settings](../user/rest-api.md#task-settings) in the REST API describes each and its default.

### Queries

A query reads a value or a list of parts from a document. In a pipeline `a | b`, the result of `a` is the input of
`b`.

A query in a query language is the language's name and its text in a raw literal: `jq '.id'`. The `uses` line names
the language with its version, `uses api 1, jq 1`, and a query of a language the line does not name is rejected at the
query (`spec.not-in-uses`). The name is looked up among dc's query languages and those a deployment adds as
[plug-ins](../glossary.md#plug-in). A specification never names a class. A language that dc does not have is rejected
at the `uses` line (`spec.unknown-feature`), and a query the language cannot parse is rejected at the query
(`query.syntax`).

A language reads the current document (the response, the item, or the element of an `each`), or, as `regex` does, the
text of the previous query in the pipeline. An item split by one language is read by another from the bytes the
first serialized for it. An item of `css` read by `jq` is its HTML read as JSON, and it fails.

The terms of `api`:

- **A name** alone evaluates to the value of that name, with its type (`id = key`). **A whole number, `true` or
  `false`** alone evaluates to itself. Neither takes an input, so neither appears after a `|` (`model.misplaced-term`).
- **`body`** returns the body of the function's response as text, such as a token that a login's request returns:
  `next token = body`.
- **`json-items`** and **`xml-items`** split a large body without loading it into memory. They are allowed only as the
  split of an `items` step directly in a request or a feed (`check.misplaced-stream-items`). `json-items` returns each
  object of a top-level JSON array; query the items with jq. An element that is not an object, such as a `null`,
  fails the step, by its index and its kind. `xml-items` returns each child element of the root as
  its own document, parsed without namespaces as XPath parses a body, with the namespace declarations of the root.
  `<orders><order>...</order></orders>` returns each `order`, queried as `/order/id`.

**A value keeps its type.** Each query language defines which values and types it returns. A paging value, a call's
argument, an item's `var` line and a binding have a typed value. `stop when` and a `next` parse a number that
XPath, regex or CSS returns as text as a number. An item's key, its position, is the text of its value, and so are the
input of a regex and the value that an `accept` line's `when` compares. [The core](core.md) defines how a value is
written into a text.

**Bindings.** A query's text is never a template. A `${` in the text of a query that reads the document is rejected
(`query.template`). A run value reaches a query through a **binding**, `with { name }` or
`with { name = other }`, which the query reads as `$name`. A binding on a query of a language that accepts none is
rejected (`lower.bindings-not-taken`), and so is a binding the query cannot read as `$name` (`query.binding-name`). A
binding of a name that is not in the function's scope is rejected before the run (`variable.unset`).

A query whose bound name the run has not set, after a `process` step, fails the step with a message that names the
binding and the name, never a value.

Here the folder to list, `root`, is a parameter of the specification, and the query that finds its id binds it:

```dc
specification FILES "Files of a folder" {
  uses api 1, jq 1
  topic "files"
  parameter root = "/inbox"

  source "https://files.example.com/api"

  get folders "/folders" {
    call files(folderId = jq '.[] | select(.path == $root).id' with { root })
  }

  feed files(folderId) "/folders/${folderId}/files?page=${page}" {
    start page = 1
    items jq '.items[]' key jq '.id' {
      store file
    }
    next page = jq '.paging.page' + 1
    stop when jq '.paging.page' = jq '.paging.totalPages'
  }
}
```

## Values of a run

In addition to [the values of the core](core.md), `api` accepts these where its grammar allows them:

- **A query** appears in the arguments of a call, the key and the `var` lines of an item, a feed's `next` and
  `stop when`, a login's `next` and `expires` ([`auth`](auth.md)), the `when` of an `accept`, and the splits of
  `items` and `each` ([Queries](#queries)). A name alone is a query that evaluates to the name's value, and a whole
  number, `true` or `false` alone is one that evaluates to itself (`stop when jq '.count' = 0`).
- **A `next` adds a whole number.** `next name = query + n`, or `- n`, is the query's whole number plus or minus
  `n` (`next page = jq '.page.number' + 1`). A text that parses as a whole number counts as one, since XPath and regex
  return text. Any other value fails the page, and so does a sum that overflows a 64-bit integer. A query that
  returns nothing yields nothing, and the feed ends. Write any other arithmetic in a query language:
  `jq '.page + 1'`.
- **Comparisons** appear in `stop when` only: `=`, `!=`, `<`, `<=`, `>` and `>=` between two queries ([Feeds](#feeds)).

A request with a `null` in its URL, a header or its body is never sent, and a content key or a state value with a
`null` is never published. dc never writes "nothing" into a text.

**When a value is filled in.**

| When | What is filled in |
|---|---|
| the worker is built | the defaults of the parameters, the topic and the source's URL, once |
| each request | the source's headers, the request's URL, headers, body and `part` lines, and its fetcher's options, once before its attempts |
| each attempt | the arguments of a signer |
| a login is needed | the origins a login lists and the lines of an `oauth` login, when a request first needs them |
| a feed starts | the feed's `start`, when it starts without a page mark to resume from |
| each page | a feed's `next` and `stop when` |
| each `store` | the key and the state of the `store` |

**Scope.** A value sees the names of the step it is in: the parameters of the specification and of its
function, a feed's paging value, an item's `key` and `var` lines, and the names a previous `process` step in its
function set. A read of a name that is not in scope is rejected before the run
([Unset variables](#unset-variables)). After a `process` step, a name that is not set fails the
step with a message that names it, never a value.

**Secret values.** A [setting](../glossary.md#setting) is how a credential reaches a specification, and a function may
compute a signature or a token. So a value that contains one is secret, regardless of its name. These are secret:

- a parameter whose default reads a setting, makes a call, or reads a secret name, also as an argument of a call;
- a parameter of a function that a call passes a value that reads a secret name of the caller (a name, or a binding of
  a query), and a `var` of an item that reads one, in that function only, also through calls in `items` and `each`
  and calls of feeds;
- a header of the source, of a function or of a login's request whose value reads a setting, makes a call or reads a
  secret name;
- the arguments of a signer and the names they read, everywhere, and the headers a signer adds.

A secret parameter of a feed is not included in its page mark. Secret values are masked wherever a run masks a secret
([Redaction in logs and responses](../user/security.md#redaction-in-logs-and-responses)). The URL that a
dry run shows writes each secret name, each setting and each call as `****`.

## Credential origins

A source's credentials are sent only to the hosts they are for, by [origin](../glossary.md#origin): the scheme, host
and port of a URL, the port being the scheme's default when the URL names none. So `https://api.example.com/v1` and
`https://api.example.com:443/v2` are one origin, and `http://api.example.com` and `https://files.example.com` are two
others. [Credential scope](../user/security.md#credential-scope) gives the rule of each credential, and the
operator's bindings of secrets, keys and logins. In short:

- The source's `header` lines (or the worker's headers that replace them) and its `signed by` go only to the source
  URL's origin.
- A login's headers, its session and its cookies go only with a request that names the login (`auth`), to the
  source's origin or an origin the login lists with `for` ([`auth`](auth.md)).
- A request with its own `signed by` must go to the source's origin.
- A request's own `header` lines go with it to any origin, but a header that reads a secret goes only to an origin
  the secret is bound to.
- The headers [dc adds](#the-headers-dc-adds) go with every request.

So a next link to another host is sent with its own headers and those dc adds, and nothing else. These requests fail
before they are sent, with a message that names no URL, header or value:

- a request that names a login and goes to an origin the login is not for ("The login session is not for the host
  of this request");
- a request with its own signer that does not go to the source URL's origin;
- a request that reads a secret not bound to its origin ("The secret name may not go to https://host").

When the specification states the URL's origin, validation rejects the first two before the run
(`check.not-for-host`, at the URL). The specification states the origin when the URL has no `${`, starts with `/`, or
has its scheme, host and port before its first `${`. A URL whose origin comes from a value is checked when it is filled
in. A request with its own signer in a specification without a source is rejected too (`check.no-source`).

**Without a source**, a request that names a login goes only to an origin the login lists with `for`, and the
worker's headers go with every request except a login's own.

This request names the login `session` and goes to a host other than the source's:

<!-- mistake: check.not-for-host -->
```dc
specification LOGIN "A login to another host" {
  uses api 1, jq 1, auth 1
  topic "login"

  source "https://api.example.com"

  auth session {
    post "/login" {
      body form "user=a"
      next token = jq '.token'
    }
    header Authorization = "Bearer ${token}"
  }

  get list "https://api.example.org/list" {
    auth session
    items jq '.items[]' key jq '.id' {
      store item
    }
  }
}
```

`POST /specifications/validate` rejects it:

```http
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "check.not-for-host",
    "address" : "list",
    "field" : "url",
    "range" : null,
    "line" : 15,
    "column" : 12,
    "message" : "The login session is not for the host of the request list: a login's headers go to the origin of the source's URL and to the origins it lists with for, and this URL goes to another"
  } ]
}
```

## Redirects

The HTTP client follows no [redirect](../glossary.md#redirect). dc follows each one itself, one hop at a time. Each
hop goes through its own host's limiter, carries only the credentials allowed for its origin, and
passes the [address guard](../glossary.md#address-guard).
[Redirects and credentials](../user/security.md#redirects-and-credentials) describes what a hop carries, and
[The address guard](../user/security.md#the-address-guard) which hosts a hop may reach.

- **What is followed.** A `301`, `302`, `303`, `307` or `308` response with a `Location`, which neither the request's
  `accept` nor its `retry while` matches, is followed to its `Location`, resolved against the URL of the hop that
  returned it. A `303`, and a `301` or `302` after a `post`, becomes a `get` without the body. A `307` and a `308` keep
  the method and the body.
- **What is a final response.** Any other `3xx`, a `3xx` without a `Location`, a `304`, and a `3xx` that `accept`
  accepts are final responses. With `data.collector.http.redirects.max` set to `0`, a redirect is the final response.
- **What fails the request** immediately, without another attempt: a hop past the maximum
  (`data.collector.http.redirects.max`, 10; `redirect.too-many`), a hop back to a URL the request was sent to before
  with the same method (`redirect.loop`), a hop from `https` to `http` (`redirect.https-to-http`), a `Location` that
  is not an `http` or `https` URL with a host (`redirect.bad-location`), a hop that would carry a secret to an origin
  it may not go to (`redirect.secret`), and a hop to an address dc must not reach (`address.refused`). The message
  names origins, never a path or a query.
- **Each hop** acquires a permit at its own host's gate, with the run's limits for that host, and its response is
  classified with that host's signals. A hop that fails fails the attempt, and the next attempt starts again at the
  request's own URL.
- **On the stream.** The manifest records the requested URL (`url`), and after a redirect `final-url`, the
  URL of the last hop, and `redirects`, the number of hops. A last hop at another origin than the request's is recorded
  by its origin only, `https://files.example.com/****`, since a pre-signed URL's signature is a credential while it
  lasts; a crawl records it whole ([crawl 1](crawl.md)). The status, the headers and the body are the last hop's, and a
  page's `next` and the queries read the last hop's response.
- **A fetcher** does not follow redirects itself. dc follows a redirect the fetcher returns with the same fetcher
  ([Fetchers](#fetchers)). The requests of an `oauth` login follow none, and a redirect fails the login
  ([`auth`](auth.md)). A dry run follows none either ([A dry run of one page](#a-dry-run-of-one-page)).

## Signers

A [signer](../glossary.md#signer) adds the headers that sign a request, as a service with its own security scheme
requires: an HMAC of the request, an AWS-style signature, a timestamp and a nonce. A signer provider is a plug-in of
the deployment and a language feature. The `uses` line names it with its version, and its document lists its
signers, their arguments and the headers each adds. The server image has no signer provider;
[A request signer provider](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#a-request-signer-provider) describes how to write one,
and [Adding plug-ins](../user/operations.md#adding-plug-ins) how to install one.

A source whose requests a provider named `hmac` signs. The server image has no such provider, so the block is not
validated as dc source text:

```text
specification SIGNED "A signed API" {
  uses api 1, jq 1, hmac 1
  topic "signed"
  parameter hmacSecret = secret 'api.secret'

  source "https://api.example.com" {
    signed by hmac.sha256(keyId = 'collector', secret = hmacSecret)
  }

  get list "/list" {
    items jq '.items[]' key jq '.id' {
      store item
    }
  }
}
```

- **Where it appears.** In the source, it signs every function request to the source URL's origin. On a
  request or a feed, it signs that request instead of the source's signer, and the request must then go to that origin.
  On a login's request, it signs that request, to any origin. Each location has at most one.
- **Its arguments** follow the rules of a call's arguments ([the core](core.md)), each by its name: a name, `'text'`,
  a whole number, `true`, `false` or `setting 'key'`. A name alone passes the value of that name (`keyId` is
  `keyId = keyId`). A secret reaches a signer through a parameter whose default is `secret '...'`, which must be bound
  to the signed request's origin (`data.collector.credentials.<name>.origins`). In the source's signer a name is
  a parameter of the specification, in a function's a name the request's URL sees, and in a login request's a name
  the login sees.
- **An argument of the type `key`** is the name of a private key in the worker's secrets provider, written as
  `'text'`. The signer gets a key object that signs bytes and never exposes the private key. The key signs only for the
  origins the operator binds it to, `data.collector.credentials.<name>.origins`, so a specification cannot have a stored
  key sign for an origin it chooses.
- **Key refusals.** A key bound to no origin, or to issuers only (as a login's client key is), refuses the run
  before anything is sent ("The key 'name' in the argument key of the signer jws.sign is bound to no origin"). A
  request to another origin fails before it is signed or sent ("The key name may not sign a request to
  https://host").
- **Before the run** validation rejects a missing or unknown argument (`signer.arguments`), a signer the provider does
  not have (`signer.unknown`), and a provider that the `uses` line does not name (`spec.not-in-uses`).
- **When it is called.** Before each attempt, once the attempt has acquired its permit at the gate, with the request as
  it will be sent: its method, URL, headers and body. The headers it returns are added after every other header. A
  returned header that its provider does not declare, or no header at all, fails the request. A signer that throws fails
  the request immediately, with a message that names the signer and the exception class, never its message. A retried
  request is signed again.
- **Its values are secret**: its arguments, the names they read, and the headers it adds, which are masked wherever a
  run masks a secret header. A dry run calls no signer, and shows each header the signer adds as `****`.

## Fetchers

A [fetcher](../glossary.md#fetcher) fetches the response to a request. `http`, dc's own, sends the request with the
JDK's HTTP client. It is part of `api 1`, is the fetcher of every request without a `fetch with` line, and is never
named.

A deployment may add others as plug-ins, each a language feature. The `uses` line names it with its version, and
its document lists its options, their types and which are required. A fetcher handles what `http` cannot, such as a
page that requires a browser to render it. The server image has the fetcher `browser`, which renders a page in
Lightpanda ([Crawling](../user/crawling.md#script-rendered-pages-the-browser)).

```dc
specification RENDERED "Pages a browser renders" {
  uses api 1, css 1, browser 1
  topic "rendered"

  source "https://www.example.com"

  get page "/products" {
    fetch with browser(wait = 'load', selector = 'ul.products')
    items css 'ul.products > li' key css 'li::attr(data-id)' {
      store product
    }
  }
}
```

- **`fetch with fetcher(name = value, ...)`** appears at most once in a request or a feed. It names the fetcher and
  sets its options by name, with the rules of a call's arguments: a name, a text in quotes, a whole number,
  `true`, `false` or `setting '...'`. A name alone passes the value of the same name (`wait` for `wait = wait`). A
  feed's fetcher fetches each of its pages and the request of its `start`. A login's request always goes through
  `http`. A crawl accepts the line too, for its HTML pages ([`crawl`](crawl.md)).
- **Before the run** validation rejects `fetch with http(...)`, since `http` is never named, and a name on the `uses`
  line that is not a fetcher dc has (`fetch.unknown`). It rejects a fetcher that the `uses` line does not name
  (`spec.not-in-uses`) or that dc does not have (`spec.unknown-feature`).
- **Its options** are validated before the run: a missing required option, an unknown option, and a value of the wrong
  type are rejected. Then the fetcher validates the options the specification sets. One diagnostic reports every
  problem (`fetch.options`). The fetcher validates an option given as a name or a setting during the run.
- **No credential goes through another fetcher.** A fetcher may make its own requests (a browser fetches a page's
  scripts and images), which dc cannot sign and whose origins dc does not choose. So validation rejects, before the
  run, a request through a fetcher other than `http` that names a login (`auth`) or a signer (`signed by`)
  (`fetch.credentials`). It also rejects one whose URL starts with `/` when the source has a signer. A request that the
  source's signer would sign once the run fills in its URL fails at the request, before it is sent.
- **Only the request's own headers go to it.** The fetcher receives the request's own `header` lines, its body's
  `Content-Type` and the headers [dc adds](#the-headers-dc-adds). It never receives the source's headers or the
  worker's, which go only with requests through `http`. A secret header of the request's own is rejected before the run
  (`fetch.credentials`). A header is secret by its name (`Authorization`, `Cookie`, or a name with `key`, `token`,
  `secret`, `signature` or `password` in it) or by its value (a setting, a call, a secret name). A header that the
  deployment's `data.collector.secret-headers` makes secret fails the request before it is sent.
- **Where it sends.** A fetcher sends the headers it receives only to the request URL's origin, never with a
  sub-request to another. It follows no redirect: it returns the redirect as its response, and dc follows it with the
  same fetcher, as for `http` ([Redirects](#redirects)). dc checks a fetch that ends at a URL other than the request's
  like a redirect hop, against the address guard, before it reads the response.
- **Its own requests.** A request of the fetcher's own for a page, such as a script or an image a browser
  loads, goes only where the [address guard](../user/security.md#the-address-guard) allows, and waits for a permit at
  the [host limiter](#limits) as dc's own requests do. To the page's host it runs under the permit the page holds there,
  and to another host it acquires its own permit.
- **The limits of its own requests.** Such a request counts against the host's request rate (`at most n per second` or
  `per minute`) and its [budgets](#budgets-and-costs), by the cost line of its method and path. It waits out a host
  pause, and dc classifies its response for a busy source and a block. It is never retried. A request the limiter
  refuses (a block, a spent budget, or a start later than the attempt's remaining time) is not sent, and the page
  continues without it.
- **The fetcher changes nothing else.** The headers and their origins, the host limits, the attempts and their
  waits, a busy source, `accept` and `retry while` are dc's, and apply to the result of any fetcher. A fetcher receives
  each attempt with the request's method, URL, own headers and body, and the values of its options. A fetch without a
  status is a success: `accept`, `retry while`, a busy source's wait and a login's `401` apply only to a fetch with one.
- **A fetch that fails.** An attempt that takes longer than `data.collector.http.request-timeout` is cancelled and
  counts as failed, as one that throws does. A response file that arrives afterwards is deleted. A fetcher that its
  provider cannot open fails the request immediately, without more attempts, and so does every later request of the run
  through it.
- **The body.** A fetcher returns the body decoded, since it negotiates and decodes content codings itself. The body
  has the same [maximum size](#the-response-body) as one from `http`. dc passes the fetcher the maximum, and a fetcher
  that stops at it fails the request as an oversized `http` body does (`response.too-large`, no retry).
- **What is stored.** The body a fetcher returns is stored as an `http` body is, with the content type the fetcher
  reports, or its `Content-Type` header, or else `application/octet-stream`. The manifest of a document fetched through
  another fetcher has `fetch-info` instead of `http-info`: the fetcher's name (`fetcher`), the URL it ended at
  (`final-url`, by its origin only when that is another origin than the request's),
  its status when it has one (`status`), and what the fetcher reports (`details`).
- **Secrets.** An option that reads a setting or a secret name is secret. No option's value appears in a log, a message
  or a dry run's response.
- A dry run calls no fetcher. The saved response is the request's response, whichever fetcher it names, and its URL
  and headers are masked as for `http` ([A dry run of one page](#a-dry-run-of-one-page)).

## Unset variables

Validation of a specification, at `PUT /tasks` and at `POST /specifications/validate`, rejects a specification that
reads a name that is not in scope. It reports one `variable.unset` diagnostic for each location and name. Each
function is validated once, independently, since it sees only the values passed to it, regardless of its caller.
Validation checks:

- every name a value reads, in a string or as an argument of a call: a URL, a header, a body, the key and the state of
  a `store`, every line of an `oauth` login, a name alone in a query (`call f(id)`), the topic, the source's URL and
  headers, and the default of a parameter of the specification;
- every binding of a query;
- the `start`, `next` and `stop when` of a feed, and whether its URL reads its paging value
  (`variable.paging-unread`);
- each login used by a request reachable from the start function, once, in its own scope;
- the values a task supplies: a name that is not a parameter of the specification (`variable.unknown-parameter`), and a
  value its parameter's type does not accept (`variable.parameter-type`), with a message that names the type and never
  shows the value.

The scope of each part, as the engine runs it:

| Part | Sees |
|---|---|
| a parameter's default | the parameters written before it |
| the topic and the source | the parameters of the specification |
| a function | the parameters of the specification and its own, nothing of its caller |
| a feed's `start` | the parameters, the specification's and its own |
| a feed's page | the parameters and the paging value, under the start's name, in its steps, `next` and `stop when` |
| a call's arguments | the names its step sees |
| an item | its `key` and its `var` lines, each seeing those before it |
| a step after a `process` step | anything: a processor's output cannot be known before the run |
| a login | the parameters of the specification; its requests also the `next` values of the requests before them ([`auth`](auth.md)) |
| a login's other lines | the parameters of the specification: its `for` lines, and the lines of an `oauth` login |
| a signer's arguments | the names visible to the request it signs; the source's signer the parameters |
| a fetcher's options | the names visible to the request it fetches |

A setting is never reported, nor is the provider or the function of a call, since neither is a variable name. The
message names the variable and where it is read, and states what a function sees, never a value or source text. This
feed reads an unset name in its start, and its URL does not read its paging value:

<!-- mistake: variable.paging-unread, variable.unset -->
```dc
specification LOOP "A feed with two mistakes" {
  uses api 1, jq 1
  topic "loop"

  feed loop "https://api.example.com/items" {
    start from = "${never}"
    items jq '.items[]' key jq '.id' {
      store item
    }
    next from = jq '.next'
  }
}
```

`POST /specifications/validate` rejects it:

```http
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "variable.paging-unread",
    "address" : "loop",
    "field" : "url",
    "range" : null,
    "line" : 5,
    "column" : 13,
    "message" : "The URL of the feed loop does not read its paging value from: every page would request the same URL; write ${from} where the page goes"
  }, {
    "severity" : "ERROR",
    "code" : "variable.unset",
    "address" : "loop:start",
    "field" : "value",
    "range" : null,
    "line" : 6,
    "column" : 18,
    "message" : "The variable never is read by the start of the feed loop: a function sees the parameters of the specification and its own, its paging value in a feed, and the key and the variables of an item; nothing of its caller"
  } ]
}
```

## Invalid queries

Validation rejects a specification with an invalid query, with a diagnostic for each, at the query:

- a query its language cannot parse (`query.syntax`). The message shows the query's text, which is the
  specification's own, and the language's error;
- a split that returns one value (`query.not-a-split`): a query of a language that does not split, `body`, a name
  alone, or a whole number or a boolean;
- a `${` in the text of a query that reads the document (`query.template`);
- a binding that the query cannot read as `$name` (`query.binding-name`);
- a binding on the split of an `each`, or on a query under it, which runs without the step's names
  (`query.binding-out-of-scope`).

A split that does not compile is only a `query.syntax` error, and each query is reported once. Each query language
lists its diagnostic codes in its document. In this specification the split contains a template and the key has a stray
`]`:

<!-- mistake: query.template, query.syntax -->
```dc
specification FILES "Files of a folder" {
  uses api 1, jq 1
  topic "files"
  parameter rootFolder = "/inbox"

  get start "https://files.example.com/api/folders" {
    items jq '.items[] | select(.path == "${rootFolder}")' key jq '.id ]' {
      store item
    }
  }
}
```

`POST /specifications/validate` rejects it:

```http
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "query.template",
    "address" : "start#0:split",
    "field" : "text",
    "range" : {
      "start" : 28,
      "end" : 41
    },
    "line" : 7,
    "column" : 14,
    "message" : "A query string is not a template: the ${ at offset 28 is not evaluated; a value of the run is passed to a query with a binding, which the query reads as $name"
  }, {
    "severity" : "ERROR",
    "code" : "query.syntax",
    "address" : "start#0:key",
    "field" : "text",
    "range" : {
      "start" : 4,
      "end" : 5
    },
    "line" : 7,
    "column" : 67,
    "message" : "The jq query \".id ]\" does not compile: Encountered \" \"]\" \"] \"\" at line 1, column 5."
  } ]
}
```

The `range` of a query's diagnostic is its location within the query text; `line` and `column` give its location in the
file.

## Checks on the model

Before a run, dc checks whether the parts of a specification are structurally consistent (`check.*`), and whether dc
can run a consistent specification (`lower.*`). A finding is an error when a specification that has it cannot do what
it declares. It is a warning when the specification is legal and probably wrong.
`check.unreachable-function` and `check.header-case` are warnings, and a specification with only warnings is valid.
Every code is in [Codes](#codes). Some need more than their line there:

- `check.cycle` is reported once for each cycle, at the call that closes it, with the functions on it (`a -> b -> a`).
  The cycle is not followed.
- `check.store-outside-items`: a call path from the start function reaches a `store` outside any `items`: directly in
  a function, or in an `each` with no `items` around it on that path. A function called both from inside `items` and
  from outside is reported for the path from outside. A function unreachable from the start function is not
  followed, and is reported as unreachable only.
- `check.nested-items` holds in a function and through the calls that reach it.
- `check.misplaced-stream-items`: `json-items` or `xml-items` anywhere but as the split of an `items` step directly in
  a request or a feed. That is a key, a variable, an argument, an `each`, a feed's `start`, `next` or `stop`, a login's
  `next`, an `accept ... when`, or the input of another query.
- `check.header-name`: the name of a header that is not an HTTP token. A token is ASCII letters, digits and the
  characters ``!#$%&'*+-.^_`|~``, with no space. No request can be sent with another name.
- `check.reserved-name`: `key`, the key of an item, as a parameter of the specification or of a function, a paging
  value or a variable of an item; or `limit`, `read-ahead`, `debug` or `previous`, the task settings, as a parameter
  of the specification.
- `check.name-taken`: a parameter of a function, a paging value or a variable of an item with the name of another
  value the function already sees: a parameter of the specification, a parameter of its function, or its feed's
  paging value. One name is one value.
- `check.not-for-host`: a request whose URL, as the specification writes it, goes to an origin its login or its own
  signer is not for ([Credential origins](#credential-origins)).
- `check.too-large`: more than 100 000 steps along the call paths of the model, or an address more than 1 000 segments
  deep.
- `limits.*`: a limits block that breaks a rule of [Limits](#limits) or [Budgets and costs](#budgets-and-costs).

A finding that depends on the call path (a cycle, a `store` outside `items`, an `items` inside `items` through a call)
is reported once, at the first path that reaches it. Every other finding is reported in every function, reachable or
not. A login is checked as a request function is: the names of its headers and of its requests' headers, the `when`
queries of its `accept` lines, and a `json-items` or `xml-items` in a `next` or an `expires`.

A message contains only ids and names, never the content of a string or a query. The checks never throw, and they are
bounded: a cycle is not followed, and past their limits they stop with `check.too-large`. The implementation of the
checks is in [The engine](https://github.com/descoped/data-collector-project/blob/master/docs/developer/engine.md#the-compile).

This source declares statuses that dc handles itself, and starts above its cap:

<!-- mistake: limits.built-in-busy, limits.reserved-status, limits.start-above-cap -->
```dc
specification RULES "Limits a text cannot claim" {
  uses api 1, jq 1
  topic "rules"

  source "https://api.example.com" {
    limits {
      at most 2 at once
      start with 4 at once
      busy when status 429
      blocked when status 404
    }
  }

  get list "/list" {
    items jq '.items[]' key jq '.id' {
      store item
    }
  }
}
```

`POST /specifications/validate` rejects it:

```http
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "limits.built-in-busy",
    "address" : null,
    "field" : "source.limits",
    "range" : null,
    "line" : 6,
    "column" : 5,
    "message" : "The limits block of the source has 429 in busy when, which dc already treats as busy, as it does 429 and 503"
  }, {
    "severity" : "ERROR",
    "code" : "limits.reserved-status",
    "address" : null,
    "field" : "source.limits",
    "range" : null,
    "line" : 6,
    "column" : 5,
    "message" : "The limits block of the source reads the status 404 as busy or blocked: dc treats it as a normal response, since the requested resource is not there"
  }, {
    "severity" : "ERROR",
    "code" : "limits.start-above-cap",
    "address" : null,
    "field" : "source.limits",
    "range" : null,
    "line" : 6,
    "column" : 5,
    "message" : "The limits block of the source starts with 4 at once, above its at most 2 at once, which the limiter never exceeds"
  } ]
}
```

## A dry run of one page

A [dry run](../glossary.md#dry-run) executes one request function, or one page of a feed, against a response saved from
its source. It sends nothing and stores nothing, and reports what a run would do with that response. The server handles
it at `POST /specifications/dry-run?function=<id>`. [Try one page](../user/rest-api.md#try-one-page) describes its
request body and response, and [Collecting from an API](../user/specifications.md#try-one-page-with-a-dry-run) shows
one.

Save a page from the source once, with `curl -i` for example. Then edit the specification and dry-run it again
until the page produces what you expect, before a run writes anything.

The engine executes the function's own steps as a run does, so a dry run's result for a page is what a run produces
for that page:

1. The specification is parsed and validated as by `PUT /tasks`. A specification with an error gets its diagnostics
   back.
2. The specification's parameters are evaluated, as when a worker is built. The dry run supplies values for them as a
   task does (`parameters`), and validation parses each as the type of its default.
3. The function gets its parameters from the dry run's arguments (`arguments`), as from a call. A missing parameter,
   and an argument the function does not take, are rejected. A feed runs one page. Its paging value is
   the argument of its name when the dry run supplies one, and otherwise its start's value. Supply it to try a later
   page: with `start page = 0`, the argument `page = 3` tries page 3. A feed whose start is a request requires its
   paging value as an argument, since a dry run has one response, the page's.
4. The function's request is built as in a run, and receives the saved response. `accept` checks the response,
   and a response it rejects fails the page immediately, without a second attempt. The dry run reports the request with
   its URL filled in, but with each secret name, each setting and each call written as `****`, in the source's URL too,
   and with its secret headers masked. It reports a call's request the same way.
5. The steps run on the response. The items are split and keyed, each item's steps run, and the content each `store`
   would buffer is reported by position. A `call` is reported, with its arguments and the first request its function
   would send, and is not followed: the called function sends nothing and stores nothing.
6. A feed's `next` and `stop when` are evaluated. The dry run reports the next paging value, whether the feed ends
   at the page (`ends`), and the page mark the page would be stored under in `<topic>-pages`.

A step that fails ends the page, as in a run, and the dry run reports the failure with the results of the steps before
it.

What a dry run does not do:

- **A journey or a connector** is rejected. A journey's page is the one it ends on, and a connector's walk is the
  connector's code.
- **A `process` step** in the function is rejected, since a processor is code dc cannot inspect, which could send
  or store. The names that another function's `process` step yields reach this function as arguments of its call, so
  supply them as arguments of the dry run.
- **`retry while`** is rejected when the saved response has the status that makes the rule resend the request, since a
  dry run has one response. Save the response that ends the retry. With another status, the rule does not apply.
- **A redirect is not followed.** For a saved response that is a redirect a run would follow ([Redirects](#redirects)),
  the dry run reports the origin its `Location` points to (`redirect`), and the steps do not run. The failure says
  `redirect.dry-run`. Save the response at the end of the redirects, and dry-run the function with that.
- **The saved body is treated as decoded.** A dry run decodes no content coding, regardless of the saved headers. The
  maximum body size applies, and the body's kind decides whether a query reads it, as in a run.
- **The entry limit** is not applied, and the content store's limits are not checked, since a dry run stores nothing.
- **The function runs alone**, not under the function that calls it in a run. A `retry while` of a `get` above it,
  which its requests follow in a run, does not apply.
- **No setting is set** on the server, so that no configuration value reaches the response. For a parameter whose
  default reads a setting, supply its value as a parameter of the dry run.
- **No login runs.** A request that uses a login is built with each of the login's headers as `****`, and the request
  names its login (`auth`), in the response and for a call. A `401` in the saved response does not renew it, and is
  rejected like any response `accept` does not accept. An `oauth` login is not rejected either. It does not run, and
  its grant is never signed.
- **No fetcher is called.** A request through a fetcher other than `http` receives the saved response, as every
  request of a dry run does ([Fetchers](#fetchers)).
- **No signer is called.** A request that a signer would sign is reported with each header the signer's provider names
  as `****`. The response shows that the request is signed and by which headers, never a signature. The rules of
  credential origins apply as in a run: a request with a login to an origin the login is not for fails the page.
- **No host limit applies.** A dry run sends nothing, so it waits for no limit, and a `429` or a `503` in the
  saved response is rejected immediately like any response `accept` does not accept, regardless of its `Retry-After`.
  The request it reports has the headers the specification declares, and beside them (`defaultHeaders`) those a run
  would [add](#the-headers-dc-adds).

The dry run shows the limits that would apply to the function request's host if a run sent it now (`limits`):
the caps of the specification's block for that host combined with those of the tasks running on it, the strictest of
each; the limiter's initial concurrency for the host when it has no state for it yet; the statuses and the size the
specification classifies as busy or blocked; and the limiter's current state for the host, as `GET /limits/<host>`
shows it.

## Positions and the content stream

A position identifies one published item, such as an event id or a sequence number. dc buffers content in the
[content store](../glossary.md#content-store) under a position, and publishes positions to the specification's topic.
[Concepts](../user/concepts.md#topic-position-and-the-content-stream) explains the stream and its guarantees. This
section describes how the keywords of `api` determine what is written.

### Publishing order

Each item of `items` has its slot in the stream, in the order of the items on the page, and pages in the order they
arrive. Content an item stores is buffered at its position immediately, and the item is complete when its steps are.
An item is released when it and every item before it are complete. So positions are published in the source's order,
while items run concurrently.

Several `store` steps with different keys add several documents to one position, which
become one message. A position that occurs twice, in a page or across pages, is published twice.

### Page documents

Each complete page of a feed is published to `<topic>-pages` as a `page` record, when every item of it, and of every
page before it, is published: the page under the content key `page`, and its page mark under the content key `mark`. The
feed's pass has a `pass` record before its first page and an `end` record after its last, as the items of a request
function have before and after their entries. The `end` record contains the values the pass carries
(`"carry":{"link":"..."}`), and, when the pass ended at a page without items, that page under the content key `page`, as
the source sent it.

A `pass` record states where the pass starts from (`"from"`: `start`, `end`, `carried`, `replaces`,
`restart` with the rejected `"status"`) and the values carried into it (`"carried"`). The record's position identifies
it and contains no value ([pages, page marks and resume](../user/concepts.md#pages-page-marks-and-resume)):
`{"layout":1,"n":7,"kind":"page","key":"3f2a9c41d07e5b18"}`. The page mark is a JSON object. Its fields for the feed
are:

```
{"function":"orders","values":"eb5f171d84bbe62d","page":4,"next":5}
```

- `function` is the id of the feed.
- `values` is a hash (16 hexadecimal digits of a SHA-256) of the values of the parameters the feed declares
  (`feed files(folderId) ...`), each by its name and its value as text, in order. So the same feed for another folder
  or another account is another feed. Nothing else is included: not the paging value, not a parameter of the
  specification, not a setting and not a header.
- A parameter whose name is secret is left out of `values`: one that contains `key`, `token`, `secret`, `signature` or
  `password`, or is the name of a secret header, including a header a login provides. No digest of a secret is written
  to the stream, and a new key or token resumes the feed instead of restarting it.
- A run with other values of the specification's parameters writes to another topic when its topic reads them
  (`topic "acme-${kind}"`). A run whose topic does not read them resumes the feed as the same feed.
- `page` is the paging value of the page, with its type: a number is a number, a text a text.
- `next` is the paging value of the page after it, or `null` when the feed ended at the page.
- `last` is the page's last position. The state beside it contains `released`, a hash of each of its positions: a later
  run that fetches the page again does not write them again. A page of more than 10,000 entries stores no hashes, and
  when it is read again its entries up to its `last` are skipped.

A page without items, a failed page and a page that the entry limit cut are not stored. So the last page mark of a
feed is always that of its last complete page.

The paging values are in the mark, never in the position, so no position limit applies to them, and a store that
encrypts its content encrypts them.

### Resuming

dc decides where a run [resumes](../glossary.md#resume), and a specification declares nothing about it. When a run
starts, dc reads the last record of `<topic>-pages`, whose mark contains the last page mark of every feed, and the last
position of the topic. A feed whose values are those of its last page mark starts from the mark's `next`, or from the
page itself when the feed ended at that page. A feed with other values, or with no page mark, starts from its `start`.
So a feed resumes from the page after the last one it completed, and a feed that ended fetches its last page again to
check whether the source has grown.

A position that a run committed is never written again. Every `items` step a run reaches is a
[listing](../glossary.md#listing), keyed by its call path, and resumes by its own records, regardless of the steps
before or after it in the specification:

- A feed that ended fetches its last complete page again, and writes only the entries that page did not release
  before: those it gained since, when the source's last page grows. The page is stored again, without its document when
  it gained nothing.
- A list that ended (the items of a request function) is listed again, and writes only the entries its `end` did not
  release, wherever the source places them now. A list of more than 10,000 entries (an item stream) writes only its
  entries after the last one it ended at.
- The listing the run stopped in resumes: a feed from the page after its last stored page, a list from its start. The
  first page it reads is the open page, the one the topic may contain entries of after the listing's last record. The
  positions the topic contains since that record are not written again. dc reads them back from the topic, including
  those another listing wrote since.
- A feed whose values are new while its pass was not ended (a start that creates a job again, with a new id) starts a
  new pass that replaces the unfinished one: it skips every position written to the topic since that pass started,
  read back from the topic, including those of other listings in that window.
- A feed whose pass ended with carried values starts a new pass from them ([Carried values](#carried-values)), and
  reads no page of the previous pass again.

A pass that starts after the previous pass ended, with other values, is a new pass and writes its positions again: a
position a source returns again in a new pass is written again, which a key with a version makes the normal case.

## Configuration keys that affect a specification

Some of the server's configuration keys change how a specification runs, and a specification cannot set them. They are
in [Configuration](../user/configuration.md), each with its default and its format:

- the HTTP client's timeouts, attempts and waits, the maximum body size, the headers dc adds and the HTTP version
  ([The HTTP client](../user/configuration.md#the-http-client));
- the maximum number of redirects a request follows and the addresses the guard lets it reach
  ([Redirects and the address guard](../user/configuration.md#redirects-and-the-address-guard));
- the blocks, budgets and memory of the host limiter ([Limits per host](../user/configuration.md#limits-per-host));
- the number of items a run processes concurrently, and the default task settings of a task that sets none
  ([Tasks](../user/configuration.md#tasks));
- the origins a secret may go to and a key may sign for
  ([Credentials and secrets](../user/configuration.md#credentials-and-secrets)).

## Further examples

The tests of dc parse, validate and run each of these fictional specifications, in
[`data-collector-core/src/test/specs`](https://github.com/descoped/data-collector-project/tree/master/data-collector-core/src/test/specs):

| File | Shows |
|---|---|
| [`extract-job-spec.dc`](https://github.com/descoped/data-collector-project/blob/master/data-collector-core/src/test/specs/extract-job-spec.dc) | A [journey by requests](journey.md#a-journey-by-requests) that starts a job and passes its id to a feed of its batches, with `retry while 404`. |
| [`html-list-spec.dc`](https://github.com/descoped/data-collector-project/blob/master/data-collector-core/src/test/specs/html-list-spec.dc) | An HTML list read with CSS selectors, the next page from a link, and the limits of a source. |
| [`changed-records-spec.dc`](https://github.com/descoped/data-collector-project/blob/master/data-collector-core/src/test/specs/changed-records-spec.dc) | The records changed since the pass before started, with an overlap (`carry since = started minus 10m ...`). |

The specifications for the Acme stand-in are in [`examples/compose/acme`](../../assets/acme/README.md), and
the guides of Using dc run them. dc runs `api` against real sources too: the
[collectors](https://github.com/descoped/data-collector-project/blob/master/collectors/README.md) contain those specifications, each with its golden runs.

## Blocks, slots and keywords

The tables below are generated from the tables the parser reads, as the JSON document of `api` is. A keyword's
"Written" column is the keyword and what follows it, in the notation of the [grammar](#grammar), with a block it opens
written as `"{" name-block "}"`.

### Blocks

<!-- generated blocks -->
| Block | Description | Lines, in order | Requires at least one |
|---|---|---|---|
| `source` | The headers of every request to the origin of its URL, the signer of those requests, the certificate bundle for its TLS, and the limits of the hosts a run reaches: the caps, budgets and signals of each. | the headers, then the signer, then the certificate, then the limits |  |
| `limits` | A host's limits (its caps and budgets), the limiter's initial concurrency for it, its busy and blocked signals, and what a request to it costs; dc decides how the limiter adapts and backs off. | the lines |  |
| `budget` | What the source's responses report about the budget: the remaining quota and the renewal time; each once. | the lines |  |
| `request` | The lines of a request, then the steps that run on its response. | the request lines, then the steps |  |
| `feed` | The lines of the feed's request, its start, the steps of each page, its next, its stop and what a pass carries to the next. | the request lines, then the start, then the steps, then the next line, then the stop line, then the carry lines, then the restart line |  |
| `items` | The variables of an item, then the steps that run for it. | the variables, then the steps |  |
| `each` | The steps that run for each element. | the steps |  |
| `with` | The state stored with an item: entries, each a name and a value. | entries: `data-name "=" value` |  |
<!-- end generated blocks -->

### Slots

In addition to [the core's](core.md#slots):

<!-- generated slots -->
| Slot | Value |
|---|---|
| `query` | Terms joined by \|, each passing its value to the next: a query language keyword and its query, body, json-items, xml-items, or a name alone; or a whole number, true or false alone, which evaluates to itself. |
| `binding` | A run variable a query reads as $name: name, or name = variable. |
| `argument` | A call argument: name = query, or a name alone, which passes the value with that name. |
| `signer` | The name of a signer of a signer provider. |
| `signer-argument` | A signer argument: name = a name, '...', a whole number, true, false or setting '...'; or a name alone, which passes the value with that name. Its value is secret. |
| `fetch-option` | A fetcher option: name = a name, '...', a whole number, true, false or setting '...'; or a name alone, which passes the value with that name. |
| `code` | A status code from 100 to 599, or a range of them: 200, 429, 200..299; a range includes every code in it. |
| `comparison` | =, !=, &lt;, &lt;=, > or >=; a string that parses as a number is compared as a number. |
<!-- end generated slots -->

### Keywords

<!-- generated words -->
| Keyword | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|
| `source` | `specification`, the headers | `"source" value [ "{" source-block "}" ]` | once | The target of the requests: a request URL that starts with / is appended to the source URL. The source's headers and signer apply to every request to the origin of its URL, and its limits apply to every request to its host. |
| `get` | `specification`, the functions | `"get" name [ "(" name { "," name } ")" ] value "{" request-block "}"` |  | A function that sends one GET request and runs its steps on the response; a run starts at the first function of the specification. |
| `post` | `specification`, the functions | `"post" name [ "(" name { "," name } ")" ] value "{" request-block "}"` |  | A function that sends one POST request and runs its steps on the response; a run starts at the first function of the specification. |
| `put` | `specification`, the functions | `"put" name [ "(" name { "," name } ")" ] value "{" request-block "}"` |  | A function that sends one PUT request and runs its steps on the response; a run starts at the first function of the specification. |
| `delete` | `specification`, the functions | `"delete" name [ "(" name { "," name } ")" ] value "{" request-block "}"` |  | A function that sends one DELETE request and runs its steps on the response; a run starts at the first function of the specification. |
| `feed` | `specification`, the functions | `"feed" name [ "(" name { "," name } ")" ] value "{" feed-block "}"` |  | A function that fetches from a source page by page: one request per page, its steps on each page, and the paging value advanced from page to page; dc resumes it. |
| `header` | `source`, the headers | `"header" data-name "=" value` |  | A header sent with every function request to the origin of the source URL; login requests and requests to other origins do not send it. |
| `signed` | `source`, the signer | `"signed" "by" name "." signer "(" [ signer-argument { "," signer-argument } ] ")"` | once | The signer of every function request to the origin of the source URL: called before each attempt, it adds the signature headers after all other headers. |
| `certificate` | `source`, the certificate | `"certificate" string` | once | The certificate bundle the HTTP client uses for TLS. |
| `limits` | `source`, the limits | `"limits" [ "for" value ] "{" limits-block "}"` |  | A host's limits and signals: without for, those of the source URL's host; with for, those of the origin's host, another host a run reaches. dc's host limiter enforces them on every request of the run to that host, login requests included; the source has one block for its own host and one for each other host. |
| `at` | `limits`, the lines | `"at" "most" number ( "at" "once" \| "per" ( "second" \| "minute" ) )` |  | A cap on the host that the limiter never exceeds: a maximum number of concurrent requests, or of requests started per second or minute, evenly spaced; each kind once. When several tasks use one host, the strictest of their caps applies. |
| `start` | `limits`, the lines | `"start" "with" number "at" "once"` | once | The initial concurrency limit for a host the limiter knows nothing about, which it adapts from there; no higher than the concurrency cap. Without it, a host with a concurrency cap starts at the cap, and one without a cap starts at the run's thread count. |
| `busy` | `limits`, the lines | `"busy" "when" "status" number` |  | A status with which the host asks dc to slow down, in addition to 429 and 503, which dc already treats as busy: the limiter cuts the host's concurrency limit, and pauses the host for the response's Retry-After when it has one. |
| `blocked` | `limits`, the lines | `"blocked" "when" ( "status" number \| "body" "under" number "KB" )` |  | The signal that the host has blocked dc: a response with the status, or a 2xx response (except 204 and 205, which have no body) whose body is smaller than the size, in kilobytes of 1024 bytes, which is a block page and not content; the size applies to every request of the run to the host except login requests. The request fails, and requests to the host stop until its cool-down ends; the size may be set once. |
| `budget` | `limits`, the lines | `"budget" number "per" duration [ "fixed" ] [ "{" budget-block "}" ]` |  | A budget of the host: a maximum number of units in any window of that length, or with fixed in each window that starts at a multiple of the length from midnight UTC (a length that divides a day). A request costs 1 unit unless a cost line specifies otherwise, so a budget without cost lines counts requests. dc spends its units evenly, with a burst of a sixtieth of it; a request whose units are spent waits for them to renew within data.collector.limits.budget-wait, and otherwise the run's work on the host ends. Every attempt spends units: a retry, a redirect hop to the host, a login request. When several tasks use one host, the lower budget for the same window applies, and the spent units are counted per host. |
| `cost` | `limits`, the lines | `"cost" number [ ( "plus" number "per" "item" query \| "or" ( "header" string \| query ) ) ] [ "for" [ ( "get" \| "head" \| "post" \| "put" \| "delete" ) ] string ]` |  | The units of the host's budgets that an attempt spends: a fixed number before it starts; with plus, an additional number for each item of the response once it is received; with or, the whole number from the response instead of the fixed cost, when the response has one. With for, it applies only to an attempt with the method (any method without one) whose path matches; the query of a URL is never matched. The first line that matches, in the order written, sets the cost; an attempt that no line matches costs 1. dc never reads a cost from a login response. |
| `left` | `budget`, the lines | `"left" "from" "header" string [ "item" string "key" string ]` | once | The remaining quota the source reports: a whole number in a response header, or in the parameter of an item of a structured list (RFC 9651). The lower of dc's count and the source's applies until the budget renews; it never raises what dc may spend. |
| `renews` | `budget`, the lines | `"renews" "from" "header" string [ "item" string "key" string ] "as" ( "seconds" \| "epoch" "seconds" \| "date" )` | once | When the source says the budget renews: a number of seconds after the response, a time in seconds since the epoch, or a date (ISO 8601 or an HTTP date). After that time, every unit spent before it is available again. |
| `header` | `request`, the request lines | `"header" data-name "=" value` |  | A request header. |
| `signed` | `request`, the request lines | `"signed" "by" name "." signer "(" [ signer-argument { "," signer-argument } ] ")"` | once | The request's signer, instead of the source's; the request goes to the origin of the source URL. Called before each attempt, it adds the signature headers after all other headers. |
| `fetch` | `request`, the request lines | `"fetch" "with" name "(" [ fetch-option { "," fetch-option } ] ")"` | once | The fetcher that fetches the request, with its options, instead of http, dc's built-in fetcher; without the line a request uses http. A request through another fetcher has no login, no signer and no secret header, the source's signer does not sign it, and the fetcher gets only the request's own headers, never the source's. |
| `body` | `request`, the request lines | `"body" ( "form" \| "text" ) value` | once; not with `part` | The body of a post or a put: a form or a string, whose placeholders are resolved once. |
| `part` | `request`, the request lines | `"part" data-name [ "file" value ] "=" value [ "charset" string ]` | not with `body` | A part of a multipart body; the parts of a request form one body. |
| `retry` | `request`, the request lines | `"retry" "while" number "every" duration` | once | Retries a get after the delay while its response has the status, with no limit; it does not retry a fetch without a status. |
| `accept` | `request`, the request lines | `"accept" code { "," code } [ "when" query "is" string { "," string } ]` | default: `200` | The accepted responses: the status codes, regardless of the body, or, with when, those whose body yields one of the values; a fetch without a status passes. |
| `call` | `request`, the steps | `"call" name "(" [ argument { "," argument } ] ")"` |  | Runs another function, which returns nothing; every one of its parameters is passed, read from the document of the step. |
| `items` | `request`, the steps | `"items" query "key" query "{" items-block "}"` |  | Splits the response into items, each with its key, and runs the block's steps for each item; the items are published in source order. |
| `each` | `request`, the steps | `"each" query "{" each-block "}"` |  | Runs the block's steps for each element of the document, sequentially. |
| `store` | `request`, the steps | `"store" ( name \| value ) [ "with" "{" with-block "}" ]` |  | Buffers content under the position of the enclosing item: the item itself when directly in items, otherwise the response of the function. |
| `process` | `request`, the steps | `"process" string [ "yields" name { "," name } ]` |  | Runs a processor of the deployment on the response; later steps can read the names it yields. |
| `header` | `feed`, the request lines | `"header" data-name "=" value` |  | A request header. |
| `signed` | `feed`, the request lines | `"signed" "by" name "." signer "(" [ signer-argument { "," signer-argument } ] ")"` | once | The request's signer, instead of the source's; the request goes to the origin of the source URL. Called before each attempt, it adds the signature headers after all other headers. |
| `fetch` | `feed`, the request lines | `"fetch" "with" name "(" [ fetch-option { "," fetch-option } ] ")"` | once | The fetcher that fetches the request, with its options, instead of http, dc's built-in fetcher; without the line a request uses http. A request through another fetcher has no login, no signer and no secret header, the source's signer does not sign it, and the fetcher gets only the request's own headers, never the source's. |
| `retry` | `feed`, the request lines | `"retry" "while" number "every" duration` | once | Retries a get after the delay while its response has the status, with no limit; it does not retry a fetch without a status. |
| `accept` | `feed`, the request lines | `"accept" code { "," code } [ "when" query "is" string { "," string } ]` | default: `200` | The accepted responses: the status codes, regardless of the body, or, with when, those whose body yields one of the values; a fetch without a status passes. |
| `start` | `feed`, the start | `"start" name "=" ( value \| "get" value query )` | required; once | The paging value of the first page, or a request that fetches it; a resumed feed starts where it stopped instead. |
| `call` | `feed`, the steps | `"call" name "(" [ argument { "," argument } ] ")"` |  | Runs another function, which returns nothing; every one of its parameters is passed, read from the document of the step. |
| `items` | `feed`, the steps | `"items" query "key" query "{" items-block "}"` |  | Splits the response into items, each with its key, and runs the block's steps for each item; the items are published in source order. |
| `each` | `feed`, the steps | `"each" query "{" each-block "}"` |  | Runs the block's steps for each element of the document, sequentially. |
| `store` | `feed`, the steps | `"store" ( name \| value ) [ "with" "{" with-block "}" ]` |  | Buffers content under the position of the enclosing item: the item itself when directly in items, otherwise the response of the function. |
| `process` | `feed`, the steps | `"process" string [ "yields" name { "," name } ]` |  | Runs a processor of the deployment on the response; later steps can read the names it yields. |
| `next` | `feed`, the next line | `"next" name "=" query [ ( "+" \| "-" ) number ]` | required; once | The paging value of the next page; when the query returns nothing, the feed ends. |
| `stop` | `feed`, the stop line | `"stop" "when" query comparison query` | once | Ends the feed at a page when the comparison of two of its values is true. |
| `carry` | `feed`, the carry lines | `"carry" name "=" ( query \| "started" [ "minus" duration ] [ "as" string ] [ "in" string ] )` |  | A value a pass ends with, read on its last page (where next returns nothing, stop is true, or there are no items), or the time the pass started (from the worker's clock, retained across the runs of the pass) minus an overlap, as a string with a fixed-width pattern and a time zone; persisted when every entry of the pass is written. The next pass with the same values starts from it: at the paging value it names, without requesting its start, or with the value substituted for the parameter it names, also one the feed does not read. A parameter value set by a task overrides it for that run. A pass from a time with an overlap skips the positions the previous pass listed. |
| `restart` | `feed`, the restart line | `"restart" "when" "status" number { "," number }` | once | The statuses with which the source refuses the start of a pass that comes from an earlier pass (such as an expired carried delta). When the first request of the pass gets such a response, a new pass starts, which replaces it and skips what it wrote: from the start of the pass, or from the start of the feed without carried values when the refused request was the pass's first. A second refusal in a run fails the run. |
| `var` | `items`, the variables | `"var" name "=" query` |  | A value of the item, which its steps can read. |
| `call` | `items`, the steps | `"call" name "(" [ argument { "," argument } ] ")"` |  | Runs another function, which returns nothing; every one of its parameters is passed, read from the document of the step. |
| `items` | `items`, the steps | `"items" query "key" query "{" items-block "}"` |  | Splits the response into items, each with its key, and runs the block's steps for each item; the items are published in source order. |
| `each` | `items`, the steps | `"each" query "{" each-block "}"` |  | Runs the block's steps for each element of the document, sequentially. |
| `store` | `items`, the steps | `"store" ( name \| value ) [ "with" "{" with-block "}" ]` |  | Buffers content under the position of the enclosing item: the item itself when directly in items, otherwise the response of the function. |
| `process` | `items`, the steps | `"process" string [ "yields" name { "," name } ]` |  | Runs a processor of the deployment on the response; later steps can read the names it yields. |
| `call` | `each`, the steps | `"call" name "(" [ argument { "," argument } ] ")"` |  | Runs another function, which returns nothing; every one of its parameters is passed, read from the document of the step. |
| `items` | `each`, the steps | `"items" query "key" query "{" items-block "}"` |  | Splits the response into items, each with its key, and runs the block's steps for each item; the items are published in source order. |
| `each` | `each`, the steps | `"each" query "{" each-block "}"` |  | Runs the block's steps for each element of the document, sequentially. |
| `store` | `each`, the steps | `"store" ( name \| value ) [ "with" "{" with-block "}" ]` |  | Buffers content under the position of the enclosing item: the item itself when directly in items, otherwise the response of the function. |
| `process` | `each`, the steps | `"process" string [ "yields" name { "," name } ]` |  | Runs a processor of the deployment on the response; later steps can read the names it yields. |
| `body` | a query | `"body"` |  | The response body of the function, as a string. |
| `json-items` | a query | `"json-items"` |  | Each object of a top-level JSON array in a large body, parsed without holding the body in memory; only as the split of items directly in a request. |
| `xml-items` | a query | `"xml-items"` |  | Each child element of the root of a large XML body, parsed without holding the body in memory; only as the split of items directly in a request. |
<!-- end generated words -->

## Codes

The diagnostic codes of `api`: what its model cannot represent (`model.*`), whether the parts of a
specification are consistent (`check.*`), whether the source's limits are consistent (`limits.*`), fetcher errors
(`fetch.*`), what dc cannot run (`lower.*`), and whether a feed's URL reads its paging value
(`variable.paging-unread`). A query language defines the codes of its queries (`query.*`), and the core defines the
rest.

<!-- generated codes -->
| Code | Meaning |
|---|---|
| `syntax.too-deep` | Items and each blocks nested more than 64 deep. |
| `model.duplicate-function` | Two functions with the same id. |
| `model.duplicate-argument` | Two arguments of a call or a signer, or two fetcher options, with the same name. |
| `model.duplicate-state` | Two entries with the same name in the with block of a store. |
| `model.duplicate-item-variable` | Two var lines with the same name in an items block. |
| `model.out-of-range` | A status code outside 100 to 599, a duration that is zero, negative or too long, or a number in a limits block below 1 or too large. |
| `model.reversed-range` | A range of status codes whose first code is higher than its last. |
| `model.misplaced-term` | A term that takes no input, after a \|. |
| `model.duplicate-limit` | Two lines in one limits block that set the same limit: two at most at once, two at most per time, one status twice in busy when or in blocked when, or two blocked when body under. |
| `model.duplicate-limits` | Two limits blocks of the source without for. |
| `check.no-start-function` | The start of the specification is not one of its functions. |
| `check.unknown-function` | A call names a function the specification does not define. |
| `check.cycle` | Functions reachable from the start function call each other in a cycle. |
| `check.more-than-one-items` | A request has more than one items step directly in it. |
| `check.nested-items` | An items step inside another items or an each, in its function or through calls. |
| `check.next-name` | The next of a feed names a different value than its start. |
| `check.carry-name` | A carry of a feed that names neither its paging value nor a specification parameter, or one name carried twice. |
| `check.carry-secret` | A carry of a parameter whose name is secret, or whose default reads a secret, a setting or a call: a carried value is persisted. |
| `check.carry-pattern` | A carried time whose pattern Java cannot parse, or whose output varies in width, so its values would not compare as strings. |
| `check.carry-zone` | A carried time with a time zone Java does not know. |
| `check.restart-status` | A restart of a feed on no status, on a status twice, on 401, 429 or 503, which dc handles itself, or on a status that is not a 4xx or a 5xx. |
| `check.store-outside-items` | A store that a call path reaches outside any items. |
| `check.misplaced-stream-items` | json-items or xml-items anywhere except as the split of items directly in a request or a feed. |
| `check.header-name` | A header name that is not an HTTP token. |
| `check.missing-argument` | A call does not pass a parameter of the function it calls. |
| `check.unknown-argument` | A call passes an argument the function does not declare. |
| `check.start-parameters` | The start function has parameters. |
| `check.reserved-name` | key as a name of a value, or limit, read-ahead, debug or previous, the task settings, as a specification parameter. |
| `check.name-taken` | A name of a value that is already in scope in the function. |
| `check.no-source` | A URL that starts with /, or a request with its own signer, in a specification without a source. |
| `check.not-for-host` | A request whose URL, as written, goes to an origin its own signer is not for. |
| `check.unreachable-function` | A function that no call path from the start function reaches; a warning. |
| `check.header-case` | Two header names that differ only in case; a warning. |
| `check.too-large` | A model larger than validation supports. |
| `limits.start-above-cap` | A start with higher than the at most at once of its block. |
| `limits.not-an-origin` | A literal limits for value that is not an origin. |
| `limits.own-host` | A limits for the host of the source URL, whose limits belong in the source's own block. |
| `limits.duplicate-host` | Two limits for blocks for one host. |
| `limits.busy-and-blocked` | One status in both busy when and blocked when of a block. |
| `limits.success-status` | A 2xx or 3xx status in busy when or blocked when. |
| `limits.built-in-busy` | 429 or 503 in busy when: dc already treats both as busy. |
| `limits.reserved-status` | 401, 404 or 410 in busy when or blocked when: dc handles them itself, a 401 by renewing the login, a 404 or 410 as a response. |
| `limits.budget-window` | A budget window under 1m, over 24h or not in whole minutes, or fixed with a length that does not divide a day. |
| `limits.duplicate-budget` | Two budgets for one window in one limits block. |
| `limits.cost-without-budget` | A cost line in a limits block without a budget: it has no effect. |
| `limits.cost-above-budget` | A cost higher than the smallest budget of its block: the request could never start. |
| `limits.cost-path` | An invalid path in a cost line: it does not start with /, contains a ? or a #, or has a \*\* before its end. |
| `limits.secret-header` | A cost or a budget that reads a header that carries credentials: Authorization, Proxy-Authorization, Cookie, Set-Cookie, WWW-Authenticate or Proxy-Authenticate. |
| `fetch.unknown` | A fetch with that names http, which is never named, or a fetcher dc does not have. |
| `fetch.credentials` | A request through a fetcher other than http that names a login or a signer, that the source's signer would sign, or that has its own secret header. |
| `lower.body-not-sent` | A get or a delete with a body. |
| `lower.retry-not-taken` | A retry on a request that is not a get. |
| `lower.unknown-charset` | A part with a charset the JDK does not support. |
| `lower.out-of-range` | A retry delay that does not fit a whole number of one unit. |
| `variable.paging-unread` | The URL of a feed does not read its paging value. |
<!-- end generated codes -->
