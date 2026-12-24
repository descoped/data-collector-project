---
title: "What dc can do"
description: >-
  Every capability of dc, by area: the collection modes, the language, the stream and resume, crawls, journeys,
  connectors, logins, limits per host, security, the server and the SDK, each with a link to its page.
order: 0
---

# What dc can do

This page lists every capability of Data Collector (dc), grouped by area, with a link to the page that explains each
one. It helps you decide whether dc fits a source, and shows authors what exists before they write. It explains nothing
in depth: [Key concepts](concepts.md) describes dc's model, and [Getting started](getting-started.md) is a first run.

## Collection modes

dc collects in four modes, which differ in what determines the next request
([Collection modes](concepts.md#collection-modes)).

- **api.** The specification declares each request, the pagination and what to store
  ([Collecting from an API](specifications.md)).
- **crawl.** dc fetches a web site from a start URL and its sitemaps, and follows links within the scope, the set of
  allowed URLs, that the specification declares ([Crawling a site](crawling.md)).
- **journey.** Steps run in order before there is data, by requests, such as an export job, or in a browser, such as a
  person's login ([`journey 1`](../language/journey.md)).
- **connector.** A plug-in that supports one product determines each request, and dc sends it through the login, the
  host limiter, which rate-limits each host, and the address guard, which blocks server-side request forgery
  ([Collecting with a connector](connectors.md)).
- **Modes combined.** A journey passes its final page or response to the api steps, or provides a login's session for
  the later requests and crawl. dc refuses every other combination ([Collection modes](concepts.md#collection-modes)).

## The specification

A specification is one source text that declares what to collect ([A specification](concepts.md#a-specification)).

- **Versioned features.** The `uses` line names each feature with its version, and dc refuses a keyword of a feature
  the line does not name ([The uses line and features](concepts.md#the-uses-line-and-features)).
- **Parameters.** A `parameter` has a default that a task, one run on the server, can override, and a topic that reads
  it collects to one topic for each value ([Parameters](specifications.md#parameters-and-task-values)).
- **The source.** The `source` declares the base URL, headers sent only to its origin, a client certificate, a signer
  and the host's limits ([The topic and the source](specifications.md#the-topic-and-the-source)).
- **Requests.** `get`, `post`, `put` and `delete` take parameters, headers, and a form, text or multipart body
  ([Requests](../language/api.md#requests)).
- **Accepted statuses and retries.** `accept` lists the statuses that pass, optionally only when a query of the body
  returns a given value, and `retry while` retries while the source responds "not ready"
  ([What is accepted](specifications.md#accepted-statuses-and-retries)).
- **Feeds.** A `feed` fetches a source page by page, from a `start` value, paged by a number, a position, a cursor or
  a full next link ([Paging with a feed](specifications.md#paging-with-a-feed)).
- **The end of a feed.** A feed ends when `next` returns nothing, when a page has no entries, or when the `stop when`
  condition is true ([Stop conditions](specifications.md#stop-conditions)).
- **Items and keys.** `items` splits a response into entries, and `key` reads each entry's position, its identifier in
  the topic ([Items, keys and stored content](specifications.md#items-keys-and-stored-content)).
- **Stored documents.** `store` saves an entry or a whole response under the entry's position, so one position can
  contain several documents ([What a position stores](concepts.md#topic-position-and-the-content-stream)).
- **Calls and each.** `call` runs another function with values from the current document, and `each` runs steps for
  each element of it ([A request for each item](specifications.md#a-request-for-each-item)).
- **Large exports.** `json-items` and `xml-items` split a JSON array or an XML document of up to 8 GiB as it streams
  from a file ([The response body](../language/api.md#the-response-body)).
- **Queries.** `jq`, `xpath`, `regex` and `css` read values and lists, and chain with `|`, as in
  `css 'span.year' | regex '[0-9]{4}'` ([Queries](specifications.md#queries-in-jq-xpath-regex-and-css)).
- **Values.** A value is a string with `${name}`, a number, `true` or `false`, a query, a setting, a secret or a call,
  and nothing in it runs as code ([Values, settings and secrets](concepts.md#values-settings-and-secrets)).
- **Settings and secrets.** `setting 'name'` reads the server's configuration, and `secret 'name'` reads the secrets
  provider when a request needs it ([Settings and secrets](specifications.md#settings-and-secrets)).
- **Functions of a plug-in.** `${provider.function(...)}` calls a function supplied by a plug-in of the deployment
  ([Functions of a plug-in](specifications.md#functions-of-a-plug-in)).
- **Signers.** `signed by` signs each attempt of a request with a signer supplied by a plug-in
  ([Signers](../language/api.md#signers)).
- **Processors.** A `process` step runs a processor of the deployment on a response, and later steps see the names it
  yields ([Steps](../language/api.md#steps)).

## Before a run

dc validates a specification before it sends a request, and can test one page without a run.

- **Validation.** dc reports each error with its code, line and column, from `POST /specifications/validate` or from
  the image's check command ([Check a specification](specifications.md#check-a-specification)).
- **Dry run of one page.** A request, a feed or a crawl runs against a response you saved, and dc shows the requests,
  entries, positions and next page, without sending or storing anything
  ([Try one page with a dry run](specifications.md#try-one-page-with-a-dry-run)).
- **Probe of one function.** `POST /specifications/probe` sends the one request of a request function or of a feed's
  first page, or fetches one page of a crawl, as a task sends it: through its login, the host limiter and the address
  guard. It returns the response and stores nothing ([Fetch one response](rest-api.md#fetch-one-response)).
- **Drafts.** The draft command parses an OData `$metadata` or an OpenAPI 3.0 or 3.1 document and prints a validated
  specification, with a comment where a person must decide ([Drafting from an API document](drafts.md)).
- **The editor.** The VS Code extension highlights `.dc` files and `dc` code blocks in Markdown, including the keywords
  of plug-ins ([Editing in VS Code](specifications.md#editing-in-vs-code)).
- **The language for tools.** Each feature version has a JSON document, and `GET /language` lists a server's features
  ([The JSON documents](../language/README.md#the-json-documents)).

## The stream

A run writes what it collects to a topic, with guarantees that also hold when a run stops
([Topic, position and the content stream](concepts.md#topic-position-and-the-content-stream)).

- **Guarantees.** Each position is one message, written once and in the source's order, also after a resume, and a
  run writes nothing after a refused publish ([What the stream guarantees](concepts.md#what-the-stream-guarantees)).
- **Concurrent, in order.** The entries of a page run concurrently and a feed reads pages ahead, while one writer
  preserves the source's order ([Publishing order](../language/api.md#publishing-order)).
- **The manifest.** Each message has a manifest that records, for each document, its URL, status, headers with secret
  ones masked, type, size and SHA-256
  ([Topic, position and the content stream](concepts.md#topic-position-and-the-content-stream)).
- **Document kinds.** dc detects 16 kinds, such as JSON, HTML, PDF and XLSX, from the `Content-Type` or the first
  bytes, never from the URL ([The response body](../language/api.md#the-response-body)).
- **Raw content.** dc stores what a source returns, decoded from `gzip` or `deflate`, and converts nothing
  ([What dc is](concepts.md#what-dc-is)).
- **Content stores.** `rawdata` writes topics to memory, files, PostgreSQL, Google Cloud Storage or Amazon S3, or
  validates everything and drops it ([Content stores](concepts.md#content-stores-and-encryption)).
- **A topic as files.** The server can write each message of one topic as files, a folder for each position
  ([A topic as files](operations.md#a-topic-as-files)).

## Resume and later runs

A run that stops is resumed, and a later run reads what the source has gained
([Pages, page marks and resume](concepts.md#pages-page-marks-and-resume)).

- **Resume.** The next run of a stopped, failed or crashed run continues where it stopped, with no keyword in the
  specification ([How a run resumes](specifications.md#how-a-run-resumes)).
- **Several listings.** A specification with two feeds, or a list and then a feed, resumes each listing from its own
  records ([Resuming](../language/api.md#resuming)).
- **Only what is new.** A later run of a feed that ended requests its last page again and writes only the entries it
  did not write before ([Run it again](getting-started.md#run-it-again)).
- **Carried values.** `carry` saves a value from where a pass ends, such as a cursor or the time the pass started, and
  the next pass starts from it ([Carried values](specifications.md#carried-values-for-the-next-pass)).
- **Restarts.** `restart when status 410` restarts a feed or a journey when the source rejects an expired delta link or
  job ([Restarting a pass](specifications.md#restarting-a-pass)).
- **Recrawl.** The task setting `previous` names an earlier crawl, and dc writes an unchanged page as `unchanged`,
  without its document ([Recrawling](crawling.md#recrawling-storing-only-what-changed)).

## Crawls

A crawl reads a web site within the scope its specification declares ([Crawling a site](crawling.md)).

- **Scope.** `within` prefixes, with exceptions and other hosts, specify which URLs a crawl may fetch, on every
  redirect too ([The scope](crawling.md#the-scope)).
- **Robots rules.** A crawl obeys each origin's `robots.txt` and each page's `noindex`, `nofollow` and
  `X-Robots-Tag` ([robots.txt, noindex and nofollow](crawling.md#robotstxt-noindex-and-nofollow)).
- **The override.** `robots allow` lifts those rules only on the hosts the operator lists, for your own site
  ([The override](crawling.md#the-robotstxt-override-for-your-own-site)).
- **Sitemaps.** A crawl reads sitemaps, sitemap indexes, text lists and gzip files named by `robots.txt` or the
  specification, and never guesses one ([Sitemaps](crawling.md#sitemaps)).
- **Links and depth.** `follow links to depth n`, optionally only in a CSS region of the page, follows links and
  records the outcome of each ([Links and depth](crawling.md#links-and-depth)).
- **Kinds and a limit.** `keep` names the document kinds to store, and `pages at most` limits the crawl
  ([Stored kinds and the page limit](crawling.md#stored-kinds-and-the-page-limit)).
- **Script-rendered pages.** `fetch with browser` renders HTML pages in a headless browser, and applies dc's host
  limiter and address guard to each request of the page ([The browser](crawling.md#script-rendered-pages-the-browser)).
- **A site behind a login.** A crawl uses a login, or a journey in a browser beside it provides the login's session
  ([A site behind a login](crawling.md#a-site-behind-a-login)).
- **Deterministic order.** The stream's order depends only on the specification and the site, and a crawl commits in
  batches of 16, so a resume continues after the last commit
  ([Running, stopping and resuming](crawling.md#running-stopping-and-resuming)).

## Journeys

A journey runs steps in order, and each step builds on the result of the one before
([`journey 1`](../language/journey.md)).

- **By requests.** Requests run in order, each reading values for the next from its response, and `wait for` polls
  until a job is ready
  ([A journey by requests](journeys.md#a-journey-by-requests)).
- **A later run.** dc records each response of a journey by requests before it sends the next request, so a later run
  continues after the last step ([A later run](../language/journey.md#a-later-run)).
- **In a browser.** A journey opens pages in Chromium, types, clicks, selects and waits for a URL, a text or an
  element ([The steps in the browser](../language/journey.md#the-steps-in-the-browser)).
- **Typed secrets.** A journey types a secret only into a field of the top page, only on the origins the secret is
  bound to, and only for an encrypted topic ([Typed secrets](journeys.md#typed-secrets)).
- **The browser's network.** A journey's browser runs behind the operator's egress proxy, and dc opens only the
  origins the operator lists ([A journey's network](security.md#a-journeys-network)).

## Connectors

A connector is a plug-in that supports one product and adds keywords for it to the language
([What a connector is](connectors.md#what-a-connector-is)).

- **A walk.** The specification declares what to collect in the product's terms, and the connector determines each
  request ([A specification with a connector](connectors.md#a-specification-with-a-connector)).
- **Passes and checkpoints.** A walk commits its parts, writes checkpoints, resumes from the latest one, and a later
  pass writes what changed ([Passes, stops and later runs](connectors.md#passes-stops-and-later-runs)).
- **A login for each part.** A connector's keywords name its logins, and each request goes only to the origins of its
  own login ([The connector's logins](connectors.md#the-connectors-logins)).
- **The deployment's connectors.** The image ships one connector, `sharepoint 1`, with its own reference
  ([sharepoint 1](../extensions/sharepoint.md)).

## Logins

A login supplies the credentials a source requires, in every mode ([Logins](logins.md)).

- **By requests.** Requests the specification declares obtain a token, and the login's headers go to the source's
  origin and the origins it lists with `for` ([A login by requests](logins.md#a-login-by-requests)).
- **When a login runs.** A login runs before the first request that names it, again after a `401`, and before its
  token expires ([When a login runs](logins.md#when-a-login-runs)).
- **A login that uses another.** A login's requests may use another login, and dc refuses a cycle of logins
  ([A login that uses another](logins.md#a-login-that-uses-another)).
- **OAuth 2.0.** An `oauth` login discovers its issuer's metadata by RFC 8414 or OpenID discovery and obtains its
  token itself ([An oauth login](logins.md#an-oauth-login)).
- **Grants.** dc performs the client credentials, JWT bearer (RFC 7523) and refresh token grants, and the
  authorization code grant through a journey ([The grants](logins.md#the-grants)).
- **Client authentication.** The client authenticates with a private key, a certificate bundle, a client secret or
  mutual TLS ([Client authentication](logins.md#client-authentication)).
- **Rotated refresh tokens.** dc writes a rotated refresh token back to the secrets provider as soon as the issuer
  responds, and one task at a time uses it, across servers too
  ([The refresh token grant](logins.md#the-refresh-token-grant)).
- **Bound tokens.** `bind dpop` (RFC 9449) signs a proof for each request with a key held in memory for the run, and
  `bind tls` (RFC 8705) binds the token to the client certificate ([Bound tokens](logins.md#bound-tokens)).
- **FAPI 2.0.** `profile fapi 2` enforces the FAPI 2.0 Security Profile on a login, in the specification, at the start
  of the run and on every response of the issuer ([The FAPI 2.0 profile](logins.md#the-fapi-20-profile)).
- **Interactive login.** The authorization code grant with PAR and PKCE runs in a browser, and the code never leaves
  the browser ([Interactive login through a journey](logins.md#interactive-login-through-a-journey)).
- **A login from a journey.** `auth name from journey` takes the cookies of a journey's browser as a login's session
  for later requests or a crawl ([A login from a journey](logins.md#a-login-from-a-journey)).

## Limits per host

Every request is queued at its host's host limiter before it is sent ([Limits per host](limits.md)).

- **Every request.** The requests of every function, login, retry, redirect and fetcher pass the limiter, with no
  keyword in the specification ([Limits per host](limits.md)).
- **Adaptive concurrency.** The limiter raises the concurrency limit while a host responds normally and lowers it when
  it does not, and paces requests evenly ([Limits per host](limits.md)).
- **Caps.** `at most n at once` and `at most n per second` cap the source's host, and a `limits for` block caps
  another host ([Limits](../language/api.md#limits)).
- **Budgets and costs.** `budget 10000 per 24h` counts the units every task spends on a host, and `cost` charges a
  request, an item, a header's value or a path ([Limits](../language/api.md#limits)).
- **The source's remaining quota.** `left from header` and `renews from header` follow the remaining units the source
  reports ([Limits](../language/api.md#limits)).
- **Busy responses.** A `429`, a `503` or a status of `busy when` pauses the host for every task until its
  `Retry-After`, and without one the request waits for a randomized back-off ([Limits](../language/api.md#limits)).
- **A retry budget.** At most a tenth of a host's responses of the last 2 minutes, plus 3, may be retries
  ([Retries and blocks](../language/api.md#retries-and-blocks)).
- **Blocks.** A `blocked when` status, a block page, or the third `401` or `403` in a short time fails every request
  to the host until a cool-down of 15 minutes ends ([Retries and blocks](../language/api.md#retries-and-blocks)).
- **Shared by tasks.** A server's tasks share one limiter per host, so a pause or a block from one task applies to
  all of them ([Limits per host](limits.md)).
- **Persisted across restarts.** The limiter persists its learned state, and each block, in a host state store
  ([The host state store](limits.md#persisted-host-state)).
- **Several servers.** With the `postgres` store, servers share each host's permits and budget fairly by leases, and
  each falls back to 1 concurrent request while the store is unreachable
  ([Several instances](operations.md#several-instances-postgres)).
- **Inspect and clear.** `GET /limits` shows each host's limit, pauses, blocks and budgets, and `DELETE /limits/<host>`
  ends a block ([Limits per host](rest-api.md#limits-per-host)).

## Requests and responses

dc's own HTTP client sends every request that a fetcher plug-in does not send
([How a specification runs](../language/api.md#how-a-specification-runs)).

- **Redirects.** dc follows each redirect itself, one hop at a time and at most 10, each hop through its host's
  limiter and the address guard ([Redirects](../language/api.md#redirects)).
- **Headers dc adds.** Where the specification sets none, dc sends a `User-Agent` with the operator's contact, an
  `Accept` for the query language that reads the response, and `Accept-Language`
  ([The headers dc adds](../language/api.md#the-headers-dc-adds)).
- **Response size limits.** dc decodes a response as it arrives and limits it to 256 MiB, or 8 GiB for a streamed
  export. A larger one fails immediately ([The response body](../language/api.md#the-response-body)).
- **Client certificates.** dc offers a business certificate from a folder, a PKCS#12 archive or a secret store to
  servers that request one ([Client certificates](security.md#client-certificates)).
- **Host mapping.** `data.collector.http.host-mapping` sends an origin's requests to another base URL, such as a test
  double, without a change to the specification ([The HTTP client](configuration.md#the-http-client)).

## Security

dc controls where each credential may go and keeps secrets out of what it writes ([Security](security.md)).

- **The server's token.** Every endpoint requires a bearer token, and CORS and JMX are off by default
  ([The server's token](security.md#the-servers-token)).
- **Secret stores.** Secrets come from a local file, mounted files, Google Secret Manager or AWS Secrets Manager
  ([Secret stores](security.md#secret-stores)).
- **Guarded memory.** dc reads a secret into guarded native memory only when a request needs it, and closes it after
  use ([Secrets in guarded memory](security.md#secrets-in-guarded-memory)).
- **Credentials bound to origins.** The operator binds each secret to the origins and each client credential to the
  issuers it may go to, and dc refuses a run that uses an unbound one
  ([Credential scope](security.md#credential-scope)).
- **Redirects and credentials.** A redirect carries a credential only to an origin it is bound to, and dc shows a hop
  to another origin only by its origin ([Redirects and credentials](security.md#redirects-and-credentials)).
- **The address guard.** Against server-side request forgery, dc reaches no loopback, private, link-local or metadata
  address for a host the specification does not name, on every hop
  ([The address guard](security.md#the-address-guard)).
- **Masking.** Secrets, secret headers, settings and a login's values never reach a log, a manifest, health output
  or a dry run's response ([What never reaches a log](security.md#redaction-in-logs-and-responses)).
- **Encryption of topics.** The `rawdata` store encrypts content and manifests with keys from a secret store, and does
  not start when a key is missing ([Encryption of content](security.md#encryption-of-content)).
- **Hardened XML.** dc refuses an XML document with a `DOCTYPE`, so no entity is declared or read
  ([Input and result](../language/xpath.md#input-and-result)).

## Running the server

The server runs specifications as tasks over HTTP ([Running dc](operations.md)).

- **The image.** The server is one Java process in a container image, in a regular, a distroless and a debug variant
  ([The image](operations.md#the-image)).
- **A local stack.** `just up` starts dc from the repository, with setups for PostgreSQL, encryption, metrics, Google
  Cloud Storage, Amazon S3 and the Acme stand-in ([The stack](operations.md#the-stack)).
- **Tasks.** `PUT /tasks` runs a specification as a task, with an entry limit, read-ahead, debug output and parameter
  values as query parameters ([Start a task](rest-api.md#start-a-task)).
- **Stored specifications.** The server stores specifications as `<name>.dc` files in a directory you mount, and
  `If-Match` with the file's `ETag` prevents a lost update ([Stored specifications](rest-api.md#stored-specifications)).
- **One task per topic.** The server runs one task per topic at a time, and returns `409` for a second
  ([A task](concepts.md#a-task)).
- **Stop a task.** `DELETE /tasks/<id>` asks a task to stop, and the task finishes its writes and leaves a topic the
  next run resumes ([Stop a task](rest-api.md#stop-a-task)).
- **How a run ends.** A run ends completed, canceled or failed, and a failure reports its cause
  ([How a run ends](specifications.md#how-a-run-ends)).
- **Configuration.** Keys come from properties files, `DC_` environment variables and system properties, and
  `/health` shows them with their values masked ([Configuration](configuration.md)).
- **Health.** `/health` shows each task's state and history and the host limiter, and `/health/alive` and
  `/health/ready` respond to probes ([Health](operations.md#health)).
- **Metrics.** `/metrics` exposes Prometheus metrics of tasks, requests per origin, pages, entries, writes and the host
  limiter ([Metrics](operations.md#metrics)).
- **Logs.** The server logs to the console and a file, and the image includes a configuration that writes JSON lines
  ([Logs](operations.md#logs)).
- **Topic content.** `/topics` lists the topics, their messages and each message's contents, during and after a run.
  The content of an encrypted content store is returned only when the operator allows it
  ([Topics](rest-api.md#topics)).
- **The operator UI.** A browser UI builds a specification step by step against real responses, manages the stored
  specifications, browses topic content and monitors tasks and hosts, with an optional AI assistant
  ([The operator UI](ui.md)).
- **Integrity check and recovery.** dc finds positions stored more than once in a topic, and copies the topic of an
  `api`, `crawl` or `journey` specification to a new topic up to its first duplicate. A connector's topic may contain a
  position twice by design ([Integrity check and recovery](operations.md#integrity-check-and-recovery)).
- **Your own plug-ins.** The server loads each plug-in from its own folder, and starts with all of them or none
  ([Adding plug-ins](operations.md#adding-plug-ins)).
- **Commands without a server.** The image checks specification files and drafts from API documents with no server
  running ([Checking a specification file](operations.md#checking-a-specification-file)).

## Building on dc

Plug-ins extend dc, and a Java application can embed it ([The SDK](https://github.com/descoped/data-collector-project/blob/master/docs/developer/sdk.md)).

- **Ten kinds of plug-in.** Query languages, functions, signers, fetchers, connectors, processors, content stores,
  host state stores, engine observers and API document readers ([Plug-ins](concepts.md#plug-ins)).
- **Plug-ins in the image.** The image ships the query language `css`, the fetcher `browser`, the OData and OpenAPI
  readers, a connector, two content stores and the host state store `postgres`
  ([Adding plug-ins](operations.md#adding-plug-ins)).
- **Extension languages.** A plug-in adds its keywords to the language as a versioned feature, with its own reference
  ([Extension languages](../extensions/README.md)).
- **The SDK.** The plug-in API, the embedding API and the test kit are the parts of dc that others build on
  ([The SDK](https://github.com/descoped/data-collector-project/blob/master/docs/developer/sdk.md)).
- **Writing a plug-in.** A plug-in starts from the template and is verified by its kind's contract test, so every
  provider behaves the same ([Writing a plug-in](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md)).
- **Embedding.** A Java application parses, validates, dry-runs, runs and prints specifications, and can refuse origins
  of its choosing ([Embedding dc](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md)).
- **The test kit.** A test case runs a specification on dc's engine against sources simulated on loopback, and compares
  the stream with golden files ([The test kit](https://github.com/descoped/data-collector-project/blob/master/docs/developer/testkit.md)).
- **Collectors.** dc's real specifications for real sources, each with its tests and golden runs, show dc in use
  ([Collectors](https://github.com/descoped/data-collector-project/blob/master/collectors/README.md)).
