---
title: "What dc can do"
description: >-
  Every capability of dc, by area: the collection modes, the language, the stream and resume, crawls, journeys,
  connectors, logins, limits per host, security, the server and building on dc, each with a link to its page.
order: 0
---

# What dc can do

This page lists every capability of Data Collector (dc), grouped by area, with a link to the page that explains each
one. It is for anyone who wants to know whether dc fits a source, and for authors who want to see what exists before
they write. It explains nothing in depth: [Key concepts](concepts.md) is the model of dc, and
[Getting started](getting-started.md) is a first run.

## Collection modes

dc collects in four modes, which differ in what decides the next request
([Collection modes](concepts.md#collection-modes)).

- **api.** The text says each request, how to page and what to store ([Collecting from an API](specifications.md)).
- **crawl.** dc fetches a web site from a start URL and its sitemaps, and follows links within the scope the text
  declares ([Crawling a site](crawling.md)).
- **journey.** Steps run in order before there is data, by requests, such as an export job, or in a browser, such as a
  person's login ([`journey 1`](../language/journey.md)).
- **connector.** A plug-in that knows one product decides each request, and dc sends it through the login, the host
  limiter and the address guard ([Collecting with a connector](connectors.md)).
- **Modes combined.** A journey hands its last page or answer to the api steps, or gives a login its session for the
  requests and the crawl after it, and dc refuses every other mix ([Collection modes](concepts.md#collection-modes)).

## The specification

A specification is one text that says what to collect ([A specification](concepts.md#a-specification)).

- **Versioned features.** The `uses` line names each feature with its version, and dc refuses a word of a feature the
  line does not name ([The uses line and features](concepts.md#the-uses-line-and-features)).
- **Parameters.** A `parameter` has a default that a task can replace, and a topic that reads it collects to one topic
  for each value ([Parameters](specifications.md#parameters-and-their-values-from-the-task)).
- **The source.** The `source` holds the base URL, headers sent only to its origin, a client certificate, a signer
  and the limits of its host ([The topic and the source](specifications.md#the-topic-and-the-source)).
- **Requests.** `get`, `post`, `put` and `delete` take parameters, headers, and a body of a form, a text or multipart
  parts ([Requests](../language/api.md#requests)).
- **Accepted answers and retries.** `accept` lists the statuses that pass, perhaps only when a query of the body gives
  a value, and `retry while` asks again while the source answers "not ready"
  ([What is accepted](specifications.md#what-is-accepted-and-what-is-tried-again)).
- **Feeds.** A `feed` asks for a source page by page, from a `start` value, paged by a number, a position, a cursor or
  a whole next link ([Paging with a feed](specifications.md#paging-with-a-feed)).
- **The end of a feed.** A feed ends when `next` gives nothing, when a page has no entries, or when `stop when`
  holds ([A feed that says it is done](specifications.md#a-feed-that-says-it-is-done)).
- **Items and keys.** `items` splits an answer into entries, and `key` reads each entry's position
  ([Items, keys and what is stored](specifications.md#items-keys-and-what-is-stored)).
- **Stored documents.** `store` keeps an entry or a whole answer under the entry's position, so one position can hold
  several documents ([What a position stores](concepts.md#topic-position-and-the-content-stream)).
- **Calls and each.** `call` runs another function with values from the document at hand, and `each` runs steps for
  each element of it ([A request for each item](specifications.md#a-request-for-each-item)).
- **Large exports.** `json-items` and `xml-items` split a JSON array or an XML document of up to 8 GiB as it streams
  from a file ([The body of an answer](../language/api.md#the-body-of-an-answer)).
- **Queries.** `jq`, `xpath`, `regex` and `css` read values and lists, and chain with `|`, as in
  `css 'span.year' | regex '[0-9]{4}'` ([Queries](specifications.md#queries-in-jq-xpath-regex-and-css)).
- **Values.** A value is a text with `${name}`, a number, `true` or `false`, a query, a setting, a secret or a call,
  and nothing in it runs as code ([Values, settings and secrets](concepts.md#values-settings-and-secrets)).
- **Settings and secrets.** `setting 'name'` reads the server's configuration, and `secret 'name'` reads the secrets
  provider when a request needs it ([Settings and secrets](specifications.md#settings-and-secrets)).
- **Functions of a plug-in.** `${provider.function(...)}` calls a function that a plug-in of the deployment gives
  ([Functions of a plug-in](specifications.md#functions-of-a-plug-in)).
- **Signers.** `signed by` signs each attempt of a request with a signer that a plug-in gives
  ([Signers](../language/api.md#signers)).
- **Processors.** A `process` step runs a processor of the deployment on an answer, and later steps see the names it
  yields ([Steps](../language/api.md#steps)).

## Before a run

dc checks a text before it sends a request, and can try one page without a run.

- **Check.** dc reports each mistake with its code, line and column, from `POST /specifications/validate` or from the
  image's check command ([Check a specification](specifications.md#check-a-specification)).
- **Dry run of one page.** A request, a feed or a crawl runs against an answer you saved, and dc shows the requests,
  entries, positions and next page, sending and storing nothing
  ([Try one page with a dry run](specifications.md#try-one-page-with-a-dry-run)).
- **Drafts.** The draft command reads an OData `$metadata` or an OpenAPI 3.0 or 3.1 document and prints a checked
  specification, with a comment where a person must decide ([Drafting from an API document](drafts.md)).
- **The editor.** The VS Code extension colours `.dc` files and `dc` code blocks in Markdown, the words of plug-ins
  included ([Editing in VS Code](specifications.md#editing-in-vs-code)).
- **The language for tools.** Each feature version has a JSON document, and `GET /language` lists the features a
  server has ([The JSON documents](../language/README.md#the-json-documents)).

## The stream

A run writes what it collects to a topic, with guarantees that hold also when a run stops
([Topic, position and the content stream](concepts.md#topic-position-and-the-content-stream)).

- **Guarantees.** Each position is one message, written once and in the source's order, also after a resume, and a
  run writes nothing after a refused publish ([What the stream guarantees](concepts.md#what-the-stream-guarantees)).
- **At once, in order.** The entries of a page run at the same time and a feed reads pages ahead, while one writer
  keeps the source's order ([Publishing order](../language/api.md#publishing-order)).
- **The manifest.** Each message says, for each document, its URL, status, headers with secret ones masked, type,
  size and SHA-256 ([Topic, position and the content stream](concepts.md#topic-position-and-the-content-stream)).
- **Kinds of document.** dc tells 16 kinds, such as JSON, HTML, PDF and XLSX, from the `Content-Type` or the first
  bytes, never from the URL ([The body of an answer](../language/api.md#the-body-of-an-answer)).
- **Raw content.** dc stores what a source gives, decoded from `gzip` or `deflate`, and converts nothing
  ([What dc is](concepts.md#what-dc-is)).
- **Content stores.** `rawdata` writes topics to memory, files, PostgreSQL, Google Cloud Storage or Amazon S3, and
  `discarding` checks everything and drops it ([Content stores](concepts.md#content-stores-and-encryption)).
- **A topic as files.** The server can write each message of one topic as files, a folder for each position
  ([A topic as files](operations.md#a-topic-as-files)).

## Resume and later runs

A run that stops is resumed, and a later run reads what the source gained
([Pages, page marks and resume](concepts.md#pages-page-marks-and-resume)).

- **Resume.** A run that stops, fails or crashes goes on where it stopped at the next run, with no word in the text
  ([How a run resumes](specifications.md#how-a-run-resumes)).
- **Several listings.** A text with two feeds, or a list and then a feed, resumes each by its own records
  ([Resuming](../language/api.md#resuming)).
- **Only what is new.** A later run of a feed that ended asks for its last page again and writes only the entries it
  did not write before ([Run it again](getting-started.md#run-it-again)).
- **Carried values.** `carry` keeps a value from where a pass ends, such as a cursor or the time the pass started,
  and the next pass starts from it ([Carried values](specifications.md#carried-values-for-the-next-pass)).
- **When the source starts over.** `restart when status 410` starts a feed or a journey over when the source refuses
  an expired delta link or job ([When the source starts over](specifications.md#when-the-source-starts-over)).
- **Recrawl.** The task setting `previous` names an earlier crawl, and dc writes an unchanged page as `unchanged`,
  without its document ([Recrawling](crawling.md#recrawling-storing-only-what-changed)).

## Crawls

A crawl reads a web site within the scope its text declares ([Crawling a site](crawling.md)).

- **Scope.** `within` prefixes, with exceptions and other hosts, say which URLs a crawl may fetch, on every redirect
  too ([The scope](crawling.md#the-scope)).
- **Robots rules.** A crawl obeys each origin's `robots.txt` and each page's `noindex`, `nofollow` and
  `X-Robots-Tag` ([robots.txt, noindex and nofollow](crawling.md#robotstxt-noindex-and-nofollow)).
- **The override.** `robots allow` lifts those rules only on the hosts the operator lists, for a site of your own
  ([The override](crawling.md#the-override-for-a-site-of-your-own)).
- **Sitemaps.** A crawl reads sitemaps, sitemap indexes, text lists and gzip files named by `robots.txt` or the text,
  and never guesses one ([Sitemaps](crawling.md#sitemaps)).
- **Links and depth.** `follow links to depth n`, perhaps only in a CSS region of the page, follows links and records
  what became of each ([Links and depth](crawling.md#links-and-depth)).
- **Kinds and a bound.** `keep` names the kinds of document to store, and `pages at most` bounds the crawl
  ([What is stored, and the bound](crawling.md#what-is-stored-and-the-bound)).
- **Pages made by scripts.** `fetch with browser` renders HTML pages in a headless browser, and holds each request of
  the page to dc's host limiter and address guard ([The browser](crawling.md#pages-made-by-scripts-the-browser)).
- **A site behind a login.** A crawl uses a login, or a journey in a browser beside it gives the login its session
  ([A site behind a login](crawling.md#a-site-behind-a-login)).
- **The same order every time.** The stream's order depends only on the text and the site, and a crawl commits in
  batches of 16 so a resume goes on after the last commit
  ([Running, stopping and resuming](crawling.md#running-stopping-and-resuming)).

## Journeys

A journey does steps in order, each on what the step before left ([`journey 1`](../language/journey.md)).

- **By requests.** Requests run in order, each reading values for the next from its answer, and `wait for` asks
  again until a job is ready
  ([A journey by requests](journeys.md#a-journey-by-requests)).
- **A later run.** dc records each answer of a journey by requests before it sends the next request, so a later run
  goes on after the last step ([A later run](../language/journey.md#a-later-run)).
- **In a browser.** A journey opens pages in Chromium, types, clicks, selects and waits for a URL, a text or an
  element ([The steps in the browser](../language/journey.md#the-steps-in-the-browser)).
- **Typed secrets.** A journey types a secret only into a field of the top page, only on the origins the secret is
  bound to, and only for an encrypted topic ([Typed secrets](journeys.md#typed-secrets)).
- **The browser's network.** The browser of a journey runs behind the operator's egress proxy, and dc opens only the
  origins the operator lists ([A journey's network](security.md#a-journeys-network)).

## Connectors

A connector is a plug-in that knows one product and adds words for it to the language
([What a connector is](connectors.md#what-a-connector-is)).

- **A walk.** The text says what to collect in the product's words, and the connector decides each request
  ([A specification with a connector](connectors.md#a-specification-with-a-connector)).
- **Passes and checkpoints.** A walk commits its parts, writes checkpoints, resumes from the latest one, and a later
  pass writes what changed ([Passes, stops and later runs](connectors.md#passes-stops-and-later-runs)).
- **A login for each part.** A connector's words name its logins, and each request goes only to the origins of its
  own login ([The connector's logins](connectors.md#the-connectors-logins)).
- **The deployment's connectors.** The image ships one connector, `sharepoint 1`, with a reference of its own
  ([sharepoint 1](../extensions/sharepoint.md)).

## Logins

A login gives requests the credentials a source asks for, in every mode ([Logins](logins.md)).

- **By requests.** Requests the text writes get a token, and the headers the login gives go to the source's origin
  and the origins it lists with `for` ([A login by requests](logins.md#a-login-by-requests)).
- **When a login runs.** A login runs before the first request that names it, again after a `401`, and before its
  token expires ([When a login runs](logins.md#when-a-login-runs)).
- **A login that uses another.** A login's requests may use another login, and dc refuses a ring of logins
  ([A login that uses another](logins.md#a-login-that-uses-another)).
- **OAuth 2.0.** An `oauth` login finds its issuer's metadata by RFC 8414 or OpenID discovery and gets its token
  itself ([An oauth login](logins.md#an-oauth-login)).
- **Grants.** dc does the client credentials, JWT bearer (RFC 7523) and refresh token grants, and the authorization
  code grant through a journey ([The grants](logins.md#the-grants)).
- **Client proofs.** The client proves itself with a private key, a certificate bundle, a client secret or mutual TLS
  ([The client's proof](logins.md#the-clients-proof)).
- **Rotated refresh tokens.** dc writes a rotated refresh token back to the secrets provider as soon as the issuer
  answers, and one task at a time uses it, across servers too
  ([The refresh token grant](logins.md#the-refresh-token-grant)).
- **Bound tokens.** `bind dpop` (RFC 9449) proves each request with a key held in memory for the run, and `bind tls`
  (RFC 8705) binds the token to the client certificate ([Bound tokens](logins.md#bound-tokens)).
- **FAPI 2.0.** `profile fapi 2` holds a login to the FAPI 2.0 Security Profile in the text, at the start of the run
  and on every answer of the issuer ([The FAPI 2.0 profile](logins.md#the-fapi-20-profile)).
- **A person's login.** The authorization code grant with PAR and PKCE runs in a browser, and the code never leaves
  the browser ([A person's login through a journey](logins.md#a-persons-login-through-a-journey)).
- **A login from a journey.** `auth name from journey` takes the cookies of a journey's browser as a login's session
  for later requests or a crawl ([A login from a journey](logins.md#a-login-from-a-journey)).

## Limits per host

Every request waits at the host limiter of its host before it is sent ([Limits per host](limits.md)).

- **Every request.** The requests of every function, login, retry, redirect and fetcher pass the limiter, with no word
  in the text ([Limits per host](limits.md)).
- **A pace it learns.** The limiter sends more requests at once while a host answers well and fewer when it does not,
  and spaces them evenly ([Limits per host](limits.md)).
- **Caps.** `at most n at once` and `at most n per second` cap the source's host, and a `limits for` block caps
  another host ([Limits](../language/api.md#limits)).
- **Budgets and costs.** `budget 10000 per 24h` counts the units every task spends on a host, and `cost` charges a
  request, an item, a header's value or a path ([Limits](../language/api.md#limits)).
- **The source's own count.** `left from header` and `renews from header` follow the units the source says are left
  ([Limits](../language/api.md#limits)).
- **Busy answers.** A `429`, a `503` or a status of `busy when` pauses the host for every task until its
  `Retry-After`, and without one the request waits a random back-off ([Limits](../language/api.md#limits)).
- **A retry budget.** At most a tenth of a host's answers of the last 2 minutes, plus 3, may be retries
  ([Retries and blocks](../language/api.md#retries-and-blocks)).
- **Blocks.** A `blocked when` status, a block page, or the third `401` or `403` in a short while fails every request
  to the host until a cool-down of 15 minutes ends ([Retries and blocks](../language/api.md#retries-and-blocks)).
- **Shared by tasks.** The tasks of a server share one limiter for each host, so a pause or a block from one task holds
  for all ([Limits per host](limits.md)).
- **Kept across restarts.** What the limiter learned, and each block, is kept in a store of host state
  ([The store of host state](limits.md#what-the-limiter-keeps)).
- **Several servers.** With the `postgres` store, servers share each host's places and budget fairly by leases, and
  each falls to 1 request at once while the store is out of reach
  ([Several instances](operations.md#several-instances-postgres)).
- **See and clear.** `GET /limits` shows each host's limit, pauses, blocks and budgets, and `DELETE /limits/<host>`
  ends a block ([Limits per host](rest-api.md#limits-per-host)).

## Requests and answers

dc's own HTTP client sends every request that is not sent by a fetcher plug-in
([How a specification runs](../language/api.md#how-a-specification-runs)).

- **Redirects.** dc follows each redirect itself, one hop at a time and at most 10, each hop through its host's
  limiter and the address guard ([Redirects](../language/api.md#redirects)).
- **Headers dc adds.** Where the text sets none, dc sends a `User-Agent` with the operator's contact, an `Accept` for
  the query language that reads the answer, and `Accept-Language`
  ([The headers dc adds](../language/api.md#the-headers-dc-adds)).
- **Bounded answers.** An answer is decoded as it arrives and held to 256 MiB, or 8 GiB for a streamed export, and a
  larger one fails at once ([The body of an answer](../language/api.md#the-body-of-an-answer)).
- **Client certificates.** A business certificate from a folder, a PKCS#12 archive or a secret store is offered to
  servers that ask for one ([Client certificates](security.md#client-certificates)).
- **Host mapping.** `data.collector.http.host-mapping` sends an origin's requests to another base URL, such as a test
  double, without a change to the text ([The HTTP client](configuration.md#the-http-client)).

## Security

dc decides where each credential may go and keeps secrets out of what it writes ([Security](security.md)).

- **The server's token.** Every endpoint needs a bearer token, and CORS and JMX are off by default
  ([The server's token](security.md#the-servers-token)).
- **Secret stores.** Secrets come from a local file, mounted files, Google Secret Manager or AWS Secrets Manager
  ([Secret stores](security.md#secret-stores)).
- **Guarded memory.** A secret is read into guarded native memory only when a request needs it, and closed after use
  ([Secrets in guarded memory](security.md#secrets-in-guarded-memory)).
- **Credentials bound to origins.** The operator binds each secret to the origins and each client credential to the
  issuers it may go to, and dc refuses a run that uses one unbound
  ([Where credentials go](security.md#where-credentials-go)).
- **Redirects and credentials.** A redirect carries a credential only to an origin it is bound to, and dc shows a hop
  to another origin by its origin alone ([Redirects and credentials](security.md#redirects-and-credentials)).
- **The address guard.** dc reaches no loopback, private, link-local or metadata address for a host the text does
  not write, on every hop ([The address guard](security.md#the-address-guard)).
- **Masking.** Secrets, secret headers, settings and what a login gives never reach a log, a manifest, health output
  or a dry run's answer ([What never reaches a log](security.md#what-never-reaches-a-log-or-an-answer)).
- **Encryption of topics.** The `rawdata` store encrypts content and manifests with keys from a secret store, and does
  not start when a key is missing ([Encryption of content](security.md#encryption-of-content)).
- **Hardened XML.** dc refuses an XML document with a `DOCTYPE`, so no entity is declared or read
  ([What a query reads and gives](../language/xpath.md#what-a-query-reads-and-gives)).

## Running the server

The server runs specifications as tasks over HTTP ([Running dc](operations.md)).

- **The image.** The server is one Java process in a container image, in a regular, a distroless and a debug variant
  ([The image](operations.md#the-image)).
- **A local stack.** `just up` starts dc from the repository, with setups for PostgreSQL, encryption, metrics, Google
  Cloud Storage, Amazon S3 and the Acme stand-in ([The stack](operations.md#the-stack)).
- **Tasks.** `PUT /tasks` runs a text as a task, with an entry limit, read-ahead, debug output and parameter values as
  query parameters ([Start a task](rest-api.md#start-a-task)).
- **One task per topic.** The server runs one task on a topic at a time, and answers `409` to a second
  ([A task](concepts.md#a-task)).
- **Stop a task.** `DELETE /tasks/<id>` asks a task to stop, and it ends its writes and leaves a topic the next run
  resumes ([Stop a task](rest-api.md#stop-a-task)).
- **How a run ends.** A run ends completed, canceled or failed, and a failure names its cause
  ([How a run ends](specifications.md#how-a-run-ends)).
- **Configuration.** Keys come from properties files, `DC_` environment variables and system properties, and
  `/health` shows them with their values masked ([Configuration](configuration.md)).
- **Health.** `/health` shows each task's state and history and the host limiter, and `/health/alive` and
  `/health/ready` answer probes ([Health](operations.md#health)).
- **Metrics.** `/metrics` gives Prometheus metrics of tasks, requests per origin, pages, entries, writes and the host
  limiter ([Metrics](operations.md#metrics)).
- **Logs.** The server logs to the console and a file, and the image holds a configuration that writes JSON lines
  ([Logs](operations.md#logs)).
- **Integrity check and recovery.** dc finds positions stored more than once in a topic, and copies a topic of a
  specification of `api`, `crawl` or `journey` to a new one up to its first duplicate; a connector's topic may hold a
  position again by design ([Integrity check and recovery](operations.md#integrity-check-and-recovery)).
- **Plug-ins of your own.** The server loads each plug-in from a folder of its own, and starts with all of them or
  none ([Adding plug-ins](operations.md#adding-plug-ins)).
- **Commands without a server.** The image checks specification files and drafts from API documents with no server
  running ([Checking a specification file](operations.md#checking-a-specification-file)).

## Building on dc

Plug-ins add to dc, and a Java application can run it ([The SDK](https://github.com/descoped/data-collector-project/blob/master/docs/developer/sdk.md)).

- **Ten kinds of plug-in.** Query languages, functions, signers, fetchers, connectors, processors, content stores,
  stores of host state, engine observers and readers of API documents ([Plug-ins](concepts.md#plug-ins)).
- **Plug-ins in the image.** The image ships the query language `css`, the fetcher `browser`, the OData and OpenAPI
  readers, a connector, two content stores and the store of host state `postgres`
  ([Adding plug-ins](operations.md#adding-plug-ins)).
- **Extension languages.** A plug-in adds its words to the language as a versioned feature, with a reference of its
  own ([Extension languages](../extensions/README.md)).
- **The SDK.** The plug-in API, the embedding API and the test kit are the parts of dc that others build on
  ([The SDK](https://github.com/descoped/data-collector-project/blob/master/docs/developer/sdk.md)).
- **Writing a plug-in.** A plug-in starts from the template and is held by the contract of its kind, so every
  provider behaves the same ([Writing a plug-in](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md)).
- **Embedding.** A Java application reads, checks, dry-runs, runs and prints specifications, and can refuse origins
  of its own choosing ([Embedding dc](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md)).
- **The test kit.** A case runs a specification on dc's engine against sources simulated on loopback, and compares
  the stream with golden files ([The test kit](https://github.com/descoped/data-collector-project/blob/master/docs/developer/testkit.md)).
- **Collectors.** dc's real specifications for real sources, each with its tests and golden runs, show dc at work
  ([Collectors](https://github.com/descoped/data-collector-project/blob/master/collectors/README.md)).
