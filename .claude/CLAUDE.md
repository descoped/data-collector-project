# CLAUDE.md

Guidance for Claude Code in this repository.

## What this is

Data Collector: a specification driven HTTP crawler. A specification is a text of functions and their steps (get, post,
feed, items, each, call, store, process, queries with jq, XPath, regex and CSS selectors, each a `QueryLanguage`
provider) that pages through an API and publishes each entry as a position on a content stream, which the rawdata
connector writes to rawdata-client topics. The server runs specifications as tasks over HTTP. One Maven reactor, group
`io.descoped.dc`, owned by Descoped.

| Module | JPMS module | Role |
|---|---|---|
| `data-collector-project` (root) | n/a | parent and aggregator |
| `data-collector-bom` | n/a | BOM of the SDK's modules |
| `data-collector-api` | `io.descoped.dc.api` | the plug-in API (`docs/developer/sdk.md`): what a plug-in needs, in packages whose `package-info` says whether they are stable. Stable (semver from the first SDK release): the root (`Processor` with its `Processor.Input` of plain values, and `ProcessorProvider`); `model`, the model of a specification as an author writes it (records in sealed families, the declared logins (`Login`, sealed: `RequestLogin` and `OAuthLogin` with its `OAuthGrant`, `TokenBinding` and `OAuthProfile`; `LoginRequest`) a crawl (`Crawl`, with `Within` and the sealed `SitemapSource`), a journey (`Journey`, with the sealed `JourneyStep`) and a login from one (`JourneyLogin`) and a source's limits (`Limits`, `LimitsFor`) among them, standing on the JDK alone, with `SpecificationDump`; data-collector-dsl-model reads a text into it, core compiles and runs it; `Specification.uses` (`FeatureVersion`)); `signing` (`SignerProvider`, `ProvidedSigner`, `RequestSigner`, `SignedRequest`, and `SigningKey`, a key that signs without giving its private key, which a signer gets for an argument of type `key`); `fetch` (`FetcherProvider`, `Fetcher`, `FetchRequest`, `Fetched`, `FetcherOption`, `FetcherContext` (with `maxBodyBytes()` and `mayReach(url)`, dc's address guard for a fetcher's own requests), `FetchFailedException` (a failure with a reason the fetcher writes itself, which dc logs; `BodyTooLargeException`, `response.too-large`, extends it), and the browser session of a journey (`Session`, `SessionRequest`, `SessionRedirect`, `SessionWait`, `SecretInput`, a secret read as a `MemorySegment`; `FetcherProvider.sessions()`, none by default), and `FetchInfo`, what a fetch gave (with `redirects`; a fetcher follows no redirect, dc follows it with the same fetcher), which a content store is given with each content); `content` (`ContentStoreInitializer`: `name()`, `initialize`, and `open(name, configuration)`, which finds a provider by its name; `BufferingContentStore`, `MetadataContent`); `function` (`FunctionProvider`, `ValueFunction`; a provider gives its functions as `ProvidedFunction`s); `limits`, the store of what the host limiter keeps of each host (`HostStateStore`, with `update` of a host's `Budget` and its `Lease`s in one atomic step and `shared()`, `StoredHost`, `HostStateForm`, a versioned JSON form, and `HostStateStoreInitializer`: `name()`, `names()`, `open`); `query` (`QueryLanguage`, found by name with `ServiceLoader`, `CompiledQuery`, `QueryBinding`, `QuerySyntaxException` with its `Range`, `QueryException`, every failure at run time, its message never showing the document; a `QueryLanguage` and a `FunctionProvider` give their version and meaning, a language its `accept()`); `observer` (the engine observers, with `limitWindowEnded` and its `LimitWindow`, once per window of the host limiter's controller), `health`, `ids`, `error`. Stable too, since core's embedding API gives out its `Diagnostic` and `PlanException`: `plan`, the checks of whether the records of a model fit together (`ModelChecks` with `check.*`, `auth.*` (`AuthCodes`) and `limits.*` codes, `Diagnostic`, `StepAddress`, `Origin`, the scheme, host and port of a URL, `PlanException`). Not exported to plug-ins: `internal`, whose `Providers` (exported to core and server only) is the one lookup of the API's providers, boot layer and plug-in layers. No Jackson or service-provider-api type in an exported signature, no annotation of another library on a stable type, and no `requires transitive` (`PluginApiTest`; the API requires Jackson's databind plainly, for its own code). A provider found by its name (`ContentStoreInitializer`, `HostStateStoreInitializer`) is made to read its name, so its constructor and `name()` are cheap and do no I/O; one that fails stops the choice (fail closed), named by its class |
| `data-collector-dsl` | `io.descoped.dc.dsl` | the text language of specifications (`docs/language/`: `core.md`, `api.md` and one document per query language, governed as `docs/language/README.md` says), standing alone: it depends on nothing but the JDK and knows nothing of dc's model or engine. A hand-written lexer and recursive descent parser (`SpecificationParser`), the syntax tree that keeps comments and blank lines (`syntax`), the mistakes as `SyntaxDiagnostic` (`syntax.*` codes), and the formatter (`SpecificationFormatter`), which prints a text in one fixed layout, and `Tokens`, which writes a text as a name, a string (plain, or a template with `${...}` placeholders) or a raw literal that the lexer reads back; data-collector-dsl-model uses it; the language is a core and versioned features: the tables of `io.descoped.dc.dsl.language` (`CoreFeature`, `ApiFeature`, `CrawlFeature`, `JourneyFeature`, `AuthFeature`, `Language`; `Feature`, `Word`, `Block`, `Part`, `FeatureOption`; a feature is the core, a domain, a query language, or a provider of functions, signers or a fetcher; a feature may build on another and let its blocks take that one's words, which stay their owner's: `Feature.Taken`, `buildsOn`) declare every word as data, the parser reads the core and hands each line to the grammar of the feature that owns its word (`ApiGrammar`, `CrawlGrammar`, `JourneyGrammar`, `AuthGrammar`), and conformance to the `uses` line is `spec.*` (`SpecCodes`); the tables also write each feature's JSON document for tools (`FeatureDocument`, in the form of `docs/language/feature.schema.json`) and the tables of its Markdown document (`FeatureTables`), and the TextMate grammar that colours a text (`TextMateGrammar`, `docs/language/dc.tmLanguage.json`, a code block's `dc` or `dcl`) |
| `data-collector-dsl-model` | `io.descoped.dc.dsl.model` | the text of a specification read into the model, and a model printed as text: `SpecificationReader.read(file, text)` parses it with data-collector-dsl, turns the syntax tree into the records of `io.descoped.dc.api.model` (the start function is the first function), reports what the model cannot hold as `Diagnostic`s (`model.*` codes in `ModelCodes`; the parser's `syntax.*` pass through) with their places in the file, and gives a `SourceMap` from the model's functions, logins, steps and fields (by `StepAddress`) to the text; `SpecificationPrinter.print(model)` builds the syntax tree and formats it, the text reading back to the same model (start function first), or reports what the text cannot say (`print.*` codes in `PrintCodes`); the server reads the body of `PUT /tasks` and `POST /specifications/validate` with the reader, and gives each diagnostic its place through the `SourceMap` |
| `data-collector-core` | `io.descoped.dc.core` | what an application embeds, in `executor` (`Worker` and its builder, `SpecificationCheck`, `DryRun`, and `DestinationCheck`, which refuses origins of the application's choosing before anything is sent or resolved, a journey's authorization endpoint too, and can only refuse) and `certificate`, stable as the plug-in API and held by `EmbeddingApiTest`; `health`, `http`, `language`, `observer`, `security` and `util` are exported to the server only; the engine: `Worker`, built from the model of a specification (`WorkerBuilder.specification(model)`; `runAsync()` runs on a thread of its own, `OwnThread`), the compile of the model into what a run needs, with its diagnostics (`compile`: `CompiledModel`: `ModelChecks`, the limits of dc with `lower.*` codes in `LimitCodes`, the texts and queries, and the names each function sees (its parameters, the specification's parameters, a feed's paging value, its login; nothing from a caller) and the values a task gives the parameters, with `variable.*` codes in `VariableCodes` (`ModelVariables`), and the signers a text names with `signer.*` codes in `SignerCodes` (`SignerProviders`, `RequestSigning`); `SpecificationCheck.of(model)`, or `of(model, parameters)` for a worker given values of its parameters, is the public entry), the engine that runs the model (`engine`, not exported: `ModelEngine`; structured concurrency on virtual threads, one writer of the stream; it tells what happens through `EngineEvents`, which the worker's `EngineObserverEvents` passes to the engine observers, and calls a `Processor` through its one method on plain values, `process(Processor.Input)`; `data.collector.worker.threads` is the most items a run works on at once; a feed runs in `FeedLoop`, its pages read ahead and completed in order; every complete page is kept in `<topic>-pages` under its `PageMark` (the feed, a hash of its declared parameters without the secret ones, the page, the next), and a later run of the same feed resumes from it (`CommittedPositions`), so no text reads the stream; the task settings `limit`, `read-ahead` and `debug` come from the task, with defaults in `data.collector.task.*`), the declared logins (`Logins`: by requests, or `oauth` (the issuer's metadata by RFC 8414, or by OIDC discovery only when that is answered 404 or 410, which must name the text's issuer exactly; the grants client credentials and JWT bearer, the client proven by a certificate bundle or a key (a `private_key_jwt` assertion of 60 seconds, signed with nimbus-jose-jwt through `GrantSigner`, with an algorithm both the key and the issuer allow, never `none` or an HMAC), a client secret (HTTP Basic to the token endpoint only) or mutual TLS (`tls_client_auth`, to the metadata's mTLS alias); a JWT bearer grant with only the claims the issuer takes and 60 seconds of life; each credential bound by the operator to the issuers it may go to (`data.collector.credentials.<name>.issuers`), refused at the start of a run when it is not; a `secret '...'` and a signer's `key` argument bound to the origins of the requests they may go into or sign (`data.collector.credentials.<name>.origins`), refused at the start of a run when unbound or bound to issuers only, and checked before each request against its origin (`io.descoped.dc.core.credential`: `CredentialStore`, `SigningKeys`, `SecretPlaces`); the token request posted as a strictly encoded form to the metadata's https token endpoint, which may be at another origin (`aud` binds the grant to the issuer); a Bearer session; dc's own requests of an oauth login (`RequestSender.sendForOAuth`) are tried at most 3 times, again only after a 429, a 5xx other than 501 or no answer, with the back-off or `Retry-After` and within the host's retry budget, each grant signed anew; any other refusal fails the login at once); the grant refresh token (the run holds each refresh token in `HostLimiters.renewals()`, so a second task on one is refused; it proves once per process, for each provider and name, that the secrets provider can write it (the held version written back at the first run that holds it), renews under a lock in a shared store of host state (`Renewals`, a lease-only record keyed by a hash of the name, whose lease the holder renews every third of its hold and checks before each attempt: a lost lock stops the renewal), and writes a rotated token back as soon as the token endpoint answers 2xx with JSON, before the rest of the answer is checked; the grant authorization code in a journey's browser (PAR required, PKCE S256, state, nonce, the `iss` of RFC 9207, the code exchanged once, the ID token checked in `IdTokens`; its refresh token held in guarded memory for the run, `HeldToken`, never written back); a refresh grant is tried again only after a 429 or a 503, waits at most 15 seconds (`Renewals.LONGEST_WAIT`), and fails on no answer or another 5xx, as the token may have been used); `bind dpop` (`Dpop`: an ES256 key in memory for the run, a new proof for each request and attempt, the issuer's and the resource's nonces honoured); `bind tls` (certificate-bound tokens); `profile fapi 2`, checked in the text, at the start of the run and on every answer of the issuer (`Response.tlsProtocol()`); a login by requests keeps the cookies of its own answers (`LoginCookies`); a login's request may use another login, and a ring is refused (`auth.cycle`); a login runs before the first request that names it, one at a time, again on a `401`, and before it ends when less than min(a tenth of its life, 30 s) is left; its headers are secret headers of the run), the dry run of one page (`DryRun`: a request function tried against a saved response on the engine's own steps, nothing sent and nothing stored; the engine's one seam for it is a `Rehearsal`, `null` in a run, with which a call is reported instead of run), the document parsers and file bodies (`document`), the values (`value`: `Values` fills a text's `${name}` and `${provider.function(...)}`, reads `setting '...'` from the configuration under `spec.` and `secret '...'` with the secrets client into guarded memory, closed once copied into a request (a value that reads a secret is kept unfilled as a `SecretText` until a request is made, and each secret it reads is reported, so the request is checked against the secret's origins), and calls the functions of the `FunctionProvider`s that `FunctionProviders` loads), the checks of a journey (`journey.*` codes in `JourneyCodes`; a `type` reads its secret into guarded memory (`TypedSecret`), only for the origins `data.collector.credentials.<name>.origins` binds it to, and only to an encrypted topic; a journey's run (`engine`: `JourneyRun`, the start of its specification): before anything is sent, each URL its browser opens or waits for has an origin in `data.collector.journey.allowed-origins`, and a journey that gives a login its session needs the content encryption's keys (`rawdata.encryption.keys`); the steps run on one thread of the journey's own under dc's deadlines (`journey.timeout`); the page the browser ends on is the journey's response; the cookies of each `auth x from journey` are that login's session; the session is closed once both are read; a login from a journey never runs again (`login.expired`); a dry run refuses a journey), the crawl (`engine`: `CrawlLoop`, `CrawlPlan`; `crawl`: `Frontier`, `CommitRecord`, `CrawlMark`, `CrawlReplay`, `RobotsRules`, `SitemapSeed`: robots.txt of each origin of the scope, redirects followed and only the status at their end counted, the seeding from sitemaps, batches of 16 each committed by a commit record in `<topic>-pages` under its `CrawlMark` (the crawl and its fingerprint) before the next batch's entries are written; a resume replays the page topic; `data.collector.crawl.*` and `data.collector.limits.crawl-default.*`; the links of `follow links [in css '...'] to depth n`: `HtmlLinks` (jsoup, which core requires) reads the hrefs, `<base>`, `rel` and robots meta; `noindex` and `nofollow` of a page or its `X-Robots-Tag` hold in every crawl and the override lifts them; each link's fate is given in the frontier's order, followed links join the frontier at their batch's commit, and a redirect's final URL is seen and replayed on resume; a dry run of a crawl takes one entry and reads no robots.txt; a crawl may name a fetcher (`fetch with`, taken from `api`): each entry is asked with `HEAD` through `http` first, and HTML, a 405 or a 501 is fetched through the fetcher, anything else through `http`; a crawl with a login and a fetcher is refused; a fetcher's final URL that differs from the request's is held as a redirect hop, in the same order: scope, robots, then the guard; a failed attempt is logged with the class of the failure and its causes and a `FetchFailedException`'s reason, no other message; a recrawl (task setting `previous`, `WorkerBuilder.previous`) reads the earlier crawl's topics before anything is sent (`crawl.EarlierCrawl`) and writes `unchanged` without the document: the same SHA-256, a 304 to `If-None-Match`/`If-Modified-Since` sent only to the URL that gave them, or no request (`revisit after n days` and the same sitemap `lastmod`); a 304 or a skip only when the earlier crawl had the same values and its record lists every link, and with `fetch with` an earlier HTML page is rendered again, never trusted by a 304) with (`crawl`, not exported: `CanonicalUrl`, rule 1 of URLs, and `Scope`; the compile's `CrawlChecks` with `crawl.*` codes in `CrawlCodes`,) and the readers of robots.txt and sitemaps (`RobotsTxt`, RFC 9309, a 429 or 5xx disallows for now; `SitemapReader`, a stream within the standard's limits; a crawl's run fetches them), every XML dc reads through `document.XmlParsers` (the JDK's own parser, no DOCTYPE, no entity size limits, nothing printed), the query languages `jq`, `xpath` and `regex` as providers of `QueryLanguage`, every language found by its name (`query`, not exported; `query.*` codes in `QueryCodes`), the `java.net.http` client as `http`, which follows no redirect: dc follows each hop itself (301, 302, 303, 307, 308; at most `data.collector.http.redirects.max`, 10; `redirect.*`), each at its own host's gate, with only the credentials bound to the hop's origin and through the address guard (`io.descoped.dc.core.http.AddressGuard`, `Origins.written`: the hosts the text writes; `address.*`; a resolver seam `WorkerBuilder.addressResolver`), the manifest giving `final-url` and `redirects` (a `final-url` at another origin than the request's by its origin alone, except in a crawl); the body of every answer of `http` is decoded (gzip, deflate; dc sends `Accept-Encoding` where the text sets none) and held to a most counted decoded (`data.collector.http.max-body-bytes`, `.max-stream-bytes` for an item stream's file, 1 MiB for a login; `response.too-large`, `response.coding`, no retry; a plug-in fetcher decodes for itself); the kind of a document comes from its `Content-Type`, or its first bytes when that is missing or `application/octet-stream` (`DocumentKind`; a query of a binary one is `query.binary-document`), and is in the manifest with `size`, `sha-256` and the answer's validators; a 3xx that `accept` or `retry while` takes is not followed (`io.descoped.dc.core.http`: `Client`, `Request`, `Response`, `HttpStatus`, moved from the API; and `core.security`: `Masking`; `core.certificate`: `BusinessSSLResource`, `SecretManagerSSLResource`; `core.executor`: the package-private `Services` and `ObjectCreator`; `core.util`: `CommonUtils`, `ConfigurationMap`), the fetcher of every request without `fetch with`, and the fetchers of providers (`FetcherProviders`, `fetch.*` codes in `FetchCodes`; `RunFetchers` opens each once a run; a fetch without a status passes `accept` and `retry while`; a request through another fetcher has no login or signer), the host limiter (`limits`, not exported: every attempt of every request takes a place at the `Gate` of its host, whose `Controller` decides how many at once, the spacing, a pause and a block from each answer's `Outcome`; `HostLimiters`, the registry the server's tasks share; a run's `RunLimits`; what a text says of a host, in the source's `limits` block (the host of its URL) and its `limits for "origin"` blocks (other hosts): the caps `at most n at once` and `at most n per second|minute`, where a new gate starts (`start with n at once`), and the signals `busy when status n`, `blocked when status n` and `blocked when body under n KB`, which classify the run's own answers while what they cause is the host's (`HostRules`, `Signals`); the size is never read in a login's answer nor in a 204 or 205, and a text cannot claim 401, 404 or 410 (`limits.reserved-status`); the caps and a run's places hold while the run runs, combined with those of the runs on the host now; a 429 or 503 with `Retry-After` pauses the host, bounded by `data.collector.http.retry-after.max`, else the request backs off from `data.collector.http.backoff.first` to `.max` with full jitter; a retry only within the host's retry budget, whose extra is the larger of 3 and the places of the runs on the host; a block fails the host's requests until its cool-down ends, and a run that met `data.collector.limits.blocks-per-run` blocks of the host has ended its work there; a block in force can be cleared (`HostLimiters.clearBlock`); what a host's limiter learned and a block are kept in a `HostStateStore` (`MemoryHostStateStore` by default; the server gives its own): read when a gate is made, written at once on a block (before the request fails) and on its clear, at most once a minute otherwise and when a gate is dropped, with the host's count of blocks, never under the registry's lock (read before it, idle gates written after it); the ceiling rises again after `data.collector.limits.forget` (the server's, above zero); when the store is shared by instances of dc, a host's budget (per host, or host and `data.collector.limits.egress`) is divided among them by leases renewed every `data.collector.limits.lease` (`Leases`, `Share`, `Sharing`, the renewer `dc-host-leases`), max-min fair by use and never more than the budget, a block reaching the others within one lease, and a host falls to a safe share (1 at once) while the store cannot be reached, which a shared store tells at once (it fails fast in an outage); leaving a shared store for one that is not gives every gate the whole budget and the leases back; instances that share a store need clocks in step (NTP); `data.collector.limits.*`), the headers dc adds where the text sets none (`HeaderDefaults`, `AcceptDefaults`): `User-Agent` (`data-collector/<version>`, with `(+contact)` from `data.collector.http.contact`; `data.collector.http.user-agent` replaces it whole), `Accept` from what reads the answer (a `QueryLanguage.accept()`; `*/*` for none, more than one or an item stream) and `Accept-Language` from `data.collector.http.accept-language`, none of which the limiter's block detection ever counts, client certificates (BusinessSSL), metrics; it requires data-collector-dsl for the tables of the language: the features dc has (`LanguageFeatures`, and `LanguageWords`, the names no provider may take), whose documents in `docs/language` `LanguageDocumentsTest` checks against the tables and the schema (`-Dgolden.update=true` writes them), and the compile's first step is conformance (`ModelFeatures`, `spec.*`) |
| `data-collector-connector-content-stream-discarding` | `io.descoped.dc.content.discarding` | content store provider `discarding`: behaves as `rawdata` does and drops the content |
| `data-collector-connector-content-stream-rawdata` | `io.descoped.dc.content.rawdata` | content store provider `rawdata`: content to rawdata-client topics, optionally encrypted |
| `data-collector-limits-postgres` | `io.descoped.dc.limits.postgres` | store of host state provider `postgres` (`HostStateStoreInitializer`): the budgets and leases of several instances of dc in PostgreSQL 18 (`dc_host_budgets`, `dc_host_leases`, a versioned schema made when absent, an update locking its budget's row, calls refused at once for a lease period after it could not reach its database), TLS verified by default, the password read with the secrets client; exports nothing; not in the image (`docs/user/operations.md` says how to add it); its tests run against the PostgreSQL that `DC_LIMITS_POSTGRES_*` names (a service of CI's build job) and skip without it |
| `data-collector-query-css` | `io.descoped.dc.query.css` | query language provider `css`: CSS selectors for HTML with jsoup (`css 'h2'` gives the text, `css 'a::attr(href)'` an attribute, `items css '...'` the elements as their outer HTML); exports nothing; its tests extend `QueryLanguageContract`; the server ships it |
| `data-collector-fetcher-browser` | `io.descoped.dc.fetcher.browser` | fetcher provider `browser` (`browser 1`, options `wait`, `selector` and `engine`): renders a page in Lightpanda over the Chrome DevTools Protocol with the JDK's WebSocket, one fresh browser per page from a fair pool of slots (`data.collector.browser.endpoints`, `.slots-per-endpoint`); every request of a page is intercepted: the document's redirect is given back to dc, a navigation of the page is stopped (`navigation: blocked`), frame and window documents are never loaded, and sub-requests go only to the page's origin or where `FetcherContext.mayReach` allows, at most `data.collector.browser.page-requests`, with none of the request's headers; only a 2xx HTML answer is rendered; a deadline and a `finally` always give the slot back; its option `engine` is `lightpanda` (default) or `chromium`, which opens a journey's session (`ChromiumSession`): one browser per session from `data.collector.browser.chromium.endpoints`, closed at its end, behind the operator's egress proxy (`.chromium.egress-proxy`; none, no session), with no CDP domain enabled and only `ChromiumSession.COMMANDS` sent, since their events carry what was typed (a session that catches a redirect sends `Fetch.enable` with one pattern and keeps only `Fetch.requestPaused`, `ChromiumSession.EVENTS`); a secret is typed over a connection of its own (`TypingConnection`, one masked frame written from guarded memory, never `Target.attachToTarget`, whose answer carries the page's title and URL), only a field of the top document, whose origin is checked against the secret's origins before the typing, and the document, origin and focused field again after it (a change fails the run), and the page and cookies given only once the document is another than the one typed into; exports nothing; the server ships it; its tests extend `FetcherContract` against `ScriptedBrowser`, and `LightpandaTest` runs against the container `DC_BROWSER_ENDPOINT` names (CI's step Lightpanda) |
| `data-collector-server-base` | `io.descoped.dc.application` | the Undertow application: service discovery (`InjectionParameters` matches a component's constructor), routing (`HttpMethod`), CORS, health, Prometheus metrics |
| `data-collector-server` | `io.descoped.dc.server` | the server: it loads plug-ins from `data.collector.plugins.dir` (`io.descoped.dc.server.plugins`: one folder and module layer each, all or none), tasks, one per topic (`PUT /tasks?limit=…&read-ahead=…&debug=…&previous=…&<parameter>=…`, `TaskSettings`; a specification as text of the specification language), `POST /specifications/validate` and `POST /specifications/dry-run` (one page against a saved response, one JSON body; with the limits of its request's host), `GET /limits`, `GET /limits/<host>` and `DELETE /limits/<host>` (the host limiter's state, also the hosts its store keeps, and the clearing of a block in force), `GET /language` and `GET /language/<feature>/<version>` (the features of the language it has and the JSON document of each, for tools), the store of host state (`HostStateComponent`: `local`, in LMDB, by default (`LmdbHostStateStore`, `_host-limits` under the indexes' directory), or the provider `data.collector.limits.store` names), integrity check (LMDB) and recovery of topics (both list only directories named as topics) |
| `data-collector-testutils` | n/a (class path) | JUnit harness: embedded test server with mock data, recorded, simulated and scripted sources, test client, configuration profiles, the test fetchers `FilesFetcher` (`files 1`) and `ScriptedFetcher` (`scripted 1`), `Simulator.site()` (`SimulatedSite`, a web site a test lays out for a crawl), `ScriptedBrowser` (a DevTools server like Lightpanda's), `ScriptedChromium` (a journey's Chromium over a scripted site), `HeapCanary` (a child JVM that reads a random value only through the path under test and searches its heap dump; to be replaced by secrets-client's when published), `Simulator.oauth()` (`OAuthProvider`, an issuer a test scripts, with the authorization code grant, PAR and ID tokens, which checks every client proof, rotates refresh tokens and revokes a grant whose token is used again, checks DPoP proofs and binds tokens to certificates; its TLS endpoint trusts only the certificates of the clients registered before `startTls`), `CapturedLog` (`open(loggers...)` captures, at every level, the loggers a contract's `loggers()` names, the plug-in's package by default), `SimulatedSources`, through which a module adds sources to the test server, `CapacityModel` (a host that answers as its load allows), the contracts of the plug-ins in `io.descoped.dc.test.contract` (`FetcherContract` with its site `ContractSite`, `QueryLanguageContract`, `FunctionProviderContract`, `SignerProviderContract` with its `ContractKey`, `EngineObserverContract`, `ContentStoreContract`, `HostStateStoreContract`), and `JsonSchemaCheck` and `LanguageDocuments`, which check the language's JSON documents against their schema |
| `data-collector-samples` | n/a | example specifications run as tests, `embedding`, a named module that embeds dc (its parent the root POM), and `SdkBoundaryTest` (enhetsregisteret-worker, built after every module of dc with each on its path); `embedding` and a sample query language are tested with the test kit; not published |
| `data-collector-testkit` | n/a (class path) | the test kit for authors of specifications and plug-ins (`docs/developer/sdk.md`, *The test kit*): `SpecificationCase`, `Run`, `Ending`, `Message`, `StreamGuarantees`; stable, no class of the engine in a signature (`TestKitApiTest`). A case refuses every origin it did not map (loopback literals aside) unless it calls `allowRealRequests()`. It depends on core, so core compiles its sources into its own test classes (`compileSourceRoots`) and the kit uses only what core's tests have; a plug-in that core's tests use cannot test with it |
| `data-collector-simulators` | n/a (class path) | the closed sources dc's own tests and the collectors' need, simulated (`ClosedSources`: Maskinporten, Digdir's two environments with their metadata, as strict as Digdir's documentation), HelseID's shape of the scripted issuer (`HelseIdShape`), and the certificate bundles of tests (`TestCertificates`); not published |
| `collectors` | n/a (class path) | the collectors (group `io.descoped.dc.collectors`), one module each: the specifications of one domain in its `specs`, their tests, the simulator of the source (its own `SimulatedSources`) and its golden runs, on the class path, where the `User-Agent` names no version; `moveit` and `confluence` (Confluence Cloud as specifications: its simulator in its test sources serves Atlassian's issuer, gateway and a made-up file host from Atlassian's published OpenAPI files and metadata only, never a tenant; what those leave open is a question in its README, V1 to V12, and its incremental runs wait for V1 and V2 on a real tenant) are active, `freg`, `sirius`, `toll-tvinn` and `altinn3` are deprecated prior art, kept for reference, compiled and their golden runs run on every build (`collectors/README.md`); no part of dc and named by none of its modules; not published |
| `data-collector-coverage` | n/a (packaging `pom`) | build only, last in the reactor: with `-P coverage`, one JaCoCo report of every module's classes from every module's tests (`report-aggregate`), which SonarCloud imports (`sonar.coverage.jacoco.aggregateXmlReportPaths`); every module is its dependency, provided when SonarCloud analyses its main code, test when only its tests count (the test harness testutils, testkit and simulators, which SonarCloud analyses as tests, the samples and the collectors); a new module is added there too; not published |

`docs/` holds the documentation (Markdown; diagrams in Mermaid) and `examples/` the compose setups, configuration
profiles and real-world specifications; neither is a Maven module. `examples/compose/crawl` crawls a local site
through two Lightpanda services (each reached only under its `--advertise-host` name), its `crawl.dc` checked by the
server's `SpecificationAnswerTest`; `docs/user/crawling.md` is the guide. The example specifications are text,
`examples/specs/*.dc`, with the server's `worker.config/page-test.dc`; the tests of data-collector-dsl,
data-collector-dsl-model and data-collector-core read every one (finding the repository root by `examples/specs`),
and core runs the golden runs from it, so a change that breaks an example fails the build. The specifications of
the collectors are in `collectors/<collector>/specs`, which only the collector's tests read.
`CHANGELOG.md` (Keep a Changelog) records every user-visible change: a pull request that changes behaviour,
configuration, the image or the API adds its entry under the unreleased version. Documentation that a change makes
wrong is updated in the same pull request.

Until 2026-11 every module was a repository of its own; their histories were imported here with `git filter-repo`
(old tags prefixed with the repository name, e.g. `data-collector-api/2.0.4`). 3.0.0 is the first version built from
this repository: the migration of 2.x to the 3.x libraries, current dependencies and JDK 27, with the behaviour of
2.x. Its last commit on master is the tag `base-4.0.0`; it is not released. Master is 4.0.0, the modernisation: a
specification becomes a value that is checked before it runs, a text language replaces the JSON form, one component
owns the stream, and fetchers, query languages and runners are plugged in. The tag `engine-nodes-last` is the last
commit that has the engine of 2.x (nodes, handlers, a thread pool); master has one engine, which runs the model. The
plan and its order of work are in the owner's notes; the work goes PR by PR.

## Invariants (never violate)

- **Nothing from a private code base.** This repository is public. Where work here learns from a private code base,
  nothing names or points to it or its owner (code, tests, fixtures, docs, file and branch names, commits and their
  authors, pull requests, issues, comments), and no code, configuration or data is copied from it: it is written anew,
  from public documentation. Planning and analysis live outside the repository.
- **JDK 27 baseline** (`maven.compiler.release` 27; owner's decision, 2026-11-26): dc is built for, tested on and runs
  on JDK 27 only (`ci.yml`, the image). JDK 17 and JDK 28 are out of scope. Its preview features are on everywhere
  (`--enable-preview`: javac, Javadoc, every Surefire `argLine` after `@{argLine}` as `${preview.argLine}`, the
  server's `java.args` and `check.args`, the `justfile`'s recipe `dev`, `sonar.java.enablePreview`), for the structured
  concurrency of the engine. They are used only for `StructuredTaskScope` and its types, each use
  with `@SuppressWarnings("preview")`, and only in `io.descoped.dc.core.engine.TaskGroup`, which names the API by
  its full name (an import of a preview API cannot carry the suppression). The secrets client keeps secrets in guarded
  native memory and needs native access: `--enable-native-access=io.descoped.safe` in every Surefire `argLine`
  after `${preview.argLine}` as `${native-access.argLine}` (empty in the modules whose tests make no secrets client,
  `ALL-UNNAMED` in the samples that run on the class path (the module `embedding` runs on the module path, with it empty)), in the server's `java.args` and `check.args`, and in
  the `justfile`'s recipe `dev`.
- **4.0.0 keeps what dc can do, not how it is said** (owner's decision, 2026-12-03: dc has no users, the modernisation
  is a full refurbish and breaks compatibility on purpose). Held: the stream's guarantees (one message per position, in
  the source's order, each position once, also after a resume (today only for a text with one `items` step whose
  feed keeps its values: the other cases are pinned in `ListingResumePinsTest` until the state between runs closes
  them); nothing after a refused publish; a page in
  `<topic>-pages`, under its page mark, only when it is complete) and the feature set, which the golden runs prove: what
  every specification in `examples/specs` and `page-test.dc` collects, it still collects (the `*GoldenRunTest` classes
  of data-collector-core and their files in `src/test/resources/golden`; each run starts from the example's text, read
  into the model, with the task settings the example had, `ExampleSettings`), and what the collectors' specifications
  collect, held by their golden runs in `collectors/<collector>` (some capabilities, an `oauth` login, a certificate
  bundle, `xpath`, only there): removing a collector or its golden runs drops a capability. Not held: Java names, the names and the
  form of a specification, configuration keys, endpoints, health and metric names, the layout of the stream. They change
  where that makes dc simpler, never for its own sake. A pull request that moves a golden file or a pin shows the
  difference and says why. Dropping a capability needs the owner's decision first.
- **Core and features** (owner's decision, 2026-12-05; design D7 and D8 in the owner's notes): the language is a core
  (`core 1`) and versioned features (`api 1`, `crawl 1` and `journey 1`, which build on `api`, `auth 1`, which builds on those, one per
  query language, one per function provider). Every specification starts with its `uses` line; conformance is strict (a feature, a version or a
  word the text does not name is refused); a minor version only adds, a major may remove; no feature takes a word of the
  core or of another feature as its own (a feature may let its blocks use the words of a feature it builds on, as
  `auth` uses `api`'s request words; the word stays its owner's and the text names the owner); one thing has one way to be said. A new feature, or a new major of one, needs the owner's
  decision. Until dc 4.0.0 is released the built-in features stay at their first version and change in place, each
  change with its documents in the same pull request (owner's notes, 2026-12-06). Each feature version has a JSON
  document for tools, written from the tables and never by hand (`docs/language/<name>-<version>.json`, its form
  `docs/language/feature.schema.json`), and the documents of `docs/language` take their tables from the same tables; a
  change to a feature's words changes its documents and its version in the same pull request.
- **The crawl** (owner's decision, 2026-12-06; the crawl plan in the owner's notes): a crawl is a feature of its own,
  `crawl 1`, never folded into `api`. Core holds the web standards and what every crawl needs: the fetcher interface
  and its `http` fetcher, URLs and their canonical form, `robots.txt` (obeyed, as a page's `noindex` and `nofollow` are, except where a crawl's `robots allow` applies on a
  host the operator lists in `data.collector.crawl.robots-override-hosts`; a `robots allow` of an origin's root bypasses
  its `robots.txt`, an unreachable one then failing nothing, `crawl-delay` still a cap when read; owner's decisions,
  2026-12-06 and 2026-12-07), sitemaps, the kind of a document
  from its `Content-Type` and its first bytes (never from its URL), the frontier, limits per host, redirects followed
  by dc one hop at a time, and the guard against loopback, private and metadata addresses. What talks to an outside
  engine is a plug-in: the `browser` fetcher speaks the Chrome DevTools Protocol with the JDK's WebSocket to
  Lightpanda, an unchanged image in containers of its own (never in dc's image; no Playwright). A plug-in fetcher
  gives documents and never writes the stream or decides scope, order or what is seen. Lightpanda runs from its
  official image pinned by digest (Renovate keeps the pin), telemetry off, with `--block-private-networks` (the check
  against DNS rebinding) and its DevTools port never published beyond loopback or a private network. A crawl's stream holds each URL
  once, in the frontier's order, which with the batches depends on the text and the site and never on threads or timing,
  and at most one batch past the last commit record.
- **Journeys** (the browser-login design, 7.31 in the owner's notes; decided on the owner's delegation, 2026-12-08):
  `journey 1` runs a login in a real browser; dc still never poses as one in a crawl. In a session the browser follows
  its own redirects, so the address guard is held two ways: dc asks it for every URL it opens itself, and the browser
  runs behind the operator's egress filter (private, link-local and metadata addresses refused, listed hosts only),
  without which no session opens. Requests are not intercepted, which would report a typed secret back,
  except the one navigation a login of the authorization code grant ends with: one pattern (the redirect URI with the
  state of the pushed request), failed in the browser so the code never leaves it, and `Fetch.requestPaused` the one
  event kept; dc needs an issuer with pushed authorization requests, so no page knows the state before the redirect. dc runs
  a journey only to the origins the operator lists and, when it gives a login its session, only to an encrypted topic;
  a login that needed a person is never run again in a run. The journey's
  browser is Chromium (`chromedp/headless-shell`, unchanged, pinned by digest, used once, never in dc's image); CI
  tests it behind Squid (`ChromiumTest`), and `examples/compose/journey` shows the network. dc stores what a source gives,
  raw, converts nothing, and never poses as a browser.
- **No compatibility code.** No backward-compatibility shims, deprecated aliases, data-migration code or migration
  guides, for 2.x, for 3.0.0 or for an earlier state of 4.0.0. What a change replaces is removed in the same pull
  request.
- **dc's own rules where a library has others.** Configuration is read through
  `io.descoped.dc.application.server.Configurations` (every class path match, environment variables and system
  properties add keys, values are literal), and the
  `discarding` connector is the default of a `Worker` built without a connector setting (tests and samples); the server
  image ships the content store connector `rawdata` only, the query language `css` and the fetcher `browser`.
- **One reactor, one version.** Every module inherits the root POM and is released with it; modules depend on each
  other with `${project.version}`, never on released 2.x versions. Dependency versions are properties in the root POM,
  not `dependencyManagement`, so the BOM manages the SDK's modules only.
- **The Descoped libraries move together.** service-provider-api, dynamic-configuration, secrets-client and
  rawdata-client are on 3.x, encryption-util on 4.x, and safe-buffers (`io.descoped.safe`, the guarded memory and
  OpenSSL of secrets-client and encryption-util, pinned by `safe-buffers.version` so both get one version) on 0.x; a
  later major moves all of them in one pull request (rawdata-client 3 needs service-provider-api 3 under the JPMS
  module name 2 used). Renovate groups their majors. Their providers
  (rawdata `filesystem`, `gcs`, `s3`, `postgres`; secrets `safe-configuration`, `mounted`, `google-secret-manager`,
  `aws-secrets-manager`) are `runtime` dependencies, never `requires`d: the API modules declare `uses`.
- **Plug-ins behave the same.** Every plug-in's tests extend the contract of its kind (`io.descoped.dc.test.contract`,
  data-collector-testutils: fetchers, query languages, function providers, signers, engine observers, content stores,
  stores of host state) and pass; a plug-in that cannot meet a point says so through the contract's hook, never by
  skipping. `SdkBoundaryTest` holds the boundary: a plug-in requires no dc module but `io.descoped.dc.api`; api, dsl,
  dsl-model and core require or name no plug-in and name no closed source of the samples. (Core names the language
  `css`, which a crawl's `follow links in` takes and its text declares; no module or class of a plug-in.) Content stores: every
  provider's tests extend `ContentStoreContract` and pass. A difference a caller can see is either in the by-design table of
  `docs/developer/architecture.md` (*Content store connectors*) or a defect; a provider gets no limit or feature of its own.
  What stores do the same way is in `BufferingContentStore` (data-collector-api), which both connectors extend. A store
reads a topic back with `ContentStore.read` (each message's contents by key, the manifest among them), which a crawl resumes and a recrawl compares with (`discarding` keeps no content, by design); what
dc writes of its own has no request and the resource type `record`. The
  limits and the topic name rule are dc's (`ContentStoreLimits`, `ContentTopics`) and equal rawdata-client's. Every
  store of host state (`memory`, `local`, `postgres`) passes `HostStateStoreContract`, its
  leases included, in the same way.
- **Ids are UUIDv7** (`io.descoped.dc.api.ids.TimeOrderedIds`), as rawdata-client 3 gives messages. They are ordered
  with `TimeOrderedIds.ORDER` (unsigned), never `UUID.compareTo`.
- **JPMS.** Every module except testutils, testkit and simulators is a named module. A provider of the plug-in API is looked up through `Providers` only, never with `ServiceLoader` elsewhere. A module whose exported API exposes another module's types
  `requires transitive` it. No `requires` a module does not use, except one that only puts a module in the module
  graph, with the reason beside it. Services loaded with `ServiceLoader` are registered with `provides` in
  `module-info.java` and in `META-INF/services`. The application's `Controller`, `Component` and `Service` classes
  take constructor arguments, which `provides` does not allow: they are listed in `META-INF/services` only, and
  `UndertowApplication` reads those files.
- **Lint.** `-Xlint:all -Werror` and Javadoc doclint `all` with warnings failing are the rule, with standing exceptions:
  `-classfile` (dependencies' class files that reference annotation classes they do not ship) and `-this-escape`,
  because some classes that stay open for subclassing call overridable methods from their constructors
  (`BufferingContentStore`, a few server and test classes). No annotation processors run (`-proc:none`). A module lists
  in `lint.exclusions` in its POM, with the reason, what it cannot change: `requires-automatic` /
  `requires-transitive-automatic` for a dependency without a `module-info` (dropped when an upgrade gives it one) and
  `opens` for a package of resources only. Anything else a module still breaks is listed in `lint.exclusions` /
  `doclint.exclusions` until its revision empties it, and nothing is added.
- **Undertow 2.4.x** stays the HTTP server (owner's decision, 2026-11-18).
- **Security.** The resolver of the address guard is never public: the client resolves names by itself, so a caller's
  resolver would be a way around the guard. A specification has no expression language: a value is a text with `${name}` or
  `${provider.function(...)}`, a whole number, `true`, `false`, a query, `setting '...'` or `secret '...'`, and nothing in a
  specification runs code but the query languages and the functions of the `FunctionProvider`s a deployment installs; a
  value that reads a setting or a secret or makes a call, and what reads it, is secret, and a dry run's request URL masks secret
  names, settings and calls; a fetcher's option that reads a setting or a secret name is secret, and no fetcher is
  called in a dry run; classes named in a specification are never loaded by name; every server endpoint requires
  authentication, and CORS and JMX are off by default; TLS chains are verified, never trusted by comparing certificates;
  credentials go only to the origins they are for: the source's headers (or the worker's) and its signer to the origin
  of the source's URL, a login's headers (an `oauth` login's Bearer session too) to that origin and the origins it lists with `for`,
  an `oauth` login's grant and client proof only to the https token endpoint its issuer's metadata names, and only for
  an issuer the operator bound the credential to, a `secret '...'` (directly, through a name or a call, in a request
  or a login's request or header) only to the origins `data.collector.credentials.<name>.origins` binds it to, and a
  signer's `key` argument only to sign for those origins (a secret or key bound to no origin, or to issuers only, refuses
  the run), a redirect carries a credential only to an origin it is bound to (what is not bound is left out, a header that holds a setting or a call and reads no secret stays at the request's
  origin, and a
  307/308 body, a request target or a fetcher's option that reads a secret not bound to the hop's origin fails it,
  `redirect.secret`), a redirect to another origin than the request's is stored and shown by its origin alone (`origin/****`: the
  manifest's `final-url`, logs, `debug`, a failure, `/health`), since a pre-signed URL's signature is a credential while
  it lasts, and so is a journey's page at another origin than the journey's; a crawl keeps its final URL whole, as the
  document's identity, which a recrawl reads back (`RequestSender.Prepared.stored`/`.shown`, `Origins.originAlone`); dc reaches no loopback, private, link-local, shared or metadata address for a host the text does
  not write (`AddressGuard`, every hop; a written host only never a metadata address; a host that is a number not in
  canonical IPv4 form is refused everywhere; the operator's
  `data.collector.http.allowed-addresses`), a refresh token a login rotates is written back to the secrets
  provider as soon as the issuer's 2xx answer is read, before it is checked and before the new access token is used (a failed write fails the run), a DPoP key lives in memory for the run and
  a proof is never logged, cached or shown, and a login's cookies stay in memory and go only where both the cookie's
  rules and the login's origins allow, and a request with a login
  to any other origin fails before it is sent (a certificate bundle's client certificate is offered to any server that
  asks for one; it is not a secret); topic names and positions are validated and never spliced into file paths, SQL or
  object names; encryption fails closed when a key or secret is missing; a query language's failure carries no parser's message and no parser's exception as its cause, only its class
  and line and column; secrets, `Authorization` headers, configuration
  values and what a declared login gives (its `next` values and headers) never reach logs, exception messages, health
  output, manifests or a dry run's answer (except the headers the operator sets to go to every host: the
  `User-Agent` with its contact and `Accept-Language`). Secret values (the content encryption keys, a certificate bundle's secrets, a `secret '...'`, a
  login's client key and client secret)
  are read with the secrets client into guarded memory, used inside a `Secret`'s callback and closed; they are never in
  dc's configuration, whose `rawdata.encryption.*` and `data.collector.sslBundle.*` keys (and `data.collector.secrets.*` for a run's secrets) name the secrets and configure
  the provider. What must pass the heap is copied as late as it
  can be and wiped where dc owns the array: a text that may hold a secret is put together in a `WipedText`, never a
  `StringBuilder`; a login's client secret and refresh token are `Secret`s until the login ends and never a `String`; the
  body of a request that reads a secret or belongs to a login, and a login's answers, are wiped once used.
  `docs/developer/architecture.md` (*Secrets in memory*) lists where each secret is on the heap; a change to a secret's path changes
  that table (`SecretsWipedTest`). (Known violations in the 2.x code are being fixed PR by PR; new code must not add any.)
- **Always the latest stable version** of every library, plugin, action, base image and engine (PostgreSQL 18), except
  where a rule above or in `renovate.json` holds one back. Pre-releases only on request. Old and outdated code and
  configuration is removed, not carried along.
- **Publishing.** Releases only on the owner's word ("release X.Y.Z" approves every step), from `master` only, by the
  `Release` workflow (`release.yml`), from a tag `vX.Y.Z` that `release:prepare` makes; SNAPSHOTs only from CI to
  maven.descoped.io. Never add `<distributionManagement>`, and no AWS account ID or CodeArtifact endpoint in any public
  file (POM, workflow, deployed POM, CI log). How: [releasing](../docs/releasing.md).
- **A release is the server image on Docker Hub, and nothing goes to Maven Central** (owner's decision, 2026-12-09,
  which replaces "the SDK on Maven Central" of 2026-12-08). The image, `descoped/data-collector`, is the only way the
  server and the plug-ins it ships reach users. No jar is released: the libraries (the SDK's modules, the other
  plug-ins, the test harness) are published only as SNAPSHOTs, by CI, to maven.descoped.io; how released versions of
  them will be distributed is the owner's decision, not made yet. `release.yml`, started by the owner, checks (job
  `check`) that the tag is release:prepare's commit on a commit CI passed on, the version, the dated `CHANGELOG.md`
  section, that the section fits GitHub's release notes, and that no dependency is a SNAPSHOT; then pushes the three
  variants (regular, distroless, debug; amd64 and arm64; SBOM, provenance, cosign; job `images`, in the environment
  `release`, master only, no approval) and makes the GitHub release once they are on Docker Hub (job
  `github-release`). A dry run (`dry_run=true`) runs the checks on master with the version set, builds the images and
  pushes and publishes nothing. The image follows LDS's scheme: one `Dockerfile`, a `jlink` runtime of Temurin 27 on
  distroless Debian 13 with OpenSSL 3 (the `base` images, not `base-nossl`: the Google and AWS secret stores need
  `libssl.so.3`), every base pinned by digest, `java` as the container's process (it resolves `ALL-SYSTEM`; the runtime holds the JDK modules `docs/developer/sdk.md` lists for plug-ins), everything under `/opt/dc` root's and not writable by the server (what it writes goes to `/var/lib/dc` or `/rawdata`; CI checks), `/opt/dc/plugins` there and empty, no remote access on in any
  variant (`JAVA_TOOL_OPTIONS` turns it on). CI builds and starts the three images on every build.
- **SNAPSHOTs go to Descoped's AWS CodeArtifact repository** only (read publicly at `https://maven.descoped.io/`),
  from CI's job `snapshot`: on a push to `master`, and on a run by hand on a branch under `X.Y.Z-<branch>-SNAPSHOT`;
  a release version is skipped, with no credentials taken. The job names the target on its command line (`-DaltSnapshotDeploymentRepository`, which applies to SNAPSHOTs
  only). **The POM has no `<distributionManagement>`**, in no profile: that is what makes a release version fail to
  deploy instead of reaching maven.descoped.io. Never add one. The AWS account and the publishing endpoint never go
  into the repository: CI takes the role from the organization secret `CODEARTIFACT_SNAPSHOTS_ROLE_ARN` and looks the
  endpoint up. The POM reads maven.descoped.io under the id `descoped-snapshots-public`, never `descoped-snapshots`,
  so the publishing token is not sent there.
- **SonarCloud**: one project, `descoped_data-collector-project`, for the whole reactor.

## Testing

- Tests are JUnit 6, compiled into their module (patch mode); test compilation relaxes only `-Xlint:exports` and
  `missing-explicit-ctor`, because test classes are not API, and in data-collector-core `-Xlint:preview`, because
  javac warns, past any annotation, where a test names `TaskGroup`, whose class file uses a preview API.
- A simulator's JSON keeps its order: a map of more than one entry is a `LinkedHashMap`, never `Map.of`, whose order
  changes between JVMs and breaks golden hashes.
- Most tests run against embedded servers from data-collector-testutils on localhost. The samples that need closed
  sources (Maskinporten, business certificates, SKE, Altinn, Toll, MoveIt) are disabled.
- An engine test is written against the text of a specification and what a caller can see (the stream and its pages,
  the requests the source got, how the run ended), never against the engine's classes: `EngineCase`
  (data-collector-core's tests) runs a text against the scripted source of data-collector-testutils
  (`Simulator.scripted()`), and the test kit's `build` makes every worker from the model: `EngineCase` is the kit's `SpecificationCase` with what only dc's tests ask of the engine. What an author needs goes in the kit; what names a class of the engine stays in `EngineCase`. Any other test takes its
  input from the text of a specification (`EngineCase`, or `TextModels` for a model) or calls the thing with plain
  values, as the engine calls it. A test reads a worker's services through `WorkerInternals` (executor); `Worker.services()` is package-private. The samples' `WorkerSeams`, in the same package, records a worker's HTTP client where a journey runs, which core's tests cannot. The processors of
  the tests are in `TestProcessors` (core) and `TestProviders` (testutils). `EngineCase` runs share the JVM's host
  limiters (cleared before each case); every case and every made-up case asserts that each run gave back every place
  it took and left its hosts. The test servers of testutils keep their LMDB under `target/test-server`; the first of them in a JVM removes
  `_host-limits` there, so a build starts from nothing.
- The made-up cases: `GeneratedCasesTest` (data-collector-core) runs 400 made-up specifications (`CaseGenerator`, each a
  list or a feed paged by position or by page, ending at a null next or a `stop when`, read ahead 0 to 5; seed 1, about
  half with a fault, each resumed after its fault) and requires each to keep the guarantees of the stream
  (`CaseGuarantees`, with the kit's `StreamGuarantees`). A case that breaks one is made smaller and printed with its seed and number:
  `-Dcomparison.seed=… -Dcomparison.case=…` runs it again, `-Dcomparison.cases=…` runs more. The test is never weakened
  to hide a broken case. CI runs it a second time on one processor, a step of the job `build`. It also runs 200 made-up crawls
  (`CrawlGenerator`, held message for message to `CrawlOracle`, which works the crawl out on one thread from the site and
  the text alone, each also resumed after its fault, and each that ends recrawled on its unchanged site): `-Dcomparison.crawl=…` runs one, `-Dcomparison.crawls=…` more.
- The odd behaviours the engine keeps are listed in `docs/developer/architecture.md`, each with the test that holds it. One
  that is removed goes from the list and gets an entry in `CHANGELOG.md`.
- An engine test holds on a machine with one processor and on one with many. It never asserts an order the engine
  does not fix (two requests that two items send at the same time: assert them sorted, or as a set and a count), and
  a test whose outcome depends on how many items run at once sets `data.collector.worker.threads` itself, because
  its default is the processors plus two. Before a new engine test is pushed it is also run with few processors:
  `JDK_JAVA_OPTIONS="-XX:ActiveProcessorCount=1" ./mvnw …`, then 2 and 4 (`-DargLine` does not reach the test JVM).
- Long work, and work that waits, never runs on the JVM's common pool, which has one thread on a machine with one or
  two processors: a `CompletableFuture.supplyAsync` or `runAsync` in main code names its executor (`OwnThread`).
- A test that calls a real public API (brreg) is tagged `@Tag("live")`: the default build leaves it out, `-P live`
  runs only those, and `live.yml` runs them weekly. Never let a pull request depend on an outside service.
- `HostLimiterSoakTest` (enhetsregisteret-worker, `live`) is the host limiter's soak run against brreg: low caps its
  text declares (at most 4 at once, 5 per second, start with 1), a bounded time (`-Dsoak.duration`, default `PT20M`, at
  most `PT30M`), every decision of the limiter written to `target/limits-soak/<host>.jsonl` (numbers and the host
  only), which `live.yml` keeps for 30 days after every run. It asserts only no block, the caps and every place given
  back, never a latency.
- When a change switches on tests that never ran, run the suite about ten times before pushing
  (`for n in $(seq 1 10); do ./mvnw -B -q verify || break; done`), and disable a test only with its reason in
  `@Disabled("…")`: what it needs, or the root cause.
- A module that gives Surefire an `argLine` starts it with `@{argLine}`, or its tests report no coverage.

## Maven Wrapper

- `./mvnw` pins Maven (`.mvn/wrapper/maven-wrapper.properties`, type `only-script`, so no jar in the repository) and
  checks the download against `distributionSha256Sum`. CI runs `./mvnw`. When Maven is bumped, by Renovate or by hand,
  set `distributionSha256Sum` to the SHA-256 of the new `apache-maven-<version>-bin.zip`, after checking that zip
  against the `.sha512` Maven publishes next to it. A stale checksum fails the build, it never skips the check.

## Commands

```sh
./mvnw verify                    # compile with -Xlint:all -Werror, tests
./mvnw verify javadoc:javadoc    # plus Javadoc with doclint, warnings fail the build
./mvnw verify -P coverage        # JaCoCo report per module, and the reactor's in data-collector-coverage
./mvnw verify -P live            # only the live tests, against real public APIs
```
