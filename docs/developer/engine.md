---
title: "The engine"
description: >-
  How a run works in data-collector-core: each collection mode in code, the page topic, then the shared parts from
  the compile to the HTTP client and the host limiter.
order: 7
---

# The engine

This page tells how `data-collector-core` runs a specification: first each collection mode and what it keeps to
resume, then the parts every run shares. It is for a developer who changes core. How a text becomes the model is in
[the language in code](language.md), how an application runs a worker is in [Embedding dc](embedding.md), and what a
user sees of the stream and of the host limiter is in [Key concepts](../user/concepts.md) and
[Being gentle with hosts](../user/limits.md).

Core never reads text. It takes the model of `io.descoped.dc.api.model`, checks it, compiles what a run needs of it
once, and runs it. The model is immutable, so several workers may run one model at once.

## The modes in code

Each [collection mode](../user/concepts.md#collection-modes) is a feature of the language with a package of its own
in core. A mode's run either runs the steps of a request function, or is a `StartRun`, a run that sends its own
requests and that `Functions` calls as the start of its specification.

| Mode | Its run | Its records in `<topic>-pages` | How a later run goes on |
|---|---|---|---|
| api, a list | `api.Functions` | `pass`, then `end` once its entries are counted | from the listing's records, by its key |
| api, a feed | `api.FeedLoop` | `pass`, a `page` for each complete page, `end` | at the next page of the last `page` record |
| crawl | `crawl.CrawlLoop` | a `commit` record for each batch of 16 entries | at the batch after the last commit |
| journey by requests | `journey.ApiJourneyRun` | a `journey` record after each answer | after the last request recorded |
| journey in a browser | `journey.JourneyRun` | none of its own | it runs again in every run |
| connector | `connector.WalkLoop` | `pass`, a `walk` record at each commit, `checkpoint`, `end` | from the latest checkpoint and the `walk` records after it |

The steps on a journey's answer run as a request function's do, so their listings keep their own records. The
sections below take the modes one at a time, after the page topic they all write to.

## Where the code is

All of the engine is in `io.descoped.dc.core`. Only `executor` and `certificate` are exported to every module, and
`health`, `http`, `language`, `observer`, `security` and `util` to the server only.

The run's code is split by feature, and `CoreBoundTest` holds the split by reading the sources. `engine` holds what
every feature's run shares and names no feature. A feature package (`api`, `crawl`, `journey`, `auth`, `connector`)
names no other, except `journey`, which takes from `api` (a journey by requests runs api's steps) and from `auth` (a
journey in a browser gives logins their session). `ModelEngine`, in `executor`, names every feature and puts a run
together from them. A new feature package is added to the test's table `TAKES_FROM`.

### The run and its features

The packages that make a run, from what an application calls down to the features:

| Package | Holds |
|---|---|
| `executor` | `Worker`, `WorkerBuilder`, `SpecificationCheck`, `DryRun`, `DestinationCheck`; the glue `ModelEngine`, `ModelEngineRun`, `EngineObserverEvents`, `ProcessorRegistry`, `MaskedModel`. |
| `compile` | `CompiledModel` and its steps (`ModelFeatures`, `ModelLimits`, `ModelTexts`, `ModelVariables`), `ParameterValues`, `LimitCodes`, `VariableCodes`. |
| `engine` | `TaskGroup`, `RunControl`, `StartRun`, `StreamWriter`, the slots and records, `TopicState`, `PageTopic`, `Listing`, `RequestSender`, `LoginSessions`. |
| `api` | `Functions`, `FeedLoop`, `ItemFanOut`, `Frame`, `Processes`, `Stops`, `Restarted`, `CarryChecks`. |
| `crawl` | `CrawlLoop`, `CrawlPlan`, `CrawlChecks`, `Frontier`, `CommitRecord`, `CrawlReplay`, `EarlierCrawl`, the readers of robots.txt and sitemaps. |
| `journey` | `JourneyRun`, `ApiJourneyRun`, `JourneyChecks`, `JourneyCodes`. |
| `auth` | `Logins`, `GrantSigner`, `Dpop`, `IdTokens`, `LoginCookies`, `FormEncoding`. |
| `connector` | `ConnectorProviders`, `ConnectorChecks`, `ConnectorCodes`, `WalkLoop`, `WalkSettings`, `ConnectorRefusedException`. |

### What the run uses

The packages a run calls on:

| Package | Holds |
|---|---|
| `limits` | The host limiter: `HostLimiters`, `RunLimits`, `Gate`, `Controller`, `Outcomes`, `Spending`, `Leases`, `Allotments`, `Renewals`. |
| `http` | The client: `Client`, `Request`, `Response`, `HostMappingClient`, `ObservedClient`, `AddressGuard`, `HeaderDefaults`, `HttpStatus`. |
| `document` | Bodies and documents: the body handlers, `ResponseRefusedException`, `DocumentKind`, `XmlParsers`, the token parsers of item streams. |
| `value` | `Values`, `SecretText`, `WipedText`, `ValueText`, `HiddenValues`, `FunctionProviders`, `FunctionCodes`. |
| `credential` | `CredentialStore`, `SecretPlaces`, `SigningKeys`, `HeldToken`, `TypedSecret`. |
| `query` | The languages `jq`, `xpath` and `regex`, `QueryLanguages`, `CompiledQueries`, `QueryBindings`, `QueryCodes`. |
| `signing`, `fetch` | `SignerProviders`, `RequestSigning`, `SignerCodes`; `FetcherProviders`, `FetchCodes`. |
| `language` | `LanguageFeatures`, the one language a text is read in; `ProviderReader`. |
| `observer`, `metrics` | `EngineObservers`, each observer called so that one that throws harms no other; `PrometheusEngineObserver`. |
| `content` | `ObservedContentStore`, the content store as the observers see it. |
| `security`, `certificate` | `Masking`; the certificate bundles and their `SSLContext`, `BusinessSSLResource`, `SecretManagerSSLResource`. |
| `health`, `util` | The engine's health resources; `OwnThread`, `ConfigurationMap`, `CommonUtils`. |

## The page topic

Every mode keeps what it needs to resume in `<topic>-pages`, the page topic. `PageTopic` is its one writer, called by
`StreamWriter` under its lock, so a record falls in the stream's order like an entry.

**The position.** Each record has a position of one form (`RecordPosition`), `{"layout":1,"n":..,"kind":..,"key":..}`.
It is numbered from 1, one more than the record before it, so every position is unique, and it holds no value. The
kinds are `pass`, `page`, `end`, `commit`, `walk`, `checkpoint` and `journey`.

**The mark.** Beside the position, under the content key `mark`, the record's mark holds `layout`, `kind`, `key`, the
fields of its kind, `streamAt` and `state`. `streamAt` is the record's place in the stream: `after`, the id of the
topic's last message when the run started, and `count`, the messages the run published since. `state` is the latest
summary of every key, so the last record alone tells a later run where each listing, crawl, journey or walk is.

**Reading it back.** `TopicState` holds what the worker read at its start: the page topic's last record and the
topic's last message (`ContentStore.last`). A record of another layout, a topic with messages and no record, or a mark
that is no JSON (an encrypted topic read without its key, `TopicState.unreadable`) fails the run before anything is
sent. A key's summary holds its last record's `streamAt`: a listing that goes on in its pass reads back what the topic
holds after it (`TopicState.writtenSince`), and its open page skips those positions. The read goes to the end of the
topic and keeps a hash for each position, so its cost grows with what other listings wrote after that record.

## A request function and its items

`Functions` runs the functions and their steps. A request function fetches its response through `RequestSender` and
runs its steps on it. A call reads its arguments from the document of its frame. The called function sees the
specification's parameters and its arguments, nothing else of its caller, and gives nothing back. With the task's
`debug`, each response is logged with its URL and secret values masked.

- **`items`** is `ItemFanOut`. It splits the response and counts the items, finds the positions an earlier run
  committed, reads the function's `next` values, and starts each item on a virtual thread once it has a place. Each
  item gets its `Slot` first, in the page's order. A response without items ends the stream there.
- **An item stream** (`json-items`, `xml-items`) is read from a temporary file (`TempFileBodyHandler`) twice: once to
  count and once to start, so its items are never all in memory. The file is deleted when the function's steps end.
- **`each`** runs on the thread of its frame: its steps run on each element of its split, in order.
- **`store`** directly in an item stores the item with its state under the item's slot; anywhere else under the item
  it stores its function's response.
- **`process`** calls a processor's one method, `process(Processor.Input)`, on plain values (`Processes`). Its output
  sets variables of the later steps.
- **The entry limit** (`EntryLimit`) counts one for each `items` step that runs and one for each item started that the run writes
  (an entry an earlier run wrote and this run skips counts nothing), from -1. This is one of [the odd behaviours](architecture.md#the-odd-behaviours-the-engine-keeps).

**Listings.** Every items step a run reaches is a `Listing`, of a feed or of a list, keyed by its kind and its call
path from the start function (`Frame.path`). A listing that starts a pass writes a `pass` record before its first
entry. A list writes its `end` once its entries are counted, and its slot waits behind them. How a listing starts in a
later run is in [a feed](#a-feed), since a list resumes by the same rules.

Tests: `ItemsFanOutTest`, `NestedCallPinsTest`, `NestedFetchTest`, `StorePinsTest`, `IterationLimitPinsTest`.

## A feed

A feed runs in `FeedLoop`, on the thread that runs the feed. Each page is a `Page` on a virtual thread of an
`independent()` group: a `get` of the feed's URL with the page's paging value. Its `next` is read once its items are
counted, and its `stop when` (`Stops`) after its steps.

**Read-ahead.** The next page is asked for once the last page's steps are done, it did not end the feed, and fewer
positions than the read-ahead are counted and not released. With read-ahead 0, or after a page without items, the
next page waits until the last one is complete. The places of the items, not the read-ahead, bound how much runs at
once.

**Pages complete in order.** A page is complete when its items are done, and the loop completes only the oldest page.
A complete page is kept when it has items and the entry limit did not cut it (`FeedLoop.isKept`). A kept page goes to
`<topic>-pages` as a `page` record (`Listing.page`), without its document when every entry of it was written before. A
failed page fails the feed when it is the oldest page not complete.

**A record before the next page's entries.** When the feed asks for a page before the page before it is complete, it
puts that page's record slot in the stream first (`StreamWriter.reserveRecord()`). When the page before completes, the
feed writes its mark into the slot (`StreamWriter.write`), or leaves it empty when the page is not kept, and marks the
slot done. So no entry of a page is published before the mark of the page before it, and the topic is never more than
one page past its last mark. Only the page boundary waits.

```mermaid
sequenceDiagram
    accTitle: A page's record comes before the next page's entries
    accDescr: The feed reserves the slot of page 1's record before page 2 starts, so page 2's entries are published only after page 1's mark is written.
    participant F as FeedLoop
    participant P1 as Page 1
    participant P2 as Page 2
    participant W as StreamWriter
    F->>P1: start (paging value from the mark or the start)
    P1->>W: slots of its items, in order
    P1-->>F: items counted, next read
    F->>W: reserveRecord(): the slot of page 1's record
    F->>P2: start, its slots behind the record's slot
    P1->>W: items done, released and published
    P1-->>F: complete
    F->>W: write(slot, mark of page 1, document)
    F->>W: done(slot)
    P2->>W: items done, released and published
```

**A page's mark.** A `page` record's key is a hash of the feed. Its fields are `function`, `values`, `page` and
`next`. `values` is a hash of the feed's declared parameters by name and text, without the paging value, a parameter
whose name is secret, and one a secret header reads. `page` and `next` are the paging values of the page and of the
page after it, `null` when the feed ended there; a paging value keeps its type. The specification's parameters and
headers do not count, so a new key or token does not start the feed over.

### How a listing goes on

The summary of a listing's key decides how it starts (`Listing.of`), and which positions each page skips
(`Listing.skips`):

| Summary | Same values | Other values |
|---|---|---|
| none | a new pass from the start | |
| in a pass | it goes on at `next`, or at its pass's first page; the first page skips up to its `open` entry | `REPLACES`: a new pass that skips what the pass not ended wrote |
| ended, values carried | `CARRIED`: a new pass from the carried values, which skips nothing | a new pass from the start |
| ended | a new pass that reads the last page again and skips the hashes it released | a new pass from the start |

A replacing pass reads back from the `since` of the old `pass` record every position written in that window, of other
listings too (`TopicState.writtenSince`), and skips each once. An ended pass skips its released hashes up to the last
one past `Listing.MOST_RELEASED`, 10,000 positions. The released hashes are only in the key's summary, never in a
record's own fields, so a mark holds them once. Positions are compared by equality and page order only, never sorted.

A skipped entry holds its slot and makes no request: `ItemFanOut` takes its position (`TopicState.take`), counts it for
the entry limit, and marks its slot skipped (`Slot.skipped`). An entry whose steps reach a listing of their own (a
call to a feed, `Functions.reachesListing`) still runs its steps, so that listing's records go on; the writer discards
its content.

### Carried values and a restart

**Carried values.** `Functions` reads a feed's `carry` queries on the page where its pass ends, before the page's
steps are told done. One that finds nothing fails the run (`carry.missing`), and so does one longer than 64 KiB
(`Functions.MOST_CARRIED`, `carry.too-long`). `Listing.end` writes them in the `end` record as `carry`. `FeedLoop` puts
each carried parameter in the feed's variables, but one the task gave (`Setup.given`), and a carried paging value is
the first page.

**A carried time.** A feed that carries `started` gives its pass the time of the worker's clock (`Listing.starts`), and
the pass keeps it while it goes on. `PageTopic` writes `passAt` in the summary of such a pass: where it started in the
page topic. A pass from a carried time with an overlap reads the page topic back from there
(`TopicState.releasedSince`), to the key's next `pass` record, and skips each position that key's `page` records
released, once (`Listing.overlaps`). The pass keeps that place in every record but its end (`overlap`), so it reads
them back the same way when it goes on in a later run, and so does a pass that starts over from its start.
`FunctionShape` checks the pattern and the zone.

**Starting over.** A feed with a `restart when status` line marks the first request of a pass from an earlier pass
restartable (`Listing.fromEarlierPass`): its start's, when it asks for its first page (a pass from a carried
parameter), else its first page's. `Functions` sends it accepting the restart statuses and throws `Restarted` on
one of them, before the page's steps. `FeedLoop` makes the new pass (`Listing.restart`, its `pass` record with the
`status`): from the pass's start (`Listing.passStart`) with its carried values, or from the feed's start. It skips what
the refused pass wrote, and its first page is not restartable, so a second refusal fails the run.

Tests: `DurableStreamTest`, `ResumePageOrderTest`, `PageMarkPinsTest`, `CommittedPositionsPinsTest`,
`ListingResumeTest` (every hand-over between listings), `CarryTest`, `RestartTest`, `engine/TopicStateTest`,
`PaginationPinsTest`, `ConcurrencyPinsTest`, and `GeneratedCasesTest`: 400 made-up specifications held to the stream's
guarantees and 200 made-up listings held to `ListingOracle` ([test tiers](build.md#test-tiers)).

## The crawl

A crawl is the start function of its specification, and its run is `CrawlLoop`, made in `ModelEngine.parts` from a
`CrawlPlan`. The plan fills the crawl's values from the parameters, puts each URL in canonical form (`CanonicalUrl`),
and builds the `Scope` and the fingerprint. Before anything is sent it refuses a value out of scope, `pages at most`
above `data.collector.crawl.max-pages`, and `robots allow` on a host not in
`data.collector.crawl.robots-override-hosts`. A host of the scope the text says nothing of has the limits of
`data.collector.limits.crawl-default.*`.

1. **The start.** A page topic whose last record is this crawl's (its id and fingerprint) is replayed from its first
   record by `CrawlReplay`. One of another crawl, or a topic with messages and no commit record, fails the run.
2. **robots.txt** of each origin of the scope is read (`RobotsTxt`, RFC 9309) through the limiter and kept in
   `RobotsRules`. One that cannot be read fails the run unless the override bypasses its origin. A `crawl-delay` above
   `data.collector.crawl.max-crawl-delay` fails it; a shorter one is a cap of the host.
3. **Seeding.** The [frontier](../glossary.md#frontier) starts with the crawl's URL, then the sitemaps' entries
   (`SitemapSeed`, `SitemapReader`) that are in scope, allowed and not seen. Each 16,384 appends are a commit record
   (`CommitRecord.MOST_APPENDS`), the last one `seeded`.
4. **Batches.** `Frontier.cut` cuts the frontier into batches of 16 by a rule of its size alone, so a run and a
   resumed run cut the same batches whatever the timing. An entry starts when its batch is cut and a place is free. A
   batch whose every entry is released commits: its `CommitRecord` goes to `<topic>-pages` under a `CrawlMark`, and
   the entries of the next batch follow.
5. **Links.** The links of an HTML page (`HtmlLinks`) pass the filters that need no frontier as soon as the page is
   read (`LinkFilter`). The rest get their fate in the frontier's order when the entry is released
   (`CrawlLoop.decided`), and a link that passes is appended at its batch's commit. So the frontier, its batches and
   the stream are a function of the text and the site alone.
6. **Each entry** is a `GET` sent by `RequestSender`, every redirect held to the scope and robots. With `fetch with`, a
   `HEAD` through `http` comes first, and HTML, a `405` or a `501` is fetched again through the fetcher. The run fails
   at the `data.collector.crawl.failures-in-a-row`th failed entry in a row.

**Resume.** A resumed run starts at the batch after the last commit. When the topic's last position is in that batch,
its entries up to it are fetched again and not written (`TopicState.committedInFirstBatch`). The task's `limit` counts
entries started, and the batch it cut does not commit.

**A recrawl** is a run given an earlier crawl's topic (`previous`). Before anything is sent, `EarlierCrawl` reads the
earlier topics with `ContentStore.read`: each entry's validators and document, and the page's links in a temporary
file encrypted with a key in memory. An entry with the same SHA-256, a `304` to conditions sent to the URL that gave
them, or the same sitemap `lastmod` within `revisit after`, writes `unchanged` without the document. A page a fetcher
renders gets no conditions; it is rendered again and compared by its bytes.

**A crawl a journey logs in for.** `CrawlChecks` allows one function beside a crawl: a journey in a browser, the start,
whose session is the crawl's login (`auth <name> from journey`). `Functions` runs the journey first in every run, a
resume too, then the crawl. The crawl's fingerprint counts the login's name (`Fingerprint`). A crawl with a login and a
fetcher is refused (`fetch.credentials`), since a fetcher's own requests cannot carry a credential.

How a user writes a crawl is in [Crawling a site](../user/crawling.md), and its words in [crawl](../language/crawl.md).

Tests: `CrawlRunTest`, `CrawlLinksTest`, `CrawlRecrawlTest`, `CrawlDryRunTest`, `crawl/FrontierTest`,
`crawl/CrawlRecordsTest`, `crawl/EarlierCrawlTest`, `crawl/RobotsTxtTest`, `crawl/SitemapReaderTest`,
`SiteCrawlGoldenRunTest` (1, 4 and 16 threads, resumed at five places), the 200 made-up crawls of `GeneratedCasesTest`
held to `CrawlOracle`, and in the integration tests `CrawlFetcherTest` and `JourneyCrawlTest`.

## Journeys

A journey is the start of its specification. Its words are in [journey](../language/journey.md), and how to use one
is in [Walking a journey](../user/journeys.md).

### A journey in a browser

`JourneyRun` runs it. `JourneyRun.of`, in `ModelEngine.parts`, refuses the run before anything is sent when a URL the
browser opens or waits for has no origin in `data.collector.journey.allowed-origins` (`journey.origin-not-allowed`), or
when a journey that gives a login its session or types a secret has no content encryption keys
(`journey.not-encrypted`).

The fetcher opens a `Session`. Every step runs on one thread of the journey's own under dc's deadline: the opening under
twice the attempt time, a `wait for` under its bound, the others under the attempt time. A step past its deadline fails
the run (`journey.timeout`). A `type` reads its secret into guarded memory on that thread (`TypedSecret`), wiped when
the step ends.

The page the browser ends on is the journey's response, and the steps on it run as a request function's do. The
cookies of each `auth x from journey` go to that login (`Logins.journeyEnded`); a login left with none fails the run
(`journey.no-session`). The session is closed once the page and the cookies are read. A login from a journey never runs
again: when its session ends, the request and the run fail with `login.expired`. A dry run refuses a journey.

### A journey by requests

`ApiJourneyRun` runs a journey by requests on the run's thread, its requests one at a time in order. Each is made a
model `Request` (`JourneyRequest.asRequest`) and sent by `RequestSender.sendForJourney` as a request function's is,
through the source's headers and signer, the login, the gate, the guard and the redirects. Its variables are the
specification's parameters and the `next` values of the requests before it.

A request with a `wait for` is sent again, sleeping its `every`, until its answer's two values compare as the sign
says (`Stops.compare`). When the next look would start past `up to`, the run fails with `journey.timeout`. Each look
passes the limiter. The last answer is the journey's response, and `StartRun.values()` gives the steps on it the
journey's values.

**Its records** are of the kind `journey`, under the key `MarkValues.key("journey", id)`. One is written after each
answer is read and before the next request is sent (`step`, `values`, `from`). The last request's is the hand-over:
its answer goes beside it under the content key `answer`, with no header sent and only the answer's `etag`,
`last-modified` and `content-encoding`. Once the steps are done the journey writes `ended`, unless the task's limit was
reached.

**A later run** with the same values and not `ended` goes on after the last step. After the hand-over it sends nothing
and gives the kept answer, read back with its manifest (`TopicState.Kept`). Otherwise it starts a new pass.

**A restart.** `restart when status` adds its statuses to the first request a resumed run sends
(`Functions.restarting`). Such an answer writes a record `from` `restart` and sends the requests again from the first.
After the hand-over the first request of the steps takes the statuses instead (`StartRun.afterHandOver()`), and its
refusal throws `JourneyRestarted`, which `Functions.journey` turns into `StartRun.restart`.

Tests: `journey/JourneyChecksTest`, `ApiJourneyTest`, `ApiJourneyResumeTest`; in the integration tests `JourneyRunTest`,
against `ScriptedChromium` from the browser plug-in's test jar; `ChromiumTest` in the browser plug-in, behind Squid.

## A connector's walk

A connector's function is the one function of its specification, and its run is `WalkLoop`, made in
`ModelEngine.parts` with the provider and the codes of its words. The walk (`ConnectorProvider.walk`) runs on the
run's thread, and `WalkLoop` is its `WalkContext` ([a connector's run](plugins.md#a-connectors-run)).

### What a walk asks

The walk asks with `send(ask)`, or with `download(ask)` for a body that goes to a temporary file. `WalkLoop` makes a
model `Request` for each ask, whose URL and header values are names the request fills (`${url}`, `${h0}`), so no value
of the walk is read as a template. A text `fill` gave from a setting or a call is a piece of the URL of its own,
masked as a request function's secret parts are, and its header goes to no other origin on a redirect.

`RequestSender.sendForConnector` sends it as any request of `api`: the source's headers and signer, the gate and the
budget, the guard, the redirects and the most of a body. Its login decides where it may go (`connector.origin`):

- **No login, or the block's:** a path (`/...`) after the source's URL; an absolute URL to the source's origin or one
  the login lists with `for`.
- **Another login** (`Ask.withLogin`, one of `Connector.logins()`): only to the origins it lists, never to the
  source's (`Origins.ofItsOwnOnly`). A login the block does not name is refused (`connector.login`).

The walk gets every `2xx`, the `304`, and every `4xx` but `429`, and but `401` when the ask has a login. A busy or
failing source is dc's to wait for, and a `401` renews the ask's login alone. The most of a body is
`data.collector.http.max-body-bytes`, never more than the content store takes in one message less 64 KiB.

### The records of a walk

A walk's records are under one key, the hash of `walk` and the function's id:

| Kind | When | What it holds |
|---|---|---|
| `pass` | before the first entry of a new pass | the connector, the pass's number, and `from` `start` or `end` |
| `walk` | at each commit, after the batch's entries | the parts the commit changed, the hashes of the batch's positions, the parts restarted |
| `checkpoint` | every 256 walk records, when the commits wrote as much as the state, and at a pass's end | every part, over as many records as 1 MiB each needs |
| `end` | after the last entry of a pass | its mark |

`data.collector.walk.checkpoint-records` and `data.collector.walk.checkpoint-bytes` set the 256 and the 1 MiB
(`WalkSettings`). Every record falls between two batches, so the entries after the last record are the batch not
committed. The summary of the key holds the pass, whether it ended, the page topic's last record before the pass
(`passAfter`), and where the latest checkpoint starts.

**A run starts** from the latest checkpoint and the `walk` records after it (`StreamWriter.readPages`), so it reads at
most one checkpoint. A pass that ended starts the next pass. One that did not goes on, and reads back the hashes the
pass wrote, from `passAfter`, and the positions of the batch not committed.

**Each position once in a pass.** The run keeps the hash of every position the walk asked for in the pass. A place at a
position asked for before in this run is `StreamSlot.repeated()`: it stores nothing and is no entry of the limit. A
place at a position an earlier run wrote is a place as it was then, and the writer discards it in place of publishing
it again (`TopicState.commit`). So a resumed walk asks again for what followed it, and the topic holds the position
once. A restart (`restarted(part, code)`) needs nothing more.

### The rules of a walk

Each call of the walk is held to the rules of `ConnectorRefusedException`. A call that breaks one throws it with its
code and fails the run:

| Code | What is refused |
|---|---|
| `connector.header` | a header that carries a credential, that dc or the client sets, or that the configuration masks |
| `connector.position` | a blank position, or one the store cannot hold |
| `connector.batch` | more than 10,000 places in a batch (`MOST_IN_BATCH`) |
| `connector.part` | a part's key that is not 1 to 200 printable ASCII characters without a space or `@` |
| `connector.state` | a part's state over 64 KiB of JSON, or a commit's changes over 1 MiB |
| `connector.open-slot` | a walk that ends with a place not done |
| `connector.open-group` | a group of work the walk or a piece left open |
| `connector.thread` | a place, a commit or a restart on another thread than the walk's |
| `connector.unknown-code` | a restart with a code the connector's words do not declare |

The walk's work at once (`WalkTasks`) runs in a `TaskGroup` of its own. Each piece takes a place of the run on its own
thread once it starts, bound to the scoped value `IN_TASK` so that work it forks takes no second place. A group left
open is closed when its owner ends, the latest first. The task's `limit` ends the walk without the end of its pass. The
first refusal, or the limit, is the walk's stop: every call after it throws it again, and the run ends with it before
another record is written.

Tests: `connector/ConnectorChecksTest`; in the integration tests `ConnectorRunTest` (with `catalog 1` and the probe of
`ProbeConnector`), `ConnectorLoginsTest` and the 200 made-up walks of `GeneratedWalksTest`, held to `WalkOracle`.

## The compile

`CompiledModel.compile(model, parameters)` is the check of a specification and the compile of what a run needs.
`SpecificationCheck.of(model)`, or `of(model, parameters)`, is its public entry, and `WorkerBuilder.build()` runs the
same check. The compile is a pure function of the model and the installed providers. It builds no worker, opens no
topic, sends nothing and loads no class by a name of the model.

It has five steps. A step runs only when the steps before it found no error, and the warnings of an earlier step come
first.

| Step | Classes | Codes |
|---|---|---|
| 1. Conformance | `ModelFeatures` | `spec.*` (`SpecCodes`, in `dsl`) |
| 2. The checks | `ModelChecks` (the API), `CrawlChecks`, `CarryChecks`, `JourneyChecks`, `ConnectorChecks` | `check.*`, `auth.*`, `limits.*`, `crawl.*`, `journey.*`, `connector.*` |
| 3. dc's limits | `ModelLimits` | `lower.*` (`LimitCodes`) |
| 4. Texts and queries | `ModelTexts`, into a `TextTable` | `query.*`, `function.*`, `signer.*`, `fetch.*` |
| 5. Names a run reads | `ModelVariables` | `variable.*` (`VariableCodes`) |

- **Conformance** holds each feature of the `uses` line to one dc has, in a version it reads, and asks for the feature
  of each word used.
- **The checks** hold that the records fit together: calls, logins, steps, origins, a crawl's scope, what a feed
  carries, a journey, and a connector's lines against its words and its own check.
- **dc's limits** find what the engine cannot run although the records fit, such as a body on a `get` or a retry on a
  request that is not a `get`. Every function and login is looked at, reached or not.
- **Texts and queries** compile each query by its language into `CompiledQueries`, and look each call, `signed by`
  and `fetch with` up among the providers.
- **Names** hold that every name a value reads is one its place sees. A function sees the specification's parameters
  and its own, a feed's page its paging value, an item its `key` and `var` lines. Nothing comes from a caller, so each
  function is checked once, on its own.

A crawl's or a journey's value that a parameter fills is checked when its run starts, with the same codes
(`CrawlPlan.of`, `JourneyRun.of`). Every `Diagnostic` has an address in the model (`StepAddress`) and a field, and a
message names ids, kinds and fields, never a value. Each code as an author meets it is in the language's documents.

`CompiledQueries` is the table a run reads its queries from. A query it does not hold is compiled when asked for and
counted (`misses()`), and every engine test and golden run asserts the count is 0, so a query the compile does not
reach is a defect of the compile.

Tests: `executor/SpecificationCheckTest`, `compile/ModelFeaturesTest`, `compile/ModelLimitsTest`,
`compile/ModelVariablesTest`, `compile/TextTableTest`, `query/CompiledQueriesTest`, and the checks' tests of each
feature.

## The worker

`Worker.newBuilder().specification(model)` gives a `WorkerBuilder`. Its `build()`:

1. Runs `SpecificationCheck.of(model, parameters)`; an error throws `PlanException` with the diagnostics.
2. Resolves each processor a `process` step names (`ProcessorRegistry`); a name it cannot find fails with
   `UnresolvedNameException`.
3. Makes the client: its HTTP version and timeouts, the certificate bundle's `SSLContext`, `HostMappingClient` when
   `data.collector.http.host-mapping` is set, all wrapped in `ObservedClient`; and the `AddressGuard`, limited by a
   `DestinationCheck` when it has one.
4. Makes the `CredentialStore` and the run's `Values`, reads the parameters' values and the topic, and checks a
   `previous` topic.
5. Takes the content store given, or opens the one `data.collector.content.store` names (`discarding` when unset).
6. Reads the task settings and picks the registry of host limiters (`HostLimiters.shared()` with
   `shareHostLimits()`), and hands it all to `ModelEngineRun`.

`Worker.run()` runs on the calling thread, and `runAsync()` on a platform thread of its own, `dc-worker-<id>`. A run:

1. Tells the observers it starts.
2. Opens the producers of the topic and of `<topic>-pages`, where every listing, crawl, walk and journey keeps its
   records. The producers come first, so the store's last message of each is exact, also after a crash.
3. Reads what earlier runs committed (`TopicState.read`).
4. Runs the engine, which returns when nothing of the run runs.
5. Sets the `WorkerStatus` (`COMPLETED`, `CANCELED` on a `TerminationException`, else `FAILED`), tells the observers,
   closes the client and the credentials, discards what was not published, and closes the topics and a store it made.
   A failure here is added to the run's failure, never hides it.

`Worker.terminate()` stops the run. `Worker.services()` is package-private; a test reads a service through
`WorkerInternals`.

Tests: `executor/WorkerTest`, `executor/ModelWorkerBuildTest`, `WorkerPageTopicTest`, `RunEndPinsTest`,
`TaskDefaultsTest`, `BackgroundRunTest`.

## The engine and its threads

`ModelEngine.run()` opens a `TaskGroup.failFast()` and forks two tasks: the run's work and `RunControl.awaitStop`. The
work builds the parts of the run, checks that every secret, signing key and login credential is bound as the operator
allows, holds the run's refresh tokens, and runs the start function. The parts are made in an order that refuses a run
before it joins a host: the host rules, the crawl plan, the origins, the logins, the writer, the fetchers, the journey,
the run's limits, then the request sender and a `CrawlLoop` or `WalkLoop`.

| Class | Does |
|---|---|
| `TaskGroup` | The one class that names `StructuredTaskScope`. `close()` cancels what still runs and waits; `failFast()` cancels at the first failure. |
| `RunControl` | The stop. Every thread asks `check()` before each step and write, so after `stop()` nothing starts or is written. |
| `Places` | The most items at once, `data.collector.worker.threads` (the processors plus two). A page takes none, an item one. |
| `OwnThread` | A platform daemon thread for long work. Main code never uses the JVM's common pool for it. |
| `EngineEvents` | What the engine tells as plain values: pages, positions, items, attempts, and the limiter's changes. URLs masked. |

The run starts no platform thread of its own. Pages and items run on virtual threads of groups under the run's, so a
stop or a failure cancels everything. What an item calls runs under its place, so a run cannot lock itself up, even
with one place. A stopped run ends with the stop's failure; a failure of its own is kept suppressed under it.
`EngineObserverEvents` passes every event to the engine observers with the worker's id.

Tests: `engine/TaskGroupTest`, `StopPinsTest`, `ConcurrencyPinsTest`, `EngineEventsPinsTest`,
`EngineObserverMetricsTest`, `ThrowingObserverTest`.

## The one writer of the stream

`StreamWriter` is the only part of the engine that calls a method of the content store that writes.

1. Each item has a `Slot`, made in the order its page gives the items, and pages in the order they come.
2. What an item stores is buffered at its position at once. The item is done when its steps are.
3. A slot is released when it and every slot before it are done, so the stream is in the source's order whatever
   order the items end in. The slots released together go in one `publish`. A slot that stored nothing holds nothing
   back, and a committed position is discarded in place of published.
4. Once a publish is refused, nothing more is released, and every later item fails. The topic ends before the refused
   positions, never with a gap.
5. A record of the page topic is a `RecordSlot` in the same queue: written after every slot before it, holding back
   every slot after it until it is done.

When the run ends, whatever its status, the worker calls `ContentStore.discard(topic)`, so a later run never
publishes content of an earlier one.

Tests: `DurableStreamTest.thatNothingIsPublishedAfterARefusedPublish`, `LeftBehindPinsTest`, `RunPinsTest`.

## Values and secrets

`Values` holds the rules of a [value](../glossary.md#value) in one place. Nothing in a value runs as code.

| A value | Gives |
|---|---|
| A template | Its text with each `${name}` and `${provider.function(...)}` filled in; a `null` fails the step, naming the field. |
| A literal | Its `Long` or `Boolean`. |
| A setting | The key `data.collector.settings.<name>`, as text; no other key can be read. |
| A secret | A `SecretText`, filled in only where a request's text is made (`fill`, `fillBytes`), never in the stream or a log. |
| A call | What a function of a `FunctionProvider` gives; one that throws fails the step with the class, never the message. |

`fill` tells the name of each secret it reads, and `RequestSender` checks the request against the origins each one is
bound to (`CredentialStore.requireBound`) before it is sent. A secret is read into guarded memory and appended to a
`WipedText`, an array of dc's own wiped when outgrown and when closed.

`Secrets` decides which names a specification makes secret by what they hold: every header a login gives, a parameter
whose default reads a setting, a secret or a call, a header that reads one, and every header a signer adds. Its
`Masking` is what a manifest, a log, a message, health and a dry run mask with. Where each secret lives on the heap is
[Secrets in memory](architecture.md#secrets-in-memory); what the operator binds is in
[Security](../user/security.md).

Tests: `value/ValuesTest`, `value/WipedTextTest`, `TemplateNullTest`, `SecretOriginsTest`, `UrlSecretsTest`,
`UnsendableSecretsTest`, `MaskingPinsTest`, `SecretsWipedTest`.

## Logins

`Logins`, in `auth`, runs the logins of a run. It implements `LoginSessions`, the one thing the request sender asks of
the logins: `session(id, sender)`, `renew(id, stale, sender)` after a `401`, and `renews()`, false in a dry run. A
`Session` gives its headers, the secrets they read, its `Cookie` header for a URL, and for `bind dpop` a proof for each
attempt. What each kind of login does for its author is in [Logins](../user/logins.md).

- **When.** A login runs before the first request that uses it, one at a time under its own lock. It runs again when
  less of its life is left than a tenth of it or 30 seconds (`MARGIN`), whichever is less. A `401` renews it only when
  the session is still the one the refused request was sent with; a second `401` fails.
- **By requests.** Its requests go through `RequestSender` with their own lines alone, each seeing the `next` values
  of those before. `LoginCookies` keeps its cookies. An answer is held to 1 MiB.
- **`oauth`.** The issuer's metadata is read once (RFC 8414, then OpenID discovery on a `404` or `410`). The token
  request goes through `RequestSender.sendForOAuth`: at most 3 attempts, each grant signed anew by `GrantSigner`.
  Each credential must be bound to its issuer (`requireBoundCredentials`) before anything is sent.
- **Refresh tokens.** A run holds the names of its refresh tokens (`holdRefreshTokens`), so a second task on one is
  refused. On a shared store each renewal takes a lock there (`Renewals`, `HOLD` 2 minutes, renewed every third). A
  rotated token is written back as soon as the token endpoint answers 2xx with JSON. A refresh waits at most
  `LONGEST_WAIT`, 15 seconds.
- **The authorization code grant** runs through a journey: `authorize` pushes the request (PAR), `authorized` checks
  the redirect and exchanges the code once, and `IdTokens` checks the ID token. Its refresh token stays in a
  `HeldToken`, never written back.
- **`bind dpop`** is `Dpop`, an ES256 key in memory for the run. **`bind tls`** uses the certificate the token is bound
  to. **`profile fapi 2`** is checked on every answer of the issuer (`Response.tlsProtocol()`).

Tests: `LoginTest`, `OAuthClientTest`, `OAuthBoundTest`, `JwtGrantPinsTest`, `auth/GrantSignerTest`, `auth/DpopTest`,
`auth/LoginCookiesTest`, `auth/FormEncodingTest`, `limits/RenewalsTest`.

## One request

`RequestSender` sends every request of a run through one path: `send` for a request function and a feed's page,
`sendForLogin` and `sendForOAuth` for a login, `sendForCrawl`, `sendForJourney` and `sendForConnector`.

- **Headers**, in this order: the source's (or the worker's), the login's, the request's own, those dc adds where none
  is set, then the signer's.
- **Where credentials go** is `Origins`: the source's headers and signer to the source's origin, a login's to its
  origins. A request with a login to any other origin fails before it is sent.
- **Attempts.** A failed attempt is tried again up to `data.collector.http.attempts`, and `retry while` sends again
  while its status lasts. A busy answer waits for the host's pause or backs off with full jitter. Every retry needs the
  host's retry budget.
- **Each attempt** takes a place at its host's gate (`RunLimits.enter`) and gives it back when its answer is in
  (`Pass.close()`). Its answer is told to the limiter whatever `accept` makes of it.
- **Redirects.** dc follows `301`, `302`, `303`, `307` and `308` itself, one hop at a time. Each hop takes a place at
  its own host's gate, passes the `AddressGuard`, and carries only what may go to its origin. A hop past
  `data.collector.http.redirects.max`, a loop, `https` to `http`, or a secret where it may not go fails
  (`redirect.*`).
- **The URL kept.** A final URL at another origin than the request's is stored and shown by its origin alone
  (`RequestSender.Prepared.stored` and `.shown`), but a crawl keeps it whole (`Prepared.crawling`).
  `Fetched.finalUrl` keeps it whole in memory, for a login's cookies and a crawl's canonical URL.
- **Conditions** of a recrawl (`RequestSender.Conditions`) go only to the URL that gave them.

What a redirect may carry, as an operator sees it, is in [Security](../user/security.md#redirects-and-credentials).

Tests: `RedirectsTest`, `RetryWhileTest`, `PolitenessTest`, `RequestStatusPinsTest`, `RequestPinsTest`,
`RequestBodyPinsTest`, `CredentialOriginsTest`, `SpecificationHeadersTest`, `SigningPinsTest`.

## The HTTP client

The client is `http`, dc's own fetcher and not part of the plug-in API. `HttpClientDelegate` wraps
`java.net.http.HttpClient`, HTTP/2 by default, with `followRedirects(NEVER)`. A worker makes its own client and closes
it when the run ends, which aborts what is in flight. `HostMappingClient` sends a request for one origin to another base
URL (`data.collector.http.host-mapping`), and `ObservedClient` tells the observers of each request.

**The address guard.** `AddressGuard` refuses, after name resolution, a loopback, link-local, private, shared,
unspecified, multicast, broadcast or metadata address for every host the text does not write, on every hop. A host the
text writes passes, except a metadata address. A host that is a number not in canonical IPv4 form is refused always.

`data.collector.http.allowed-addresses` lets the operator's ranges through, and `limitedTo` adds an embedding
application's `DestinationCheck`. A fetcher's own request is checked by `FetcherContext.mayReach`, answered with the
same guard (`ModelEngine.reachable`). The resolver is a package-private seam of the builder, never public. The JDK
resolves the name again when it connects, so DNS rebinding is a risk the guard does not remove.

**Bodies.** Every body of `http` goes through a `DecodingBodyHandler`, which decodes `gzip` or `deflate` as it arrives
and counts the decoded bytes: `data.collector.http.max-body-bytes` in memory, `data.collector.http.max-stream-bytes`
for an item stream's file, 1 MiB for a login's answer. A body over the most, or another coding, fails the request with
a `ResponseRefusedException` (`response.too-large`, `response.coding`), never tried again. A plug-in fetcher decodes
for itself.

**The kind of a document.** `DocumentKind` decides it from the `Content-Type`, and from the first bytes only when that
is missing or `application/octet-stream`; the URL never decides. The kind, the size, the SHA-256 and the validators go
to the manifest. The headers dc adds where the text sets none are in [api](../language/api.md).

Tests: `http/AddressGuardTest`, `AddressGuardRunTest`, `DestinationCheckTest`, `http/HostMappingClientTest`,
`http/HttpClientDelegateTest`, `document/DocumentKindTest`, `document/MemoryBodyHandlerTest`, `DefaultHeadersTest`.

## Fetchers

A request with `fetch with` goes through the fetcher of a provider (`FetcherProviders`). `RunFetchers` opens each one
the first time a request of the run uses it, with the run's `FetcherContext`, and closes it when the run ends. A
fetcher that cannot be opened fails every request through it. A fetcher gets the request's method, URL, body, options
and own headers only: no source header, login or signer, and a request that needs one is refused in the compile
(`fetch.credentials`). Each attempt runs on a virtual thread of its own and is cancelled at the request timeout.

**A fetcher's own requests.** `FetcherContext.admit` is the host limiter for the requests a fetcher makes of its own,
such as a page's scripts. `FetcherAdmission` answers it with `RunLimits.enterOwn`:

- **To the page's host,** it runs under the place the page's attempt holds, in a line of its own at the gate, so it
  never waits for its own page's place.
- **To another host,** it takes a place there.
- **Either** counts against the spacing, the budgets, a pause and a block, and waits at most the time it is given.

A refusal is an `AdmissionRefusedException`: `BLOCKED`, `BUDGET_SPENT` or `LATE`. An admitted request gives its place
back once, with `answered(status, headers, body)`, read as dc's own answer but for its size and `Accept`, `failed()` or
`close()`. It is never tried again. How a fetcher is written is in [Writing a plug-in](plugins.md).

Tests: `fetch/HttpFetcherContractTest`, `BrowserLimitsTest` in the integration tests, and the browser plug-in's
`PageRequestsAdmittedTest`.

## The host limiter

Every attempt of every request, to any host, takes a place at the `Gate` of its host before it is sent. A dry run
takes none (`RunLimits.NONE`). The key is the host's name in lower case; the scheme and the port make no other host.
What the limiter does, as a text's author and an operator see it, is in [Being gentle with hosts](../user/limits.md):
caps, budgets and costs, busy and blocked answers, and how several servers share. This section is the classes.

```mermaid
flowchart TB
    accTitle: An attempt at the gate of its host
    accDescr: An attempt enters the gate, waits until it may start or fails on a block, is sent, and its answer is read as an outcome that the controller turns into a decision for the gate.
    attempt["an attempt"] --> enter["RunLimits.enter"]
    enter --> gate{"Gate: may it start?"}
    gate -- "a block holds" --> blocked["HostBlockedException"]
    gate -- "not yet" --> wait["waits on its virtual thread"]
    wait --> gate
    gate -- yes --> send["sent; its answer read"]
    send --> outcome["Outcomes: an Outcome"]
    outcome --> controller["Controller.onSample"]
    controller --> decision["Decision: L, spacing, pause, block"]
    decision --> gate
    send --> close["Pass.close: the place given back"]
```

| Class | Responsible for |
|---|---|
| `HostLimiters` | The registry: one gate per host, shared by every run on it; clears a block (`clearBlock`) and keeps the store. |
| `RunLimits` | The limiter as one run sees it: it joins a host's gate with its `HostRules` and leaves every gate when it ends. |
| `HostRules`, `Caps`, `Signals` | What a text's `limits` blocks say of a host; `ModelEngine.rules` fills them in when the run starts. |
| `Gate` | The one concurrent part: fair, one lock, every wait ends on its interrupt; a place held is never taken back. |
| `Outcomes`, `Outcome` | The one place that reads an answer for the limiter: `OK`, `BUSY`, `BUSY_TOLD`, `REFUSED`, `BLOCKED`, `OTHER`. |
| `Controller`, `Decision` | A pure state machine for one host, given the time as a value; each `Sample` gives a `Decision` within the caps. |
| `Spending`, `UnitWindow` | The budgets of one host, pure as the controller; `earliest` says when an attempt of a cost may start. |
| `BudgetHeaders` | The numbers a budget's lines read from an answer's headers (RFC 9651 structured lists among them). |
| `Defaults` | Every constant of the controller, each with its source. |

**How they fit.** The gate lets the first in line start when fewer than L are in flight, its start time has come, and
no pause or block holds. The caps are those of the runs on the host now: the lowest at once and the longest spacing.
After each answer, `Outcomes` reads it, the controller decides, and the gate applies the decision. On a host with a
budget the gate also asks `Spending`, and the cost is the first cost line of the run's text that holds for the request
(`HostRules.cost`), else 1. A wait past `data.collector.limits.budget-wait` fails with a `HostBudgetSpentException`.

**Blocks and runs.** While a block holds, every attempt to the host fails at once with a `HostBlockedException`. A run
that met `data.collector.limits.blocks-per-run` blocks has ended its work on the host. What a gate decides is told
through the run whose answer made it (`HostEvents`, mapped by `ModelEngine.LimitEvents`), and each window that ends is
told once as a `LimitWindow`.

**What it keeps.** What the limiter learned of a host, and a block in force, are kept in a `HostStateStore`
(`io.descoped.dc.api.limits`, in the form `HostStateForm`). `MemoryHostStateStore` is the default, and the server gives
its own. The registry reads a host's state before it makes the gate (`Controller.restored`), and writes at once on a
block and a clear, else at most once a minute. No call of the store is made under the registry's lock or on the way of
an attempt's start, and a store that fails leaves the limiter in memory.

**Several instances.** A store that says it is `shared()` makes the registry one instance of many:

- **`Leases`** divides a host's budget among the instances, a pure function applied by the store in one atomic step
  (`HostStateStore.update`). `Sharing` keys it by host and egress.
- **The renewer**, the daemon thread `dc-host-leases`, renews each gate's lease; a gate applies its `Share` as a cap,
  and falls to `Share.fallback`, one at once, while the store cannot be reached.
- **`Allotments`** shares a host's units, one count per host under the key `units <host>`. Each lease carries an
  `Allotment` of each budget, and `Spending` spends within it.
- **`GET /limits`** reads each host's units key once (`HostStateStore.read`), which changes nothing.

How the units are divided, and the source's own count of what is `left`, are in
[Several servers on one store](../user/limits.md#several-servers-on-one-store).

Tests: `limits/ControllerTest`, `limits/ControllerPropertyTest`, `limits/ControllerConvergenceTest`,
`limits/GateTest`, `limits/OutcomesTest`, `limits/HostStateKeptTest`, `limits/LeasesTest`, `limits/SharedHostsTest`,
`limits/AllotmentsTest`, `limits/SharedBudgetsTest`, `limits/SpendingCasesTest` (made-up cases held to an oracle),
`HostLimiterTest`, `PolitenessTest`, `LimitPinsTest`, `HostStateFromTextTest`.

## The dry run

`DryRun` tries one request function, one page of a feed, or one entry of a crawl against a saved response, with
nothing sent and nothing stored. Its Java API is in [Embedding dc](embedding.md#a-dry-run-of-one-page). It checks the
model as a worker does, then calls `ModelEngine.rehearse(function, arguments)`, which builds the run's parts with a
`Rehearsal` and runs the one function under a `Page` no feed reads. Its client is a `DryRunClient`, which answers the
function's own request with the saved response once, and its store a `DryRunStore`.

The `Rehearsal` is the engine's one seam for a dry run, `null` in a run:

- `Functions` tells it each `call`, with the request the function would send first, and does not run the function.
- `Logins` runs no login; a request with one is made with each header of its login as `****`.
- `RequestSender` tells it each request's URL, masked, and the headers dc would add. It calls no signer and no fetcher,
  and tells a saved redirect by its origin.
- `ModelEngine` gives it the host rules as filled in (`Rehearsal.hostRules`) and makes no `RunLimits`.

A dry run refuses (`DryRunRefusedException`) what it cannot try alone: a function the specification does not have, a
missing or unknown argument, a feed whose start lacks its paging value, a `process` step, a saved status its
`retry while` would send again, a journey and a connector. A crawl takes only `url` and `depth`, and reads no
`robots.txt` (`CrawlLoop.rehearse`).

Tests: `DryRunTest`, `CrawlDryRunTest`, `RedirectsTest.thatADryRunTellsASavedRedirect`,
`DefaultHeadersTest.thatADryRunTellsWhatARunWouldAdd`.

## Tests

The engine's tests are in `data-collector-core/src/test/java/io/descoped/dc/core` unless named otherwise. An engine test
is written against the text of a specification and what a caller sees, through `EngineCase` (the test kit's
`SpecificationCase` with what only dc's tests ask of the engine) and a scripted source of its own. Each section above
names its tests; these hold the engine as a whole:

| Test | What it holds |
|---|---|
| `*GoldenRunTest` | What core's made-up specifications collect, against their golden files ([golden files](testkit.md#golden-files)). |
| `GeneratedCasesTest` | 400 made-up specifications, 200 crawls and 200 listings, each resumed after its fault. |
| `CoreBoundTest` | The split of core by feature. |
| `*PinsTest` | What the engine does, the [odd behaviours](architecture.md#the-odd-behaviours-the-engine-keeps) among them. |
| `SecretsWipedTest` | That dc wipes what it says it wipes. |

Each collector's golden runs hold what its specifications collect, in `collectors/<name>`. The rules every engine
change keeps are in [the rules a change keeps](architecture.md#the-rules-a-change-keeps). How to run one test class is
in [the build](build.md#what-a-build-does), and how to run a new engine test with few processors in
[the build](build.md#few-processors).
