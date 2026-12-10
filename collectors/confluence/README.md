# Confluence

Confluence Cloud, a product with a public REST API: every space, page, blog post, attachment and comment that a
service account can read, collected in full. It serves any Confluence Cloud site. It is tested against
`ConfluenceSimulator`, built from Atlassian's published OpenAPI files for the REST API v2 and v1 and the metadata of
its issuer, with made-up data. It has not been run against a real site: the list [To verify on a real
tenant](#to-verify-on-a-real-tenant) says what the simulator had to guess, and it comes first.

This version collects a site in full, once. Collecting again by what changed needs two things dc does not have yet
(a value that a run carries to the next, and one topic that resumes several listings), and is not in it.

## What is collected

Nothing is filtered by who may see what: the collector takes everything the service account can read, so the operator
gives that account read access to every space. The topic holds one message for each position below.

| What | Listing | Position | Content keys |
|---|---|---|---|
| Space | `GET /wiki/api/v2/spaces` | `space/<id>/<status>/<key>` | `space` |
| Page: current, archived, trashed, deleted | `GET /wiki/api/v2/pages`, newest change first, with the body in `storage` | `page/<id>/<version>/<status>` | `page`, `detail` |
| Blog post: current, trashed, deleted | `GET /wiki/api/v2/blogposts`, the same | `blogpost/<id>/<version>/<status>` | `blogpost`, `detail` |
| Attachment: current, archived, trashed | `GET /wiki/api/v2/attachments`, every attachment of the site | `attachment/<id>/<version>/<status>` | `attachment`, `file` |
| Footer comment, inline comment | `GET /wiki/api/v2/footer-comments`, `/inline-comments` | `footer-comment/<id>/<version>/<status>`, `inline-comment/...` | `comment` |

- **`page` and `blogpost`** are the listing's entry with the body in the form Confluence keeps (`storage`, XHTML with
  the macros as markup), as the source gives it. **`detail`** is the answer of the request for that one page or blog
  post: the body as `export_view` (HTML with the macros rendered), its labels and its content properties, at most 50
  of each. A page that is gone between the listing and the detail answers `404`, which is stored as `detail`; the next
  harvest shows the page's status.
- **`file`** is the attachment's bytes, from the version the entry names. The download is `GET
  /wiki/rest/api/content/<page, blog post or other>/child/attachment/<id>/download?version=<n>&status=<s>`, which
  answers `302`; dc follows it, and the bearer token goes to the gateway only, never to the host of the file. A file
  over 256 MiB (the most of a body, `data.collector.http.max-body-bytes`) would fail the run, so the text downloads
  only a file of at most that size, and takes an attachment whose listing gives no `fileSize` for one over it. Such an
  attachment is stored without `file`, and its `fileSize` tells why when it has one.
- **A position holds the id, the version and the status**, and never a name or a title, which are free text. A new
  version or a new status is a new position, so a later harvest into the same topic never takes it for one already
  written. A space has no version in the API, so its position holds its status and its key, and a harvest lists all of
  them.
- **Not collected:** the versions a page had before the harvest (each is a request of its own: with ten versions a page
  a large site's first harvest would take about four times as long), permissions and restrictions, likes, and the
  other kinds of content (whiteboards, databases, folders, custom content). A permission is an identity object that
  costs 2 points, and the collector does not filter by who may see what.

**What a reader does.** Per id, take the entry with the highest version, and of two with one version the later message:
its status says whether the content is current, archived, trashed or deleted. The listings are written one after the
other, each newest change first, so stream order is not time order across them. Whether a purge from the trash leaves
any trace is on the list below; until then, compare the ids of a topic with an inventory.

Every restricted page the account can read is in the topic. The topic should be encrypted
([`rawdata.encryption.*`](../../docs/user/configuration.md)).

## The specifications

| Text | The login |
|---|---|
| [`confluence-spec.dc`](specs/confluence-spec.dc) | the service account's OAuth 2.0 credential, the client credentials grant, through dc's `oauth` login. **The one to use.** The client secret goes only to Atlassian's token endpoint, and the token lives an hour. |
| [`confluence-token-spec.dc`](specs/confluence-token-spec.dc) | the service account's scoped API token, as a Bearer header to the gateway. The token is good for up to a year and goes with every request. The alternative, for a site where the quota of the OAuth credential turns out to be the narrower one (item V6). |

The two texts differ in the login only, and they give the same stream. Each takes the site's cloud id, which is not
the organisation id, from the task, and each harvest is a topic of its own:

```console
$ curl -i -H "Authorization: Bearer $DC_TOKEN" -X PUT \
       'http://localhost:9990/tasks?cloudId=<cloud id>&harvest=2026-12-10' \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @collectors/confluence/specs/confluence-spec.dc
```

The topic is `confluence-<cloud id>-<harvest>`, `harvest` is `full` when the task gives none. A harvest that failed is
run again into a new topic: on today's dc only the last listing of a topic resumes, and the listings before it are
written again in the same topic.

The cloud id is the string after `/s/` in the address of the site at `admin.atlassian.com`. The text first reads one
space, which proves the login and the cloud id before any listing is started.

`since` is a parameter of the text, `1970-01-01T00:00:00.000Z` by default, so that every listing pages to its end. A task can give a time (`&since=2026-12-09T00:00:00.000Z`), and a
listing of pages, blog posts, attachments and comments then ends at the first page with nothing changed since then,
since each listing is newest change first. The listing of spaces always lists every space.

## What the operator sets up

**In Atlassian.** A service account (Atlassian Administration, Directory, Service accounts) with read access to every
space, and for the OAuth text an OAuth 2.0 credential made for it (Create credentials, OAuth 2.0) with the scopes
`read:space:confluence`, `read:page:confluence`, `read:attachment:confluence` and `read:comment:confluence`, and
for the download `readonly:content.attachment:confluence`. The client secret is shown once. For the token text, a scoped
API token with the same scopes. The cloud id of the site is at `admin.atlassian.com`.

**In dc.** The client id is a setting; the client secret and the token are secrets in the deployment's secrets
provider; each is bound to where it may go:

```properties
# the OAuth text
spec.confluence.clientId=<the credential's client id>
data.collector.secrets.provider=<the deployment's provider>
data.collector.credentials.confluence-client-secret.issuers=https://auth.atlassian.com
# the token text
data.collector.credentials.confluence.token.origins=https://api.atlassian.com
# a quota that is spent waits for the top of the hour, which is up to an hour
data.collector.http.retry-after.max=PT1H
```

The secret `confluence-client-secret` holds the client secret and `confluence.token` the token. Neither text sends
anything to a host the operator has not bound it to, and neither sends the token to the host that serves a file.
`data.collector.http.retry-after.max` defaults to five minutes, and a wait over it fails the run (see the next section).

## What a harvest costs

Atlassian counts points, not requests: a request costs 1 point and 1 more for each object it gives, so a listing of 250
pages is 251 points, and a page with its detail is 3. The quota is a pool of 65,000 points an hour on the default tier,
shared by the app across tenants, which ends at the top of each UTC hour. Over it, every request is answered `429` with
`Retry-After`, the seconds to the top of the hour. dc waits that long (it pauses the host for every run) when the
operator allows it, so the harvest completes in hours, not minutes. The text states only politeness, `at most 4 at once`
and `start with 2 at once`; no request cap can follow the points, and spreading requests does not raise the quota.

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

The points are the bound, not the requests or the bytes. Dropping the `page-detail` and `blogpost-detail` calls leaves
the `export_view` bodies out and takes about a fifth off the points. These figures follow Atlassian's rule as the
design reads it; item V7 below is what a tenant would show.

## To verify on a real tenant

The simulator is built from Atlassian's three published files (the OpenAPI files of the REST API v2 and v1, and the
issuer's metadata) and nothing else. It follows what they say and guesses the rest, and each guess is a question for a
tenant, not an assumption to build on. Every answer that differs from the simulator changes the simulator and the golden
files, in a pull request of its own, with the difference shown.

**Before an incremental run is relied on (not in this version), items V1 and V2 are answered on a real tenant.** A later
run reads each listing newest change first and stops at the first page with nothing changed since the last run, which
holds only if V1 and V2 are as assumed. The fallback is a search by `lastmodified` through CQL on the v1 API, which
gives another shape of entry and needs its own text.

| # | Question | Why it matters | If the answer is no |
|---|---|---|---|
| V1 | Does `sort=-modified-date` order by `version.createdAt`, and does a cursor walk hold while items change? | the stop of an incremental run | CQL `lastmodified` |
| V2 | Do archiving, trashing, restoring and purging change a page's modified date, its version, or neither? Does `status=deleted` list purged content? | what a later run sees of a trash or a purge | a full relist of `status=trashed`; an inventory text for purges |
| V3 | Where does the download's `302` lead, and does that host want the bearer token? | the downloads | a `for` line for that host in the login, after a tenant shows which host it is |
| V4 | Does the token endpoint take `client_secret_basic`, which the metadata lists, though Atlassian's page for a service account's credential shows the secret in the form? | the login | a gap in dc: `client_secret_post` |
| V5 | Is `_links.next` through the gateway the path under `/wiki`, as on the site? | paging | a source URL with `/wiki`, and the starts without it |
| V6 | Which quota does a service account's OAuth token fall under, and its scoped API token? | the hours of a harvest | the token text for the first harvest |
| V7 | How many points do a detail with labels and properties, a v1 download and its redirect cost? | the table above | the table changes, not the design |
| V8 | Are repeated `status=` parameters taken, or only a comma list? What is the default status of `/spaces`? | the listings | the start URLs change |
| V9 | Does a cursor expire, and with what answer? | a resume hours later | a `restart when status` on the feeds, when dc has it |
| V10 | Does `/pages/{id}?status=trashed` give a trashed page's `export_view`? | the detail | the `404` is already stored |
| V11 | Does a deleted comment leave a trace? | deletions | an inventory text |
| V12 | Does a label change alone change the page's modified date? | the labels after the first run | labels are current as of the page's last version |

What the simulator guesses, beyond the list: that a status change does not move the modified date (a test can change
that), that `/spaces` without a status lists every space, the order of a listing without a `sort`, the file host, the
header values of a `429`, and a page size of 4 whatever the `limit` (the documentation says the `limit` is a most).

## The simulator and the tests

`ConfluenceSources` registers three simulated hosts under the test server, and `ConfluenceSources.hostMapping` sends
the three origins the texts reach to them:

- `AtlassianIssuer`, `https://auth.atlassian.com`: the metadata as Atlassian publishes it, and the token endpoint of the
  client credentials grant, which takes the client by HTTP Basic or in the form.
- `ConfluenceSimulator`, `https://api.atlassian.com/ex/confluence/<cloud id>`: the listings with the checks the OpenAPI
  file gives (`limit` at most 250, the sorts, the statuses and their defaults, the cursor), the page and the blog post,
  and the download's `302`. A request costs points, and over the pool it is `429`.
- `ConfluenceFiles`, a made-up file host that the download leads to, which keeps what each request carried.

`ConfluenceSite` is the made-up site: 3 spaces, 12 pages (one with three versions, one archived, one trashed, one with
55 labels), 2 blog posts, 7 attachments (one archived, one that claims 300 MiB, one whose listing gives no size), 5 footer and 3 inline comments. A test
changes it (edit, status, purge, a new file, a comment, a renamed space), and `ConfluenceSources.reset()` makes it
again.

| Test | What it holds |
|---|---|
| `ConfluenceSimulatorTest` | the simulator against the published files: the checks, the cursor, the statuses, the `302`, the points and the `429`, the changes, the issuer |
| `SpecificationTextsTest` | each text is in the formatter's layout and prints back to its model |
| `ConfluenceGoldenRunTest` | a full harvest by each text: the requests, and the stream and the pages in `src/test/resources/golden/confluence-full`; a window the task gives with `since` |
| `ConfluenceDownloadTest` | the bearer token never reaches the file host, by either text; each file is under its attachment's position with its final URL; the large one has no file; a file host that wants the bearer token fails the run and gets none |
| `ConfluenceLimitsTest` | a `429` within `retry-after.max` is waited and the stream is the golden one; one past it fails the run and names the key, and the harvest run again into a new topic gives the golden stream |

The golden files are rewritten with `-Dgolden.update=true`; read their diff.

The manifest of a downloaded file holds the final URL by its origin alone, `https://<file host>/****`, so the file host's
path and the token in its query are not stored.
