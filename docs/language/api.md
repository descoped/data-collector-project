# api 1: collecting from an API

<!-- generated about -->
| | |
|---|---|
| Feature | `api` |
| Version | 1 |
| Kind | domain |
| Uses line | `uses api 1` |
| JSON document | [`api-1.json`](api-1.json) |
<!-- end generated about -->

`api` is the feature of collecting from an API: the source and how to reach it, the
requests and feeds, the steps that split a response into items and store them, and the queries that read a response.
It stands on [the core](core.md), whose words, values and rules it uses; a query is written in a query language, each
a feature of its own ([`jq`](jq.md), [`xpath`](xpath.md), [`regex`](regex.md), [`css`](css.md)), and a login is
[`auth`](auth.md)'s, which adds the line `auth name` to a request and a feed. A crawl of a web site is a function of
[`crawl`](crawl.md), which builds on `api`: its source, the source's headers and limits are `api`'s. Every text names
it: `uses api 1, ...`.

- [An example](#an-example)
- [Grammar](#grammar)
- [The rules of a text](#the-rules-of-a-text)
- [How a specification runs](#how-a-specification-runs): [the source](#the-source), [requests](#requests),
  [feeds](#feeds), [steps](#steps), [task settings](#task-settings), [queries](#queries)
- [Values of a run](#values-of-a-run)
- [Where credentials go](#where-credentials-go)
- [Signers](#signers)
- [Fetchers](#fetchers)
- [A variable that is not set](#a-variable-that-is-not-set)
- [A wrong query](#a-wrong-query)
- [Checks on the model](#checks-on-the-model)
- [A dry run of one page](#a-dry-run-of-one-page)
- [Positions and the content stream](#positions-and-the-content-stream)
- [Configuration keys that affect a specification](#configuration-keys-that-affect-a-specification)
- [Further examples](#further-examples)
- [Blocks, slots and words](#blocks-slots-and-words)
- [Codes](#codes)

## An example

Brreg's updates: a feed whose start is a request, a call for each item, and a request that accepts a 410.

```
specification ENHETSREGISTERET-UPDATE "Collect Enhetsregisteret updates" {
  uses api 1, jq 1
  topic "enhetsregister-update"
  parameter since = "2021-03-11T00:00:00.000Z"

  source "https://data.brreg.no/enhetsregisteret/api" {
    header Accept = "application/json"
  }

  feed updates "/oppdateringer/enheter?oppdateringsid=${id}&page=0&size=20" {
    start id = get "/oppdateringer/enheter?dato=${since}&page=0&size=1" jq '._embedded.oppdaterteEnheter[0]?.oppdateringsid'
    items jq '._embedded.oppdaterteEnheter[]?' key jq '.oppdateringsid' {
      store entry
      call event(url = jq '._links.enhet.href')
    }
    next id = jq '._embedded.oppdaterteEnheter[-1]?.oppdateringsid' + 1
  }

  get event(url) "${url}" {
    accept 200, 410
    store event
  }
}
```

## Grammar

In the notation of [the core's grammar](core.md#grammar), whose `header` `api` adds to and whose `function` it
defines:

```
header     = source ;
source     = "source" value [ "{" { source-line } "}" ] ;
source-line
           = "header" data-name "=" value | signed | "certificate" string
           | "limits" [ "for" value ] "{" { limit-line } "}" ;
limit-line = "at" "most" integer ( "at" "once" | "per" ( "second" | "minute" ) )
           | "start" "with" integer "at" "once"
           | "busy" "when" "status" integer
           | "blocked" "when" ( "status" integer | "body" "under" integer "KB" ) ;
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

feed       = "feed" name [ parameters ] value "{" { request-line } start { step } next [ stop ] "}" ;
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

A query language adds its own `term`: its name and a raw literal, and, when it takes them, its bindings
(`jq '.id' with { name }`). `body`, `json-items` and `xml-items` as a term are always those terms, never the name of a
query language. A provider of signers adds the names after `signed by`: its name and the names of its signers
([Signers](#signers)); a fetcher adds the name after `fetch with` ([Fetchers](#fetchers)); `call-argument` is the
core's. [`auth`](auth.md#grammar) adds a login to `header` and the line `auth name` to `request-line`, and
[`crawl`](crawl.md#grammar) adds `crawl` to `function`.

## The rules of a text

The order of the grammar is a rule: headers before functions, a source's `header` lines before its `signed by`, that
before its `certificate` and its `certificate` before its `limits` blocks, a
request's lines before its steps, the `var` lines of an items block before its steps, in a feed its request lines,
then `start`, its steps, `next` and last `stop` (`syntax.out-of-order`, read all the same). A login takes `api`'s
request words in its own blocks ([`auth`](auth.md#the-rules-of-a-text)).

**What a block must have, and what stands once.** A feed has its `start` and its `next`, and at most one
`stop`. A source has at most one `certificate`, at most one `signed by`, and at most one `limits` block without `for`
(`model.duplicate-limits`); a block of limits at most one line of each kind: one `at most n at once`, one
`at most n per second` or `per minute`, one `start with` (`syntax.repeated`), one `blocked when body under`, and each
status once in its `busy when` lines and once in its `blocked when` lines (`model.duplicate-limit`); a request at most one
`signed by`, `fetch with`, `body` and `retry`, and a `body` or
`part` lines, never both. Steps may repeat: two `items` in one request
parse. The [table of words](#words) says it for each word.

**Values and names in a statement.** In a `store`, `true` and `false` are values, not names: `store true` has the
boolean `true` as its key, which is the key `true`. A name and a `.` start a call wherever a value is expected, so
`sign.hmac(x)` after `body text` and `get.first()` after `start name =` are calls, not a request.
The `+ n` or `- n` of a `next` is a sign, a space and a whole number of 0 or more: `- 1`, never `-1`, which is a number
that would stand where the sign is expected.

**The function words in a `with` block.** An entry of a `with` block starts its line with its name, and
that name can be `get`, `post`, `put`, `delete` or `feed`. A function word first on its line starts a function,
and closes the blocks before it that miss their `}`, only when `=` does not follow it: `get = "1"` in a `with` block is
an entry. In a feed, a `next`
or a `stop` first on its line closes the items or each block before it that misses its `}`. No other block has a line
that starts with a name.

**Nesting.** Items and each blocks nest in one another at most 64 deep (`syntax.too-deep`).

## How a specification runs

A `Worker` (data-collector-core) runs the model of a specification: it reads the specification's parameters and
fills in its topic ([the core](core.md#parameters-and-the-topic)), then runs the start function, the first function
of the text. How the engine is built is in [Architecture](../architecture.md#execution-model); this section says what
each part of a specification does.

### The source

**`source "url" { ... }`** is where the functions' requests go. A request's URL that starts with `/`, once filled
in, is the source's URL followed by it; any other URL is used as it is. So `"${url}"` is relative or absolute as
its value is: a next link a source gives whole goes where it says, and a path goes to the source. A URL that is
written with `/` first in a specification without a source is refused (`check.no-source`); one that only its value
makes relative fails its request. The source's URL is a template the parameters fill in once.

- Its **`header`** lines are sent with every request of a function to the origin of the source's URL
  ([Where credentials go](#where-credentials-go)), each value a template that the parameters fill in, before the
  headers of the request's login and the request's own; a header that both have is sent with both values, the
  source's first. When the source has no header, the headers given to the worker (`WorkerBuilder.header`) are sent
  instead, as written, to the same origin; a specification without a source sends them with every request.
- Its **`signed by`** names the signer of every request of a function to the origin of the source's URL
  ([Signers](#signers)).
- Its **`certificate`** names the certificate bundle the HTTP client uses for TLS; see
  [Client certificates](../developer-guide.md#client-certificates). The client offers the bundle's certificate to any
  server that asks for one during the TLS handshake, the source's or another's: a certificate is not a secret (its
  private key never leaves dc), and [Where credentials go](#where-credentials-go) says why it is not bound to an
  origin.
- Its **`limits`** block says what the host of its URL allows and how it speaks, and each **`limits for "origin"`**
  block says it of another host the run reaches ([Limits](#limits)).

### Limits

dc's **host limiter** decides when each attempt of each request is sent: every attempt to a host, from any function,
page, item, login, a feed's `start` and every retry, takes its place at the limiter of that host first. It needs no
word to work: it is on for every source, learns how much a host takes, grows while the host is stable and backs off
before a block. A text says only what is true of a source: what its owner allows, and how it says "slow down" or
"blocked". How the limiter learns (its factors, windows and cool-downs) is dc's, set by the operator if at all
([configuration](#configuration-keys-that-affect-a-specification)), never by a text.

```
source "https://www.example.no" {
  header accept = "text/html"

  limits {
    at most 2 at once
    at most 1 per second
    start with 1 at once
    busy when status 420
    blocked when status 451
    blocked when body under 2 KB
  }

  limits for "https://files.example.no" {
    at most 1 at once
  }
}
```

- **`limits { ... }`** holds for the host of the source's URL; **`limits for "origin" { ... }`** for the host of the
  origin, `http://` or `https://`, a host and an optional port, which the parameters fill in: another host the run
  reaches, a host of files, a CDN, the token endpoint of a login. The limiter is per host: the host name alone, its
  scheme and port do not make another host. A source has one `limits` block and one `limits for` block for each other
  host. A `limits for` gives no credentials anywhere ([Where credentials go](#where-credentials-go) is as it was), and
  it limits a host only when the run sends to it.
- **`at most n at once`** is the most requests to the host in flight at one time: from when a request is sent until
  its answer is in, or it is given up. **`at most n per second`** (or **`per minute`**) is the most started in that
  time, spaced evenly: one each second divided by `n`. Both are caps the limiter never passes, whatever it learns;
  each attempt of a request counts as a request. `n` is a whole number from 1 (`model.out-of-range`).
- **`start with n at once`** is where the limiter starts the host when it knows nothing of it yet, and learns up from
  there, in slow start: the limit doubles after each window of clean answers, up to the caps. It is at most the cap at
  once (`limits.start-above-cap`). Without it, a host whose block has `at most n at once` starts at `n`, cuts when the
  host is busy or slow, and recovers to `n`; a host without starts at the run's `data.collector.worker.threads`, and
  never has more in flight than the runs on it have threads together.
- **`busy when status n`** names a status the source answers to say "slow down", besides `429` and `503`, which dc
  reads as busy already (`limits.built-in-busy`): such an answer is a busy source, as below. A line for each status.
- **`blocked when status n`** names a status that means the source has blocked dc, and **`blocked when body under n
  KB`** says that a `2xx` answer whose body, [decoded](#the-body-of-an-answer), is smaller than `n` kilobytes (of 1024
  bytes) is a block page, not content: either is a
  block, as below. A line for each status; the size once. The statuses hold for every request of the run to the host,
  a login's too. The size holds for every other request of the run to the host, never for a login's, which carries
  its own lines alone (its answer, a token, is short content), and never for a `204` or a `205`, which have no body.
- **What a text cannot claim.** One status is never both busy and blocked (`limits.busy-and-blocked`). Some statuses
  dc reads itself, and a text names them in neither line: a `2xx` or `3xx`, which is content or a redirect
  (`limits.success-status`); a `401`, which renews the request's login and is a refusal after the renewal, a `404` and
  a `410`, which are answers: what is asked for is not there (`limits.reserved-status`); and, in `busy when`, `429`
  and `503`, which are busy already (`limits.built-in-busy`).
- **Many tasks on one host.** The limiter of a host is shared by every run that reaches it in a server, and each
  text speaks for its own requests. The caps combine to the strictest: the host's limit is under the lowest
  `at most n at once` and the slowest `per second` of every running task that names the host, and a task that ends
  takes its caps with it, never binding a later task. `start with` counts only when the limiter has no state for the
  host. The signals are per request: a text's `busy when` and `blocked when` decide how its own answers are read,
  while what they cause (a cut, a pause, a block) is for the host, so every task on it slows or stops together.
- Requests are spaced evenly, never sent in a burst. A request waits for its turn, in the order the requests come,
  and the wait ends at once when the run is stopped. A dry run sends nothing, and waits for no limit; it shows the
  limits that would hold for its request's host ([A dry run of one page](#a-dry-run-of-one-page)).

**A busy source.** An answer `429`, `503` or one of the text's `busy when` statuses that neither `accept` nor
`retry while` takes says the source is busy, and dc waits before the next attempt, in place of the nap. With a
`Retry-After` header, whole seconds or an HTTP date, the host is paused until then: no request of any run starts to
it before that time, and the next attempt waits for it; a wait longer than `data.collector.http.retry-after.max`
(5 minutes) fails the request at once, with a message that names that key, and still pauses the host for that
maximum, since the host asked for a wait. Without one, the request backs off: the wait after the first attempt is at
most `data.collector.http.backoff.first` (1 second), doubled after each attempt after it, at most
`data.collector.http.backoff.max` (1 minute), and each wait is between none and all of that, at random (full
jitter), so requests that were refused together do not come back together. Either wait counts against the request's
attempts: a source that is still busy at the last attempt fails the request as any refused answer does. A busy status
the text names itself, in `accept` (with or without `when`) or in `retry while`, is not a busy source for the
request: the text's rule decides whether it is sent again. The host limiter reads every answer all the same, so its
`Retry-After` still pauses the host, and a busy answer still lowers how many requests go to the host at once.

**Retries and blocks.** A failed attempt is tried again only while the host's retry budget allows: at most a tenth of
its answers of the last 2 minutes, plus 3 or the threads of the runs on the host together
(`data.collector.worker.threads` of each) when they are more, are retries. A retry the budget refuses fails the
request at once, with `No response received` and a message that says so. An answer that is not the source's content
but a block page (a `cf-mitigated` header; an HTML page, by its `Content-Type` or its first bytes, to a request whose
`Accept`, as the text writes it, takes only JSON or XML (an `Accept` [dc adds](#the-headers-dc-adds) never counts); a
`blocked when` status; a `2xx` answer under the `blocked when body under` size), or
the third `401` or `403` in a short while from a host that answered before, is a block: the request fails, and every
request to that host fails at once until the block's cool-down ends (`data.collector.limits.block-cool-down`,
15 minutes), with a `HostBlockedException` that names the host and why; the run ends `FAILED`. Requests to other hosts
are not held. A block holds for every run on the host, and lifts after its cool-down, or when an operator clears it
([`DELETE /limits/<host>`](../rest-api.md#delete-limitshost)); a run that met two blocks of a host
(`data.collector.limits.blocks-per-run`) has ended its work there, and each of its later requests to it fails at
once, while other runs probe the host again. A block, and what the limiter learned of a host, outlive a restart of the
server ([the store of host state](../administration.md#the-store-of-host-state)): a run that reaches a host whose block
still holds fails at once, saying when the block ends, and a host starts where the limiter left it (its `start with`
counts only for a host the limiter knows nothing of). The ceiling a block left rises again a week after the last
block (`data.collector.limits.forget`). A `401` that renews the request's login is the login's expiry, no
refusal; a `401` after the login was renewed is one.

### Requests

A `get`, `post`, `put` or `delete` function sends one request, then runs its steps in order on the response. A step
that fails ends the function there, and the steps after it do not run.

- The URL and each header value are templates, filled once before the first attempt. A URL that is not a URI fails
  at once, without an attempt.
- **`body text`** and **`body form`** are a template filled once, sent in the platform's charset; a form has the
  `Content-Type` `application/x-www-form-urlencoded`, and its filled values are not URL-encoded. **`part`** lines make one multipart body (`multipart/form-data`, a random boundary): a value
  and a file name are filled in as every value is, a text part is sent in UTF-8 whatever charset it names, and a file
  part has no `Content-Type` of its own. A `put` sends its body as a `post` does; a `get` and a `delete` send none.
- **`accept`** says which answers pass: without it a 200 only; with it, each status code of its ranges, any whole
  number from 100 to 599 (`accept 200, 429`, `accept 200..299`), either whatever the body, or, with
  `when query is "a", "b"`, when the query of the body gives one of the values. A code that one `accept` takes without a `when` is accepted
  whatever another says. Any other answer fails the attempt with an `HttpErrorException`, whose message masks the
  URL's query and the secret headers and gives the body by its size and type only. `accept` acts only on an answer
  with a status: a fetch without one, which a fetcher of a provider may give ([Fetchers](#fetchers)), passes.
- **Attempts.** An attempt that fails (no answer within `data.collector.http.request.timeout.seconds`, a refused
  connection, an answer `accept` does not take) is tried again after `data.collector.http.request.napOnRetryInMillis`,
  up to `data.collector.http.request.retryCount` attempts; then the request fails with `No response received` and the
  last failure as its cause. An attempt that is not waited for any more (a timeout, a stop, a failure of the run) is
  aborted: its connection is closed.
- **A busy source, retries and blocks.** Every attempt passes the limiter of its host; a busy answer waits before the
  next attempt, a retry needs the host's retry budget, and a block page fails the request and stops the host
  ([Limits](#limits)).
- **Headers.** A request sends the headers the text gives it, and those [dc adds](#the-headers-dc-adds) where the
  text gives none.
- **`signed by`** gives the request a signer of its own in place of the source's ([Signers](#signers)); such a request
  goes to the origin of the source's URL.
- **`fetch with`** names the fetcher the request fetches through, with its options, in place of `http`, dc's own
  ([Fetchers](#fetchers)). Without the line a request fetches through `http`.
- **`retry while status every duration`** (a `get` only) sends the request again after the wait while its answer has
  that status, any from 100 to 599, with no limit; a `retry while 429` or `503` takes that status from the rules of a
  busy source, and each time it is sent again it waits for a pause of the host too. Every request under a `get` with `retry while`, to any depth, follows the rule too,
  whatever its method. Like `accept`, it acts only on an answer with a status: a fetch without one is never sent again
  by it, nor is it a busy source.
- Every answer's body is decoded, held to a most and given a kind ([The body of an answer](#the-body-of-an-answer)).
- When a `get` splits its items with `json-items` or `xml-items`, its body goes to a temporary file, which the items
  are read from. The file is deleted when the steps of its function have ended, however they end, and when the
  request fails.

### The headers dc adds

dc names itself honestly and sends the headers a well-behaved client sends; it never poses as a browser. It adds a
header only when no `header` line of the source (or of the worker, where the worker's headers go), of the request's
login or of the request's own names it, whatever the case of the name, and no signer gives it. So one line of the text
sets any of them for one site.

| Header | What dc sends |
|---|---|
| `User-Agent` | `data-collector/<version>`; `data-collector/<version> (+<contact>)` when `data.collector.http.contact` is set; `data.collector.http.user-agent` in place of the whole value when that is set |
| `Accept` | from what reads the answer (below) |
| `Accept-Encoding` | `gzip, deflate`, which dc [decodes](#the-body-of-an-answer); only to `http`, not to a fetcher of a provider |
| `Accept-Language` | `data.collector.http.accept-language`; none when it is not set |

dc sends neither `Cache-Control` nor `Pragma`.

**`Accept`** is decided from the function's text, before anything is sent, by what reads the response: the splits of
`items` and `each`, the arguments of a `call` outside them, `next`, `stop when`, the `start` of a feed (for the request
that finds it), `accept ... when`, and a login request's `next` and `expires`. A query that reads an item or an element
reads no answer, but `body` reads the answer wherever it stands, and `regex` reads what the query before it reads.

| What reads the answer | `Accept` |
|---|---|
| `jq` | `application/json` |
| `xpath` | `application/xml, text/xml;q=0.9` |
| `css` | `text/html, application/xhtml+xml;q=0.9` |
| a query language of a provider | what the language says, its content type unless it says more ([the plug-in API](../sdk.md#the-media-type-of-a-query-language)) |
| nothing (the answer is only stored), more than one of the above, `body`, a `process` step, or `json-items` or `xml-items` | `*/*` |

A source that answers `406` to the value dc chose, such as one that gives its JSON only under a media type of its own,
is given that type with a `header Accept = "..."` line. An item stream reads a file, which a source often serves under
a type of its own (`application/gzip` for a compressed download), so dc asks for no type there. The host limiter takes
an HTML page for a block by an `Accept` the text writes ([Limits](#limits)), never by one dc added: write the line to
have such a page counted as a block.

Every attempt and every hop of a redirect sends them. A hop that leaves out the source's headers or the login's gets
dc's value in place of a header those set. A signer reads them with the other headers. A request through a fetcher of a
provider is given them too, except `Accept-Encoding`: a fetcher negotiates and decodes its own coding. A dry run shows the headers the text gives, and beside them (`defaultHeaders`) those a run
would add.

### The body of an answer

**Content coding.** dc decodes an answer's `Content-Encoding`, `gzip` (or `x-gzip`) or `deflate`, as it reads the
body, so queries, `store`, the manifest's size and `blocked when body under` all see the decoded body. An answer with
another coding, or with more than one, fails the request at once (`response.coding`); a `header Accept-Encoding` line
that asks for another does not make dc decode it. A file that is itself compressed (`Content-Type: application/gzip`
and no `Content-Encoding`) is content: `store` keeps it as it is, and only `json-items` and `xml-items` unzip it to
read it.

**The most of a body.** dc counts the decoded bytes as they arrive, and a body over the most fails the request at
once (`response.too-large`), is not tried again, and stores nothing:

| Answer | Most |
|---|---|
| a body dc holds or stores whole | `data.collector.http.max-body-bytes`, 256 MiB |
| the file `json-items` or `xml-items` reads, a gzip file unzipped | `data.collector.http.max-stream-bytes`, 8 GiB |
| the answer to a request of a login, an `oauth` login's too | 1 MiB |

Each hop of a redirect is held to the same most, and so is what a fetcher of a provider gives.

**The kind of a document** is decided from the answer's `Content-Type`. Only when it has none, or
`application/octet-stream` (or `binary/octet-stream`), dc reads the first bytes: PDF, PNG, JPEG, GIF, WebP, gzip, ZIP
(a Word, Excel or PowerPoint document told apart by its entries), then HTML, XML (`<?xml`), JSON (`{` or `[`), any
other text, or else unknown binary. The URL never decides.

| Kind | Which |
|---|---|
| `html`, `xml`, `json`, `text` | HTML and XHTML; XML and `+xml`; JSON, `+json` and lines of JSON; any other `text/*` |
| `other` | any other media type, which a query reads as it is |
| `pdf`, `docx`, `xlsx`, `pptx`, `png`, `jpeg`, `gif`, `webp`, `gzip`, `zip` | those formats, binary |
| `binary` | other images, audio, video, fonts, the older Office and OpenDocument formats, and unknown binary content: binary |

**A query does not read a binary document**: a split, a value, `body`, `accept ... when`, `json-items` and
`xml-items` of one fail before they run (`query.binary-document`), with a message that names the kind and never the
content. `store` keeps it as it is. The manifest of a stored response document (not of an item, which is written anew)
has its `kind`, `size` and `sha-256`, and the answer's `Last-Modified`, `ETag` and `Content-Encoding` when it gave
them. The stored content is always decoded: `Content-Encoding` says how the answer travelled, so never decode it again.

### Feeds

A `feed` asks for a source page by page: one request for each page, its steps on each page's response, and the paging
value, which its URL reads, moved on from page to page. A feed is a function, and is called as any function is.

```
feed enheter "/enheter/?page=${page}&size=${pageSize}" {
  start page = 0
  items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
    store enhet
  }
  next page = jq '.page.number' + 1
}
```

- **The request lines** (`auth`, `header`, `body` or `part`, `retry`, `accept`) are those of a request, and are sent
  with every page; a feed is a `get`. The URL must read the paging value: a URL that does not would ask for the same
  page again and again, and refuses the specification (`variable.paging-unread`).
- **`start name = value`** gives the paging value of the first page, with its type: `start page = 0` is the number 0.
  **`start name = get "url" query`** asks for it: the request is sent once, with the feed's request lines, and the
  query reads the first paging value from its answer (Enhetsregisteret's updates start at the first update of a page
  of one). A start reads the parameters, the specification's and the feed's, never its paging value. A start that gives
  `null` asks for no page: the feed has nothing to start from, and ends.
- **The steps** run on each page's response, as a request's steps do; a page sees the parameters and its paging
  value, under its name.
- **`next name = query`** reads the paging value of the next page from the page, with its type; with `+ n` or
  `- n` after the query, the query's whole number plus or minus `n` ([Values of a run](#values-of-a-run)). The name is
  the start's: a feed has one paging value, and a `next` of another name refuses the specification (`check.next-name`).
- **`stop when query op query`** compares two values of the page, `=`, `!=`, `<`, `<=`, `>` or `>=`, by one rule
  whatever query gave them; a whole number, `true` or `false` alone is a query that gives itself
  (`stop when jq '.last' = true`). A number is a number of any type (`2` equals `2.0`), and so is a text that reads as
  one: an optional minus, digits, and an optional decimal part after a point (`"10"`, `"-2.5"`), spaces around it left
  out. XPath, regex and CSS give text, and their `"10"` is the number 10, so `"10" >= "9"` holds and `"2" >= "10"`
  does not.
  - `<`, `<=`, `>` and `>=` compare numbers only. A value that is not a number (a text that does not read as one, a
    boolean, `null`, a list) fails the page, with a message that names the feed and the side, never the value.
  - `=` and `!=` compare two numbers as numbers (`"2"` equals `2`), and any other two values as they are: a text
    equals the same text, a boolean the same boolean, `null` only `null`.

  A name that the feed does not see refuses the specification (`variable.unset`).

**A feed ends** at the first of these, and only there:

1. a page's `next` gives `null` (also when the query finds nothing);
2. a page has no items: its `items` step finds none (a feed without an `items` step goes on until 1 or 3);
3. its `stop when` holds on a page.

The page that ends the feed is complete, and kept when it has items. `stop when` is asked after the page's steps; a
page without items ends the feed before it is asked.

**Pages complete in order.** The next page is asked for once the last page's steps are done and the feed does not
end at it. How far ahead the feed reads is the task's read-ahead ([Task settings](#task-settings)): with 0, the
default, the next page is asked for when the last one is complete; with `n`, while fewer than `n` positions are counted
and not yet published, over all pages so far.

**Every complete page is kept**: its response body is written to `<topic>-pages` (content key `page`) under its page
mark, from which a later run resumes ([Resuming](#resuming)). A page the entry limit cut is not kept.

**A feed gives nothing back** to its caller. Its parameters are given by the call of it: a call's arguments are read
from the caller's document once, and are the same on every page. A feed that is the start function takes no
parameter (`check.start-parameters`).

### Steps

- **`items split key query { ... }`** splits the response into items and gives each its key, read by `key` from the
  item, as the name `key`, and its own `var` lines, read from the item. The items are counted first, and
  then each item's steps run on a thread of its own, at most `data.collector.worker.threads` items at once; the items
  of a response split by a query are waited for after every `data.collector.parallel.queueBuffer.threshold` items
  when that is set, and those of `json-items` or `xml-items` after every thousand. A response without items ends the
  stream, and the function's later steps do not run. Once an item has failed, or the task's entry limit has ended the
  stream, no item starts any more and the rest of the response is not read.
- **`store key`** buffers content under the position of the item it is in, with the content key `key` (a template).
  Directly in `items` it stores the item itself, with the state of its `with` block (each value a template); in an
  `each`, or in a function called from the item, it stores the response of its function, without state. An item that
  stores nothing is no message and holds nothing back. A `store` must be inside `items` on every call path
  ([Checks on the model](#checks-on-the-model)).
- **`call function(name = query, ...)`** runs another function, which says what it takes:
  `get person(id) "/personer/${id}"`. A call gives each parameter of the function, and nothing else
  (`check.missing-argument`, `check.unknown-argument`). Each argument is read from the document of the step the call
  is in (its function's response, the item, or the element of an `each`), with the names the step sees; a name alone,
  `call person(id)`, passes the value of that name (`id = id`), and `id = key` the item's key. The called function
  sees its parameters, the specification's, its paging value when it is a feed, and what its login gives: nothing of
  its caller. It gives nothing back. A request function fetches its own response, and its steps
  read that response, so a call nested to any depth reads what its own function fetched, and a step after a call
  reads its own function's response.
- **`each split { ... }`** runs its steps for each element of the document of its step, one after the other, on the
  thread it is on. Its split, and a query under it, is evaluated without the step's names, so it takes no binding.
- **`process "name" yields names`** runs a processor (`io.descoped.dc.api.Processor`): a new one of the given name
  for each step, made by the worker from a `ProcessorProvider` of that name or a class registered with
  `WorkerBuilder.processor(Class)`; no class is loaded by a name from a specification. The processor is given the
  response of the step's function and the names the step sees (`Processor.Input`), and the names it gives back are
  seen by the later steps of the function, and by an argument of their calls. The step fails when a name it `yields`
  is not among them. A processor can give back any name, so the check reads nothing after a `process` step in its
  function as not set: such a read is neither refused nor warned about, and fails the run when the processor did not
  set it. A function the step's function calls sees only what the call gives it.

### Task settings

Four things are how a run goes, not what it collects, and are settings of the task, not lines of
the text: `PUT /tasks?limit=…&read-ahead=…&debug=…&previous=…` ([REST API](../rest-api.md#put-tasks)), or the worker's
builder (`stopAtNumberOfIterations`, `readAhead`, `debug`, `previous`). Every other query parameter of `PUT /tasks`
gives a value for a parameter of the specification; a specification cannot have a parameter named `limit`,
`read-ahead`, `debug` or `previous` (`check.reserved-name`), so a name is never both. What a task does not give of the
first three is the default of the configuration's `data.collector.task.limit`, `data.collector.task.read-ahead` and
`data.collector.task.debug` ([Administration](../administration.md#task-settings)).

- **`limit`** ends the stream early: the count adds one for each `items` step that runs and one for each item
  started, from -1, and an item is not started once the count has reached the limit; the stream ends there. So a
  limit of 26 on pages of 10 writes 24 entries. The page the limit cuts is not kept, so a later run writes the rest of
  it. Without a limit, the stream ends where the source does.
- **`read-ahead`** is how many positions a feed reads ahead of what is published ([Feeds](#feeds)); 0 by default.
- **`debug`** logs, at INFO, each response a run fetches: its status and URL (masked), the names the step sees
  (secret values masked) and the document.
- **`previous`** is a crawl's: the topic of an earlier crawl to compare with ([A recrawl](crawl.md#a-recrawl)).

### Queries

A query reads a value or a list of parts from a document. A pipeline `a | b` gives the result of `a` to `b`.

A query in a **query language** is the language's name and its text in a raw literal: `jq '.id'`. A query language is
a feature of its own, with a document of its own ([`jq`](jq.md), [`xpath`](xpath.md), [`regex`](regex.md),
[`css`](css.md)): the `uses` line names it with its version, `uses api 1, jq 1`, and a query of a language the line
does not name is refused at the query (`spec.not-in-uses`). The name is looked up among the query languages dc has
and among those a deployment adds ([developer guide](../developer-guide.md#adding-a-query-language)); a
specification never names a class. A name dc does not have refuses the specification at its `uses` line
(`spec.unknown-feature`), and a text the language does not read at the query (`query.syntax`). A language reads the
document at hand (the response, the item, or the element of an `each`), or, as `regex` does, the text of the query
before it in a pipeline. An item that one language split is read by another from the bytes the first wrote for it: an
item of `css` read by `jq` is its HTML parsed as JSON, and fails.

The terms of `api`:

- **A name** alone gives the value of that name, with its type (`id = key`), and **a whole number, `true` or
  `false`** alone gives itself. Neither takes an input, so neither stands after a `|`.
- **`body`** gives the body of the function's response as text, for example a token that a request of a login is
  answered with: `next altinnToken = body`.
- **`json-items`** and **`xml-items`** split a large body without holding it in memory, only as the split of `items`
  directly in a `get`. `json-items` gives each object of a JSON array at the top; query the items with jq.
  `xml-items` gives each child element of the root as a document of its own, read without namespaces as XPath reads
  a body, with the namespace declarations of the root: `<hendelser><hendelse>...</hendelse></hendelser>` gives each
  `hendelse`, queried as `/hendelse/sekvensnummer`.

**A value keeps its type.** Each query language says what it gives, with which type. A paging value, a call's
argument, an item's `var` line and a binding hold a value with its type. A number read as text (XPath, regex, CSS) is
compared as a number by `stop when` and added to by a `next`, both of which read a text that reads as a number as
one. An item's key, its position, is the text of its value, and so are the input of a regex and the value an
`accept ... when` compares. A value is written into a text as [the core](core.md#values) says.

A query's text is never a template: a `${` in the text of a query that reads the document refuses the specification
(`query.template`). A value of the run reaches a query of a language that takes bindings through a **binding**,
`with { name }` or `with { name = other }`, which the query reads as `$name`; a binding on a query of a language that
takes none refuses the specification (`lower.bindings-not-taken`). A binding of a name that the function does not see
refuses the specification (`variable.unset`); a query whose bound name the run has not set (after a `process` step)
fails the step with a message that names the binding and the name, never a value. In moveit's example the folder to
download from is a parameter of the specification, and the query that finds its id binds it:

```
call files(folderId = jq '.items[] | select(.path == $rootFolder) | .id' with { rootFolder })
```

## Values of a run

Besides [the values of the core](core.md#values), `api` takes these where its grammar says, and nothing else reckons
with a value:

- **A query**: the arguments of a call, the key and the `var` lines of an item, a feed's `next` and `stop when`, a
  login's `next` and `expires` ([`auth`](auth.md)), the `when` of an `accept`, and the split of `items` and `each` ([Queries](#queries)).
  A name alone is a query that gives the value of the name, and a whole number, `true` or `false` alone one that gives
  itself (`stop when jq '.count' = 0`).
- **A `next` adds a whole number.** `next name = query + n`, or `- n`, gives the query's whole number plus `n`
  (`next page = jq '.page.number' + 1`). A text that reads as a whole number counts as one, since XPath and regex
  give text; any other value fails the page, and so does a sum past what a `long` holds. A query that gives nothing
  gives nothing, which ends the feed. Anything else is reckoned in a query language: `jq '.page + 1'`.
- **Comparisons are in `stop when` only:** `=`, `!=`, `<`, `<=`, `>` and `>=` between two queries ([Feeds](#feeds)).

A request with a `null` in its URL, a header or its body is never sent, and a content key or a state value with a
`null` is never published: nothing is never written into a text.

**When a value is filled in.** The parameters' defaults, the topic and the source's URL once, when the worker is
built; the source's headers, a request's URL, headers and body (its `part` lines too), and the options of its fetcher, for each request, once before its attempts; the arguments
of a signer before each attempt;
the origins a login lists, and the lines of an `oauth` login, when a request first needs them; a feed's `start` when the feed starts from no
page mark; its `next` and `stop when` on each page; the key and the state of a `store` at each `store`.

**What a value sees.** The names of the step it is in: the parameters of the specification and of its function, a
feed's paging value, an item's `key` and `var` lines, and what a `process` step in its function set. A read of a name
that is not seen is refused before the run ([A variable that is not set](#a-variable-that-is-not-set)); after a
`process` step, a name that is not set fails the step with a message that names it, never a value.

**Secret values.** A setting is how a credential reaches a specification, and a function may make a signature or a
token, so what holds one is secret, whatever its name: a parameter whose default reads a setting, also as an argument
of a call, makes a call, or reads a secret name; a parameter of a function that a call gives a value reading a secret
name of the caller (a name, or a binding of a query), and a `var` of an item that reads one, in that function only,
also through calls in `items` and `each` and calls of feeds; and a header of the source, of a function or of a
login's request whose value reads a setting, makes a call or reads a secret name; the arguments of a signer and the
names they read, everywhere, and the headers a signer adds. A secret parameter of a feed does not count in its page
mark. Their values are masked wherever a run masks a secret
([Masking](../administration.md#secrets-in-logs-messages-and-health)), and the URL a dry run shows writes each secret
name, each setting and each call as `****`.

## Where credentials go

A source's credentials go only to the hosts they are for. An **origin** is a URL's scheme, host and port (`https`,
`api.example.no`, 443; the default port of the scheme when the URL names none): `https://api.example.no/v1` and
`https://api.example.no:443/v2` are one origin, `http://api.example.no` and `https://files.example.no` are others.

| What | Goes to |
|---|---|
| the source's `header` lines, or the worker's headers in their place | requests of functions to the origin of the source's URL; without a source, the worker's go with every request |
| the source's `signed by` | requests of functions to the origin of the source's URL that have no signer of their own |
| a login's `header` lines, or the `Authorization` of an `oauth` login and its DPoP proof, or the cookies of a login by requests | requests that name the login (`auth`) and go to the origin of the source's URL or to one its `for` lines name; a cookie only where its own `Domain`, `Path` and `Secure` allow too |
| a request's own `signed by` | that request, which goes to the origin of the source's URL |
| the key a signer's argument of the type `key` names | signs only requests to the origins `data.collector.credentials.<name>.origins` binds it to; a key bound to no origin, or to issuers only, refuses the run before it starts |
| a request's own `header` lines | that request, wherever it goes; but a secret it reads only to an origin the secret is bound to |
| a secret (`secret 'name'`), directly, through a name or through a call, in a URL, a header or a body, a login's too | requests to the origins `data.collector.credentials.<name>.origins` binds it to ([the core](core.md#values)); a secret bound to no origin refuses the run before it starts |
| a login's own requests | where their URLs say, with their own lines alone and the session of the login they name, if any |
| an `oauth` login's grant | the `https` token endpoint its issuer's own metadata names (RFC 8414), which may be at another origin; the grant's `aud` binds it to the issuer, and the login's session goes there only when the login lists it with `for`. The metadata is read from the issuer's host, with nothing |
| the headers dc adds: `User-Agent`, `Accept`, `Accept-Language` ([above](#the-headers-dc-adds)) | every request |

So a next link to another host is sent with its own headers and those dc adds only. A request that names a login
and goes to an origin the login is not for **fails before it is sent**, with "The login moveit is not for the host of
this request", never the URL or a header; so does a request with a signer of its own that does not go to the origin
of the source's URL, and a request that reads a secret its origin is not bound to, with "The secret name may not go to
https://host", never a value. Where the text says the URL's origin (a URL with no `${`, one that starts with `/`, or one whose
scheme, host and port come before its first `${`), and the source's URL has none, the check refuses it before the run
(`check.not-for-host`, at the URL); a URL whose origin a value gives is checked when it is filled in. A request with a
signer of its own in a specification without a source is refused too (`check.no-source`).

**Redirects** carry only what may go to the origin they lead to ([Redirects](#redirects)).

**Logins**, by requests or `oauth`, are [`auth`](auth.md)'s; [Where its session goes](auth.md#where-its-session-goes)
says the same from the login's side.

**Without a source.** A request that names a login goes only to an origin the login lists with `for`: a specification
without a source lists each origin its logins' requests go to, or each such request is refused. The worker's headers,
which go with every request when there is no source, never go with a login's own requests.

A `for` line is an origin and nothing more: `http://` or `https://`, a host and an optional port, with no path, query,
fragment or user. One the text writes whole that is not one is refused before the run (`check.not-an-origin`); one a
parameter fills in is filled when a request first needs it, and one that is not an origin then fails that request,
with a message that names the login and the line, never the value.

**The certificate is not bound.** The JDK's HTTP client offers the certificate of the source's `certificate` bundle to
any server that asks for one during a TLS handshake, the source's or another's. Binding it to an origin would take a
key manager of dc's that offers the certificate only to the host and port of the source (the client names both to
its TLS engine); with the host mapping of tests and runners, which sends a request to another host than its URL
names, and one TLS context for each bundle that every worker shares, that is more than this row of work takes on. The
certificate is not a secret: its private key never leaves dc, and a server that is sent it learns who dc is, nothing
it could sign with.

## Redirects

The HTTP client follows no redirect: **dc follows each one itself, one hop at a time**, so that every hop is under the
host limiter, the origins of the credentials and the address guard.

- **What is followed.** An answer `301`, `302`, `303`, `307` or `308` with a `Location`, which neither the request's
  `accept` nor its `retry while` takes, is followed to its `Location`, resolved against the URL of the hop it answered
  (RFC 9110 15.4). A `303`, and a `301` or `302` after a `post`, becomes a `get` without the body; a `307` and a `308`
  keep the method and the body. Any other `3xx`, a `3xx` without a `Location`, a `304`, and a `3xx` that `accept`
  takes are answers, which `accept` takes or refuses. With `data.collector.http.redirects.max` `0` no redirect is
  followed, and a redirect is the answer.
- **What fails the request.** At once, with no other attempt, and with a message that names origins, never a path or
  a query: a hop past the most (`data.collector.http.redirects.max`, 10: `redirect.too-many`), a hop back to a URL the
  request was sent to before with the same method (`redirect.loop`), a hop from `https` to `http`
  (`redirect.https-to-http`, always), a `Location` that is not an `http` or `https` URL with a host
  (`redirect.bad-location`), a hop that would carry a secret where it may not go (below, `redirect.secret`), and a hop
  to an address dc must not reach (`address.refused`, below).
- **Each hop is an attempt's exchange of its own.** It takes a place at the gate of its own host, with the run's
  [limits](#limits) for that host (the source's block, its `limits for` block, or dc's defaults), its answer is read
  with that host's signals and told to that host's limiter, and a busy answer pauses that host. A hop that fails (no
  answer, or an answer `accept` refuses at the end) fails the attempt; the next attempt starts again at the request's
  own URL, within the retry budget of the host that failed.
- **What a hop carries.** What the hop before it carried that may go to its origin, by the rules of
  [Where credentials go](#where-credentials-go): the source's headers (or the worker's in their place) and the signer,
  which signs the hop anew, only to the origin of the request's own URL; a login's session (its headers, its DPoP
  proof, its cookies) to the origins the login is for; a header line of the request's own that is secret by its name
  only to the request's origin, and one that reads a secret only to an origin the secret is bound to; one that holds a
  setting or a call and reads no secret only to the request's origin; other header lines of the request's own wherever
  it goes. What is left out is never sent, as the Fetch standard strips
  `Authorization` on a redirect to another origin, and it stays out for the hops after; one INFO line for each hop
  names what was left out, by name, with the origin, never a value. A hop that would carry a secret in what cannot be
  left out fails the request before it is sent (`redirect.secret`): a body that a `307` or `308` keeps, a URL that
  repeats the request's path and query, or the options of a fetcher, reading a secret the hop's origin is not bound
  to. A login by requests keeps the cookies each hop of its own requests is given.
- **The address guard.** Before each hop of every request is sent, the first included, the addresses of its host
  are checked. A host the text writes is the author's choice: the source's, a `limits for` block's, an origin a login
  lists, an `oauth` login's issuer, and the host of a request's URL whose scheme and host come before its first `${`
  (`https://api.example.no/v1/${id}` writes `api.example.no`; `${link}` and `https://${host}/v1` write none). Only a
  metadata service is refused there. Any other host, one a value, a setting or a call fills in (a link from the
  source's answer) or one a redirect leads to, is the source's data, and is refused on a loopback, link-local,
  private (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `fc00::/7`), shared (`100.64.0.0/10`), unspecified,
  multicast or broadcast address, or a cloud's metadata service (`169.254.169.254`, `fd00:ec2::254`,
  `100.100.100.200`, and `metadata.google.internal` by its name). The operator lets a deployment reach its own
  private services that way with `data.collector.http.allowed-addresses`
  ([Administration](../administration.md#redirects-and-the-address-guard)); a private host the text writes needs no
  entry.
- **On the stream.** The manifest keeps the URL the request asked for (`url`), and when a redirect was followed it
  gains `final-url`, the URL of the last hop, and `redirects`, how many there were. The status, the headers given and
  the body are the last hop's; the request headers are those of the request's own URL. A page's `next` and the queries
  read the last hop's answer.
- **A fetcher** follows no redirect of its own: one it gives is followed by dc, with the same fetcher, under the same
  rules ([Fetchers](#fetchers)).
- The requests dc makes for an `oauth` login follow none: a redirect fails the login ([auth 1](auth.md)).
- A **dry run** sends nothing and follows nothing: a saved response that is a redirect a run would follow is told by
  the origin it leads to, and the steps do not run ([A dry run of one page](#a-dry-run-of-one-page)).

## Signers

A **signer** adds the headers that sign a request, as a service with a security scheme of its own asks: an HMAC of the
request, a signature of AWS's kind, a time and a nonce. A provider of signers is a plug-in of the deployment
([the developer guide](../developer-guide.md#signers)) and a feature of the language: the `uses` line names it with its
version, and its document says its signers, their arguments and the headers each adds.

```
specification SIGNED "a signed API" {
  uses api 1, jq 1, hmac 1
  topic "signed"
  parameter hmacSecret = secret 'api.secret'
  source "https://api.example.no" {
    signed by hmac.sha256(keyId = 'collector', secret = hmacSecret)
  }
  ...
}
```

- **Where it stands.** In the source, for every request of a function to the origin of the source's URL; on a request
  or a feed, in place of the source's, for that request, which then goes to that origin; on a request of a login, for
  that request, wherever it goes. At most one where it stands.
- **Its arguments** follow the rules of a call's ([the core](core.md#values)), each by its name: a name, `'text'`, a
  whole number, `true`, `false` or `setting 'key'`; a name alone passes the value of that name (`keyId` is
  `keyId = keyId`), and a secret goes to a signer so, by a parameter whose default is `secret '...'`, which must be
  bound to the origin of the request signed (`data.collector.credentials.<name>.origins`). An argument of
  the type `key` is the name of a private key in the worker's secrets provider, as `'text'`: the signer gets it as a
  `SigningKey`, which signs bytes and never gives the key ([the developer guide](../developer-guide.md#signers)). The
  key signs only for the origins the operator binds it to, `data.collector.credentials.<name>.origins`: a key bound
  to no origin, or to issuers only (a login's client key), refuses the run before anything is sent ("The key 'name'
  in the argument key of the signer jws.sign is bound to no origin"), and a request to another origin fails before it
  is signed or sent ("The key name may not sign a request to https://host"), so a text cannot have a stored key sign
  for an origin of its own choosing. A name in the source's signer is a parameter of the specification; in a function's, a name the
  request's URL sees; in a login request's, a name the login sees. The signer's provider says which it takes, and a
  missing or unknown argument is refused before the run (`signer.arguments`), as is a signer the provider does not
  give (`signer.unknown`) and a provider the `uses` line does not name (`spec.not-in-uses`).
- **When it is called.** Before each attempt, once the attempt has its place among those the source allows, with the
  request as it will be sent: its method, its URL, its headers and its body. The headers it gives are added after
  every other header; a header it gives that its provider does not name, or none, fails the request, and so does a
  signer that throws, at once, with a message that names the signer and the class of what it threw, never its
  message. A request tried again is signed again.
- **Its values are secret**: its arguments, the names they read, and the headers it adds, which are masked wherever a
  run masks a secret header. A dry run calls no signer: it shows each header the signer adds as `****`.

## Fetchers

A **fetcher** is what gets the answer of a request. `http`, dc's own, sends the request with `java.net.http`; it is
part of `api 1`, the fetcher of every request without a `fetch with` line, and never named. A deployment may give
others, each a plug-in ([the developer guide](../developer-guide.md#fetchers)) and a feature of the language: the
`uses` line names it with its version, and its document lists its options, their types, and which are required. A
fetcher reaches what `http` cannot, such as a page that a browser renders.

```
uses api 1, jq 1, files 1

get page "https://site.example/items.json" {
  fetch with files(root = 'site')
  items jq '.items[]' key jq '.id' {
    store entry
  }
}
```

- **`fetch with fetcher(name = value, ...)`** in a request or a feed, at most once, names the fetcher and gives its
  options by their names, with the rules of a call's arguments: a name, a text in quotes, a whole number, `true`,
  `false` or `setting '...'`, and a name alone passes the value of the same name (`root` for `root = root`). A feed's
  fetcher fetches each of its pages and the request of its `start`. A request of a login always fetches through
  `http`. A crawl takes the line too, for its HTML pages ([crawl](crawl.md#through-a-fetcher)).
- **Before the run** the check refuses `fetch with http(...)`, since `http` is never named, and a name the `uses` line
  names that is no fetcher dc has (`fetch.unknown`); a fetcher the `uses` line does not name (`spec.not-in-uses`) or
  dc does not have (`spec.unknown-feature`); an option the fetcher requires and the text leaves out, one it does not
  take, and a value the text writes of another type than the option's, and then what the fetcher's own check finds
  wrong with the options the text writes (`fetch.options`, one diagnostic with every problem). An option given as a
  name or a setting is checked by the fetcher in the run.
- **No secret goes through another fetcher.** A fetcher may make requests of its own (a browser fetches a page's
  scripts and images), which dc cannot sign and whose origins dc does not choose. A request through another fetcher
  than `http` that names a login (`auth`) or a signer (`signed by`) is refused before the run (`fetch.credentials`),
  and so is one whose URL starts with `/` when the source has a signer; one that the source's signer would sign as
  the run fills its URL in fails at the request, before it is sent.
- **Only the request's own headers go to it.** The fetcher is given the request's own `header` lines, its body's
  `Content-Type` and the headers [dc adds](#the-headers-dc-adds): never the source's headers or the worker's, which go only with requests
  through `http` ([Where credentials go](#where-credentials-go)). A header of the request's own that is secret, by its
  name (`Authorization`, `Cookie`, a name with `key`, `token`, `secret`, `signature` or `password` in it) or by what it
  holds (a setting, a call, a secret name), is refused before the run (`fetch.credentials`), and a header a
  deployment's `data.collector.secret-headers` makes secret fails the request before it is sent. A fetcher sends the
  headers it is given only to the origin of the request's URL, never with a sub-resource to another, and follows no
  redirect: it gives the redirect as its answer, and dc follows it with the same fetcher, as for `http`
  ([Redirects](#redirects)). A fetch that ends at a URL other than the request's is checked as a hop of a redirect
  is, against the guard ([Redirects](#redirects)), before its answer is read.
- **Around the fetch nothing changes.** The headers, where they go, the limits of the host (`limits`), the attempts and
  their waits, a busy source, `accept` and `retry while` are dc's and act on what any fetcher gives. A fetcher is
  given each attempt with the request's method, URL, own headers, body and the values of its options; an attempt
  that takes longer than `data.collector.http.request.timeout.seconds` is cancelled and counts as failed, as one that
  throws does, and the file of an answer that still comes after is deleted. A fetcher that its provider cannot open
  fails the request at once, with no more attempts, and every later request of the run through it, without being
  opened again. A fetch without a status is a success: `accept`, `retry while`, a busy source's wait and a login's
  `401` act only on a fetch with one.
- **The body.** A fetcher gives the body decoded: it negotiates and decodes content codings itself. What it gives is
  held to the same [most](#the-body-of-an-answer) as `http`'s: dc tells the fetcher the most, and a fetcher that
  stops at it (a `BodyTooLargeException`) fails the request as `http`'s body over the most does
  (`response.too-large`, no retry).
- **What is stored.** The body a fetcher gives is stored as `http`'s is, with the content type the fetcher gives, or
  its `Content-Type` header, or `application/octet-stream`. The manifest of a document fetched through another fetcher
  has, in place of `http-info`, `fetch-info`: the fetcher's name (`fetcher`), the URL it ended at (`final-url`), its
  status when it has one (`status`), and what the fetcher reports (`details`). A document fetched through `http` has
  its `http-info` as before.
- **Secrets.** An option that reads a setting, or a name that is secret, is secret: no option's value is in a log, a
  message or a dry run's answer.
- A dry run calls no fetcher: the saved response is the answer of the request, whatever it fetches through, and its
  URL and headers are masked as for `http` ([A dry run of one page](#a-dry-run-of-one-page)).

## A variable that is not set

`WorkerBuilder.build()` refuses a specification that reads a name where it is not seen, with one diagnostic of the
code `variable.unset` for each place and name. Each function is checked once, on its own, since it sees only what it
is given, whatever calls it. The check runs when the texts and queries compile. What it looks at:

- every name of a value, in a string or as an argument of a call (a URL, a header, a body, the key and the state of a
  `store`, every line of an `oauth` login), a name alone in a query (`call f(id)`), the topic, the source's URL
  and headers, and the default of a parameter of the specification;
- every binding of a query;
- the `start`, `next` and `stop when` of a feed, and whether its URL reads its paging value (`variable.paging-unread`);
- each login a request reached from the start function uses, once, in its own scope (below);
- the values a task gives: a name the specification has no parameter of (`variable.unknown-parameter`), and a value
  its parameter's type does not take (`variable.parameter-type`), with a message that names the type and never shows
  the value.

What each part sees, as the engine does it:

- the specification: a parameter's default sees the parameters written before it; the topic and the source see the
  parameters;
- a function: the parameters of the specification and its own, nothing of its caller;
- a feed: its `start` sees the parameters, the specification's and its own; each page sees them and the paging
  value, under the start's name, and so do its steps, its `next` and its `stop when`;
- a call: its arguments are read with the names its step sees;
- an item: its `key` and its `var` lines, each seeing those before it;
- a `process` step: anything. No read after a `process` step in its function is a finding, neither an error nor a
  warning: what a processor gives back cannot be known before the run;
- a login: it sees the parameters of the specification only, and its requests the `next` values of the requests
  before them (see [`auth`](auth.md#what-a-login-sees-and-its-secrets)); its `for` lines and the lines of an `oauth`
  login see the parameters;
- a signer: the names of its arguments, those the request it signs sees; the source's signer the parameters
  ([Signers](#signers));
- a fetcher: the names of its options, those the request it fetches sees ([Fetchers](#fetchers)).

A setting is never a finding, nor the provider or the function of a call: neither is a name. The message names the
name and where it is read, and says what a function sees, never a value or a text. For example, a feed whose start
reads a variable nothing sets, and whose URL does not read its paging value

```
feed loop "https://source.test/items" {
  start from = "${never}"
  items jq '.items[]' key jq '.id' {
    store item
  }
  next from = jq '.next'
}
```

is refused with

```text
ERROR variable.paging-unread loop (url): The URL of the feed loop does not read its paging value from: every page would ask for the same URL; write ${from} where the page goes
ERROR variable.unset loop:start (value): The variable never is read by the start of the feed loop: a function sees the parameters of the specification and its own, its paging value in a feed, and the key and the variables of an item; nothing of its caller
```

## A wrong query

`WorkerBuilder.build()` refuses a specification with a wrong query, with a diagnostic for each, at the query: a query
its language does not read (`query.syntax`, whose message shows the query's text, which is the specification's, and
the language's problem), a split that gives one value (`query.not-a-split`: a query of a language that does not
split, `body`, a name alone, or a whole number or a boolean), a `${` in the text of a query that reads the document
(`query.template`), a binding the query cannot read as `$name` (`query.binding-name`), and a binding on the split of
an `each`, or on a query under it, which is evaluated without the step's names (`query.binding-out-of-scope`). A split
that does not compile is a `query.syntax` error only, and a query is reported once. Each query language lists the
codes it gives in its document. For example, the items of the start function `start`

```
items jq '.items[] | select(.path == "${rootFolder}")' key jq '.id ]' { store item }
```

are refused with

```text
ERROR query.template start#0:split (text) [28-41]: A query text is not a template: the ${ at offset 28 is not evaluated; a value of the run is given to a query with a binding, which the query reads as $name
ERROR query.syntax start#0:key (text) [4-5]: The jq query ".id ]" does not compile: Encountered " "]" "] "" at line 1, column 5.
```

## Checks on the model

Before a run, dc checks whether the parts of a specification fit together (`check.*`), as far as their structure
decides it, and what dc cannot run although they fit (`lower.*`). A finding is an error when a specification that has
it cannot do what it says, and a warning when it is legal and probably a mistake: `check.unreachable-function` and
`check.header-case` are warnings. The codes are in [Codes](#codes); some say more:

- `check.cycle` is reported once for each cycle, at the call that closes it, with the functions on it (`a -> b -> a`);
  the cycle is not followed.
- `check.store-outside-items`: a call path from the start function reaches a `store` outside any `items`, directly in
  a function, or in an `each`, with no `items` around it on that path. A function called both from inside `items` and
  from outside is reported for the path from outside. A function the start function does not reach is not followed:
  it is reported as unreachable only.
- `check.nested-items` holds in a function and through the calls that reach it.
- `check.misplaced-stream-items`: `json-items` or `xml-items` anywhere but as the split of an `items` step directly in
  a request or a feed: a key, a variable, an argument, an `each`, a feed's `start`, `next` or `stop`, a login's
  `next`, an `accept ... when`, or the input of another query.
- `check.header-name`: a name of a header that is not a token of HTTP: ASCII letters, digits and the characters
  ``!#$%&'*+-.^_`\|~``, with no space. No request can be sent with it.
- `check.reserved-name`: `key`, the key of an item, as a parameter of the specification or of a function, a paging
  value or a variable of an item; or `limit`, `read-ahead`, `debug` or `previous`, the settings of a task, as a
  parameter of the specification.
- `check.name-taken`: a parameter of a function, a paging value or a variable of an item with the name of another
  value the function already sees: a parameter of the specification, a parameter of its function, or its feed's paging
  value. One name is one value.
- `check.too-large`: more than 100 000 steps along the call paths of the model, or an address more than 1 000
  segments deep.
- `limits.*`: a block of limits that starts above its cap, names one status both busy and blocked, a `2xx` or `3xx`,
  a `401`, `404` or `410` as either, or `429` or `503` as busy; a `limits for`, written in full, that is not for an
  origin, or is for the host of the source's URL or of another `limits for`. It compares hosts, as the limiter does:
  `limits for "http://files.example.no"` holds for requests to `https://files.example.no:8443/...`. A `limits for` may
  name a host no URL of the text goes to, as one a [redirect](#redirects) leads to: one the run never sends to limits
  nothing. The run checks a `limits for` whose origin reads a value as it fills it in, and fails before the first
  request when it is not an origin or names a host another block has.

A finding that depends on the call path (a cycle, a `store` outside `items`, an `items` inside `items` through a call)
is reported once, at the first path that reaches it so; every other finding is found in every function, reached or
not. A login is checked as a request function is: the names of its headers and of its requests' headers, the `when` queries of its `accept` lines, and a `json-items` or `xml-items` in a `next` or an
`expires`. A message names ids and names only, never the text of a string or a query. The checks never throw, and
they are bounded: a cycle is not followed, and past their limits they stop with `check.too-large`. Where each finding
is placed, and the Java API of the checks, are in the
[developer guide](../developer-guide.md#checks-on-the-model).

## A dry run of one page

A dry run tries one request function, or one page of a feed, against a response saved from its source, with nothing
sent and nothing stored, and tells what a run would do with that response. The server answers it at
[`POST /specifications/dry-run?function=<id>`](../rest-api.md#post-specificationsdry-run); in Java it is
`DryRun.run(model, function, savedResponse, parameters, arguments, configuration)` (`io.descoped.dc.core.executor`).
Save a page from the source once (`curl -i`, or a recording of a golden run), then change the text and try it again
until the page gives what it should, before a run writes anything.

The engine runs the function's own steps, as a run runs them, so what a dry run says a page gives is what a run gives
for that page:

1. The text is read and checked as `PUT /tasks` checks it; a text with an error is answered with its diagnostics.
2. The specification's parameters are read, as when a worker is built; the dry run gives values for them as a
   task does (`parameters`), and the check reads each as the type of its default.
3. The function is given its parameters as the arguments of the dry run (`arguments`), as a call gives them: one that
   is not given, and an argument the function does not take, is refused. A feed runs one page: its paging value is the
   argument of its name when the dry run gives one, or else its start's value. Give it to try a later page: with
   `start page = 0`, the argument `page = 3` tries page 3. A feed whose start is a request needs its paging value
   given: a dry run has one answer, the page's.
4. The function's request is made, as a run makes it, and answered with the saved response. `accept` checks the
   answer; an answer it refuses fails the page at once, without a second attempt. The request is told with its URL
   filled in, but each name that is secret, each setting and each call written as `****`, the source's URL too, and
   with its secret headers masked; so is the request a call would send.
5. The steps run on the response: the items are split and keyed, each item's steps run, and what a `store` would
   buffer is told by position. A `call` is told, with its own arguments and the request its function would send
   first, and is not followed: the called function sends nothing and stores nothing.
6. A feed's `next` is read and its `stop` asked: the dry run tells the next paging value, whether the feed ends at the
   page (`ends`), and the page mark the page would be kept under in `<topic>-pages`.

A step that fails ends the page, as in a run; the dry run tells the failure, with what the steps did before it.

What a dry run cannot do:

- **A `process` step** in the function is refused: a processor is code dc does not see into, which could send or
  store. What a `process` step of another function gives reaches the function as an argument of its call: give it as
  an argument of the dry run.
- **`retry while`** is refused when the saved response has the status the rule sends the request again for: a dry
  run has one answer. Save the answer that ends the retry; with another status, the rule does not apply.
- **A redirect is not followed.** A saved response that is a redirect a run would follow ([Redirects](#redirects)) is
  told by the origin its `Location` leads to (`redirect`), and the steps do not run: the failure says
  `redirect.dry-run`. Save the answer at the end of the redirects, and try the function with that.
- **The saved body is the body decoded**: a dry run decodes no content coding, whatever the saved headers say. It is
  held to the most of a body, and its kind decides whether a query reads it, as in a run.
- **The task's entry limit** is not applied, and **the store's limits** are not checked: a dry run stores nothing.
- **The function runs alone**, not under the function that calls it in a run: a `retry while` of a `get` above it,
  which its requests follow in a run, does not apply.
- On the server, **no setting is set**, so that no configuration value reaches the answer: give a parameter whose
  default reads a setting as a parameter of the dry run.
- **No login runs.** A request that uses one is made with each header of its login as `****`, and the request names
  its login (`auth`), in the answer and for a call. A `401` in the saved response does not renew it: it is refused as
  any answer `accept` does not take. An `oauth` login is not refused either: it does not run, and its grant is
  never signed.
- **No fetcher is called.** A request through another fetcher than `http` is answered with the saved response, as
  every request of a dry run is ([Fetchers](#fetchers)).
- **No signer is called.** A request a signer would sign is told with each header the signer's provider names as
  `****`, so the answer shows that it is signed and by which headers, never a signature. Where its credentials go
  holds as in a run: a request with a login to an origin the login is not for fails the page.
- **Nothing of politeness applies**: a dry run sends nothing, so it waits for no limit of the host, and a `429` or a
  `503` in the saved response is refused at once as any answer `accept` does not take, whatever its `Retry-After`.
  The request it tells has the headers the text gives, and beside them (`defaultHeaders`) those a run would
  [add](#the-headers-dc-adds). It shows the **limits** that would
  hold for the host of the function's request if a run sent it now (`limits`): the caps of the text's block for that
  host combined with those of the tasks running on it, the strictest of each; where the limiter would start the host
  when it has no state for it yet; the statuses and the size the text reads as busy or blocked; and what the limiter
  holds for the host now, as [`GET /limits/<host>`](../rest-api.md#get-limitshost) shows it.

## Positions and the content stream

A position names one published item, for example an event id or a sequence number. dc buffers content in the
content store under a position, and publishes positions to the specification's topic. The content store provider is
chosen with `content.stream.connector` (`discarding`, the default of a `Worker` built without the setting, or
`rawdata`, which the server's `application-defaults.properties` sets and the only one in the server image); see
[Architecture](../architecture.md#the-content-stream).

### Publishing order

Each item of `items` has its place in the stream, in the order its page gives the items, and pages in the order they
come. What an item stores is buffered at its position at once, and the item is done when its steps are. An item is
released when it and every item before it are done, so positions are published in the order of the source, while
items run at once. Several `store` steps with different keys add several documents to one position, and become one
message. A position twice, in a page or across pages, is published twice.

### Page documents

Each complete page of a feed is published to `<topic>-pages`, with the content key `page`, when every item of it, and
of every page before it, is published. Its position is its **page mark**, a JSON object:

```
{"feed":"enheter","values":"eb5f171d84bbe62d","page":4,"next":5}
```

- `feed`: the id of the feed;
- `values`: a hash (16 hex digits of a SHA-256) of the values of the feed's parameters, those it declares
  (`feed files(folderId) ...`), each by its name and its value as text, in order, so that the same feed for another
  folder or another account is another feed. A parameter whose name is secret (it holds `key`, `token`, `secret`,
  `signature` or `password`, or is a secret header's, a header a login gives among them) is left out, so no digest of
  a secret is written to the stream, and a new key or token resumes the feed instead of starting it over. Nothing
  else counts: not the paging value, not a parameter of the specification, not a setting, not a header. A run with other
  values of the specification's parameters writes to another topic when its topic reads them
  (`topic "sirius-person-${event}"`); one whose topic does not read them resumes the feed as the same;
- `page`: the paging value of the page, with its type (a number is a number, a text a text);
- `next`: the paging value of the page after it, or `null` when the feed ended at the page.

A page without items, a failed page and a page the entry limit cut are not kept, so the last page mark is always that
of the last complete page.

A page mark is a position, and is at most as long as a position of the content store may be
(`rawdata.limits.max-position-bytes`, 2,000 bytes in UTF-8 by default). It holds two paging values, so a feed that
pages by a continuation token needs a token of less than about half that: a mark that is longer fails the feed at that
page, with a message that names the feed and the limit, never the token. The page's entries are written; the page and
the pages after it are not, and a later run that meets the same token fails the same way.

### Resuming

Where a run resumes is dc's, and a specification says nothing about it. When a run starts, dc reads the last page mark
of `<topic>-pages` and the last position of the topic. A feed whose id and values are those of the mark starts from
the mark's `next`, or, when the feed ended at that page, from the page itself; any other feed starts from its `start`.
So a feed resumes from the page after the last one it completed, and a feed that ended asks its last page again to
see whether the source has grown.

A position that a run committed is never written again. A resumed run that asks for its last complete page again does
not write its page document again, and writes only the entries after the topic's last position: those the page gained
since, when the source's last page grows. The page topic keeps the document as it was first written. In the first
page that holds the topic's last position, the entries up to and including it are not written again either. The
stream holds each position once.

Only the last page mark of the topic is read: a specification with two feeds resumes the one that wrote the last
page, and starts the other from its start.

## Configuration keys that affect a specification

These keys are read from the worker's configuration (the server's configuration). See
[Administration](../administration.md) for all keys.

| Key | Default | Effect |
|---|---|---|
| `data.collector.http.request.timeout.seconds` | `15` | Time an attempt waits for its answer. |
| `data.collector.http.client.timeout.seconds` | `20` | HTTP connect timeout. |
| `data.collector.http.request.retryCount` | `3` | Attempts per request. |
| `data.collector.http.request.napOnRetryInMillis` | `150` | Pause after a failed attempt, in milliseconds. |
| `data.collector.http.retry-after.max` | `PT5M` | The longest wait a `Retry-After` of a `429` or `503` may ask for, an ISO-8601 duration; a longer one fails the request and pauses the host this long. |
| `data.collector.http.backoff.first` | `PT1S` | The most a request waits after its first `429` or `503` without a `Retry-After`, doubled after each attempt after it. |
| `data.collector.http.backoff.max` | `PT1M` | The longest wait of the back-off. |
| `data.collector.limits.block-cool-down` | `PT15M` | How long a block of a host lasts before one request probes it again. |
| `data.collector.limits.wait-for-block` | `false` | Whether a request to a blocked host waits until the block's cool-down ends, instead of failing at once. |
| `data.collector.limits.blocks-per-run` | `2` | The blocks of a host that end a run's work on it: each of its later requests to the host fails at once. |
| `data.collector.limits.idle` | `PT10M` | How long the limiter keeps a host that no run uses in memory; what it learned is kept in the store of host state. |
| `data.collector.limits.forget` | `P7D` | How long after a host's last block the ceiling the block left holds; above zero. |
| `data.collector.http.user-agent` | `data-collector/<version>` | The `User-Agent` of a request whose source, login and own headers set none; it replaces dc's whole value. |
| `data.collector.http.contact` | not set | An `http(s)` URL or a `mailto:` address that dc's `User-Agent` names: `data-collector/<version> (+<contact>)`. |
| `data.collector.http.accept-language` | not set | The `Accept-Language` of a request whose text sets none, such as `nb-NO, nb;q=0.9, en;q=0.8`. |
| `data.collector.http.max-body-bytes` | `268435456` (256 MiB) | The most decoded bytes of a body dc holds or stores whole ([The body of an answer](#the-body-of-an-answer)). |
| `data.collector.http.max-stream-bytes` | `8589934592` (8 GiB) | The most decoded bytes of the file `json-items` or `xml-items` reads. |
| `data.collector.http.version` | `HTTP_2` | `HTTP_1_1` or `HTTP_2`. |
| `data.collector.http.redirects.max` | `10` | The most redirects a request follows; `0` follows none, and a redirect is the answer ([Redirects](#redirects)). |
| `data.collector.http.allowed-addresses` | not set | Addresses (CIDRs, single addresses, host names) that a request to a host the text does not write, or a redirect, may reach although the address guard refuses them ([Redirects](#redirects)). |
| `data.collector.parallel.queueBuffer.threshold` | not set | How many items of a response split by a query start before they are waited for. |
| `data.collector.worker.threads` | number of processors + 2 | The most items a run works on at once. |
| `data.collector.task.limit` | not set | The entry limit of a task that gives none ([Task settings](#task-settings)). |
| `data.collector.task.read-ahead` | `0` | The read-ahead of a task that gives none. |
| `data.collector.task.debug` | `false` | Whether a task that does not say logs each response it fetches. |
| `content.stream.connector` | `discarding` (the server's `application-defaults.properties` sets `rawdata`) | Content store provider. |

## Further examples

Real-world specifications are in [`examples/specs`](../../examples/specs). Every one is read, checked and run by the
tests of data-collector-core.

| File | Shows |
|---|---|
| [`enhetsregisteret-test-spec.dc`](../../examples/specs/enhetsregisteret-test-spec.dc) | A feed of a JSON API paged with jq, the next page one more than the page (`+ 1`) |
| [`enhetsregisteret-updates-spec.dc`](../../examples/specs/enhetsregisteret-updates-spec.dc) | A feed whose start is a request: the first update of a page of one |
| [`enhetsregisteret-download-spec.dc`](../../examples/specs/enhetsregisteret-download-spec.dc) | One large JSON array streamed with `json-items` |
| [`altinn3-test-spec.dc`](../../examples/specs/altinn3-test-spec.dc) | An `oauth` login to Maskinporten (`grant jwt bearer`), whose token a login by requests exchanges for an Altinn token (`auth` in a login's request, `body`); `each`, the state of a `store` |
| [`moveit-test-spec.dc`](../../examples/specs/moveit-test-spec.dc) | A login whose token expires (`auth`, `expires after`), a text body built from parameters that read settings, a `stop when` that compares two numbers, a binding |
| [`ske-freg-konsument-test-spec.dc`](../../examples/specs/ske-freg-konsument-test-spec.dc) | An XML feed with a business certificate (`certificate`), several documents for each position; a parameter, `base`, for the source's URL |
| [`ske-freg-bulk-uttrekk-spec.dc`](../../examples/specs/ske-freg-bulk-uttrekk-spec.dc) | `retry while` |
| [`ske-sirius-person-spec.dc`](../../examples/specs/ske-sirius-person-spec.dc) | One text for two events: a parameter (`event`, `utkast` by default, `fastsatt` given by the task) in the topic and the source; `accept ... when` |
| [`toll-tvinn-test-spec.dc`](../../examples/specs/toll-tvinn-test-spec.dc) | An `oauth` login to Maskinporten and an XML feed |
| [`html-list-spec.dc`](../../examples/specs/html-list-spec.dc) | An HTML list read with CSS selectors: each element an item, its text and an attribute, the next page from a link; the limits of a source (`limits` with `at most 2 at once`, `at most 10 per second`); a made-up source |

[`page-test.dc`](../../data-collector-server/src/main/resources/worker.config/page-test.dc) is the example task the
server ships: it pages through an XML feed, stores each entry and the event document it calls under the entry's
position, and keeps the pages. The default of its parameter `base`, the source's URL, holds the placeholder `PORT`,
which `DockerServerTest` replaces before it sends the file to `PUT /tasks`; a task gives another with
`PUT /tasks?base=...`.

## Blocks, slots and words

The tables below are written from the tables the parser reads, as is the JSON document of `api`: a word's "Written"
is the word and what follows it, in the notation of the [grammar](#grammar), with a block it opens as
`"{" name-block "}"`.

### Blocks

<!-- generated blocks -->
| Block | What it is | Its lines, in order | Has one at least of |
|---|---|---|---|
| `source` | The headers every request to the origin of its URL sends, the signer of those requests, the certificate bundle of its TLS, and the limits of the hosts a run reaches: what each allows and how it speaks. | the headers, then the signer, then the certificate, then the limits |  |
| `limits` | What a host allows (its caps), where the limiter starts it, and how it says it is busy or has blocked dc; how the limiter learns and backs off is dc's. | the lines |  |
| `request` | The lines of a request, then the steps that run on its response. | the request lines, then the steps |  |
| `feed` | The lines of the feed's request, its start, the steps of each page, its next and its stop. | the request lines, then the start, then the steps, then the next line, then the stop line |  |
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

The codes of the diagnostics `api` can give: what its model cannot hold (`model.*`), whether the parts of a
specification fit together (`check.*`), whether the limits of the source fit together (`limits.*`), what dc cannot
run (`lower.*`), and the paging value a feed's URL reads
(`variable.paging-unread`). A query language gives the codes of its queries (`query.*`); the core gives the rest.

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
| `fetch.unknown` | A fetch with that names http, which is never named, or a name that is not a fetcher dc has. |
| `fetch.credentials` | A request through another fetcher than http that names a login or a signer, that the source's signer would sign, or that has a secret header of its own. |
| `lower.body-not-sent` | A get or a delete with a body. |
| `lower.retry-not-taken` | A retry on a request that is not a get. |
| `lower.unknown-charset` | A part that names a charset the JDK does not have. |
| `lower.out-of-range` | A wait of a retry that does not fit a whole number of one unit. |
| `variable.paging-unread` | The URL of a feed does not read its paging value. |
<!-- end generated codes -->
