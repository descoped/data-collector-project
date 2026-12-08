# Changelog

All notable changes to Data Collector are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [4.0.0] - Unreleased

The modernisation of dc. It starts from 3.0.0 (the tag `base-4.0.0`) and breaks compatibility on purpose: what dc
can do is kept, and how a specification is written, the Java API, and names of configuration, endpoints and metrics
may change. Every such change is listed here.

### Added

- **The test kit** (`data-collector-testkit`, [The SDK](docs/sdk.md#the-test-kit)): whoever writes a specification or
  a plug-in tests it against dc. `SpecificationCase` runs the text against a scripted or recorded source, tries a page
  as a dry run, and reads what the run did: how it ended, the stream, its pages and the requests; `assertResumes`
  interrupts a run, resumes it and checks the guarantees of the stream. It is stable, as are the types of
  `data-collector-testutils` it gives; dc's own engine tests are written with it. A run of a case reaches no real
  service by accident: a request for an origin the test did not map (a loopback address written as one aside) fails
  with `address.refused` before anything is sent, and `allowRealRequests()` is how a test says it means to.
- **A destination check for an application that embeds dc.** `WorkerBuilder.destinationCheck(DestinationCheck)`
  refuses origins of the application's own choosing before anything is sent to them or their names are resolved,
  on every way dc reaches one ([The embedding API](docs/sdk.md#the-embedding-api)). It can only refuse: the address
  guard holds as without it. The fetcher `scripted` of data-collector-testutils takes `asks`, a URL it asks dc about.
  dc also asks its address guard about each URL a journey opens before the browser opens it.
- **A person's login by the authorization code grant.** An `oauth` login of `auth` takes `grant authorization code
  through name`, with `redirect "..."` (the client's redirect URI, required) and `level "..."` (asked as `acr_values`
  and required as the ID token's `acr`): a person logs in at the issuer in the browser of the journey of the name,
  which has no URL and ends its steps in the browser with the new `wait for redirect up to d` of `journey`. dc pushes
  its request to the issuer (PAR, RFC 9126, required: no part of the request goes into the browser but the client id
  and the `request_uri`) with a new state, nonce and PKCE verifier (`S256`, RFC 7636), the client's proof and a DPoP
  proof, once the operator allows the origin of the issuer's authorization endpoint; opens the journey's browser there;
  catches the issuer's redirect there with one pattern of `Fetch` that holds the state, and fails that navigation so
  the code never leaves the browser; checks the redirect's `state` and `iss` (RFC 9207), exchanges the code once with
  the verifier, and checks the ID token as OpenID Connect requires (an algorithm of a public key, the issuer's key by
  `kid`, its keys read once again when none has it, `iss`, `aud`, `azp`, `exp`, `iat`, `nonce`, `acr`, `sub`,
  `at_hash`). The login is never run again in the run:
  a refresh token the issuer gives is held in guarded memory for the run alone and renews the token, and without one
  the run ends with `login.expired`. `profile fapi 2` takes the grant. New codes: `auth.not-for-grant`,
  `auth.not-a-redirect`, `auth.redirect-query` (a redirect URI whose query names `state`, `code`, `iss` or `error`),
  `auth.journey-taken`, `journey.url`, `journey.redirect`, `journey.no-page`. The plug-in API's
  `SessionRequest` has an optional `SessionRedirect`, and `Session` has `waitForRedirect`; the fetcher `browser`
  enables `Fetch` for that one pattern alone and keeps its `Fetch.requestPaused` alone
  ([A journey's session in Chromium](docs/architecture.md#a-journeys-session-in-chromium)). data-collector-testutils:
  `OAuthProvider` has the authorization code grant with PAR, PKCE and ID tokens (`authorize`, `redirect`, `idToken`,
  `idTokenAlgorithm`, `refreshWithCode`), `ScriptedChromium` pages made by a route and the pattern of `Fetch.enable`,
  and the scripted fetcher's session approves at the simulated issuer.
- **A journey types its secrets.** `type css '...' from secret 'name'` runs: the secret is read from the worker's
  secrets provider into guarded memory for its step and wiped when the step ends, must be bound to origins
  (`data.collector.credentials.<name>.origins`, or the run is refused before anything is sent) and is typed only into a
  field of the top document (never one in a frame) when that document is of such an origin; a run with a `type`
  stores to an encrypted topic. The fetcher `browser` opens a second, short connection of its own, to the page's
  WebSocket, written by hand over a `SocketChannel`, before it checks the field, so only the one message
  `Input.insertText` lies between the check and the typing; that message is built in a workspace of guarded memory and
  written from it in place, so no copy of the secret is made on the Java heap. After it typed, the session checks that
  the document, its origin and the focused field are the ones checked, and fails the run when one is not; a page that
  moves the focus or its document in that moment has had the secret by then
  ([A typed secret](docs/architecture.md#a-typed-secret)). Once a step has typed into a document, the page and the
  cookies are given only when the browser is on another document: a wait that matched on the page typed into no
  longer makes it readable, since a script of the page may have copied the secret into it. `lower.type-not-built` is
  gone. The plug-in API's `SecretInput.withSegment` now takes the size of a workspace and gives the secret's bytes and
  the workspace to one `Use`, which may throw an `IOException`. `FetcherContract` holds every fetcher that offers
  sessions to the typing rules (`sessionOptions`, and the session pages of `ContractSite`), and data-collector-testutils
  has a heap canary (`HeapCanary`, `HeapDump`: a child JVM that reads a random value, dumps its heap and has it
  searched), until secrets-client publishes its own; `ChromiumTest` and `JourneyRunTest` prove with it that a typed
  secret is on no part of the heap. `examples/compose/journey` types a password from a mounted secret.
- **Recrawls.** A crawl can compare with an earlier crawl and store only what changed: the task setting
  `previous=<topic>` (`PUT /tasks`, `WorkerBuilder.previous`) names the topic of an ended crawl of the same name, and
  an entry whose document that crawl has is `unchanged`, without the document and with where it is, when the source
  answers `304` to `If-None-Match` and `If-Modified-Since`, or gives the same bytes. The new word `revisit after n
  days` (`crawl 1`) also leaves an entry unasked whose sitemap `lastmod` is the same and that was asked for fewer than
  `n` days before. The links of an unchanged page come from its earlier record. A page a crawl renders through its
  fetcher is rendered again and compared by its bytes. A specification can no longer have a
  parameter named `previous`. `ContentStore.read` now gives each message's contents by key
  (`read(topic, position, each)`), the manifest under `MetadataContent.CONTENT_KEY`
  ([A recrawl](docs/language/crawl.md#a-recrawl)).
- **The feature `crawl 1`: its words, its model and its checks.** A crawl of a web site is a function of its own
  feature, `crawl 1`, which builds on `api` ([crawl](docs/language/crawl.md)): `crawl name "url" { ... }` with
  `within "prefix" except "prefix", ...`, `sitemaps from robots, "url", ...`, `keep kind, ...`, `pages at most n` and
  `robots allow "prefix"`; `auth 1` adds `auth name` to its block. `crawl` is no longer a reserved word. The model has `Crawl`, `Within` and `SitemapSource` (`RobotsSitemaps`,
  `SitemapUrl`); the reader, the printer and the source map handle them (`model.duplicate-kind`). dc's compile checks
  a crawl (`crawl.not-alone`, `crawl.not-a-prefix`, `crawl.out-of-scope`, `crawl.unknown-kind`, `crawl.secret`) with
  the canonical form of a URL, rule 1, and the scope (`io.descoped.dc.core.crawl.CanonicalUrl`, `Scope`). The
  server's `GET /language` lists `crawl 1`.
- **A crawl runs from its sitemaps.** A task with a crawl reads `robots.txt` of each origin of its scope (through five
  redirects at least; one that cannot be read fails the run), seeds its frontier with its URL and the entries of its
  sitemaps, and fetches each entry once, in batches of 16: each entry one message of the topic, in the frontier's
  order, with its record (`crawl`: its URL, how it was found, and what came of it: `stored`, `not-kept`, `gone`,
  `refused`, `failed`, `too-large` or `redirect`) and its document (`document`) when it is of a kind the crawl keeps.
  Each batch, and the seeding, has a commit record in `<topic>-pages`, and a stopped or failed crawl resumes at the
  batch after its last commit, each entry still once; a crawl of other values on the topic is refused. A redirect stays
  in the scope (`crawl.left-scope`) and where `robots.txt` allows it (`crawl.disallowed`); a block of a host, ten
  failed entries in a row (counted on across a resume: a batch's commit record keeps those it ends with, `failing`)
  and a sitemap that cannot be read fail the run. New keys: `data.collector.crawl.max-pages`, `.robots-override-hosts`, `.max-crawl-delay`,
  `.failures-in-a-row`, and `data.collector.limits.crawl-default.at-once` and `.spacing`, the limits of a host of the
  scope the text says nothing of. `lower.crawl-not-built` is gone.
- **A crawl follows links to a depth, obeys a page's directives, and has a dry run.** `follow links [in css '...'] to
  depth n` (`crawl 1`, no longer a reserved word; a crawl needs `sitemaps`, `follow` or both) reads the `<a href>` and
  `<area href>` of each HTML page with jsoup (core `requires org.jsoup`), in the elements its query matches or the
  whole page, resolved against the page's `<base>`, and appends those that pass at the commit of their page's batch,
  one deeper, in the frontier's order. Each link gets a fate in the entry's record (`links`: `total` and the first 4096
  `listed`): `followed`, `seen`, `out-of-scope`, `excepted`, `disallowed`, `too-deep`, `nofollow`, `cut` (1024 new
  entries a page, or the bound) or `not-a-url`. A linked entry's record has `found: link` and `from`, its page's
  position. Every crawl obeys `noindex` and `nofollow` of a page's robots meta element and of `X-Robots-Tag` (for
  every agent or `data-collector`): a new outcome `noindex` stores no document; a link's `rel="nofollow"` is obeyed;
  the override lifts all three. The final URL of a redirect is seen at once, listed in the commit record (`seen`) and
  replayed on resume. The fingerprint holds `follow` only when it is written, so a crawl without it resumes as before.
  New check `crawl.region-not-css`. A dry run of a crawl (`DryRun`, `POST /specifications/dry-run`) tries one entry, its
  URL or the argument `url` at the depth of `depth`, and gives its record, document, outcome, kind, directives and
  links with their fates (`DryRun.Result.crawl`); it reads no `robots.txt` and says so. The golden run of
  `site-crawl-spec.dc` follows the links in `main` to depth 2.
- **A guide to crawling, and a compose setup that crawls through a browser.** [Crawling a site](docs/crawl-guide.md)
  says how to write and run a crawl; `examples/compose/crawl` runs dc with two Lightpanda browsers and a small site of
  its own, crawls it, and shows what was collected.
- **The fetcher `browser`, and a crawl through a fetcher.** A new plug-in module, `data-collector-fetcher-browser`
  (provider `browser`, feature `browser 1`, options `wait` and `selector`), renders a page in Lightpanda, a headless
  browser in containers of its own, over the Chrome DevTools Protocol with the JDK's WebSocket: a pool of slots
  (`data.collector.browser.endpoints`, `.slots-per-endpoint`), a fresh browser for each page, the document's redirect
  given back to dc, a navigation of the page stopped and a window never opened, every request of the page held to dc's
  guard and counted (at most `data.collector.browser.page-requests`), the request's headers on the document's request
  only, the rendered HTML as the document, and the most of a body and the attempt's time that always free the slot.
  The server image ships it; it does nothing unless a specification says `uses browser 1` and the operator names the
  browsers. A crawl takes `api`'s `fetch with` line (`crawl 1`): each entry's `HEAD` goes
  through `http` first, and an answer of HTML, a `405` or a `501` is fetched through the fetcher, any other through
  `http`; a crawl with a login and a fetcher is refused (`fetch.credentials`), and the fetcher is part of the crawl's
  fingerprint. A dry run of such a crawl asks no `HEAD` and calls no fetcher: the saved response answers the entry.
  `FetcherContext` gives a fetcher the most of a body (`maxBodyBytes()`) and dc's guard
  (`mayReach(url)`), a fetcher that stops at the most throws `BodyTooLargeException` (`response.too-large`), and a
  fetch that ends at another URL than the request's is checked as a redirect's hop. The test harness has a scripted
  CDP server (`ScriptedBrowser`), `FetcherContract.configuration()` gives a fetcher its keys, and `scripted 1` takes
  `endsAt` and `tooLarge`. A failed attempt is logged with the class of its failure and its causes, and a fetcher's
  own reason when it throws `FetchFailedException` (`browser` says when the browser cannot be reached or answers the
  connection with a status, such as Lightpanda's `403` to a name other than its `--advertise-host`). CI runs the
  fetcher's tests against the pinned Lightpanda image.
- **The feature `journey 1`: its words, its model and its checks, and a login from a journey.** A journey is steps in
  a browser, a function of its own feature, `journey 1`, which builds on `api` ([journey](docs/language/journey.md)):
  `journey name "url" { ... }` with `api`'s `fetch with` line, required, then its steps in the browser, `go to "url"`,
  `type css '...' from secret '...'` (a secret only, never a literal, a parameter, a setting or a call), `click css
  '...'`, `select css '...' option "value"` and `wait for url "..." | text "..." | css '...' up to 2m`, then `api`'s
  steps on the rendered page (`call`, `items`, `each`, `store`, `process`). `auth 1` adds `auth name from journey`,
  with its `for` origins in a block, a login whose session is the journey's end. The model has `Journey`,
  `JourneyStep` (`GoTo`, `TypeSecret`, `Click`, `SelectOption`, `WaitFor` with its `Until`) and `JourneyLogin`; the
  reader, the printer and the source map handle them. dc's compile checks a journey (`journey.not-start`,
  `journey.selector-not-css`, `journey.secret`, `journey.no-sessions`, and `auth.not-a-journey` among the checks on
  the model), and a dry run of a journey is refused. The plug-in
  API has the browser session a fetcher will open for a journey (`io.descoped.dc.api.fetch`): `Session`,
  `SessionRequest`, `SessionWait`, `SecretInput` (a secret read inside `withSegment` as a `MemorySegment`), with
  `FetcherProvider.sessions()` and `Fetcher.session(...)`, which offer none by default. The server's `GET /language`
  lists `journey 1`.
- **The browser session of a journey, in Chromium.** The fetcher `browser` takes the option `engine`: `lightpanda`, the
  default, renders pages as before, and `chromium` opens the browser session of a journey (`sessions()` is `true`) in a
  Chromium of its own, the `chromedp/headless-shell` image pinned by digest and unchanged
  ([A journey's session](docs/architecture.md#a-journeys-session-in-chromium)). New keys:
  `data.collector.browser.chromium.endpoints` (the DevTools server of each browser, one session at a time each) and
  `data.collector.browser.chromium.egress-proxy` (the proxy every request of a session goes out through, set on the
  session's browser context; without it no session opens); `data.collector.browser.endpoints` is no longer required
  when the other is set. A browser is used once: the session refuses one a session was in, and closes its own at the
  end (`Browser.close`), whose container the orchestrator starts again. Each URL the session opens itself is held to
  dc's guard first. The session enables no domain of the protocol and sends a fixed set of commands, so nothing a page
  does with what was typed comes back to dc (checked against Chromium 159: a paused request, a network event, the
  console, an exception, the DOM, a dialog, the title and the storage each carry it when enabled); its steps run in an
  isolated world of their own and give back only codes, coordinates and yes or no; after a step that typed, the page
  and the cookies are read only once a wait has matched since. A wait on a page that failed to load, or answered 400
  or more, fails. The browser's `User-Agent` is Chromium's followed by dc's. `type` types nothing yet (it fails, and the
  secret is not read). `examples/compose/journey` runs dc with a Chromium on an internal network, an egress proxy
  (Squid) that allows the site alone and refuses loopback, private, link-local, shared and metadata addresses, and a
  site to log in to. CI runs `ChromiumTest` against the pinned image behind the proxy.
- **dc runs a journey.** The compile no longer refuses a journey; it refuses a `type` (`lower.type-not-built`, on the
  step) until dc types a secret. A run of a journey ([A journey's run](docs/architecture.md#a-journeys-run)) checks,
  before anything is sent, that each URL its browser opens or waits for is of an origin the operator allows (new key
  `data.collector.journey.allowed-origins`, the sites and their identity providers; unset, no journey runs:
  `journey.origin-not-allowed`), and that the topic of a journey that gives a login its session is encrypted
  (`rawdata.encryption.key` and `.salt`; `journey.not-encrypted`). The fetcher opens the session at the journey's URL,
  the steps in the browser run in order on one thread of the journey's, each under dc's deadline (a `wait for` its
  bound and the time of an attempt, the others the time of an attempt, the opening twice that); past it, or a wait the
  page never matched, the run fails with `journey.timeout`. The page the browser ends on is the journey's response,
  which its `items`, `each`, `store`, `call` and `process` read as a request's; the cookies of the browser for the
  origins of each `auth name from journey` are that login's session, sent only where both their rules and the login's
  origins allow, and a login the browser holds no cookie for fails the run when the steps end
  (`journey.no-session`); the session is closed once both are read, or the journey failed, after its thread was given
  a second to end (a session may be closed while a step is inside it, which ends the step), and a session that opens
  after its opening was given up is closed as it comes. A login from a journey is never run
  again: when its session ends (a cookie ends, or a `401`) the request and the run fail with `login.expired`, and a
  later run resumes from the committed pages. `examples/compose/journey` runs its journey, to an encrypted topic. The
  test kit has a scripted Chromium (`ScriptedChromium`) that the fetcher `browser` drives with no container, and
  `JourneyRunTest` runs journeys through it.
- **A content store writes dc's own records and reads a topic back.** `ContentStore.bufferDocument` and
  `addPaginationDocument` take a `null` request for a record dc writes itself (resource type `record`, no URL, kind or
  HTTP info), and `ContentStore.read(topic, position, key, each)` reads a topic from its first message to a position,
  decrypted; the `discarding` store cannot. `ContentStoreContract` holds both. The test simulator has a web site
  (`Simulator.site()`), and `examples/specs/site-crawl-spec.dc` is the example of a crawl, with its golden run.
- **Document kinds, a most for every body, and compression.** dc asks for `Accept-Encoding: gzip, deflate` (when the
  text sets none) and decodes the body as it reads it; an answer with another content coding fails the request
  (`response.coding`). A body is held to a most, counted decoded: `data.collector.http.max-body-bytes` (256 MiB) for
  one held or stored whole, `data.collector.http.max-stream-bytes` (8 GiB) for the file of `json-items` and
  `xml-items`, and 1 MiB for a login's answer; over it the request fails (`response.too-large`) without another
  attempt, and nothing is stored. The kind of a document is read from its `Content-Type`, or from its first bytes when
  it has none or `application/octet-stream`, and a query of a binary one (PDF, Office, an image, gzip, ZIP, unknown
  binary) is refused (`query.binary-document`); `store` keeps it as it is. The manifest of a stored response document
  (a page or a document, not an item) has `kind`, `size`, `sha-256`, and the answer's `last-modified`, `etag` and
  `content-encoding` when given. Behaviour changes: an answer with `Content-Encoding: gzip` or `deflate` is now decoded
  before it is queried or stored (before, only a gzip file read as an item stream was unzipped), and a body over a most
  fails.
  Java API: `FetchInfo` has a `kind` component (`ofKind`). A fetcher of a provider decodes content codings itself,
  and is not given `Accept-Encoding`.
- **The headers dc sends by default.** A request whose source, login and own `header` lines set none of them gets an
  `Accept` from what reads its answer (`application/json` for jq, `application/xml, text/xml;q=0.9` for XPath,
  `text/html, application/xhtml+xml;q=0.9` for css, `*/*` for an answer that is only stored, read by more than one
  kind or as `body`, one a processor may read, or the file `json-items` or `xml-items` reads), and an
  `Accept-Language` when
  `data.collector.http.accept-language` names one. `data.collector.http.contact`, an `http(s)` URL or a `mailto:`
  address, is named in dc's `User-Agent`: `data-collector/<version> (+<contact>)`. A wrong value of either key fails
  the server's start, naming the key. The requests dc makes for an `oauth` login send `Accept: application/json`. A
  dry run gives each request a `defaultHeaders` object, what a run would add. A query language says its `Accept`
  (`QueryLanguage.accept()`, its `contentType()` unless it says more). dc sends no `Cache-Control` or `Pragma`.
- **The embedding API of core, and a sample that embeds dc.** A Java application uses dc without the server through
  two packages, stable from the first SDK release: `io.descoped.dc.core.executor` (the worker and its builder and
  observers, `SpecificationCheck`, `DryRun`, and what they give and throw) and `io.descoped.dc.core.certificate`
  (`BusinessSSLResource` and `SecretManagerSSLResource`). Core exports `health`, `http`, `language`, `observer`,
  `security` and `util` to the server alone, and nothing else: `content`, `metrics`, `controller` and `service` are no
  longer exported (`controller` and `service`, which hold core's tests, are opened). It requires only the plug-in API
  transitively (no longer dynamic-configuration, Jackson,
  `java.xml` or the language), and no longer depends on dynamic-configuration. Java API changes:
  `BusinessSSLResource` and `SecretManagerSSLResource` move from `core.security` to `core.certificate`, and the latter
  takes the configuration as a `Map<String, String>`; a host's state in a dry run's result is `HostStatus`;
  `Worker.services()`, `WorkerBuilder.addressResolver`, `Services`, `ObjectCreator`, `ProcessorRegistry`,
  `PageMark` and `CommittedPositions` are no longer public API; `resetMaxNumberOfIterations()` and the builder's
  public constructor are removed (`Worker.newBuilder()`). A processor's constructor can take the services that are
  of the plug-in API (`ContentStore`, `WorkerEvent`). `io.descoped.dc.api.plan`, whose diagnostics the embedding API
  gives, is a stable package of the plug-in API. See [Embedding dc](docs/sdk.md#embedding-dc).

- **Plug-ins are added to the server and its image without building them.** Each folder of `data.collector.plugins.dir`
  (the image sets `/opt/dc/plugins`, empty and owned by root) is a plug-in: its jar and its libraries, loaded into a
  module layer of its own above dc's, so two plug-ins can bring two versions of a library, and a module dc has is
  taken from dc. Every kind of provider is found there: content stores, stores of host state, processors, fetchers,
  functions, signers, query languages and engine observers, found in one place with dc's own; `GET /language` lists a
  plug-in's features with their documents, and the image's check of specification files loads the same plug-ins. The
  server starts with all of them or not at all, naming the folder of one that cannot be installed (it does not
  resolve, requires a module the runtime lacks or a module of dc other than `io.descoped.dc.api`, splits a package,
  gives a provider that cannot be made, or one whose name is taken), and shows nothing a plug-in threw but its class.
  A plug-in is code with the server's rights. The image's runtime now also holds the JDK modules a plug-in may need,
  and `java.args` and `check.args` resolve every module of the runtime (`--add-modules ALL-MODULE-PATH,ALL-SYSTEM`).
  The store of host state `postgres` is added this way, and now looks its JDBC driver up itself, which
  `DriverManager` could not do for a plug-in. The API module declares `uses` for every service of the plug-in API.
  See [Installing a plug-in](docs/sdk.md#installing-a-plug-in).

- **The contracts of the plug-ins, and a test of the boundary between the SDK and the plug-ins.** Each kind of
  plug-in has a contract in data-collector-testutils (`io.descoped.dc.test.contract`), an abstract JUnit class that a
  plug-in's test extends and passes: `FetcherContract` (open and close once a run; a body as bytes or a file that dc
  deletes; a timeout and an interrupt answered; the request's headers only to its origin; a secret never in a log
  line, a failure or the details of a fetch; what is fetched readable with a status or without; it fetches from a
  site of its own, `ContractSite`), `QueryLanguageContract` (compiled once and run many, no state between runs, safe
  on many threads, a syntax error a `QuerySyntaxException` with its range, a failure at run time or to read a
  document a `QueryException` that shows nothing of the document in its message, its causes' or a line the language
  logs at any level, tried with a document cut inside a string and with a bare word that hold a secret),
  `FunctionProviderContract` and `SignerProviderContract` (names and arity known
  before a run, the arguments as given, a secret never in a message or the plug-in's log, a `SigningKey` used to sign
  and never shown, a signature only the headers the signer names, safe on many threads) and
  `EngineObserverContract` (no exception reaches the engine, whatever the events and their threads). A plug-in that
  cannot do what a test asks says so through the contract's hook, and the test holds what follows; no test is
  skipped. The contracts that read a log read the loggers of their hook `loggers()`, the plug-in's package by default;
  a plug-in adds those of the libraries it works with (`http` adds the client's and its body handlers'). Every
  plug-in of the reactor passes its contract: the fetchers `http`, `FilesFetcher` and
  `ScriptedFetcher`, the query languages `jq`, `xpath`, `regex` and `css`, the sample providers of functions and
  signers, and core's engine observers. `ThrowingObserverTest` (core) holds the engine's side: an observer that
  throws on every event changes nothing of a run. `CapturedLog.open(loggers...)` also captures every line of the
  named loggers at every level, which the contracts read for a secret (a logger the configuration names is set to
  every level while the capture is open, and back to its own when it is closed). `SdkBoundaryTest`
  (`enhetsregisteret-worker`) reads the built modules and fails when a plug-in requires a module of dc other than
  the plug-in API, when the plug-in API, the language or core requires or names a plug-in, or when one of their
  classes or resources names a closed source of the samples. See
  [The contracts of the plug-ins](docs/sdk.md#the-contracts-of-the-plug-ins).
- **A soak run of the host limiter against a real host.** `HostLimiterSoakTest` (`enhetsregisteret-worker`, tagged
  `live`) runs a feed of Enhetsregisteret for 20 minutes (`-Dsoak.duration`, at most `PT30M`) at low declared caps,
  and writes every decision of the limiter to `target/limits-soak/<host>.jsonl`; `live.yml` keeps the record for 30
  days after every run. The engine observers gain `limitWindowEnded` (`LimitWindow`, data-collector-api): once per
  window of the controller, its limit and the limit after, its answers, the most in flight, its p50 and p90 latency,
  the baseline it was judged against with how the p90 compared (`LimitWindow.Latency`: `NORMAL`, `HOLD`, `CUT`) and
  the spacing decided when it ended; numbers only. A window a renewal of a lease ended is told with the run's next
  attempt, so it may come later than it ended, never twice. The limiter's decisions do not change. See
  [the developer guide](docs/developer-guide.md#the-host-limiters-soak-run).
- **Logins are a feature of their own, `auth 1`, with a standard OAuth 2.0 login.** `auth name oauth { ... }` names
  the authorization server (`issuer`), the client (`client id`, `client certificate`), the grant (`grant jwt bearer`,
  RFC 7523) and what it asks for (`scope`, `resource`, `claim`). dc reads the issuer's metadata (RFC 8414, else
  OpenID Connect discovery when that is answered `404` or `410`), requires its `issuer` to be the text's exactly, and
  posts `grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=<JWT>`, a form encoded strictly,
  to the `https` `token_endpoint` the issuer's metadata names, which may be at another origin (`aud` binds the grant
  to the issuer). dc's requests to the metadata and the token endpoint are tried at most 3 times, again only after a
  `429`, a `5xx` other than `501` or a failure without an answer, with the back-off and within the host's retry
  budget, each grant signed anew with a new `jti`; a refused grant fails the login at once. The grant holds
  only `aud` (the issuer), `iss` (the client id), `iat`, `exp` (60 seconds later), `jti`, `scope`, `resource` and the
  claim lines, signed RS256 with the bundle's key and its certificates in `x5c`; the session is
  `Authorization: Bearer <access_token>`. A request of a login by requests may name another login with `auth` (the
  Altinn exchange sends Maskinporten's token that way); logins that use each other in a ring are refused
  (`auth.cycle`). New codes: `auth.missing-line`, `auth.client-proof`, `auth.duplicate-claim`, `auth.reserved-claim`,
  `auth.not-an-issuer`, `auth.cycle`. `GET /language` lists `auth 1`, and `docs/language/auth.md` and `auth-1.json`
  are its documents. See [auth 1](docs/language/auth.md).
- **An `oauth` login has the client credentials grant and four proofs of its client.** `grant client credentials`
  (RFC 6749 4.4) beside `grant jwt bearer`; the client proves itself with `client certificate "bundle"` or
  `client key "name"` (a JWK or PKCS#8 private key in the worker's secrets provider), each signing a client assertion
  (`private_key_jwt`, RFC 7523 2.2: `iss` and `sub` the client, `aud` the issuer, a new `jti`, 60 seconds), with
  `client secret "name"` (HTTP Basic to the token endpoint only), or with `client tls "bundle"` (`tls_client_auth`,
  RFC 8705, at the issuer's `mtls_endpoint_aliases` when it has them). What dc signs uses the key's algorithm, the
  first of `PS256`, `RS256`, `RS384`, `RS512`, `ES256`, `EdDSA` the issuer's metadata takes, never `none` or an HMAC.
  The token request is form-encoded name by name (a `:` as `%3A`); a `5xx`, a `429` or a failure to connect is tried
  again with a new grant or assertion each time, a redirect fails the login, and an error answer fails it with its
  status and `error` code, its `error_description` logged with every value the login sent masked. When the issuer's
  metadata names no `token_endpoint_auth_signing_alg_values_supported`, an RSA key signs with `RS256`. New code:
  `auth.claim-not-here` (a `claim` in a login whose grant is not `jwt bearer`); `auth.client-proof` also refuses a
  JWT bearer grant with `client secret` or `client tls`. See [auth 1](docs/language/auth.md#oauth-logins).
- **An `oauth` login renews with a refresh token, binds its token to a key, and may hold to FAPI 2.0.**
  `grant refresh token "name"` (RFC 6749 6) reads the refresh token from the worker's secrets provider, bound to the
  issuer by `.issuers` as a client credential is, and proves the client as for client credentials. A refresh token the
  issuer rotates is written back as a new version of the secret as soon as the token endpoint answers `2xx` with JSON,
  before the rest of the answer is checked and before the new access token is used; a write that fails fails the run
  ("holds a used refresh token", no value). A refresh grant is tried again only after a `429` or a `503`, with waits
  of at most 15 seconds; no answer or another `5xx` fails the login, as the refresh token may have been used. The
  first run of a server start proves the provider can write by writing the held version back once; one that cannot
  (`mounted`) refuses the run before anything is sent. A task whose refresh token another running task of the server
  uses is refused at its start, and instances that share a store of host state renew one refresh token one at a time,
  under a lock in the store (a record of its own, `refresh-token ` and the SHA-256 of the name), whose lease the holder
  renews while it renews and checks before each attempt; a lease not renewed ends after two minutes. `bind dpop`
  (RFC 9449) binds the token to an ES256 key dc makes in memory for the run: every request and every attempt carries a
  new proof (`jti`, `iat`, `htm`, `htu` without query or fragment, `ath` at a resource), the nonces of the token
  endpoint and of a resource are honoured (`use_dpop_nonce`, sent again once), a `token_type` other than `DPoP` fails
  the login, the token goes as `Authorization: DPoP`, and `DPoP` is masked like `Authorization` (a dry run shows
  `****`). `bind tls` (RFC 8705) binds the token to the certificate of `client tls`, requires the metadata's
  `tls_client_certificate_bound_access_tokens`, and the source's `certificate` on the same bundle (`auth.tls-bundle`).
  `profile fapi 2` refuses before the run a JWT bearer grant (`auth.fapi-grant`), a client secret
  (`auth.fapi-client-proof`) and an unbound token (`auth.fapi-unbound`), and at the start of the run an issuer not on
  TLS 1.2 or 1.3, a weak key, an algorithm other than `PS256`, `ES256` or `EdDSA`, and DPoP without `ES256`; HelseID's
  shape passes, the shapes of the Maskinporten examples do not. The `Set-Cookie` of a login by requests' own answers
  from its origins becomes part of its session, sent where both the cookie's rules (`Domain`, `Path`, `Secure`,
  `Max-Age`, `Expires`) and the login's origins allow, never stored or logged, its earliest end renewing the login. dc
  warns once a run when an issuer's `Date` is more than 10 seconds off its clock. `Response.tlsProtocol()` gives the
  version of TLS an answer came over. See [auth 1](docs/language/auth.md#the-refresh-token-grant).
- **Credentials are bound to issuers by the operator.** `data.collector.credentials.<name>.issuers` lists the issuers
  a bundle, a key or a client secret may go to; an `oauth` login whose issuer is not among those of its credential,
  or whose credential has no binding, fails its run before anything is sent. The example profiles that log in to
  Maskinporten bind `ssb-test-certs` to `https://test.maskinporten.no/`.
- **A specification reads a secret with `secret 'name'`**, a value of the core: the text of a secret of the worker's
  secrets provider (`data.collector.secrets.provider` and `data.collector.secrets.*`), read into guarded memory when a
  request is made with it, secret wherever it goes, never written to the stream, a page mark, a topic, a content key,
  a state value or a query, nor into the source's URL, an issuer or an origin, and `****` in a dry run, which reads no
  secret. A secret goes only to the origins the operator binds it to, `data.collector.credentials.<name>.origins`: a
  secret bound to no origin refuses the run before anything is sent, and a request that reads one, directly, through
  a name, through a name made of it or through an argument of a call, in its URL, a header or its body (a login's
  requests and headers too), fails before it is sent when its origin is not bound ("The secret name may not go to
  https://host"). A name bound to issuers only is a login's credential, which `secret` cannot read. A redirect carries
  a secret only to an origin it is bound to (see *Redirects are followed by dc* under Changed). The MoveIt example's
  password is `secret 'moveIt.server.password'`, no longer a setting, bound to
  `https://moveitapitest.ssb.no` in its profile. See [the core](docs/language/core.md#values).
- **A signer may take a key**: an argument of the type `key` names a private key in the worker's secrets provider, and
  the signer gets a `SigningKey` (`io.descoped.dc.api.signing`), which signs bytes and never gives the key. A key is
  read once a run to learn what it is, and its private part again inside each signature. A key signs only for the
  origins `data.collector.credentials.<name>.origins` binds it to: a key bound to no origin, or to issuers only,
  refuses the run before anything is sent, and a request to another origin fails before it is signed or sent.
- **A feature may take words of a feature it builds on.** The block of a login by requests takes `api`'s request
  words, which stay `api`'s: a text with such a login names `api` as well as `auth` (`spec.not-in-uses` otherwise). A
  feature's JSON document says it with `buildsOn` and `takes` ([The specification language](docs/language/README.md)).
- **A login is renewed before its session ends**, when less is left than a tenth of its time or 30 seconds,
  whichever is less, as well as on a `401` (once, one login at a time).
- **The text language of specifications can be read.** The new module `data-collector-dsl`
  (`io.descoped.dc.dsl`) has a hand-written lexer and parser: `SpecificationParser.parse(file, text)` gives the
  syntax tree of a text (`io.descoped.dc.dsl.syntax`) and its mistakes, as `SyntaxDiagnostic`s with codes that
  start with `syntax.`, each with the file, the line, the column and the offsets. A string has the escapes `\"`,
  `\\`, `\$`, `\n`, `\r` and `\t`, so it can hold a body of several lines. The name of a header, a claim, a part or
  an entry of a store's state, which another system reads, may be a word or a string of plain text
  (`header "X-Api.Version" = "1"`); every other name is a word. The module stands alone: it depends
  on nothing but the JDK, and a caller that needs dc's `Diagnostic` maps a `SyntaxDiagnostic` to it. The tree keeps
  every comment and the blank lines between statements. The parser never throws for a mistake in the text, reports
  each mistake once and goes on, never shows the text of a string, a query or an expression in a message, nests
  blocks at most 64 deep and reports at most 100 mistakes. See
  [Specification language](docs/language/README.md).
- **The text language has a formatter.** `SpecificationFormatter.format(file, text)` (`data-collector-dsl`) prints
  a specification in one fixed layout, whatever the layout of the text: two spaces per block level, one statement
  per line, the `=` of `var` lines lined up, and a blank line between functions. Every comment is kept, and a blank
  line where the author wrote one or more. A text with mistakes is not formatted: the result has its diagnostics and
  no text. It has no options. The rules are in
  [Specification language](docs/language/core.md#formatting).
- **The model of a specification as an author writes it.** The new package `io.descoped.dc.api.model`
  (`data-collector-api`) holds it as plain records: a specification with its topic, headers, variables and
  identities, its functions (`Request`, and `Paginate` with one cursor), and the steps of a page (`Items` with one
  split and one key, `Store`, `Next`, `Call`, `Each`, `ProcessStep`, `Console`). The `toString` of a record never shows
  the text of a template, an expression or a query. `SpecificationDump.dump(specification)` prints a model as text,
  one line per record and per field. The engine runs this model.
- **The text of a specification can be read into the model.** The new module `data-collector-dsl-model`
  (`io.descoped.dc.dsl.model`) has `SpecificationReader.read(file, text)`: it parses the text, turns it into the
  records of `io.descoped.dc.api.model`, and gives the model with a source map, or the mistakes. A mistake is a
  `Diagnostic` with the file, the line, the column and the offsets: the parser's, with its `syntax.` code, or what the
  model cannot hold (a name written twice, a second `topic`, a status code out of range, a paginate without `until`),
  with a `model.` code. The source map gives the place in the text of each function, step and field of the model. The
  start function is the first function in the text. The reader never throws for anything in the text and never shows
  the text of a string, a query or an expression in a message. The server reads the body of `PUT /tasks` with it.
  See [Developer guide](docs/developer-guide.md#reading-a-text-into-the-model).
- **A model can be printed as text.** `SpecificationPrinter.print(model)` (`data-collector-dsl-model`) gives the
  text of a specification's model, in the layout of the formatter, and the text reads back to the same model, with
  the start function first. What the text cannot say (an id or the name of a variable that is not a name of the
  language, a name of a header with a control character, a line break in a query or an expression, a duration with
  a part of a millisecond, two identities with one id) is a `Diagnostic` with a `print.` code, and then there is no
  text. A message never shows the text of a template, an expression or a query. `Tokens` (`data-collector-dsl`)
  writes a text as a name, a string, an expression or a raw literal, and the name of a header, a claim, a part or a
  state entry as a word or a string, as the lexer reads it back. Nothing uses the printer yet.
  See [Developer guide](docs/developer-guide.md#printing-a-model).
- **The model of a specification is checked before it runs.** `ModelChecks.check(model)`
  (`data-collector-api`, package `io.descoped.dc.api.plan`) finds where the records of a model do not fit together,
  from the model's structure alone: a start or a call that names no function, a cycle of calls, a body signed by an
  identity the specification does not have, more than one `items` in a function, an `items` inside `items` or `each`,
  a `next` that is not directly in its function, a `store` that a call path reaches outside `items`, and `json-items`
  or `xml-items` anywhere but as the split of `items` directly in a request, and a header whose name is not a token
  of HTTP. Each is an error, a `Diagnostic` with a
  `check.` code at the step's address, with the call path where the finding depends on it. A function nothing reaches
  and two header names that differ only in case are warnings. The check of a specification runs them first and
  compiles nothing more when they give an error. The 15 example texts give no diagnostic. See
  [Specification language](docs/language/api.md#checks-on-the-model).
- **A worker takes the model of a specification:** `WorkerBuilder.specification(model)`, as `SpecificationReader`
  reads it from a text. `build()` checks the model and compiles its texts and queries, and refuses it with a
  `PlanException` when the check finds an error. The server runs a task from the model of its text.
- **`WorkerBuilder.processor(Class)`** registers a processor's class, under its qualified name, which a `process`
  step can name.
- **A check of a specification without a worker:** `SpecificationCheck.of(model)` (`io.descoped.dc.core.executor`)
  runs the checks on the model, then the limits of dc (what the engine cannot run, codes `lower.*`), then compiles
  the texts and queries a run evaluates (codes `expression.*` and `query.*`), each step only when the one before it
  found no error. `diagnostics()` gives every diagnostic, with an address in the model's terms, and `hasErrors()`
  whether one is an error. It builds no worker, opens no topic and makes no HTTP client. `WorkerBuilder.build()` runs
  the same check.
- **`POST /specifications/validate`** checks a specification without running it. The body is the text of a
  specification, as for `PUT /tasks`. The answer is `200` with `{"valid":...,"diagnostics":[...]}`, also for a body
  that does not read. It creates no task, opens no topic and sends no request, and needs authentication as every
  endpoint does.
- **The image checks specification files without a server:**
  `docker run --rm --volume "$PWD/spec.dc:/spec.dc:ro" --entrypoint java <image> @/opt/dc/check.args /spec.dc`
  runs the check of `POST /specifications/validate` on each file named and prints one line for each diagnostic, the
  file's path first and, where it is known, the diagnostic's place as `at <path>:<line>:<column>`, or
  `<path>: valid`. It ends with `0` when no file has an error, `1` when one has, `2` when a
  file cannot be read or none is named, and `3` when the check itself failed. A control character in a message is
  printed as text. It needs no configuration and no token, starts no server and works in all
  three images. The main class is `io.descoped.dc.server.CheckSpecifications`; CI runs it in each image.
- **A dry run tries one page of a specification against a saved response**, with nothing sent and nothing stored.
  `POST /specifications/dry-run?function=<id>` takes one JSON object, the text of the specification, the saved
  response (status, headers, and the body as text or base64) and variables, and answers with what a run would do with
  that response: the request the function sends (headers with secret values masked), its items in order with their
  positions and what each would store (key, content type, size, SHA-256, and the text of a small text content), each
  call with its arguments and the request it would send, not followed, the `next` values, whether the paginate's
  `until` holds, and where the page would be kept; a text with an error is answered with its diagnostics, with line
  and column. The engine runs the function's own steps, so a dry run gives for a page what a run gives. A function
  with a `process` step or a signed body, and a saved status that its `retry while` sends again for, are refused with
  a message that says why. The dry run reads none of the server's configuration as `ENV`, and logs nothing of its
  body. In Java it is `DryRun.run` (`io.descoped.dc.core.executor`). See
  [Specification language](docs/language/api.md#a-dry-run-of-one-page) and
  [REST API](docs/rest-api.md#post-specificationsdry-run).
- **A specification that reads a variable no path to it sets is refused before it runs.** The check of a
  specification follows every call path from the start function, as the engine runs it, and refuses a read of a
  variable that a path does not set: an expression of a template or of a query, a binding, a `require` name, the
  variable of a `cursor`, and an `until` that reads a name that is not a `next` of its page function. Each is a
  diagnostic `variable.unset` at the place of what reads it (`PUT /tasks` answers 400 with it, and
  `POST /specifications/validate` gives it with its line and column), with the call path when more than one path
  reaches the function, and a message that names the variable, never a value. Before, such a specification failed in
  the middle of its run, and a cursor whose variable was not set was the text `${name}`. A read JEXL does not fail on
  (`${x ?? 'a'}`, `${x ? a : b}`) is not refused, nor is anything after a `process` step, whose variables cannot be
  known. `SpecificationCheck.of(model, names)` checks a model for a worker given variables of those names
  (`WorkerBuilder.variable`), and `WorkerBuilder.build()` uses it. The Altinn example's paginate never paged (its
  `until` read a name its page did not set, so it ended after the first page): the token exchange now calls the page
  function directly, and collects what it collected. See
  [Specification language](docs/language/api.md#a-variable-that-is-not-set).
- **CSS selectors for HTML.** The new module `data-collector-query-css` (`io.descoped.dc.query.css`, jsoup 1.24.1)
  adds the query language `css`, and the server image ships it. `items css 'ul.books > li'` splits an HTML page into
  the elements the selector finds, each an item of its own, stored as its HTML (`text/html`); `css 'h2'` gives the
  text of the first element found, and `css 'a[rel=next]::attr(href)'` its attribute; an element or an attribute that
  is not there gives `null`. HTML is parsed as a browser parses it, and nothing in it is run or fetched. A new example,
  `examples/specs/html-list-spec.dc`, collects a made-up list of books page by page, following the next link, and
  has a golden run against a recorded, made-up source. See
  [Specification language](docs/language/api.md#queries).
- **Query languages are plug-ins.** A query language is a provider of `QueryLanguage` (`io.descoped.dc.api.query`),
  found by its name with `ServiceLoader`: it compiles a query's text, splits a document into items, gives one value
  with its type, and writes an item as the bytes that are stored. jq, XPath and regex are providers in core, with the
  same behaviour as before; a deployment adds a language with one class and one service line. A language is a feature
  the `uses` line names: one no provider has refuses the specification at that line with `spec.unknown-feature`
  (before, `lower.unknown-language`), whose message names the features dc has; two providers of one name refuse every
  specification. A language that takes no
  bindings refuses them (`lower.bindings-not-taken`, as regex did), and a `${` in the text of any language that reads
  the document is `query.template`. The split of `items` or `each` that gives one value (a regular expression, a CSS
  query that gives an attribute, `body`, an expression) is refused before the run at the step's field `split`, with
  `query.not-a-split`; before, it failed in the middle of the run. See [Architecture](docs/architecture.md#query-languages) and
  [Developer guide](docs/developer-guide.md#adding-a-query-language).
- **A specification declares its login.** An `auth name { ... }` block, beside the identities, holds the requests
  that get a token (each a method and a URL with the lines a request has, its `next` lines and an optional
  `expires after query seconds`) and the headers the token gives; a request that needs it says `auth name`, and
  carries no token header or `require` of its own. A login runs before the first request that uses it, once for the
  run, one at a time: requests that need it at once wait for one login. A `401` that a request's `accept` and
  `retry while` do not take runs the login again, once for all the requests refused with the same headers, and the
  request is sent again once; a second `401` is its failure. After its `expires` the login runs again before the next
  request. A login that fails fails the run. A login sees only the run's variables and the `next` values of its
  requests before; the check of a specification checks its reads in that scope, and a request that names a login the
  specification does not have is `check.unknown-auth`. Its values are secret: every header a login gives or its requests
  fill from a value is masked wherever a secret header is, whatever its name, and its `next` values reach no function, log or answer. A dry run
  runs no login: it shows the headers of the request's login as `****` and names the login in the request
  (`"auth"`). The text reads and prints logins (`model.duplicate-auth`, `print.duplicate-auth`), the formatter lays
  them out, and the source map places a diagnostic of a login (`auth name:requests[0]:...`). The MoveIt, Altinn,
  Toll and the two SKE BRSV examples declare their logins: their crawls start where the data is, and no request
  repeats a token header or a `require` for it; their golden runs are unchanged. See
  [Specification language](docs/language/api.md#logins).
- **A task has settings.** `PUT /tasks?limit=…&read-ahead=…&debug=…` gives a task its entry limit, how many
  positions its feeds read ahead, and whether it logs each response it fetches; each is optional, and one the request
  does not give is the server's default, `data.collector.task.limit` (none), `data.collector.task.read-ahead` (0) and
  `data.collector.task.debug` (`false`). A setting that is not one, given twice or with a value it does not take is
  answered `400` with a message, and the body is not read. `WorkerBuilder` has `readAhead(Integer)` and
  `debug(Boolean)` beside `stopAtNumberOfIterations(Integer)`, which now takes `null` for the configuration's
  default; a limit below 1 and a read-ahead below 0 are refused when the worker is built. The server checks the three
  defaults when it starts (`WorkerBuilder.requireTaskDefaults`): a limit below 1, a read-ahead below 0 or a debug other
  than `true` or `false` stops it with a message that names the key, never the value. See
  [REST API](docs/rest-api.md#put-tasks).
- **A specification has parameters, and a task gives them.** `parameter name = default` declares a value of the
  specification; a task gives it another, `PUT /tasks?event=fastsatt`, as text, read as the type of the default (a
  whole number, `true` or `false`, or any text) and never evaluated. A name the specification has no parameter of
  (`variable.unknown-parameter`) and a value its type does not take (`variable.parameter-type`) refuse the task, with
  a message that names the type, never the value. The three settings of a task are no parameter's name
  (`check.reserved-name`), so a query parameter is a setting or a parameter, never both. In Java,
  `WorkerBuilder.parameter(name, text)` and `SpecificationCheck.of(model, parameters)`; `POST
  /specifications/validate` reads its query as `PUT /tasks` does, the settings apart and a name given twice refused,
  and the dry run takes the values as `parameters`. The topic is a
  template the parameters fill (`topic "sirius-person-${event}"`), so one text collects to one topic for each value.
  See [Specification language](docs/language/core.md#parameters-and-the-topic).
- **A specification has a source.** `source "https://api.example.org" { header ..., certificate ... }` holds the
  base URL, the headers sent with every request and the certificate bundle. A URL that starts with `/` once filled
  in is relative to the source's URL; any other URL is used as it is, so `"${url}"` is relative or absolute as its
  value is. A URL written with `/` first without a source refuses the specification (`check.no-source`). The source's
  URL and headers read the parameters.
- **A function says what it takes.** `get person(id) "/personer/${id}"` declares its parameters; a call gives each
  of them and nothing else (`check.missing-argument`, `check.unknown-argument`), and a name alone passes the value of
  that name (`call person(id)`, `id = key`). The start function takes none (`check.start-parameters`). A name is one
  value where a function sees it: a function's parameter, a paging value or an item's variable named as another
  value it sees is refused (`check.name-taken`), and so is `key` as any of them (`check.reserved-name`).
- **Values without code.** A value of a specification is a string with names and calls in it, `${name}` and
  `${provider.function(argument, ...)}`; a whole number, `true` or `false`; `setting 'name'`, which reads the key
  `spec.name` of the worker's configuration as text, or nothing when it is not set; or a call,
  `provider.function(argument, ...)`, whose arguments are names, texts in quotes, whole numbers, `true`, `false` and
  settings. Nothing in a value is run as code. A `${` that does not hold one name or one call is a mistake at its
  place (`syntax.placeholder`), and one in a name written as a string is `syntax.placeholder-in-name`. A `next` adds a
  whole number to its query, `next page = jq '.page.number' + 1` (or `- 1`): a query that gives nothing gives nothing,
  which ends the feed, and a value that is not a whole number fails the page. A whole number, `true` or `false` alone
  is a query that gives itself, `stop when jq '.count' = 0`. Comparisons are in `stop when` only. The model has
  `Setting`, `FunctionCall` with its `FunctionArgument`s, `Literal` as a query, and `Next.add`; the syntax tree has
  `Placeholder`, `SettingValue`, `CallValue`, `CallArgument`, `LiteralTerm` and `Offset`. See
  [Specification language](docs/language/core.md#values).
- **Functions a deployment gives.** A provider of `io.descoped.dc.api.function.FunctionProvider` gives a name and its
  functions by name, each a `ValueFunction` from the values of its arguments to a value; it is registered with
  `provides` and `META-INF/services` and loaded once with the `ServiceLoader`. A specification calls one as a value or
  in a string. A provider is a feature the `uses` line names; one dc does not have refuses the specification at that
  line (`spec.unknown-feature`), and a call of a function its provider does not give at its place
  (`function.unknown`). A function that throws fails the step with a message that names the call and the class of
  what was thrown, never its message or a value. See [Developer guide](docs/developer-guide.md#functions).
- **What holds a setting or a call is secret.** A parameter whose default reads a setting, also as an argument of a
  call, makes a call, or reads a secret name, is secret whatever its name. So is a parameter of a function that a call
  gives a value reading a secret name of the caller, and a `var` of an item that reads one, in that function only
  (through calls in `items` and `each` and calls of feeds too), and a header of the source, a function or a login's
  request whose value reads a setting, makes a call or reads a secret name: their values are masked wherever a run
  masks a secret, and a secret parameter of a feed does not count in its page mark.
- **A dry run masks the URL of a request.** The `url` of a request a dry run tells, the function's own and the one a
  call would send, is filled in with each name that is secret, each setting and each call written as `****`, the
  source's URL too. The engine tells it, through the `Rehearsal`, as it makes the request.
- **The language is a core and versioned features, and a specification names those it uses.** The first line of
  every specification is its `uses` line, which names each feature it uses with its version: `uses api 1, jq 1`. The
  core is the `specification` block, `uses`, `topic`, `parameter` and the values; `api 1` is the HTTP collection
  (`source`, `identity`, `auth`, the functions, their lines and steps, and the terms `body`, `json-items` and
  `xml-items`); each query language (`jq 1`, `xpath 1`, `regex 1`, `css 1`) and each provider of functions (such as
  `sign 1`) is a feature of its own. Conformance is strict: a query of a language or a call of a provider the line
  does not name is refused at the word (`spec.not-in-uses`, with the hint to name it in the version dc has), a name
  of the line used as a feature of the other kind is refused at its place with what it is (`sign is a provider of
  functions, not a query language`), a text without its `uses` line first is
  `spec.missing-uses`, a feature named twice `spec.duplicate-feature`, the core named `spec.core-named`; dc refuses a
  feature it does not have (`spec.unknown-feature`, naming those it has) or a version it does not read
  (`spec.unknown-version`: a version reads a text of its major written for its minor or an earlier one), and a model
  whose `uses` does not name `api` (at the `uses` line). A specification that fails its conformance is checked no further. The model holds
  the line (`Specification.uses`, a `FeatureVersion` per feature), and the printer writes it, or reports
  `print.not-in-uses`. See [Specification language](docs/language/README.md).
- **Each feature declares its words as data, and the parser reads blocks from those tables.** The new package
  `io.descoped.dc.dsl.language` holds the tables: per word its block, what follows it, its section, whether the block
  must have it, may repeat it, which words it may not stand with, what holds without it, what it means and its
  codes. The parser reads the core and hands each line to the grammar of the feature that owns its word; the order of
  a block, the lines it must have (`syntax.missing`), those that stand once (`syntax.repeated`) and those that exclude
  each other (`syntax.excluded`) come from the same tables. No feature takes a word of the core or of another
  feature: dc refuses a query language or a provider of functions named as a word of the core or of `api`, a word
  kept for later, `core` or `api`, and a query language and a provider of functions that give one name.
- **Each feature of the language has a JSON document for tools, and the server gives it.** The document of a feature
  version (`core-1.json`, `api-1.json`, `jq-1.json`, `xpath-1.json`, `regex-1.json`, `css-1.json` in `docs/language`,
  and one for each provider of functions) says what the feature is and, for each word, the block it stands in, its
  place in the order, what follows it (a name, a string, a value, a query, a block ...), whether it is required, may
  repeat or excludes another, its default, its meaning and its codes; for a query language what a query reads and
  gives, whether it takes bindings and whether it splits; for a provider each function with its arguments; and every
  code with its meaning. It is written from the tables the parser reads (`FeatureDocument`, data-collector-dsl, with
  nothing but the JDK), never by hand, and its form is a JSON Schema 2020-12, `docs/language/feature.schema.json`,
  which the tests check every document against. `GET /language` lists the features and versions a server has, the
  query languages and providers it loaded included, and `GET /language/<feature>/<version>` gives the document of the
  version the server has when it reads the version asked for, by the rule of conformance (`/language/jq/1` on a
  server with `jq 1.2` gives the 1.2 document); a feature it does not have, or a version it does not read (`jq 1.3`,
  `jq 2`), is 404 with the list. See
  [The specification language](docs/language/README.md) and [REST API](docs/rest-api.md#language).
- **The language's documents are one per spec.** `docs/specification-language.md` is split into
  `docs/language/core.md`, `api.md`, `jq.md`, `xpath.md`, `regex.md` and `css.md`, each with its version, grammar,
  rules, codes and examples, and `docs/language/README.md`, which says how the specs are governed (a minor only adds,
  a major may remove, a new feature or major needs the owner) and lists them. The tables of words, blocks, slots and
  codes in each are written from the tables of the language, and a test fails when they differ. The Java API of the
  parser, the formatter, the reader, the printer and the checks is in the
  [developer guide](docs/developer-guide.md#the-language-in-java). The old path is not kept.
- **A query language says whether its queries split.** `QueryLanguage.splits()` (data-collector-api) is `false` for a
  language whose every query gives one value (`regex`), and goes into its document.
- **A query language and a provider of functions say what they are.** `QueryLanguage` gives its `version()`, what a
  query reads (`meaning()`) and what it gives (`gives()`); `FunctionProvider` gives its `version()`, `meaning()` and
  its functions as `ProvidedFunction`s, each with what it means, its arguments (name, `ArgumentType`: `TEXT`,
  `WHOLE_NUMBER`, `BOOLEAN` or `ANY`, and meaning), what it gives
  and its `ValueFunction`. A call with another number of arguments than its function takes is refused at its place
  (`function.arguments`).
- **What a host allows and how it speaks is a fact of the source, and dc holds it.** The block of `source` takes a
  `limits { ... }` block for the host of the source's URL and a `limits for "origin" { ... }` block for each other host
  a run reaches (a host of files, a CDN, a login's token endpoint), at most one `limits` without `for`
  (`model.duplicate-limits`). A block's lines: `at most 4 at once` and `at most 10 per second` (or `per minute`), caps
  of the host limiter (below) that it never passes, for every attempt of every request of the run to that host, from
  any page, item or login: at most so many in flight (from when an attempt is sent until its answer is in), and at most
  so many started in the time, spaced evenly; `start with 1 at once`, where the limiter starts a host it knows nothing
  of, in slow start up to the caps; `busy when status 420`, a status the source says "slow down" with, besides 429 and
  503 (cut, and paused until its `Retry-After`); `blocked when status 451`, a status that means the source blocked dc;
  and `blocked when body under 2 KB`, under which a 2xx answer is a block page (kilobytes of 1024 bytes). Each line of
  a kind once, each status once (`model.duplicate-limit`, `syntax.repeated` for `start with`), each number in its range
  (`model.out-of-range`). The checks of the model (`limits.*`) refuse a `start with` above the block's cap
  (`limits.start-above-cap`), a status both busy and blocked (`limits.busy-and-blocked`), a 2xx or 3xx as either
  (`limits.success-status`), a 401, 404 or 410 as either, which dc reads itself (`limits.reserved-status`), 429 or 503
  as busy (`limits.built-in-busy`), and a `limits for` that is not for an origin (`limits.not-an-origin`), or is for
  the source's host (`limits.own-host`) or another block's (`limits.duplicate-host`); hosts are compared, not
  origins, as the limiter keys its gates.
  The size of a block page is never read in a login's answer, nor in a 204 or a 205. A text's caps combine with
  those of the tasks running on the host, the strictest of each, and its signals read its own answers, while what they
  cause is the host's. A request waits its turn in the order the requests come, and a stop ends the wait at once. The
  model holds them as `Source.limits()` and `Source.limitsFor()` (`Limits`, `LimitsFor`, `Rate`, data-collector-api),
  the printer writes them back, the source map finds each block, and `html-list-spec.dc` shows them. How the limiter
  learns stays dc's: no text sets a factor, a window or a cool-down. See
  [Limits](docs/language/api.md#limits).
- **A busy source is waited for.** An answer `429` or `503` with a `Retry-After`, whole seconds or an HTTP date,
  pauses its host until then: no request of any run starts to it before that time (the host limiter, below), and a
  request that neither `accept` nor `retry while` takes is tried again when the pause ends, in place of the nap; a
  wait longer than `data.collector.http.retry-after.max` (`PT5M`) fails the request at once, with a message that names
  the key, and pauses the host for that maximum, since the host asked for a wait. A `429` or `503` the text takes is
  the request's answer, and its `Retry-After` still pauses the host. Without a `Retry-After`, the request backs off: at most `data.collector.http.backoff.first` (`PT1S`) after the first
  attempt, doubled after each one after it, at most `data.collector.http.backoff.max` (`PT1M`), each wait between none
  and all of that (full jitter). Either wait counts against `data.collector.http.request.retryCount`, as every attempt
  does. A dry run waits for nothing. See [Requests](docs/language/api.md#requests).
- **The host limiter: one place decides how hard dc presses a host.** Every attempt of every request, to any host,
  from any page, item, login or retry, through any fetcher, takes a place at the limiter of its host (its name in
  lower case) before it is sent and gives it back when its answer is in or it is given up; a dry run takes none. The
  limiter learns how much a host takes: a source that declares `at most n at once` starts at n, cuts when the host is
  busy or slow (a window more than twice its baseline latency, and more than 10 ms over it: less is the noise of dc's
  machine) and recovers to n; one that declares nothing starts at `data.collector.worker.threads`, its most at once.
  What a task declares, and its threads, are caps only while it runs: they combine with those of the tasks running on
  the host, and never bind a later task. Each answer is told to it as its kind: `OK` (2xx, 3xx, 404, 410, a fetch without a status), `BUSY_TOLD`
  (429 or 503 with `Retry-After`: the host is paused, the limit halved), `BUSY` (429 or 503 without it, 500, 502, 504,
  a timeout, a failed connection: the limit cut by 0.7), `REFUSED` (401 and 403; the third in a window from a host that
  answered before is a block; a `401` that renews the request's login is no refusal, one after the renewal is),
  `BLOCKED` (a `cf-mitigated`
  header, or an HTML page, by its `Content-Type` or its first bytes, to a request that accepts only JSON or XML),
  `OTHER`. Requests are spaced evenly (the median latency over the limit, with 10 % jitter), never sent in a burst,
  and served in the order they come. A failed attempt is tried again only while the host's retry budget allows (a
  tenth of its answers of the last 2 minutes, plus as many as the places of the runs on the host together, at least 3); a refused retry fails
  the request with `No response received` and a message that says so. A block fails the request that met it, and
  every request to that host fails at once until its cool-down ends (`HostBlockedException`, naming the host and
  why, never a URL); the run ends `FAILED`, and other hosts go on. Every block lifts after its cool-down; a task that
  met `data.collector.limits.blocks-per-run` blocks of a host has ended its work there, and each of its later requests
  to it fails at once, while other tasks, and tasks started later, probe the host again. The server's tasks share one
  limiter per host; a worker built alone has its own, or shares the server's with `WorkerBuilder.shareHostLimits()`.
  New keys: `data.collector.limits.block-cool-down` (`PT15M`), `data.collector.limits.wait-for-block` (`false`: a
  request to a blocked host fails at once; `true` waits out the cool-down), `data.collector.limits.blocks-per-run`
  (`2`), `data.collector.limits.idle` (`PT10M`: a host no task uses is dropped after it).
  The engine observers gain `limitChanged`, `hostPaused`, `hostBlocked` and `retryRefused` (`HostEvent`:
  data-collector-api; `limitChanged` only for a change an answer made, not one the caps of the tasks made);
  Prometheus has `dc_host_limit_cut` (the cuts an answer made), `dc_host_pause`, `dc_host_block`, `dc_host_retry_refused`
  and the callback gauges `dc_host_limit`, `dc_host_in_flight` and `dc_host_spacing_seconds`; `/health` has the
  section `host-limits`. A pause and a block are logged at INFO, a change of the limit at DEBUG, by the host's name
  alone. It replaces the per-run `HostLimits` and the per-request wait for a `Retry-After`. See
  [Architecture: the host limiter](docs/architecture.md#the-engine) and [Limits](docs/language/api.md#limits).
- **The host limiter can be seen and a block cleared.** `GET /limits` lists each host the limiter holds, with its
  state as the health section `host-limits` has it; `GET /limits/<host>` gives one host (`404` when it holds nothing
  for it); `DELETE /limits/<host>` clears the block in force of a host now, as its cool-down would (the next attempt
  probes it, one at once), logged at INFO (`409` when no block is in force). `POST /specifications/dry-run` answers
  with `limits`: the caps that would hold for the host of its request (the text's combined with the running tasks'),
  the start, the text's signals and the host's state. Authenticated as every endpoint; no URL, no header, no body.
  See [REST API: Limits](docs/rest-api.md#limits).
- **A block and what the host limiter learned outlive a restart of the server.** The server keeps each host's state
  in LMDB (`_host-limits` under `data.collector.integrityCheck.database.location`, one database `host-limits`, keyed by
  the host name): the limit, where slow start ended, the ceiling a block left, the latency baseline, a block in force
  (until, why, its count), the host's blocks so far (the next block after a restart counts on from them), when the
  host last blocked dc and when it was written; never a URL, a header or a body. Each value is JSON with a `version`
  (1); one of a version this dc does not read is ignored and logged once per host, never a failure. No call of the
  store is made under the lock of the host limiter's registry, so a slow store holds no task on another host.
  It is written at once on a block, before the request that met it fails, and on its clear; otherwise at most once a
  minute per host when it changed, and when a host is dropped from memory or the server stops. A crash loses at most
  the last minute of learning, never a block. A task that first reaches a host after a start reads it: a block still
  in force fails the request at once, saying when the block ends (the message of a request refused by a block now
  ends with `, until <time>`), unless `data.collector.limits.wait-for-block`; the host starts where it was, and a
  text's `start with` counts only for a host nothing is kept of. New keys: `data.collector.limits.forget` (`P7D`:
  after so long without a block the ceiling a block left rises again; a host not written for twice that long is
  forgotten; the ceiling no longer holds for ever; zero or negative is refused and the server does not start) and `data.collector.limits.hosts-kept` (`10000`, the host written
  longest ago dropped first). A store that cannot be opened fails the server's start; a write that fails later is
  logged at WARN by the host's name and counted, and the limiter goes on in memory. `GET /limits` also lists the hosts
  the store keeps that have no gate in memory (`"stored": true`), each host has `ceiling` and `stored`, and
  `DELETE /limits/<host>` clears a block kept in the store as well; `/health` has the section `host-state-store`
  (the store, its hosts, counted without reading them, and its failures). The store's directory is not listed by
  `GET /recovery` nor as an integrity job: both list only the directories whose name is a topic name. A worker built alone keeps the same state in memory. The store is a
  service interface of data-collector-api (`io.descoped.dc.api.limits`: `HostStateStore`, `StoredHost`,
  `HostStateForm`), with its contract tests `HostStateStoreContract` in data-collector-testutils. The test servers of
  data-collector-testutils put their LMDB under `target/test-server`, and the first of them in a JVM removes the store
  of host state there, so a build starts from nothing. See
  [Administration: the store of host state](docs/administration.md#the-store-of-host-state).
- **Several instances of dc share a host's budget.** With a shared store of host state, each host has one budget per
  egress (`host@egress`, never a URL), and each instance holds a lease on a share of it, renewed every
  `data.collector.limits.lease` (`PT10S`) and expired three periods after its renewal. The budget is the lowest
  ceiling a block left and the strictest `at most n at once` of the instances' tasks (or, with only a rate, the
  longest spacing); it is divided by use, so an idle instance gives its share away, and the shares of the live leases
  never add up to more than the budget. An instance that stops gives its leases back; one that crashes loses them by
  expiry. A block one instance meets is written at once and pauses the others within one lease; `DELETE
  /limits/<host>` clears it in the store for all. When the store cannot be reached, each host falls back to one
  request at once (logged at WARN once per outage, without a host or a setting) until it can be; the store fails
  fast then, refusing calls at once for a lease period. Instances that share a store need their clocks in step (NTP).
  Leaving a shared store for one that is not gives every host its whole budget again and the leases back. New keys
  `data.collector.limits.store` (`local`; a name no provider has fails the start, naming the stores the server has;
  a setting the provider requires that is missing fails it by its key), `data.collector.limits.egress` and
  `data.collector.limits.lease`. The new module `data-collector-limits-postgres` (`io.descoped.dc.limits.postgres`)
  is the provider `postgres`: PostgreSQL 18, a table of budgets and one of leases, a renewal locking its budget's row,
  a versioned schema it makes when absent (another version refuses the start), TLS verified by default, the password
  read with the secrets client. The image does not ship it; [Administration: several instances of dc on one
  host](docs/administration.md#several-instances-of-dc-on-one-host) says how to add it. `HostStateStore` gains
  `update(key, change)`, one atomic step over a budget (`Budget`, `Lease`), and `shared()`; stores are found as
  `HostStateStoreInitializer` providers; `HostStateStoreContract` tests leases. `GET /limits` shows each host's
  `share`, `instances` and `fallback`, and the health section `host-state-store` shows `shared`, `reachable`,
  `fallback` and `egress`. CI runs the provider's tests against a PostgreSQL 18 service.
- **Every request names dc.** A request sends `User-Agent: data-collector/<version>`, or the configuration's
  `data.collector.http.user-agent`, unless the source's headers, its login's or its own set one; before, the JDK's
  client sent `Java-http-client/<version>`. The manifests of the golden streams show it, with the version masked
  (`data-collector/*`); their contents and positions are unchanged. A dry run shows the headers of the text, and what
  dc adds beside them.
- **A request signer is a plug-in and a feature.** A deployment gives signers as a provider of
  `io.descoped.dc.api.signing.SignerProvider` (data-collector-api, new package `io.descoped.dc.api.signing`): a name,
  a version, a meaning and its signers, each with its arguments, the headers it adds and a `RequestSigner` that gets
  the request as it will be sent (`SignedRequest`: method, URL, headers, body bytes) and gives those headers. A text
  names the provider on its `uses` line and a signer with `signed by provider.signer(name = argument, ...)`: in the
  source, for every request of a function to the origin of the source's URL; on a request or a feed, in place of the
  source's; on a request of a login, for that request. Its arguments follow the rules of a call's. dc loads the
  providers once with the `ServiceLoader`, calls a signer by name only, before each attempt and after every other
  header, never in a dry run, which shows its headers as `****`; its arguments, the names they read and its headers
  are secret. A signer the provider does not give is `signer.unknown`, a missing or unknown argument
  `signer.arguments`. The provider's JSON document is `<name>-<version>.json` (kind `signers`, member `signers` in
  `docs/language/feature.schema.json`), and `GET /language` lists it. The samples' `TestSigners` (`hmac 1`) signs with
  HMAC-SHA256. See [Signers](docs/language/api.md#signers) and [the developer guide](docs/developer-guide.md#signers).
- **A fetcher is a plug-in and a feature.** A request gets its answer from a fetcher: `http`, dc's own, the
  `java.net.http` client, part of `api 1` and never named, or one a deployment gives as a provider of
  `io.descoped.dc.api.fetch.FetcherProvider` (data-collector-api, new package `io.descoped.dc.api.fetch`): a name, a
  version, a meaning, its options (`FetcherOption`: name, type, meaning, required), a check of the options a text
  writes, and `open(FetcherContext)`, once a run, which gives the `Fetcher`, whose one method fetches one attempt
  (`FetchRequest`: method, URL, headers, body bytes, options, attempt) and gives `Fetched` (final URL, a status or none,
  headers, content type, body bytes or a file, details). A text names the fetcher on its `uses` line and on a request
  or a feed with `fetch with name(option = value, ...)`, whose options follow the rules of a call's arguments. Around
  the fetch nothing changes: headers, the source's limits, attempts and waits, `accept` and `retry while`, which act
  only on a fetch with a status; a fetch without one is a success. Before the run: `fetch.unknown` (`http` named, or
  no such fetcher), `fetch.options` (an option missing, unknown, of another type, or refused by the fetcher's check),
  `fetch.credentials` (a request through another fetcher with a login or a signer, the source's too, or with a secret
  header of its own). Security: no secret reaches another fetcher than `http`. It is given only the request's own
  `header` lines, never the source's or the worker's headers, and none of them is secret; it sends them only to the
  origin of the request's URL. A fetcher that cannot be opened fails every request of the run through it at once, and
  the file of an answer that comes after its attempt was cancelled is deleted. A dry run calls no fetcher. The provider's JSON document is `<name>-<version>.json` (kind `fetcher`, member `options` in
  `docs/language/feature.schema.json`), and `GET /language` lists it after the signers. The test fetcher
  `FilesFetcher` (`files 1`, data-collector-testutils) answers from a folder of files. See
  [Fetchers](docs/language/api.md#fetchers) and [the developer guide](docs/developer-guide.md#fetchers).
- **A login can list further origins.** `for "https://files.example.no"`, a line of an `auth` block after its
  headers, repeatable, names an origin besides the source's that the login's headers may go to
  (`check.not-an-origin` for one written whole that is not an origin).

### Changed

- **A request that sets no `Accept` now sends one**, and the manifest of what it stores records it. A source that
  negotiates strictly may answer `406` where it answered before: give the type it wants with a `header Accept` line.
- **Redirects are followed by dc, one hop at a time; the HTTP client follows none.** A `301`, `302`, `303`, `307` or
  `308` with a `Location` that neither `accept` nor `retry while` takes is followed to its `Location`, resolved
  against the URL of the hop it answered (RFC 9110 15.4): a `303`, and a `301` or `302` after a `post`, becomes a
  `get` without the body; a `307` and a `308` keep the method and the body. At most
  `data.collector.http.redirects.max` hops (new, 10; `0` follows none, and the redirect is the answer, as the client's
  default was); a hop past them, one back to a URL of the chain (`redirect.loop`), one from `https` to `http` (always)
  and a `Location` that is no `http` URL fail the request at once, with `redirect.*` messages that name origins only.
  Each hop is an exchange of its own: it takes a place at the gate of its own host, with the run's limits for that
  host (the source's, its `limits for`, or the defaults), its answer is told to that host's limiter, and a failure
  anywhere fails the attempt, whose next try starts again at the request's own URL within the retry budget of the
  host that failed. A hop carries what the hop before it carried that may go to its origin: the source's (or the
  worker's) headers and the signer, which signs it anew, only to the request's own origin; a login's session to its
  origins; a request's own header that is secret by its name only to the request's origin, one that reads a secret
  only to an origin the secret is bound to, and one that holds a setting or a call and reads no secret only to the
  request's origin. What is left out is never sent and is logged once a hop at INFO,
  by name and with the origin. A login by requests keeps the cookies each hop of its own requests is given. The
  requests dc makes for an `oauth` login follow none, as before. A fetcher of a plug-in follows none either (the
  `FetcherContract` now holds it: a fetcher gives the redirect, its status and `Location`, and sends nothing to where
  it leads); dc follows one it gives, with the same fetcher, under the same rules. The manifest keeps the URL the
  request asked for, and gains `final-url` and `redirects` in its metadata when a redirect was followed
  (`FetchInfo.redirects()`, `FetchInfo.redirected(...)`, `MetadataContent.Builder.redirected(...)`); a page's `next`
  and the queries read the last hop's answer. A dry run follows nothing: a saved redirect is told by the origin it
  leads to (`DryRun.Result.redirect()`, `redirect` in the answer of `POST /specifications/dry-run`), and its steps do
  not run. The host mapping maps a redirect too, since dc resolves it against the URL it asked for. The golden runs
  and the made-up cases are unchanged. See [Redirects](docs/language/api.md#redirects).
- **A `limits for` may name a host no URL of the text goes to**, as a host a redirect leads to (a CDN of a source's
  files): `limits.unreached-origin` is gone, since a redirect dc follows can reach a host the text writes nowhere.
  A block for a host the run never sends to still limits nothing.
- **A query that fails at run time fails with a `QueryException`, in every language**, as the contract of a query
  language holds. `jq` failed with an `IllegalStateException` (a value), a `RuntimeException` wrapping jq's own
  exception (a split, whose message could show a value of the document; jq's message is not shown,
  see below), a `ClassCastException` for a document that is not a JSON object at the top, and a `RuntimeException`
  wrapping Jackson's for bytes that are not JSON; it now fails with `QueryException: A jq query reads a JSON object at
  the top of a document: 26 bytes, application/json is array` and `QueryException: Error parsing 8 bytes,
  application/json: …`, as `xpath` and `css` did. `xpath` failed with an
  `IllegalArgumentException` for a path that finds nothing or an expression that is not a node set; the message is
  the same, the class `QueryException`. A `css` query that gives an attribute, asked to split, fails with an
  `UnsupportedOperationException`, as `CompiledQuery.split` says, where it failed with an `IllegalArgumentException`.
  The check refuses such a split before a run, so no run meets it. The pins that show a run's failure moved with it
  (`ErrorPinsTest`, `QueryPinsTest`, `RequestBodyPinsTest`, `StorePinsTest`, `UpdatesQueryPinsTest`).
  `CompiledQuery.value`, `CompiledQuery.split` and `QueryLanguage.parse` say so.
- **A failure to read a document, or of a query on it, never carries the parser's message or its exception**, in
  any language: the message of Jackson, of the JDK's XML parsers, of jsoup and of jq may show a token, a name or a
  text of the document (`Unrecognized token 'abc…'`). The `QueryException` gives the document by its size and type,
  and the parser's failure by its class and, where the parser gives it, its line and column
  (`Error parsing 39 bytes, application/json: JsonParseException at line 1, column 35`), and has no cause; the same
  holds for the item streams of `jq` and `xpath` (`Error reading the JSON tokens: …`), for an XPath expression that
  cannot be evaluated, and for an XML item that cannot be written. jq's message at run time no longer goes to
  `DEBUG`: the failure names jq's exception by its class, and a dry run shows an author the values a query reads. The
  pins of a run's causes moved with it (`ErrorPinsTest`, `RequestBodyPinsTest`, `StorePinsTest`).
- **`ContentStoreContract` and `HostStateStoreContract` moved to `io.descoped.dc.test.contract`**, beside the other
  contracts of the plug-ins (from `io.descoped.dc.test.content` and `io.descoped.dc.test.limits`).
- **The API module is the plug-in API** ([The SDK](docs/sdk.md)). `data-collector-api` holds what a plug-in needs, in
  packages whose Javadoc says whether they are stable: stable are `io.descoped.dc.api` (`Processor`,
  `ProcessorProvider`), `function`, `signing`, `fetch`, `query`, `content`, `limits`, `observer`, `health`, `ids`,
  `error`, `model` and `plan`. No Jackson or service-provider-api type is in
  an exported signature, and the module requires neither transitively; a plug-in brings its own libraries. What only
  dc's own modules use moved out:
  - the HTTP client (`Client`, `Request`, `Response`, `BodyHandler`, `Headers`, `HttpStatus`) to
    `io.descoped.dc.core.http`; its static factories create the implementation, no longer found with `ServiceLoader`;
  - `Masking` to `io.descoped.dc.core.security`; `BusinessSSLResource`, and `SecretManagerSSLResource` from
    data-collector-server-base, to `io.descoped.dc.core.certificate`;
  - `Services`, `ObjectCreator` (core's own, not public) and `TerminationException` to `io.descoped.dc.core.executor`;
  - `CommonUtils` and `ConfigurationMap` to `io.descoped.dc.core.util`;
  - `CompressUtils` and `DocumentParserFeature` to `io.descoped.dc.core.document`;
  - `QueryException` to `io.descoped.dc.api.query`, and `Origin` to `io.descoped.dc.api.plan`;
  - `InjectionParameters` to `io.descoped.dc.application.server`, `BusinessSSLResourceSupplier` to
    `io.descoped.dc.server.ssl`, and `Tuple` to `io.descoped.dc.server.integrity`.
- **The plug-in interfaces take plain values.** A processor gets `Processor.Input(url, status, headers, body,
  variables)`, not the response. `FetchInfo` and `MetadataContent.Builder` take the correlation ids as `List<UUID>`
  and the headers as `Map<String, List<String>>`; `MetadataContent.manifest(list)` writes the manifest of a message.
  `QuerySyntaxException` gives its place as `QuerySyntaxException.Range`. The content store's health snapshot
  (`HealthContentStreamMonitor.ContentStreamInfo`) has no Jackson annotations: core's health resource names its values,
  and the health output is unchanged.
- **A content store and a store of host state are chosen by `name()`.** `ContentStoreInitializer` and
  `HostStateStoreInitializer` give their name with `name()` instead of `@ProviderName`, and
  `ContentStoreInitializer.open(name, configuration)` and `HostStateStoreInitializer.open(name, configuration)` create
  the store instead of service-provider-api's `ProviderConfigurator`: a name no provider has, or a required key that
  is missing, is an `IllegalArgumentException`, and a name two providers have a `ServiceConfigurationError`. Every
  installed provider is made to read its name, so a provider whose constructor or `name()` fails stops the choice
  (fail closed), with a `ServiceConfigurationError` that names its class; a provider's constructor is cheap and does
  no I/O. The server's start says which: `data.collector.limits.store` names a store that more than one provider has,
  or `data.collector.limits.store cannot be chosen` because a provider, named by its class, cannot be loaded.
- **The server's extension points.** A controller's `allowedMethods()` gives `HttpMethod`
  (`io.descoped.dc.application.spi`). `UndertowApplication.initializeUndertowApplication` takes no certificate
  supplier: the server's `BusinessSSLResourceComponent` reads `data.collector.sslBundle.secrets.provider` itself, and
  a component is given the configuration and the components before it.
- **Logins moved from `api 1` to `auth 1`.** `auth name { ... }`, a login by requests, and the line `auth name` of a
  request and a feed are `auth`'s words now: a text with a login says `uses api 1, auth 1, ...`. The examples that
  log in to Maskinporten (`altinn3-test`, `toll-tvinn-test`, the two FREG BRSV specifications) use an `oauth` login
  to `https://test.maskinporten.no/` or `https://maskinporten.no/`, Digdir's issuers, in place of an identity, a
  signed body and the old `ver2.maskinporten.no` host and `/token/v1/token` path; their golden streams are unchanged.
  The token request they send differs: the endpoint comes from the metadata, the form is `grant_type` and
  `assertion` only, and the grant holds only the claims Digdir lists, for 60 seconds. The simulated Maskinporten of
  the tests is strict as Digdir documents it: it serves its metadata, and refuses a claim it does not list, a grant
  of more than 120 seconds, an `aud` that is not its issuer, and the old host and path.
- **`FetchInfo` replaces `HttpRequestInfo`.** What a content store is given with each content
  (`ContentStore.bufferDocument`, `bufferPaginationEntryDocument`, `addPaginationDocument`) is
  `io.descoped.dc.api.fetch.FetchInfo`, a record of what the fetch gave: the fetcher's name, the URL and the URL it
  ended at, the status when it has one, the masked headers, the content type, the duration and the fetcher's details.
  `io.descoped.dc.api.content.HttpRequestInfo` is gone. A content fetched through `http` has the manifest it had,
  byte for byte (the golden streams are unchanged); one fetched through another fetcher has `fetch-info` in place of
  `http-info`. `fetch` is no longer a word the core keeps for later: it is a word of `api 1`.
- **Credentials go only to the hosts they are for.** The source's headers, and the worker's in their place, go only
  to requests of functions to the origin of the source's URL (scheme, host and port), and a login's headers only to
  that origin and to those the login lists with `for`; before, both went with every request, a next link to another
  host too. A request that names a login and goes to another origin fails before it is sent, "The login moveit is not
  for the host of this request"; where the text says the URL's origin, the check refuses it before the run
  (`check.not-for-host`). A request without a login to another origin carries its own headers and those dc adds
  only. A login's own requests go where they say and carry their own lines alone: before, they carried the source's
  headers. Without a source, the worker's headers still go with every request of a function, never with a login's
  own requests. A specification without a source whose requests use `auth` must list with `for` each origin those
  requests go to, or each such request is refused: with no source, a login's headers go only to the origins it
  lists. A redirect carries only what may go to the origin it leads to (see *Redirects are followed by dc*). The
  client certificate of a bundle is
  still offered to any server that asks; it is not a secret. The golden runs are unchanged: every example sends its
  credentials to its source's origin or in a login's own requests. See
  [Where credentials go](docs/language/api.md#where-credentials-go).
- **Values have types.** A value of a specification (a `var`, a header, a line of an identity, a body, a state value)
  can be a whole number (`var pageSize = 20`, `-1`) or `true` or `false`, besides a string and an expression; the
  model holds it as a `Literal` (`io.descoped.dc.api.model`), and the printer writes it back as written. A query
  result keeps its type: jq gives a whole number as a `Long` (also one written `2.0`) and any other number as a
  `BigDecimal`, a boolean as a `Boolean` (before, `null`), a string as a `String` and `null` as `null`, and an object
  or an array `null` as before; XPath, regex and `body` give text; an expression in a query (`as n | ${...}`) gives
  its value with its type. `next` values, call arguments, an item's `var` lines, the cursor and bindings keep the
  type, so the cursor is a number on every page (before, a number on the first page and text after) and an `until`
  compares numbers: moveit's `until ${nextPage > totalPages}` compared two texts, and `"10" > "9"` is false. Written
  into a text (a URL, a header, a body, a content key, a state value, the position of a page) a number is its decimal
  text, a whole number without a fraction (`5`, never `5.0`), and a boolean `true` or `false`, so the examples send
  the same requests and write the same stream. `cast.toLong`, `toInteger`, `toFloat` and `toDouble` read a number as
  well as a text. The examples drop each `cast.toLong(...)` the types make needless. A dry run gives a number as a
  JSON number. See [Specification language](docs/language/api.md#queries).
- **The Descoped libraries are at their latest releases**, and no dependency is a SNAPSHOT: rawdata-client 3.2.1
  (was 3.2.0-SNAPSHOT), service-provider-api 3.1.1 (was 3.0.1), dynamic-configuration 3.2.0 (was 3.1.0) and
  secrets-client 3.1.0 (was 3.0.0). encryption-util stays at 3.0.1, so the content key is derived as before and
  content encrypted before is read the same.
- **Secrets stay off the Java heap.** dc reads the encryption key and salt and the secrets of a certificate bundle with
  secrets-client 3.1, which keeps them, and the credentials that reach them, in guarded native memory (`Secret`, read
  inside its callback and closed). The encryption key and salt reach the heap only as the arrays the JDK derives the
  content key from, wiped as soon as it is derived; a bundle's secrets as the copies the JDK's `KeyStore` and
  BouncyCastle read, wiped once its `SSLContext` is built.
- **The encryption key and salt come from a secret store.** `rawdata.encryption.secrets.provider` names a
  secrets-client provider (`mounted`, `google-secret-manager`, `aws-secrets-manager`, `safe-configuration`), every
  other `rawdata.encryption.secrets.*` key is given to it as its own `secrets.*` key, and `rawdata.encryption.key` and
  `rawdata.encryption.salt` are always the names of the two secrets, never their values. Encryption still fails
  closed: no provider or an unknown one, a provider that cannot start, or a key or salt that is not named, not found
  or empty stops the store from being created.
- **A certificate bundle comes from any secret store.** `data.collector.sslBundle.secrets.provider` names the
  secrets-client provider the server reads its one bundle from, instead of `data.collector.sslBundle.provider`, and
  every other `data.collector.sslBundle.secrets.*` key is given to it as its own `secrets.*` key. Google Secret Manager
  is reached with the metadata server's credentials or an `authorized_user` file (Application Default Credentials).
- **The server image ships four secret stores**: the secrets-client providers `mounted`, `google-secret-manager`,
  `aws-secrets-manager` and `safe-configuration`, as run-time dependencies (was `google-secret-manager` only, and
  core's `safe-configuration`).
- **The images have OpenSSL 3.** The regular, distroless and debug images are built on Google's distroless `base`
  images of Debian 13 instead of `base-nossl`, so `libssl.so.3` and `libcrypto.so.3` are there for the Google and AWS
  providers, which speak TLS and sign through OpenSSL.
- **`java` gives the secrets client native access.** `--enable-native-access=io.descoped.secrets.api` is in
  `docker/java.args` and `docker/check.args` (all three images), in `build-and-run.sh` and in every test JVM that
  reads secrets: without it a secrets client refuses to start. A container needs a locked-memory limit that holds
  the secrets (`--ulimit memlock`), or `secrets.memory.lock=preferred` for the provider; the Compose setup with
  encryption raises the limit. See [Administration](docs/administration.md#secret-stores).
- **The Compose setup `filesystem-secrets` encrypts with mounted files.** Its key and salt are the files `key` and
  `salt` that the `mounted` provider reads from `/secrets`, which its start targets create; a certificate bundle from
  Google Secret Manager is optional, in `application-override.properties`.
- **The server runs with JDK 27's preview features on.** `java` starts the server and the check of the image with
  `--enable-preview` (`docker/java.args` and `docker/check.args`, so all three images), and `build-and-run.sh` does
  too. Whoever starts the server's jars with a `java` of their own must give it `--enable-preview`. The build turns
  them on as well: javac, Javadoc and every test JVM. dc uses them only for structured concurrency
  (`StructuredTaskScope`).
- **The engine runs the model of a specification.** A worker is built from the model alone: the check of the
  specification, the processors, the HTTP client, the topic and the content store, and nothing in between. The run
  is a structured task scope: every page and every entry runs on a virtual thread of its own, a stop or a failure
  cancels everything the run started, and when the run returns nothing of it still runs. One writer owns every write
  to the stream. The run starts no platform thread of its own, and a worker makes no thread pool.
- **`data.collector.worker.threads` is the most entries a run works on at once.** Each entry takes one place,
  whatever it calls, to any depth, and gives it back when it is done; a page takes none, so a page read ahead can be
  asked for beside the entries of the page before it. Before, it was the size of a thread pool that pages and entries
  shared, and `json-items` took two threads for each entry. `data.collector.parallel.queueBuffer.threshold` makes
  `items` wait for the entries it started after every that many entries of a page split by a query; not set, or 0,
  it does not wait.
- **A step reads its own function's response, and a call gives nothing back.** A request function's steps read the
  response it fetched, so a call nested to any depth reads what its own function fetched, and a step after a `call`
  reads its own function's `next` values, items and response. A call reads its arguments from the document of the
  step it is in: its function's response, the item, or the element of an `each`; an `each` splits the document of its
  step. A called function gives no `next` value and no variable a `process` step set back to its caller. Before, a
  step after a call read the called function's response, an argument under an item was read from the item at any
  depth, and a called function gave its `next` values back.
- **A diagnostic of a text or a query is placed at the text itself.** Its address is the part of the model that
  holds the text (a request's `url`, a store's `key`, a query's `text`, a header's value, a body's `value`, an
  identity's `issuer` at the body's `sign`), which the source map finds, so `PUT /tasks`,
  `POST /specifications/validate` and the check of the image give the line and column of the text. Its code, message
  and range are as before; a fault of a query is reported once. Before, it was placed at the function it is in.
- **The message of a range of `accept` that holds no status code dc knows** says so: "The range 100..199 holds no
  status code dc knows" (`lower.unknown-status`).
- Core no longer depends on ClassGraph.
- **A specification the check finds an error in is refused by `WorkerBuilder.build()`** with a `PlanException`,
  which carries the diagnostics and lists them in its message, one per line. A start function the specification does
  not have is one of them (`check.no-start-function`); before, it was an `IllegalStateException`
  (`Start function is incorrect!`).
- **A call of a function the specification does not have, and functions that call each other in a cycle, are
  refused by the check**, with the diagnostics `check.unknown-function` and `check.cycle` at the call's address.
  Before, an unknown function was an `IllegalStateException` when the specification was built, and a cycle ended in
  a `StackOverflowError`.
- **`PUT /tasks` answers a specification it refuses with `400 Bad Request` and the diagnostics**, as JSON
  (`{"diagnostics":[...]}`, each with its severity, code, address, field, range, line, column and message), and
  creates no task. Before, it answered `500` with no useful body. An empty body is one diagnostic,
  `specification.empty`. A specification that names a processor (`process.unknown-processor`) or a certificate
  bundle (`security.unknown-bundle`) the server does not have is refused the same way.
  `WorkerService.createOrRejectTask` takes the model of a specification, and throws a
  `RefusedSpecificationException` with the diagnostics.
- **The server takes a specification as text.** The body of `PUT /tasks` and of `POST /specifications/validate` is
  the text of the [specification language](docs/language/README.md), as UTF-8; JSON and YAML are not read.
  The text is read into the model, and a mistake of the text (`syntax.*`, `model.*`) is answered with the reader's
  diagnostics; otherwise the model is checked and compiled, and the answer holds every diagnostic, errors and
  warnings. A warning alone does not stop a task. No answer and no log line shows the text of the body.
- **The answer says where a diagnostic is in the text:** `line` and `column`, from 1, beside `range`. A mistake of the
  text is at its own place; a diagnostic of the checks on the model or of the limits of dc is at the part, step or
  function its address names; a diagnostic of a text or a query is at the text. Both are `null` when the place is
  not known. See [REST API](docs/rest-api.md#the-diagnostic-object).
- **The example specifications are text:** `examples/specs/<name>.dc` and the server's `worker.config/page-test.dc`,
  in the specification language. The make targets of `examples` send them as the body of `PUT /tasks`.
- **A processor or a certificate bundle the worker does not have fails `WorkerBuilder.build()` with an
  `UnresolvedNameException`**, an `IllegalStateException` whose `code()` names which. Before, an unknown bundle was an
  `IllegalArgumentException`.
- `printConfiguration()` logs the specification as the canonical text of its model, not as YAML, with the value
  masked of every header, variable, state entry, claim and URL query parameter whose name is secret, when the check
  finds no error. Before, the log held a literal `Authorization` value as the specification gave it.
- **A `Processor` has one method, on plain values.** `process(Processor.Input)` is given the response of the
  function the `process` step is in and the variables the step sees (`Processor.Input`, a record, so it can grow),
  and returns the variables it sets as a map, which the later steps of the function see. Before, it was
  `process(ExecutionContext)`.
- **A `process` step names its processor.** The name is that of the processor's provider, or the qualified name of
  a class registered with `WorkerBuilder.processor(Class)`. The worker resolves every name once, when it is built,
  and `build()` fails for a name that is neither. Before, the name was looked up when the step ran. No name is turned
  into a class by loading it.
- **`printConfiguration()` is the one way to log the specification.** The server's key for it is
  `data.collector.print-specification` (before: `data.collector.print-execution-plan`); it logs the masked canonical
  text of the model of each task's specification.
- **Expressions are compiled once per run, by one compiler.** The JEXL engine and its sandbox are in
  data-collector-core (`io.descoped.dc.core.el`), which exports the package to JEXL only; data-collector-api keeps the
  service interface `ExpressionFunctions` and no longer depends on JEXL. `WorkerBuilder.build()` compiles every text
  the run evaluates, and the specification's headers and variables, once, and the threads of the run share what it
  compiled. How each value is evaluated is unchanged by this; when the specification's variables are evaluated
  changed (below). The message of a JEXL
  exception names the Java class and line that parsed the expression, which are now in core.
- The `ExpressionFunctions` providers are loaded when the worker is built, as the first expression is compiled.
  Before, they were loaded when the first expression was evaluated.
- **An expression ends at the `}` that closes it.** Braces inside an expression nest, and a brace inside a quoted
  string of the expression (`'...'`, `"..."` or in backticks) does not count, so `${ {'a': 1}.a }` and `${x == '}' ? 1
  : 2}` are each one expression. The text after an expression is kept as it is written: `${id}}` gives the value of
  `id` followed by `}`. Before, an expression ended at its first `}`, and every `}` right after it was dropped, so
  `${id}}` gave the value of `id` alone.
- **A wrong expression refuses the specification when the worker is built.** `WorkerBuilder.build()` throws a
  `PlanException` with one diagnostic for each wrong expression in a text a run evaluates or in a header or a variable
  of the specification: `expression.syntax` for an expression that JEXL does not parse or that is empty (`${}`), and
  `expression.unterminated` for a `${` that nothing closes. A diagnostic names the address of the part of the model
  that holds the text, the field (such as `url` or `headers[Authorization]`), the offsets of the problem in the
  text, and shows the expression. A wrong text is reported once. Before, the worker was built, and an expression that
  did not parse failed the run when its step was reached; an empty `${}` and a `${` that nothing closed were kept as
  text in most fields and failed in the others.
- **The JWT grant evaluates no variable.** The issuer and the time to live of an identity are templates over the
  run's variables as they are. Before, the producer took the current value of every variable of the run, also one a
  response gave, and evaluated it as a template, so text that came from outside could run as an expression, and a
  variable that was not text failed the grant with a `ClassCastException`. The examples' grants, which declare
  `clientId` and the time to live as `${ENV...}`, send what they sent.
- **The specification's variables are evaluated once, when the run starts.** Before the start function runs, the
  worker evaluates each `var` of the specification in the written order: a text that holds an expression becomes the
  value of its first `${...}`, with its type, and any other value is kept as it is. An expression reads the variables
  written before it with their evaluated values, the variables given to the worker, `ENV`, the functions and
  `contentStream` on the run's topic. The values are the run's variables, so every step sees them. A variable that
  fails fails the run before any request, with an `EvaluationException` that names the variable and shows no value.
  Before, a `Paginate` evaluated the variables each time it started, each over the written texts of the others, and
  laid them over its context, so they replaced a value the run had given a variable of the same name; every other
  step, one before the first paginate too, used the written text. A `contentStream` resume mark in a variable is read
  once, when the run starts. The info log line "Evaluate global configuration variable", which a paginate start wrote
  for each variable, is gone.
- **A variable given to the worker is a value** (`WorkerBuilder.variable`). It is used as it is and never evaluated,
  also a text that holds `${...}`, and it wins over the specification's variable of the same name for the whole run;
  that variable is then not evaluated. Before, a paginate's start laid the specification's variable over it, and a JWT
  grant evaluated it as a template; when the specification had a JWT grant, the worker refused a variable given to it
  that held a wrong expression.
- **A query's text is never a template; a value reaches a query through a binding.** A jq and an XPath query have
  bindings, `with { name }` or `with { name = variable }`: each maps a name in the query to a variable of the run, and
  the query reads the variable's value as `$name`, with its type (in jq a text is a string, a number a number, a
  boolean a boolean, a JSON node itself and `null` is `null`; in XPath a text, a number or a boolean, and no `null`).
  A bound variable the run has not set, and in XPath one that is `null`, fails the step with a message that names the
  binding and the variable. A `${` in the text of a jq or an XPath query refuses the specification when the worker is
  built (`query.template`), and so does a binding on the split of an `each`, or on a query under it, which is
  evaluated without the run's variables (`query.binding-out-of-scope`), and a binding whose name a query cannot read
  as `$name` (`query.binding-name`). Before, every `${...}` in a jq or an XPath text was filled as a template with the
  run's variables at each evaluation, and then the query was compiled. Moveit's example, whose query found the root
  folder with `"${rootFolder}"`, binds `rootFolder` instead and collects what it collected.
- **A query is compiled once, and a wrong one refuses the specification when the worker is built.** A jq query and a
  regular expression are compiled once per run, when the worker is built, and the threads of the run share them; an
  XPath expression is checked then and still compiled each time it is evaluated. A query that does not compile is a
  diagnostic `query.syntax` at the query's address, with the field `text`, a message that names the language and
  shows the query and the library's problem, and the offsets where jq or the regular expression found it. Before, jq
  and XPath compiled the query at each evaluation, regular expressions were kept in a cache that never shrank, and a
  query that did not compile failed the run when its step was reached.
- **A null in a template stops the step.** When an expression of a template evaluates to `null`, the step fails with
  an `EvaluationException` that names the field and shows the expression, never a value, as in
  `The expression ${nextPage} in url is null: a null cannot be written into a text`. This holds for every template dc
  uses as text: the URL, a request header, a body text, a content key, a state value of a `store`, and the issuer and
  the time to live of a JWT grant. A URL, a header or a body with a null is never sent, and
  a content key or a state value with a null is never published. Before, the `null` became the text `null`, so a
  request asked `...?q=null` or sent `Bearer null`. A JWT time to live written as the text `null` is no longer a
  missing time to live: it is a text that is not a number.
- **The specification's request headers are templates.** Each value of a header of the specification is
  filled at each request, in the request's scope, as a value of the request's own headers is: a variable
  that changes gives each request its value, a header without `${...}` is sent as written, a `null` stops the step,
  and a secret header is masked as before. A wrong expression in one refuses the specification when the worker is
  built, with a diagnostic without an address and the field `headers[name]`. A header both the specification and the
  request have is still sent with both values, the specification's first. The headers given to the worker
  (`WorkerBuilder.header`) are values, sent as written, and only when the specification has none. Before, the
  specification's headers were sent as written, and a paginate laid them into its context's state.
- **The engine's events carry what a worker's health shows.** A `NodeEvent` names a function by its kind and id,
  with the id of the worker that runs it. New events tell the rest: `runStarted`, with a `RunEvent` (the worker, when
  the run started, its start function, its topic, the HTTP timeouts, the number of entries it works on at once, the
  name of its certificate bundle, and the specification's headers with the values of secret headers masked);
  `runEnded`, with the outcome, when it ended and the failure, the last event of a run; `attemptFailed` for each
  failed attempt of a request; `requestCompleted`, with how long the attempts of a function's request took;
  `paginateStarted`, with the read-ahead; `pageStarted` and `pageEntriesCompleted`;
  `positionsExpected` and `positionsCompleted`, with their counts; `positionsReleased`, with the first and the last
  position of the positions released in order (a `PositionEvent`); and `positionRead`, the last position of a topic
  read from the content store. `entryFannedOut` names the step kind `Items` and the id of its function. The server
  adds an observer to the engine for a while with `EngineObservers.instance().add(observer)` and removes it with
  `remove`. The health output is unchanged.
- **A worker's health is built from the engine's events.** `HealthWorkerMonitor` is an engine observer of one worker,
  known by its id; the server adds it to the engine observers when the worker starts and removes it when the worker
  finishes. Core exports `io.descoped.dc.core.observer` to the server, so that it can add one. The worker no
  longer updates it. It is made with the worker's
  id and the content store's monitor: `new HealthWorkerResource(workerId, contentStore.monitor())`, added to the
  server's health with `HealthResourceFactory.addHealthResource(id, resource)`. Two values of the health output
  change. `start-function` is the kind of the start function (`Paginate`), where it was the name of a Java class
  (`io.descoped.dc.api.node.Paginate`). A worker's start position is the first position it published: when the
  first publish fails, it stays empty instead of naming the position that was not published.
- **A feed replaces `paginate` and the request it called.** `feed name "url" { request lines; start name = value;
  steps; next name = query; stop when value op value }` asks for a source page by page: the URL reads the paging
  value, `start` gives the first one (or `start name = get "url" query` asks for it), `next` reads the next one from
  the page, and the optional `stop when` compares two values of the page with `=`, `!=`, `<`, `<=`, `>` or `>=`. A
  text that reads as a number (XPath, regex and CSS give text) is that number, so `"2" >= "10"` does not hold; `<`,
  `<=`, `>` and `>=` compare numbers only, and fail the page on any other value with a message that names the feed and
  the side, never the value; `=` and `!=` compare two numbers as numbers and anything else as it is. A feed ends where its `next` gives `null`, where a page has no items, or where its `stop when`
  holds, and nowhere else. A feed's variables are those of the call of it, the same on every page. The model has
  `Feed`, `Start`, `Stop` and `Comparison` (`io.descoped.dc.api.model`); the syntax tree `Feed`, `Start`, `Next`,
  `Stop` and `Comparison`; the reader, the printer, the formatter, the source map (`loop:start`, `loop:next:query`,
  `loop:stop:left`) and the random models carry feeds. New checks: `check.next-name`, a `next` of another name than
  the `start`; `variable.paging-unread`, a feed whose URL does not read its paging value; and `variable.unset` for a
  `start`, `next` or `stop` that reads a value no call path sets. Every example in `examples/specs` and `page-test.dc`
  is a feed now; the fresh golden runs are unchanged. See
  [Specification language](docs/language/api.md#feeds).
- **Resuming is dc's.** Each complete page of a feed is kept in `<topic>-pages` under its page mark, a JSON object of
  the feed's id, a hash of the values its request reads besides its paging value, the page's paging value and the
  next one (`{"feed":"enheter","values":"…","page":4,"next":5}`); the content key stays `page`. The values are the
  variables and the `ENV` keys the feed's URL and its own headers read, by their values; a header, a variable or a key
  whose name is secret is left out, so no digest of a secret reaches the stream and a new token resumes the feed. A
  later run of the same feed with the same values starts from the mark's next paging value, or from the page itself
  when the feed ended there, and writes nothing twice. A mark longer than a position of the content store
  (`rawdata.limits.max-position-bytes`) fails the feed at its page, with a message that names the feed and the limit. Before, a specification computed where to resume with `contentStream` in a
  variable, and the page topic's positions were the cursor's values. A feed always keeps its pages. The golden files
  of the pages have the new positions, and the resumed golden runs of FREG and Sirius give the stream of a fresh run;
  those of the HTML list and MoveIt resume at the page after the last one kept, not on it.
- **The entry limit, the read-ahead and the logging of responses are settings of the task**, not lines of the text:
  see *A task has settings* above. A feed reads no page ahead unless the task says so.
- **Events and health name feeds.** The event `paginateStarted` is `feedStarted(NodeEvent, int readAhead)`, a
  function's kind is `Feed` (`start-function` in the health output, the `runStarted` event), and the request of a
  feed's page is told as `Get` with the feed's id. A resumed run that writes nothing has no `last-position` in its
  health: the page mark it resumes from is not a position of the stream.
- **The dry run of a feed** tries one page of it (`function=<feed id>`): its paging value is the variable of its name,
  when given, or its start's value; a feed whose start is a request needs it given. The answer has `next`, the next
  paging value, and `ends`, whether the feed ends at the page, in place of the `next` values by name and `until`;
  `keptPage` is the page mark, its `page` and `next` masked as `next` is when the paging value's name is secret.
- **A start of `null` asks for no page.** Before, a paginate whose cursor was `null` asked for its first page all the
  same, and failed there, since a `null` cannot be written into a URL.

- **A function sees only what it is given.** Its parameters, the specification's parameters, a feed's paging value,
  an item's key and variables, and what a `process` step in it set; nothing of its caller. Each function is checked
  once, on its own, whatever calls it, and `variable.unset` says what a function sees. Before, a called function saw
  every variable of its caller. The examples pass what each function reads as arguments; their golden streams are
  unchanged.
- **An item's key is `key`**, not `position`: `store "${key}"`, `call doc(id = key)`. `position` is a name like any
  other, and the limit that refused it as an item's variable (`lower.reserved-name`) is gone.
- **A feed's page mark counts its parameters only.** The `values` of a page mark are the hash of the feed's declared
  parameters, by name and value, leaving out a parameter whose name is secret and one that a header of a secret name
  of the feed reads. A key of `ENV` and a variable of the specification the URL reads no longer count: a run with
  other such values resumes the feed as the same, unless its topic reads them. The golden page topics have new
  `values` hashes, and the same pages; the golden streams are unchanged.
- **The server runs one task per topic, not per specification.** A task whose topic, filled with its parameters, or
  page topic a running task writes to is answered `409`; the same text runs for two topics at once
  (`?event=utkast`, `?event=fastsatt`). The topic is found without building the worker
  (`Worker.topic(model, parameters, configuration)`), so a task that is refused builds nothing.
- **A parameter's default is evaluated when the worker is built**, not when the run starts: one that fails fails
  `WorkerBuilder.build()` with a `ParameterException` (an `IllegalArgumentException`) that names the parameter and
  shows no value, and the server answers `PUT /tasks` `400` with that message; a dry run refuses it. No topic is
  opened. So does a topic that the values fill in with a null, or make no topic name; that message does not show the
  topic. Any other failure of the build, a wrong `data.collector.*` value among them, is still `500`.
- **The source's headers read the parameters only.** Before, a header of the specification was filled in the scope
  of each request, with the request's variables. A header that needs a value of the request is a header of the
  request. The check finds a source header that reads any other name (`variable.unset`, field
  `source.headers[<name>]`).
- **The dry run's body** has `parameters`, the values of the specification's parameters as a task gives them, and
  `arguments`, the function's arguments and a feed's paging value, in place of `variables`. A parameter of the
  function no argument gives, and an argument it does not take, refuse the dry run.
- **The two Sirius examples are one**, `ske-sirius-person-spec.dc`, with `parameter event = "utkast"`; its golden
  runs run it as it is and with `event=fastsatt`. Every example is written with a source, parameters and functions
  that say what they take.
- **The examples read settings and add with `next`.** Every `${ENV.'...'}` is a `setting '...'`: the issuer and the
  time to live of the identities of `altinn3-test-spec.dc`, `ske-freg-brsv-bulk-uttrekk-spec.dc` and
  `ske-freg-brsv-konsument-test-spec.dc`, and `appId` of `altinn3-test-spec.dc`; `moveit-test-spec.dc` reads its
  credentials as two parameters whose defaults are settings, `${username}` and `${password}` in the body of its login.
  Every next page that was `q as n | ${n + 1}`, or `${cast.toLong(n) + 1}`, is `q + 1`
  (`enhetsregisteret-test-spec.dc`, `enhetsregisteret-updates-spec.dc`, `moveit-test-spec.dc`,
  `ske-sirius-person-spec.dc`), and `${batch + 1}` is `batch + 1` (the two bulk extracts). A state value that was
  `${name}` is the string `"${name}"` (`altinn3-test-spec.dc`, `html-list-spec.dc`). The golden streams are unchanged.
- **A parameter's default is its value.** A string default is its text, filled in with the parameters written before
  it; before, a default that held an expression was the typed value of its first `${...}`. A default of a whole
  number, `true` or `false` is a `Long` or a `Boolean`, a setting its text, and a call what its function gives. A
  default that cannot be had (a name in it that holds nothing, a function that fails) fails the build as before.
- **A null names what is null.** A value that cannot be written into a text fails the step with
  `The name x in url is null`, `The setting 'x' in url is not set` or `The call p.f in url gives nothing`, then
  `: a null cannot be written into a text`; before, the message showed the expression.
- **Any status code is a whole number.** `accept` takes every code of its ranges from 100 to 599
  (`accept 200, 429`, `accept 200..299`), not only those dc had a name for; before, `accept 429` took nothing.
  `HttpStatus` (data-collector-api) names every code of RFC 9110 and the IANA registry, 429 among them, and only gives a
  code its reason phrase in a message (302 is `Found`, 413 `Content Too Large`, 414 `URI Too Long`).

### Removed

- **The simulated closed sources from `data-collector-testutils`** (Maskinporten, FREG, Sirius, Toll, Altinn, MOVEit,
  and `Simulator.maskinporten()` and its like): they are in `data-collector-simulators`, a module of dc's own tests
  that is not published. Another module of tests gives the test server sources of its own with `SimulatedSources`.
  So is HelseID's shape of the scripted issuer (`OAuthProvider.helseId()` is `HelseIdShape.apply` there).
  `OAuthProvider.metadata` and `jwks` now add a change to the ones before it, until `reset()`.
- **`data.collector.http.followRedirects`**, the client's redirect policy (`Client.Redirect`,
  `Client.Builder.followRedirects`), and the refusal of a run with credentials when it was set
  (`security.redirects-with-credentials`, `Worker.REDIRECTS_WITH_CREDENTIALS`): the client never follows a redirect,
  and dc follows each hop under the origins of the credentials, so the refusal is no longer needed.
- **`JsonParser`** (data-collector-api): dc's code uses Jackson's `ObjectMapper` itself. **`CorrelationIds`**, which
  was always empty: a list of ids. `MetadataContent.getElementNode()`, and the gzip half of `CompressUtils`, which
  nothing used.
- **Identities and signed bodies.** `identity name jwt { bundle, issuer, audience, scope, ttl, claim }` and
  `body form|text sign name as NAME "..."` are gone from `api 1`, with the model's `JwtIdentity` and `Sign`, the
  codes `model.duplicate-identity`, `model.duplicate-claim`, `print.duplicate-identity`, `check.unknown-identity`
  and `lower.reserved-name`, and the settings `*.jwtGrant.expiration` of the examples and profiles: an `oauth` login
  says what they said. With them goes an odd behaviour the engine kept: every line of an identity was sent again as a
  claim under its own name (`JwtGrantPinTest`, `SigningPinsTest`), which Maskinporten refuses.
- **`var`, `require`, and the header lines of a specification.** `parameter` replaces a `var` of the specification
  (an item's `var` lines stay), a call gives what a function takes in place of `require`, and the `header` and
  `certificate` lines of the specification are lines of its `source`. `WorkerBuilder.variable` is gone with them:
  `WorkerBuilder.parameter` gives a declared parameter a value. The model's `Specification` has `parameters` and a
  `Source` in place of `variables`, `headers` and `certificate`, and a `Call` has no `require`.
- **Two odd behaviours of the engine.** A call's argument hid the specification's variable of the same name in the
  function it called (`ExpressionCallSitePinsTest`, `JwtGrantPinTest`): a name is one value now
  (`check.name-taken`). And a call that required a name its caller did not set failed only when the run came to it:
  a name passed alone that the step does not see is refused before the run (`ErrorPinsTest`).
- **A key or salt in dc's configuration.** `rawdata.encryption.key` and `rawdata.encryption.salt` no longer hold the
  password and the salt themselves, and the keys `rawdata.encryption.provider`, `rawdata.encryption.gcp.projectId` and
  `rawdata.encryption.gcp.serviceAccountKeyPath` are gone.
- **The secrets provider `dynamic-configuration`**, which secrets-client 3.1 no longer has, from every module.
- **Service-account key files for Google Secret Manager**, which secrets-client 3.1 refuses:
  `data.collector.sslBundle.gcp.serviceAccountKeyPath` and `rawdata.encryption.gcp.serviceAccountKeyPath` are gone,
  as are `data.collector.sslBundle.provider` and `data.collector.sslBundle.gcp.projectId`.
- `SecretManagerSSLResource.getResourceProvider()` and `hasResourceProvider()`, which nothing called.
- `HealthResourceUtils.updateMonitorLastPosition`, which reached the core module's health monitor by reflection.
- `HealthResourceFactory.createAndAdddHealthResource(UUID, Class)`, which made a resource by reflection. The setters
  of `HealthWorkerMonitor` are gone: it is told by events only.
- The annotations `@Handler`, `@SupportHandler` and `@CompositionHandler` (`io.descoped.dc.api.handler`), and
  `Handlers.createCompositionHandlerFor`, which no handler used.
- `io.descoped.dc.api.el.ExpressionLanguage`, and from data-collector-api `ELCast`, `ELConvert`, `ELContentStream`,
  `EvaluationException` (`io.descoped.dc.api.el`) and `EvaluateLastContentStreamPosition`
  (`io.descoped.dc.api.content`): they are part of the engine, in core.
- The JSON and YAML form of a specification: a specification is no longer read or written as JSON or YAML, and dc
  no longer depends on jackson-dataformat-yaml.
- **The Java form of a specification.** A specification is its text, read into its model
  (`io.descoped.dc.api.model`). The Java API has no nodes (`io.descoped.dc.api.node`), no node builders
  (`io.descoped.dc.api.node.builder`, the factories of `io.descoped.dc.api.Builders`), no `Specification` built from
  nodes, no plan of nodes, no node handlers (`io.descoped.dc.core.handler`), no `Executor` and no
  `ExecutionContext`. `Processor.process(ExecutionContext)`, `Worker.context()`, `WorkerBuilder.globalState`,
  `WorkerBuilder.state`, `WorkerBuilder.getSpecification`, the `WorkerBuilder.specification` of a built specification
  or a builder, and `SpecificationCheck.modelDiagnostics()` and `compileDiagnostics()` are gone. `Worker.run()`
  returns nothing, and `Worker.runAsync()` a `CompletableFuture<Void>`.
- **The node metrics and events.** `dc_node_duration` and `dc_node_failure`, and the engine observer's
  `nodeStarted`, are gone: the engine runs functions and steps, not nodes. The request, page, position, worker and
  content store metrics are as before.
- **The diagnostic `plan.too-large`.** A model whose functions call each other very often is compiled, each function
  once, and runs; before, it was refused when the plan, which repeated a function at every place that called it, had
  more than 100 000 steps.
- **`paginate`**, with its `cursor`, `until`, `read-ahead` and `keep-pages` lines and the `call` of its page, and the
  model's `Paginate`, `Cursor`, `Condition`, `IsNull` and `IsTrue`: a feed says it (see *Changed*). `next` is no longer
  a step of a request function: a feed's `next` gives its paging value, and a login's `next` lines are as they were;
  `check.nested-next` is gone with it.
- **`limit n entries`** in a specification, and the model's entry limit: the limit is a setting of the task.
- **`console`**, the step that logged a response, and the model's `Console`: the task's `debug` setting logs each
  response.
- **`contentStream`**, the expression functions that read a topic's last position and last page position: where a
  run resumes is dc's. The event `positionRead`, which told that an expression read a last position, is gone with it.
- **Two odd behaviours of the engine.** A failure of the expression of an `until`, and an `until` that was not a
  boolean, which failed the run (there is no `until`); and the call of a page after the first reading its arguments
  from the response of the page before it (a feed's variables are those of the call of it, the same on every page).
- **JEXL, and every expression with it.** `${...}` outside a string, the expression language in its sandbox (core's
  `io.descoped.dc.core.el`: the compiler, the sandbox, `CompiledTexts`, `VariableReads`, `ExpressionScope`), `ENV` (a
  setting reads the configuration), `cast` (the types do what it did), `convert` with `convert.utcDateToEpoc`, which
  no example used, and `as n | ${...}` in a query are gone, with the model's `Expression` and `Eval`, the syntax
  tree's `Expression` and `ExpressionTerm`, `Tokens.expression`, `io.descoped.dc.api.el.ExpressionFunctions` (a
  `FunctionProvider` replaces it) and the dependency on Apache Commons JEXL. So are the codes `expression.syntax`,
  `expression.unterminated`, `syntax.unclosed-expression`, `syntax.expression-in-name`, `model.as-without-expression`,
  `model.expression-without-as`, `model.escaped-expression` (now `model.escaped-placeholder`) and
  `print.unbalanced-expression`. A value no longer reckons, compares, branches or calls a method: a query language
  reckons (`jq '.page + 1'`), a `next` adds a whole number, and `stop when` compares. This replaces what the entries
  above say of expressions, of their compile and of their sandbox.
- **Two odd behaviours of the engine.** The fields of an identity other than the issuer and the time to live, and its
  claims, were sent in a JWT grant as written (finding N10): every field and claim is filled in now, as every value is
  (`JwtGrantPinTest`, `SigningPinsTest`). And a multipart body sent its parts as written: a part's value and file name
  are filled in now, and checked as every value is (`RequestPinsTest`, `EngineNodeKindPinsTest`,
  `ModelVariablesTest`).
- **`lower.unknown-status`, and the lists of known codes.** A range of `accept` holds any status code, so the check
  that a range held a code dc knew is gone, with `LimitCodes.UNKNOWN_STATUS` and `HttpStatus.okCodes()`,
  `redirectionCodes()`, `clientErrorList()`, `clientErrorCodes()`, `serverErrorCodes()`, `isOk`, `isRedirection`,
  `isClientError`, `isServerError` and `range`.

### Fixed

- The host limiter now sees an HTML page by its `Content-Type`: a header is found whatever the case of its name
  (the JDK's client gives an answer's in lower case), so a block page is no longer recognised by its first bytes only.
- A broken XML document no longer has its element names printed to the server's log by the JDK's parser.
- **A large XML answer with many `&amp;` is read.** `xpath` and `xml-items` failed once a document had more than
  100,000 characters written as entity references, such as the `&amp;` of every URL with a query: the JDK counts each
  towards two limits. dc turns both off. A document with a DOCTYPE is still refused, so no entity can grow. Every XML
  dc reads goes through the JDK's own parser, whatever other parser the class path holds.
- **`xml-items` keeps an entry's prefixes and namespace declarations.** The server stored an entry of a prefixed XML
  document without the prefix of a prefixed attribute (`a:type` became `type`, `xml:lang` became `lang`) and without
  the root's `xmlns:` declarations, and a declaration of the entry itself, `xmlns:b`, became an attribute `b`. A broken `xml-items` page now fails naming the parser's class with its line and column, as it reads.
- **A resumed feed writes no entry twice after a stop at a page boundary.** A page's mark is now kept before any
  entry of the page after it is published. Before, a feed that read ahead could publish the entries of the next page
  while the mark of the page before was not yet kept; a stop or a crash then left the stream two pages past its last
  mark, and the resumed run, which looks for the topic's last position only in the first page it reads, wrote the
  entries of both pages again. Only the page boundary waits: the entries of a page are held until the page before it is
  complete; pages are still read ahead.
- **A manifest's request duration is in nanoseconds.** `request-duration-nano-time` was given the duration in
  milliseconds.
- **The server limits the body of a specification.** `PUT /tasks`, `POST /specifications/validate` and
  `POST /specifications/dry-run` read at most `http.max-body-bytes` (16 MiB when not set) and answer a larger body
  `413`, whether its length is given or it comes in chunks, with a message that shows nothing of it. Before, the
  server read a body of any size into memory.
- **The server works on a machine with one or two processors.** The run of a task, an integrity check, a recovery
  and the export of a topic to files (`data.collector.rawdata.dump`) each run on a thread of their own
  (`dc-worker-<id>`, `dc-integrity-check-<topic>`, `dc-recovery-<topic>`, `dc-rawdata-export-<topic>`). Before, they
  shared the JVM's common pool, which has one thread on a machine or in a container with one or two processors: the
  first task, or the export, which never ends, held that thread, and every task, check and recovery started after it
  waited for ever. `Worker.runAsync()` no longer uses the common pool.
- **A stop is seen everywhere.** A run without a paginate and without items, a `retry while` loop, the attempts of a
  request and a paginate's wait for its next page all end at a stop, and the run ends as `CANCELED`; once the stop
  has returned, no step starts and nothing more is written. Before, these ignored the stop: a run without items
  completed, a `retry while` loop ran on, a request's attempts ran out and failed the run, and a paginate could wait
  for ever.
- **A failure cancels everything at once.** The requests in flight are aborted, nothing more is published, and
  nothing is sent after the run has ended. Before, the entries in flight finished and an earlier one was still
  published, and the thread pool ran what was queued for up to 5 seconds and sent requests after the run had failed.
- **A request that is not waited for any more is aborted**: after a timeout, a stop or a failure, its connection is
  closed. Before, a request that timed out ran on beside the next attempt.
- **The temporary file of `json-items` and `xml-items` is deleted** when the steps of its function have ended, however
  they end, and when its request fails. Before, it was never deleted, and a server filled its disk with every feed
  it downloaded.
- **`read-ahead 0` reads one page at a time.** Before, a paginate without read-ahead stopped after its first page and
  waited for ever.
- **An entry that stores nothing holds nothing back.** It is no message, and every position after it is published.
  Before, every position after it was held back and dropped at the end of a run that said `COMPLETED`, and a
  paginate that read ahead one page waited for ever.
- **A page without items pages on**, also with a `call` after its items; a page waits for its items. Before, the run
  failed with a `NullPointerException` after the first page.
- **A page whose items step finds no items ends the paging before its `until` is evaluated.** Before, an `until`
  expression that read a `next` value failed the run on the null of the feed's last page.
- **An `each` split with XPath walks the XPath nodes.** Before, it failed with a `ClassCastException`.
- **`json-items` under a paginate no longer locks up.** Each entry takes one place; before, it took two threads of
  the pool, and with one thread the run deadlocked.
- **A text that `cast` cannot turn into a number is no longer in the failure's message.** `cast.toLong`,
  `cast.toInteger`, `cast.toFloat` and `cast.toDouble` throw a `NumberFormatException` that says what the text is not
  (`The text is not a number of the type Long`). Before, the message was the JDK's, which holds the text, so a value
  such as a secret read from the configuration could reach a log or the health output through the failure.
- **A topic given to the worker is the topic of the whole run** (`WorkerBuilder.topic`). The worker opens its
  producers, reads the committed positions, evaluates the specification's variables (`contentStream.lastPosition()`
  and the others) and publishes on that topic. Before, everything a run read before its first node ran used the
  specification's topic, so a specification that starts with a paginate read its resume mark from the
  specification's empty topic, started over, and published every position again on the worker's topic.
- **A paginate reached through an `each` has its page topic opened** before the run and closed when it ends, as a
  paginate reached any other way has. Before, the worker's traversal did not go into the steps of an `each`: the
  producer of `<topic>-pages` was opened only when the store wrote the first page, after the run had read what was
  committed, and the worker did not close it when the run ended.
- **`GET /health` no longer fails while a task starts.** The server lists a worker before the worker has set its
  content stream's monitor, and a request in between ended in a `NullPointerException` (a 500). Such a worker does
  not count towards the service's status yet and is rendered without its content stream figures.
- **`PUT /tasks` creates its task on a worker thread.** When the body of the request came after the first read,
  Undertow handed it over on the connection's I/O thread, and the specification was read and the worker built there,
  which can block. The controller now goes to a worker thread first.
- **A run whose topic and page topic both fail to close throws the topic's failure**, with the page topic's
  suppressed under it, and a failure of the store's close after them is suppressed too. Before, each close ran in the
  `finally` block of the one before it, so the failure of a later close replaced the earlier one and the first was
  lost. The worker's close path throws nothing of its own any more: every failure at the end of a run is added to
  the run's failure, the first one thrown.

### Security

- **Secrets that must pass the Java heap are copied late and wiped where dc can.** A client secret and a refresh token
  stay in guarded memory while their login runs, and are never made a `String` of their own; a token request is made as
  bytes, wiped when the attempt is over; the bytes of a login's answers, the body of a request that reads a
  `secret '...'`, and the pieces a response arrives in are wiped once used; a DPoP login's session no longer keeps a
  second copy of its access token. [Secrets in memory](docs/architecture.md#secrets-in-memory) says where each secret
  is, for how long, and what Java keeps that cannot be wiped.

- **The address guard** (`io.descoped.dc.core.http.AddressGuard`). Before each hop of a request to a host the text
  does not write is sent, the first hop included (a host a value, a setting or a call fills in, such as a link from
  the source's answer, or one a redirect leads to), its name is resolved and the hop is refused (`address.refused`,
  naming the origin and the kind of address, never the address) on a loopback, link-local, private (`10.0.0.0/8`,
  `172.16.0.0/12`, `192.168.0.0/16`,
  `fc00::/7`), shared (`100.64.0.0/10`), unspecified, multicast or broadcast address, or a cloud's metadata service
  (`169.254.169.254`, `fd00:ec2::254`, `100.100.100.200`, `metadata.google.internal` by name); an IPv4 address inside
  an IPv6 one (mapped, compatible or NAT64) is read as the IPv4 address, an IPv6 literal in its canonical form, and a
  name that cannot be resolved is refused too (`address.unresolved`). A host that is a number but not an IPv4 address
  in its canonical form (`2852039166`, `169.254.43518`, `0xa9.0xfe.0xa9.0xfe`, `0251.0376.0251.0376`, which a
  browser or the C library reads as `169.254.169.254`) is refused on every request, read from the URL's authority
  when `java.net.URI` gives no host. An `oauth` login's token endpoint and its mTLS alias are the metadata's, not
  the text's: on a private address and another host than the issuer's, one needs
  `data.collector.http.allowed-addresses`.
  A host the text writes (the source's, a `limits for` block's, a login's origins and an `oauth` issuer's, and the
  host of a request's URL whose scheme and host come before its first `${`) passes, so a private service the text
  writes needs nothing; a metadata service is refused on every request. The operator lets a deployment reach its own
  private services through a host the text does not write, or a redirect, with
  `data.collector.http.allowed-addresses` (new: CIDRs, addresses and host names). An origin the host mapping sends
  elsewhere is not checked. The JDK's client resolves a name again when it connects and cannot be given the checked
  address; both read the JVM's cache of names (`networkaddress.cache.ttl`), so the window is an entry that ends
  between the check and the connection, and a DNS answer that changes then (rebinding) is a risk the guard does not
  remove; [Administration](docs/administration.md#redirects-and-the-address-guard) says so, and
  how to close it with the network. Tests give the guard a resolver of their own (`WorkerBuilder.addressResolver`),
  so no test resolves a real name.
- **A redirect never carries a credential to an origin it is not for**: before, with
  `data.collector.http.followRedirects` set, the client followed a redirect inside one attempt with every header of
  the request, which dc refused for a run with credentials; now every hop is checked by dc (see *Redirects are
  followed by dc* under Changed).
- **The image's server cannot change what it runs.** Everything under `/opt/dc` (the jars, the arguments of `java`,
  the image's defaults, the log configuration and the folder of the plug-ins) belongs to root and only root can write
  it, in all three variants; before, the user the server runs as owned the jars and could rewrite them. What the server
  writes moves from `/opt/dc`, which stays the working directory, to the data directory `/var/lib/dc`, also the home
  of the user: the integrity check indexes and the store of host state (`/var/lib/dc/lmdb`), the log file
  (`/var/lib/dc/application.log`, named by the new `LOG4J_FILE`) and a rawdata dump (`/var/lib/dc/storage`). A volume
  mounted on `/opt/dc/lmdb` is mounted on `/var/lib/dc` instead, and a relative path in a setting or an option of the
  JVM is refused by the file system there. The data directory and `/rawdata` can be written by any user in group 0.

## [3.0.0] - Unreleased

Not released; its last commit on master is the tag `base-4.0.0`. The first version built from this repository. Until
2.x, every module was a repository of its own; they are now one Maven reactor with one version, and the old
repositories redirect here. 3.0.0 runs dc on the Descoped 3.x libraries, current dependencies and JDK 27. dc's own
behaviour stays as in 2.x, except for the changes the libraries force, listed under **Breaking**.

### Breaking

- **Secrets stay out of logs, exception messages, `/health` and manifests.** Secret headers (`Authorization`,
  `Proxy-Authorization`, `Cookie`, `Set-Cookie`, names containing `key`, `token`, `secret`, `signature` or
  `password`, and those named in the new `data.collector.secret-headers`) keep their names with masked values in
  `manifest.json`, in HTTP error messages and on `/health`. URLs in logs and messages have their query values masked.
  Bodies and documents are given by length and content type: HTTP errors, failed jq, XPath and regular expression
  queries, retries and `Parallel` errors. Failed expressions log variable names only, and the prefetch log masks secret-named variables. `/health?config` masks every
  value. Request paths in error messages are escaped. In 2.x all of these could carry tokens and credentials.
- **No metrics agent.** The engine reports to engine observers itself (see Added), so the ByteBuddy agents and
  everything that installed them are removed: `MetricsAgent`, `HttpClientAgent`, `ContentStoreAgent`,
  `HttpClientExporter`, `ContentStoreExporter`, `ExecutionWrapper` and the switch that would have wrapped every handler.
  A library user no longer calls `MetricsAgent.premain`; the metrics come with core. Core no longer requires ByteBuddy
  (it was `requires transitive`) or `java.instrument`, the image starts no `-javaagent`, and its regular runtime has no
  `java.instrument` (the debug runtime keeps it for diagnostic agents).
- **`io.descoped.dc` logs at `INFO`** in the image's log configurations (was `DEBUG`) and in the example profiles (was
  `TRACE`); `LOG4J_LEVEL` still sets it.
- **Every endpoint requires authentication**, `/ping`, `/health` and `/metrics` included. The authenticator is a
  provider chosen by `http.authentication.provider`; the built-in `bearer` (the default) accepts
  `Authorization: Bearer <token>` with the token in `http.authentication.bearer.token`. The server does not start
  without the token, or with one shorter than 32 characters. Other schemes are providers of `io.descoped.dc.application.spi.Authenticator`. 2.x had no
  authentication.
- **CORS is off by default.** `http.cors.allow.origin` was `.*` in the defaults files; without it the server now sends
  no CORS headers. Setting it turns CORS on, and preflights are answered before authentication.
- **Topic names in requests are checked:** the integrity check and recovery endpoints answer `400` to a `{topic}` or
  `toTopic` that is not a rawdata topic name (1 to 100 of `A-Z a-z 0-9 _ . -`, starting with a letter or digit). In 2.x
  `PUT /check-integrity/..` deleted the directory above the LMDB indexes.
- **The rawdata dump** writes each position and content key as one file name, percent-encoding anything but letters,
  digits and `. - * _`; in 2.x a position or key could name a path outside the dump directory. It does not start when
  `data.collector.rawdata.dump.topic` is not a topic name.
- **Expressions run in a sandbox** (Apache Commons JEXL 3.7.1, from 3.2.1). They can call only the methods of strings,
  numbers, booleans, `java.util` collections, `cast`, `convert`, `contentStream` and registered expression functions.
  `new(...)`, imports, pragmas, loops and scripts are off. A call of anything else gives `null`, as navigation through
  `null` does; in 2.x an expression could run any code with the rights of the process.
- **`ENV` holds only the configuration keys that start with `spec.`**, without the prefix: configure
  `spec.maskinporten.clientId` for `${ENV.'maskinporten.clientId'}`. In 2.x `ENV` was the whole configuration, secrets
  included.
- **A `Process` names its processor's provider** (`"processor": "<name>"`), registered as an
  `io.descoped.dc.api.ProcessorProvider`; `processorClass` is no longer read, so no class is loaded by a name from a
  specification. The Java DSL keeps `process(Class)` and adds `process(String)`.
- **TLS chains are verified.** A business certificate bundle's trust manager no longer accepts a chain that fails
  verification because its last certificate equals the bundle's own; in 2.x a man in the middle could use that. A
  server whose chain is not in the JDK's `cacerts` is trusted through the bundle's trust anchors: `trust.certificates`
  (a PEM file of CA certificates) in a bundle directory, or `data.collector.sslBundle.trustCertificates` (a secret)
  with Google Secret Manager.
- **Rawdata encryption fails closed.** Once any `rawdata.encryption.*` key is set, an unknown provider, only one of key
  and salt, a secret that is not found or an empty value stops the server; 2.x wrote content in clear. The recovery
  store's bypass flag `recovery.rawdata.encryption.credentials.ignore` is gone: recovery removes every
  `rawdata.encryption.*` key from its own store's configuration.
- **Prometheus client_java 1.x** (from simpleclient 0.16, whose line has ended). dc's metrics keep their names, labels
  and histogram buckets. Changed on `GET /metrics`:
  - the JVM and process metrics are client_java's `JvmMetrics`: `jvm_memory_bytes_*` is now `jvm_memory_*_bytes`,
    `jvm_memory_pool_bytes_*` is now `jvm_memory_pool_*_bytes`, `jvm_info` is now `jvm_runtime_info`, and
    `jvm_compilation_time_seconds_total` is new;
  - counters no longer have a `_created` series;
  - `name[]` also matches a metric's own name, and a match returns the whole metric, not only the named sample.
- **JDK 27:** dc is built for, tested on and runs on JDK 27 (class files of Java 27); 2.x ran on Java 17. The server
  image's runtime is Temurin 27, and its `java` allows native access for the class path (jffi) and lmdbjava's use of
  `sun.misc.Unsafe`, which JDK 27 would otherwise warn about.
- **Server image settings:** JVM options and system properties go in `JAVA_TOOL_OPTIONS`, which the JVM reads itself.
  The 2.x variables `JAVA_OPTS`, `PROXY_HTTP_HOST`, `PROXY_HTTP_PORT`, `PROXY_HTTPS_HOST`, `PROXY_HTTPS_PORT` and
  `ENABLE_JMX_REMOTE_DEBUGGING` and the script `/run.sh` are gone: give `-Dhttp.proxyHost=...` and the JMX options in
  `JAVA_TOOL_OPTIONS`. `Dockerfile-dev` is gone; the dev image is the debug variant, and `run-dev.sh` turns JMX on.
- **Message ids are UUIDv7**, as rawdata-client 3 gives them:
  - `ContentStreamBuffer.ulid()` is now `id()` and returns a `UUID`;
  - `io.descoped.dc.api.ulid` is replaced by `io.descoped.dc.api.ids.TimeOrderedIds`, whose order is unsigned;
  - worker ids, correlation ids and integrity report ids are UUIDv7 too. The integrity report keeps its `ulid` field
    name.
- **Storage:** rawdata-client 3 does not read data written by 2.x. The `postgres` provider uses three shared tables,
  and `filesystem` and `gcs` have a new segment layout.
- **Encrypted content** is written in encryption-util 3's ciphertext format 2, which encryption-util 2.0.1 cannot
  read. The key is still derived as in 2.x (PBKDF2-HMAC-SHA256, 65 536 iterations, a salt of any length).
- **Configuration is read once, at startup.** 2.x read environment variables and system properties again on every
  lookup.
- **Google credentials:** without a service-account key, the Google Secret Manager provider uses Application Default
  Credentials. 2.x used Compute Engine credentials only.

### Added

- **The `s3` rawdata provider** is in the server image, next to `filesystem`, `gcs` and `postgres`: topics in an
  Amazon S3 bucket (or an S3-compatible store), with credentials from the AWS default chain. It uses no AWS SDK. The
  examples have an `s3` setup (`docker-compose-s3.yml`, `profile/s3`, `make start-s3`).
- **Engine observers** (`io.descoped.dc.api.observer.EngineObserver`): the engine reports workers, node executions,
  requests and their retries, failed GET steps, completed pages, fanned-out entries and content store writes to every
  provider `ServiceLoader` finds. A `RuntimeException` an observer throws is logged once and never fails the engine; the events carry
  no headers, bodies or configuration values. An event that takes time returns an `Observation`, for a timer or,
  later, a span. Core's `PrometheusEngineObserver` records the client and content store metrics of 2.x, with the same
  names, labels and buckets, and new ones: `dc_worker_started`, `dc_worker_finished`, `dc_node_duration`,
  `dc_node_failure`, `dc_client_request_retry`, `dc_pagination_page` and `dc_parallel_entry`.
- **`data.collector.http.hostMapping`** sends the requests for an origin to another base URL, so a specification
  with absolute production hosts runs against a recorded or simulated source unedited; the manifest keeps the URL the
  specification asked for.
- **Golden runs in the test harness** (data-collector-testutils): `RecordedSource` serves recorded answers of a source
  on the test server, `StreamSnapshot` prints what a run published and compares it with a golden file, and
  `RefusingContentStore` makes a store fail at a named position, for resume tests. `RecordedSource.hold` holds the
  answers of one request line back until the test releases them. See the developer guide, *Recorded sources and
  golden streams*.
- **Simulated closed sources in the test harness** (data-collector-testutils): `Simulator` serves the sources the
  examples read but tests cannot reach on `/simulated/<source>/`, with made-up data, built from each source's public
  documentation where it has one: Maskinporten's token endpoint (`MaskinportenSimulator`), which verifies a JWT grant
  as Digdir documents it, Toll's declaration clearance feed (`TollSimulator`), and Skatteetaten's Folkeregisteret
  (`FregSimulator`: the event feed, persons and the complete extract, for offentlig med hjemmel and the Svalbard
  register), Skatteetaten's Sirius tax return sharing (`SiriusSimulator`: the event lists and the tax returns of
  both stages), Altinn 3 (`AltinnSimulator`: the Maskinporten token exchange, instances and their data), and MOVEit
  Transfer (`MoveItSimulator`: the password grant, folders, files page by page and their download). The Toll, FREG,
  Sirius, Altinn and MOVEit examples have golden runs against them, and the 2019 captures of Toll's
  feed, of FREG and of Sirius are removed from the samples. See the developer guide, *Simulated sources*.
- **One contract for every content store.** `ContentStoreContract` (data-collector-testutils) is what a content store
  does, as tests; the `rawdata` connector passes it on the memory provider, on the filesystem provider and with
  encryption on, and the `discarding` connector passes it too. `ContentStore.limits()` reports a store's limits as a
  `ContentStoreLimits` (data-collector-api): the longest position and the most one write carries, with
  rawdata-client's keys, defaults and way of counting, and the split and the check a store uses when it publishes.
  `ContentTopics` is the rule for topic names, and `BufferingContentStore` is what every store does the same way, for a
  connector to extend. See architecture, *Content store connectors*.
- **`io.descoped.dc.api.el.ExpressionFunctions`** and **`io.descoped.dc.api.ProcessorProvider`**: service providers that
  add functions to expressions and processors to `Process` nodes, each under a name a specification uses.

### Changed

- **In the Java builders a range of status codes has its own name:** `status().successRange(200, 299)` and
  `failRange(300, 599)`. `success(...)` and `fail(...)` are always lists of codes; with exactly two arguments they
  were a range, so `success(204, 404)` accepted every known code between. JSON and YAML are not affected.
- **A topic has one writer on the server.** `PUT /tasks` answers `409` to a specification whose topic, or page
  topic, a running task writes to. Both ran before, and the first to end discarded what the other had buffered.
- **An integrity check and a recovery exclude each other on a topic.** `PUT /check-integrity/{topic}` and
  `PUT /recovery/{topic}` answer `409` while the other reads or writes one of their topics, and a target topic has one
  recovery. A check could replace the index a recovery was reading.
- **An unknown path answers `404`.** A request is routed to the controller whose context path is its first path
  segment, exactly. Before, it went to the controller that sorted before it (`/zzz` reached the tasks), and a path no
  controller sorted before answered `400 Unsupported namespace`.
- **Without `data.collector.certs.directory` the server scans for no certificate bundles.** It walked its whole
  working directory for every task. A specification that names a bundle is refused then, as one whose bundle is not
  found.
- **A `WorkerService` is created without a `MetricsResourceFactory`,** which is removed (see Removed).
- **The `discarding` content store behaves as `rawdata` does, and drops the content.** It checks topic names, entry
  state and the limits of a publish (`rawdata.limits.max-position-bytes`, `rawdata.limits.max-publish-bytes`), refuses
  what `rawdata` refuses with the same exception, throws `ClosedContentStreamException` after `close()`, locks a topic
  for a publish, and has one stream and one monitor with real counts. Before, it took anything, its monitor counted
  nothing and reported every worker on it as down, its stream's last position was always null, and its builders and
  consumers answered null. What still differs is by design: no content to read back, no message ids, no encryption,
  no required configuration, and last positions that live in memory.
- **A content store refuses a publish it cannot make, before it writes.** A position with nothing buffered, or named
  twice in one publish, is refused with `IllegalArgumentException` and what is buffered stays buffered; `rawdata`
  failed half-way and left a `manifest.json` behind as the position's content. A document without a position, a
  content key, content or a request is refused with `NullPointerException` when it is buffered, and a refused entry
  (such as one with a state the manifest cannot hold) leaves no empty buffer behind.
- **`lastPosition` knows what the store has published as soon as the publish returns**, with every rawdata-client
  provider. A provider that buffers (the filesystem provider, for one) shows a position as the topic's last only once
  it is uploaded, so the last position stood still during a run there and moved with the memory provider.
- **Javadoc for api and core.** Every public element of their exported packages is documented, and Javadoc's doclint
  checks them in full (`missing` is no longer excluded).
- **`close()` of `ContentStore`, `ContentStream`, `ContentStreamConsumer` and `ContentStreamProducer`** throws no
  checked exception; every implementation already closed without one.
- **One reactor, one version.**
  - Every module has one version under `io.descoped.dc`, with a new BOM, `data-collector-bom`.
  - Artifact ids and JPMS module names are unchanged.
- **Descoped libraries on 3.x:**

  | Library | Version |
  |---|---|
  | service-provider-api | 3.0.1 |
  | dynamic-configuration | 3.1.0 |
  | secrets-client | 3.0.0 |
  | encryption-util | 3.0.1 |
  | rawdata-client | 3.2.0-SNAPSHOT (on the owner's request, until 3.2.0 is released) |

  rawdata-client 3.1 makes a message id unique in its topic: the same message again is ignored, a different one under
  a taken id is refused. rawdata-client 3.2 makes two guarantees in every provider: a publish that returned survives a
  crash of the process, and once a producer of a topic exists its last message holds everything published before, a
  crashed process's publishes included. The worker opens its topics' producers before it, or the specification's
  `contentStream` expressions, read what is committed, so a run resumed after a crash writes every position once. This
  assumes that on `filesystem` and `gcs`, `local-temp-folder` is on durable, persistent storage (a persistent block
  device such as AWS EBS or a GCE persistent disk, or a `PersistentVolume`). On ephemeral storage (EC2 instance store,
  the container's writable layer, `emptyDir`, `tmpfs`) the guarantees fall away, and positions that were not uploaded
  are silently lost. A crash of the operating system or the host, rather than the process, can lose up to
  `avro-file.sync.interval` bytes per topic that were not yet forced to disk. A recovery run repeated over the same
  source no longer duplicates the target's messages (on 3.0.1 the `filesystem` provider stored them twice and
  `postgres` failed on its key). rawdata-client 3.2 also limits, the same in every provider, a position
  (`rawdata.limits.max-position-bytes`, 2000 bytes in UTF-8 by default) and what one publish call carries
  (`rawdata.limits.max-publish-bytes`, 256 MiB by default, at most 512 MiB). dc publishes what one publish holds, the
  entries a page releases together or a recovery's batch of 1,000, in as many calls as the publish limit needs, so only
  an entry that is larger than the limit on its own is refused, as in 2.x nothing was. rawdata-client 3.2 also checks
  that one process writes a topic: a second dc server that publishes to it makes the first one's publishes fail, where
  before their entries were silently merged. On `postgres`, each topic has tables of its own, and connections can
  verify the server's certificate and host name (`postgres.driver.ssl-mode=verify-full`).

  Every other dependency is at its latest version. classgraph 6 (for JDK 25 and later) scans only the sources it is
  given and no longer loads classes: dc enables the class path and the module path, as 4.x scanned by default, and
  loads the handlers and health and metrics resources the scans find itself.
- **Configuration** keeps the 2.x rules on dynamic-configuration 3:
  - every class path match is read;
  - every `DC_` environment variable and every system property adds a key;
  - values are literal;
  - only `true`, in any case, reads as true.

  The secrets-client 3 key names are mapped internally, so dc's configuration keys are unchanged.
- **Server image**, `descoped/data-collector` on Docker Hub, in three variants from one `Dockerfile`:
  - regular (`X.Y.Z`, `latest`), with a shell (busybox); distroless (`X.Y.Z-distroless`), no shell and no program but
    `java`; debug (`X.Y.Z-debug`), with the JDK's diagnostic tools;
  - Temurin 27 linked with `jlink` to the modules dc uses, on distroless Debian 13 (glibc), for `linux/amd64` and
    `linux/arm64`, every base pinned by digest;
  - runs as user `dc` (uid 10001); `java` is the container's process, started with `/opt/dc/java.args`;
  - only runtime jars, with no test jars or mock API, split between module path and class path the way the tests run;
  - JMX remote is off in every variant.
- **Releases** are the server images, pushed to Docker Hub with an SBOM, the provenance of the build and a cosign
  signature by `release.yml`, which the owner starts by hand; it also tags the version and makes the GitHub release.
  No jar is released.
- **PostgreSQL 18** in the compose setups. `init-db-and-user.sql` makes `rdc` the owner of its database, which
  PostgreSQL 15 and later require.
- **SNAPSHOTs** are published from CI to `https://maven.descoped.io/` (Descoped's AWS CodeArtifact repository, no
  credentials to read): `X.Y.Z-SNAPSHOT` from `master`, `X.Y.Z-<branch>-SNAPSHOT` from a branch run by hand.
- **No Maven Central publishing.** 3.x is not published to Maven Central, and the POM has no profile for it.
- **brreg updates example** (`enhetsregisteret-updates-spec.json`): a deleted entity's 410 Gone is a success, and its
  body (`organisasjonsnummer`, `slettedato`) is stored as the event. Before, the collection stopped at the first
  deletion in the feed.
- **Documentation** is Markdown in `docs/`, revised for 3.0. The examples (compose setups, profiles, specifications)
  are in `examples/`.
- **SonarCloud findings** (bugs, vulnerabilities and code smells), module by module:
  - a thread interrupted while it waits keeps its interrupt flag when the wait ends in an exception, and an
    interrupted worker (one being stopped) no longer retries a failed HTTP request;
  - errors that were a plain `RuntimeException` are a subclass of it (`IllegalStateException`,
    `IllegalArgumentException`, `UncheckedIOException`), so a caller that catches `RuntimeException` still does;
  - two specification builders are equal only when their URL (`get`, `post`, `put`, `delete`), identity id or string
    body is equal too;
  - a temporary file for a response body is for its owner only: `rw-------` with POSIX permissions, otherwise
    (Windows) an ACL with one entry, for the user running dc;
  - `HttpClientExporterTest`, which calls www.google.com, is a `live` test.

### Removed

- The OkHttp client delegates. They were never registered, so they never ran.
- The Kafka targets and profile in the examples: rawdata-client 3 has no Kafka provider.
- The production variants of the example specifications, and the scripts tied to one organisation's infrastructure.
- The AsciiDoc documentation and its PlantUML build.
- The unused `docker/entrypoint.sh`, which the image never copied.
- `CryptoUtils` (data-collector-api), an MD5 helper that nothing called.
- Dead code in data-collector-core: `Executor.instanceOf`, `HttpRequestTimeoutException`, and `PostHandler`'s lookup
  of an identity named `some-prop`.
- Dead code in data-collector-server and data-collector-server-base: `MetricsResourceFactory` with the interface
  `io.descoped.dc.api.metrics.MetricsResource` (a class registers its metrics with the Prometheus registry itself),
  `Server`'s debug switch `ConfigurationOverride` with `IntegrationTestProfile` and
  `application-integration.properties`, and the controllers' dispatch from an I/O thread, which never ran: the
  authentication handler has moved every request to a worker thread.
- FreeMarker from the server: `FreemarkerTemplateEngine` served only the test harness's mock data, and is now in
  data-collector-testutils. The image no longer ships the FreeMarker jar.
- Three `requires` of `io.descoped.dc.server` that its code does not use: `jul.to.slf4j`, `io.github.classgraph` and
  `java.net.http`.
- Dead code in data-collector-api: `Parallel.publish` (the property `publish` of a `Parallel`, which the engine never
  ran; a publish step goes among the pipes), `HttpStatusRetryWhile.bodyContains`, `ContentStreamCursor` and the
  cursor argument of `ContentStream.consumer`, `InstanceCache`, `ReturnVariablesState`, `@ConfigSetter`, the
  `Authentication` enum, `Specification.create` without configurations, `BuildContext.isEmpty`, and six nested base
  node classes that nothing extended.

### Fixed

- **A page the iteration limit cuts is not committed.** When `stopAtNumberOfIterations`, or `MAX_NUMBER_OF_ITERATIONS`
  in a specification's `globalState`, ended a run in the middle of a page, or before its first entry, the page was still
  written to `<topic>-pages` as complete. A resumed run then skipped the entries of that page that were never
  published. Such a page is now left uncommitted, like a page a stopped task leaves, and the next run writes the rest
  of it.
- **A worker closes what it opened.** A worker built without a content store makes one and now closes it when it
  ends, so a second worker on the same topic in the same JVM is no longer refused as a second writer by
  rawdata-client 3.2 (the live sample tests failed this way). Each `build()` makes its own store; a store given with
  `contentStore(...)`, such as the server's shared one, is never closed by the worker. The producer of
  `<topic>-pages` is now closed with the topic, and the topic is closed once (it was closed twice on success).
  `keepContentStoreOpenOnWorkerCompletion(true)` leaves both topics, and a store the worker made, open as before.
- **A failing `Parallel` entry outside a `Paginate` fails the worker** (#24). Nothing waited for those entries, so the
  worker completed while they ran and their failures were lost (and an entry still running 5 seconds after the start
  node returned was interrupted when the thread pool shut down). The worker now waits for every entry it started and
  fails with the first failure, as inside a `Paginate`.
- **Stopping the server cancels the running tasks** (#45) and waits for them, at most
  `data.collector.worker.stop.timeoutInSeconds` (30), before the content store is closed; it stopped none and closed
  the store under them. A task's future no longer fails with a `NullPointerException` when the task succeeds.
- **Data races** (#46): the contexts of a worker no longer copy its shared global state onto itself from every thread,
  the global state is synchronized, and `/health` reads the workers' health resources under the lock that guards them.
- **Each worker counts its own `Parallel` iterations** (#66). The counters behind `stopAtNumberOfIterations` and the
  queue buffer's page log were static, shared by every worker in the JVM: a worker's limit counted the entries of
  every other worker, and a second worker after a limited one published nothing. `ParallelHandler.countNumberOfIterations`
  is gone; `ParallelHandler.Counters` is registered in each worker's services.
- **One integrity check or recovery per topic** (#67): two `PUT /check-integrity/{topic}` (or `PUT /recovery/{topic}`)
  requests that raced could both start, the integrity check deleting and opening the same LMDB directory twice. The
  topic is now claimed before anything starts, and the request that loses gets 409 Conflict.
- **An integrity check's buffer pool fails at once when it is empty** (#68), instead of waiting about 26 seconds for a
  buffer that no other thread can release.
- **A stopped worker closes its topic on an interrupted thread.** The rawdata content store took the topic's lock
  interruptibly in `closeTopic`, so a worker whose thread was interrupted while it waited for its pool failed in its
  `finally` before its producer was closed, and what the producer held stayed in `local-temp-folder` until the next
  start. The lock is now taken uninterruptibly, and the interrupt flag is kept.
- **A refused publish no longer loses its positions** (#78). The run went on publishing the positions that completed
  after it, so a run resumed after the topic's last position started behind the refused ones and never wrote them. Once
  a publish fails, the run now publishes nothing more and fails, and a resumed run writes the refused positions. A
  publish is refused when a position or a publish call is over rawdata-client's limits, or while an Avro provider's
  store is unreachable and its uploads are held back.
- **A page is no longer fetched twice** (#75). When a page completed, the next page was scheduled and only then
  recorded as the last page; if it ran first and started the next prefetch, that prefetch chained on the completed
  page and fetched the same page again, so its entries were published twice. A page is now recorded and queued before
  it can run.
- **The stream is durable, and a committed position is never written again** (#71, #72).
  - **Lost entries:** a page was committed to `<topic>-pages` when it was fetched, before its entries, and prefetch ran
    several pages ahead. A specification that resumes from the page topic skipped the entries of those pages: 28 of
    3,000 were lost in a test that stopped a worker three times. A page is now committed when it is complete. A page
    in flight, a failed page and an empty page are not committed, so the empty page at the head is no longer written.
  - **Repeated pages:** a resumed run wrote the page in flight at the stop again, and a run resumed on its last page
    wrote that page's entries again. At start a worker now reads the last committed page and entry, and writes neither
    again; a last page that has grown since still gets its new entries written.
  - **Stale content:** a stopped run's buffered content stayed in the content store, and a later run of the topic
    could publish it. A worker now discards it when it ends. `ContentStore` has `discard(topic, positions...)` and
    `discard(topic)`.
  - **Discarding store:** it keeps the last position per topic, pages included. Before, `lastPosition` returned the
    last entry for every topic.
- **Positions are published in order whatever the content store locks** (#69). The reordering of completed positions
  handed a released run on after leaving its lock, so two threads could publish their runs in reverse order. The rawdata
  store's topic lock hid it; with the `discarding` store, the default, the last position could end below the real one.
- **`http.port=0` reports the port the server got** (#62): `UndertowApplication.getPort()`, the startup log and the
  health output give the ephemeral port the listener is bound to, not 0. The test servers of data-collector-testutils
  use this: they bind port 0 instead of probing for a free port between 9000 and 9499 and binding it later, which
  could fail with `BindException` when another process took the port in between.
- **The integrity check runs to the topic's last message** (#60). It stopped at the first message with the last
  message's position, so a topic whose last position also occurs earlier, as a duplicate, was checked only up to
  that occurrence. Recovery then could find no duplicate to recover to and failed with a `NullPointerException`; it
  now fails with a message that says so.
- **The worker history on `/health` keeps the latest 25 workers** (#56). Once full, it dropped the newest entry
  instead of the oldest, so it showed the 25 oldest workers and the latest one, and it held 26.
- **A `Process` fails when its output lacks any required variable** (#57). It failed only when the output had none of
  them, so a `Process` without required outputs always failed and one with several passed when one was present.
- **The `Execute specification` log of a node is YAML**, as for a specification; `NodeBuilder.serializeAsYaml()` gave
  JSON.
- **The client and content store metrics are recorded** (#25). 2.x's agent used ByteBuddy `MethodDelegation`, which
  could not define its helper classes on JDK 27, so no `dc_client_*` or `dc_content_stream_*` metric was recorded.
  They now come from the engine observer, which wraps the client and the content store a worker uses.
- **Recovery closes its own producer and consumer** (#31): the producer of the target topic and the consumer of the
  source topic; it closed them under each other's topic, so neither was closed.
- **The rawdata dump stops on the first `stop()`** and waits for its exporter (#32); it waited only on a second call.
- **`GET /check-integrity` lists each job once** (#33); a completed job still held in memory was listed again for
  each job on disk.
- **Response predicates decide the outcome** (#28): a status listed with predicates is a success when one of them
  holds, and a failure otherwise. In 2.x the status was accepted whatever the body held.
- **`QueryXmlToken` gives entries** (#26): each child element of the root, streamed with StAX, with the root's
  namespace declarations. Its token reader was empty, so a `Sequence` or `Parallel` split with it gave nothing. A
  document with a DOCTYPE fails, as with `QueryXPath`.
- **`data.collector.http.request.napOnRetryInMillis`** is the pause between attempts (#23); it was read from the value
  of `data.collector.http.request.retryCount`.
- **A retried request with a body streamed to a file** receives its body (#47): each attempt gets a new handler of the
  file, and the abandoned attempt is cancelled and writes no more. A request in the steps of a request that streams to a
  file reads its own response; it used to take over the outer request's file handler.
- **`convert.utcDateToEpoc(value)`** converts its argument (#30); it returned the epoch second of
  `2020-10-05T00:00:00Z` whatever it was given.
- **`HttpStatus.okCodes()`, `redirectionCodes()`, `clientErrorList()`, `clientErrorCodes()` and
  `serverErrorCodes()`** return their codes (#29); every call threw `ClassCastException`.
- **`ExecutionContext.globalStateIfAbsent`** stores the supplier's value and returns the value held for the key (#44);
  it stored the supplier itself.
- **An `OPTIONS` request is sent as `OPTIONS`** (#27), not as `GET`.
- `start-collector.sh`: setting an HTTPS proxy no longer drops the HTTP proxy.
- `-XX:+EnableJVMCI` is no longer passed. Temurin has no Graal compiler, and JDK 27 rejects the option.
- jffi's classes and its native libraries are the same version.
- `build-and-run.sh` loads LMDB's native bridge on macOS, including Apple Silicon.
- `worker.config/page-test.json` is in the current specification format.
- The filesystem example setups pass their log4j2 file with `-Dlog4j2.configurationFile` in `JAVA_OPTS`. They used
  to set `LOGBACK_CONFIGURATION_FILE` to a logback file, and that variable has no effect: log4j2 is already configured
  when the server reads it.
- **A response refused on every attempt fails the function, with `retryWhile` too.** With a `retryWhile` rule, a
  response that failed validation on each of the attempts was returned as if it had passed, and its steps ran on it:
  in the two FREG bulk examples a person document refused three times was stored as content. The function now fails
  with `No response received`, as it does without the rule.
- **`No response received` has a cause**: the failure of the last attempt (an error, or the validator's refusal with
  the status). It had none, so the run's failure did not say why.
- **The first step that fails ends its function.** The steps after a failed step used to run on what it left, and
  only the first failure was reported. An end of stream from `Sequence` (a page with no entries) ends the steps too,
  and marks the last page; it is not a failure. The steps after the sequence used to run on the empty page.
- **Every observer that started hears that the run ended.** When a start observer threw, no observer was told, the
  engine counted a start without a finish, and the server kept the specification id as running until it was restarted.
  An observer that throws at the end no longer keeps the others from hearing it.
- **A worker closes its HTTP client when the run ends**, so the client's threads and connections do not outlive the
  run. `Client` has `close()`; it aborts requests still in flight.
- **A certificate bundle that is neither PEM nor PKCS#12 is not added.** It was logged as skipped and added with its
  passphrase only.
- **A failed XPath query no longer puts the document in its message.** The message names the expression only; a
  value of a type the query cannot read is named by its class.
- **`requestHeaders` of a `Post`, a `Put` and a `Delete` are read from JSON and YAML and sent.** They were written
  and never read, so a header set in a specification file went nowhere.
- **A response with a status code dc does not list (429, for one) is reported as any refused response.** The report
  itself failed with `HttpStatusCode is not supported`. `HttpStatus.find(int)` answers without throwing.
- **Reading a specification leaves the shared YAML mapper as it was.** Every read registered one more module on it,
  so the server's mapper grew with every `PUT /tasks`.
- **The body of `PUT /tasks` is read as UTF-8.** It was read as ISO-8859-1, so a specification with characters outside
  ASCII reached the engine damaged.
- **A completed integrity check is read after a restart.** `GET /check-integrity/{topic}` and `.../full` answered
  `500` for a check an earlier server had made; the summary and the duplicates are now read from the check's files.
- **The integrity check index takes positions of more than 127 bytes.** The length was written as one signed byte, so
  a longer position was read back as garbage. A position the index cannot hold is refused with a message.
- **A recovery that fails reports `FAILED`.** Its summary showed `COMPLETED`.
- **The server waits for the integrity checks and recoveries it stops,** up to
  `data.collector.worker.stop.timeoutInSeconds` each, before it closes the stores. They were only asked to stop.
- **`dc_application_uptime` is the time since the server started,** read at each scrape. Nothing set it.
- **`PathPredicate` has an ordering** (index, method, path element). `compareTo` compared the results of two
  comparisons with each other.

## 2.x

2.x was released per module from the separate repositories. Their tags are kept here with the repository name as
prefix, for example `data-collector-api/2.0.4`.
