---
title: "Collecting with a connector"
description: >-
  What every connector shares: how a text names one and its logins, how a walk writes parts and passes, how it stops,
  resumes and reads what changed, its checkpoints, and what a failure says. Shown with a made-up catalog connector.
order: 6
---

# Collecting with a connector

This guide tells what every connector of Data Collector (dc) shares: how a specification names a connector and the
logins it uses, what its walk stores, how a run that stops goes on, and how a later run reads only what changed. It is
for people who write such specifications and run them. Each connector's own words, positions and codes are in its
reference ([Extension languages](../extensions/README.md) lists them).

## What a connector is

A [connector](../glossary.md#connector) is a plug-in that knows one product's API. It gives the language words for
what to collect of that product, and decides each request itself. The text says what to read, such as "the shelves
`fiction` and `history`". The connector knows how the product pages, which requests give what changed, and what each
record is.

dc does the rest, the same for every connector:

- it sends each request the connector asks for, through the login the text names, the
  [host limiter](limits.md) and the address guard;
- it writes every entry to the topic, each position once in a pass;
- it keeps the connector's state in the page topic, so a run that stops goes on where it was.

The run of a connector is a [walk](../glossary.md#walk). A walk reads the product in
[passes](../glossary.md#pass). The first pass reads everything the text asks for. Each later pass starts from what
the pass before left, such as a link to the changes since, and writes what changed.

### The example connector

The examples on this page use `catalog 1`, a connector that dc's own tests register to hold these rules. It reads a
made-up catalog of books: shelves, each with books listed page by page, each book with its content and its pages. It
is not in the server's image, so its outputs here come from runs of the test kit against the made-up catalog. A real
connector works the same way, in its product's terms.

## A specification with a connector

A connector's function is written with the connector's name as its word and a name of the text's choosing. Its block
holds the connector's own words. This text reads two shelves of the catalog with the content of each book:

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

dc checks these rules before anything runs:

- The [uses line](../glossary.md#uses-line) names the connector and its version (`catalog 1`), `api 1`, whose word
  `source` every connector needs, and `auth 1` when the text declares a login. A text that does not name the
  connector cannot use its word (`spec.not-in-uses`). A connector the server does not have is refused at the uses
  line (`spec.unknown-feature`).
- The connector is the one function of its specification, beside its logins (`connector.not-alone`). A text does not
  mix it with request functions, feeds, a crawl or a journey.
- The specification has a [source](../glossary.md#source) (`connector.no-source`). The connector's requests go to
  the source's origin, or to an origin a login of the block lists with `for`. The source's `limits` block says what
  the host allows, as in any text ([Being gentle with hosts](limits.md)).
- No value of the block reads a `secret '...'`, directly or through a parameter (`connector.secret`). A connector's
  credentials are its logins'. A value reads a `setting '...'` or calls a function only in a slot the connector keeps
  hidden (`connector.hidden-value`).
- A value may read the specification's parameters, such as `shelves "${shelf}"`.
- Each line is a word of the connector, in the block its reference gives (`connector.unknown-word`,
  `connector.unknown-slot`, `connector.no-block`).

The connector checks its block too, and each problem it finds has its line and a code of its own. With
`files up to 2000 MB`, `catalog 1` gives this diagnostic, since it reads at most 1,000 MB:

```text
ERROR catalog.out-of-range books#1 (most): The most megabytes of the line files is above 1000
```

[Connectors](../language/README.md#connectors) in the language's reference has the rules in full.

## The connector's logins

The block's `auth` line names the login its requests send. A word of the connector may name a second login, for what
that word says it is for: here `pages with auth reader at "https://pages.example.com"` reads the pages of each book
from another host, with another login:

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

dc keeps the two logins apart:

- The block's login, `library`, goes to the source's origin and the origins it lists with `for`.
- A login named in a slot is one the specification declares (`connector.unknown-login`). It lists the origins it goes
  to with `for` (`connector.login-origins`), and its session goes there and nowhere else, never to the source's
  origin.
- A login is named only in the `auth` line or a login slot (`connector.login-slot`).
- A request the connector sends to an origin its login may not go to fails the run before it is sent
  (`connector.origin`).

Without its `auth reader` block, the text above is refused:

```text
ERROR connector.unknown-login books#0.0:login[0]: The login of the line pages of the connector books names the login reader, which the specification does not have
```

Each `oauth` login a text declares needs its credential bound by the operator to its issuer before a run, whether a
line uses the login or not
([A login's credentials and their issuers](security.md#a-logins-credentials-and-their-issuers)). So declare a login
only when a line uses it. [Logins](logins.md) tells how a login gets its token.

What dc does with an answer is the same for every connector:

- The connector gets the `2xx` and `304` answers, and the `4xx` but `429`. It decides what each means, such as a
  `404` for a book that is gone.
- A `401` to a request with a login renews that login alone, and the request is sent again.
- A `429`, a `503` or another busy answer makes dc wait and try again, as for any request
  ([Busy and blocked answers](limits.md#busy-and-blocked-answers)).
- dc follows a redirect itself, one hop at a time, and a credential goes only to an origin it is bound to
  ([Redirects and credentials](security.md#redirects-and-credentials)).
- The cookies a source sets are not kept and not given to the connector.

[A connector's logins and asks](security.md#a-connectors-logins-and-asks) has the rules from the operator's side.

## Check and run it

`POST /specifications/validate` checks a text with a connector as it checks any other, and the image's check of a
file reads connectors the same way ([Check a specification](specifications.md#check-a-specification)). A
[dry run](../glossary.md#dry-run) tries one page against a saved answer, and a walk has no one page: the dry run
refuses a connector with `400`.

`PUT /tasks` starts a walk as it starts any task ([Start a task](rest-api.md#start-a-task)). One task runs on a topic
at a time. The [task settings](../glossary.md#task-settings) work on a walk this way:

| Setting | In a walk |
|---|---|
| `limit` | The most entries the run writes. At the limit the walk stops, and the next run goes on in the same pass. |
| `read-ahead` | Changes nothing: it is a feed's. |
| `debug` | Changes nothing: it logs the answers of request functions and feeds. |
| `previous` | Refused with `400`: it is a crawl's. |

The walk runs on the run's thread. Work the connector does at once, such as the content of the books of one page,
takes the run's places, at most `data.collector.worker.threads` at a time, and each request waits at its host's gate.
The order of the stream depends on the text and the source's answers, never on the threads or the timing.

## What a walk stores

A walk writes one message for each [position](../glossary.md#position) the connector names, with the contents it
gives under its own [content keys](../glossary.md#content-key) and dc's [manifest](../glossary.md#manifest) beside
them. Which positions and keys a connector writes is in its reference.

The first run of the first text above, on a catalog of three books on `fiction` and one on `history`, wrote these
positions, in this order, with these contents:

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

dc holds a walk to the stream's guarantees ([What the stream guarantees](concepts.md#what-the-stream-guarantees)):

- Each position is written once in a pass. A position the connector asks for again in the same pass, because the
  source gave an item twice or listed a part again from its start, stores nothing. This holds also when the run
  stopped between the two.
- A later pass may write a position again. Whether it does is the connector's choice.
- The entries are written in the order the connector asked for their places.
- Nothing is written after a refused publish or a failure.

A file larger than one message of the store is written in parts, each at a position of its own after the file's,
when the connector stores it so. A download is held in a temporary file of dc's, at most
`data.collector.http.max-stream-bytes`, until its parts are written.

### Parts and the page topic

A [part](../glossary.md#part) is a piece of the connector's state that it names itself. `catalog 1` has a part for
each shelf, `shelf:fiction`, whose state is the link of the next page, or, once the shelf is read, the link to its
changes since. The connector commits the parts it changed with each batch of entries.

Beside the topic, a walk writes its records to `<topic>-pages`, all under one key, a hash of the function's name:

| Kind | When | What it holds |
|---|---|---|
| `pass` | Before the first entry of a pass. | The pass's number, and `start` for the first pass or `end` for one after a pass that ended. |
| `walk` | At each commit, after the entries of its batch. | The entries of the batch, the parts the commit changed, a hash of each position, and the parts started over. |
| `checkpoint` | Every so many `walk` records, and at the end of each pass. | Every part of the state. |
| `end` | After the last entry of a pass. | The pass. |

The first run above wrote `pass`, three `walk` records (one for each page of books), a `checkpoint` and `end`. The
content of its last `walk` record, after the shelf `history`:

```json
{"parts":{"shelf:history":{"pass":1,"hash":"fa6adf686bdca124","ended":true,"cursor":"/shelves/history/changes?since=4"}},"released":["QsFESuVfoURRtHVN8xWatQ","aYV5p-6SOiTU4t9XJkHP7g"]}
```

The part's state is the connector's own JSON: here the link the next pass asks for the changes of the shelf. Every
record falls between two batches, so the entries after the last record are the batch that was not committed when a
run stopped.

## Passes, stops and later runs

A run reads the page topic when it starts, before it sends anything:

| The page topic holds | The run |
|---|---|
| Nothing | Starts pass 1. |
| A pass that did not end | Goes on with that pass, from the parts of its last commit, and writes no position the pass wrote. |
| A pass that ended | Starts the next pass from the parts the last pass left. |
| Another walk's records | Fails before it sends anything: give the run a new topic. |

After the first run, a new version of the book `emma` came, and `spqr` was deleted. The second run started pass 2
from the links to the changes, and wrote two positions:

```text
book:fiction/emma:2  [book, content, manifest.json]
book:history/spqr:deleted:2  [book, manifest.json]
```

It asked for the list of shelves, for each shelf's changes, and for the content of `emma`, and wrote nothing it had
written before.

The key of a walk is made from the function's name, so a text that renames its connector's function needs a new
topic. A text may change the lines of the block between runs. What the connector does with that is in its reference.

A run that stops for any reason, a failure, `DELETE /tasks/<id>` or the task's limit, keeps every commit before the
stop. The next run asks the source again for the entries of the batch that was not committed, and writes only those
the pass had not written.

### Checkpoints

A run reads back the latest checkpoint and the `walk` records after it, and no record before it. So a run that starts
a new pass starts quickly however many passes the topic holds. A run that goes on with a pass that did not end also
reads every `walk` record of that pass, to find the positions the pass wrote. A checkpoint is written:

- after `data.collector.walk.checkpoint-records` `walk` records (256);
- when the commits since the last checkpoint wrote as many bytes of state as the whole state, and 1 MiB at least;
- at the end of each pass.

One record of a checkpoint holds at most `data.collector.walk.checkpoint-bytes` of state (1 MiB). A larger state
takes more records. [Checkpoints](configuration.md#checkpoints-datacollectorwalk) has the keys, and
[A connector's own keys](configuration.md#a-connectors-own-keys-datacollectorconnector) the keys a connector reads.

### A part started over

A source may refuse to go on from where a part was, such as a link to the changes that the product has forgotten. The
connector then lists the part again from its start, with a code its words declare. When the catalog had forgotten the
links of the shelf `fiction`, the log said:

```text
INFO  WalkLoop - The source of books started the part shelf:fiction over (catalog.reset)
```

and the next `walk` record named the part and the code: `"restarts":[{"part":"shelf:fiction","code":"catalog.reset"}]`.
dc writes no position again that the pass wrote, so a part listed again costs requests and writes only what is new to
the pass.

## When a walk fails

A walk fails for one of three reasons, and the run fails with it. The log has a `WARN` or `ERROR` line with the code
and the reason. The next run goes on from the last commit.

- **The source answered what the connector cannot go on from.** The connector names its own code and reason. Its
  reference lists its codes.
- **dc failed the request.** The host blocked dc, a request waited for the host's budget longer than
  `data.collector.limits.budget-wait`, an answer was too large (`response.too-large`), or the attempts ran out
  ([Being gentle with hosts](limits.md)).
- **The connector broke a rule of dc's.** A connector that breaks one is at fault, not the text.

The rules dc holds every connector to:

| Code | What the connector did |
|---|---|
| `connector.origin` | Asked for a URL its login may not go to. A second login that does not list a host the connector needs gives this too. |
| `connector.login` | Asked with a login its block does not name. |
| `connector.header` | Asked with a header that carries a credential, such as `Authorization` or `Cookie`, or one the HTTP client sets. |
| `connector.position` | Named a position that is blank or longer than the store allows. |
| `connector.batch` | Asked for more than 10,000 places before it committed. |
| `connector.part` | Named a part that is not 1 to 200 printable ASCII characters without a space or `@`. |
| `connector.state` | Committed a part's state that is not JSON or is larger than 64 KiB, or a commit larger than 1 MiB. |
| `connector.open-slot` | Ended its walk with places of the stream not done. |
| `connector.open-group` | Left work it started at once running when it ended. |
| `connector.thread` | Asked for a place, committed or started a part over on another thread than its walk's. |
| `connector.unknown-code` | Started a part over with a code its words do not declare. |

[How a run ends](specifications.md#how-a-run-ends) tells how a task's end shows in the log and in `GET /tasks`.

## The connectors there are

The server's image ships one connector, `sharepoint 1`, with its
[reference](../extensions/sharepoint.md). A deployment adds others as plug-ins
([Adding plug-ins](operations.md#adding-plug-ins)), and `GET /language` lists every feature a server has, a connector
with the kind `connector` ([The language](rest-api.md#the-language)). How to write one is in
[Writing plug-ins](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md).

## Where to read next

- [Connectors](../language/README.md#connectors): the language's rules for a connector's words.
- [Logins](logins.md): `oauth` logins, their proofs and tokens.
- [Security](security.md#a-connectors-logins-and-asks): the rules dc holds a connector's asks to.
- [Being gentle with hosts](limits.md): the limits every request of a walk waits for.
- [The engine](https://github.com/descoped/data-collector-project/blob/master/docs/developer/engine.md#a-connectors-walk): how the code runs a walk, for those who change dc.
