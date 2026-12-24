---
title: "Confluence"
description: >-
  Every space, page, blog post, attachment and comment of a Confluence Cloud site, in full and then by what changed.
order: 4
---

# Confluence

Confluence Cloud, a product with a public REST API: every space, page, blog post, attachment and comment that a
service account can read, collected in full, and then incrementally, into one topic. It serves any Confluence Cloud
site. It is tested against a simulated Atlassian (`simulator.Atlassian`), built from Atlassian's published OpenAPI
files for the REST API v2 and v1 and the metadata of its issuer, with fictional data. It has not been run against a
real site: the list [To verify on a real tenant](#to-verify-on-a-real-tenant) states what the simulator had to assume,
and resolving it comes first.

The same specification runs every time. The first run collects the site in full; every later run reads each listing
newest change first, from ten minutes before that listing's previous run started, and writes what it has not written.
**The later runs are not to be relied on before items V1 and V2 are answered on a real tenant**
([To verify on a real tenant](#to-verify-on-a-real-tenant)): they are correct only if the listings sort as the
simulator assumes.

## What is collected

Nothing is filtered by permissions: the collector takes everything the service account can read, so the operator
grants that account read access to every space. The topic contains one message for each position below.

| What | Listing | Position | Content keys |
|---|---|---|---|
| Space | `GET /wiki/api/v2/spaces` | `space/<id>/<status>/<key>` | `space` |
| Page: current, archived, trashed, deleted | `GET /wiki/api/v2/pages`, newest change first, with the body in `storage` | `page/<id>/<version>/<status>` | `page`, `detail` |
| Blog post: current, trashed, deleted | `GET /wiki/api/v2/blogposts`, the same | `blogpost/<id>/<version>/<status>` | `blogpost`, `detail` |
| Attachment: current, archived, trashed | `GET /wiki/api/v2/attachments`, every attachment of the site | `attachment/<id>/<version>/<status>` | `attachment`, `file` |
| Footer comment, inline comment | `GET /wiki/api/v2/footer-comments`, `/inline-comments` | `footer-comment/<id>/<version>/<status>`, `inline-comment/...` | `comment` |

- **`page` and `blogpost`** are the listing's entry with the body in Confluence's storage format (`storage`, XHTML with
  the macros as markup), as the source returns it. **`detail`** is the response of the request for that one page or blog
  post: the body as `export_view` (HTML with the macros rendered), its labels and its content properties, at most 50
  of each. A page that is gone between the listing and the detail returns `404`, which is stored as `detail`; the next
  harvest shows the page's status.
- **`file`** is the attachment's bytes, from the version the entry names. The download is
  `GET /wiki/rest/api/content/<page, blog post or other>/child/attachment/<id>/download?version=<n>&status=<s>`, which
  returns `302`; dc follows it, and the bearer token is sent to the gateway only, never to the file host. A file over
  256 MiB (the maximum response body size, `data.collector.http.max-body-bytes`) would fail the run, so the
  specification downloads only a file of at most that size, and treats an attachment whose listing reports no `fileSize`
  as over it. Such an attachment is stored without `file`, and its `fileSize` explains why when it has one.
- **A position contains the id, the version and the status**, and never a name or a title, which are free text. A new
  version or a new status is a new position, so a later run never treats it as already written. A space has no
  version in the API, so its position contains its status and its key; every run lists all of them, and writes only a
  space whose position is new.
- **Not collected:** the versions a page had before the first run (each is a separate request: with ten versions a
  page a large site's first run would take about four times as long), all but the last of the versions made between two
  runs, permissions and restrictions, likes, and the other kinds of content (whiteboards, databases, folders,
  custom content). A permission is an identity object that costs 2 points, and the collector does not filter by
  permissions.

**What a consumer does.** Per id, take the entry with the highest version, and of two with one version the later
message: its status says whether the content is current, archived, trashed or deleted. The listings are written one
after the other, each newest change first, so stream order is not time order across them. Whether a purge from the
trash leaves any trace is on the list below; until then, compare the ids of a topic with an inventory.

Every restricted page the account can read is in the topic. The topic should be encrypted
([`data.collector.content.rawdata.encryption.*`](../../docs/user/configuration.md)).

## The specifications

| Specification | The login |
|---|---|
| [`confluence-spec.dc`](specs/confluence-spec.dc) | the service account's OAuth 2.0 credential, the client credentials grant, through dc's `oauth` login. **The one to use.** The client secret goes only to Atlassian's token endpoint, and the token lives an hour. |
| [`confluence-token-spec.dc`](specs/confluence-token-spec.dc) | the service account's scoped API token, as a Bearer header to the gateway. The token is valid for up to a year and is sent with every request. The alternative, for a site where the quota of the OAuth credential turns out to be the narrower one (item V6). |

The two specifications differ only in the login, and they produce the same stream. Each takes the site's cloud id,
which is not the organisation id, from the task, and every run of a site writes to its one topic,
`confluence-<cloud id>`:

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X PUT \
       'http://localhost:9990/tasks?cloudId=<cloud id>' \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @collectors/confluence/specs/confluence-spec.dc
```

The cloud id is the string after `/s/` in the site's address at `admin.atlassian.com`. The specification first reads
one space, which verifies the login and the cloud id before any listing starts.

**The runs.** The six listings run sequentially, each its own listing of the topic's page topic,
`confluence-<cloud id>-pages`, which records the state of each:

- **The first run** reads every listing to its end: `since`, a parameter of the specification, is
  `1970-01-01T00:00:00.000Z`.
- **A later run** passes each listing the start time of its previous run, less ten minutes, as `since`
  (`carry since = started minus 10m ...`, kept in the listing's `end` record). Each listing is newest change first, and
  the time filter in its split leaves only what changed since then, so it ends at the first page with nothing newer.
  What the previous run wrote, or skipped as written, in those ten minutes is skipped again. The listing of spaces,
  which have no change time, lists every space each run, and writes only a space whose position is new.
- **A run that stops** (a fault, the quota exhausted past the maximum wait, the task's `limit`) is resumed by the next
  run of the task in the same topic: each listing resumes from its own records, the one that stopped at its open page,
  and a listing that ended starts its next pass. The topic then contains each position once, as one run that never
  stopped would.
- **A task's `since`** (`&since=2026-12-09T00:00:00.000Z`) overrides the carried time for that run, to re-read a window
  manually. What the topic already has is skipped. Give only a time earlier than the listing's last run: a later
  one permanently skips what changed between the two, since the pass then carries its own start.

## What the operator sets up

**In Atlassian.** A service account (Atlassian Administration, Directory, Service accounts) with read access to every
space, and for the OAuth specification an OAuth 2.0 credential created for it (Create credentials, OAuth 2.0) with the
scopes `read:space:confluence`, `read:page:confluence`, `read:attachment:confluence` and `read:comment:confluence`, and
for the download `readonly:content.attachment:confluence`. The client secret is shown once. For the token
specification, a scoped API token with the same scopes. The cloud id of the site is at `admin.atlassian.com`.

**In dc.** The client id is a setting; the client secret and the token are secrets in the deployment's secrets
provider; each is bound to where it may be sent:

```properties
# the OAuth text
data.collector.settings.confluence.clientId=<the credential's client id>
data.collector.secrets.provider=<the deployment's provider>
data.collector.credentials.confluence-client-secret.issuers=https://auth.atlassian.com
# the token text
data.collector.credentials.confluence.token.origins=https://api.atlassian.com
# a quota that is spent waits for the top of the hour, which is up to an hour
data.collector.http.retry-after.max=PT1H
```

The secret `confluence-client-secret` contains the client secret and `confluence.token` the token. Neither
specification sends anything to a host the operator has not bound it to, and neither sends the token to the file host.
`data.collector.http.retry-after.max` defaults to five minutes, and a longer wait fails the run (see the next section).

## What a harvest costs

Atlassian counts points, not requests: a request costs 1 point and 1 more for each object it returns, so a listing of
250 pages is 251 points, and a page with its detail is 3. The quota is a pool of 65,000 points an hour on the default
tier, shared by the app across tenants, which resets at the top of each UTC hour. Above it, every request gets `429`
with `Retry-After`, the seconds to the top of the hour. dc waits that long (it pauses the host for every run) when the
operator allows it, so the harvest completes in hours, not minutes. The specification declares only rate limiting out
of courtesy, `at most 4 at once` and `start with 2 at once`; no request cap can track the points, and spreading requests
does not raise the quota.

| | Medium site | Large site |
|---|---|---|
| Spaces | 200 | 2,000 |
| Pages | 10,000 | 100,000 |
| Blog posts | 1,000 | 10,000 |
| Attachments (1 MB each on average) | 15,000 | 150,000 |
| Footer and inline comments | 30,000 | 300,000 |
| Points of the listings | 56,427 | 564,250 |
| Points of the details of pages and blog posts (2 each) | 22,000 | 220,000 |
| Points of the downloads (2 each) | 30,000 | 300,000 |
| **Points in all** | **108,427** | **1,084,250** |
| Requests | 26,226 | 262,249 |
| **Hours at 65,000 points an hour** | **1.7** | **16.7** |

The points are the limiting factor, not the requests or the bytes. Dropping the `page-detail` and `blogpost-detail`
calls leaves out the `export_view` bodies and saves about a fifth of the points. A later run costs what changed since
the previous run, plus the spaces, which are listed again each run, and the listing pages of the ten minutes of
overlap, whose entries trigger no further requests: on the large site, run each hour with 1% of its pages changed a day,
about 2,400 points, under 4% of the hour. These figures follow Atlassian's rule as the design reads it; item V7 below
is what a tenant would show.

## To verify on a real tenant

The simulator is built from Atlassian's three published files (the OpenAPI files of the REST API v2 and v1, and the
issuer's metadata) and nothing else. It follows what they specify and assumes the rest, and each assumption is a
question for a tenant, not something to build on. Every response that differs from the simulator changes the simulator
and the golden files, in a separate pull request, with the difference shown.

**Before the later runs are relied on, items V1 and V2 are answered on a real tenant.** A later run reads each listing
newest change first and stops at the first page with nothing changed since its previous run, which is correct only if
V1 and V2 are as assumed: an item a listing sorts later than it should, or a status change that does not update the
modified date, is never seen by a later run, only by a full run into a new topic. The fallback is a search by
`lastmodified` through CQL on the v1 API, which returns a different entry format and needs its own specification.

| # | Question | Why it matters | If the answer is no |
|---|---|---|---|
| V1 | Does `sort=-modified-date` order by `version.createdAt`, and is a cursor walk stable while items change? | the stop of an incremental run | CQL `lastmodified` |
| V2 | Do archiving, trashing, restoring and purging change a page's modified date, its version, or neither? Does `status=deleted` list purged content? | what a later run sees of a trash or a purge | a full re-list of `status=trashed`; an inventory specification for purges |
| V3 | Where does the download's `302` lead, and does that host require the bearer token? | the downloads | a `for` line for that host in the login, after a tenant shows which host it is |
| V4 | Does the token endpoint accept `client_secret_basic`, which the metadata lists, though Atlassian's page for a service account's credential shows the secret in the form? | the login | a gap in dc: `client_secret_post` |
| V5 | Is `_links.next` through the gateway the path under `/wiki`, as on the site? | paging | a source URL with `/wiki`, and the starts without it |
| V6 | Which quota applies to a service account's OAuth token, and to its scoped API token? | the hours of a harvest | the token specification for the first harvest |
| V7 | How many points do a detail with labels and properties, a v1 download and its redirect cost? | the table above | the table changes, not the design |
| V8 | Are repeated `status=` parameters accepted, or only a comma list? What is the default status of `/spaces`? | the listings | the start URLs change |
| V9 | Does a cursor expire, and with what response? | a resume hours later | `restart when status n` on the feeds, with the status a tenant shows |
| V10 | Does `/pages/{id}?status=trashed` return a trashed page's `export_view`? | the detail | the `404` is already stored |
| V11 | Does a deleted comment leave a trace? | deletions | an inventory specification |
| V12 | Does a label change by itself update the page's modified date? | the labels after the first run | labels are current as of the page's last version |

What the simulator assumes, beyond the list: that a status change does not update the modified date (a test can change
that), that `/spaces` without a status lists every space, the order of a listing without a `sort`, the file host, the
header values of a `429`, and a page size of 4 whatever the `limit` (the documentation says the `limit` is a maximum).

## The simulator and the tests

The module is a module of tests only, on dc's test kit (`src/test/java/module-info.java`), and depends on nothing else
of dc except, in its tests, the OpenAPI reader `openapi` (`ConfluenceBoundaryTest`). Each test creates its own simulated
Atlassian (`simulator.Atlassian`), whose three simulated sources a case serves for the origins the specifications reach:

- `AtlassianIssuer`, `https://auth.atlassian.com`, on the kit's `OAuthIssuer`: the metadata as Atlassian publishes
  it, and the token endpoint of the client credentials grant, which accepts the client by HTTP Basic or in the form.
- `ConfluenceGateway`, `https://api.atlassian.com/ex/confluence/<cloud id>`, and the site's own origin, where the same
  API has no prefix: the listings with the validation the OpenAPI file specifies (`limit` at most 250, the sorts, the
  statuses and their defaults, the cursor), the page and the blog post, and the download's `302`. A request costs points
  (`Points`), and above the pool it gets `429`.
- `ConfluenceFiles`, a fictional file host that the download leads to, which records what each request contained.

The simulator's clock (`SimulatedClock`) is the worker's too (`SpecificationCase.clock`), so the start time of a
listing's run, which it carries, and the time of a change a test makes come from one clock, which a test freezes.

`ConfluenceSite` is the fictional site: 3 spaces, 12 pages (one with three versions, one archived, one trashed, one with
55 labels), 2 blog posts, 7 attachments (one archived, one that claims 300 MiB, one whose listing reports no size), 5
footer and 3 inline comments. A test changes it (edit, status, purge, a new file, a comment, a renamed space), and
`ConfluenceSite.reset()` recreates it.

The tests, a package for each feature (`Confluence` contains what they share: the specifications and the case of a run
against the simulated Atlassian, with its secrets and their bindings):

| Test | What it verifies |
|---|---|
| `simulator.AtlassianTest` | the simulator against the published files: the validation, the cursor, the statuses, the `302`, the points and the `429`, the changes, the issuer |
| `SpecificationTextsTest` | each specification is in the formatter's layout, prints back to its model and passes dc's validation; the two specifications differ only in their login |
| `harvest.HarvestGoldenRunTest` | a full harvest by each specification: the requests, and the stream and the pages in `src/test/resources/golden/confluence-full`; a harvest stopped in its attachments and resumed, checked against the kit's `StreamGuarantees`, whose stream is the full harvest's (`confluence-resumed`) |
| `changes.ChangesGoldenRunTest` | a window the task gives with `since`; two later runs after the site changed, the second closer to the first than the ten minutes of overlap: only the new positions and their calls, nothing twice (`confluence-changed`) |
| `download.DownloadTest` | the bearer token never reaches the file host, with either specification; each file is under its attachment's position with its final URL; the large one has no file; a file host that requires the bearer token fails the run and gets none |
| `limits.LimitsTest` | a `429` within `retry-after.max` is waited out and the stream is the golden one; one beyond it fails the run and names the key, and the next run resumes the harvest in the same topic, which then contains the golden stream |
| `draft.DraftedPagesTest` | the draft of `GET /pages` by the OpenAPI reader `openapi` (looked up as dc does it, `PluginCheck.provider`), from a fictional document with the structure of the published v2 file (`src/test/resources/documents/confluence-shaped.json`, a copy of the reader's own with its notice beside it, since Atlassian's terms grant no licence to keep a cut), run against the simulator beside this collector's specification: it lists the default statuses by id to the last page; given this specification's status, sort, body and key, it returns the same positions of pages in the same order; a later run of it requests its last page again; the test's comment lists the differences |

The golden files are rewritten with `-Dgolden.update=true`; read their diff.

The manifest of a downloaded file records the final URL by its origin only, `https://<file host>/****`, so the file
host's path and the token in its query are not stored.
