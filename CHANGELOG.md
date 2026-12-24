# Changelog

All notable changes to Data Collector are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [4.0.0] - Unreleased

Data Collector (dc) collects from APIs and web sites according to a specification, and publishes each entry, once and
in the source's order, as a message on a content stream. 4.0.0 is a rebuild of 2.x for that purpose:

- A specification is written in dc's own specification language and validated before it runs. It cannot execute
  arbitrary code.
- dc crawls web sites, logs in with standard OAuth 2.0 or in a real browser, and applies rate limiting per host
  automatically.
- The server requires authentication, and credentials go only to the origins that the specification and the operator
  allow.
- It runs on JDK 27 and is released as a server image.
- A fetcher, a query language, a signer or a content store can be added as a plug-in, without building dc.

A 2.x specification does not run on 4.0.0, and 4.0.0 does not read topics that 2.x wrote. Start with
[Getting started]; the [documentation] has the details of everything below.

### Added

**The specification language** ([language])

- A specification starts with its `uses` line, which declares every feature it uses and the feature's version:
  `uses api 1, jq 1`. The features are `api` (collecting from an API), `auth` (logins), `crawl`, `journey` (steps in a
  browser), the query languages `jq`, `xpath`, `regex` and `css`, and the features that plug-ins add. A feature or
  keyword that the line does not declare is refused.
- Each keyword records the minor version of its feature that introduced it (`since` in the feature's JSON document). A
  specification that declares an earlier minor version and uses a later keyword is refused at the keyword
  (`spec.later-word`), and a version of `api`, `crawl`, `journey` or `auth` that dc does not support is refused at the
  `uses` line before any other validation.
- A connector is a kind of feature whose keywords the parser reads from its grammar tables: its name is the keyword of
  a function, `name id { ... }`, and its other keywords are allowed only in its own blocks, where they may be keywords
  of other features. One grammar parses and prints every connector. A specification that does not declare a connector
  parses the same as if the connector were not installed.
- The plug-in API has the language part of a connector: `ConnectorProvider` (`io.descoped.dc.api.connector`), its
  keywords as data (`io.descoped.dc.api.grammar`) and the model's `Connector` (`io.descoped.dc.api.model.connector`),
  whose lines are a tree of values that a connector reads by the names of its slots. The reader and the printer parse
  and print a connector's function from its tables, each line and field with its location in the source text, and the
  printer reports what the tables cannot express (`print.not-in-grammar`).
- dc discovers connectors among the plug-ins (`ConnectorProvider`, a kind that the server loads from its plug-in
  folders), and `GET /language` lists each with its document. Validation of a specification refuses a value in a
  connector's block that reads a secret (`connector.secret`), or a setting or a call outside a slot that the connector
  marks as hidden (`connector.hidden-value`), reports the problems found by the connector's own validation at their
  lines, and refuses the problems of a broken provider (`connector.unknown-code`, `connector.unknown-line`, and
  `connector.check-failed` for a check that throws, shown only by the class of the failure). It checks every line of a
  model built in code against the connector's keywords (`connector.unknown-word`, `connector.unknown-slot`,
  `connector.no-block`), and the values of every line. A connector must be the only function of its specification,
  apart from its logins (`connector.not-alone`), and its specification must have a source (`connector.no-source`). A
  dry run refuses a connector. The test connector `catalog 1` is in data-collector-testutils.
- dc runs a connector. Its provider returns a `Walk` (`ConnectorProvider.walk`), which walks the source through a
  `WalkContext`: it fills the values of its block, sends `Ask`s and reads their `Answer`s, requests the slots of its
  entries in the stream (`StreamSlot`) and commits its state by part (`PartChanges`, `WalkState`), with concurrent work
  on dc's threads (`WalkTasks`). dc sends every request, with the block's login, the host's limits and budget, the
  address guard and the redirects, only to the source's origin or an origin that the login lists (`connector.origin`),
  and refuses a header from the walk that would carry a credential (`connector.header`). The values that a setting or a
  call of the block returned are masked wherever the walk puts them in a URL or a header, in the logs, the messages and
  the manifest, as for a request function. dc writes the stream and the walk's records in `<topic>-pages` (`pass`,
  `walk` at each commit, `checkpoint` and `end`): a stopped run resumes from the last commit, and a position is written
  once in a pass, in the first slot that the walk requests for it, also when the source returns it twice with a stop
  between or a part that the source restarted (`WalkContext.restarted`) lists it again, and a slot that repeats a
  position reports it (`StreamSlot.repeated()`), so the walk fetches nothing for it; the next pass starts from the state
  that the last one left. A walk that breaks a rule, or leaves a task group open, fails the run with its code
  (`connector.position`, `.batch`, `.part`, `.state`, `.open-slot`, `.open-group`, `.thread`), also when it catches the
  refusal and continues: every later call is refused. New keys:
  `data.collector.walk.checkpoint-records`, `data.collector.walk.checkpoint-bytes`, and a connector's own under
  `data.collector.connector.<name>.`. `catalog 1` walks a fictional catalog (`CatalogSource`), and 200 generated walks
  of it, each stopped, resumed and restarted at random, are checked against a reference.
- A connector may send requests with more than one login. In addition to its block's `auth` line, a keyword of the
  connector may name another login that the specification declares, for the purpose the keyword describes, in a slot of
  the kind `login` of `auth` (`SlotKind.LOGIN`, in the model a `Field.Login`, read with `Line.login`;
  `Connector.logins()` lists every login that the block names), such as the test connector's
  `pages with auth reader at "https://pages.test"`. A connector with such a slot builds on `auth`. The walk sends a
  request with that login by the name written in the specification (`Ask.withLogin`): dc sends it with that login's
  session, renews only that login on a `401`, and sends it only to an origin that the login lists with `for`, never to
  the source's, whose credential is the block's login, so no login's session goes to another login's origin
  (`connector.origin`). A request that names a login that the block does not name fails the run (`connector.login`), and
  validation refuses a slot that names a login that the specification does not declare (`connector.unknown-login`), a
  slot that names a login other than the block's own that lists no origin with `for` (`connector.login-origins`) and, in
  a model built in code, a login outside a slot of the kind `login` or such a slot without one
  (`connector.login-slot`). The test connectors accept a second login (`catalog 1`'s
  `pages with auth name at "origin"`, `probe 1`'s `also auth name`); `ConnectorContract` serves the logins that a
  specification declares (`logins()`) and verifies that no token is stored or logged, `ConnectorGrammarContract`
  verifies that a slot of the kind `login` names a login that the specification declares, and the test kit serves a
  second issuer on another host (`OAuthIssuer.tokenPrefix`, `.tokens()`, `.origin()`) and an origin under its own path
  (`SpecificationCase.scripted(origin, under)`).
- The connector `sharepoint 1` (`data-collector-connector-sharepoint`, a plug-in that the image ships) reads
  SharePoint Online through Microsoft Graph: every site that the app can read (`sites all`, `except personal`) or the
  sites that a specification lists, with their subsites; each site's document libraries (`drives`); and each file with
  its content (`files up to n MB`, or every file, a file larger than one message stored in parts), by each drive's delta
  link, so a later run writes only what changed. When Graph no longer accepts a delta link, dc requests the changes
  since a point in time, then lists the drive again (`sharepoint.resync`); a second resync of a drive in a run fails the
  run. If a file listed in one run is found changed by the next run while its parts are being written, the parts already
  written remain, fewer than its `content-parts` record declares. A listed site given at run time (`${...}`) that is not
  an https URL with a host fails the run as `sharepoint.not-a-site`. A download follows Graph's redirect, without the
  login, and its URL is stored only as its origin. The connector also reads each site's lists and their items by each
  list's delta link (`lists all|none|names`) and its pages with their canvas layout (`site-pages all|none`), each page,
  drive and list a separate part of the state so a site may have any number of them. With `versions all` it reads each
  file's versions and the bytes of each previous version, once, by the same rule as its content (above the maximum size
  a record, above one message in parts), with each version's pre-authenticated download URL left out of the stored list,
  and with `files none` only the list. What a specification no longer reads that Graph still returns gets a record
  `unread`, and only what Graph no longer returns (a site requested by its id) gets `gone`, decided once for a site and
  its drives and lists. A page that Graph lists and returns `404` for is requested again in the next pass.
  `specs/sharepoint.dc` is the example, with Graph's budgets and costs; `docs/sharepoint.md` of the module is its guide
  and reference. It is tested with generated walks of a simulated tenant, each pass checked against what the tenant says
  it must write and each stopped pass resumed to the same stream.
- `sharepoint 1` stores permissions, when the specification requests them: `permissions libraries` the permissions of
  each document library, `permissions files` also those of each folder and file in it, as Graph lists them
  (`GET /drives/{d}/items/{i}/permissions`), each at `{item position}/permissions`; a deleted item has `permissions-gone`
  there. The URL and `shareId` of a sharing link that needs no sign-in (scope not `organization`, `users` or
  `existingAccess`) are left out, and `@sharepoint.withheld` reports it; `links keep-urls` stores them. A drive's delta
  request asks for Graph's sharing changes (`Prefer: ... deltashowsharingchanges`); a later pass reads the permissions
  of the items that the delta returns, and of the whole drive after a folder's sharing changed (`sweep:` part). A
  specification without `permissions` requests none of this, and its stream is unchanged. `docs/sharepoint.md` describes
  the cost and the open questions.
- `sharepoint 1` stores the permissions of sites, lists and list items, when the specification requests them:
  `site-permissions sites`, `lists` or `items` with `with auth name`, the role assignments that SharePoint's own REST
  API returns (`/_api/web/roleassignments?$expand=Member,RoleDefinitionBindings`, with `HasUniqueRoleAssignments` to
  read only the objects that have their own), through the block's second login, whose token is for the tenant's
  SharePoint host and goes nowhere else. Microsoft states that app-only access to that API requires a certificate; the
  example's login has `client certificate`, and SharePoint refuses a token obtained with a client secret. Each document
  is at `{site|list|listitem position}/permissions:{hash}`, with a record `permissions-gone` where the object is deleted
  or inherits permissions again, and `permissions-skipped` for a personal site. No delta covers role assignments, so
  each pass requests them again and writes only what changed; the hashes are stored in parts of at most a thousand
  items, so a list of any size works across stops. A list that Graph lists and the SharePoint service reports as not
  found is gone in that pass, with a record for each of its items that had their own role assignments, also when the
  list is deleted during the scan. The share id in the name of the hidden group of a sharing link
  (`SharingLinks.{item}.{kind}.{share id}`) is left out unless the link needs a sign-in (the `Organization...` kinds) or
  the specification declares `links keep-urls`, and `@sharepoint.withheld` reports it. `specs/sharepoint.dc` has the
  REST host's budget, costs and login as a commented block to uncomment, because a login that a specification declares
  needs its credentials bound before a run whether a line uses it or not. A specification without the line requests none
  of this, and its stream is unchanged.
- A connector's walk downloads a document that is larger than one message of the content store can hold
  (`WalkContext.download`): dc writes the body to a temporary file, at most `data.collector.http.max-stream-bytes` as
  for the file of an item stream, and returns it in parts of at most `maxBodyBytes()` (`Download`), which the walk
  stores in separate slots.
- `ConnectorGrammarContract` (data-collector-testkit, `io.descoped.dc.testkit.connector`) verifies a connector's
  keywords: accepted alongside dc's, its document, specifications that use every keyword and print back unchanged, its
  codes (except those its walk returns, `walkCodes()`), conflicts refused, secrets and settings handled only by dc, no
  value in a message or a log, a minor version that only adds, and no change to other specifications.
  `ConnectorContract` verifies its run: each position once across a run stopped anywhere and the following run, a run
  stopped on request, the same stream with one permit and with four, a later pass that writes what changed, and no
  setting's value in a position, the page topic or a log; its hooks `answerHeaders(request)` and `origins()` provide a
  source that redirects to another origin. `SpecificationCheck.language(connectors)` returns the language with more
  connectors in addition to the installed ones, so their keywords are validated before they are installed.
- A `source` declares the base URL, headers, client certificate and limits. `get`, `post`, `put` and `delete` functions
  send a request; a `feed` pages through a source with `start`, `next` and `stop when`; `items`, `each`, `call`,
  `store` and `process` process the response. A function sees only its own parameters, the specification's, and what
  its own steps provide.
- A value is a string with `${name}` or `${provider.function(...)}`, a whole number, `true`, `false`, `setting 'name'`
  (the configuration key `data.collector.settings.name`, and no other key) or `secret 'name'`. Values keep their types.
- A `parameter` has a default, and a task can override it: `PUT /tasks?event=fastsatt`. The topic can use it, so one
  specification collects to a separate topic for each value.
- CSS selectors for HTML, in addition to jq, XPath and regular expressions. A query's text is never a template: jq and
  XPath receive the run's values through bindings, `with { name }`.
- A TextMate grammar of the language, `docs/language/dc.tmLanguage.json`, generated from the feature tables, so editors
  and the documentation site highlight a specification (a Markdown code block names it `dc` or `dcl`).
- A VS Code extension, `editors/vscode`, highlights `.dc` files and Markdown code blocks named `dc` or `dcl` with that
  grammar and the grammars of the plug-ins that dc ships. CI builds it on every run as the artifact
  `dc-language-0.0.0.vsix`, to install manually, and `just vscode-install` builds and installs it from a checkout
  (`just vscode-uninstall` removes it); it is not published until 4.0.0 is released.

**Trying a specification before it runs**

- `POST /specifications/validate` validates a specification and returns each error, its code, line and column.
  `PUT /tasks` returns `400` and the errors for a specification with such an error, including a read of a name that is
  never set.
- `POST /specifications/dry-run` tries one page against a saved response and shows what a run would send and store.
  Nothing is sent and nothing stored.
- The image validates specification files without a server ([check]):
  `docker run --rm --volume "$PWD/spec.dc:/spec.dc:ro" --entrypoint java <image> @/opt/dc/check.args /spec.dc`.

**An API for an operator's screen** ([REST API])

- `POST /specifications/format` returns a specification in the formatter's layout, or the errors that prevent it.
- `POST /specifications/outline` returns what a specification declares, also while it is still being written: its id,
  topic, features, parameters with their defaults, and functions with their parameters, paging value and line. The
  operator UI reads a specification only through it.
- `POST /specifications/probe?function=<id>` sends the single request of a request function or of a feed's first page,
  or fetches one page of a crawl (its start, or the argument `url`) after its `robots.txt`, and returns the source's
  response: the request as sent, the status, the headers and at most 1 MiB of the body. The request is sent as a task
  sends it (the bound secrets and credentials, the function's login, the host limiter, the address guard, redirects),
  once, with no step run and nothing stored, and ends after 60 seconds. Together with a dry run, which tries the steps
  on a saved response, it lets you write a specification one step at a time. A journey, a connector and a function whose
  login gets its session from a journey are refused. A server whose content store encrypts returns `403` unless
  `data.collector.content.browse.encrypted` is `true`. An application that embeds dc calls `Worker.WorkerBuilder.probe`,
  and a test with the test kit calls `SpecificationCase.probe`.
- `GET /specifications/draft` lists the API document readers, and `POST` lists a document's resources or drafts a
  specification from it, as the image's `draft` command does.
- `PUT /tasks` returns the path of the started task in `Location` (`/tasks/{task-id}`).
- Stored specifications: `GET /specifications`, and `GET`, `PUT` (with `If-Match` or `If-None-Match`) and
  `DELETE /specifications/{name}`, files in the folder `data.collector.specifications.directory` (`/var/lib/dc/specifications` in the image).
- Topic content: `GET /topics`, `GET /topics/{topic}/messages` and
  `GET /topics/{topic}/messages/{id}/content/{key}`, read with a dedicated content store, which does not disturb a
  running task. The content of an encrypted store is returned only with `data.collector.content.browse.encrypted=true`.
- The plug-in API's `ContentStore` reads a part of a topic after a message (`read(topic, after, limit, each)`) and
  reports whether it encrypts (`encrypted()`), both verified by `ContentStoreContract`.

**Drafting from an API document** ([drafts])

- The image drafts a specification from an API's own document, for a person to review, with
  `java @/opt/dc/draft.args <document> --resource <path>` (`just draft`): without `--resource` it lists the
  document's resources. The draft is a dc specification, with a comment wherever the document does not specify what a
  collection needs (the order, the version of an entry, what to select, the page size, the limits, a login that the
  draft cannot express) and a warning with a `draft.*` code for each; it is validated as `PUT /tasks` validates a
  specification, and the exit status is that of the validation. Nothing that the document names is fetched.
- The OData reader `odata` (`data-collector-apidoc-odata`, a plug-in that the image ships) reads OData CSDL XML 4.0 and
  4.01 (`$metadata`): entity sets, singletons and their navigation, keys, the next link, change tracking by a delta
  link (an annotation, or a bound function `delta`), with `restart when status 410` for a delta link that the service no
  longer accepts, a version from `Core.OptimisticConcurrency` or an `eTag`, and the logins of the Authorization
  vocabulary. No DOCTYPE or external entity is read.
- The OpenAPI reader `openapi` (`data-collector-apidoc-openapi`, a plug-in that the image ships, with Jackson's YAML
  module and SnakeYAML) reads OpenAPI 3.0 and 3.1, JSON or YAML: the paths whose `get` returns a list, paginated by a
  next link, a cursor sent back as a parameter, an offset and a limit, or a page and a size, as `x-ms-pageable` or
  `x-speakeasy-pagination` declares or as the names suggest (each comment states which); a key and a version chosen by
  their names; the logins of the `securitySchemes` that an operation requires (`oauth2` client credentials,
  `openIdConnect`, a key in a header, `http` bearer and basic, `mutualTLS`); and the first server with its variables.
  What OpenAPI cannot express (the order, which items a listing returns, deletions, limits, which grant a machine client
  may use) is a comment. The reader follows a `$ref` within the document only and refuses a reference to another
  document (`openapi.remote-reference`), and refuses a YAML anchor or alias, a duplicate key, more than 64 levels,
  references that make it visit more schemas than ten times the number of values in the document
  (`openapi.too-complex`) and Swagger 2.0, each with an `openapi.*` code; YAML in flow style, which begins with `{`, is
  read as YAML. A `Link` header is not read, which a comment states.
- In a draft, a cursor's next link reads the path's parameters as bindings (`with { name }`), so the draft passes
  validation, and a feed's comment states that a later run requests its last page again and writes the new entries.
- A reader of another format is a plug-in of a new kind, `io.descoped.dc.api.draft.ApiDocumentReader`, with its
  contract `ApiDocumentReaderContract` and `Drafts` in the test kit ([writing a plug-in]).
- `SpecificationPrinter.print(model, language, notes)` prints comments at the locations that `PrintNotes` names, and the
  specification still parses back to the same model.

**Running**

- A task has settings: `limit` (end early), `read-ahead` (how far a feed reads ahead), `debug` (log each response) and
  `previous` (the crawl to compare with).
- dc handles resumption: a specification declares nothing about it. Every `items` step that a run reaches is a listing,
  keyed by its call path, which keeps records in `<topic>-pages`, layout 1: a `pass` before its first entry, a `page`
  for each complete page of a feed (the page position beside a page mark with the feed, a hash of its parameters, the
  page and the next) and an `end` after its last entry; the state stores a hash of each position of a feed's page and of
  a list. A record's position numbers it and identifies its kind and key; its mark contains the state of every key, so a
  run reads only the last record. Each listing resumes from its own records, so a later run writes no position twice,
  whatever the structure of the specification: a list or a feed that ended writes only the source's new entries,
  wherever the source puts them (for a page or list of more than 10,000 entries: only the entries after its last entry),
  the listing that the run stopped in resumes, and a pass with new values (a job created again) replaces the unfinished
  one and skips what it wrote. An entry that a run skips because it is already written makes no request (its detail, its
  download), unless its steps reach a feed, which runs so that its records stay current. The paging values are in the
  page mark, not in the position, so a continuation token may be of any length and an encrypting content store encrypts
  it. A page topic of another layout, or a topic with messages and no record, fails the run before anything is sent
  ([concepts]).
- A feed carries a value from one pass to the next: `carry name = query`, read on the page where the pass ends and
  stored in its `end` record, starts the next pass at a carried paging value (a delta link), or with the carried value
  in place of a parameter of the specification; a value that the task sets for the parameter takes precedence in that
  run ([carry]). A pass that ends at a page without items stores that page in its `end` record.
  `collectors/graph/specs/drive-delta-spec.dc` shows a delta. `carry name = started minus 10m as "pattern" in "zone"`
  carries the pass's start time, minus an overlap, as fixed-width text; the next pass skips what the previous pass
  listed in the overlap. `data-collector-core/src/test/specs/changed-records-spec.dc` shows a time window.
  `restart when status 410` restarts a feed when the source refuses the request for a pass that starts from what an
  earlier pass left (an expired delta link): a new pass, marked `restart` in the page topic, replaces the refused one; a
  second refusal in a run fails the run.
- A crawl may be combined with a browser journey that logs in for it (`auth site from signin`, `auth site` in the
  crawl): the journey, the start function, writes nothing, and the crawl reads the site with its session ([crawl]). Each
  run, including a resumed run, runs the journey again. A crawl's fingerprint includes the name of its login.
- `WorkerBuilder.clock(Clock)` sets the clock that a run reads: the start time of a feed's pass, which
  `carry ... = started` carries, and the time from which a crawl's `revisit after` counts ([embedding]).
- A host limiter, shared by the server's tasks, sets the concurrency and the request rate for each host, waits when the
  host reports that it is busy, and stops when the host blocks dc. A specification declares what a source allows in
  `limits` blocks ([limits]). `GET /limits` shows each host, and `DELETE /limits/<host>` clears a block.
- A host's quota in a `limits` block: `budget 5000 per 1h` (rolling, or `fixed` from midnight UTC), the cost of a
  request (`cost 1 plus 1 per item jq '.results[]'`, `cost 0 or header "X-Cost" for post "/graphql"`), and the
  remaining quota and renewal time that the source reports (`left from header`, `renews from header`, structured headers
  too). dc spends the units evenly, waits for them within `data.collector.limits.budget-wait`, and otherwise ends the
  run's work on the host ([limits]). A long `Retry-After` holds the budget (at most its longest window, and a day), and
  `DELETE /limits/<host>` ends a hold as it ends a block. What was spent persists across a restart; `GET /limits` and
  the dry run show the budgets and a request's cost, and the metrics `dc_host_budget_*` and `dc_host_units_spent_total`
  count them.
- A client outside dc can share the host limiter with the tasks: `POST /admissions` waits for a permit before the client
  sends a request of its own, `POST /admissions/<id>/answer` reports the response's status, rate limit headers and cost,
  and `DELETE /admissions/<id>` releases an unused permit. The operator declares the hosts with
  `data.collector.limits.admission.<name>.origin` and `.limits`, the lines of a `limits` block, which are validated when
  the server starts ([limits], [REST API]).
- The host limiter's adapted limits, and a block, persist across a restart. Several dc instances can share a host's
  budget through PostgreSQL, with the plug-in `data-collector-limits-postgres`, which the image ships ([instances]).
- dc instances that share a host state store also share the units of a host's budgets, with one count per host
  regardless of their egress addresses: each instance spends from an allotment that is renewed with its lease, the
  allotments and the spent units never exceed the budget, the allotment of a crashed instance counts as spent, an
  instance that cannot reach the store spends only what is left of its allotment, and the remaining quota that the
  source reports counts each unit once ([instances]). A host state store never drops a host whose budget instances
  currently share in order to stay within `data.collector.limits.hosts-kept`.
- `GET /limits` and `GET /limits/<host>` show how a host's budgets are shared when the host state store is shared:
  whether it is shared, this instance's egress, and for each budget this instance's allotment (granted, spent, left,
  when it was renewed and when it expires) and what the store has for it (the count, the units of expired leases, and
  the allotments that the other instances hold), which explains why an instance waits for units ([REST API],
  [instances]). The store is read once for each host, without changing anything, and a store that cannot be read is
  reported as unread. For host state store providers, `HostStateStore.read(key)` reads what a store has under a key
  without changing it; every store implements it, and `HostStateStoreContract` verifies it for each.

**Crawling** ([crawl], [crawl guide])

- A `crawl` starts at a URL, reads the sitemaps that the site names, follows links to a depth, stays within the prefixes
  that it declares, and stores the document kinds that it keeps, each URL once, in an order that does not depend on
  timing. It resumes after a stop.
- It obeys `robots.txt`, `noindex` and `nofollow`. `robots allow` overrides them only on hosts that the operator lists
  (`data.collector.crawl.robots-override-hosts`). A run fails when a `robots.txt` cannot be read, or specifies a
  `crawl-delay` of more than 30 seconds (`data.collector.crawl.max-crawl-delay`).
- A recrawl (`previous=<topic>`) stores only what changed since an earlier crawl; `revisit after n days` also skips the
  request for entries whose sitemap date is unchanged.
- A host without `limits` gets a concurrency of at most 2 requests, half a second apart. A crawl has at most 10,000
  entries unless the operator allows more.
- The fetcher `browser` renders HTML pages in Lightpanda, a headless browser that runs in separate containers
  (`fetch with browser(...)`).
- The requests that a rendered page makes itself (for its scripts, styles, images and data) wait for their host's
  limiter, as dc's own requests do: the request spacing, the budgets, a pause and a block apply to them, and their
  responses are counted. A request to the page's own host runs under the page's permit at that host, so
  `at most 1 at once` still renders a page; it is not counted against `at most n at once`, and its duration is not
  counted as the host's latency (a script responds faster than a page renders). A request that the limiter refuses is
  failed in the browser, and the page renders without it. A plug-in's fetcher requests this through
  `FetcherContext.admit`.

**Logins** ([auth])

- A login by requests: the specification declares the requests that obtain a token, and the headers that the token
  provides. Cookies from those requests are kept for the login.
- An `oauth` login, with the issuer's metadata read from the issuer. Grants: client credentials, JWT bearer (as
  Maskinporten uses), refresh token and authorization code (with PAR and PKCE). The client authenticates with a
  certificate bundle, a private key, a client secret or mutual TLS. Tokens can be bound with DPoP or to the client
  certificate, and `profile fapi 2` requires the login to comply with FAPI 2.0.
- A JWT signed with a certificate's key identifies the certificate by its SHA-256 thumbprint (`x5t#S256`) alongside
  `x5c`, and a client assertion is sent with the `client_id` alongside it. `audience token endpoint` makes the token
  endpoint the audience of the client assertion and of a JWT bearer grant, for an issuer that accepts only that
  audience, such as Microsoft Entra ID with a certificate; without it, the audience is the issuer. The test harness has
  an issuer that behaves as Entra's does.
- dc renews a login before it expires and after a `401`. An interactive login is never run again without the person. A
  rotated refresh token is written back to the secrets provider, which therefore must be writable by dc, and only one
  task at a time uses the token.

**Journeys by requests** ([journey])

- A journey may run as requests instead of in a browser:
  `journey extract { post "/jobs" { next jobId = jq '.id' } get "/jobs/${jobId}" { wait for jq '.status' = jq '"done"' every 5s up to 30m } call batches(jobId = jobId) }`.
  Its requests are sent in order, each as a request of `api` is (limits, address guard, redirects, credentials, the
  maximum body size), with the lines of a login's request and `auth`. Each `next` reads a journey value from the
  response, which the later requests and the journey's steps can use. A `wait for` sends the request again at an
  interval until the response matches, and fails the run with `journey.timeout` when its bound passes; only a `get` can
  wait (`journey.wait-method`), and the interval between two attempts is no longer than the bound
  (`journey.wait-every`). The steps after the requests run on the last response. A journey that mixes requests with a
  browser is refused (`model.journey-mixed`), and a `next` that reads a secret, a setting or a call through a parameter
  is `journey.secret`. A dry run refuses a journey by requests.
- A journey by requests records its progress in the page topic (`journey` records, layout 1): a record after each
  request's response, the hand-over with the last response beside it, and `ended` once every listing of its steps has
  ended. A later run with the same values resumes after the last completed request, or, after the hand-over, sends no
  request and runs the steps on the stored response, so a job is created only once. `restart when status n` in the
  journey restarts it once when the source refuses the first request that a resumed run sends, or, after the hand-over,
  the first request of its steps, such as for an expired job. The stored response is its body and its manifest: its URLs
  as the stream stores them (masked, a redirect to another origin only by its origin), status, type, duration and
  validators, no request header and no other response header; a `store` of it writes the same manifest that an
  uninterrupted run writes.
- `data-collector-core/src/test/specs/extract-job-spec.dc` creates its extract job in a journey by requests
  (`next jobId`) and hands the id over to its feed, so a run that stopped after the job was created resumes without
  creating it again; its golden runs verify the journey's records, and that a resumed run sends exactly one create
  request.

**Logins that need a browser** ([journey])

- A `journey` opens a dedicated Chromium behind the operator's egress proxy, goes to pages, types secrets, clicks and
  waits (for the person who approves, if there is one), and then collects from the page, or provides a login with its
  session or its authorization code. dc never automates an approval such as BankID or a one-time code.

**Plug-ins, library use and tests** ([SDK])

- The test kit's `FeatureDocuments.assertWritten` enforces the structure of a plug-in's reference in the plug-in's own
  build: it opens with `## An example`, a specification in a `dc` block, and then `## Grammar`, and the grammar of a
  query language, a fetcher or a connector writes each keyword of its tables, as their column Written does, and no other
  (`FeatureDocuments.assertPage`, which core's `LanguageDocumentsTest` runs on dc's own references).
- Each folder under `data.collector.plugins.directory` (`/opt/dc/plugins` in the image) is a plug-in: query languages,
  fetchers, functions, request signers (`signed by`), processors, content stores, host state stores and engine
  observers. `GET /language` lists a server's features, with a JSON description of each for tools.
- A Java application can run dc without the server: `SpecificationReader`, `SpecificationCheck`, `Worker` and
  `DryRun`, with an optional check that refuses destinations that the application chooses. It parses a specification in
  dc's language, `SpecificationCheck.language()`, as the server does; the parser, the formatter, the reader and the
  printer take the language as an argument, and without one they use the built-in features.
- A content store returns a topic's last message (`last`) and the messages between two message ids (`read`), each
  decrypted, as soon as the publish returns. A read of a topic without a message fails at once. `addPaginationDocument`
  takes a record that dc writes under its own key, a page beside it under another, or both in one message ([content
  stores]).
- A plug-in parses a duration in its own configuration as dc parses its own, with `ConfigurationDuration` of the
  plug-in API's `io.descoped.dc.api.configuration`: one ISO-8601 value, with a failure that names the key and never the
  value. The host state store `postgres` reads `timeout` and `lease` with it.
- A test kit (`data-collector-testkit`) runs a specification against a scripted source on the test case's own host
  (`SpecificationCase.open()`), or a simulator that the test writes on the kit's `SimulatedSource` and `SourceHost`,
  and there is a contract test for each kind of plug-in, in the kit (`io.descoped.dc.testkit.contract`, and for a
  connector `io.descoped.dc.testkit.connector`, each package in one artifact). The part of the kit that runs no
  specification, `data-collector-testkit-base`, does not depend on the engine: the simulated sources, the contracts, the
  documents of a plug-in's feature (`FeatureDocuments`), golden files and the golden file of a stream, a content store
  that refuses a publish, the captured log (SLF4J and Log4j 2, java.util.logging and `System.Logger`) and the heap
  canary. A plug-in's tests use only the plug-in API, the kit and their own code. The kit's signatures name no core
  type: a test case provides what a caller does with a worker through `parameter`, `header`, `topic`, `limit`,
  `readAhead`, `previous` and `processor`, `build` returns a `BuiltWorker` (its id and topic), `dryRun` a `TriedPage`,
  and an `Ending` its `RunStatus`; its module requires core without `transitive`. No class of the kit's jars exposes a
  core type, whatever its visibility, so a test on the class path cannot reach a worker by reflection either: what dc's
  own tests access of a case's worker is not in the jars. The kit's modules are not open: only the contract packages
  are, for JUnit. The kit's sources are served by the kit's own HTTP/1.1 server on loopback, so no library's HTTP server
  is on a plug-in's test path. A scripted response can have a header twice (`header`), be no response
  (`Answer.noAnswer()`), arrive slowly in chunks (`chunked`) or be cut short in its body (`cutShortAfter`), and a
  `SourceExchange` streams a body (`stream`) or aborts the connection (`abort`). SharePoint's tests use only the kit,
  against its own simulated tenant and Entra ID login, and its guide and reference are in its module
  (`docs/sharepoint.md`).
- The test kit is two named modules, `io.descoped.dc.testkit` and `io.descoped.dc.testkit.base`, and a plug-in's
  tests are a separate module on the module path that requires it: they access the plug-in through its `provides`
  (`PluginCheck.provider`), and a class of dc's engine does not compile in them. The template, `css` and
  `sharepoint` test this way; `rawdata`, `browser` and `postgres` test package-private code and stay patched into their
  module, which Surefire lets access the kit, and lets the kit access the API's loader, without their own flags. The
  Surefire `argLine` of a plug-in's tests is `--enable-preview --enable-native-access=io.descoped.safe` ([test kit]).
- `PluginCheck.assertLoads(module)` (the test kit) loads a plug-in under test as the server loads it from its folder,
  with the server's own loader (`PluginLoader`, which moved from the server to the API's internal package), and fails
  where the server would refuse it: a module that requires a dc module other than the API, provides nothing, uses a name
  that another provider has or a feature name that every server already has, a processor that dc cannot instantiate, or
  a JDK module that the image's runtime does not guarantee to plug-ins (`PluginLoader.JDK_MODULES`, the single list,
  which a test checks the image's `jlink` against). Every plug-in of this repository and the template call it.
- `PluginBoundary.assertHeld(module)` (the test kit) verifies, in a plug-in's own build, that the plug-in depends only
  on the plug-in API of dc, and its tests only on that and the kit: its classes and resources and those of its tests
  (the names in a class file, a string with dots, a `META-INF/services` file), the dependency tree that the build
  resolved and the effective POM (a build plugin's dependencies, Surefire's `additionalClasspath*`, every profile, and
  an `argLine` or a compiler argument that changes, gives access to or puts on a path a dc module other than the
  plug-in's own, Surefire's `JDK_JAVA_OPTIONS` and `JAVA_TOOL_OPTIONS` too), which the POM writes before the tests run;
  the API and the kit by the packages that their descriptors export, and the libraries that the tests run with by the
  same rule. A module without main code, whose module is its tests' module (a test-only module, as a collector's can
  be), is checked on its tests' classes. Every plug-in and the template call it; `SdkBoundaryTest` fails a plug-in that
  does not, or whose tests have not been rebuilt since a source changed.
- What a plug-in's tests need for a login or a signer is in the test kit: `OAuthIssuer`, an OAuth 2.0 issuer that
  responds as a scripted source (its metadata, the client credentials grant by client secret or `private_key_jwt`),
  which SharePoint's simulated Entra ID builds on; `TestKey`, a key generated for the test whose PEM a test case
  supplies as a secret; and `SpecificationCase.secrets` accepts a multi-line value, such as a PEM key, through the
  provider `mounted`. A processor has a contract, `ProcessorContract`.
- `TestKitApiTest` and `TestKitBaseApiTest` restrict every class of the kit's exported packages, with its supertypes,
  fields and nested types, to the types of the JDK, the plug-in API, core's embedding API, JUnit and the kit.
  `CapturedLog` contains a Log4j appender instead of extending one, so no logging library's type is in the kit's API.
- The plug-ins of this repository are under `plugins/`, each in a folder named after its kind and name:
  `plugins/content-store-rawdata`, `query-css`, `limits-postgres`, `fetcher-browser`,
  `connector-sharepoint`, `apidoc-odata` and `apidoc-openapi`. Their module names, artifact ids
  (`data-collector-<kind>-<name>`) and packages are unchanged; a build of one selects its folder, as in
  `./mvnw package -pl plugins/limits-postgres -am`.
- A plug-in template, `examples/plugin-template`: the query language `lines`, written as someone outside this
  repository writes a plug-in, on only the published plug-in API, test kit and BOM, with its contract, its documents
  and a run of a specification that uses it. CI builds it after the reactor, from a separate local repository that has
  the branch's artifacts, with no SNAPSHOT updates; [writing a plug-in] starts from it.
- A plug-in feature's documents are generated from its own tables, as dc's are: `ProvidedFeatures`
  (data-collector-dsl-model) creates a provider's feature, `FeatureTables.fill` and `skeleton` write the tables of its
  Markdown document, and `TextMateGrammar.injection` its own TextMate grammar, `<name>.tmLanguage.json`, which an editor
  or Shiki adds alongside `dc.tmLanguage.json`. A plug-in keeps these documents in its module's `docs`, and the test
  kit's `FeatureDocuments` checks them against its tables, writes every missing one in one run, and refuses a feature
  named like one that every server has (`jq`, `xpath`, `regex`, `css`, `browser`, `dcFeatures()`): the references of
  `css 1`, `browser 1` and `sharepoint 1` are now there (a connector's through
  `ConnectorGrammarContract.documents()`), and `docs/language` and `dc.tmLanguage.json` contain only dc's own features.
  A fetcher's reference has a table of its options.
- The documentation site has a section Extension languages, beside The specification language: what an extension
  language is (`docs/extensions/README.md`), and the reference of each plug-in in `plugins/`, which the site shows
  from the plug-in's module at `/docs/extensions/<feature>/`, so a new plug-in's reference appears there with no change
  to dc's documents. A plug-in's reference starts with front matter (`title`, `description`): `FeatureTables.skeleton`
  writes it, and `FeatureDocuments` fails a reference without it.
- The documentation site has search (Pagefind: the built site's index, loaded when the search opens, with Cmd-K or
  `/`, and a filter by group), a section Collectors (each collector's README, and the deprecated ones in a separate
  group, kept for reference because their sources respond only to organisations that have been granted access), and a
  sidebar of flat lists, one for each group, in reading order.
- Every `dc` code block of the documentation is checked by a test (`DocsExamplesTest`): a complete specification
  parses, passes validation and is in the formatter's layout, a fragment parses at the location where its first keyword
  is allowed, and an example of an error produces exactly the codes that its marker names.
- The repository is laid out so that each unit can be read in one folder, and what units share is only in the test kit
  and `simulators/`. `examples/` contains how to run and extend dc (the compose setups, the plug-in template and the
  embedding example); `examples/specs` is removed.
- A test kit case serves simulated sources for the origins that each source declares (`SpecificationCase.serve`, with
  `SimulatedSource.origins()`), each on the case's own host, which tells a source the origin that a request was sent to
  (`SourceExchange.origin()`), one instance for each test: an `OAuthIssuer`, the recorded responses of a real source
  (`RecordedSource`, a folder with a `recording.json`), a web site for a crawl (`SimulatedSite`), or a simulator of a
  product; an origin is served or mapped (`map`, `scripted`), never both. The kit's base also has a host with a limited
  capacity (`Capacity`) and the helpers for a simulator's documents (`Documents`), and `TestKey` creates certificates
  (`certified`, `issue`) and writes a key's certificate bundle (`bundle`). A case gives its workers a folder of
  certificate bundles (`certificates`), a clock (`clock`) and configuration keys in bulk (`configure(map)`), and
  removes its entry limit for the runs built after the call (`noLimit()`); a tried page returns the page mark of the
  page it would store (`TriedPage.keptPage()`). `SpecificationTexts` verifies that the specifications of a module meet
  the same requirements as dc's own: in the formatter's layout, printed back to the same model, and passing dc's
  validation.
- The kit's `OAuthIssuer` is the only OAuth issuer of every test, including dc's own: one instance for each test, served
  by the case. In addition to the client credentials grant it has, each enabled by the test, the JWT bearer grant,
  refresh tokens (rotated, a token family revoked when a used token is presented again, also when two refreshes with one
  token arrive concurrently), the authorization code grant with pushed requests, PKCE and an ID token, DPoP with the
  issuer's nonce, `tls_client_auth` and certificate-bound tokens on a dedicated TLS endpoint (the kit's loopback server
  speaks HTTPS with a client certificate), its keys at its `jwks_uri`, an issuer with a path, the audience, `typ`,
  `x5t#S256`, `client_id` and the algorithms it accepts. A client secret is sent by HTTP Basic, in the form only when
  the issuer declares it (`secretInForm`); `audience(Audience)` replaces `tokenEndpointAudience()`; `refusals()` returns
  the descriptions of the refusals. A scripted source no longer dispatches an issuer's requests (`serves`, `answer`,
  `headers`): a case serves the issuer for its own origin.
- The simulators of closed sources that the tests of more than one module need are separate modules under
  `simulators/`, built only on the test kit's base, served by a case for their origins, and not published:
  `MaskinportenIssuer` (`data-collector-simulator-maskinporten`), `EntraIssuer` (`-entra`, as strict as Microsoft
  documents it), `HelseIdIssuer` (`-helseid`) and `GraphTenant` (`-graph`, moved out of the SharePoint connector's
  tests, which no longer build a jar of their simulator). Core's tests create their certificates with `TestKey`.
  `data-collector-simulators` is removed.
- `PluginBoundary` identifies dc's artifacts by their group, in a Maven repository and in dc's reactor (the group of the
  POM beside what a module built, or its parent's), not by the name of a module's folder. A plug-in's tests may use
  dc's simulators (`io.descoped.dc.simulator.*`, `data-collector-simulator-*`), and a collector's tests, of the group
  `io.descoped.dc.collectors`, dc's plug-ins too; no build depends on the jar of a module's tests. `SdkBoundaryTest`
  reads `simulators/` and `collectors/`: a simulator requires only the kit's base and the API of dc, and every
  collector is a named module that calls `PluginBoundary`.
- The examples that show what dc can do against fictional sources (`changed-records`, `extract-job`, `html-list`,
  `site-crawl`) are in `data-collector-core/src/test/specs`, which core's golden runs run and the language's tests
  read. `page-test.dc`, the specification that the server's tests run against the test server, is in the server's test
  resources: the server's jar no longer contains it, and its module opens no resource package.
- Each collector ([collectors]) is a test-only module on the test kit (`collectors/<name>`, artifact
  `data-collector-collectors-<name>`, its tests the named module `io.descoped.dc.collectors.<name>.tests`), read in its
  one folder: its README, its `specs/`, its tests by feature, its recordings or its simulator (package `simulator`), its
  golden runs and its live tests. The collectors' POM sets only their group and that none is published.
  Two are new: Brønnøysundregistrene's Enhetsregisteret (`collectors/brreg`: its three specifications, their golden runs
  against responses recorded from the register, the dry runs of a page, the pinned results of the updates feed's
  queries, the live tests and the host limiter's soak run) and Microsoft Graph (`collectors/graph`: the delta of a
  drive, its golden runs, and the draft of the same from Graph's metadata with the OData reader `odata`). MOVEit,
  Confluence Cloud, and FREG, Sirius, Toll TVINN and Altinn 3, kept as deprecated prior art, moved onto the kit: each
  simulator (`MoveItTransfer`, `SiriusSource`, `ClearanceFeed`, `Altinn3Platform`, `Folkeregisteret`, and Confluence's
  `AtlassianIssuer`, `ConfluenceGateway` and `ConfluenceFiles`) is a simulated source served by each case, the
  Maskinporten logins go to `simulators/maskinporten`, and the certificate bundles are generated by `TestKey`. Toll
  TVINN's Java names are `tolltvinn` and `TollTvinn`, Altinn 3's `altinn3` and `Altinn3`, although Altinn 3's module is
  `io.descoped.dc.collectors.altinn.tests`, because javac's lint refuses a part of a module's name that ends in a digit.
  Confluence collects a site into one topic, first in full and then the changes since each listing's previous run; its
  tests run on the simulator's clock, and its draft test discovers the OpenAPI reader (`openapi`) as dc does
  (`PluginCheck.provider`).
- The golden runs of the collectors run on the module path, against sources served by the kit's host: their files now
  have the `User-Agent` `data-collector/*` and no `Connection: keep-alive`, and nothing else changed. Those of
  Enhetsregisteret and the drive's delta no longer assert core's compilation of the queries (`CompiledRun`). A golden
  run that differs from the first run of its specification by a setting has a separate folder, `<text>-<variant>`
  (FREG's extract from the last event, the drive's delta after its link expired, core's extract job from a change and
  resumed, and SharePoint's full, changed and resynced runs), as Sirius's runs for each event have. The soak run records
  the limiter through an engine observer that its module provides, as a deployment adds one, and asserts that every
  request that the run sent ended.
- The collectors' disabled tests that needed access to the real source are removed (`SimpleMoveItTest`,
  `MoveItDownloadTest`, and `MoveItDeleteTest` with `moveit-purge-spec.dc`; `SimpleSiriusFeedTest`,
  `SiriusWorkerTest`, and `ValidateSiriusDataTest` with its database of H2; `SimpleTvinnFeedTest` and
  `TvinnTestWorkerTest`; `SimpleAltinn3Test`, `AltinnProdWorkerTest` and `AltinnStagingWorkerTest`;
  `FregWorkerTest`, `FregKomplettUttrekkTest`, `FregBrsvKomplettUttrekkTest`, `FregSvalbardWithMaskinportenWorkerTest`,
  `SimpleFregKomplettUttrekkTest`, `SimpleFregMaskinportenTest`, `GoogleSecretManagerIntegrationTest`, and
  `GetFregXsdTest` with `MaskinportenAuth`), and so is the server's `PrintUlidToDateTimeTest`: the golden runs verify
  what the collectors' tests collected.
- `data-collector-samples` is removed. Its tests are `data-collector-integration-tests`, at the root (packages
  `io.descoped.dc.integration.<feature>`; not published): dc run on the class path with its plug-ins and the test
  providers installed from `META-INF/services`, and `SdkBoundaryTest`. Their query language is `rows 1.2`, so it no
  longer has the same name as the template's `lines 1`, and they read a specification with the kit's
  `SpecificationCase.read`. The embedding example is `examples/embedding` (module `io.descoped.dc.examples.embedding`),
  built as an application outside the repository is, as the plug-in template is: a POM with no parent, the BOM and
  `dc.version`, which `SdkBoundaryTest` checks against the reactor's, and a separate CI job, `Embedding`.
- testutils is the test harness of only core's and the server's tests. The test server no longer serves 2.x's mock data
  (`/api/events`, `/api/large-array`, rendered with Freemarker, which is removed): core's and the server's tests read
  the same bytes from `EventFeed`, a source of the test kit's kind on a separate host, so `page-test`'s golden run keeps
  its lengths and hashes and lost only the `Connection: keep-alive` that the test server's Undertow sent. dc's own tests
  serve their sources as the kit's cases do, each on the test's own host: core's `EngineCase` and the integration tests'
  `ConnectorCase` each have a scripted source and a host, the crawl tests lay out the kit's `SimulatedSite`, which
  testutils' `Sites` serves for every origin that a test names, and the golden runs on recordings read the kit's
  `RecordedSource`. The test server serves only dc's endpoints, one server for every test class in a JVM, and its
  authenticator requires its token on every request. Removed from testutils: `Simulator` with its controller, the
  scripted issuer `OAuthProvider`, `HostedSource`, `SimulatedSources`, its own `SimulatedSource`, `SimulatedSite`,
  `RecordedSource` and `Documents`, the configuration profiles and overrides of a test method (`@ConfigurationProfile`,
  `@ConfigurationOverride`), and the Atom feed, the authorization page and other code that no test read. Core opens one
  package to every module for its tests, `io.descoped.dc.core`, which contains their controllers; its
  `CaptureController` is removed.
- The plug-ins' packages and tests are named after their modules: the content store's package is
  `io.descoped.dc.content.rawdata`, its module's name (a logging configuration names its provider's class by it); a test
  that extends a contract of the kit is named `<subject>ContractTest`; the pinned-behaviour tests are `*PinsTest`; the
  syntax error cases of data-collector-dsl are in its `src/test/resources/diagnostics`, checked by `DiagnosticsTest`, as
  data-collector-dsl-model's diagnostics are. The generated test suites take their properties by their subject instead
  of `comparison.*`: `engine.seed`, `engine.case`, `engine.cases`, `engine.crawl`, `engine.crawls`, `engine.listing` and
  `engine.listings` (core's generated specifications, crawls and listings), `limits.seed`, `limits.spending` and
  `limits.spendings` (the budgets), and `connector.seed`, `connector.walk` and `connector.walks` (the walks of `catalog
  1`), including the root POM's tiers.

**Operating**

- An operator UI (`ui/`, [operator UI]), built with React, TypeScript, Vite, Tailwind, shadcn/ui, TanStack Router and
  Query, and Monaco with Shiki's pure-JS TextMate engine (zero WebAssembly): served under `/ui/` behind an nginx
  reverse proxy (`data-collector-server/compose.ui.yaml`, started with `just up acme ui`, same origin, no CORS, strict
  CSP). An author writes a specification step by step, starting from how the source provides its data (pages of an API,
  one response with a list, one large file, a web site, a job or a login, or an API document to draft from), each step
  verified against a real response: the workbench fetches one response of a function (`POST /specifications/probe`),
  lets the author choose the entries, their key and the next page in it, tries the page on it (a dry run) and starts a
  task. Specifications are stored on the server, listed, read and run. The Content screen shows a topic's content, one
  position at a time, while a task runs and after it. The Tasks, Hosts and Server screens (with the integrity check and
  recovery) are for operating. The version stays `0.0.0`; `.github/workflows/ui.yml` checks and tests it, and it is not
  published.
- An optional AI assistant beside the operator UI (`ui/ai-assistant`, a Node sidecar on `@descoped/llm-client`,
  `data-collector-server/compose.ai.yaml`, started with `just up acme ui ai`): it writes and corrects a specification
  in the workbench, each version validated by the server, formats, drafts from an uploaded API document and tries pages.
  The model vendor's keys stay in the sidecar, every request to it is authenticated with the server's token, and it
  sends nothing to a source on its own: a task and a fetch of one response are proposals that the operator confirms.
  dc's host limiter admits each call to the model vendor, within the caps and the token budget that the operator
  declares. A program in the sidecar lists the arrays, keys, times and next page fields of a JSON response, so the model
  can write the queries without the values, and the card of a proposed specification shows what its dry run gave.

- A plug-in for Claude Code, `dc`, with a marketplace in this repository (`.claude-plugin/marketplace.json`,
  `claude-plugin/dc`): the skills `dc:start` (dc and its browser in Docker with compose, beside the Acme stand-in or with
  PostgreSQL), `dc:specify` (compose, check and try a specification with the grammar of every feature available),
  `dc:run` (run a task, read how it ended and what it stored) and `dc:operate` (configuration, secrets and their
  bindings, limits, health, the integrity check). Its documents, compose files and examples are copies of this
  repository's, made by `claude-plugin/sync.py` and checked by the workflow `plugin.yml`.

- The rawdata provider `s3` (Amazon S3 and compatible stores), in addition to `filesystem`, `gcs` and `postgres`.
- Secrets come from `mounted` files, Google Secret Manager, AWS Secrets Manager or a local file (`safe-configuration`).
- `data.collector.http.contact` adds your address to dc's `User-Agent`. Set it for any crawl.
- `data.collector.http.host-mapping` redirects the requests for an origin to another address, for tests and staging.
- New metrics for workers, retries, pages, entries and each host's limits. `/health` shows the host limiter and its
  store.

### Changed

**Platform and image** ([administration])

- The image ships every plug-in of `plugins/`, as runtime dependencies of the server on its module path: the host
  state store `postgres`, the connector `sharepoint 1` and the OData and OpenAPI readers
  (`odata`, `openapi`) (with Jackson's YAML module and SnakeYAML) join `rawdata`, `css` and `browser`. Nothing needs to
  be mounted to draft from an API document, and `GET /language` lists `sharepoint 1`. `rawdata` is still the content
  store and `local` the host state store until an operator names another (`data.collector.content.store`,
  `data.collector.limits.store`). `/opt/dc/plugins` stays, empty, for third-party plug-ins, and a plug-in there cannot
  use the name of one that the image ships.
- secrets-client is 3.3.0 and encryption-util 4.0.1. Both are built on safe-buffers 0.3.0, the guarded memory and
  OpenSSL that they share, which the BOM manages, so an application and a plug-in's tests get the version that dc runs
  with. dc uses none of what safe-buffers 0.2.0 and 0.3.0 changed; a TLS connection of the Google and AWS secret stores
  now also offers the post-quantum SecP384r1MLKEM1024 where the platform's OpenSSL has it.
  A `rawdata` store with content encryption now checks at startup that the platform's OpenSSL has the random generator
  and AES-256-GCM, and stops with the reason if it does not; before, it failed at the first write.
- The image's `wildfly-common` is 2.0.1, the version that Undertow manages and `jboss-threads` requires as the module
  `org.wildfly.common`, in place of 1.5.4, which has no module name.
- The model of a specification is split by feature: `io.descoped.dc.api.model` contains the root, and `model.api`,
  `model.crawl`, `model.journey` and `model.auth` the records of each feature.
- The language's code is split by feature too. `data-collector-dsl` (the parser, the formatter and the syntax
  records) and `data-collector-dsl-model` (the reader and the printer) have a package for each of `api`, `crawl`,
  `journey` and `auth`, and the engine has a `journey` package. What the features of a module share is in a `core`
  package that is not exported. No behaviour changes.
- The content store `rawdata` exports nothing and requires its libraries non-transitively, as every other plug-in does:
  dc finds it as a provider.

- Java 27 (2.x ran on Java 17). Anyone who starts the jars with their own `java` must pass it `--enable-preview`, and
  `--enable-native-access=io.descoped.safe` where secrets are used.
- The server image `descoped/data-collector`, for `linux/amd64` and `linux/arm64`, is published as regular (with a
  shell), distroless and debug, signed with cosign, with an SBOM and the build's provenance. It runs as uid 10001, the
  server cannot write to `/opt/dc`, and what it writes goes to `/var/lib/dc` and `/rawdata`.
- JVM options and system properties, including proxy settings, are set in `JAVA_TOOL_OPTIONS`. JMX is off.
- The secrets client and the content store lock memory, so a container may need a higher limit
  (`--ulimit memlock=...`), or `safe.memory.lock=preferred` under the prefix of the secrets
  (`data.collector.content.rawdata.encryption.safe.memory.lock`, for example).
- A release is the image on Docker Hub and the jars on `https://maven.descoped.io/releases/`, never on Maven Central.
  The tag is `v4.0.0`. The jars, `io.descoped.dc` (the BOM `data-collector-bom`, the plug-in API, the language and its
  model, the engine, the test kit, the plug-ins, the server and their dependencies, [sdk]), are released there with
  their sources, so a build that depends on dc adds that repository; between releases they are SNAPSHOTs at
  `https://maven.descoped.io/`. One run of the release workflow deploys the jars, then pushes and signs the images,
  then creates the GitHub release ([releasing]).
- All modules are in one repository with one version.
- A `justfile` at the root replaces the `Makefile` and the scripts of the server and the examples: `just up` builds the
  image from the checkout and starts it with a browser for crawls, with topics written as Avro files to
  `data-collector-server/local/rawdata` and the token generated in `local/secrets`;
  `just up postgres encrypted metrics gcs s3` each adds a separate setup (PostgreSQL 18 with Adminer, encrypted content,
  Prometheus and Grafana, buckets); `just run`, `just tasks` and `just health` call the server, `just check` validates
  specification files, and `just dev` runs the server without Docker ([administration]).
- `just up acme` starts the Acme stand-in, for the fictional company Acme, beside dc (`examples/compose/acme`, nginx
  with its JavaScript module): its API at `https://api.example.com` (orders, customers, an export job, reports that
  return `429` and partners that return `451`), its web site at `https://www.example.com` (robots.txt, a sitemap, a
  redirect, a `noindex` page) and its OAuth issuer at `https://login.example.com`, with a specification of each mode and
  login beside it. Every example of the guides runs against it, with the output it produced; no guide names a real
  source.
- The user documentation is rewritten to one standard, simple first: What dc can do (every capability, each with a
  link), Key concepts with the collection modes first, Getting started, a guide for each mode (Collecting from an
  API, Crawling a site, Running a journey, Collecting with a connector), Logins, Rate limits per host (the host
  limiter in one place), Drafting from an API document, Running dc, Security, Configuration and The REST API.
- The configuration is read once, at startup. `io.descoped.dc` logs at `INFO`.

**Requests**

- Where the specification sets none, dc sends `User-Agent: data-collector/<version>`, an `Accept` header that matches
  what reads the response, and `Accept-Encoding: gzip, deflate` ([headers]). It never poses as a browser.
- dc follows redirects itself, at most 10, each hop under the same rules as a request. It never follows one from
  `https` to `http`.
- dc waits for a busy source (`429`, `503`): for the time in its `Retry-After` (a value over 5 minutes fails the
  request), or with a growing random back-off. Retries are also limited by a retry budget for each host.
- Response bodies are decompressed, and have a maximum size: 256 MiB for a body that is held in memory or stored whole,
  8 GiB for a file split into items, 1 MiB for a login's response. A query refuses a binary document.
- A name with no value stops the step; it is never sent or stored as the string `null`.
- On a shared host state store, an instance that gets work no longer waits up to a lease period for units that the
  busy instance holds: each live lease is guaranteed a minimum share of every budget (a burst, or an equal part of what
  is left among the leases and one that may join, whichever is less), and a grant leaves free the minimum shares of the
  others, and of one more instance that may join. A budget too small for a minimum share for each instance is granted as
  before ([instances]).

**The stream**

- Topics are stored by rawdata-client 3: message ids are UUIDv7, a position is at most 2,000 bytes and a publish call
  at most 256 MiB by default, and one process writes a topic (a second writer makes the first one fail).
- rawdata-client is 3.2.2, every module of it. With `filesystem`, `gcs` and `s3`, a
  topic's writer that failed on its local disk (a full or failed disk under `local-temp-folder`, or an `Error`) is
  replaced by the topic's next producer, which first uploads, in order, the windows that the failed writer left on disk.
  The `rawdata` content store closes and discards a topic's producer as soon as a write to it fails, so the topic's next
  write gets a new producer; the producers of other topics are not affected.
- With `filesystem`, `gcs` and `s3`, `local-temp-folder` must be on durable storage, or a crash silently loses what
  was not yet uploaded ([storage]).
- The manifest of a stored response records its document kind, size and SHA-256, and the final URL after redirects.
- Encrypted content is in encryption-util 4's format 3 (XAES-256-GCM), which no earlier version reads. The keys are
  random 256-bit keys, not a password and a salt: `data.collector.content.rawdata.encryption.keys` names their secrets,
  newest first, so a key can be rotated. Each ciphertext names its key and is bound to its topic, position and content
  name ([encryption]).

- The topic name rule and the limits of a publish are each content store's own, so that a store for another backend
  applies its backend's rules: `ContentStore` has `isTopic` and `requireTopic` (`ContentTopics` is removed), and
  `ContentStoreLimits` contains no number, key or default, only the split of a publish into writes and its refusal. The
  `rawdata` store reads its rules from rawdata-client and no longer copies them (it counts a message with
  `RawdataLimits.size`). The server's own rule for
  what becomes part of a path (the name of an index directory, a dump or a copy) is `SequenceDbHelper.isDirectoryName`.
  `Worker.topic` takes the store whose rule applies, and `ContentStoreContract` has hooks for a backend's rules.

**The server** ([REST API])

- One task per topic: a second one is rejected with `409`. So is an integrity check or recovery of a topic that the
  other is working on.
- The body of a specification is at most 16 MiB (`data.collector.server.max-body-bytes`). An unknown path returns
  `404`.
- Without `data.collector.certs.directory` dc does not look for certificate bundles.
- A certificate bundle's `secret.passphrase` is needed only for an encrypted key.
- A certificate bundle's certificate file may also contain its issuers' certificates, in any order: dc presents to the
  server the key's own certificate and then its issuers', and refuses a bundle whose file has no certificate of its key.
- JVM and process metrics have the names of Prometheus client_java 1.x (`jvm_memory_used_bytes`, `jvm_runtime_info`).
  dc's client and content store metrics keep their names.
- server-base's `CORSHandler` takes what it allows (origins, credentials, the preflight status, max age, methods and
  headers) as one `CorsPolicy`, whose `CorsPolicy.of(origins)` provides the defaults.
- The content store module is named after its function: `data-collector-content-store-rawdata` (the words `connector`
  and `content-stream` are removed from its name). The provider name `rawdata` and the JPMS module name are unchanged.
- The configuration key that selects the content store is `data.collector.content.store`; its value is still the name of
  the provider (`rawdata`), and the log line of the rawdata store reads "Content store: rawdata".
- `/health` shows a worker's HTTP timeouts as the ISO-8601 durations that configure them:
  `http-connect-timeout` and `http-request-timeout` in `request-info` (`"PT20S"`, `"PT15S"`), where it showed
  `http-client-timeout-seconds` and `http-request-timeout-seconds` in whole seconds. The event of a run's start
  also contains them as durations (`RunEvent.Settings.connectTimeout()` and `.requestTimeout()`).

**Public names**, fixed before the first release

- The base class of dc's run failures, `io.descoped.dc.api.error.ExecutionException`, is `RunFailedException`, so it no
  longer has the name of `java.util.concurrent.ExecutionException` and matches `FetchFailedException` and
  `WalkFailedException`. `QueryException` and every failure of the engine extend it.
- The engine observers' event of a function, `NodeEvent(workerId, type, id)`, is
  `FunctionEvent(workerId, kind, function)`, in the model's terms.
- The model's step `store`, `io.descoped.dc.api.model.api.Store`, is `StoreStep`, beside `ProcessStep`: "store" means
  the content store and the host state store elsewhere.
- The locations of a model's parts in the source text are `TextPlaces` and `TextPlace` (were `SourceMap` and
  `SourcePlace`), returned by `ReadResult.places()` (was `sourceMap()`): the source is the API that dc collects from. A
  diagnostic's location in a file is `Diagnostic.Place`, its component `place` (was `Diagnostic.Origin` and `origin`,
  whose name hid `io.descoped.dc.api.plan.Origin`, the origin of a URL, in the same package); `TextPlace.place()`
  returns it.
- The services that create a content store and a host state store are `ContentStoreProvider` and
  `HostStateStoreProvider` (were `ContentStoreInitializer` and `HostStateStoreInitializer`, rawdata-client's term), as
  every other service of the plug-in API is a provider; their methods are unchanged. A plug-in registers them in
  `META-INF/services/io.descoped.dc.api.content.ContentStoreProvider` and
  `io.descoped.dc.api.limits.HostStateStoreProvider`. dc's own are `RawdataContentStoreProvider` and
  `PostgresHostStateStoreProvider`.
- The `browser` fetcher's module and package are `io.descoped.dc.fetch.browser` (were `io.descoped.dc.fetcher.browser`),
  under the API package of its kind, as every other plug-in's are; its logger names change to match. Its folder and
  artifact, `data-collector-fetcher-browser`, are unchanged.
- server-base's module is `io.descoped.dc.server.base` (was `io.descoped.dc.application`), as every other module is
  named after its artifact; its packages are `io.descoped.dc.server.base` (was `…application.server`) and
  `.spi`, `.controller`, `.health`, `.metrics` and `.security` under it. The services files of the server's
  components, services, controllers and authenticators are named for `io.descoped.dc.server.base.spi`, and `/health`
  lists the module by its new name.
- The server's export of a topic to files is `TopicDumpService` (was `RawdataFileSystemService`), configured by
  `data.collector.dump.enabled`, `.directory` and `.topic` (were `data.collector.rawdata.dump.*`): it reads any
  content store. The server checks topic names with the content store's own rule and no longer requires
  rawdata-client's API; the rawdata providers stay in the image.
- Every configuration key that dc reads starts with `data.collector.`; the rawdata client's own keys keep the library's
  names. `http.host` and `http.port` are `data.collector.server.host` and `.port`; `http.max-body-bytes` is
  `data.collector.server.max-body-bytes` (beside the client's `data.collector.http.max-body-bytes`);
  `http.authentication.*` is `data.collector.server.authentication.*`; `http.cors.allow.*` is
  `data.collector.server.cors.allow.*`, its `header` now `headers`; `content.store` is `data.collector.content.store`;
  a `setting 'name'` reads `data.collector.settings.name` (was `spec.name`, which is also the prefix of the conformance
  codes); `prometheus.defaultExports.disabled` is `data.collector.metrics.jvm.disabled`; and `rawdata.encryption.*` is
  `data.collector.content.rawdata.encryption.*`. The environment variables follow (`DC_data.collector.server.port`).
  The server's defaults no longer set the unused `file.system.provider.directory` nor the `postgres` provider's
  `postgres.driver.*`. A test verifies that every key that the shipped modules read is under `data.collector.` or is the
  library's, and CI's image job checks that what each image stores is encrypted.
- Every key of dc has one form ([configuration]): lower case words joined by `-`, a duration as one
  ISO-8601 value under a key that names no unit, a size in bytes under a key that contains `bytes`, and a folder under a
  key that ends with `directory`. These keys change; every other key keeps its name:

  | Was | Is |
  |---|---|
  | `data.collector.worker.stop.timeoutInSeconds` (`30`) | `data.collector.worker.stop-timeout` (`PT30S`) |
  | `data.collector.http.client.timeout.seconds` (`20`) | `data.collector.http.connect-timeout` (`PT20S`) |
  | `data.collector.http.request.timeout.seconds` (`15`) | `data.collector.http.request-timeout` (`PT15S`) |
  | `data.collector.http.request.retryCount` (`3`) | `data.collector.http.attempts` (`3`) |
  | `data.collector.http.request.napOnRetryInMillis` (`150`) | `data.collector.http.retry-wait` (`PT0.15S`) |
  | `data.collector.http.hostMapping` | `data.collector.http.host-mapping` |
  | `data.collector.parallel.queueBuffer.threshold` | `data.collector.worker.item-batch` |
  | `data.collector.integrityCheck.database.location` | `data.collector.lmdb.directory` |
  | `data.collector.integrityCheck.dbSizeInMb` (`50`, MiB) | `data.collector.lmdb.max-bytes` (`52428800`) |
  | `data.collector.integrityCheck.consumer.timeoutInSeconds` (`15`) | `data.collector.integrity-check.timeout` (`PT15S`) |
  | `data.collector.sslBundle.*` | `data.collector.ssl-bundle.*` |
  | `data.collector.sslBundle.publicCertificate`, `.privateCertificate`, `.trustCertificates` | `data.collector.ssl-bundle.public-certificate`, `.private-certificate`, `.trust-certificates` |
  | `data.collector.plugins.dir` | `data.collector.plugins.directory` |
  | `data.collector.dump.location` | `data.collector.dump.directory` |
  | `data.collector.server.cors.allow.max-age` (`900`, seconds) | the same key, a duration (`PT15M`) |

  Every duration is parsed the same way (`ConfigurationDuration`), so a value that is not a duration is refused with the
  key's name and never its value. `data.collector.lmdb.max-bytes` is a 64-bit number, so a database may be 2 GiB or
  more, and `data.collector.integrity-check.timeout` is checked when the server starts. `ConfigurationKeysTest` fails on
  a key of dc with an upper case letter or a unit of time in its name.
- The recovery's content store is opened beside the first with
  `ContentStoreProvider.openBeside(name, "recovery", configuration)`, and a provider configures such a second store so
  that it does not share what two stores may not share (`initializeBeside`, by default `initialize`): `rawdata` buffers
  its writes in `local-temp-folder` with the suffix `-recovery`, as before, and the server no longer knows that key.
- The BOM manages only the SDK's modules and safe-buffers: it no longer manages `data-collector-server-base`, which is
  the server's, nor `data-collector-testutils`, the test harness of dc's own tests.
- Every message of dc uses the established technical term: diagnostics, refusals of the REST API, failures, log lines, the
  notes of a draft, the help texts of the metrics and the failures of the test kit's contracts. A specification has
  *keywords*, a source returns a *response*, a failed request is *retried*, and the kinds of plug-in include *function
  provider*, *signer provider*, *host state store* and *API document reader*. The codes of the diagnostics are unchanged.

### Removed

- The content store `discarding` and its module are removed. `rawdata` with `rawdata.client.provider=discard`, a
  provider of the rawdata client, validates and counts everything and keeps nothing. It is what a `Worker` built
  without `data.collector.content.store` uses.
- Specifications as JSON or YAML, and the Java builders and nodes. A specification is its source text.
- Expressions (JEXL) and what came with them: `ENV`, `cast`, `convert` and `contentStream`.
- `paginate`, replaced by `feed`; the JWT identity and signed bodies, replaced by an `oauth` login.
- Loading a processor by class name from a specification: a `process` step names a registered processor.
- The metrics agent (ByteBuddy). The engine reports to engine observers itself.
- The image's `JAVA_OPTS`, `PROXY_*` and `ENABLE_JMX_REMOTE_DEBUGGING` variables and `/run.sh`.
- Keys and salts written in the configuration, and Google service account key files for Secret Manager.
- The Kafka examples: rawdata-client 3 has no Kafka provider.
- PKCS#12 certificate bundles (`archive.certificate`, `data.collector.sslBundle.type` and `.archiveCertificate`): Java's
  key store would keep their key on the heap, and their usual password protection is outdated. A `.p12` is converted
  once with OpenSSL into its key and chain in PEM ([certificates]).

### Fixed

- A specification larger than `data.collector.server.max-body-bytes` gets its `413` also from a client that sends the
  whole body before it reads the response. The server closed the connection while the client was still sending, which
  could reset it before the client had read the answer. It now discards up to 64 MiB of the rest of the body first.
- A `previous` setting of 95 to 100 characters is refused when the task starts, as a topic of that length is: the
  earlier crawl's page topic, six characters longer, is read too and is not a valid topic name, so the recrawl used to
  fail after it was accepted.
- A failure of a plug-in's fetcher, browser session or connector walk appears in `GET /health` (`failure-cause`) and
  the server's log by its class, and by the reason of a `FetchFailedException` or a `WalkFailedException`, as the
  plug-in API specifies. It included the message of every cause, which may contain a URL's query, a value or a part of a
  document.
- A connector's `Ask.head` is signed, and gets its DPoP proof, as the `HEAD` request it is: a signer's
  `SignedRequest.method()` and a DPoP proof's `htm` were `GET`, so a signed source or a `bind dpop` resource refused
  every such request. A `HEAD` response is also no longer checked for its size, so `blocked when body under` no longer
  blocks the host on a `200` with no body.
- A worker with a certificate bundle, and an `oauth` login that authenticates its client by `tls_client_auth`, offer TLS
  1.3 as well as TLS 1.2; the bundle's context offered only TLS 1.2, so every handshake with a source or issuer that
  accepts only TLS 1.3 failed.
- The address guard refuses the IPv6 metadata addresses of Google Cloud (`fd20:ce::254`) and Oracle Cloud
  (`fd00:c1::a9fe:a9fe`) also for a host written in the specification, as it refuses `169.254.169.254`.
- The host state store `postgres` no longer fails an update (SQL state 24000) when another instance deletes the key's
  row while the update waits for the row's lock: a run waiting for a refresh token's renewal lock failed with "cannot
  renew its token" when the holder released the lock at that moment, and a host fell to the safe share after an
  operator's `DELETE /limits/<host>`.
- A document stored under the content key `manifest.json` is refused (a `store` with that key, an item with that name)
  and fails the run: before, the manifest that dc writes under that key replaced the document in both content stores,
  and the position was published without the document and with no error.
- `PUT /tasks` returns 400 for a topic of 95 to 100 characters: before, it started the task and every run of it
  failed, because its page topic (the topic and `-pages`) is not a valid topic name. A task's topic has at most 94
  characters.
- An integrity check that fails ends `FAILED` and its topic can be checked again: before, it ended `CLOSED` with the
  counts of what it had indexed, or stayed `RUNNING` until the server restarted (when the index's database was full).
- The integrity check indexes every position that a content store accepts, up to 2000 bytes: before, a topic with a
  position over 493 bytes could not be checked.
- The summaries of an integrity check, a recovery and a worker's `/health` no longer fail under a locale that uses a
  decimal comma (`nb_NO`, `de_DE`), which failed every check with a `NumberFormatException`.
- The operations guide no longer tells an operator to recover a connector's topic: a connector may write a position
  again in a later pass, and recovery would truncate the topic at the first repeat.
- A task is refused (409) on a topic that an integrity check or a recovery holds, and a check or a recovery on a topic
  that a running task writes or compares with: before, the task could write to a recovery's target concurrently with
  it, or a recrawl could close the consumer that a check reads the topic with.
- The test kit's simulated sources respond immediately on Linux: a response's headers and body were sent as two small
  writes, and the second waited for the client's delayed ACK, 40 ms, which the host limiter treated as a slow host.
- A feed that a list calls after its items, with read-ahead, no longer fails the run when its first page completes
  while an entry of the list is still running: the page's record is written in order once the list's preceding entries
  are done.
- The stream no longer loses or repeats entries when a run is stopped or fails and is resumed: a page is recorded only
  when all of it is published, nothing is published after a refused publish, and a resumed run does not write a
  committed position again.
- A later run no longer writes again the positions of a list before a feed, of the first of two feeds, or of the page
  that it resumes at after another listing, and no longer writes again the batches of an extract job whose start returns
  a new job id; and an entry that a feed's last page gains after a list was listed again is no longer lost. These were
  odd behaviours of the engine.
- Stopping a task, or the server, ends everything that the run does. A failure cancels the in-flight requests.
- The server no longer hangs on a machine with one or two processors, with a read-ahead of 0, or on an entry that
  stores nothing.
- Temporary files of large downloads are deleted, and a worker closes what it opened.
- A response refused on every attempt fails the run, also under `retry while`, and the failure states why.
- Splitting a large XML body into items (`xml-items`) works.
- The fetcher `browser` closes its connection to Lightpanda with the WebSocket closing handshake and releases the slot
  once Lightpanda has responded, or after a second. It aborted the connection and released the slot immediately, before
  Lightpanda had freed its own connection, so the next page could find a Lightpanda started with
  `--cdp-max-connections` of the same number still full, and fail.
- A SharePoint site may have any number of drives and lists. The hash of each drive's and list's record is stored in a
  separate part of the walk's state, no longer in its site's part, which more than about 700 of them together made
  larger than the 64 KiB that dc allows a part, so the run failed.
- `data.collector.http.retry-wait` is the delay between attempts.
- A specification is read as UTF-8.
- Integrity check and recovery: a check runs to the topic's last message, accepts long positions and is read after a
  restart; a failed recovery reports `FAILED`.
- Before the first integrity check, `GET /check-integrity` and `GET /recovery` list nothing (they returned `500` and
  `400`).
- An integrity check's `since` and `averageCheckedPositionsPerSecond` are measured up to its end once it has ended.
  They were measured up to the moment the summary was read, so a check's rate fell each time it was read, and a check
  shorter than a second had none.
- The `content-stream` section of a task in `/health` counts what that task wrote. It showed the content store's own
  counts, which add up every task since the server started, so three tasks of 2858 entries each reported 2858, 5716 and
  9526. The values that only the store knows (how much it holds unpublished, the buffers of a publish and how long
  buffering took) were removed from the section. An engine observer's `ContentEvent` contains the size of what is
  written.
- A task on an encrypted topic, sent to a server without the topic's key, fails and reports that the page topic's last
  record cannot be read as dc wrote it. It failed before too, but reported that the topic was of another layout of dc
  and told the user to give the run a new topic, which would have put an unencrypted topic beside the encrypted one.
- A host state store `local` that LMDB cannot read, for example after disk damage, stops the start and reports which
  directory it is and the consequences of removing it, no longer with only LMDB's exception.
- A full disk under `/rawdata` no longer requires a restart of the server. Every new task on the topic failed with
  `The writer of topic … failed` until the server was restarted, because the rawdata client kept the topic's failed
  writer. Now a new task on the topic resumes once there is space, after its last complete page, and while the disk is
  still full it fails the same way ([administration]).
- A pass that replaces one that an earlier run did not end, such as a journey's after it restarted because a job was
  gone, no longer writes again what that pass wrote while another reader of the topic in the server, such as its dump
  to files, reads it. Every consumer of a topic shared one, so the dump took some of the messages that the run read back
  and the run wrote them again (#313). `ContentStream.consumer` returns a new consumer on each call, which its
  caller closes; `ContentStream.closeAndRemoveConsumer` is removed.
- The server's files of a topic (`data.collector.dump.*`) keep every message when a run or an integrity check reads
  that topic back. The read closed the consumer that it shared with the files, and the files missed every message after
  it until the server restarted (#314); a check of the topic counted no position and ended `CLOSED`.
- A later run no longer stalls when the server writes its page topic as files. Its read of the page topic waited on
  the consumer that the files had read to the end, and the run sent no request (#315).
- A listing that resumes its pass skips what the topic has after the listing's own last record, read back from the
  topic. It guessed its open entry from the topic's last message, which could belong to another listing: a run stopped
  twice in the same page of a feed after a list wrote that page's entries twice, a feed whose page calls a list wrote
  its page again after a stop in that list, and a list stopped before its first entry skipped its entries up to the
  position where the preceding listing ended, so they were lost. An entry that the source puts on the open page before
  those that a run wrote is now written; it was lost (an odd behaviour, *Entry before the mark*).
- A pass that replaces one that replaced another, such as a job created again by two runs stopped in a row, skips
  what both wrote. It skipped only what the pass it replaced wrote, so the first run's entries were written twice.
- A pass from a carried time with an overlap that a run stopped in still skips, when it resumes, what the previous pass
  listed. It wrote those positions again.
- A feed whose start is a request and whose pass starts from a carried parameter restarts when the start is refused with
  a status of its `restart when status` line. The refusal failed this run and every later one.
- The page topic is opened before every run and closed after it, as the topic is. A run of a list, a connector or a
  journey by requests, after a process that had terminated uncleanly, failed permanently or resumed from an older state.
- `json-items` fails the step at an array element that is not an object, with its index and kind. It ended the
  items there, as if the array had ended, and the listing ended as complete.
- A connector's walk resumed under the task's limit counts only the slots that it writes. The slots that an earlier run
  of the pass wrote, requested again, counted too, so a walk whose batch contained more than the limit never got past
  it.
- A pass of a connector stopped after its last checkpoint and before its end no longer writes again the slots that its
  walk requested after its last commit.
- A recovery also stops after the duplicate position that sorts last in the index. It missed it, so the target had
  that position twice, or the recovery failed when it was the only one.
- A recovery refuses a target topic that is its source (`400`) or that has messages (`409`). Run again into the
  same target after a stop, it wrote every position that it had already copied there a second time.
- SharePoint's `site-permissions items` commits the records of each bucket of gone items with the bucket. More than
  10,000 gone items from one list in a pass failed every run with `connector.batch`.
- A fetcher named `http`, which is dc's own, is refused where the kit builds its feature (`PluginCheck.assertLoads`,
  `FeatureDocuments`), as the server refuses it at startup. A plug-in's tests passed it before, and the server would
  not start.
- `FetcherContract` reads a fetcher's own requests, and whether each got a response, when the fetch returns, not after
  the fetcher is closed. A fetcher that released a permit only when it was closed passed, and held permits at the hosts
  of a page's scripts and styles after the page was done.
- `ContentStoreContract` reads a reopened store through the calls that a resumed run makes (the last message of a topic
  and of its page topic, and the page topic read up to a position), where the store keeps its last positions. A store
  whose `last` or `read` did not return what an earlier store wrote passed, and a restart then published positions
  again.
- The test kit's `Capacity.burst(count, span, header)` challenges more than `count` requests within a `span` longer
  than a second, as its Javadoc states. It kept the start times of only the last second, so spread-out requests were
  never challenged.
- `FetcherContract` verifies `FetcherContext.maxBodyBytes()` (`thatABodyOverTheMostIsRefused`): a fetcher that reads a
  body over the maximum must throw a `BodyTooLargeException`. A fetcher that read the whole body passed, and held a
  response of any size in the server's heap before dc refused it. The test fetchers `files` and `scripted` stop at the
  maximum.
- A string that contains an escaped `${` before a `{` (`"\${{ x }}"`), or a quoted argument of a call or a signer that
  contains `${{`, is refused with `model.escaped-placeholder` or `model.not-plain-text` at its location. It threw, so
  `POST /specifications/validate` and `PUT /tasks` returned 500 and the check command stopped with no location.
- A second `restart` line in a feed is refused with `syntax.repeated`. It parsed without a diagnostic and dropped its
  statuses, so a pass that the source refused with one of them was not restarted.
- The tables of `restart` (feed and journey) and of the `next` of a login's and a journey's request, and therefore
  `docs/language` and `GET /language`, show the syntax that the grammar accepts: `restart when status n { , n }` takes
  one or more statuses, and `next` may add or subtract a number (`+ n`, `- n`).
- A draft whose API document has a no-break space, a thin space or another invisible character in an enumerated value,
  a name or a path is printed, with the character written as its code point (`U+00A0`) in the comments. It failed with
  `print.note-line` and the draft command ended with status 3 and no text.
- A draft no longer names a parameter `key`, `limit`, `read-ahead`, `debug` or `previous`, nor after the paging value
  (`link`, `page`, `offset`) of a feed that it drafted: a path parameter such as `{key}`, or a security scheme named
  `key`, is renamed with a `draft.renamed` warning. The draft failed its own validation with `check.reserved-name` or
  `check.name-taken`.
- The `odata` reader lists no entity set whose name contains invisible characters (a line break, an escape sequence in
  an XML 1.1 document, a direction mark), as the `openapi` reader lists no such path. The draft command printed such a
  name to the terminal as it was, and a line break in it listed a resource that the document does not have. The
  contract of an API document reader holds the list of resources to the same rule as the outline.
- A crawl applies the `crawl-delay` of a site's robots.txt: the host limiter ignored it and started requests at the
  crawl's default spacing, or with no delay.
- A request that a fetcher makes itself, under its page's permit, starts as soon as a renewal of the lease on a host's
  units ends, a block or a hold is cleared or a share changes. It waited for its whole time limit and was refused.
- An outage of a shared host state store no longer raises a server whose share of a host was zero to a concurrency of
  one request. With more servers than a host's `at most n at once`, the servers together sent more than the cap while
  the store could not be reached.
- The documentation of the units that a server gets on a shared store no longer states that a busy server holds most of
  the budget or that `store.unallotted` is what a renewal may grant: the allotments of all servers together are at most
  two lease periods of the budget's rate and a burst.
- A budget that one server's specification declares now applies to the tasks of the other servers on the same shared
  store: of two specifications that declare the same window, the lower budget applies to both, and a window that only
  one of them declares applies to both. Each took only its own budget, so the host received the highest one. `Allotment`
  has a new component `units`, which the JSON form and the contract keep.
- A host's spent budget units are no longer forgotten while their window lasts. With `data.collector.limits.forget`
  under 12 hours, a host that had been idle for twice that time started the next run with nothing spent, and a daily
  budget could be spent again in the same window. A store keeps a state until the latest of the end of its block, its
  hold and the window of its last spent units (`StoredHost.keptUntil()`).
- The fetcher `browser` releases a sub-request's permit at the host limiter when the fetch is interrupted while the
  response body is read for its cost line. The permit stayed acquired, so a host permanently had one permit fewer.
- A run that a host's block or a spent budget ended fails with a `RunFailedException` among its causes, as the
  embedding guide states for every failure of a run. The class that it failed with, in a package that core does not
  export, extended `RuntimeException`, so an application that looked for `RunFailedException` found none.
- Each `build()` of a `WorkerBuilder` creates new services for the worker. Workers built from one builder shared one
  registry: each closed the secrets client of the last worker built, not necessarily its own, and a second model
  was built with the certificate bundle that the first one named.
- A crawl whose login fails partway through fails the run with the login's own message. It wrote `failed` for each
  entry where the login failed, up to the tenth in a row, and a resume kept those records, so their pages never reached
  the topic.
- A resumed crawl no longer fetches the entries of its frontier that `robots.txt` now disallows. Each run reads the
  file again and checked only new links, sitemap entries and redirects against it, so the rest of a crawl was fetched
  from a site that had since disallowed it. Such an entry is one message with the new outcome `disallowed`, with no
  request.
- A crawl beside its browser journey is validated as any crawl is. Its `fetch with` beside its login
  (`fetch.credentials`), a `follow links in` region that does not compile and a name that nothing sets passed validation
  and the worker, and the run failed at the first page, after the person had logged in.
- A list or a feed resumed under the task's `limit` counts only the entries that it writes. The entries that an earlier
  run wrote, which it skips, counted too, so a run with the same limit as the previous run wrote nothing, and so did
  every run after it.
- `DELETE /tasks/{task-id}` with an id that is not a UUID returns `400`; it returned `500`.
- `GET /check-integrity` lists a topic whose check is running once; it listed it twice. The summary of a topic whose name
  ends in `full` can be read, and the full summary of a running check returns `409`: it returned `404`, as for a check
  without a report.
- The summaries of an integrity check and a recovery no longer report `1970-01-01T00:00:00Z` for what has not happened:
  the check omits `ended`, and the recovery returns `null` for `ended` and `postCheckFromTimestamp`.

### Security

- **Every endpoint requires authentication**, including `/ping`, `/health` and `/metrics`. With the default `bearer`,
  the server does not start without its token: a secret of at least 32 bytes, named by
  `data.collector.server.authentication.bearer.secret` and read with the secrets client, never a configuration value
  ([token]). CORS is off unless `data.collector.server.cors.allow.origin` is set.
- The example setups in `examples/` publish their ports on `127.0.0.1` only.
- **A specification runs no code** beyond its queries, and the functions and plug-ins that the deployment installs. It
  reads no configuration outside `data.collector.settings.`.
- **Credentials go only to the origins that they are for** ([credentials]). The source's headers go to the source's
  origin; a login's to that origin and those it lists with `for`. The operator binds each secret and signing key to
  origins (`data.collector.credentials.<name>.origins`) and each `oauth` credential to issuers
  (`data.collector.credentials.<name>.issuers`). A run that names an unbound credential is refused before anything is
  sent, and a request to another origin fails before it is sent.
- **The address guard protects against server-side request forgery (SSRF)** ([guard]): dc refuses loopback, private,
  link-local, shared and cloud metadata addresses for hosts that the specification does not write itself, such as a link
  from a response or a redirect. Metadata services are always refused. The operator can allow addresses
  (`data.collector.http.allowed-addresses`). The guard does not stop DNS rebinding; use network rules where that
  matters.
- **A fetcher plug-in gets no login.** A request through one with a login, a signer or a secret header is refused.
- **A journey runs only** to the origins listed in `data.collector.journey.allowed-origins`, with an egress proxy, and,
  when it types a secret or logs in, to an encrypted topic.
- **TLS chains are verified.** A server outside the JDK's trust store is trusted through the bundle's trust anchors.
- **Encryption fails closed.** Once any `data.collector.content.rawdata.encryption.*` key is set, the server does not
  start without a working secrets provider and keys of 32 bytes. `data.collector.content.rawdata.encryption.keys` names
  secrets; it never contains them. The keys stay off the Java heap. A ciphertext that was moved to another position,
  was changed, or names a key that is not listed fails the read.
- **Secrets are masked** in logs, error messages, `/health`, manifests and dry runs, and kept in guarded memory where
  Java allows ([secrets in memory]). Where a secret becomes part of a URL, including its path, it is shown as `****`,
  and a value that the HTTP client refuses is named, never quoted. Error messages report a document's size and type,
  never its content. The task setting `debug` logs whole documents, and `data.collector.print-specification` logs a
  secret written into a body or a URL's path as written.
- **A redirect to another origin is stored only as its origin** ([redirects]): `https://files.example/****` in the
  manifest's `final-url`, the logs (`debug` too), a failure and `/health`. A pre-signed download URL contains a
  signature, in its path or its query, that gives access to the file to anyone who has the URL while it is valid. A
  redirect to the request's own origin is stored unchanged, and a crawl stores its final URL whole: it is the document's
  identity, which a recrawl reads back. A journey's page at another origin than the journey's is treated like a redirect
  to another origin.
- Topic names are validated, and the dump of a topic writes positions and content keys as safe file names. XML with a
  `DOCTYPE` is refused.
- **A plug-in is code with the server's privileges.** Install only plug-ins that you trust.

[writing a plug-in]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/developer/plugins.md#write-a-plug-in
[documentation]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/README.md
[concepts]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/concepts.md#what-the-stream-guarantees
[Getting started]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/getting-started.md
[language]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/README.md
[limits]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/api.md#limits
[carry]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/api.md#carried-values
[embedding]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/developer/embedding.md#building-a-worker
[headers]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/api.md#the-headers-dc-adds
[credentials]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/api.md#credential-origins
[auth]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/auth.md
[crawl]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/crawl.md
[crawl guide]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/crawling.md
[drafts]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/drafts.md
[journey]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/journey.md
[collectors]: https://github.com/descoped/data-collector-project/blob/v4.0.0/collectors/README.md
[SDK]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/developer/sdk.md
[content stores]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/developer/plugins.md#how-dc-calls-it-4
[REST API]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/rest-api.md
[operator UI]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/ui.md
[administration]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/operations.md
[sdk]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/developer/sdk.md#the-artifacts
[releasing]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/releasing.md
[test kit]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/developer/testkit.md
[check]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/operations.md#checking-a-specification-file
[instances]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/operations.md#several-instances-postgres
[storage]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/configuration.md#the-content-store
[configuration]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/configuration.md#the-form-of-a-key
[guard]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/security.md#the-address-guard
[redirects]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/security.md#redirects-and-credentials
[certificates]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/security.md#a-pkcs12-archive
[encryption]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/security.md#encryption-of-content
[token]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/security.md#the-servers-token
[secrets in memory]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/developer/architecture.md#secrets-in-memory

## 2.x

2.x was released per module from separate repositories. Their tags are preserved here with the repository name as a
prefix, for example `data-collector-api/2.0.4`.
