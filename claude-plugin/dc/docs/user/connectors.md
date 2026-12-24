---
title: "Collecting with a connector"
description: >-
  What all connectors share: how a specification names a connector and its logins, how a walk stores parts and passes,
  how it stops, resumes and reads changes, its checkpoints, and failure codes. Shown with a fictional catalog connector.
order: 6
---

# Collecting with a connector

This guide describes what all Data Collector (dc) connectors share: how a specification names a connector and its
logins, what its walk stores, how a stopped run resumes, and how a later run reads only the changes. It is for people
who write such specifications and run them. Each connector's keywords, positions and codes are in its reference
([Extension languages](../extensions/README.md) lists them).

## What a connector is

A [connector](../glossary.md#connector) is a plug-in that implements one product's API. It adds keywords to the
language that specify what to collect from that product, and it builds each request itself. The specification declares
what to read, such as "the shelves `fiction` and `history`". The connector implements the product's pagination, knows
which requests return the changes, and knows what each record is.

dc does the rest, the same for every connector:

- it sends each of the connector's requests through the login the specification names, the
  [host limiter](limits.md) and the address guard;
- it writes every entry to the topic, each position once in a pass;
- it persists the connector's state in the page topic, so a stopped run resumes where it was.

The run of a connector is a [walk](../glossary.md#walk). A walk reads the product in
[passes](../glossary.md#pass). The first pass reads everything the specification requests. Each later pass starts from
the state the previous pass left, such as a link to the changes since, and writes the changes.

### The example connector

The examples on this page use `catalog 1`, a connector that dc's own tests register to verify these rules. It reads a
fictional catalog of books: shelves, each with books listed page by page, each book with its content and its pages. It
is not in the server's image, so its outputs here come from runs of the test kit against the fictional catalog. A real
connector works the same way, in its product's terms.

## A specification with a connector

A connector's function uses the connector's name as its keyword, followed by a name you choose. Its block contains the
connector's own keywords. This specification reads two shelves of the catalog with the content of each book:

```dc
specification AcmeCatalog "The books of the Acme catalog" {
  uses api 1, catalog 1
  topic "acme-catalog"

  source "https://catalog.example.com" {
    limits {
      at most 4 at once
    }
  }

  catalog books {
    shelves "fiction", "history" {
      books all
    }
    files up to 10 MB
  }
}
```

dc validates these rules before anything runs:

- The [uses line](../glossary.md#uses-line) names the connector and its version (`catalog 1`), `api 1`, whose keyword
  `source` every connector needs, and `auth 1` when the specification declares a login. A specification that does not
  name the connector cannot use its keyword (`spec.not-in-uses`). A connector the server does not have is refused at
  the uses line (`spec.unknown-feature`).
- The connector is the only function of its specification, apart from its logins (`connector.not-alone`). A
  specification does not combine it with request functions, feeds, a crawl or a journey.
- The specification has a [source](../glossary.md#source) (`connector.no-source`). The connector's requests go to
  the source's origin, or to an origin a login of the block lists with `for`. The source's `limits` block declares the
  host's limits, as in any specification ([Rate limits per host](limits.md)).
- No value in the block reads a `secret '...'`, directly or through a parameter (`connector.secret`). A connector's
  credentials belong to its logins. A value reads a `setting '...'` or calls a function only in a slot the connector
  declares hidden (`connector.hidden-value`).
- A value may read the specification's parameters, such as `shelves "${shelf}"`.
- Each line is a keyword of the connector, in the block its reference gives (`connector.unknown-word`,
  `connector.unknown-slot`, `connector.no-block`).

The connector also validates its block, and each problem it finds has its line and its own code. With
`files up to 2000 MB`, `catalog 1` reports this diagnostic, since it reads at most 1,000 MB:

```text
ERROR catalog.out-of-range books#1 (most): The most megabytes of the line files is above 1000
```

[Connectors](../language/README.md#connectors) in the language's reference has all the rules.

## The connector's logins

The block's `auth` line names the login its requests use. A connector keyword may name a second login, for the purpose
that keyword describes. Here `pages with auth reader at "https://pages.example.com"` reads the pages of each book from
another host, with another login:

```dc
specification AcmeCatalog "The books of the Acme catalog, and their pages" {
  uses api 1, auth 1, catalog 1
  topic "acme-catalog"

  source "https://catalog.example.com"

  auth library oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client secret "library-secret"
    grant client credentials
  }

  auth reader oauth {
    issuer "https://login.example.com"
    client id "dc-reader"
    client secret "reader-secret"
    grant client credentials
    for "https://pages.example.com"
  }

  catalog books {
    auth library
    shelves "fiction", "history" {
      pages with auth reader at "https://pages.example.com"
    }
    files up to 10 MB
  }
}
```

dc keeps the two logins separate:

- The block's login, `library`, is used for the source's origin and the origins it lists with `for`.
- A login named in a slot must be declared by the specification (`connector.unknown-login`). It lists its origins with
  `for` (`connector.login-origins`), and its session is sent only to those origins, never to the source's origin.
- A login is named only in the `auth` line or a login slot (`connector.login-slot`).
- A connector request to an origin its login may not be sent to fails the run before it is sent
  (`connector.origin`).

Without its `auth reader` block, the specification above is refused:

```text
ERROR connector.unknown-login books#0.0:login[0]: The login of the line pages of the connector books names the login reader, which the specification does not have
```

Before a run, the operator binds the credential of each declared `oauth` login to its issuer, whether a line uses the
login or not
([A login's credentials and their issuers](security.md#a-logins-credentials-and-their-issuers)). So declare a login
only when a line uses it. [Logins](logins.md) describes how a login gets its token.

dc handles a response the same way for every connector:

- The connector gets the `2xx` and `304` responses, and the `4xx` except `429`. It decides what each means, such as a
  `404` for a book that is gone.
- A `401` to a request with a login renews only that login, and dc retries the request.
- A `429`, a `503` or another busy response makes dc back off and retry, as for any request
  ([Busy and blocked responses](limits.md#busy-and-blocked-responses)).
- dc follows redirects itself, one hop at a time, and sends a credential only to an origin it is bound to
  ([Redirects and credentials](security.md#redirects-and-credentials)).
- Cookies the source sets are not stored and not passed to the connector.

[A connector's logins and requests](security.md#a-connectors-logins-and-requests) has the rules from the operator's
side.

## Check and run it

`POST /specifications/validate` validates a specification with a connector as it validates any other, and the image's
check of a file parses connectors the same way ([Check a specification](specifications.md#check-a-specification)). A
[dry run](../glossary.md#dry-run) tries one page against a saved response. A walk has no single page, so the dry run
refuses a connector with `400`.

`PUT /tasks` starts a walk as it starts any task ([Start a task](rest-api.md#start-a-task)). One task runs on a topic
at a time. The [task settings](../glossary.md#task-settings) apply to a walk as follows:

| Setting | In a walk |
|---|---|
| `limit` | The maximum number of entries the run writes. At the limit the walk stops, and the next run resumes the same pass. |
| `read-ahead` | No effect: it is a feed setting. |
| `debug` | No effect: it logs the responses of request functions and feeds. |
| `previous` | Refused with `400`: it is a crawl setting. |

The walk runs on the run's thread. Concurrent work of the connector, such as fetching the content of the books of one
page, acquires the run's permits, at most `data.collector.worker.threads` at a time, and each request is queued at its
host's gate. The order of the stream depends on the specification and the source's responses, never on the threads or
the timing.

## What a walk stores

A walk writes one message for each [position](../glossary.md#position) the connector names, with the contents the
connector provides under its own [content keys](../glossary.md#content-key) and dc's
[manifest](../glossary.md#manifest) beside them. A connector's reference lists the positions and keys it writes.

The first run of the first specification above, on a catalog of three books on `fiction` and one on `history`, wrote
these positions, in this order, with these contents:

```text
shelf:fiction:822ed5ccd067225d  [manifest.json, shelf]
book:fiction/dune:1  [book, content, manifest.json]
book:fiction/emma:1  [book, content, manifest.json]
book:fiction/ulysses:1  [book, content, manifest.json]
shelf:history:fa6adf686bdca124  [manifest.json, shelf]
book:history/spqr:1  [book, content, manifest.json]
```

`catalog 1` names a book by its shelf, its id and its version, and a shelf by a hash of its record. So a later pass
writes a new position only for what changed. Other connectors choose their positions the same way, each in its own
terms.

dc enforces the stream's guarantees on a walk
([What the stream guarantees](concepts.md#what-the-stream-guarantees)):

- Each position is written once in a pass. A position the connector requests again in the same pass, because the
  source returned an item twice or the connector re-listed a part from its start, stores nothing. This also holds when
  the run stopped between the two.
- A later pass may write a position again. The connector decides whether it does.
- The entries are written in the order in which the connector requested their slots.
- Nothing is written after a refused publish or a failure.

A file larger than one message of the store is written in parts, each at its own position after the file's, when the
connector stores it so. dc buffers a download in a temporary file, at most `data.collector.http.max-stream-bytes`,
until its parts are written.

### Parts and the page topic

A [part](../glossary.md#part) is a piece of the connector's state that the connector names. `catalog 1` has a part for
each shelf, `shelf:fiction`, whose state is the link of the next page, or, once the shelf is read, the link to its
changes since. The connector commits the changed parts with each batch of entries.

Beside the topic, a walk writes its records to `<topic>-pages`, all under one key, a hash of the function's name:

| Kind | When | Contents |
|---|---|---|
| `pass` | Before the first entry of a pass. | The pass's number, and `start` for the first pass or `end` for one after a pass that ended. |
| `walk` | At each commit, after the entries of its batch. | The entries of the batch, the parts the commit changed, a hash of each position, and the parts restarted. |
| `checkpoint` | Every so many `walk` records, and at the end of each pass. | Every part of the state. |
| `end` | After the last entry of a pass. | The pass. |

The first run above wrote `pass`, three `walk` records (one for each page of books), a `checkpoint` and `end`. The
content of its last `walk` record, after the shelf `history`:

```json
{"parts":{"shelf:history":{"pass":1,"hash":"fa6adf686bdca124","ended":true,"cursor":"/shelves/history/changes?since=4"}},"released":["QsFESuVfoURRtHVN8xWatQ","aYV5p-6SOiTU4t9XJkHP7g"]}
```

The part's state is the connector's own JSON: here the link from which the next pass fetches the shelf's changes.
Every record falls between two batches, so the entries after the last record are the batch that was not committed when
a run stopped.

## Passes, stops and later runs

A run reads the page topic when it starts, before it sends anything:

| The page topic contains | The run |
|---|---|
| Nothing | Starts pass 1. |
| A pass that did not end | Resumes that pass from the parts of its last commit, and writes no position the pass already wrote. |
| A pass that ended | Starts the next pass from the parts the last pass left. |
| Another walk's records | Fails before it sends anything: give the run a new topic. |

After the first run, a new version of the book `emma` was added, and `spqr` was deleted. The second run started pass 2
from the links to the changes, and wrote two positions:

```text
book:fiction/emma:2  [book, content, manifest.json]
book:history/spqr:deleted:2  [book, manifest.json]
```

It requested the list of shelves, each shelf's changes and the content of `emma`, and wrote nothing it had written
before.

The key of a walk is derived from the function's name, so a specification that renames its connector's function needs a
new topic. A specification may change the lines of the block between runs. The connector's reference describes what the
connector does with such a change.

A run that stops for any reason, a failure, `DELETE /tasks/<id>` or the task's limit, keeps every commit before the
stop. The next run requests the entries of the uncommitted batch from the source again, and writes only those the pass
had not written.

### Checkpoints

A run reads the latest checkpoint and the `walk` records after it, and no record before it. So a run that starts a new
pass starts quickly, regardless of how many passes the topic contains. A run that resumes an unfinished pass also
reads every `walk` record of that pass, to find the positions the pass wrote. A checkpoint is written:

- after `data.collector.walk.checkpoint-records` `walk` records (256);
- when the commits since the last checkpoint wrote as many bytes of state as the whole state, and 1 MiB at least;
- at the end of each pass.

One checkpoint record contains at most `data.collector.walk.checkpoint-bytes` of state (1 MiB). A larger state takes
more records. [Checkpoints](configuration.md#checkpoints-datacollectorwalk) has the keys, and
[A connector's own keys](configuration.md#a-connectors-own-keys-datacollectorconnector) the keys a connector reads.

### Part restarts

A source may refuse to resume from a part's state, such as a link to the changes that the product has expired. The
connector then re-lists the part from its start, with a code its keywords declare. When the catalog had expired the
links of the shelf `fiction`, the log said:

```text
INFO  WalkLoop - The source of books started the part shelf:fiction over (catalog.reset)
```

and the next `walk` record named the part and the code: `"restarts":[{"part":"shelf:fiction","code":"catalog.reset"}]`.
dc does not rewrite a position the pass wrote, so a re-listed part costs requests and writes only what is new to the
pass.

## When a walk fails

A walk fails for one of three reasons, and the run fails with it. The log has a `WARN` or `ERROR` line with the code
and the reason. The next run resumes from the last commit.

- **The source returned a response the connector cannot continue from.** The connector reports its own code and
  reason. Its reference lists its codes.
- **dc failed the request.** The host blocked dc, a request waited for the host's budget longer than
  `data.collector.limits.budget-wait`, a response was too large (`response.too-large`), or the request used all its
  attempts ([Rate limits per host](limits.md)).
- **The connector broke one of dc's rules.** This is a defect in the connector, not in the specification.

dc enforces these rules on every connector:

| Code | What the connector did |
|---|---|
| `connector.origin` | Requested a URL its login may not be sent to. A second login that does not list a required host causes this too. |
| `connector.login` | Sent a request with a login its block does not name. |
| `connector.header` | Sent a request with a credential header, such as `Authorization` or `Cookie`, or one the HTTP client sets. |
| `connector.position` | Named a position that is blank or longer than the store allows. |
| `connector.batch` | Requested more than 10,000 slots before it committed. |
| `connector.part` | Named a part that is not 1 to 200 printable ASCII characters without a space or `@`. |
| `connector.state` | Committed a part's state that is not JSON or is larger than 64 KiB, or a commit larger than 1 MiB. |
| `connector.open-slot` | Ended its walk with unfilled slots in the stream. |
| `connector.open-group` | Ended while concurrent work it had started was still running. |
| `connector.thread` | Requested a slot, committed or restarted a part on a thread other than its walk's. |
| `connector.unknown-code` | Restarted a part with a code its keywords do not declare. |

[How a run ends](specifications.md#how-a-run-ends) describes how a task's end shows in the log and in `GET /tasks`.

## Available connectors

The server's image ships one connector, `sharepoint 1`, with its
[reference](../extensions/sharepoint.md). A deployment adds others as plug-ins
([Adding plug-ins](operations.md#adding-plug-ins)), and `GET /language` lists every feature a server has, a connector
with the kind `connector` ([The language](rest-api.md#the-language)).
[Writing plug-ins](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md) describes how to write one.

## Where to read next

- [Connectors](../language/README.md#connectors): the language's rules for a connector's keywords.
- [Logins](logins.md): `oauth` logins, their client authentication and tokens.
- [Security](security.md#a-connectors-logins-and-requests): the rules dc enforces on a connector's requests.
- [Rate limits per host](limits.md): the limits that apply to every request of a walk.
- [The engine](https://github.com/descoped/data-collector-project/blob/master/docs/developer/engine.md#a-connectors-walk): how the code runs a walk, for dc's developers.
