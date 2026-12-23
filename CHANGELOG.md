# Changelog

All notable changes to Data Collector are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [4.0.0] - Unreleased

Data Collector (dc) collects from APIs and web sites as a specification says, and publishes each entry, once and in the
source's order, as a message on a content stream. 4.0.0 is a rebuild of 2.x around that job:

- A specification is a text in a language of its own, checked before it runs. It cannot run code of its own.
- dc crawls web sites, logs in with standard OAuth 2.0 or in a real browser, and holds back on its own for each host.
- The server requires authentication, and credentials go only where the specification and the operator say.
- It runs on JDK 27 and is released as a server image.
- A fetcher, a query language, a signer or a content store can be added as a plug-in, without building dc.

A 2.x specification does not run on 4.0.0, and 4.0.0 does not read topics that 2.x wrote. Start with
[Getting started]; the [documentation] has the details of everything below.

### Added

**The specification language** ([language])

- A text starts with its `uses` line, which names every feature it uses and its version: `uses api 1, jq 1`. The
  features are `api` (collecting from an API), `auth` (logins), `crawl`, `journey` (steps in a browser), the query
  languages `jq`, `xpath`, `regex` and `css`, and what plug-ins add. A feature or word the line does not name is
  refused.
- Each word says the minor version of its feature it came in (`since` in the feature's JSON document). A text that
  names an earlier minor and writes a later word is refused at the word (`spec.later-word`), and a version of `api`,
  `crawl`, `journey` or `auth` that dc does not read is refused at the `uses` line before anything else is checked.
- A connector is a kind of feature whose words the parser reads by their tables: its name is the word of a function,
  `name id { ... }`, and its other words stand in its own blocks alone, where they may be words of other features.
  One grammar reads and prints every connector. A text that does not name a connector reads as without it.
- The plug-in API has a connector's language half: `ConnectorProvider` (`io.descoped.dc.api.connector`), its words as
  data (`io.descoped.dc.api.grammar`) and the model's `Connector` (`io.descoped.dc.api.model.connector`), whose lines
  are a tree of values a connector reads by the names of its slots. The reader and the printer read and print a
  connector's function by its tables, each line and field with its place in the text, and the printer reports
  what the tables cannot write (`print.not-in-grammar`).
- dc finds connectors among the plug-ins (`ConnectorProvider`, a kind the server loads from its plug-in folders), and
  `GET /language` lists each with its document. The check of a specification refuses a value of a connector's block
  that reads a secret (`connector.secret`), or a setting or a call outside a slot the connector keeps hidden
  (`connector.hidden-value`), gives the problems of the connector's own check at their lines, and refuses the problems
  of a broken provider (`connector.unknown-code`, `connector.unknown-line`, and `connector.check-failed` for a check
  that throws, shown by the class of the failure alone). It checks every line of a model built in code against the
  connector's words (`connector.unknown-word`, `connector.unknown-slot`, `connector.no-block`), and the values of every
  line. A connector is the one function of its specification, beside its logins (`connector.not-alone`), and its
  specification has a source (`connector.no-source`). A dry run refuses one. The test connector `catalog 1` is in
  data-collector-testutils.
- dc runs a connector. Its provider gives a `Walk` (`ConnectorProvider.walk`), which walks the source through a
  `WalkContext`: it fills the values of its block, sends `Ask`s and reads their `Answer`s, asks for the places of its
  entries in the stream (`StreamSlot`) and commits its state by part (`PartChanges`, `WalkState`), with work at once on
  dc's threads (`WalkTasks`). dc sends every request, with the block's login, the host's limits and budget, the
  address guard and the redirects, and only to the source's origin or one the login lists (`connector.origin`), with
  no header of the walk's that would carry a credential (`connector.header`); what a setting or a call of the block
  gave is masked wherever the walk puts it in a URL or a header, in the logs, the messages and the manifest, as a
  request function's is. dc writes the stream and the walk's
  records in `<topic>-pages` (`pass`, `walk` at each commit, `checkpoint` and `end`): a run that stopped goes on from
  the last commit, and a position is written once in a pass, at the first place the walk asks for it, also when the
  source gives it twice with a stop between or a part the source started over (`WalkContext.restarted`) lists it
  again, and a place that repeats a position says so (`StreamSlot.repeated()`), so the walk fetches nothing for it; the next pass starts from the state the last one left. A walk that breaks a rule, or leaves a group of work
  open, fails the run with its code (`connector.position`, `.batch`, `.part`, `.state`, `.open-slot`, `.open-group`,
  `.thread`), also when it catches the refusal and goes on: every call after it is refused. New keys:
  `data.collector.walk.checkpoint-records`, `data.collector.walk.checkpoint-bytes`, and a connector's own under
  `data.collector.connector.<name>.`. `catalog 1` walks a made-up catalog (`CatalogSource`), and 200 made-up walks of
  it, each stopped, resumed and started over at random, are held to a reference.
- A connector may send with more than one login. Beside its block's `auth` line, a word of the connector may name
  another login the specification declares, for what the word says it is for, in a slot of the kind `login` of `auth`
  (`SlotKind.LOGIN`, in the model a `Field.Login`, read with `Line.login`; `Connector.logins()` lists every login the
  block names), such as the test connector's `pages with auth reader at "https://pages.test"`. A connector with such a slot builds on `auth`. The walk
  sends an ask with that login by the name the text wrote (`Ask.withLogin`): dc sends it with that login's session,
  renews that login alone on a `401`, and sends it only to an origin that login lists with `for`, never to the
  source's, whose credential is the block's login, so no login's session goes to another login's origin
  (`connector.origin`). An ask that names a login the block does not name fails the run (`connector.login`), and the
  check refuses a slot that names a login the specification does not have (`connector.unknown-login`), a slot that
  names a login other than the block's own which lists no origin with `for` (`connector.login-origins`) and, in a model built in code, a login outside a slot of the kind `login` or such a
  slot without one (`connector.login-slot`). The test connectors take a second login (`catalog 1`'s
  `pages with auth name at "origin"`, `probe 1`'s `also auth name`); `ConnectorContract` serves the logins a text declares
  (`logins()`) and holds that no token is stored or logged, `ConnectorGrammarContract` that a slot of the kind `login`
  names a login the specification has, and the kit serves a second issuer on another host (`OAuthIssuer.tokenPrefix`,
  `.tokens()`, `.origin()`) and an origin under a path of its own (`SpecificationCase.scripted(origin, under)`).
- The connector `sharepoint 1` (`data-collector-connector-sharepoint`, a plug-in the image ships) reads
  SharePoint Online through Microsoft Graph: every site the app can read (`sites all`, `except personal`) or the sites
  a text lists, with their subsites; each site's document libraries (`drives`); and each file with its content
  (`files up to n MB`, or every file, one larger than a message stored in parts), by each drive's delta link, so a
  later run writes only what changed. A forgotten delta link is asked from a time, then the drive is listed again
  (`sharepoint.resync`); a second resync of a drive in a run fails it. A file listed in a run that the next run finds
  changed while among its parts keeps the parts written, fewer than its `content-parts` record says. A listed site
  given at run time (`${...}`) that is not an https URL with a host fails the run as `sharepoint.not-a-site`. A
  download goes through Graph's redirect, without the login, and is kept by its origin alone. Each site's lists and
  their items by each list's delta link (`lists all|none|names`), its pages with their canvas layout
  (`site-pages all|none`), each page, drive and list a part of the state of its own so a site may have any number of
  them, and with `versions all` each file's versions and the bytes of each previous version, once, by the same rule as
  its content (above the most a record, above one message in parts), each version's pre-authenticated download URL
  left out of the stored list, and with `files none` the list only. What a text no longer reads that Graph still
  gives gets a record `unread`, and only what Graph no longer gives (a site asked for by its id) `gone`, decided once
  for a site and its drives and lists. A page Graph lists and answers `404` for is asked for again in the next pass.
  `specs/sharepoint.dc` is the example, with Graph's budgets and costs; `docs/sharepoint.md` of the module its guide
  and reference. Made-up walks of a simulated tenant, each pass held to what the tenant says it must write and each
  stopped pass resumed to the same stream, test it.
- `sharepoint 1` stores who has access, when the text asks: `permissions libraries` the permissions of each document
  library, `permissions files` also those of each folder and file in it, as Graph lists them
  (`GET /drives/{d}/items/{i}/permissions`), each at `{item position}/permissions`; a deleted item has `permissions-gone`
  there. The URL and `shareId` of a sharing link that needs no sign-in (scope not `organization`, `users` or
  `existingAccess`) are left out, with `@sharepoint.withheld` saying so; `links keep-urls` stores them. A drive's delta
  asks for Graph's sharing changes (`Prefer: ... deltashowsharingchanges`); a later pass reads the permissions of the
  items it gives, and of the whole drive after a folder's sharing changed (`sweep:` part). A text without `permissions`
  asks for none of it, and its stream is unchanged. `docs/sharepoint.md` has the cost and the open questions.
- `sharepoint 1` stores who has access to sites, lists and list items, when the text asks: `site-permissions sites`,
  `lists` or `items` with `with auth name`, the role assignments SharePoint's own REST API gives
  (`/_api/web/roleassignments?$expand=Member,RoleDefinitionBindings`, with `HasUniqueRoleAssignments` to read only the
  objects that have their own), through the second login of the block, whose token is for the tenant's SharePoint host
  and goes nowhere else. Microsoft says app-only access to that API takes a certificate; the example's login has
  `client certificate`, and a client secret gives a token SharePoint refuses. Each document is at
  `{site|list|listitem position}/permissions:{hash}`, a record `permissions-gone` where the object is gone or inherits
  again, and `permissions-skipped` for a personal site. No delta covers role assignments, so each pass asks again and
  writes only what changed; the hashes are kept in parts of at most a thousand items, so a list of any size works
  across stops. A list Graph lists and the service says is not there is gone in that pass, with a record for each of its
  items that had role assignments of their own, also when it is deleted during the scan. The share id in the name of the
  hidden group of a sharing link (`SharingLinks.{item}.{kind}.{share id}`) is left out unless the link needs a sign-in
  (the `Organization...` kinds) or the text says `links keep-urls`, and `@sharepoint.withheld` says so. `specs/sharepoint.dc`
  has the REST host's budget, costs and login as a commented block to uncomment, since a login a text declares needs its
  credentials bound before a run whether a line uses it or not. A text without the line asks for none of it, and its
  stream is unchanged.
- A connector's walk downloads a document larger than one message of the store holds (`WalkContext.download`): dc
  writes the body to a temporary file, at most `data.collector.http.max-stream-bytes` as the file of an item stream,
  and gives it in parts of at most `maxBodyBytes()` (`Download`), which the walk stores at places of their own.
- `ConnectorGrammarContract` (data-collector-testkit, `io.descoped.dc.testkit.connector`) holds a connector's words:
  accepted beside dc's, its document, texts that use every word and print back to themselves, its codes (but those its
  walk gives, `walkCodes()`), conflicts refused, secrets and settings kept dc's, no value in a message or a log, a minor
  that only adds, and no other text changed. `ConnectorContract` holds its run: each position once across a run
  stopped anywhere and the run after, a run stopped when asked, the same stream on one place and four, a later pass
  that writes what changed, and no value of a setting in a position, the page topic or a log; its hooks
  `answerHeaders(request)` and `origins()` give a source that redirects to another origin. `SpecificationCheck.language(connectors)` gives the language with more connectors beside the installed
  ones, so their words are checked before they are installed.
- A `source` gives the base URL, headers, client certificate and limits. `get`, `post`, `put` and `delete` functions
  send a request; a `feed` pages through a source with `start`, `next` and `stop when`; `items`, `each`, `call`,
  `store` and `process` work on the answer. A function sees only its own parameters, the specification's, and what its
  own steps give it.
- A value is a text with `${name}` or `${provider.function(...)}`, a whole number, `true`, `false`, `setting 'name'`
  (the configuration key `data.collector.settings.name`, and no other key) or `secret 'name'`. Values keep their types.
- A `parameter` has a default, and a task can give it another: `PUT /tasks?event=fastsatt`. The topic can use it, so
  one text collects to a topic for each value.
- CSS selectors for HTML, beside jq, XPath and regular expressions. A query's text is never a template: jq and XPath
  get values of the run through bindings, `with { name }`.
- A TextMate grammar of the language, `docs/language/dc.tmLanguage.json`, written from the tables of the features,
  so editors and the documentation site colour a specification (a Markdown code block names it `dc` or `dcl`).
- An extension of VS Code, `editors/vscode`, colours `.dc` files and Markdown code blocks named `dc` or `dcl` with that
  grammar and the grammars of the plug-ins dc ships. CI builds it on every run as the artifact
  `dc-language-0.0.0.vsix`, to install by hand, and `just vscode-install` builds and installs it from a checkout
  (`just vscode-uninstall` removes it); it is not published until 4.0.0 is released.

**Trying a specification before it runs**

- `POST /specifications/validate` checks a text and answers with each mistake, its code, line and column. `PUT /tasks`
  answers a text with such a mistake, a read of a name that is never set among them, with `400` and the mistakes.
- `POST /specifications/dry-run` tries one page against a saved response and shows what a run would send and store.
  Nothing is sent and nothing stored.
- The image checks specification files without a server ([check]):
  `docker run --rm --volume "$PWD/spec.dc:/spec.dc:ro" --entrypoint java <image> @/opt/dc/check.args /spec.dc`.

**An API for an operator's screen** ([REST API])

- `POST /specifications/format` writes a text in the formatter's layout, or gives the mistakes that stop it.
- `POST /specifications/probe?function=<id>` sends the one request of a request function, or of a feed's first page,
  to its source and gives what the source answered: the request as sent, the status, the headers and at most 1 MiB of
  the body. It is sent as a task sends it (the bound secrets and credentials, the function's login, the host limiter,
  the address guard, redirects), once, with no step run and nothing stored, and ends after 60 seconds. With a dry
  run, which tries the steps on a saved answer, a specification is written one step at a time. A crawl, a journey and
  a connector are refused. A server whose content store encrypts answers `403` unless
  `data.collector.content.browse.encrypted` is `true`. An application that embeds dc calls
  `Worker.WorkerBuilder.probe`, and a test with the kit `SpecificationCase.probe`.
- `GET /specifications/draft` lists the readers of API documents, and `POST` lists a document's resources or drafts
  a specification from it, as the image's `draft` command does.
- Stored specifications: `GET /specifications`, and `GET`, `PUT` (with `If-Match`) and `DELETE
  /specifications/{name}`, files of the folder `data.collector.specifications.directory`
  (`/var/lib/dc/specifications` in the image).
- Topic content: `GET /topics`, `GET /topics/{topic}/messages` and
  `GET /topics/{topic}/messages/{id}/content/{key}`, read with a content store of their own, which disturbs no
  running task. The content of an encrypted store is given out only with `data.collector.content.browse.encrypted=true`.
- The plug-in API's `ContentStore` reads a part of a topic after a message (`read(topic, after, limit, each)`) and says
  whether it encrypts (`encrypted()`), both held by `ContentStoreContract`.

**Drafting from an API document** ([drafts])

- The image drafts a specification from an API's own document, for a person to review, with
  `java @/opt/dc/draft.args <document> --resource <path>` (`just draft`): without `--resource` it lists the
  document's resources. The draft is dc's text, with a comment wherever the document is silent on what a collection
  needs (the order, the version of an entry, what to select, the page size, the limits, a login it cannot write) and
  a warning with a `draft.*` code for each; it is checked as `PUT /tasks` checks a text, and the exit status is the
  check's. Nothing the document names is fetched.
- The OData reader `odata` (`data-collector-apidoc-odata`, a plug-in the image ships) reads OData CSDL XML 4.0 and
  4.01 (`$metadata`): entity sets, singletons and their navigation, keys, the next link, change tracking by a delta
  link (an annotation, or a bound function `delta`), with `restart when status 410` for a delta link the service has
  forgotten, a version from `Core.OptimisticConcurrency` or an `eTag`, and the logins of the Authorization
  vocabulary. No DOCTYPE or external entity is read.
- The OpenAPI reader `openapi` (`data-collector-apidoc-openapi`, a plug-in the image ships, with Jackson's YAML
  module and SnakeYAML) reads OpenAPI 3.0 and 3.1, JSON or YAML: the paths whose `get` answers a
  list, paged by a next link, a cursor sent back as a parameter, an offset and a limit, or a page and a size, as
  `x-ms-pageable` or `x-speakeasy-pagination` declares or the names suggest (each comment says which); a key and a
  version chosen by their names; the logins of the `securitySchemes` an operation requires (`oauth2` client
  credentials, `openIdConnect`, a key in a header, `http` bearer and basic, `mutualTLS`); and the first server with its
  variables. What OpenAPI cannot say (the order, which items a listing gives, deletions, limits, which grant a machine
  may use) is a comment. It follows a `$ref` within the document only and refuses one to another
  (`openapi.remote-reference`), and refuses a YAML anchor or alias, a key twice, more than 64 levels, references that
  make it look at more schemas than ten times the document's values (`openapi.too-complex`) and Swagger 2.0, each
  with an `openapi.*` code; YAML in flow style, which begins with `{`, is read as YAML. A `Link` header is not read,
  which a comment says.
- In a draft, a cursor's next link reads the path's parameters as bindings (`with { name }`), so the draft checks
  clean, and a feed's comment says that a later run asks its last page again and writes what it gained.
- A reader of another format is a plug-in of a new kind, `io.descoped.dc.api.draft.ApiDocumentReader`, with its
  contract `ApiDocumentReaderContract` and `Drafts` in the test kit ([writing a plug-in]).
- `SpecificationPrinter.print(model, language, notes)` prints comments at the places `PrintNotes` names, and the text
  still reads back to the same model.

**Running**

- A task has settings: `limit` (end early), `read-ahead` (how far a feed asks ahead), `debug` (log each response) and
  `previous` (the crawl to compare with).
- Resuming is dc's: a specification says nothing about it. Every `items` step a run reaches is a listing, keyed by its
  call path, which keeps records in `<topic>-pages`, layout 1: a `pass` before its first entry, a `page` for each
  complete page of a feed (the page beside a mark with the feed, a hash of its parameters, the page and the next) and
  an `end` after its last entry; the state keeps a hash of each position of a feed's page and of a list. A record's position numbers it and names its kind and
  key; its mark holds the state of every key, so a run reads the last record alone. Each listing resumes by its own
  records, so a later run writes no position twice, whatever the text's shape: a list or a feed that ended writes only
  what the source gained, wherever the source puts it (a page or list of more than 10,000 entries: only what comes
  after its last entry), the one the run stopped in goes on, and a pass with new values (a job created again) replaces
  the one not ended and skips what it wrote. An entry a run skips as written makes no request (its detail, its
  download), unless its steps reach a feed, which runs so its records go on. The paging values are in the mark, not
  the position, so a continuation token may be of any length and an encrypting store encrypts it. A page topic of
  another layout, or a topic with messages and no record, fails the run before anything is sent ([concepts]).
- A feed carries a value from one pass to the next: `carry name = query`, read on the page where the pass ends and
  kept in its `end` record, starts the next pass at a carried paging value (a delta link), or with a carried parameter
  of the specification in its place; a value the task gives the parameter wins for that run ([carry]). A pass that ends
  at a page without items keeps that page in its `end` record. `collectors/graph/specs/drive-delta-spec.dc` shows a
  delta. `carry name = started minus 10m as "pattern" in "zone"` carries the time the pass started, less an overlap, as
  text of one width; the next pass skips what the pass before listed in the overlap.
  `data-collector-core/src/test/specs/changed-records-spec.dc` shows a window of time. `restart when status 410` starts
  a feed over when the source refuses where a pass starts from what an earlier pass left (an expired delta link): a new
  pass, marked `restart` in the page topic, replaces the refused one; a second refusal in a run fails it.
- A crawl may stand beside a browser journey that logs in for it (`auth site from signin`, `auth site` in
  the crawl): the journey, the start, writes nothing, and the crawl reads the site with its session ([crawl]). Each
  run, a resume too, runs the journey again. A crawl's fingerprint counts the name of its login.
- `WorkerBuilder.clock(Clock)` gives a run the time it reads: the time a feed's pass starts at, which `carry ... =
  started` carries, and the time a crawl's `revisit after` counts from ([embedding]).
- A limiter for each host, shared by the server's tasks, sets how many requests go at once and how far apart, waits
  when the host says it is busy, and stops when the host blocks dc. A specification states what a source allows in
  `limits` blocks ([limits]). `GET /limits` shows each host, and `DELETE /limits/<host>` clears a block.
- A host's quota in a `limits` block: `budget 5000 per 1h` (rolling, or `fixed` from midnight UTC), what a request
  costs (`cost 1 plus 1 per item jq '.results[]'`, `cost 0 or header "X-Cost" for post "/graphql"`), and what the
  source says is left and when it renews (`left from header`, `renews from header`, structured headers too). dc
  spends the units evenly, waits for them within `data.collector.limits.budget-wait`, and else ends the run's work
  on the host ([limits]). A long `Retry-After` holds the budget (at most its longest window, and a day), and
  `DELETE /limits/<host>` ends a hold as it ends a block. What was spent outlives a restart; `GET /limits` and the dry
  run show the budgets and a request's cost, and the metrics `dc_host_budget_*` and `dc_host_units_spent_total` count them.
- What the limiter learned, and a block, outlive a restart. Several instances of dc can share a host's budget through
  PostgreSQL, with the plug-in `data-collector-limits-postgres`, which the image ships ([instances]).
- Instances of dc that share a store share the units of a host's budgets too, one count for each host whatever their
  address: each spends from an allotment renewed with its lease, the allotments and what was spent never pass the
  budget, the allotment of an instance that crashes counts as spent, one that cannot reach the store spends only
  what is left of its allotment, and what the source says is left counts each unit once ([instances]). A store of
  host state never drops a host whose budget instances share now to keep `data.collector.limits.hosts-kept`.
- `GET /limits` and `GET /limits/<host>` show how a host's budgets are shared when the store is shared: whether it is
  shared, this instance's egress, and for each budget this instance's allotment (granted, spent, left, when it was
  renewed and when it expires) and what the store keeps of it (the count, the units of leases that ended, and the
  allotments the other instances hold), which tells why an instance waits for units ([REST API],
  [instances]). The store is read once for each host, changes nothing, and a store that cannot be read is shown as
  such. For store providers, `HostStateStore.read(key)` reads what a store keeps under a key without changing it;
  every store gives it, and `HostStateStoreContract` holds each to it.

**Crawling** ([crawl], [crawl guide])

- A `crawl` starts at a URL, reads the sitemaps it names, follows links to a depth, stays within the prefixes it
  declares, and stores the kinds of document it keeps, each URL once, in an order that does not depend on timing. It
  resumes after a stop.
- It obeys `robots.txt`, `noindex` and `nofollow`. `robots allow` overrides them only on hosts the operator lists
  (`data.collector.crawl.robots-override-hosts`). A run fails when a `robots.txt` cannot be read, or asks for a
  `crawl-delay` of more than 30 seconds (`data.collector.crawl.max-crawl-delay`).
- A recrawl (`previous=<topic>`) stores only what changed since an earlier crawl; `revisit after n days` also leaves
  entries unasked whose sitemap date is the same.
- A host without `limits` gets at most 2 requests at once, half a second apart. A crawl has at most 10,000 entries
  unless the operator allows more.
- The fetcher `browser` renders HTML pages in Lightpanda, a headless browser in containers of its own
  (`fetch with browser(...)`).
- The requests a rendered page makes of its own (its scripts, styles, images and data) wait for the host limiter of
  their host, as dc's own requests do: the spacing, the budgets, a pause and a block hold for them, and their answers
  count. One to the page's own host runs under the place the page holds there, so `at most 1 at once` still renders
  a page; it is not counted against `at most n at once`, and its time is not taken as the host's latency (a script
  answers faster than a page renders). One the limiter refuses is failed in the browser, and the page renders without
  it. A fetcher of a plug-in asks for this through `FetcherContext.admit`.

**Logins** ([auth])

- A login by requests: the text writes the requests that get a token, and the headers the token gives. Cookies of
  those requests are kept for the login.
- An `oauth` login, with the issuer's metadata read from the issuer. Grants: client credentials, JWT bearer (as
  Maskinporten uses), refresh token and authorization code (with PAR and PKCE). The client proves itself with a
  certificate bundle, a private key, a client secret or mutual TLS. Tokens can be bound with DPoP or to the client
  certificate, and `profile fapi 2` holds the login to FAPI 2.0.
- What a certificate signs names the certificate by its SHA-256 thumbprint (`x5t#S256`) beside `x5c`, and a client
  assertion goes with the `client_id` beside it. `audience token endpoint` makes the token endpoint the audience of
  the client assertion and of a JWT bearer grant, for an issuer that reads that audience alone, such as Microsoft Entra
  ID with a certificate; without it, the audience stays the issuer. The test harness has Entra's shape of the issuer.
- dc renews a login before it expires and after a `401`. A person's login is never run again without the person. A
  rotated refresh token is written back to the secrets provider, which therefore must be one dc can write to, and one
  task at a time uses it.

**Journeys by requests** ([journey])

- A journey may walk by requests instead of in a browser: `journey extract { post "/jobs" { next jobId = jq '.id' }
  get "/jobs/${jobId}" { wait for jq '.status' = jq '"done"' every 5s up to 30m } call batches(jobId = jobId) }`. Its
  requests are sent in order, each as a request of `api` is (limits, address guard, redirects, credentials, the most
  of a body), with the lines of a login's request and `auth`. Each `next` reads a value of the journey from its answer,
  which the requests after it and the journey's steps see. A `wait for` sends the request again every so often until
  its answer matches, and fails the run with `journey.timeout` past its bound; only a `get` waits
  (`journey.wait-method`), and its wait between two looks is no longer than its bound (`journey.wait-every`). The
  steps after the requests run on the
  last answer. A journey that mixes requests with a browser is refused (`model.journey-mixed`), and a `next` that reads
  a secret, a setting or a call through a parameter is `journey.secret`. A dry run refuses a journey by requests.
- A journey by requests keeps what it has done in the page topic (`journey` records, layout 1): a record after each
  request's answer, the hand-over with the last answer beside it, and `ended` once every listing of its steps has
  ended. A later run with the same values goes on after the last request done, or, after the hand-over, sends no
  request and runs the steps on the kept answer; so a job is made once. `restart when status n` in the journey starts
  it over once when the source refuses the first request a run goes on with, or, after the hand-over, the first
  request of its steps, such as a job that expired. The kept answer is its body and its manifest: its URLs as the
  stream keeps them (masked, a hop to another origin by its origin alone), status, type, duration and validators, no
  header sent and no other header of the answer; a `store` of it writes the manifest an undisturbed run writes.
- `data-collector-core/src/test/specs/extract-job-spec.dc` makes its extract job in a journey by requests
  (`next jobId`) and hands the id over to its feed, so a run stopped after the job was made goes on without making it again; its golden runs hold the
  journey's records, and a resumed run that sends one create.

**Logins that need a browser** ([journey])

- A `journey` opens a Chromium of its own behind the operator's egress proxy, goes to pages, types secrets, clicks and
  waits (for the person who approves, if there is one), and then collects from the page, or gives a login its session
  or its authorization code. dc never automates an approval such as BankID or a one-time code.

**Plug-ins, library use and tests** ([SDK])

- The test kit's `FeatureDocuments.assertWritten` holds the shape of a plug-in's reference in the plug-in's own build:
  it opens with `## An example`, a text in a `dc` block, and then `## Grammar`, and the grammar of a query language, a
  fetcher or a connector writes each word of its tables, as their column Written does, and no other
  (`FeatureDocuments.assertPage`, which core's `LanguageDocumentsTest` runs on dc's own references).
- Each folder under `data.collector.plugins.directory` (`/opt/dc/plugins` in the image) is a plug-in: query languages,
  fetchers, functions, request signers (`signed by`), processors, content stores, stores of host state and engine
  observers. `GET /language` lists the features a server has, with a JSON description of each for tools.
- A Java application can run dc without the server: `SpecificationReader`, `SpecificationCheck`, `Worker` and
  `DryRun`, with an optional check that refuses destinations of its own choosing. It reads a text in the language dc
  has, `SpecificationCheck.language()`, as the server does; the parser, the formatter, the reader and the printer take
  the language, and without one read the built-in features.
- A content store gives a topic's last message (`last`) and the messages between two message ids (`read`), each
  decrypted, as soon as the publish returns; `discarding` has none. `addPaginationDocument` takes a record dc writes
  under its own key, a page beside it under another, or both in one message ([content stores]).
- A plug-in reads a duration of its own configuration as dc reads its own, with `ConfigurationDuration` of the
  plug-in API's `io.descoped.dc.api.configuration`: one ISO-8601 value, a failure naming the key and never the value.
  The store of host state `postgres` reads `timeout` and `lease` with it.
- A test kit (`data-collector-testkit`) runs a specification against a scripted source on a host of the case's own
  (`SpecificationCase.open()`), or a simulator the test writes on the kit's `SimulatedSource` and `SourceHost`, and
  there is a contract test for each kind of plug-in, in the kit (`io.descoped.dc.testkit.contract`, and a connector's
  in `io.descoped.dc.testkit.connector`, each package in one artifact). The part of the
  kit that runs no specification, `data-collector-testkit-base`, depends on no engine: the simulated sources, the
  contracts, the documents of a plug-in's feature (`FeatureDocuments`), golden files and the golden file of a stream,
  a store that refuses a publish, the captured log (SLF4J and Log4j 2, java.util.logging and `System.Logger`) and the
  heap canary. A plug-in's tests use the plug-in API, the kit and their own code only. The kit's signatures name no
  type of core: a case gives a worker what a caller does with `parameter`, `header`, `topic`, `limit`, `readAhead`,
  `previous` and `processor`, `build` gives a `BuiltWorker` (its id and topic), `dryRun` a `TriedPage`, and an
  `Ending` its `RunStatus`; its module reads core without `transitive`. No class of the kit's jars gives out a type
  of core, whatever its visibility, so a test on the class path finds no worker to reach by reflection either: what
  dc's own tests reach of a case's worker is not in the jars. The kit's modules are not open: only the
  packages of the contracts are, for JUnit. The kit's sources are served by an HTTP/1.1 server of its own on
  loopback, so no HTTP server of a library is on a plug-in's test path. A scripted answer can carry a header twice
  (`header`), be no answer (`Answer.noAnswer()`), trickle in chunks (`chunked`) or be cut short in its body
  (`cutShortAfter`), and a `SourceExchange` streams a body (`stream`) or ends the connection (`abort`).
  SharePoint's tests run on the kit alone, against its own simulated tenant and Entra ID login, and its guide and
  reference are in its module (`docs/sharepoint.md`).
- The test kit is two named modules, `io.descoped.dc.testkit` and `io.descoped.dc.testkit.base`, and a plug-in's
  tests are a module of their own on the module path that requires it: they reach the plug-in through its `provides`
  (`PluginCheck.provider`), and a class of dc's engine does not compile in them. The template, `css`, `discarding` and
  `sharepoint` test so; `rawdata`, `browser` and `postgres` test package-private code and stay patched into their
  module, which Surefire lets reach the kit and the kit the API's loader, with no flag of their own. The Surefire
  `argLine` of a plug-in's tests is `--enable-preview --enable-native-access=io.descoped.safe` ([test kit]).
- `PluginCheck.assertLoads(module)` (the test kit) loads a plug-in under test as the server loads it from its folder,
  with the server's own loader (`PluginLoader`, which moved from the server to the API's internal package), and fails
  as the server would refuse it: a module that requires a module of dc but the API, provides nothing, gives a name
  another provider has or a feature named as one every server has, a processor dc cannot make, or a module of the JDK
  the image's runtime does not promise plug-ins (`PluginLoader.JDK_MODULES`, the one list, which a test holds the
  image's `jlink` to). Every plug-in of this repository and the template call it.
- `PluginBoundary.assertHeld(module)` (the test kit) holds, in a plug-in's own build, that it takes of dc the plug-in
  API, and in its tests the kit, alone: its classes and resources and its tests' (a class file's names, a text with
  dots, a `META-INF/services` file), the dependency tree the build resolved and the effective POM (a build plugin's
  dependencies, Surefire's `additionalClasspath*`, every profile, and an `argLine` or a compiler's argument that
  changes, gives or puts on a path a module of dc but the plug-in's own, Surefire's `JDK_JAVA_OPTIONS` and
  `JAVA_TOOL_OPTIONS` too), which the POM writes before the tests run; the API and the kit by the packages their
  descriptors export, and the libraries the tests run with by the same rule. A module without main code, whose
  module is its tests' (a module of tests alone, as a collector's can be), is held on its tests' classes. Every
  plug-in and the template call it; `SdkBoundaryTest` fails a plug-in that does not, or whose tests are not built
  since a source changed.
- What a plug-in's tests need of a login or a signer is in the test kit: `OAuthIssuer`, an OAuth 2.0 issuer a scripted
  source answers for (its metadata, the client credentials grant by client secret or `private_key_jwt`), which
  SharePoint's simulated Entra ID builds on; `TestKey`, a key made for the test whose PEM a case gives as a secret;
  and `SpecificationCase.secrets` takes a value of more than one line, such as a PEM key, through the provider
  `mounted`. A processor has a contract, `ProcessorContract`.
- `TestKitApiTest` and `TestKitBaseApiTest` hold every class of the kit's exported packages, with its supertypes,
  fields and nested types, to the types of the JDK, the plug-in API, core's embedding API, JUnit and the kit.
  `CapturedLog` holds a Log4j appender instead of being one, so no logging library's type is in the kit's API.
- The plug-ins of this repository are under `plugins/`, each in a folder of its kind and name:
  `plugins/content-store-discarding`, `content-store-rawdata`, `query-css`, `limits-postgres`, `fetcher-browser`,
  `connector-sharepoint`, `apidoc-odata` and `apidoc-openapi`. Their module names, artifact ids
  (`data-collector-<kind>-<name>`) and packages are the same; a build of one names its folder, as
  `./mvnw package -pl plugins/limits-postgres -am`.
- A plug-in template, `examples/plugin-template`: the query language `lines`, written as someone outside this
  repository writes a plug-in, on the published plug-in API, test kit and BOM alone, with its contract, its documents
  and a run of a text that uses it. CI builds it after the reactor, from a local repository of its own that holds the
  branch's artifacts and with no SNAPSHOT updates; [writing a plug-in] starts from it.
- A plug-in's feature has its documents written from its own tables, as dc's are: `ProvidedFeatures`
  (data-collector-dsl-model) makes the feature of a provider, `FeatureTables.fill` and `skeleton` write the tables of
  its Markdown document, and `TextMateGrammar.injection` its own TextMate grammar, `<name>.tmLanguage.json`, which an
  editor or Shiki adds beside `dc.tmLanguage.json`. A plug-in keeps these documents in its module's `docs`, and the
  test kit's `FeatureDocuments` holds them to its tables, writes every one that is missing in one run, and refuses a
  feature named as one every server has (`jq`, `xpath`, `regex`, `css`, `browser`, `dcFeatures()`): the references of `css 1`, `browser 1` and `sharepoint 1`
  are there now (a connector's through `ConnectorGrammarContract.documents()`),
  and `docs/language` and `dc.tmLanguage.json` hold dc's own features only. A fetcher's reference has a table of its
  options.
- The documentation site has a section Extension languages, beside The specification language: what an extension
  language is (`docs/extensions/README.md`), and the reference of each plug-in of `plugins/`, which the site shows
  from the plug-in's module at `/docs/extensions/<feature>/`, so a new plug-in's reference joins it with no change to
  dc's documents. A plug-in's reference starts with front matter (`title`, `description`): `FeatureTables.skeleton`
  writes it, and `FeatureDocuments` fails a reference without it.
- The documentation site has search (Pagefind: the built site's index, loaded when the search opens, with Cmd-K or
  `/`, and a filter by group), a section Collectors (each collector's README, and the deprecated ones in a group of
  their own, kept for reference since their sources answer only organisations given access), and a sidebar of flat
  lists, one for each group, in reading order.
- Every `dc` code block of the documentation is checked by a test (`DocsExamplesTest`): a whole specification reads,
  passes the check and is in the formatter's layout, a fragment parses where its first word stands, and a mistake
  gives exactly the codes its marker names.
- The repository is laid out so that each unit is read in one folder, and what units share is in the test kit and
  `simulators/` alone. `examples/` holds how to run and extend dc (the compose setups, the plug-in template and the
  embedding example); `examples/specs` is gone.
- A case of the test kit serves simulated sources for the origins each says it answers for (`SpecificationCase.serve`,
  with `SimulatedSource.origins()`), each on a host of the case's own that tells a request's source the origin it was
  sent to (`SourceExchange.origin()`), one instance for each test: an `OAuthIssuer`, the recorded answers of a real
  source (`RecordedSource`, a folder with a `recording.json`), a web site for a crawl (`SimulatedSite`), or a simulator
  of a product; an origin is served or mapped (`map`, `scripted`), never both. The kit's base also has a host with a
  capacity (`Capacity`) and the helpers of a simulator's documents (`Documents`), and `TestKey` makes certificates
  (`certified`, `issue`) and writes a key's certificate bundle (`bundle`). A case gives its workers a folder of
  certificate bundles (`certificates`), a clock (`clock`) and keys of configuration in bulk (`configure(map)`), and
  lifts its entry limit for the runs built after it (`noLimit()`); a tried page gives the mark of the page it would keep
  (`TriedPage.keptPage()`). `SpecificationTexts` holds the texts a module keeps as dc's own are: in the formatter's
  layout, printed back to the same model, and passing dc's check.
- The kit's `OAuthIssuer` is the one OAuth issuer of every test, dc's own too: one instance for each test, served by the
  case. Beside the client credentials grant it has, each on a test's word, the JWT bearer grant, refresh tokens
  (rotated, a family revoked when a used token comes again, also when two refreshes with one token come at once), the
  authorization code grant with pushed requests, PKCE and an ID token, DPoP with the issuer's nonce, `tls_client_auth`
  and certificate-bound tokens on a TLS endpoint of its own (the kit's loopback server speaks HTTPS with a client
  certificate), its keys at its `jwks_uri`, an issuer with a path, the audience, `typ`, `x5t#S256`, `client_id` and the
  algorithms it takes. A client secret goes by HTTP Basic, in the form only when the issuer says so (`secretInForm`);
  `audience(Audience)` replaces `tokenEndpointAudience()`; `refusals()` gives the descriptions of the refusals. A
  scripted source no longer dispatches an issuer's requests (`serves`, `answer`, `headers`): a case serves the issuer
  for its own origin.
- The simulators of closed sources that the tests of more than one module need are modules of their own under
  `simulators/`, on the test kit's base alone, served by a case for their origins, and not published:
  `MaskinportenIssuer` (`data-collector-simulator-maskinporten`), `EntraIssuer` (`-entra`, as strict as Microsoft
  documents it), `HelseIdIssuer` (`-helseid`) and `GraphTenant` (`-graph`, out of the SharePoint connector's tests,
  which no longer make a jar of their simulator). Core's tests make their certificates with `TestKey`.
  `data-collector-simulators` is gone.
- `PluginBoundary` knows dc's artifacts by their group, in a repository of Maven and in dc's reactor (the group of the
  POM beside what a module built, or its parent's), not by the name of a module's folder. A plug-in's tests may use
  dc's simulators (`io.descoped.dc.simulator.*`, `data-collector-simulator-*`), and a collector's tests, of the group
  `io.descoped.dc.collectors`, dc's plug-ins too; no build depends on the jar of a module's tests. `SdkBoundaryTest`
  reads `simulators/` and `collectors/`: a simulator requires of dc the kit's base and the API alone, and every
  collector is a named module that calls `PluginBoundary`.
- The examples that show what dc can do against made-up sources (`changed-records`, `extract-job`, `html-list`,
  `site-crawl`) are in `data-collector-core/src/test/specs`, which core's golden runs run and the language's tests
  read. `page-test.dc`, the text the server's tests run against the test server, is in the server's test resources:
  the server's jar no longer carries it, and its module opens no package of resources.
- Each collector ([collectors]) is a module of tests alone on the test kit (`collectors/<name>`, artifact
  `data-collector-collectors-<name>`, its tests the named module `io.descoped.dc.collectors.<name>.tests`), read in its
  one folder: its README, its `specs/`, its tests by feature, its recordings or its simulator (package `simulator`), its
  golden runs and its live tests. The collectors' POM gives them their group and that none is published, nothing else.
  Two are new: Brønnøysundregistrene's Enhetsregisteret (`collectors/brreg`: its three specifications, their golden runs
  against answers recorded from the register, the dry runs of a page, the pins of the updates feed's queries, the live
  tests and the host limiter's soak run) and Microsoft Graph (`collectors/graph`: the delta of a drive, its golden runs,
  and the draft of the same from Graph's metadata with the OData reader `odata`). MOVEit, Confluence Cloud, and FREG,
  Sirius, Toll TVINN and Altinn 3, kept as deprecated prior art, moved onto the kit: each simulator (`MoveItTransfer`,
  `SiriusSource`, `ClearanceFeed`, `Altinn3Platform`, `Folkeregisteret`, and Confluence's `AtlassianIssuer`,
  `ConfluenceGateway` and `ConfluenceFiles`) is a simulated source served by each case, the Maskinporten logins go to
  `simulators/maskinporten`, and the certificate bundles are made by `TestKey`. Toll TVINN's Java names are `tolltvinn`
  and `TollTvinn`, Altinn 3's `altinn3` and `Altinn3`, though Altinn 3's module is
  `io.descoped.dc.collectors.altinn.tests`, as javac's lint refuses a part of a module's name that ends in a digit.
  Confluence collects a site into one topic, in full and then by what changed since each listing's run before; its tests
  run on the simulator's clock, and its draft test finds the OpenAPI reader (`openapi`) as dc does
  (`PluginCheck.provider`).
- The golden runs of the collectors run on the module path, against sources served by the kit's host: their files now
  have the `User-Agent` `data-collector/*` and no `Connection: keep-alive`, and nothing else changed. Those of
  Enhetsregisteret and the drive's delta no longer assert core's compile of the queries (`CompiledRun`). A golden run
  that differs from its text's first run by a setting has a folder of its own, `<text>-<variant>` (FREG's extract
  from the last event, the drive's delta after its link expired, core's extract job from a change and resumed, and
  SharePoint's full, changed and resynced runs), as Sirius's runs for each event have. The soak run records the
  limiter through an engine observer its module provides, as a deployment adds one, and asserts that every request
  the run sent ended.
- The collectors' tests that needed access to the real source and were disabled are gone (`SimpleMoveItTest`,
  `MoveItDownloadTest`, and `MoveItDeleteTest` with `moveit-purge-spec.dc`; `SimpleSiriusFeedTest`,
  `SiriusWorkerTest`, and `ValidateSiriusDataTest` with its database of H2; `SimpleTvinnFeedTest` and
  `TvinnTestWorkerTest`; `SimpleAltinn3Test`, `AltinnProdWorkerTest` and `AltinnStagingWorkerTest`;
  `FregWorkerTest`, `FregKomplettUttrekkTest`, `FregBrsvKomplettUttrekkTest`, `FregSvalbardWithMaskinportenWorkerTest`,
  `SimpleFregKomplettUttrekkTest`, `SimpleFregMaskinportenTest`, `GoogleSecretManagerIntegrationTest`, and
  `GetFregXsdTest` with `MaskinportenAuth`), and so is the server's `PrintUlidToDateTimeTest`: the golden runs hold
  what the collectors' tests collected.
- `data-collector-samples` is gone. Its tests are `data-collector-integration-tests`, at the root (packages
  `io.descoped.dc.integration.<feature>`; not published): dc run on the class path with its plug-ins and the test
  providers installed from `META-INF/services`, and `SdkBoundaryTest`. Their query language is `rows 1.2`, so it no
  longer has the name of the template's `lines 1`, and they read a text with the kit's `SpecificationCase.read`. The
  embedding example is `examples/embedding` (module `io.descoped.dc.examples.embedding`), built as an application
  outside the repository is, as the plug-in template is: a POM with no parent, the BOM and `dc.version`, which
  `SdkBoundaryTest` holds to the reactor's, and a CI job of its own, `Embedding`.
- testutils is the harness of core's and the server's tests alone. The test server no longer serves 2.x's mock data
  (`/api/events`, `/api/large-array`, rendered with Freemarker, which is gone): core's and the server's tests read the
  same bytes from `EventFeed`, a source of the kit's kind on a host of its own, so `page-test`'s golden run keeps its
  lengths and hashes and lost only the `Connection: keep-alive` the test server's Undertow sent. dc's own tests serve
  their sources as the kit's cases do, each on a host of the test's own: core's `EngineCase` and the integration tests'
  `ConnectorCase` have a scripted source and a host each, the crawl tests lay out the kit's `SimulatedSite`, which
  testutils' `Sites` serves for every origin a test names, and the golden runs on recordings read the kit's
  `RecordedSource`. The test server serves dc's endpoints alone, one for every test class in a JVM, and its
  authenticator asks every request for its token. Gone from testutils: `Simulator` with its controller, the scripted
  issuer `OAuthProvider`, `HostedSource`, `SimulatedSources`, its own `SimulatedSource`, `SimulatedSite`,
  `RecordedSource` and `Documents`, the configuration profiles and overrides of a test method
  (`@ConfigurationProfile`, `@ConfigurationOverride`), and the Atom feed, the authorization page and what else no test
  read. Core opens one package to every module for its tests, `io.descoped.dc.core`, which holds their controllers;
  its `CaptureController` is gone.
- The plug-ins' packages and tests read as their modules do: the content stores' packages are
  `io.descoped.dc.content.discarding` and `io.descoped.dc.content.rawdata`, their modules' names (a logging
  configuration names its provider's class by them); a test that extends a contract of the kit is named
  `<subject>ContractTest`; the pins are `*PinsTest`; the syntax mistakes of data-collector-dsl are in its
  `src/test/resources/diagnostics`, held by `DiagnosticsTest`, as data-collector-dsl-model's diagnostics are. The
  made-up suites take their properties by their subject instead of `comparison.*`: `engine.seed`, `engine.case`,
  `engine.cases`, `engine.crawl`, `engine.crawls`, `engine.listing` and `engine.listings` (core's made-up
  specifications, crawls and listings), `limits.seed`, `limits.spending` and `limits.spendings` (the budgets), and
  `connector.seed`, `connector.walk` and `connector.walks` (the walks of `catalog 1`), the root POM's tiers among them.

**Operating**

- An operator UI (`ui/`, [operator UI]), built with React, TypeScript, Vite, Tailwind, shadcn/ui, TanStack Router and
  Query, and Monaco with Shiki's pure-JS TextMate engine (zero WebAssembly): served under `/ui/` behind an nginx
  reverse proxy (`data-collector-server/compose.ui.yaml`, started with `just up acme ui`, same origin, no CORS, strict
  CSP). An author writes a specification step by step from how the source gives its data (pages of an API, one
  answer with a list, one large file, a web site, a job or a login, or an API document to draft from), each step
  checked against a real answer: the workbench fetches one answer of a function (`POST /specifications/probe`), lets
  the author choose the entries, their key and the next page in it, tries the page on it (a dry run) and starts a
  task. Specifications are kept on the server, listed, read and run. Content shows what a topic holds, a position at
  a time, while a task runs and after it. Tasks, Hosts and Server (with the integrity check and recovery) are for
  operating. Kept at version `0.0.0`, checked and tested by `.github/workflows/ui.yml` and not published.
- An optional AI assistant beside the operator UI (`ui/ai-assistant`, a Node sidecar on `@descoped/llm-client`,
  `data-collector-server/compose.ai.yaml`, started with `just up acme ui ai`): it writes and corrects a specification
  in the workbench, each text checked by the server, formats, drafts from an uploaded API document and tries pages.
  The keys of the model's vendor stay in the sidecar, every request to it is checked with the server's token, and it
  sends nothing to a source by itself: a task and a fetch of one answer are proposals the operator confirms.

- A plug-in for Claude Code, `dc`, with a marketplace of this repository (`.claude-plugin/marketplace.json`,
  `claude-plugin/dc`): the skills `dc:start` (dc and its browser in Docker with compose, beside the Acme stand-in or with
  PostgreSQL), `dc:specify` (compose, check and try a specification with the grammar of every feature at hand), `dc:run`
  (run a task, read how it ended and what it stored) and `dc:operate` (configuration, secrets and their bindings, limits,
  health, the integrity check). Its documents, compose files and examples are copies of this repository's, made by
  `claude-plugin/sync.py` and checked by the workflow `plugin.yml`.

- The rawdata provider `s3` (Amazon S3 and compatible stores), beside `filesystem`, `gcs` and `postgres`.
- Secrets come from `mounted` files, Google Secret Manager, AWS Secrets Manager or a local file (`safe-configuration`).
- `data.collector.http.contact` puts your address in dc's `User-Agent`. Set it for any crawl.
- `data.collector.http.host-mapping` sends the requests for an origin somewhere else, for tests and staging.
- New metrics for workers, retries, pages, entries and each host's limits. `/health` shows the host limiter and its
  store.

### Changed

**Platform and image** ([administration])

- The image ships every plug-in of `plugins/`, as runtime dependencies of the server on its module path: the content
  store `discarding`, the store of host state `postgres`, the connector `sharepoint 1` and the OData and OpenAPI readers
  (`odata`, `openapi`) (with Jackson's YAML module and SnakeYAML) join `rawdata`, `css` and `browser`. Nothing is
  mounted to draft from an API document, and `GET /language` lists `sharepoint 1`. `rawdata` is still the content store
  and `local` the store of host state until an operator names another (`data.collector.content.store`,
  `data.collector.limits.store`). `/opt/dc/plugins` stays, empty, for the plug-ins of others, and a plug-in there cannot
  take the name of one the image ships.
- secrets-client is 3.3.0 and encryption-util 4.0.1. Both are built on safe-buffers 0.3.0, the guarded memory and
  OpenSSL they share, which the BOM manages, so an application and a plug-in's tests get the version dc runs with. dc
  uses none of what safe-buffers 0.2.0 and 0.3.0 changed; a TLS connection of the Google and AWS secret stores now also
  offers the post-quantum SecP384r1MLKEM1024 where the platform's OpenSSL has it.
  A `rawdata` store with content encryption now checks at startup that the platform's OpenSSL has the random generator
  and AES-256-GCM, and stops with the reason when it has not, where it failed at the first write.
- The image's `wildfly-common` is 2.0.1, the version Undertow manages and `jboss-threads` requires as the module
  `org.wildfly.common`, in place of 1.5.4, which has no module name.
- The model of a specification is split by feature: `io.descoped.dc.api.model` holds the root, and `model.api`,
  `model.crawl`, `model.journey` and `model.auth` the records of each feature.
- The code of the language is split by feature too. `data-collector-dsl` (the parser, the formatter and the syntax
  records) and `data-collector-dsl-model` (the reader and the printer) have a package for each of `api`, `crawl`,
  `journey` and `auth`, and the engine has a `journey` package. What the features of a module share is in a `core`
  package that is not exported. No behaviour changes.
- The content stores `rawdata` and `discarding` export nothing and require their libraries plainly, as every other
  plug-in: dc finds them as providers.

- Java 27 (2.x ran on Java 17). Whoever starts the jars with their own `java` must give it `--enable-preview`, and
  `--enable-native-access=io.descoped.safe` where secrets are used.
- The server image `descoped/data-collector`, for `linux/amd64` and `linux/arm64`, comes as regular (with a shell),
  distroless and debug, signed with cosign, with an SBOM and the build's provenance. It runs as uid 10001, the server
  cannot write in `/opt/dc`, and what it writes goes to `/var/lib/dc` and `/rawdata`.
- JVM options and system properties, proxies included, are given in `JAVA_TOOL_OPTIONS`. JMX is off.
- The secrets client and the content store lock memory, so a container may need a higher limit
  (`--ulimit memlock=...`), or `safe.memory.lock=preferred` under the prefix of the secrets
  (`data.collector.content.rawdata.encryption.safe.memory.lock`, for example).
- A release is the image on Docker Hub and the jars on `https://maven.descoped.io/releases/`, never on Maven Central.
  The tag is `v4.0.0`. The jars, `io.descoped.dc` (the BOM `data-collector-bom`, the plug-in API, the language and its
  model, the engine, the test kit, the plug-ins, the server and what they need, [sdk]), are released there with their
  sources, so a build that depends on dc adds that repository; between releases they are SNAPSHOTs at
  `https://maven.descoped.io/`. One run of the release workflow deploys the jars, then pushes and signs the images,
  then makes the GitHub release ([releasing]).
- All modules are in one repository with one version.
- A `justfile` at the root replaces the `Makefile` and the scripts of the server and the examples: `just up` builds the
  image from the checkout and starts it with a browser for crawls, the topics written as Avro files to
  `data-collector-server/local/rawdata` and the token made in `local/secrets`; `just up postgres encrypted metrics gcs
  s3` adds a setup of its own each (PostgreSQL 18 with Adminer, encrypted content, Prometheus and Grafana, buckets);
  `just run`, `just tasks` and `just health` talk to the server, `just check` checks specification files, and
  `just dev` runs the server without Docker ([administration]).
- `just up acme` starts a stand-in for the made-up Acme beside dc (`examples/compose/acme`, nginx with its JavaScript
  module): its API at `https://api.example.com` (orders, customers, an export job, reports that answer `429` and
  partners that answer `451`), its web site at `https://www.example.com` (robots.txt, a sitemap, a redirect, a
  `noindex` page) and its OAuth issuer at `https://login.example.com`, with a specification of each mode and login
  beside it. Every example of the guides runs against it, with the output it gave; no guide names a real source.
- The user documentation is rewritten to one standard, simple first: What dc can do (every capability, each with a
  link), Key concepts with the collection modes first, Getting started, a guide for each mode (Collecting from an
  API, Crawling a site, Walking a journey, Collecting with a connector), Logins, Being gentle with hosts (the host
  limiter in one place), Drafting from an API document, Running dc, Security, Configuration and The REST API.
- The configuration is read once, at startup. `io.descoped.dc` logs at `INFO`.

**Requests**

- Where the text sets none, dc sends `User-Agent: data-collector/<version>`, an `Accept` that fits what reads the
  answer, and `Accept-Encoding: gzip, deflate` ([headers]). It never poses as a browser.
- dc follows redirects itself, at most 10, each hop under the same rules as a request. It never follows one from
  `https` to `http`.
- A busy source (`429`, `503`) is waited for: by its `Retry-After` (one over 5 minutes fails the request), or with a
  growing random pause. Retries are also held to a budget for each host.
- Bodies are decompressed, and have a most: 256 MiB for one held or stored whole, 8 GiB for a file split into items,
  1 MiB for a login's answer. A query refuses a binary document.
- A name with no value stops the step; it is never sent or stored as the text `null`.
- On a shared store of host state, an instance that gets work no longer waits up to a lease period for units that the
  busy instance holds: each live lease is owed a floor of every budget (a burst, or an equal part of what is left
  among the leases and one that may join, whichever is less), and a grant leaves the floors of the others, and of one
  more instance that may join, free. A budget too small for a floor for each instance is granted as before ([instances]).

**The stream**

- Topics are stored by rawdata-client 3: message ids are UUIDv7, a position is at most 2,000 bytes and a publish call
  at most 256 MiB by default, and one process writes a topic (a second writer makes the first one fail).
- rawdata-client is 3.2.2, every module of it. With `filesystem`, `gcs` and `s3`, a
  topic's writer that failed on its local disk (a full or failed disk under `local-temp-folder`, or an `Error`) is
  replaced by the topic's next producer, which first uploads, in order, the windows the failed writer left on disk.
  The `rawdata` content store closes and forgets a topic's producer as soon as a write of it fails, so the topic's next
  write gets a new producer; the producers of other topics are not touched.
- With `filesystem`, `gcs` and `s3`, `local-temp-folder` must be on durable storage, or a crash silently loses what
  was not yet uploaded ([storage]).
- The manifest of a stored response tells its kind, size and SHA-256, and where redirects ended.
- Encrypted content is in encryption-util 4's format 3 (XAES-256-GCM), which no earlier version reads. The keys are
  random 256-bit keys, not a password and a salt: `data.collector.content.rawdata.encryption.keys` names their secrets, newest first, so a key
  can be changed. Each ciphertext names its key and is bound to its topic, position and content name
  ([encryption]).

- The topic name rule and the limits of a publish are each content store's own, so that a store for another backend
  brings its backend's rules: `ContentStore` has `isTopic` and `requireTopic` (`ContentTopics` is gone), and
  `ContentStoreLimits` holds no number, key or default, only the split of a publish into writes and its refusal. The
  `rawdata` store reads its rules from rawdata-client and no longer copies them (it counts a message with
  `RawdataLimits.size`), and so does the `discarding` store, which behaves as `rawdata` does. The server's own rule for
  what reaches a path (the name of an index directory, a dump or a copy) is `SequenceDbHelper.isDirectoryName`.
  `Worker.topic` takes the store whose rule decides, and `ContentStoreContract` has hooks for the rules of a backend.

**The server** ([REST API])

- One task per topic: a second one is answered `409`. So is an integrity check or recovery of a topic the other is
  working on.
- The body of a specification is at most 16 MiB (`data.collector.server.max-body-bytes`). An unknown path is `404`.
- Without `data.collector.certs.directory` no certificate bundles are looked for.
- A certificate bundle's `secret.passphrase` is needed only for an encrypted key.
- A certificate bundle's certificate file may hold its issuers' certificates too, in any order: dc shows the server the
  key's own certificate and then its issuers', and refuses a bundle whose file has no certificate of its key.
- JVM and process metrics have the names of Prometheus client_java 1.x (`jvm_memory_used_bytes`, `jvm_runtime_info`).
  dc's client and content store metrics keep their names.
- server-base's `CORSHandler` takes what it allows (origins, credentials, the preflight status, max age, methods and
  headers) as one `CorsPolicy`, whose `CorsPolicy.of(origins)` gives the defaults.
- The content store modules are named for what they are: `data-collector-content-store-rawdata` and
  `data-collector-content-store-discarding` (the words `connector` and `content-stream` left their
  names). The provider names `rawdata` and `discarding` and the JPMS module names are unchanged.
- The configuration key that chooses the content store is `data.collector.content.store`; its value is still the name of the provider
  (`rawdata` or `discarding`), and the log line of the rawdata store reads "Content store: rawdata".
- `/health` shows a worker's HTTP timeouts as the ISO-8601 durations they are configured with:
  `http-connect-timeout` and `http-request-timeout` in `request-info` (`"PT20S"`, `"PT15S"`), where it showed
  `http-client-timeout-seconds` and `http-request-timeout-seconds` in whole seconds. The event of a run's start
  carries them as durations too (`RunEvent.Settings.connectTimeout()` and `.requestTimeout()`).

**Public names**, fixed before the first release

- The base of dc's failures of a run, `io.descoped.dc.api.error.ExecutionException`, is `RunFailedException`, so it no
  longer has the name of `java.util.concurrent.ExecutionException` and goes with `FetchFailedException` and
  `WalkFailedException`. `QueryException` and every failure of the engine extend it.
- The engine observers' event of a function, `NodeEvent(workerId, type, id)`, is `FunctionEvent(workerId, kind,
  function)`, the words of the model.
- The model's step `store`, `io.descoped.dc.api.model.api.Store`, is `StoreStep`, beside `ProcessStep`: "store" names
  the content store and the store of host state elsewhere.
- The places in the text of a model's parts are `TextPlaces` and `TextPlace` (were `SourceMap` and `SourcePlace`),
  given by `ReadResult.places()` (was `sourceMap()`): the source is the API dc collects from. A diagnostic's place in
  a file is `Diagnostic.Place`, its component `place` (was `Diagnostic.Origin` and `origin`, whose name hid
  `io.descoped.dc.api.plan.Origin`, the origin of a URL, in the same package); `TextPlace.place()` gives it.
- The services that make a content store and a store of host state are `ContentStoreProvider` and
  `HostStateStoreProvider` (were `ContentStoreInitializer` and `HostStateStoreInitializer`, the word of
  rawdata-client), as every other service of the plug-in API is a provider; their methods are unchanged. A plug-in
  registers them in `META-INF/services/io.descoped.dc.api.content.ContentStoreProvider` and
  `io.descoped.dc.api.limits.HostStateStoreProvider`. dc's own are `RawdataContentStoreProvider`,
  `DiscardingContentStoreProvider` and `PostgresHostStateStoreProvider`.
- The `browser` fetcher's module and package are `io.descoped.dc.fetch.browser` (were `io.descoped.dc.fetcher.browser`),
  under the API package of its kind as every other plug-in's are; its logger names follow. Its folder and artifact,
  `data-collector-fetcher-browser`, are unchanged.
- server-base's module is `io.descoped.dc.server.base` (was `io.descoped.dc.application`), as every other module is
  named for its artifact; its packages are `io.descoped.dc.server.base` (was `…application.server`) and
  `.spi`, `.controller`, `.health`, `.metrics` and `.security` under it. The services files of the server's
  components, services, controllers and authenticators are named for `io.descoped.dc.server.base.spi`, and `/health`
  lists the module by its new name.
- The server's export of a topic to files is `TopicDumpService` (was `RawdataFileSystemService`), configured by
  `data.collector.dump.enabled`, `.directory` and `.topic` (were `data.collector.rawdata.dump.*`): it reads any
  content store. The server checks topic names with the API's `ContentTopics` and no longer requires
  rawdata-client's API; the rawdata providers stay in the image.
- Every configuration key dc reads starts with `data.collector.`; the rawdata client's own keys keep the library's
  names. `http.host` and `http.port` are `data.collector.server.host` and `.port`; `http.max-body-bytes` is
  `data.collector.server.max-body-bytes` (beside the client's `data.collector.http.max-body-bytes`);
  `http.authentication.*` is `data.collector.server.authentication.*`; `http.cors.allow.*` is
  `data.collector.server.cors.allow.*`, its `header` now `headers`; `content.store` is `data.collector.content.store`;
  a `setting 'name'` reads `data.collector.settings.name` (was `spec.name`, the start of the codes of conformance too);
  `prometheus.defaultExports.disabled` is `data.collector.metrics.jvm.disabled`; and `rawdata.encryption.*` is
  `data.collector.content.rawdata.encryption.*`. The environment variables follow (`DC_data.collector.server.port`).
  The server's defaults no longer set the unread `file.system.provider.directory` nor the `postgres` provider's
  `postgres.driver.*`. A test holds that every key the shipped modules read is under `data.collector.` or the
  library's, and CI's image job checks that what each image stores is encrypted.
- Every key of dc has one form ([configuration]): lower case words joined by `-`, a duration one
  ISO-8601 value under a key that names no unit, a size in bytes under a key that says `bytes`, and a folder under a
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

  Every duration is read the one way (`ConfigurationDuration`), so a value that is not one is refused with the key's
  name and never its value. `data.collector.lmdb.max-bytes` is a 64-bit number, so a database may be 2 GiB or more,
  and `data.collector.integrity-check.timeout` is checked when the server starts. `ConfigurationKeysTest` fails on a
  key of dc with an upper case letter or a unit of time in its name.
- The recovery's content store is opened beside the first with `ContentStoreProvider.openBeside(name, "recovery",
  configuration)`, and a provider gives such a store apart what two of its stores may not share
  (`initializeBeside`, by default `initialize`): `rawdata` buffers its writes in `local-temp-folder` with `-recovery`
  after it, as before, and the server no longer knows that key.
- The BOM manages the SDK's modules only: it no longer manages `data-collector-server-base`, which is the server's,
  nor `data-collector-testutils`, the harness of dc's own tests.

### Removed

- Specifications as JSON or YAML, and the Java builders and nodes. A specification is its text.
- Expressions (JEXL) and what came with them: `ENV`, `cast`, `convert` and `contentStream`.
- `paginate`, replaced by `feed`; the JWT identity and signed bodies, replaced by an `oauth` login.
- Loading a processor by class name from a specification: a `process` step names a registered processor.
- The metrics agent (ByteBuddy). The engine reports to engine observers itself.
- The image's `JAVA_OPTS`, `PROXY_*` and `ENABLE_JMX_REMOTE_DEBUGGING` variables and `/run.sh`.
- Keys and salts written in the configuration, and Google service account key files for Secret Manager.
- The Kafka examples: rawdata-client 3 has no Kafka provider.
- PKCS#12 certificate bundles (`archive.certificate`, `data.collector.sslBundle.type` and `.archiveCertificate`): Java's
  key store would hold their key on the heap, and their usual protection is outdated. A `.p12` is converted once with
  OpenSSL into its key and chain in PEM ([certificates]).

### Fixed

- A `previous` setting of 95 to 100 characters is refused when the task starts, as a topic of that length is: the earlier crawl's page topic, six characters longer, is read too and is not a topic name, so the recrawl used to fail after it was accepted.
- The failure of a plug-in's fetcher, browser session or connector walk reaches `GET /health` (`failure-cause`) and
  the server's log by its class, and by the reason of a `FetchFailedException` or a `WalkFailedException`, as the
  plug-in API says. It carried the message of every cause, which may hold a URL's query, a value or a part of a
  document.
- A connector's `Ask.head` is signed and proven as the `HEAD` it is: a signer's `SignedRequest.method()` and a DPoP
  proof's `htm` said `GET`, so a signed source or a `bind dpop` resource refused every one. A `HEAD` answer is not read
  for its size either, so `blocked when body under` no longer blocks the host on a `200` with no body.
- A worker with a certificate bundle, and an `oauth` login that proves its client by `tls_client_auth`, offer TLS 1.3
  as well as TLS 1.2; the bundle's context offered TLS 1.2 only, so a source or issuer that takes TLS 1.3 only failed
  every handshake.
- The address guard refuses the IPv6 metadata addresses of Google Cloud (`fd20:ce::254`) and Oracle Cloud
  (`fd00:c1::a9fe:a9fe`) for a host the text writes too, as it refuses `169.254.169.254`.
- The store of host state `postgres` no longer fails an update (SQL state 24000) when another instance deletes the key's
  row while it waits for the row's lock: a run waiting for a refresh token's renewal lock failed with "cannot renew its
  token" when the holder gave the lock back at that moment, and a host fell to the safe share after an operator's
  `DELETE /limits/<host>`.
- A document stored under the content key `manifest.json` is refused (a `store` whose key is that, an item named so)
  and fails the run: before, the manifest dc writes under that key replaced the document in both content stores, and
  the position was published without it and with no error.
- `PUT /tasks` answers 400 for a topic of 95 to 100 characters: before, it started the task and every run of it failed,
  because its page topic (the topic and `-pages`) is not a topic name. A task's topic has at most 94 characters.
- An integrity check that fails ends `FAILED` and its topic can be checked again: before, it ended `CLOSED` with the
  counts of what it had indexed, or stayed `RUNNING` until the server restarted (the index's database full).
- The integrity check indexes every position a store takes, up to 2000 bytes: before, a topic with a position over 493
  bytes could not be checked.
- The summaries of an integrity check, a recovery and a worker's `/health` no longer fail under a language that writes
  a decimal comma (`nb_NO`, `de_DE`), which failed every check with a `NumberFormatException`.
- The operations guide no longer tells an operator to recover a connector's topic: a connector may write a position
  again in a later pass, and recovery would cut the topic at the first repeat.
- A task is refused (409) on a topic that an integrity check or a recovery holds, and a check or a recovery on a topic
  that a running task writes or compares with: before, the task could write to a recovery's target beside it, or a
  recrawl could close the consumer a check reads the topic with.
- The test kit's simulated sources answer at once on Linux: an answer's head and body went out as two small
  writes, and the second waited for the client's delayed ACK, 40 ms, which the host limiter took for a slow host.
- A feed that a list calls after its items, read ahead, no longer fails the run when its first page is complete while
  an entry of the list still runs: the page's record is kept in its place once the list's entries before it are done.
- The stream no longer loses or repeats entries when a run is stopped or fails and is resumed: a page is kept only when
  all of it is published, nothing is published after a refused publish, and a resumed run writes no committed position
  again.
- A later run no longer writes again the positions of a list before a feed, of the first of two feeds, or of the page
  it resumes at after another listing, and no longer writes again the batches of an extract job whose start gives a new
  job id; and an entry a feed's last page gains after a list was listed again is no longer lost. These were odd
  behaviours of the engine.
- Stopping a task, or the server, ends everything the run does. A failure cancels the requests in flight.
- The server no longer hangs on a machine with one or two processors, with a read-ahead of 0, or on an entry that
  stores nothing.
- Temporary files of large downloads are deleted, and a worker closes what it opened.
- A response refused on every attempt fails the run, under `retry while` too, and the failure says why.
- Splitting a large XML body into items (`xml-items`) works.
- The fetcher `browser` closes its connection to Lightpanda with the WebSocket's handshake and gives the slot back
  once Lightpanda has answered, or a second after. It aborted the connection and gave the slot back at once, before
  Lightpanda had freed its place, so the next page could find a Lightpanda started with `--cdp-max-connections` of the
  same number still full, and fail.
- A SharePoint site may have any number of drives and lists. The hash of each one's record is kept in its own part of
  the walk's state, no longer in its site's part, which more than about 700 of them together made larger than the
  64 KiB dc allows a part, so the run failed.
- `data.collector.http.retry-wait` is the pause between attempts.
- A specification is read as UTF-8.
- Integrity check and recovery: a check runs to the topic's last message, takes long positions and is read after a
  restart; a failed recovery says `FAILED`.
- Before the first integrity check, `GET /check-integrity` and `GET /recovery` list nothing (they answered `500` and
  `400`).
- An integrity check's `since` and `averageCheckedPositionsPerSecond` are measured to its end once it ended. They
  were measured to the moment the summary was read, so a check's rate fell each time it was read, and a check shorter
  than a second had none.
- The `content-stream` section of a task in `/health` counts what that task wrote. It showed the content store's own
  counts, which add up every task since the server started, so three tasks of 2858 entries each said 2858, 5716 and
  9526. What only the store knows, how much it holds unpublished, the buffers of a publish and how long buffering
  took, left the section. An engine observer's `ContentEvent` carries the size of what is written.
- A task on an encrypted topic, sent to a server without the topic's key, fails saying that the page topic's last
  record cannot be read as dc wrote it. It failed as well, but said the topic was of another layout of dc and to give
  the run a new topic, which would have put a topic in clear beside the encrypted one.
- A store of host state `local` that LMDB cannot read, as a damaged disk leaves it, stops the start saying which
  directory it is and what removing it costs, no longer with LMDB's exception alone.
- A full disk under `/rawdata` no longer needs a restart of the server. Every new task on the topic failed with `The
  writer of topic … failed` until the server was restarted, since the rawdata client kept the topic's failed writer.
  Now a new task on the topic goes on once there is room, after its last complete page, and while the disk is still
  full it fails the same way ([administration]).
- A pass that replaces one an earlier run did not end, such as a journey's after it started over at a job that was
  gone, no longer writes again what that pass wrote while another reader of the topic in the server, such as its dump
  to files, reads it. Every consumer of a topic shared one, so the dump took some of the messages the run read back
  and the run wrote them again (#313). `ContentStream.consumer` gives a consumer of its own on each call, which its
  caller closes; `ContentStream.closeAndRemoveConsumer` is gone.
- The server's files of a topic (`data.collector.dump.*`) keep every message when a run or an integrity check reads
  that topic back. The read closed the consumer it shared with the files, and the files missed every message after it
  until the server restarted (#314); a check of the topic counted no position and ended `CLOSED`.
- A later run no longer stalls when the server writes its page topic as files. Its read of the page topic waited on
  the consumer the files had read to the end, and the run sent no request (#315).
- A listing that goes on in its pass skips what the topic holds after its own last record, read back from the topic.
  It guessed its open entry from the topic's last message, which could be another listing's: a run stopped twice in
  the same page of a feed after a list wrote that page's entries twice, a feed whose page calls a list wrote its page
  again after a stop in that list, and a list stopped before its first entry skipped its entries up to the position
  the listing before it ended at, so they were lost. An entry the source puts on the open page before those a run
  wrote is now written; it was lost (an odd behaviour, *Entry before the mark*).
- A pass that replaces one that replaced another, such as a job created again by two runs stopped in a row, skips
  what both wrote. It skipped only what the pass it replaced wrote, so the first run's entries were written twice.
- A pass from a carried time with an overlap that a run stopped in still skips, when it goes on, what the pass before
  it listed. It wrote those positions again.
- A feed whose start is a request and whose pass starts from a carried parameter starts over at a refused start with
  a status of its `restart when status` line. The refusal failed this run and every later one.
- The page topic is opened before every run and closed after it, as the topic is. A run of a list, a connector or a
  journey by requests, after a process that died uncleanly, failed for good or resumed from an older state.
- `json-items` fails the step at an element of the array that is no object, with its index and kind. It ended the
  items there, as if the array did, and the listing ended as complete.
- A connector's walk resumed under the task's limit counts only the places it writes. The places an earlier run of
  the pass wrote, asked for again, counted too, so a walk whose batch held more than the limit never got past it.
- A pass of a connector stopped after its last checkpoint and before its end no longer writes again the places its
  walk asked for after its last commit.
- A recovery stops after the duplicate position that sorts last in the index too. It missed it, so the target held
  that position twice, or the recovery failed when it was the only one.
- A recovery refuses a target topic that is its source (`400`) or that holds messages (`409`). Run again into the
  same target after a stop, it put every position it had copied there twice.
- SharePoint's `site-permissions items` commits the records of each bucket of gone items with the bucket. More than
  10,000 gone from one list in a pass failed every run with `connector.batch`.
- A fetcher named `http`, which is dc's own, is refused where the kit builds its feature (`PluginCheck.assertLoads`,
  `FeatureDocuments`) as the server refuses it at start. A plug-in's tests passed it before, and the server would not
  start.
- `FetcherContract` reads the requests of a fetcher's own, and whether each was answered, when its fetch returns,
  not after the fetcher is closed. A fetcher that gave a place back only at its close passed, and held places at the
  hosts of a page's scripts and styles after the page was done.
- `ContentStoreContract` reads a reopened store through the calls a resumed run makes (the last message of a topic and
  of its page topic, and the page topic read to a position), where the store keeps its last positions. A store whose
  `last` or `read` forgot what an earlier store wrote passed, and a restart then published positions again.
- The test kit's `Capacity.burst(count, span, header)` challenges more than `count` requests within a `span` longer
  than a second, as its Javadoc says. It kept the starts of only the last second, so spread-out requests were never
  challenged.
- `FetcherContract` holds `FetcherContext.maxBodyBytes()` (`thatABodyOverTheMostIsRefused`): a fetcher that reads a body
  over the most must throw a `BodyTooLargeException`. A fetcher that read the body whole passed, and held an answer of
  any size in the server's heap before dc refused it. The test fetchers `files` and `scripted` stop at the most.
- A string that writes an escaped `${` before a `{` (`"\${{ x }}"`), or a quoted argument of a call or a signer that
  holds `${{`, is refused with `model.escaped-placeholder` or `model.not-plain-text` at its place. It threw, so
  `POST /specifications/validate` and `PUT /tasks` answered 500 and the check command stopped with no place.
- A second `restart` line in a feed is refused with `syntax.repeated`. It read without a diagnostic and dropped its
  statuses, so a pass the source refused with one of them was not started over.
- The tables of `restart` (feed and journey) and of the `next` of a login's and a journey's request, and so
  `docs/language` and `GET /language`, give the syntax the grammar reads: `restart when status n { , n }` takes one
  status or more, and `next` may add or take a number (`+ n`, `- n`).
- A draft whose API document has a no-break space, a thin space or another character that does not show in an
  enumerated value, a name or a path is printed, with the character written as its code (`U+00A0`) in the comments.
  It failed with `print.note-line` and the draft command ended with status 3 and no text.
- A draft no longer names a parameter `key`, `limit`, `read-ahead`, `debug` or `previous`, nor after the paging value
  (`link`, `page`, `offset`) of a feed it drafted: a path parameter such as `{key}`, or a security scheme named `key`,
  is renamed with a `draft.renamed` warning. The draft failed its own check with `check.reserved-name` or
  `check.name-taken`.
- The `odata` reader lists no entity set whose name does not show (a line break, an escape sequence in an XML 1.1
  document, a direction mark), as the `openapi` reader lists no such path. The draft command printed such a name to the
  terminal as it was, and a line break in it listed a resource the document does not have. The contract of a reader of
  API documents holds the list of resources to the same rule as the outline.
- A crawl keeps the `crawl-delay` of a site's robots.txt: the host limiter ignored it and started requests at the
  crawl's default spacing, or at once.
- A request a fetcher makes of its own, under its page's place, starts as soon as a renewal of the lease on a host's
  units ends, a block or a hold is cleared or a share changes. It waited out its whole time and was refused.
- An outage of a shared store of host state no longer raises a server whose share of a host was nothing to one request
  at once. With more servers than a host's `at most n at once`, the servers together sent more than the cap while the
  store could not be reached.
- The documents of the units a server gets on a shared store no longer say that a busy server holds most of the budget
  or that `store.unallotted` is what a renewal may grant: the allotments of all servers together are at most two lease
  periods of the budget's rate and a burst.
- A budget one server's text declares now holds for the tasks of the other servers on the same shared store: of two
  texts that declare the same window, the lower budget holds for both, and a window only one of them declares holds for
  both. Each took only its own budget, so the host received the highest one. `Allotment` has a new component `units`,
  which the form and the contract keep.
- A host's spent budget units are no longer forgotten while their window lasts. With `data.collector.limits.forget`
  under 12 hours, a host idle for twice that time started the next run with nothing spent, and a daily budget could be
  spent again in the same window. A store keeps a state until the later of its block, its hold and its last spent
  units' window has ended (`StoredHost.keptUntil()`).
- The fetcher `browser` gives a sub-request's place at the host limiter back when the fetch is interrupted while the
  answer's body is read for its cost line. The place stayed taken, so a host kept one place less for good.
- A run that a host's block or a spent budget ended fails with a `RunFailedException` among its causes, as the
  embedding guide says every failure of a run does. The class it failed with, in a package core does not export,
  extended `RuntimeException`, so an application that looked for `RunFailedException` found none.
- Each `build()` of a `WorkerBuilder` makes the worker's services anew. Workers built from one builder shared one
  registry: each closed the secrets client of the last worker built, never necessarily its own, and a second model
  was built with the certificate bundle the first one named.
- A crawl whose login fails part way through fails the run with the login's own message. It wrote `failed` for each
  entry the login failed at, up to the tenth in a row, and a resume kept those records, so their pages never reached
  the topic.
- A resumed crawl no longer fetches the entries of its frontier that `robots.txt` now disallows. Each run reads the
  file anew and held only new links, sitemap entries and redirects to it, so the rest of a crawl was fetched from a
  site that had since disallowed it. Such an entry is one message with the new outcome `disallowed`, with no request.
- A crawl beside its browser journey is checked as any crawl is. Its `fetch with` beside its login
  (`fetch.credentials`), a `follow links in` region that does not compile and a name nothing sets passed the check
  and the worker, and the run failed at the first page, after the person had logged in.
- A list or a feed resumed under the task's `limit` counts only the entries it writes. The entries an earlier run
  wrote, which it skips, counted too, so a run under the limit of the run before it wrote nothing, and so did every
  run after it.

### Security

- **Every endpoint requires authentication**, `/ping`, `/health` and `/metrics` included. With the default `bearer`,
  the server does not start without its token: a secret of at least 32 bytes, named by
  `data.collector.server.authentication.bearer.secret` and read with the secrets client, never a value of the configuration ([token]).
  CORS is off unless `data.collector.server.cors.allow.origin` is set.
- The example setups in `examples/` publish their ports on `127.0.0.1` only.
- **A specification runs no code** beyond its queries, and the functions and plug-ins the deployment installs. It
  reads no configuration outside `data.collector.settings.`.
- **Credentials go only where they are for** ([credentials]). The source's headers go to the source's origin; a
  login's to that origin and those it lists with `for`. The operator binds each secret and signing key to origins
  (`data.collector.credentials.<name>.origins`) and each `oauth` credential to issuers
  (`data.collector.credentials.<name>.issuers`). A run that names an unbound one is refused before anything is sent,
  and a request to another origin fails before it is sent.
- **Private addresses are guarded** ([guard]): dc refuses loopback, private, link-local, shared and cloud metadata
  addresses for hosts the text does not write itself, such as a link from an answer or a redirect. Metadata services
  are always refused. The operator can allow addresses (`data.collector.http.allowed-addresses`). The guard does not
  stop DNS rebinding; use network rules where that matters.
- **A fetcher plug-in gets no login.** A request through one with a login, a signer or a secret header is refused.
- **A journey runs only** to the origins listed in `data.collector.journey.allowed-origins`, with an egress proxy, and,
  when it types a secret or logs in, to an encrypted topic.
- **TLS chains are verified.** A server outside the JDK's trust store is trusted through the bundle's trust anchors.
- **Encryption fails closed.** Once any `data.collector.content.rawdata.encryption.*` key is set, the server does not start without a working
  secrets provider and keys of 32 bytes. `data.collector.content.rawdata.encryption.keys` names secrets; it never holds them. The keys stay
  off the Java heap. A ciphertext moved to another place, changed, or naming a key not listed fails the read.
- **Secrets are masked** in logs, error messages, `/health`, manifests and dry runs, and kept in guarded memory where
  Java allows ([secrets in memory]). What a secret writes into a URL, in its path too, is `****` there, and a value
  the HTTP client refuses is named, never quoted. Error messages give a document's size and type, never its content.
  The task setting `debug` logs whole documents, and `data.collector.print-specification` logs a secret written into a
  body or a URL's path as written.
- **A redirect to another origin is kept by its origin alone** ([redirects]): `https://files.example/****` in the
  manifest's `final-url`, the logs (`debug` too), a failure and `/health`. A pre-signed download carries a signature,
  in its path or its query, that gives the file to anyone who holds it while it lasts. A redirect to the request's own
  origin is kept as it is, and a crawl keeps its final URL whole: it is the document's identity, which a recrawl reads
  back. A journey's page at another origin than the journey's is kept the same way.
- Topic names are checked, and the dump of a topic writes positions and content keys as safe file names. XML with a
  `DOCTYPE` is refused.
- **A plug-in is code with the server's rights.** Install only plug-ins you trust.

[writing a plug-in]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/developer/plugins.md#write-a-plug-in
[documentation]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/README.md
[concepts]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/concepts.md#what-the-stream-guarantees
[Getting started]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/user/getting-started.md
[language]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/README.md
[limits]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/api.md#limits
[carry]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/api.md#carried-values
[embedding]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/developer/embedding.md#building-a-worker
[headers]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/api.md#the-headers-dc-adds
[credentials]: https://github.com/descoped/data-collector-project/blob/v4.0.0/docs/language/api.md#where-credentials-go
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

2.x was released per module from the separate repositories. Their tags are kept here with the repository name as
prefix, for example `data-collector-api/2.0.4`.
