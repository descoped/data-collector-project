---
title: "api 1"
description: >-
  The feature api 1 of the specification language: the source, requests and feeds, the steps that split an answer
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

This document is the reference of the feature `api 1`. A specification uses it to collect from an API: it names the
source and how to reach it, the requests and the feeds that page through the source, the steps that split an answer
into items and store them, and the queries that read an answer. The document gives each block and word with its rules
and what it does when a task runs it, and lists the codes of the diagnostics `api` gives. It is for people who write
specifications. [Collecting from an API](../user/specifications.md) builds one step by step, and
[Concepts](../user/concepts.md) explains the ideas behind it.

`api` stands on [the core](core.md), whose words, values and rules it uses. A specification that collects from an API
names it in its [uses line](../glossary.md#uses-line), with the query languages it reads answers with:
`uses api 1, jq 1`. Each [query language](../glossary.md#query-language) is a feature of its own, with a document of
its own: [`jq`](jq.md), [`xpath`](xpath.md), [`regex`](regex.md) and
[`css`](../extensions/css.md).

Other features build on `api` and take its source, the source's headers and its limits:

- [`auth`](auth.md), the logins, adds the line `auth name` to a request and a feed;
- [`crawl`](crawl.md) adds a function that crawls a web site;
- [`journey`](journey.md) adds a function that walks a journey, in a browser or by requests;
- a [connector](README.md#connectors), the feature of a plug-in that reads one product, adds a function of its own
  words.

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
- A [connector](README.md#connectors) adds its own word to `function`, with the lines its tables give.

`call-argument`, `value`, `data-name`, `string`, `integer` and `duration` are the core's.

## The rules of a text

The parser and the reader of the model hold these rules. Each broken rule is a
[diagnostic](../glossary.md#diagnostic) with its code and its place in the text.

**Order.** The order of the grammar is a rule. A line out of its place is an error, `syntax.out-of-order`, and the
parser goes on reading the text after it.

- Headers stand before functions.
- In a source: the `header` lines, then `signed by`, then `certificate`, and the `limits` blocks last.
- In a request: the request lines, then the steps. In an items block: the `var` lines, then the steps.
- In a feed: the request lines, `start`, the steps, `next`, `stop`, the `carry` lines, and the `restart` line last.
- In a login: `api`'s request words in the order [`auth`](auth.md#grammar) gives.

**What a block must have, and what stands once.**

- A feed has one `start` and one `next`, at most one `stop`, and any number of `carry` lines, each of another
  name. One `restart` line names every status it starts over on.
- A source has at most one `certificate` and at most one `signed by`. It has at most one `limits` block without `for`
  (`model.duplicate-limits`) and one `limits for` block for each other host (`limits.duplicate-host`).
- A block of limits has at most one `at most n at once`, one `at most n per second` or `per minute`, one
  `start with` (`syntax.repeated`) and one `blocked when body under`. Each status stands once in its `busy when` lines
  and once in its `blocked when` lines (`model.duplicate-limit`).
- A request or a feed has at most one `signed by`, one `fetch with`, one `body` and one `retry while`. It has a `body`
  or `part` lines, never both.
- Steps may repeat. Two `items` steps in one request parse, and the check of the model refuses them
  (`check.more-than-one-items`).

The [table of words](#words) gives the rule of each word.

Not finished: a second `restart` line in a feed is not refused, and dc reads only the first. Write every status on
one line.

**Values and names in a statement.** In a `store`, `true` and `false` are values: `store true` stores under the key
`true`. A name followed by `.` starts a call of a function wherever a value is expected. So `sign.hmac(x)` after
`body text`, and `get.first()` after `start name =`, are calls and not requests.

**The sign of a `next`.** The `+ n` or `- n` of a `next` is a sign, a space and a whole number of 0 or more. `- 1` is
right. `-1` is a negative number, which stands where the sign belongs and is refused.

**Function words in a `with` block.** An entry of a `with` block starts its line with its name, and that name may be
`get`, `post`, `put`, `delete` or `feed`. Such a word first on its line starts a function only when no `=` follows it,
and then closes the blocks before it that miss their `}`. So `get = "1"` in a `with` block is an entry. In a feed, a
`next`, `stop`, `carry` or `restart` first on its line, with no `=` after it, closes the items or each block before it
that misses its `}`. No other block has
a line that starts with a name.

**Nesting.** Items and each blocks nest in one another at most 64 deep (`syntax.too-deep`).

## How a specification runs

The server runs a specification as a [task](../glossary.md#task). The task's worker reads the specification's
parameters, fills in its [topic](../glossary.md#topic) (see [the core](core.md)), and runs the start function, the
first function of the text. This section says what each part of a specification does when it runs. How the engine
does it is in [The engine](https://github.com/descoped/data-collector-project/blob/master/docs/developer/engine.md).

### The source

`source "url" { ... }` says where the requests of the functions go, its URL filled in once, when the worker is
built. A request's URL that starts with `/`, once it is filled in, is appended to the source's URL. Any
other URL is used as it is. So `"${url}"` is relative or absolute as its value is: a next link that the source gives
in full goes where it says, and a path goes to the source.

A URL written with `/` first in a specification without a source is refused before the run (`check.no-source`). A URL
that only its value makes relative fails its request.

- Its `header` lines go with every request of a function to the [origin](../glossary.md#origin) of the source's URL
  ([Where credentials go](#where-credentials-go)). Each value is a template that the parameters fill in. They are sent
  before the headers of the request's login and the request's own. A header that both the source and the request
  give is sent with both values, the source's first.
- Without a `header` line in the source, the headers given to the worker by the application that runs it go in their
  place, as they are written, to the same origin. A specification without a source sends those headers with every
  request.
- Its `signed by` names the signer of every request of a function to the origin of the source's URL
  ([Signers](#signers)).
- Its `certificate` names the certificate bundle that the HTTP client uses for TLS
  ([Client certificates](../user/security.md#client-certificates)). The client offers the bundle's certificate to any
  server that asks for one in a TLS handshake. A certificate is not a secret, and its private key never leaves dc, so
  it is not bound to an origin.
- Its `limits` block says what the host of its URL allows and how it speaks, and each `limits for "origin"` block says
  the same of another host the run reaches ([Limits](#limits)).

### Limits

Every attempt of every request waits for its place at the [gate](../glossary.md#gate) of its host before it is sent:
the pages, the items' requests, a login's requests, the retries, the redirect hops, and the requests a
[fetcher](#fetchers) makes of its own for a page. The [host limiter](../glossary.md#host-limiter) is on for every
source and needs no word of the text. A `limits` block says only what is true of the source: what its owner allows,
and how it says "slow down" or "blocked". [Being gentle with hosts](../user/limits.md) tells what the limiter does
with these words, and the operator's keys are in [Limits per host](../user/configuration.md#limits-per-host).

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

The blocks and their words:

| Words | Meaning |
|---|---|
| `limits` | The limits of the host of the source's URL. |
| `limits for "origin"` | The limits of another host the run reaches, such as a host of files or a login's token endpoint. |
| `at most n at once` | A cap: the most requests to the host in flight at one time. |
| `at most n per second` | A cap: the most requests started in a second, spaced evenly. |
| `at most n per minute` | The same, in a minute. |
| `start with n at once` | Where the limiter starts a host it knows nothing of yet. |
| `busy when status n` | A status the source answers to say "slow down", besides `429` and `503`. |
| `blocked when status n` | A status that says the source has blocked dc. |
| `blocked when body under n KB` | A `2xx` whose decoded body is under `n` KiB is a block page, not content. |

Their rules:

- A source has at most one `limits` block (`model.duplicate-limits`) and one `limits for` block for each other host
  (`limits.duplicate-host`). The origin of `limits for` is `http://` or `https://`, a host and an optional port, and
  the parameters may fill it in. One that is not an origin (`limits.not-an-origin`), or names the host of the source
  (`limits.own-host`) or of another block (`limits.duplicate-host`), is refused. One whose origin reads a value is
  checked when the run fills it in, and fails the run before its first request.
- The limiter keeps one gate for each host name, so the scheme and the port do not make another host:
  `limits for "http://files.example.com"` holds for `https://files.example.com:8443/...`. A `limits for` gives no
  credential to its host, and limits a host only when the run sends to it.
- `n` is a whole number of 1 or more (`model.out-of-range`). A block has at most one `at most n at once`, one rate,
  one `start with` (`syntax.repeated`) and one `blocked when body under`. Each status stands once in its `busy when`
  lines and once in its `blocked when` lines (`model.duplicate-limit`), each on a line of its own.
- `start with n` is at most the block's `at most n at once` (`limits.start-above-cap`).
- The statuses hold for every request of the run to the host, a login's too. The size holds for every other request:
  never for a login's answer, a `204` or a `205`.
- Some statuses are dc's to read. One status is never both busy and blocked (`limits.busy-and-blocked`). A `2xx` or a
  `3xx` is content or a redirect (`limits.success-status`). A `401` renews the login, and a `404` or a `410` is an
  answer (`limits.reserved-status`). `429` and `503` are busy already (`limits.built-in-busy`).

When several tasks reach one host, the host gets the lowest `at most n at once` and the slowest rate of the tasks that
run on it now. Each text's `busy when` and `blocked when` read its own answers, and what they cause is the host's
([Caps](../user/limits.md#caps)). A dry run sends nothing and waits for no limit. It shows the limits that would hold
for its request's host ([A dry run of one page](#a-dry-run-of-one-page)).

#### Budgets and costs

A budget is a quota of units in a window, kept for the host across tasks, restarts and the instances that share a
[store of host state](../glossary.md#store-of-host-state). How dc spends it, waits for it and shares it is in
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
| `cost n` | What an attempt costs, spent before it starts. Without a cost line, 1. |
| `plus m per item query` | `m` more for each item the query splits the answer into, once the answer is in. |
| `or header "name"` | The whole number the header gives replaces `n` once the answer is in. |
| `or query` | The whole number the query of the answer gives replaces `n`. |
| `for [method] "path"` | The cost line holds only for that method, any without one, and a matching path. |
| `left from header "name"` | What the source says is left of the budget, a whole number. |
| `renews from header "name"` | When the budget renews: `as seconds`, `as epoch seconds` or `as date`. |
| `item "i" key "k"` | After a header's name: the parameter `k` of the item `i` of a structured list (RFC 9651). |

Their rules:

- The window is whole minutes from `1m` to `24h`, and a `fixed` window divides a day (`limits.budget-window`). A block
  has one budget for each window (`limits.duplicate-budget`), and every budget of a block holds.
- Every attempt spends: a retry, a redirect hop to the host, a login's request, and a request a fetcher makes of its
  own. A login's answer is never read for its cost.
- In a path, `*` is any characters within one segment and `**` the rest of the path. The query of a URL is never
  matched (`limits.cost-path`). The first cost line that holds, in the order written, gives the cost, so a line
  without `for` stands after those with one.
- A cost line needs a budget (`limits.cost-without-budget`), and no cost is above the smallest budget
  (`limits.cost-above-budget`).
- What the source says is left lowers what dc may spend until the budget renews, and never raises it.
- No budget or cost reads `Authorization`, `Cookie` or another header that carries credentials
  (`limits.secret-header`).

#### A busy source

An answer `429`, `503` or one of the text's `busy when` statuses says the source is busy, and dc waits before the
next attempt: until the `Retry-After`, or a back-off with jitter ([A busy answer](../user/limits.md#a-busy-answer)).
Either wait counts against the request's attempts. A busy status the text names itself in `accept` or in
`retry while` is not a busy source for that request: the text's rule decides whether it is sent again. The limiter
reads the answer all the same, so a `Retry-After` still pauses the host.

#### Retries and blocks

A failed attempt is tried again only while the host's [retry budget](../glossary.md#retry-budget) allows
([The retry budget](../user/limits.md#the-retry-budget)). A [block](../glossary.md#block) is an answer with a
`blocked when` status, a `2xx` under the `blocked when body under` size, a challenge (`cf-mitigated`), an HTML page to
a request whose `Accept`, as the text writes it, takes only JSON or XML, or the third `401` or `403` in a short while.
A block fails the request, and the host's requests fail at once until its cool-down ends
([A block](../user/limits.md#a-block)). `DELETE /limits/<host>` ends it
([End a block](../user/rest-api.md#end-a-block)).

### Requests

A `get`, `post`, `put` or `delete` function sends one request, then runs its steps in order on the answer. A step that
fails ends the function there, and the steps after it do not run.

- **URL and headers.** The URL and each header value are templates, filled in once before the first attempt. A URL
  that is not a URI fails the request at once, without an attempt. A request sends the headers the text gives it, and
  those [dc adds](#the-headers-dc-adds) where the text gives none.
- **`body text`** is a template filled in once and sent in the JVM's default charset, UTF-8, with no
  `Content-Type` of its own. A `header Content-Type` line gives it one. **`body form`** is the same, with the
  `Content-Type` `application/x-www-form-urlencoded`. The values filled into a form are not URL-encoded, so the text
  writes the form as it is sent.
- **`part`** lines make one multipart body (`multipart/form-data`, with a random boundary). The value and the file
  name of a part are filled in as every value is. A text part is sent in UTF-8 whatever charset it names, and a file
  part has no `Content-Type` of its own. A charset the JDK does not have is refused (`lower.unknown-charset`).
- A `put` sends its body as a `post` does. A `get` and a `delete` send none, and a body on one is refused
  (`lower.body-not-sent`).
- **`accept`** says which answers pass. Without it, only a `200` passes. With it, each status code of its list and
  ranges passes, any whole number from 100 to 599 (`accept 200, 429`, `accept 200..299`). With
  `when query is "a", "b"`, a code passes only when the query of the body gives one of the values. A code that one
  `accept` line takes without `when` passes whatever another line says.
- **An answer `accept` refuses** fails the attempt. The failure's message masks the query of the URL and the secret
  headers, and gives the body by its size and type only. `accept` acts only on an answer with a status: a fetch
  without one, which a fetcher of a provider may give ([Fetchers](#fetchers)), passes.
- **Attempts.** An attempt fails when no answer comes within `data.collector.http.request-timeout` (`PT15S`), when
  the connection is refused, or when `accept` does not take the answer. A failed attempt is tried again after
  `data.collector.http.retry-wait` (`PT0.15S`), up to
  `data.collector.http.attempts` attempts (3). Then the request fails with `No response received`, and the
  last failure as its cause. An attempt that is no longer waited for, after a timeout, a stop or a failure of the run,
  is aborted and its connection closed. Every attempt passes the limiter of its host
  ([Limits](#limits)).
- **`retry while status every duration`** sends a `get` again after the wait while its answer has that status, any
  from 100 to 599, with no limit to the count. The wait is a [duration](core.md) such as `5s`, and
  `lower.out-of-range` in [Codes](#codes) says which waits dc refuses. `retry while` on any other method is refused
  (`lower.retry-not-taken`). Like `accept`, it acts only on an answer with a status.
- **Under a `retry while`**, every request of the `get`'s steps, to any depth and whatever its method, follows the
  rule of the nearest such `get`. A `retry while 429` or `retry while 503` takes that status out of the rules of a
  busy source, and each time the request is sent again it also waits for any pause of the host.
- **`signed by`** gives the request a signer of its own in place of the source's ([Signers](#signers)). Such a
  request goes to the origin of the source's URL.
- **`fetch with`** names the fetcher that the request goes through, with its options, in place of `http`, dc's own
  ([Fetchers](#fetchers)).
- **The answer.** Every answer's body is decoded, held to a most and given a kind
  ([The body of an answer](#the-body-of-an-answer)). When a `get` splits its items with `json-items` or `xml-items`,
  its body goes to a temporary file, which the items are read from. The file is deleted when the steps of its
  function have ended, however they end, and when the request fails.

### The headers dc adds

dc names itself honestly and sends the headers a well-behaved client sends. It never poses as a browser. It adds a
header only when no `header` line names it: not the source's (or the worker's, where those go), not the request's
login's and not the request's own, whatever the case of the name. A header that a signer gives is not added either.
So one line of the text sets any of them for one source.

| Header | What dc sends |
|---|---|
| `User-Agent` | `data-collector/<version>`, or `data-collector/<version> (+<contact>)` when `data.collector.http.contact` is set; `data.collector.http.user-agent` replaces the whole value when it is set |
| `Accept` | a type from what reads the answer (below) |
| `Accept-Encoding` | `gzip, deflate`, which dc [decodes](#the-body-of-an-answer); only through `http`, never to a fetcher of a provider |
| `Accept-Language` | the value of `data.collector.http.accept-language`; none when it is not set |

dc sends neither `Cache-Control` nor `Pragma`.

`Accept` is decided from the text of the function before anything is sent, by what reads the answer. The parts that
read an answer are the splits of `items` and `each`, the arguments of a `call` outside them, `next`, `stop when`, the
`start` of a feed (for the request that finds it), `accept ... when`, and the `next` and `expires` of a login's
request. A query of an item or of an element of `each` reads no answer. `body` reads the answer wherever it stands, and
`regex` reads what the query before it reads.

| Reader | `Accept` |
|---|---|
| `jq` | `application/json` |
| `xpath` | `application/xml, text/xml;q=0.9` |
| `css` | `text/html, application/xhtml+xml;q=0.9` |
| a plug-in's language | the type the language accepts ([the SDK](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#the-media-type-it-accepts)) |
| anything else | `*/*`: nothing reads the answer (it is only stored), more than one of the above does, or `body`, a `process` step, `json-items` or `xml-items` does |

A source that answers `406` to the type dc chose, such as one that gives its JSON only under a media type of its own,
is given its type with a `header Accept = "..."` line. An item stream reads a file, which a source often serves under
a type of its own, such as `application/gzip` for a compressed download, so dc asks for any type there. The limiter
reads an HTML page as a block only by an `Accept` that the text writes, never by one dc added
([Retries and blocks](#retries-and-blocks)). Write the line to have such a page counted as a block.

Every attempt and every hop of a redirect sends these headers. A hop that leaves out the headers of the source or the
login gets dc's value in place of a header those set. A signer reads them with the other headers. A request through a
fetcher of a provider is given them too, except `Accept-Encoding`, since a fetcher negotiates and decodes its own
coding. A dry run shows the headers the text gives, and beside them, as `defaultHeaders`, those a run would add.

### The body of an answer

**Content coding.** dc decodes an answer's `Content-Encoding`, `gzip` (or `x-gzip`) or `deflate`, as it reads the
body. So queries, `store`, the size in the [manifest](../glossary.md#manifest) and `blocked when body under` all see
the decoded body. An answer with another coding, or with more than one, fails the request at once
(`response.coding`). A `header Accept-Encoding` line that asks for another coding does not make dc decode it. A file
that is itself compressed (`Content-Type: application/gzip` and no `Content-Encoding`) is content: `store` keeps it as
it is, and only `json-items` and `xml-items` unzip it to read it.

**The most of a body.** dc counts the decoded bytes as they arrive. A body over the most fails the request at once
(`response.too-large`), is not tried again, and stores nothing.

- A body dc holds or stores whole: `data.collector.http.max-body-bytes`, 256 MiB.
- The file that `json-items` or `xml-items` reads, a gzip file unzipped: `data.collector.http.max-stream-bytes`,
  8 GiB.
- The answer to a request of a login, an `oauth` login's too: 1 MiB.

Each hop of a redirect is held to the same most, and so is what a fetcher of a provider gives.

**The kind of a document** ([document kind](../glossary.md#document-kind)) comes from the answer's `Content-Type`.
Only when there is none, or it is `application/octet-stream` or `binary/octet-stream`, dc reads the first bytes. It
looks for PDF, PNG, JPEG, GIF, WebP, gzip and ZIP (and tells a Word, Excel or PowerPoint document by its entries), then
HTML, XML (`<?xml`), JSON (`{` or `[`), other text, and else takes it as unknown binary content. The URL never decides.

| Kind | Which |
|---|---|
| `html` | HTML and XHTML |
| `xml` | XML and `+xml` |
| `json` | JSON, `+json` and lines of JSON |
| `text` | any other `text/*` |
| `other` | any other media type, which a query reads as it is |
| `pdf`, `docx`, `xlsx` | those formats, binary; and so `pptx`, `png`, `jpeg`, `gif`, `webp`, `gzip` and `zip` |
| `binary` | other images, audio, video, fonts, the older Office and OpenDocument formats, and unknown binary content |

A query does not read a binary document. A split, a value, `body`, `accept ... when`, `json-items` and `xml-items` of
one fail before they run (`query.binary-document`), with a message that names the kind and never the content.

`store` keeps a binary document as it is. The manifest of a stored answer (not of an item, which is written anew)
has its `kind`, `size` and `sha-256`, and the answer's `Last-Modified`, `ETag` and `Content-Encoding` when it gave
them. The stored content is always decoded. Its `Content-Encoding` says how the answer travelled, so the content is
never decoded again.

### Feeds

A `feed` asks for a source page by page. It sends one request for each [page](../glossary.md#page), runs its steps on
each page's answer, and moves its [paging value](../glossary.md#paging-value), which its URL reads, from page to page.
A feed is a function, and it is called as any function is.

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
  URL that does not would ask for the same page again and again, and is refused (`variable.paging-unread`).
- **`start name = value`** gives the paging value of the first page, with its type: `start page = 0` is the number
  0. **`start name = get "url" query`** asks the source for it. The request is sent once, with the feed's request
  lines, and the query reads the first paging value from its answer, as in [the example](#an-example). A start reads
  the parameters, the specification's and the feed's, and never the paging value. A start that gives `null` asks for
  no page, and the feed ends.
- **The steps** run on each page's answer, as a request's steps do. A page sees the parameters and its paging value,
  under its name.
- **`next name = query`** reads the paging value of the next page from the page, with its type. With `+ n` or `- n`
  after the query, it is the query's whole number plus or minus `n` ([Values of a run](#values-of-a-run)). The name
  is the start's. A feed has one paging value, and a `next` of another name is refused (`check.next-name`).
- **`stop when query op query`** compares two values of the page with `=`, `!=`, `<`, `<=`, `>` or `>=`. One rule
  holds whatever query gave the values. A whole number, `true` or `false` alone is a query that gives itself
  (`stop when jq '.last' = true`). A number is a number of any type (`2` equals `2.0`), and so is a text that reads as
  one: an optional minus, digits, and an optional decimal part after a point (`"10"`, `"-2.5"`), with spaces around it
  left out. XPath, regex and CSS give text, and their `"10"` is the number 10, so `"10" >= "9"` holds and
  `"2" >= "10"` does not.
  - `<`, `<=`, `>` and `>=` compare numbers only. A value that is not a number (a text that does not read as one, a
    boolean, `null`, a list) fails the page, with a message that names the feed and the side, never the value.
  - `=` and `!=` compare two numbers as numbers (`"2"` equals `2`), and any other two values as they are. A text
    equals the same text, a boolean the same boolean, and `null` only `null`.

  A name that the feed does not see is refused before the run (`variable.unset`).
- **`carry name = query`** reads a value on the page where the [pass](../glossary.md#pass) ends, and the next pass of
  the same values starts from it ([Carried values](#carried-values)). **`carry name = started minus d as "pattern"
  in "zone"`** carries the time the pass started instead ([A carried time](#a-carried-time)). A feed may carry more
  than one value.
- **`restart when status n, ...`** names the statuses with which the source refuses where a pass starts from what
  an earlier pass left, so that the feed starts over ([Starting over](#starting-over)).

**A feed ends** at the first of these, and only there:

1. a page's `next` gives `null`, which a `jq` or `css` query also gives when it finds nothing (an `xpath` query that
   finds nothing fails the step, [xpath](xpath.md#what-a-query-reads-and-gives));
2. a page has no items, because its `items` step finds none (a feed without an `items` step goes on until 1 or 3);
3. its `stop when` holds on a page.

The page that ends the feed is complete, and it is kept when it has items. `stop when` is asked after the page's
steps. A page without items ends the feed before `stop when` is asked.

**Pages complete in order.** The next page is asked for once the steps of the page before it are done and the feed
does not end there. How far ahead the feed reads is the task's read-ahead ([Task settings](#task-settings)). With 0,
the default, the next page is asked for when the page before it is complete. With `n`, the feed reads ahead while
fewer than `n` positions, counted over all pages so far, are not yet published.

**Every complete page is kept.** Its answer's body is written to the topic `<topic>-pages` under the content key
`page`, with its [page mark](../glossary.md#page-mark) beside it. A later run resumes from it
([Resuming](#resuming)). A page that the entry limit cut is not kept.

#### Carried values

A feed's pass ends where its paging ends. A run after it reads the feed's last page again to see whether the source
grew ([Resuming](#resuming)), which suits a source whose last page grows. A source that gives a link or a time to ask
for what changed since needs the next pass to start from a value the pass before ended with. `carry` says which:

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

- The query is read on the page where the pass ends: its `next` gives `null`, its `stop when` holds, or it has no
  items. A page that the entry limit cut ends no pass.
- The values are kept in the pass's `end` record ([Page documents](#page-documents)), once every entry of the pass is
  written. A query that finds nothing there fails the run (`carry.missing`), and no `end` is kept, so the next run
  reads that page again. A value longer than 64 KiB, as text in UTF-8, fails the run too (`carry.too-long`). A
  message names the feed and the value, never what it holds.
- The name is the feed's paging value, or a parameter of the specification (`check.carry-name`), and a feed carries a
  name once. A carried paging value is the first page of the next pass, and the start is not asked. A carried
  parameter is seen by the feed in the parameter's place, and the start runs with it. The feed need not read it: a
  feed that carries a parameter it does not read lists every page again in each pass, as the first pass did.
- A value the task gives the parameter (`PUT /tasks?since=...`) wins over the carried value for that run. That is how a
  window is run again.
- A carried value is stored, so it is never secret: its value is a query of an answer, and a carried parameter whose
  name is secret, or whose default reads a secret, a setting or a call, is refused (`check.carry-secret`).
- Carried values belong to the values of the feed's parameters: a pass with other values starts from the start. A
  pass that a later run goes on with keeps the values it started from.

#### A carried time

A source that lists what changed since a time needs the next pass to ask from when the pass before started:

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

- `started` is the time the pass started, from the worker's clock. The `pass` record keeps it (`"started"`), and a
  pass that a later run goes on with keeps the time it started at.
- `minus d` takes an overlap off it (`10m`; a duration as `retry while` writes it, more than zero), for a change the
  source shows late.
- `as "pattern"` writes it in a pattern of Java's `DateTimeFormatter`, `uuuu-MM-dd'T'HH:mm:ssxxx` when it is left out
  (`2026-12-10T07:50:00+00:00`); `in "zone"` in a zone, `UTC` when it is left out. The pattern has one width in its
  zone, so two values compare as text as they compare as times: one that Java cannot read, or whose text varies in
  width (the name of a month, or an offset written `Z` in one season and `+01:00` in another), is refused
  (`check.carry-pattern`), and so is a zone Java does not know (`check.carry-zone`). Write the parameter's default
  in the same pattern.
- A pass from a carried time with an overlap lists again what the pass before it listed in the overlap, and skips
  those positions: every position the pass before listed on its pages, those it wrote and those it skipped in turn,
  read back from the page topic, from that pass's `pass` record to its `end`. A page of more than 10,000 entries
  keeps no hashes, and its positions are not skipped.
- `started` is a value only a `carry` line takes; a name `started` cannot be carried by name.

#### Starting over

A source may no longer have what an earlier pass left: a delta link that expired, which it answers `410`, or a page
it dropped. `restart when status 410` names such refusals, each a 4xx or a 5xx, each once
(`check.restart-status`). It cannot name what dc answers itself: a `401` runs the login again, and a `429` or a `503`
makes the host's limiter wait and ask again ([A busy source](#a-busy-source)), so neither is a sign that what the
pass started from is gone.

- It applies to the first request of a pass that starts from what an earlier pass left: a carried value, the last
  page of a pass that ended read again, or the page a pass that a later run goes on with starts at. Any other request
  refused so fails as any refusal does.
- The feed then starts a new pass, which replaces the refused one: from the start of the pass, with the values it
  carried, when a pass that goes on was refused at a later page; else from the feed's start, without carried values.
  The new pass skips every position the refused pass wrote, read back from the topic. A position the source gives
  again in the new pass that the refused pass did not write is written again, as in any new pass.
- Its `pass` record says so: `"from":"restart"` and `"status":410`, so a reader of the page topic sees where the
  source started over.
- A second refusal in a run fails it: the new pass's first request is not tried again.
- A feed with a restart line keeps the paging value its pass started at in every record of the pass (`start`), so a
  pass that goes on knows where to start over.

A journey by requests takes the same line, once in its block, and starts over at its first request
([A journey by requests](journey.md#a-journey-by-requests)).

**A feed gives nothing back** to its caller. The call gives it its parameters: the arguments are read once from the
caller's document, and they are the same on every page. A feed that is the start function takes no parameters
(`check.start-parameters`).

### Steps

A request or a feed runs its steps in order on its answer: `items`, `store`, `call`, `each` and `process`.

**`items split key query { ... }`** splits the answer into items. Each item gets its key, read by `key` from the item
and seen as the name `key`, and its own `var` lines, read from the item, each seeing those before it. An answer
without items runs no item: the function's later steps do not run, and in a feed the feed ends. A request has at most
one `items` step directly in it (`check.more-than-one-items`), and an `items` step never stands inside another `items`
or an `each`, in its function or through calls (`check.nested-items`).

The items are counted first. Then the steps of each item run on a thread of their own, at most
`data.collector.worker.threads` items at once (the number of processors plus two by default). The items of an answer
split by a query are waited for after every `data.collector.worker.item-batch` items when that key is set, and those
of `json-items` or `xml-items` after every thousand. Once an item has failed, or the task's entry limit has ended the
stream, no more items start, and the rest of the answer is not read.

**`store key`** buffers content under the position of the item it is in, with the
[content key](../glossary.md#content-key) `key`. A name is the key as written (`store entry` stores under `entry`),
and a string is a template that the item's values fill in. Directly in `items`, it stores the item itself, with the
state of its `with` block, each value a template. In an `each`, or in a function called from the item, it stores the
answer of its function, without state. An item that stores nothing is no message and holds nothing back. The content
key `manifest.json` is the store's own, for the message's manifest: a `store` whose key is `manifest.json` fails the run
instead of replacing the manifest.

A `store` must be inside `items` on every call path from the start function (`check.store-outside-items`).

**`call function(name = query, ...)`** runs another function. The function says what it takes:
`get customer(id) "/customers/${id}"`. A call gives each parameter of the function and nothing else
(`check.missing-argument`, `check.unknown-argument`). Each argument is read from the document of the step the call is
in (its function's answer, the item, or the element of an `each`), with the names the step sees. A name alone,
`call customer(id)`, passes the value of that name, as `id = id` does, and `id = key` passes the item's key.

The called function sees its parameters, the specification's, its paging value when it is a feed, and what its login
gives. It sees nothing of its caller and gives nothing back. A request function fetches its own answer, and its steps
read that answer. So a call nested to any depth reads what its own function fetched, and a step after a call reads its
own function's answer.

**`each split { ... }`** runs its steps for each element of the document of its step, one after the other, on the
thread it is on. Its split, and every query under it, runs without the step's names, so it takes no binding
(`query.binding-out-of-scope`).

**`process "name" yields names`** runs a [processor](../glossary.md#processor) of the deployment, found by its name.
A new processor is made for each step, and no class is loaded by a name from a specification. The processor is given
the answer of the step's function and the names the step sees. The names it gives back are seen by the later steps of
the function, and by the arguments of their calls. The step fails when a name it `yields` is not among them.

A processor can give back any name, so the check of names reads nothing after a `process` step in its function as
unset. Such a read is neither refused nor warned about, and it fails the run when the processor did not set the name.
A function that the step's function calls sees only what the call gives it. How a processor is written and installed
is in [A processor](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#a-processor).

The example below shows the steps together. A `post` searches for open orders and splits them into items. Each order
is stored with a value of its state, its lines are fetched by a call, and each attachment of the order is fetched by
a call in an `each`. The token is a [secret](../glossary.md#secret) that the operator binds to the origin of the API.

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

Each order becomes one message at its position, the order's id. It holds the documents `order`, `lines`, and one
`attachment-<id>` for each attachment, since the content key of the last `store` is a template that the attachment's
id fills in. The function `lines` asks again every 5 seconds while the source answers `202`, which says the lines are
not ready yet.

### Task settings

Four things say how a run goes, not what it collects: `limit`, `read-ahead`, `debug` and `previous`. They are
[task settings](../glossary.md#task-settings), given by the task as query parameters of `PUT /tasks`, never lines of
the text, so a specification cannot have a parameter of one of those names (`check.reserved-name`). Every other query
parameter gives a value to a parameter of the specification. [Task settings](../user/rest-api.md#task-settings) in the
REST API says what each does and its default.

### Queries

A query reads a value or a list of parts from a document. In a pipeline `a | b`, the result of `a` is the input of
`b`.

A query in a query language is the language's name and its text in a raw literal: `jq '.id'`. The `uses` line names
the language with its version, `uses api 1, jq 1`, and a query of a language the line does not name is refused at the
query (`spec.not-in-uses`). The name is looked up among the query languages of dc and those a deployment adds as
[plug-ins](../glossary.md#plug-in). A specification never names a class. A language that dc does not have is refused
at the `uses` line (`spec.unknown-feature`), and a text the language cannot read is refused at the query
(`query.syntax`).

A language reads the document at hand (the answer, the item, or the element of an `each`), or, as `regex` does, the
text of the query before it in the pipeline. An item that one language split is read by another from the bytes the
first wrote for it. An item of `css` read by `jq` is its HTML read as JSON, and it fails.

The terms of `api`:

- **A name** alone gives the value of that name, with its type (`id = key`). **A whole number, `true` or `false`**
  alone gives itself. Neither takes an input, so neither stands after a `|` (`model.misplaced-term`).
- **`body`** gives the body of the function's answer as text, such as a token that a login's request is answered
  with: `next token = body`.
- **`json-items`** and **`xml-items`** split a large body without holding it in memory. They stand only as the split
  of an `items` step directly in a request or a feed (`check.misplaced-stream-items`). `json-items` gives each object
  of a JSON array at the top of the body; query the items with jq. An element that is no object, such as a `null`,
  fails the step, by its index and its kind. `xml-items` gives each child element of the root as
  a document of its own, read without namespaces as XPath reads a body, with the namespace declarations of the root.
  `<orders><order>...</order></orders>` gives each `order`, queried as `/order/id`.

**A value keeps its type.** Each query language says what it gives, with which type. A paging value, a call's
argument, an item's `var` line and a binding hold a value with its type. `stop when` and a `next` read a number that
XPath, regex or CSS gives as text as a number. An item's key, its position, is the text of its value, and so are the
input of a regex and the value that the `when` of an `accept` compares. [The core](core.md) says how a value is
written into a text.

**Bindings.** A query's text is never a template. A `${` in the text of a query that reads the document is refused
(`query.template`). A value of the run reaches a query through a **binding**, `with { name }` or
`with { name = other }`, which the query reads as `$name`. A binding on a query of a language that takes none is
refused (`lower.bindings-not-taken`), and so is a binding the query cannot read as `$name` (`query.binding-name`). A
binding of a name that the function does not see is refused before the run (`variable.unset`).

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

Besides [the values of the core](core.md), `api` takes these where its grammar says:

- **A query** stands in the arguments of a call, the key and the `var` lines of an item, a feed's `next` and
  `stop when`, a login's `next` and `expires` ([`auth`](auth.md)), the `when` of an `accept`, and the splits of
  `items` and `each` ([Queries](#queries)). A name alone is a query that gives the value of the name, and a whole
  number, `true` or `false` alone is one that gives itself (`stop when jq '.count' = 0`).
- **A `next` adds a whole number.** `next name = query + n`, or `- n`, gives the query's whole number plus or minus
  `n` (`next page = jq '.page.number' + 1`). A text that reads as a whole number counts as one, since XPath and regex
  give text. Any other value fails the page, and so does a sum larger than a 64-bit whole number holds. A query that
  gives nothing gives nothing, and the feed ends. Any other arithmetic is written in a query language:
  `jq '.page + 1'`.
- **Comparisons** stand in `stop when` only: `=`, `!=`, `<`, `<=`, `>` and `>=` between two queries ([Feeds](#feeds)).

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

**What a value sees.** A value sees the names of the step it is in: the parameters of the specification and of its
function, a feed's paging value, an item's `key` and `var` lines, and what a `process` step before it in its function
set. A read of a name that is not seen is refused before the run
([A variable that is not set](#a-variable-that-is-not-set)). After a `process` step, a name that is not set fails the
step with a message that names it, never a value.

**Secret values.** A [setting](../glossary.md#setting) is how a credential reaches a specification, and a function may
make a signature or a token. So a value that holds one is secret, whatever its name. These are secret:

- a parameter whose default reads a setting, makes a call, or reads a secret name, also as an argument of a call;
- a parameter of a function that a call gives a value that reads a secret name of the caller (a name, or a binding of
  a query), and a `var` of an item that reads one, in that function only, also through calls in `items` and `each`
  and calls of feeds;
- a header of the source, of a function or of a login's request whose value reads a setting, makes a call or reads a
  secret name;
- the arguments of a signer and the names they read, everywhere, and the headers a signer adds.

A secret parameter of a feed does not count in its page mark. Secret values are masked wherever a run masks a secret
([What never reaches a log or an answer](../user/security.md#what-never-reaches-a-log-or-an-answer)). The URL that a
dry run shows writes each secret name, each setting and each call as `****`.

## Where credentials go

The credentials of a source go only to the hosts they are for, by [origin](../glossary.md#origin): the scheme, host
and port of a URL, the port being the scheme's default when the URL names none. So `https://api.example.com/v1` and
`https://api.example.com:443/v2` are one origin, and `http://api.example.com` and `https://files.example.com` are two
others. [Where credentials go](../user/security.md#where-credentials-go) has the rule of each credential, and the
operator's bindings of secrets, keys and logins. In short:

- The source's `header` lines (or the worker's headers in their place) and its `signed by` go only to the origin of
  the source's URL.
- A login's headers, its session and its cookies go only with a request that names the login (`auth`), to the
  source's origin or an origin the login lists with `for` ([`auth`](auth.md)).
- A request's own `signed by` makes it a request to the source's origin.
- A request's own `header` lines go with it wherever it goes, but a header that reads a secret goes only to an origin
  the secret is bound to.
- The headers [dc adds](#the-headers-dc-adds) go with every request.

So a next link to another host is sent with its own headers and those dc adds, and nothing else. These requests fail
before they are sent, with a message that names no URL, header or value:

- a request that names a login and goes to an origin the login is not for ("The login session is not for the host
  of this request");
- a request with a signer of its own that does not go to the origin of the source's URL;
- a request that reads a secret its origin is not bound to ("The secret name may not go to https://host").

When the text itself says the URL's origin, the check refuses the first two before the run (`check.not-for-host`, at
the URL). The text says the origin when the URL has no `${`, starts with `/`, or has its scheme, host and port before
its first `${`. A URL whose origin a value gives is checked when it is filled in. A request with a signer of its own
in a specification without a source is refused too (`check.no-source`).

**Without a source**, a request that names a login goes only to an origin the login lists with `for`, and the
worker's headers go with every request but a login's own.

This request names the login `session` and goes to another host than the source's:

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

`POST /specifications/validate` refuses it:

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

The HTTP client follows no [redirect](../glossary.md#redirect). dc follows each one itself, one hop at a time, and
each hop goes through the host limiter of its own host, carries only the credentials that may go to its origin, and
passes the [address guard](../glossary.md#address-guard).
[Redirects and credentials](../user/security.md#redirects-and-credentials) has what a hop carries, and
[The address guard](../user/security.md#the-address-guard) which hosts a hop may reach.

- **What is followed.** An answer `301`, `302`, `303`, `307` or `308` with a `Location`, which neither the request's
  `accept` nor its `retry while` takes, is followed to its `Location`, resolved against the URL of the hop it
  answered. A `303`, and a `301` or `302` after a `post`, becomes a `get` without the body. A `307` and a `308` keep
  the method and the body.
- **What is an answer.** Any other `3xx`, a `3xx` without a `Location`, a `304`, and a `3xx` that `accept` takes are
  answers. With `data.collector.http.redirects.max` set to `0`, a redirect is the answer.
- **What fails the request** at once, without another attempt: a hop past the most
  (`data.collector.http.redirects.max`, 10; `redirect.too-many`), a hop back to a URL the request was sent to before
  with the same method (`redirect.loop`), a hop from `https` to `http` (`redirect.https-to-http`), a `Location` that
  is not an `http` or `https` URL with a host (`redirect.bad-location`), a hop that would carry a secret where it may
  not go (`redirect.secret`), and a hop to an address dc must not reach (`address.refused`). The message names
  origins, never a path or a query.
- **Each hop** takes a place at the gate of its own host, with the run's limits for that host, and its answer is read
  with that host's signals. A hop that fails fails the attempt, and the next attempt starts again at the request's
  own URL.
- **On the stream.** The manifest keeps the URL the request asked for (`url`), and after a redirect `final-url`, the
  URL of the last hop, and `redirects`, the number of hops. A last hop at another origin than the request's is kept
  by its origin alone, `https://files.example.com/****`, since a pre-signed URL's signature is a credential while it
  lasts; a crawl keeps it whole ([crawl 1](crawl.md)). The status, the headers and the body are the last hop's, and a
  page's `next` and the queries read the last hop's answer.
- **A fetcher** follows no redirect of its own. dc follows one it gives with the same fetcher
  ([Fetchers](#fetchers)). The requests of an `oauth` login follow none, and a redirect fails the login
  ([`auth`](auth.md)). A dry run follows none either ([A dry run of one page](#a-dry-run-of-one-page)).

## Signers

A [signer](../glossary.md#signer) adds the headers that sign a request, as a service with a security scheme of its
own asks: an HMAC of the request, a signature of AWS's kind, a time and a nonce. A provider of signers is a plug-in of
the deployment and a feature of the language. The `uses` line names it with its version, and its document gives its
signers, their arguments and the headers each adds. The server image has no provider of signers;
[A provider of request signers](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#a-provider-of-request-signers) says how one is written,
and [Adding plug-ins](../user/operations.md#adding-plug-ins) how one is installed.

A source whose requests a provider named `hmac` signs. The server image has no such provider, so the block is not
checked as dc text:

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

- **Where it stands.** In the source, it signs every request of a function to the origin of the source's URL. On a
  request or a feed, it signs that request in place of the source's signer, and the request then goes to that origin.
  On a request of a login, it signs that request, wherever it goes. Each place has at most one.
- **Its arguments** follow the rules of a call's arguments ([the core](core.md)), each by its name: a name, `'text'`,
  a whole number, `true`, `false` or `setting 'key'`. A name alone passes the value of that name (`keyId` is
  `keyId = keyId`). A secret goes to a signer through a parameter whose default is `secret '...'`, which must be bound
  to the origin of the request signed (`data.collector.credentials.<name>.origins`). In the source's signer a name is
  a parameter of the specification, in a function's a name the request's URL sees, and in a login request's a name
  the login sees.
- **An argument of the type `key`** is the name of a private key in the worker's secrets provider, written as
  `'text'`. The signer gets a key that signs bytes and never gives the key itself. The key signs only for the origins
  the operator binds it to, `data.collector.credentials.<name>.origins`, so a text cannot have a stored key sign for
  an origin of its own choosing.
- **A key's refusals.** A key bound to no origin, or to issuers only (as a login's client key is), refuses the run
  before anything is sent ("The key 'name' in the argument key of the signer jws.sign is bound to no origin"). A
  request to another origin fails before it is signed or sent ("The key name may not sign a request to
  https://host").
- **Before the run** the check refuses a missing or unknown argument (`signer.arguments`), a signer the provider does
  not give (`signer.unknown`), and a provider that the `uses` line does not name (`spec.not-in-uses`).
- **When it is called.** Before each attempt, once the attempt has its place at the gate, with the request as it will
  be sent: its method, URL, headers and body. The headers it gives are added after every other header. A header it
  gives that its provider does not name, or no header at all, fails the request. A signer that throws fails the
  request at once, with a message that names the signer and the class of what it threw, never its message. A request
  that is tried again is signed again.
- **Its values are secret**: its arguments, the names they read, and the headers it adds, which are masked wherever a
  run masks a secret header. A dry run calls no signer, and shows each header the signer adds as `****`.

## Fetchers

A [fetcher](../glossary.md#fetcher) gets the answer to a request. `http`, dc's own, sends the request with the JDK's
HTTP client. It is part of `api 1`, is the fetcher of every request without a `fetch with` line, and is never named.

A deployment may add others as plug-ins, each a feature of the language. The `uses` line names it with its version, and
its document lists its options, their types and which are required. A fetcher reaches what `http` cannot, such as a
page that a browser renders. The server image has the fetcher `browser`, which renders a page in Lightpanda
([Crawling](../user/crawling.md#pages-made-by-scripts-the-browser)).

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

- **`fetch with fetcher(name = value, ...)`** stands at most once in a request or a feed. It names the fetcher and
  gives its options by their names, with the rules of a call's arguments: a name, a text in quotes, a whole number,
  `true`, `false` or `setting '...'`. A name alone passes the value of the same name (`wait` for `wait = wait`). A
  feed's fetcher fetches each of its pages and the request of its `start`. A request of a login always goes through
  `http`. A crawl takes the line too, for its HTML pages ([`crawl`](crawl.md)).
- **Before the run** the check refuses `fetch with http(...)`, since `http` is never named, and a name on the `uses`
  line that is no fetcher dc has (`fetch.unknown`). It refuses a fetcher that the `uses` line does not name
  (`spec.not-in-uses`) or that dc does not have (`spec.unknown-feature`).
- **Its options** are checked before the run: an option the fetcher requires and the text leaves out, an option it
  does not take, and a value of another type than the option's are refused. Then the fetcher checks the options the
  text writes. Every problem is in one diagnostic (`fetch.options`). An option given as a name or a setting is checked
  by the fetcher in the run.
- **No credential goes through another fetcher.** A fetcher may make requests of its own (a browser fetches a page's
  scripts and images), which dc cannot sign and whose origins dc does not choose. So a request through another fetcher
  than `http` that names a login (`auth`) or a signer (`signed by`) is refused before the run (`fetch.credentials`).
  So is one whose URL starts with `/` when the source has a signer. One that the source's signer would sign once the
  run fills in its URL fails at the request, before it is sent.
- **Only the request's own headers go to it.** The fetcher is given the request's own `header` lines, its body's
  `Content-Type` and the headers [dc adds](#the-headers-dc-adds). It never gets the source's headers or the worker's,
  which go only with requests through `http`. A header of the request's own that is secret is refused before the run
  (`fetch.credentials`). A header is secret by its name (`Authorization`, `Cookie`, or a name with `key`, `token`,
  `secret`, `signature` or `password` in it) or by what it holds (a setting, a call, a secret name). A header that the
  deployment's `data.collector.secret-headers` makes secret fails the request before it is sent.
- **Where it sends.** A fetcher sends the headers it is given only to the origin of the request's URL, never with a
  sub-request to another. It follows no redirect: it gives the redirect as its answer, and dc follows it with the same
  fetcher, as for `http` ([Redirects](#redirects)). A fetch that ends at another URL than the request's is checked as
  a hop of a redirect is, against the address guard, before its answer is read.
- **Its own requests.** A request a fetcher makes of its own for a page, such as a script or an image a browser asks
  for, goes only where the [address guard](../user/security.md#the-address-guard) lets it, and waits for its place at
  the [host limiter](#limits) as dc's own requests do. To the page's host it runs under the place the page holds there,
  and to another host it takes a place of its own.
- **The limits of its own requests.** Such a request counts against the host's spacing (`at most n per second` or
  `per minute`) and its [budgets](#budgets-and-costs), by the cost line of its method and path. It waits for a pause
  of the host, and its answer is read for a busy source and a block. It is never tried again. A request the limiter
  refuses (a block, a spent budget, or a start later than the time left of the attempt) is not sent, and the page goes
  on without it.
- **Around the fetch nothing changes.** The headers and where they go, the limits of the host, the attempts and their
  waits, a busy source, `accept` and `retry while` are dc's, and act on what any fetcher gives. A fetcher is given
  each attempt with the request's method, URL, own headers and body, and the values of its options. A fetch without a
  status is a success: `accept`, `retry while`, a busy source's wait and a login's `401` act only on a fetch with one.
- **A fetch that fails.** An attempt that takes longer than `data.collector.http.request-timeout` is cancelled and
  counts as failed, as one that throws does. A file of an answer that still comes after is deleted. A fetcher that its
  provider cannot open fails the request at once, without more attempts, and so does every later request of the run
  through it.
- **The body.** A fetcher gives the body decoded, since it negotiates and decodes content codings itself. What it
  gives is held to the same [most](#the-body-of-an-answer) as `http`'s. dc tells the fetcher the most, and a fetcher
  that stops at it fails the request as `http`'s body over the most does (`response.too-large`, no retry).
- **What is stored.** The body a fetcher gives is stored as `http`'s is, with the content type the fetcher gives, or
  its `Content-Type` header, or else `application/octet-stream`. The manifest of a document fetched through another
  fetcher has `fetch-info` in place of `http-info`: the fetcher's name (`fetcher`), the URL it ended at (`final-url`,
  by its origin alone when that is another origin than the request's),
  its status when it has one (`status`), and what the fetcher reports (`details`).
- **Secrets.** An option that reads a setting or a secret name is secret. No option's value is in a log, a message or
  a dry run's answer.
- A dry run calls no fetcher. The saved answer is the answer of the request, whatever it fetches through, and its URL
  and headers are masked as for `http` ([A dry run of one page](#a-dry-run-of-one-page)).

## A variable that is not set

The check of a specification, at `PUT /tasks` and at `POST /specifications/validate`, refuses a specification that
reads a name where it is not seen. It gives one diagnostic of the code `variable.unset` for each place and name. Each
function is checked once, on its own, since it sees only what it is given, whatever calls it. The check looks at:

- every name a value reads, in a string or as an argument of a call: a URL, a header, a body, the key and the state of
  a `store`, every line of an `oauth` login, a name alone in a query (`call f(id)`), the topic, the source's URL and
  headers, and the default of a parameter of the specification;
- every binding of a query;
- the `start`, `next` and `stop when` of a feed, and whether its URL reads its paging value
  (`variable.paging-unread`);
- each login that a request reached from the start function uses, once, in its own scope;
- the values a task gives: a name the specification has no parameter of (`variable.unknown-parameter`), and a value
  its parameter's type does not take (`variable.parameter-type`), with a message that names the type and never shows
  the value.

What each part sees, as the engine runs it:

| Part | Sees |
|---|---|
| a parameter's default | the parameters written before it |
| the topic and the source | the parameters of the specification |
| a function | the parameters of the specification and its own, nothing of its caller |
| a feed's `start` | the parameters, the specification's and its own |
| a feed's page | the parameters and the paging value, under the start's name, in its steps, `next` and `stop when` |
| a call's arguments | the names its step sees |
| an item | its `key` and its `var` lines, each seeing those before it |
| a step after a `process` step | anything: what a processor gives back cannot be known before the run |
| a login | the parameters of the specification; its requests also the `next` values of the requests before them ([`auth`](auth.md)) |
| a login's other lines | the parameters of the specification: its `for` lines, and the lines of an `oauth` login |
| a signer's arguments | the names the request it signs sees; the source's signer the parameters |
| a fetcher's options | the names the request it fetches sees |

A setting is never a finding, nor is the provider or the function of a call, since neither is a name. The message
names the name and where it is read, and says what a function sees, never a value or a text. This feed reads a name
that nothing sets in its start, and its URL does not read its paging value:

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

`POST /specifications/validate` refuses it:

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
    "message" : "The URL of the feed loop does not read its paging value from: every page would ask for the same URL; write ${from} where the page goes"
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

## A wrong query

The check refuses a specification with a wrong query, with a diagnostic for each, at the query:

- a query its language cannot read (`query.syntax`). The message shows the query's text, which is the
  specification's own, and the language's problem;
- a split that gives one value (`query.not-a-split`): a query of a language that does not split, `body`, a name alone,
  or a whole number or a boolean;
- a `${` in the text of a query that reads the document (`query.template`);
- a binding that the query cannot read as `$name` (`query.binding-name`);
- a binding on the split of an `each`, or on a query under it, which runs without the step's names
  (`query.binding-out-of-scope`).

A split that does not compile is a `query.syntax` error only, and each query is reported once. Each query language
lists the codes it gives in its document. In this specification the split writes a template and the key has a stray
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

`POST /specifications/validate` refuses it:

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
    "message" : "A query text is not a template: the ${ at offset 28 is not evaluated; a value of the run is given to a query with a binding, which the query reads as $name"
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

The `range` of a query's diagnostic is its place in the text of the query; `line` and `column` give its place in the
file.

## Checks on the model

Before a run, dc checks whether the parts of a specification fit together (`check.*`) as far as their structure
decides it, and what dc cannot run although the parts fit (`lower.*`). A finding is an error when a specification
that has it cannot do what it says. It is a warning when the text is legal and probably a mistake.
`check.unreachable-function` and `check.header-case` are warnings, and a text with only warnings is valid. Every code
is in [Codes](#codes). Some say more than their line there:

- `check.cycle` is reported once for each cycle, at the call that closes it, with the functions on it (`a -> b -> a`).
  The cycle is not followed.
- `check.store-outside-items`: a call path from the start function reaches a `store` outside any `items`: directly in
  a function, or in an `each` with no `items` around it on that path. A function called both from inside `items` and
  from outside is reported for the path from outside. A function that the start function does not reach is not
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
- `check.not-for-host`: a request whose URL, as the text writes it, goes to an origin its login or its own signer is
  not for ([Where credentials go](#where-credentials-go)).
- `check.too-large`: more than 100 000 steps along the call paths of the model, or an address more than 1 000 segments
  deep.
- `limits.*`: a block of limits that breaks a rule of [Limits](#limits) or [Budgets and costs](#budgets-and-costs).

A finding that depends on the call path (a cycle, a `store` outside `items`, an `items` inside `items` through a call)
is reported once, at the first path that reaches it. Every other finding is found in every function, reached or not.
A login is checked as a request function is: the names of its headers and of its requests' headers, the `when` queries
of its `accept` lines, and a `json-items` or `xml-items` in a `next` or an `expires`.

A message names ids and names only, never the text of a string or a query. The checks never throw, and they are
bounded: a cycle is not followed, and past their limits they stop with `check.too-large`. The checks as code are in
[The engine](https://github.com/descoped/data-collector-project/blob/master/docs/developer/engine.md#the-compile).

This source claims statuses that dc reads itself, and starts above its cap:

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

`POST /specifications/validate` refuses it:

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
    "message" : "The limits block of the source has 429 in busy when, which dc reads as busy already, as it does 429 and 503"
  }, {
    "severity" : "ERROR",
    "code" : "limits.reserved-status",
    "address" : null,
    "field" : "source.limits",
    "range" : null,
    "line" : 6,
    "column" : 5,
    "message" : "The limits block of the source reads the status 404 as busy or blocked: dc reads it as an answer, since what is asked for is not there"
  }, {
    "severity" : "ERROR",
    "code" : "limits.start-above-cap",
    "address" : null,
    "field" : "source.limits",
    "range" : null,
    "line" : 6,
    "column" : 5,
    "message" : "The limits block of the source starts with 4 at once, above its at most 2 at once, which the limiter never passes"
  } ]
}
```

## A dry run of one page

A [dry run](../glossary.md#dry-run) tries one request function, or one page of a feed, against an answer saved from
its source. It sends nothing and stores nothing, and tells what a run would do with that answer. The server answers
it at `POST /specifications/dry-run?function=<id>`. [Try one page](../user/rest-api.md#try-one-page) gives its
body and answer, and [Collecting from an API](../user/specifications.md#try-one-page-with-a-dry-run) shows one.
Save a page from the source once, with `curl -i` for example, then change the text and try it again until the page
gives what it should, before a run writes anything.

The engine runs the function's own steps as a run runs them, so what a dry run says a page gives is what a run gives
for that page:

1. The text is read and checked as `PUT /tasks` checks it. A text with an error is answered with its diagnostics.
2. The specification's parameters are read, as when a worker is built. The dry run gives values for them as a task
   does (`parameters`), and the check reads each as the type of its default.
3. The function gets its parameters from the arguments of the dry run (`arguments`), as from a call. A parameter that
   is not given, and an argument the function does not take, are refused. A feed runs one page. Its paging value is
   the argument of its name when the dry run gives one, and else its start's value. Give it to try a later page: with
   `start page = 0`, the argument `page = 3` tries page 3. A feed whose start is a request needs its paging value
   given, since a dry run has one answer, the page's.
4. The function's request is made as a run makes it, and answered with the saved answer. `accept` checks the answer,
   and an answer it refuses fails the page at once, without a second attempt. The request is told with its URL filled
   in, but with each secret name, each setting and each call written as `****`, in the source's URL too, and with its
   secret headers masked. So is the request a call would send.
5. The steps run on the answer. The items are split and keyed, each item's steps run, and what a `store` would buffer
   is told by position. A `call` is told, with its arguments and the first request its function would send, and is
   not followed: the called function sends nothing and stores nothing.
6. A feed's `next` is read and its `stop when` asked. The dry run tells the next paging value, whether the feed ends
   at the page (`ends`), and the page mark the page would be kept under in `<topic>-pages`.

A step that fails ends the page, as in a run, and the dry run tells the failure with what the steps did before it.

What a dry run does not do:

- **A journey or a connector** is refused. A journey's page is the one it ends on, and a connector's walk is the
  connector's code.
- **A `process` step** in the function is refused, since a processor is code dc does not see into, which could send
  or store. What a `process` step of another function gives reaches the function as an argument of its call, so give
  it as an argument of the dry run.
- **`retry while`** is refused when the saved answer has the status the rule sends the request again for, since a dry
  run has one answer. Save the answer that ends the retry. With another status, the rule does not apply.
- **A redirect is not followed.** A saved answer that is a redirect a run would follow ([Redirects](#redirects)) is
  told by the origin its `Location` leads to (`redirect`), and the steps do not run. The failure says
  `redirect.dry-run`. Save the answer at the end of the redirects, and try the function with that.
- **The saved body is taken as decoded.** A dry run decodes no content coding, whatever the saved headers say. The
  body is held to the most of a body, and its kind decides whether a query reads it, as in a run.
- **The entry limit** is not applied, and the content store's limits are not checked, since a dry run stores nothing.
- **The function runs alone**, not under the function that calls it in a run. A `retry while` of a `get` above it,
  which its requests follow in a run, does not apply.
- **No setting is set** on the server, so that no configuration value reaches the answer. Give a parameter whose
  default reads a setting as a parameter of the dry run.
- **No login runs.** A request that uses one is made with each header of its login as `****`, and the request names
  its login (`auth`), in the answer and for a call. A `401` in the saved answer does not renew it, and is refused as
  any answer `accept` does not take. An `oauth` login is not refused either. It does not run, and its grant is never
  signed.
- **No fetcher is called.** A request through another fetcher than `http` is answered with the saved answer, as every
  request of a dry run is ([Fetchers](#fetchers)).
- **No signer is called.** A request that a signer would sign is told with each header the signer's provider names as
  `****`. The answer shows that it is signed and by which headers, never a signature. Where credentials go holds as in
  a run: a request with a login to an origin the login is not for fails the page.
- **No limit of the host applies.** A dry run sends nothing, so it waits for no limit, and a `429` or a `503` in the
  saved answer is refused at once as any answer `accept` does not take, whatever its `Retry-After`. The request it
  tells has the headers the text gives, and beside them (`defaultHeaders`) those a run would
  [add](#the-headers-dc-adds).

The dry run shows the limits that would hold for the host of the function's request if a run sent it now (`limits`):
the caps of the text's block for that host combined with those of the tasks running on it, the strictest of each;
where the limiter would start the host when it has no state for it yet; the statuses and the size the text reads as
busy or blocked; and what the limiter holds for the host now, as `GET /limits/<host>` shows it.

## Positions and the content stream

A position names one published item, such as an event id or a sequence number. dc buffers content in the
[content store](../glossary.md#content-store) under a position, and publishes positions to the specification's topic.
[Concepts](../user/concepts.md#topic-position-and-the-content-stream) explains the stream and its guarantees. This
section says how the words of `api` decide what is written.

### Publishing order

Each item of `items` has its place in the stream, in the order its page gives the items, and pages in the order they
come. What an item stores is buffered at its position at once, and the item is done when its steps are. An item is
released when it and every item before it are done. So positions are published in the order of the source, while
items run at the same time.

Several `store` steps with different keys add several documents to one position, which
become one message. A position that stands twice, in a page or across pages, is published twice.

### Page documents

Each complete page of a feed is published to `<topic>-pages` as a `page` record, when every item of it, and of every
page before it, is published: the page under the content key `page`, and its page mark under the content key `mark`. The
feed's pass has a `pass` record before its first page and an `end` record after its last, as the items of a request
function have before and after their entries. The `end` record holds the values the pass carries
(`"carry":{"link":"..."}`), and, when the pass ended at a page without items, that page under the content key `page`, as
the source sent it. A `pass` record says where the pass is from (`"from"`: `start`, `end`, `carried`, `replaces`,
`restart` with the refused `"status"`) and the values carried into it (`"carried"`). The record's position names it and
holds no value ([pages, page marks and resume](../user/concepts.md#pages-page-marks-and-resume)):
`{"layout":1,"n":7,"kind":"page","key":"3f2a9c41d07e5b18"}`. The page mark is a JSON object; of the feed it holds:

```
{"function":"orders","values":"eb5f171d84bbe62d","page":4,"next":5}
```

- `function` is the id of the feed.
- `values` is a hash (16 hexadecimal digits of a SHA-256) of the values of the parameters the feed declares
  (`feed files(folderId) ...`), each by its name and its value as text, in order. So the same feed for another folder
  or another account is another feed. Nothing else counts: not the paging value, not a parameter of the
  specification, not a setting and not a header.
- A parameter whose name is secret is left out of `values`: one that holds `key`, `token`, `secret`, `signature` or
  `password`, or is the name of a secret header, a header a login gives among them. No digest of a secret is written
  to the stream, and a new key or token resumes the feed instead of starting it over.
- A run with other values of the specification's parameters writes to another topic when its topic reads them
  (`topic "acme-${kind}"`). One whose topic does not read them resumes the feed as the same feed.
- `page` is the paging value of the page, with its type: a number is a number, a text a text.
- `next` is the paging value of the page after it, or `null` when the feed ended at the page.
- `last` is the page's last position. The state beside it holds `released`, a hash of each of its positions: a later
  run that asks for the page again does not write them again. A page of more than 10,000 entries keeps no hashes, and
  read again it skips its entries up to its `last`.

A page without items, a failed page and a page that the entry limit cut are not kept. So the last page mark of a
feed is always that of its last complete page.

The paging values are in the mark, never in the position, so no limit of a position touches them, and a store that
encrypts its content encrypts them.

### Resuming

Where a run [resumes](../glossary.md#resume) is dc's, and a specification says nothing about it. When a run starts, dc
reads the last record of `<topic>-pages`, whose mark holds the last page mark of every feed, and the last position of
the topic. A feed whose values are those of its last page mark starts from the mark's `next`, or from the page itself
when the feed ended at that page. A feed with other values, or with no page mark, starts from its `start`. So a feed
resumes from the page after the last one it completed, and a feed that ended asks for its last page again to see whether
the source has grown.

A position that a run committed is never written again. Every `items` step a run reaches is a
[listing](../glossary.md#listing), with a key of its call path, and resumes by its own records, whatever comes before
or after it in the text:

- A feed that ended asks for its last complete page again, and writes only the entries that page did not release
  before: those it gained since, when the source's last page grows. The page is kept again, without its document when
  it gained nothing.
- A list that ended (the items of a request function) is listed again, and writes only the entries its `end` did not
  release, wherever the source puts them now. A list of more than 10,000 entries (an item stream) writes only its
  entries after the last one it ended at.
- The listing the run stopped in goes on: a feed from the page after its last kept page, a list from its start. The
  first page it reads is the open page, the one the topic may hold entries of after the listing's last record; the
  positions the topic holds since that record are not written again, read back from the topic, those another listing
  wrote since too.
- A feed whose values are new while its pass was not ended (a start that creates a job again, with a new id) starts a
  new pass that replaces the one not ended: it skips every position written to the topic since that pass started,
  read back from the topic, those of other listings in that window too.
- A feed whose pass ended with carried values starts a new pass from them ([Carried values](#carried-values)), and
  reads no page of the pass before again.

A pass that starts after the pass before ended, with other values, is a new pass and writes its positions again: a
position a source gives again in a new pass is written again, which a key with a version makes the normal case.

## Configuration keys that affect a specification

Some keys of the server's configuration change how a specification runs, and a text cannot set them. They are in
[Configuration](../user/configuration.md), each with its default and its form:

- the HTTP client's timeouts, attempts and waits, the most of a body, the headers dc adds and the HTTP version
  ([The HTTP client](../user/configuration.md#the-http-client));
- the most redirects a request follows and the addresses the guard lets it reach
  ([Redirects and the address guard](../user/configuration.md#redirects-and-the-address-guard));
- the blocks, budgets and memory of the host limiter ([Limits per host](../user/configuration.md#limits-per-host));
- the items a run works on at once, and the task settings of a task that gives none
  ([Tasks](../user/configuration.md#tasks));
- the origins a secret may go to and a key may sign for
  ([Credentials and secrets](../user/configuration.md#credentials-and-secrets)).

## Further examples

The tests of dc read, check and run each of these made-up specifications, in
[`data-collector-core/src/test/specs`](https://github.com/descoped/data-collector-project/tree/master/data-collector-core/src/test/specs):

| File | Shows |
|---|---|
| [`extract-job-spec.dc`](https://github.com/descoped/data-collector-project/blob/master/data-collector-core/src/test/specs/extract-job-spec.dc) | A [journey by requests](journey.md#a-journey-by-requests) that starts a job and hands its id to a feed of its batches, with `retry while 404`. |
| [`html-list-spec.dc`](https://github.com/descoped/data-collector-project/blob/master/data-collector-core/src/test/specs/html-list-spec.dc) | An HTML list read with CSS selectors, the next page from a link, and the limits of a source. |
| [`changed-records-spec.dc`](https://github.com/descoped/data-collector-project/blob/master/data-collector-core/src/test/specs/changed-records-spec.dc) | The records changed since the pass before started, with an overlap (`carry since = started minus 10m ...`). |

The texts of the Acme stand-in are in [`examples/compose/acme`](../../assets/acme/README.md), and the
guides of Using dc run them. dc runs `api` for real sources too: the
[collectors](https://github.com/descoped/data-collector-project/blob/master/collectors/README.md) hold those specifications, each with its golden runs.

## Blocks, slots and words

The tables below are written from the tables the parser reads, as the JSON document of `api` is. A word's "Written"
column is the word and what follows it, in the notation of the [grammar](#grammar), with a block it opens written as
`"{" name-block "}"`.

### Blocks

<!-- generated blocks -->
| Block | What it is | Its lines, in order | Has one at least of |
|---|---|---|---|
| `source` | The headers every request to the origin of its URL sends, the signer of those requests, the certificate bundle of its TLS, and the limits of the hosts a run reaches: what each allows and how it speaks. | the headers, then the signer, then the certificate, then the limits |  |
| `limits` | What a host allows (its caps and budgets), where the limiter starts it, how it says it is busy or has blocked dc, and what a request to it costs; how the limiter learns and backs off is dc's. | the lines |  |
| `budget` | What the source's answers say of the budget: what is left of it, and when it renews; each once. | the lines |  |
| `request` | The lines of a request, then the steps that run on its response. | the request lines, then the steps |  |
| `feed` | The lines of the feed's request, its start, the steps of each page, its next, its stop and what a pass carries to the next. | the request lines, then the start, then the steps, then the next line, then the stop line, then the carry lines, then the restart line |  |
| `items` | The variables of an item, then the steps that run for it. | the variables, then the steps |  |
| `each` | The steps that run for each element. | the steps |  |
| `with` | The state stored with an item: entries, each a name and a value. | entries: `data-name "=" value` |  |
<!-- end generated blocks -->

### Slots

Besides [the core's](core.md#slots):

<!-- generated slots -->
| Slot | What is written there |
|---|---|
| `query` | Terms joined by \|, each giving its value to the next: a query language's word and its text, body, json-items, xml-items, or a name alone; or a whole number, true or false alone, which gives itself. |
| `binding` | A value of the run a query reads as $name: name, or name = variable. |
| `argument` | An argument of a call: name = query, or a name alone, which passes the value of that name. |
| `signer` | The name of a signer of a provider of signers. |
| `signer-argument` | An argument of a signer: name = a name, '...', a whole number, true, false or setting '...'; or a name alone, which passes the value of that name. Its value is secret. |
| `fetch-option` | An option of a fetcher: name = a name, '...', a whole number, true, false or setting '...'; or a name alone, which passes the value of that name. |
| `code` | A status code from 100 to 599, or a range of them: 200, 429, 200..299; every code of a range counts. |
| `comparison` | =, !=, &lt;, &lt;=, > or >=; a text that reads as a number compares as one. |
<!-- end generated slots -->

### Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `source` | `specification`, the headers | `"source" value [ "{" source-block "}" ]` | once | Where the requests go: a request's URL that starts with / is the source's URL followed by it; its headers and its signer go with every request to the origin of its URL, and what it allows holds for every request to its host. |
| `get` | `specification`, the functions | `"get" name [ "(" name { "," name } ")" ] value "{" request-block "}"` |  | A function that sends one GET request and runs its steps on the response; the first function of the text is where a run starts. |
| `post` | `specification`, the functions | `"post" name [ "(" name { "," name } ")" ] value "{" request-block "}"` |  | A function that sends one POST request and runs its steps on the response; the first function of the text is where a run starts. |
| `put` | `specification`, the functions | `"put" name [ "(" name { "," name } ")" ] value "{" request-block "}"` |  | A function that sends one PUT request and runs its steps on the response; the first function of the text is where a run starts. |
| `delete` | `specification`, the functions | `"delete" name [ "(" name { "," name } ")" ] value "{" request-block "}"` |  | A function that sends one DELETE request and runs its steps on the response; the first function of the text is where a run starts. |
| `feed` | `specification`, the functions | `"feed" name [ "(" name { "," name } ")" ] value "{" feed-block "}"` |  | A function that asks for a source page by page: one request for each page, its steps on each page, and the paging value moved on from page to page; dc resumes it. |
| `header` | `source`, the headers | `"header" data-name "=" value` |  | A header sent with every request of a function to the origin of the source's URL; a request of a login, or one to another origin, does not send it. |
| `signed` | `source`, the signer | `"signed" "by" name "." signer "(" [ signer-argument { "," signer-argument } ] ")"` | once | The signer of every request of a function to the origin of the source's URL: called before each attempt, it adds the headers that sign the request, after every other header. |
| `certificate` | `source`, the certificate | `"certificate" string` | once | The certificate bundle the HTTP client uses for TLS. |
| `limits` | `source`, the limits | `"limits" [ "for" value ] "{" limits-block "}"` |  | What a host allows and how it speaks: without for, the host of the source's URL; with for, the host of the origin, another host a run reaches. dc's host limiter holds it for every request of the run to that host, those of the logins too; the source has one block for its own host and one for each other host. |
| `at` | `limits`, the lines | `"at" "most" number ( "at" "once" \| "per" ( "second" \| "minute" ) )` |  | A cap of the host the limiter never passes: at most so many requests in flight at once, or started in a second or a minute, spaced evenly; each kind once. With several tasks on one host the strictest cap of them holds. |
| `start` | `limits`, the lines | `"start" "with" number "at" "once"` | once | Where the limiter starts the host when it knows nothing of it yet, and learns from there; at most the cap at once. Without it, a host with a cap at once starts at the cap, and one without at the run's threads. |
| `busy` | `limits`, the lines | `"busy" "when" "status" number` |  | A status the host answers to say slow down, besides 429 and 503, which dc reads as busy already: the limiter cuts the host, and pauses it until a Retry-After the answer gives. |
| `blocked` | `limits`, the lines | `"blocked" "when" ( "status" number \| "body" "under" number "KB" )` |  | What tells that the host has blocked dc: an answer with the status, or a 2xx answer (but a 204 or a 205, which has no body) whose body is smaller than the size, in kilobytes of 1024 bytes, which is a block page and not content; the size holds for every request of the run to the host but a login's. The request fails, and the host is stopped until its cool-down ends; the size once. |
| `budget` | `limits`, the lines | `"budget" number "per" duration [ "fixed" ] [ "{" budget-block "}" ]` |  | A budget of the host: at most so many units in any window of the length, or with fixed in each window that starts at a multiple of the length from midnight UTC (a length that divides a day). A request costs 1 unit unless a cost line says otherwise, so a budget without cost lines counts requests. dc spends its units evenly, with a burst of a sixtieth of it; a request whose units are spent waits for them to renew within data.collector.limits.budget-wait, and else the run's work on the host ends. Every attempt spends: a retry, a redirect hop to the host, a login's request. With several tasks on one host the lower budget of one window holds, and what was spent is the host's. |
| `cost` | `limits`, the lines | `"cost" number [ ( "plus" number "per" "item" query \| "or" ( "header" string \| query ) ) ] [ "for" [ ( "get" \| "head" \| "post" \| "put" \| "delete" ) ] string ]` |  | The units an attempt to the host spends of its budgets: so many before it starts; with plus, so many for each item of the answer when it is in; with or, the whole number the answer gives in place of the fixed cost, when it gives one. With for, only an attempt of the method (any without one) whose path matches; the query of a URL is never matched. The first line that matches, in the order written, gives the cost; an attempt no line matches costs 1. A login's answer is never read for its cost. |
| `left` | `budget`, the lines | `"left" "from" "header" string [ "item" string "key" string ]` | once | What the source says is left of the budget: a whole number in the header of an answer, or in the parameter of an item of a structured list (RFC 9651). The lower of dc's count and the source's holds until the budget renews; it never raises what dc may spend. |
| `renews` | `budget`, the lines | `"renews" "from" "header" string [ "item" string "key" string ] "as" ( "seconds" \| "epoch" "seconds" \| "date" )` | once | When the source says the budget renews: in so many seconds from the answer, at so many seconds since the epoch, or at a date (ISO 8601 or an HTTP date). Once it has come, every unit spent before it is free. |
| `header` | `request`, the request lines | `"header" data-name "=" value` |  | A header of the request. |
| `signed` | `request`, the request lines | `"signed" "by" name "." signer "(" [ signer-argument { "," signer-argument } ] ")"` | once | The signer of the request, in place of the source's; the request goes to the origin of the source's URL. Called before each attempt, it adds the headers that sign the request, after every other header. |
| `fetch` | `request`, the request lines | `"fetch" "with" name "(" [ fetch-option { "," fetch-option } ] ")"` | once | The fetcher the request fetches through, with its options, in place of http, dc's own; without the line a request fetches through http. A request through another fetcher has no login, no signer and no secret header, the source's signer does not sign it, and only its own headers go to the fetcher, never the source's. |
| `body` | `request`, the request lines | `"body" ( "form" \| "text" ) value` | once; not with `part` | The body of a post or a put: a form or a text, filled in once. |
| `part` | `request`, the request lines | `"part" data-name [ "file" value ] "=" value [ "charset" string ]` | not with `body` | A part of a multipart body; the parts of a request make one body. |
| `retry` | `request`, the request lines | `"retry" "while" number "every" duration` | once | Sends a get again after the wait while its answer has the status, with no limit; a fetch without a status is not sent again by it. |
| `accept` | `request`, the request lines | `"accept" code { "," code } [ "when" query "is" string { "," string } ]` | without it: `200` | The answers that pass: the status codes, whatever the body, or, with when, those whose body gives one of the values; a fetch without a status passes. |
| `call` | `request`, the steps | `"call" name "(" [ argument { "," argument } ] ")"` |  | Runs another function, which gives back nothing; each of its parameters is given, read from the document of the step. |
| `items` | `request`, the steps | `"items" query "key" query "{" items-block "}"` |  | Splits the response into items, each with its key, and runs the block's steps for each item; the items are published in the order of the source. |
| `each` | `request`, the steps | `"each" query "{" each-block "}"` |  | Runs the block's steps for each element of the document, one after the other. |
| `store` | `request`, the steps | `"store" ( name \| value ) [ "with" "{" with-block "}" ]` |  | Buffers content under the position of the item it is in: the item itself directly in items, else the response of its function. |
| `process` | `request`, the steps | `"process" string [ "yields" name { "," name } ]` |  | Runs a processor of the deployment on the response; the names it yields are seen by the later steps. |
| `header` | `feed`, the request lines | `"header" data-name "=" value` |  | A header of the request. |
| `signed` | `feed`, the request lines | `"signed" "by" name "." signer "(" [ signer-argument { "," signer-argument } ] ")"` | once | The signer of the request, in place of the source's; the request goes to the origin of the source's URL. Called before each attempt, it adds the headers that sign the request, after every other header. |
| `fetch` | `feed`, the request lines | `"fetch" "with" name "(" [ fetch-option { "," fetch-option } ] ")"` | once | The fetcher the request fetches through, with its options, in place of http, dc's own; without the line a request fetches through http. A request through another fetcher has no login, no signer and no secret header, the source's signer does not sign it, and only its own headers go to the fetcher, never the source's. |
| `retry` | `feed`, the request lines | `"retry" "while" number "every" duration` | once | Sends a get again after the wait while its answer has the status, with no limit; a fetch without a status is not sent again by it. |
| `accept` | `feed`, the request lines | `"accept" code { "," code } [ "when" query "is" string { "," string } ]` | without it: `200` | The answers that pass: the status codes, whatever the body, or, with when, those whose body gives one of the values; a fetch without a status passes. |
| `start` | `feed`, the start | `"start" name "=" ( value \| "get" value query )` | required; once | The paging value of the first page, or a request that finds it; a feed that resumes starts where it stopped instead. |
| `call` | `feed`, the steps | `"call" name "(" [ argument { "," argument } ] ")"` |  | Runs another function, which gives back nothing; each of its parameters is given, read from the document of the step. |
| `items` | `feed`, the steps | `"items" query "key" query "{" items-block "}"` |  | Splits the response into items, each with its key, and runs the block's steps for each item; the items are published in the order of the source. |
| `each` | `feed`, the steps | `"each" query "{" each-block "}"` |  | Runs the block's steps for each element of the document, one after the other. |
| `store` | `feed`, the steps | `"store" ( name \| value ) [ "with" "{" with-block "}" ]` |  | Buffers content under the position of the item it is in: the item itself directly in items, else the response of its function. |
| `process` | `feed`, the steps | `"process" string [ "yields" name { "," name } ]` |  | Runs a processor of the deployment on the response; the names it yields are seen by the later steps. |
| `next` | `feed`, the next line | `"next" name "=" query [ ( "+" \| "-" ) number ]` | required; once | The paging value of the next page; when it gives nothing the feed ends. |
| `stop` | `feed`, the stop line | `"stop" "when" query comparison query` | once | Ends the feed at a page when the comparison of two of its values holds. |
| `carry` | `feed`, the carry lines | `"carry" name "=" ( query \| "started" [ "minus" duration ] [ "as" string ] [ "in" string ] )` |  | A value a pass ends with, read on the page where it ends (its next gives nothing, its stop holds, or it has no items), or the time the pass started (from the worker's clock, kept across the runs of the pass) less an overlap, as text in a pattern of one width and a zone; kept when every entry of the pass is written. The next pass of the same values starts from it: at the paging value it names, its start not asked, or with the parameter it names in the parameter's place, also one the feed does not read. A value a task gives the parameter wins for that run. A pass from a time with an overlap skips the positions the pass before it listed. |
| `restart` | `feed`, the restart line | `"restart" "when" "status" number "," number { "," "," number }` |  | The statuses with which the source refuses where a pass starts from what an earlier pass left (a carried delta that expired). Such an answer to the first request of the pass starts a new pass, which replaces it and skips what it wrote: from the start of the pass, or from the start of the feed without carried values when the refused request was the pass's first. A second refusal in a run fails it. |
| `var` | `items`, the variables | `"var" name "=" query` |  | A value of the item, which its steps see. |
| `call` | `items`, the steps | `"call" name "(" [ argument { "," argument } ] ")"` |  | Runs another function, which gives back nothing; each of its parameters is given, read from the document of the step. |
| `items` | `items`, the steps | `"items" query "key" query "{" items-block "}"` |  | Splits the response into items, each with its key, and runs the block's steps for each item; the items are published in the order of the source. |
| `each` | `items`, the steps | `"each" query "{" each-block "}"` |  | Runs the block's steps for each element of the document, one after the other. |
| `store` | `items`, the steps | `"store" ( name \| value ) [ "with" "{" with-block "}" ]` |  | Buffers content under the position of the item it is in: the item itself directly in items, else the response of its function. |
| `process` | `items`, the steps | `"process" string [ "yields" name { "," name } ]` |  | Runs a processor of the deployment on the response; the names it yields are seen by the later steps. |
| `call` | `each`, the steps | `"call" name "(" [ argument { "," argument } ] ")"` |  | Runs another function, which gives back nothing; each of its parameters is given, read from the document of the step. |
| `items` | `each`, the steps | `"items" query "key" query "{" items-block "}"` |  | Splits the response into items, each with its key, and runs the block's steps for each item; the items are published in the order of the source. |
| `each` | `each`, the steps | `"each" query "{" each-block "}"` |  | Runs the block's steps for each element of the document, one after the other. |
| `store` | `each`, the steps | `"store" ( name \| value ) [ "with" "{" with-block "}" ]` |  | Buffers content under the position of the item it is in: the item itself directly in items, else the response of its function. |
| `process` | `each`, the steps | `"process" string [ "yields" name { "," name } ]` |  | Runs a processor of the deployment on the response; the names it yields are seen by the later steps. |
| `body` | a query | `"body"` |  | The body of the function's response, as text. |
| `json-items` | a query | `"json-items"` |  | Each object of a JSON array at the top of a large body, read without holding the body in memory; only as the split of items directly in a request. |
| `xml-items` | a query | `"xml-items"` |  | Each child element of the root of a large XML body, read without holding the body in memory; only as the split of items directly in a request. |
<!-- end generated words -->

## Codes

The codes of the diagnostics that `api` gives: what its model cannot hold (`model.*`), whether the parts of a
specification fit together (`check.*`), whether the limits of the source fit together (`limits.*`), what is wrong with
a fetcher (`fetch.*`), what dc cannot run (`lower.*`), and whether a feed's URL reads its paging value
(`variable.paging-unread`). A query language gives the codes of its queries (`query.*`), and the core gives the rest.

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `syntax.too-deep` | Items and each blocks nested in one another deeper than 64. |
| `model.duplicate-function` | Two functions with the same id. |
| `model.duplicate-argument` | Two arguments of a call or of a signer, or two options of a fetcher, with the same name. |
| `model.duplicate-state` | Two entries of the with block of a store with the same name. |
| `model.duplicate-item-variable` | Two var lines of an items block with the same name. |
| `model.out-of-range` | A status code that is not from 100 to 599, a duration of zero, below zero or too long, or a number of a block of limits below 1 or too large. |
| `model.reversed-range` | A range of status codes whose first is above its last. |
| `model.misplaced-term` | A term that takes no input after a \|. |
| `model.duplicate-limit` | Two lines of one block of limits that say the same: two at most at once, two at most in a time, one status twice in busy when or in blocked when, or two blocked when body under. |
| `model.duplicate-limits` | Two limits blocks of the source without for. |
| `check.no-start-function` | The start of the specification is not one of its functions. |
| `check.unknown-function` | A call names a function the specification does not have. |
| `check.cycle` | Functions the start function reaches call each other in a cycle. |
| `check.more-than-one-items` | A request has more than one items step directly in it. |
| `check.nested-items` | An items step inside another items or an each, in its function or through calls. |
| `check.next-name` | The next of a feed names another value than its start. |
| `check.carry-name` | A carry of a feed that names neither its paging value nor a parameter of the specification, or one name carried twice. |
| `check.carry-secret` | A carry of a parameter whose name is secret, or whose default reads a secret, a setting or a call: a carried value is stored. |
| `check.carry-pattern` | A carried time whose pattern Java cannot read, or whose text varies in width, so its values would not compare as text. |
| `check.carry-zone` | A carried time whose zone Java does not know. |
| `check.restart-status` | A restart of a feed on no status, on a status twice, on 401, 429 or 503, which dc answers itself, or on a status that is not a 4xx or a 5xx. |
| `check.store-outside-items` | A store that a call path reaches outside any items. |
| `check.misplaced-stream-items` | json-items or xml-items anywhere but as the split of items directly in a request or a feed. |
| `check.header-name` | A header whose name is not a token of HTTP. |
| `check.missing-argument` | A call does not give a parameter of the function it calls. |
| `check.unknown-argument` | A call gives an argument the function does not take. |
| `check.start-parameters` | The start function takes parameters. |
| `check.reserved-name` | key as a name of a value, or limit, read-ahead, debug or previous, the settings of a task, as a parameter of the specification. |
| `check.name-taken` | A name of a value that the function already sees. |
| `check.no-source` | A URL written with / first, or a request signed by a signer of its own, in a specification without a source. |
| `check.not-for-host` | A request whose URL, as its text says, goes to an origin its own signer is not for. |
| `check.unreachable-function` | A function no call path from the start function reaches; a warning. |
| `check.header-case` | Two headers whose names differ only in case; a warning. |
| `check.too-large` | A model larger than the checks follow. |
| `limits.start-above-cap` | A start with above the at most at once of its block. |
| `limits.not-an-origin` | A limits for, written in full, that is not for an origin. |
| `limits.own-host` | A limits for the host of the source's URL, whose limits are the source's own block. |
| `limits.duplicate-host` | Two limits for blocks for one host. |
| `limits.busy-and-blocked` | One status in both busy when and blocked when of a block. |
| `limits.success-status` | A status 2xx or 3xx in busy when or blocked when. |
| `limits.built-in-busy` | 429 or 503 in busy when: dc reads both as busy already. |
| `limits.reserved-status` | 401, 404 or 410 in busy when or blocked when: dc reads them itself, a 401 by the login it renews, a 404 or 410 as an answer. |
| `limits.budget-window` | The window of a budget under 1m, over 24h or not whole minutes, or fixed with a length that does not divide a day. |
| `limits.duplicate-budget` | Two budgets of one window in one block of limits. |
| `limits.cost-without-budget` | A cost line in a block of limits without a budget: it would do nothing. |
| `limits.cost-above-budget` | A cost above the smallest budget of its block: the request could never start. |
| `limits.cost-path` | The path of a cost line that is not a path: not led by /, with a ? or a #, or a \*\* not at its end. |
| `limits.secret-header` | A cost or a budget that reads a header that carries credentials: Authorization, Proxy-Authorization, Cookie, Set-Cookie, WWW-Authenticate or Proxy-Authenticate. |
| `fetch.unknown` | A fetch with that names http, which is never named, or a name that is not a fetcher dc has. |
| `fetch.credentials` | A request through another fetcher than http that names a login or a signer, that the source's signer would sign, or that has a secret header of its own. |
| `lower.body-not-sent` | A get or a delete with a body. |
| `lower.retry-not-taken` | A retry on a request that is not a get. |
| `lower.unknown-charset` | A part that names a charset the JDK does not have. |
| `lower.out-of-range` | A wait of a retry that does not fit a whole number of one unit. |
| `variable.paging-unread` | The URL of a feed does not read its paging value. |
<!-- end generated codes -->
