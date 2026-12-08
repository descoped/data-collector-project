# crawl 1: crawling a web site

<!-- generated about -->
| | |
|---|---|
| Feature | `crawl` |
| Version | 1 |
| Kind | domain |
| Uses line | `uses crawl 1` |
| Builds on | `api` |
| JSON document | [`crawl-1.json`](crawl-1.json) |
<!-- end generated about -->

`crawl` is the feature of crawling a web site: a function, `crawl`, that starts at a URL and the sitemaps it names,
follows the links of its pages to a depth, keeps to a scope the text declares, obeys `robots.txt`, fetches each document of its scope once and stores the kinds
of document it keeps, raw. It builds on [`api`](api.md): the source, its headers and its `limits` are `api`'s, so a
text with a crawl names `api` too (`uses api 1, crawl 1`). Its block takes one word of `api`, `fetch with`, the
fetcher of its HTML pages ([Through a fetcher](#through-a-fetcher)); [`auth`](auth.md) adds its line `auth name` to it.

[Crawling a site](../crawl-guide.md) says how to write and run one.

dc runs a crawl from its URL, its sitemaps and the links of its pages ([A run](#a-run)). A later crawl of the same
site can compare with it and store only what changed ([A recrawl](#a-recrawl)). A dry run tries one entry of
a crawl against a saved response ([A dry run of a crawl](#a-dry-run-of-a-crawl)).

- [An example](#an-example)
- [Grammar](#grammar)
- [The rules of a text](#the-rules-of-a-text)
- [The model](#the-model)
- [URLs: the canonical form](#urls-the-canonical-form)
- [The scope](#the-scope)
- [robots.txt, and the override](#robotstxt-and-the-override)
- [Sitemaps](#sitemaps)
- [Documents](#documents)
- [Through a fetcher](#through-a-fetcher)
- [Links](#links)
- [A run](#a-run)
- [A recrawl](#a-recrawl)
- [A dry run of a crawl](#a-dry-run-of-a-crawl)
- [Checks on the model](#checks-on-the-model)
- [Blocks and words](#blocks-and-words)
- [Codes](#codes)

## An example

A site and its file server: the site's sitemaps, those its `robots.txt` lists and one more, the links of its pages to
depth 2, the kinds of document to keep, a bound, and an override of `robots.txt` for a folder of one's own.

```
specification SITE "Example site" {
  uses api 1, crawl 1
  topic "example-site-${run}"
  parameter run = "2026-12-07"

  source "https://www.example.no" {
    limits {
      at most 2 at once
      blocked when body under 2 KB
    }
    limits for "https://filer.example.no" {
      at most 1 at once
    }
  }

  crawl site "/" {
    within "/" except "/logg-inn", "/sok"
    within "https://filer.example.no/"
    sitemaps from robots, "/sitemap-extra.xml"
    follow links to depth 2
    keep html, pdf, docx, xlsx
    pages at most 5000
    robots allow "/data/"
  }
}
```

A site without a `robots.txt`, or whose `robots.txt` lists no sitemap, names its sitemaps itself:

```
  crawl site "/" {
    within "/"
    sitemaps from "/sitemap.xml"
  }
```

A site without sitemaps is crawled from its URL and the links of its pages; `in css 'main'` reads only the links in
the `main` element of each page, so its menus are not followed (the text names `css 1` on its `uses` line):

```
  crawl site "/" {
    within "/"
    follow links in css 'main' to depth 3
  }
```

## Grammar

In the notation of [the core's grammar](core.md#grammar). `crawl` adds a crawl to the `function` of
[`api`](api.md#grammar):

```
function   = crawl ;
crawl      = "crawl" name value "{" { crawl-line } "}" ;
crawl-line = "within" value [ "except" value { "," value } ]
           | "sitemaps" "from" sitemap { "," sitemap }
           | "follow" "links" [ "in" query ] "to" "depth" integer
           | "keep" name { "," name }
           | "pages" "at" "most" integer
           | "revisit" "after" integer "days"
           | "robots" "allow" value
           | fetch ;
sitemap    = "robots" | value ;
```

`fetch` is [`api`'s](api.md#grammar) `fetch with` line, which a crawl takes ([Through a fetcher](#through-a-fetcher)).

[`auth`](auth.md#grammar) adds `crawl-line = "auth" name ;`, the first line of a crawl. `value` is the core's: a
string the parameters fill in, or a setting, a secret or a call, which a crawl refuses (`crawl.secret`). After
`sitemaps from`, `robots` is the keyword unless a `.` follows it: `robots.url('x')` is a call of a provider named
`robots`. `query` is [`api`'s](api.md#grammar): a query of a language the `uses` line names; dc takes one query of
`css` only (`crawl.region-not-css`).

## The rules of a text

The order of the grammar is a rule: `auth`, then `fetch with`, then the `within` lines, then `sitemaps`, then
`follow`, then `keep`, then `pages`, then `revisit after`, then the `robots allow` lines (`syntax.out-of-order`, read
all the same).

**What a block must have, and what stands once.** A crawl has at least one `within` (`syntax.missing`) and a source of
URLs besides its own, a `sitemaps` line or a `follow` line, or both (`syntax.missing`); `sitemaps`, `follow`, `keep`,
`pages`, `revisit after`, `auth` and `fetch with` stand once (`syntax.repeated`); `within` and `robots allow` repeat. The [table of words](#words) says it for
each word.

**One rule for `/`.** Every value of a crawl that starts with `/` (its URL, a `within`, an `except`, a sitemap, a
`robots allow`) is the source's URL followed by it, as a URL of `api` is: `"/sok"` under the source
`"https://www.example.no"` is `https://www.example.no/sok`. A specification without a source has no such value
(`check.no-source`).

**A crawl is the only function of its specification** (`crawl.not-alone`): a crawl owns the order of its topic and of
its pages topic, and a feed beside it would mix them. Two texts do what one mixed text would. A crawl takes no
parameters; the specification's parameters fill its values.

**Conformance.** A word of `crawl` needs `crawl` on the `uses` line (`spec.not-in-uses`, at the first such word), and
a crawl needs `api` too. A specification with a crawl whose `uses` does not name `crawl` is refused when dc checks it.
The query of `follow links in` names its language on the `uses` line (`spec.not-in-uses`).

## The model

A crawl is a `Crawl` of `io.descoped.dc.api.model`, a `Function` beside `Request` and `Feed`:

| Record | Holds |
|---|---|
| `Crawl` | `id`; `url`, the first entry; `login`, or none; `fetch`, the fetcher of its HTML pages (a `Fetch` of `api`), or none for `http`; `within`, at least one; `sitemaps`, at least one unless the crawl follows links; `follow`, or none; `keep`, the kinds, empty for every kind; `pages`, the most entries, or none for the operator's most; `revisit`, the days of `revisit after`, 1 or more, or none; `robotsAllow`, the prefixes of the override |
| `FollowLinks` | `depth`, 1 or more, the most links from an entry of the crawl's URL or its sitemaps; `region`, the query whose matches hold the links read, or none for the whole page |
| `Within` | `prefix` and `except`, the prefixes it leaves out |
| `SitemapSource` | `RobotsSitemaps`, the `Sitemap:` lines of the `robots.txt` of each origin of the scope, or `SitemapUrl` with its `url` |

The source map gives each line its place: a crawl's `auth` line is its `.part("login")`; its `fetch with` line
`.part("fetch")`, each option under it as a request's; each `within` line
`.part("within").index(i)` (`site:within[1]`), its prefix `.part("prefix")` and each except `.part("except").index(j)`
under it; the `sitemaps` line `.part("sitemaps")` and each source on it `.part("sitemaps").index(k)`
(`site:sitemaps[0]`); the `follow` line `.part("follow")`, its depth `.part("depth")` and its query `.part("region")`
under it; the `keep` line `.part("keep")` and each kind `.part("keep").index(k)`; the number of `pages at
most` `.part("pages")`; the number of `revisit after` `.part("revisit")`; each `robots allow`
`.part("robotsAllow").index(i)`.

## URLs: the canonical form

dc requests, compares and keeps a URL of a crawl in its canonical form, by **rule 1**, which every record of a crawl
names:

1. The C0 controls and spaces at its ends are dropped, and every tab, CR and LF in it, as the WHATWG URL standard
   does.
2. A reference is resolved against its base by RFC 3986 5.2.
3. The scheme is lower case, and only `http` and `https` are URLs of a crawl. A URL with user information is not one.
4. The host is lower case, an IDN its A-label (`blåbær.no` is `xn--blbr-roah.no`), a trailing dot dropped. dc's IDNA
   is IDNA2003 (`java.net.IDN`), which maps the deviation characters of UTS 46 (`ß`, `ς`, the zero width joiner
   U+200D and non-joiner U+200C) to other letters, and so to another registered domain: a host with one has no
   canonical form, and is no URL of a crawl. Nor has a host name written with more than 8 192 characters (escapes
   counted as written): a DNS name has at most 253, and the bound leaves room for what IDNA maps away. A host whose
   last label is a number (digits, or `0x` and hex digits) is an IPv4 address, and only its form of four decimal
   numbers from 0 to 255 without leading zeros is one (`127.0.0.1`; not `0x7f.0.0.1`, `2130706433` or `127.1`), as
   dc's guard against addresses takes it. An IPv6 address is written as RFC 5952 says: hex digits in lower case
   without leading zeros, the longest run of two or more zero groups as `::`, an IPv4-mapped address with its IPv4
   address dotted (`[::ffff:192.0.2.1]`); no name is looked up.
5. The default port (80, 443) is dropped, and an empty path is `/`.
6. In the path and the query, percent-encoding is normalised (hex digits upper case, an encoded unreserved character
   decoded, RFC 3986 6.2.2), and what a URI cannot hold is percent-encoded as UTF-8: a space, `"<>\^`{|}`, `[` and
   `]`, a `%` that starts no escape, and every character outside ASCII.
7. Dot segments are removed from the path (RFC 3986 5.2.4), after the encoding is normalised, so that `%2E%2E` is
   `..`.
8. The fragment is dropped. The query is kept as it is: never sorted, no parameter removed.
9. A canonical URL is shorter than 2 048 characters, as a URL of a sitemap is (sitemaps.org); a longer one is not a
   URL of the crawl.

The canonical form of a canonical form is itself. `<link rel=canonical>` is not used.

## The scope

A URL is in the scope when its canonical form starts with the canonical form of a `within` prefix and with none of
that line's `except` prefixes. The prefixes are plain text: `"/docs/"` is a folder, `"/docs"` also takes `/docs-old`.
Every `within` names its origin, so the origins of a crawl are known before it runs: `robots.txt` is read for each,
and dc's guard against private addresses counts them as hosts the text writes. A URL outside the scope is never
fetched. The crawl's own URL is in its scope (`crawl.out-of-scope`).

## robots.txt, and the override

- **At the start**, dc reads `/robots.txt` of each origin of the scope (RFC 9309), in the order written, with the
  crawl's login when it has one, through the host limiter and through five redirects at least (the larger of five
  and `data.collector.http.redirects.max`), to any origin. What counts is the answer at the end of the redirects: a
  `robots.txt` that cannot be read (5xx, 429, no answer after the attempts, a redirect not followed) fails the run
  before anything is written; a 4xx allows everything.
- **Every entry** is checked against its origin's `robots.txt`: a URL it disallows is not fetched.
- **`crawl-delay`** caps its host's spacing. One above `data.collector.crawl.max-crawl-delay` fails the run at its
  start.
- **The override.** `robots allow "prefix"` overrides robots for a URL under the prefix, for one's own services: the URL
  is fetched although its origin's `robots.txt` disallows it, and a page's `noindex` and `nofollow` do not hold. It
  applies only on a host the operator lists in `data.collector.crawl.robots-override-hosts` (exact hosts or
  `*.example.no`, none by default); at the start of a run every origin a `robots allow` applies to must be listed, or
  the run fails before anything is sent. The record of an entry it lets through says `"robots":"overridden"`.
- **A whole origin.** A `robots allow` that covers an origin's root (`robots allow "/"`, or
  `robots allow "https://filer.example.no/"`) bypasses that origin's `robots.txt`: one that cannot be read does not
  fail the run, and the sitemaps the crawl names are read whatever it says. When it can be read, its `crawl-delay`
  still caps.
- The override never lifts a `crawl-delay` of a `robots.txt` that can be read, or a limit. A `robots allow` reaches
  part of the scope (`crawl.out-of-scope`), and is written as a prefix (`crawl.not-a-prefix`).

## Sitemaps

- `sitemaps from` names where the crawl's entries come from besides its own URL, read in the order written:
  `robots`, the `Sitemap:` lines of the `robots.txt` of each origin of the scope, in scope order and file order, or a
  sitemap's URL. dc guesses no sitemap: a site without `robots.txt`, or whose `robots.txt` lists none, names its own
  (`sitemaps from "/sitemap.xml"`), and needs no override for it.
- Only the scope's: a sitemap whose origin is none of the scope's is not read (`crawl.out-of-scope` when the text
  writes it whole), and an entry is taken only when its host is the host of its sitemap and it is in the scope.
- A sitemap the text names is read only where `robots.txt` allows it, or the override; one a `robots.txt` lists is
  allowed by that listing.
- An index's sitemaps are read depth first, each sitemap once a run. A sitemap the text or a `robots.txt` names is at
  depth 0, one an index lists one deeper; an index at depth 2 is read, and the sitemaps it lists are not. A
  sitemap answered 404, 410 or another 4xx is skipped; one answered 5xx, 429 or not at all fails the run.

## Documents

- Each entry is fetched with a `GET` as a request of `api` is: the source's headers, the crawl's login, the host
  limiter, redirects one hop at a time, the guard against addresses dc must not reach, body decoding and the most of a
  body. Every redirect hop must stay in the scope, and go where its origin's `robots.txt` allows it (or an override
  that applies to the hop's URL): dc checks each hop before it sends it.
- **The kinds kept.** The kind of a document is told by its `Content-Type`, then by its first bytes, never by its URL:
  `html`, `xml`, `json`, `text`, `other`, `pdf`, `docx`, `xlsx`, `pptx`, `png`, `jpeg`, `gif`, `webp`, `gzip`, `zip`
  or `binary`. A document of a kind in `keep` (or of any kind, without `keep`) is stored raw; one of another kind is
  fetched and not stored. A kind dc does not tell is refused (`crawl.unknown-kind`).
- **The bound.** `pages at most n` is the most entries the crawl fetches; without it, the operator's most
  (`data.collector.crawl.max-pages`). One above the operator's most fails the run at its start.
- dc stores what a site gives, raw, converts nothing, and never poses as a browser: a page a browser renders is
  stored as the browser gives it ([Through a fetcher](#through-a-fetcher)).

## Through a fetcher

A crawl fetches through `http`. With `fetch with`, its HTML pages are fetched through the fetcher it names, a
fetcher of a plug-in such as [`browser`](../architecture.md#the-browser-fetcher), and every other document still through `http`:

```
uses api 1, crawl 1, browser 1
crawl site "/" {
  fetch with browser(wait = 'networkidle', selector = 'main a')
  within "/"
  follow links to depth 2
}
```

- **A `HEAD` first.** dc sends each entry's `HEAD` through `http`, with the same rules as its `GET` (the host limiter,
  redirects one hop at a time in the scope and where `robots.txt` allows, the guard): an answer of HTML (2xx, kind
  `html` by its `Content-Type`), or a `405` or a `501` (a site that does not answer `HEAD`), fetches the entry
  through the fetcher; any other answer fetches it through `http`, as it would be without the line. So a browser
  renders pages, and a PDF or a sitemap is never sent to it. What follows from it:
  - The `HEAD` decides by its `Content-Type` alone: it has no body, so its first bytes are never read. A page served
    without a `Content-Type`, or as `application/octet-stream`, is fetched raw through `http`, never rendered.
  - Only a `405` and a `501` fetch through the fetcher without a `HEAD` of HTML. A `HEAD` answered `5xx` (or `429`,
    or not at all) is tried again as a `GET` would be, within the host's retry budget, and then fails the entry,
    although the `GET` might have been answered.
  - Each HTML entry is two requests at the limiter, the `HEAD` and the fetch; any other entry is two through `http`.
- **What the fetcher gives** is the document: its record and manifest as for `http`, with `fetch-info` in place of
  `http-info` ([Fetchers](api.md#fetchers)). Its links are read from it, so a page whose links its scripts make is
  followed by those links. A redirect it gives is followed by dc, hop by hop, with the same fetcher and the same
  rules; a final URL it gives that differs from the request's is checked as a hop is, in the same order (the scope,
  then `robots.txt`, then the guard), and fails the entry as the hop would (`redirect`, with `crawl.left-scope`,
  `crawl.disallowed` or `address.refused`), nothing it gave stored. What it gives is held to the most of a body
  (`too-large`, with no other attempt).
- **No credentials.** A crawl with a login (`auth`) and a fetcher is refused before the run (`fetch.credentials`):
  a fetcher may make requests of its own, which dc cannot sign. The source's headers go only through `http`, the
  `HEAD` included.
- **The limiter** counts the `HEAD` and the fetch, each an attempt at the host's gate. What a fetcher asks for on its
  own (a browser's scripts, styles, images) is the fetcher's, not dc's: [`browser`](../architecture.md#the-browser-fetcher) says what it lets
  through and counts.
- The fetcher is part of the crawl's fingerprint: a crawl resumes only with the same `fetch with` line.

## Links

**What a page says.** Every crawl reads the directives of its pages, whether it follows links or not: an
`X-Robots-Tag` header of any document, for every agent or for `data-collector` (`X-Robots-Tag: data-collector:
noindex`; an agent's name applies to the directives after it), and in an HTML page a `<meta name="robots">` or
`<meta name="data-collector">`. `noindex` (or `none`) stores no document: the entry's outcome is `noindex`, and its
links are still read. `nofollow` (or `none`) follows none of the page's links. The override (`robots allow`, on a host
the operator lists) lifts both, and a link's `rel="nofollow"` too; the record says `"robots":"overridden"` when it
lifted something.

**Which links.** With `follow links to depth n`, the links of each HTML page dc fetched (status 2xx, kind `html`) are
its `<a href>` and `<area href>` elements, in the page's order, read as the HTML standard reads them (with the page's
charset: its byte order mark, then its `Content-Type`, then a `<meta charset>` in its first 1024 bytes, else UTF-8).
`in css '...'` reads only the links inside the elements the query matches, in their order. Each `href` is resolved
against the page's URL after its redirects, or the first `<base href>` of the page, and put in the canonical form. A
link to a PDF, an image or any other kind is followed as a page is; only HTML is read for links.

**Fates.** Every link read gets one fate, decided in the frontier's order, so the same text and site give the same
fates whatever the timing:

| Fate | The link |
|---|---|
| `followed` | is appended to F at its batch's commit, one deeper than its page (`found: link`, with `from`, its page's position) |
| `seen` | is in F, or waits for a commit, or is the final URL of a redirect dc fetched |
| `out-of-scope` | is outside every `within`; a link to a loopback, private or metadata address is out of the scope as the text writes none |
| `excepted` | is under an `except` of the `within` it is in |
| `disallowed` | is where its origin's `robots.txt` disallows the crawl, and no override applies |
| `too-deep` | would be deeper than the depth of `follow` |
| `nofollow` | is on a page that says `nofollow`, or has `rel="nofollow"` |
| `cut` | would pass the bound: 1024 new entries from one page, or F and the links that wait for a commit at `pages at most` |
| `not-a-url` | is no `http` or `https` URL a crawl can fetch (`mailto:`, `javascript:`, a broken URL) |

The record of an entry whose links were read has `links`: `total`, how many, and `listed`, the first 4096 with their
URLs (none for `not-a-url`) and fates.

**Redirects.** A link is fetched as an entry: each hop of its redirects stays in the scope and goes where `robots.txt`
allows it. The final URL of a redirect is seen at once: a link to it later has the fate `seen`, and it is never
fetched as an entry of its own. The commit record lists it (`seen`), so a resumed run sees it too.

## A run

**The start.** Before it sends anything, a run fills in the crawl's values and checks them as the compile checks
those written whole, and checks the operator's bounds (`pages at most`, the override's hosts). Then it reads the
page topic (`<topic>-pages`): a crawl resumes from the commit records it finds there, one whose records are of
another crawl, or of this crawl with other values (another URL, scope, sitemaps, `follow`, `keep`, bound, override,
fetcher, `revisit after` or earlier topic: its fingerprint), fails the run ("give the run a new topic"), and one whose last record says it ended runs and
ends with nothing new. A topic with messages and no commit record fails the run too. Then it reads `robots.txt` of each origin
of the scope, and seeds its frontier.

**The frontier, F**, is the list of the crawl's entries in the order found: the crawl's URL first, then the entries
of its sitemaps, in the order the sitemaps are read and the order each lists them, then the links followed, at the
commit of the batch of their page, in the order of their pages in F and of each page's links. An entry is appended
when it is in the scope, robots allows it (or the override), it is not in F already, and F holds fewer than `pages at
most`; when F is full, the seeding ends. Each entry is one message of the topic, in F's order: its position is the first 128 bits
of the SHA-256 of its canonical URL, as 32 lower-case hex digits.

**A message** holds the entry's record (content key `crawl`), JSON that dc writes, with its URL, how it was found
(`start`, `sitemap` or `link`), its depth, the sitemap's `lastmod` when it gave one, `from`, the position of the
page whose link it is, `"robots":"overridden"` when the override let it through or lifted a directive of its page, its
`links` ([Links](#links)), and what came of it:

| `outcome` | What came of the entry |
|---|---|
| `stored` | A document of a kind the crawl keeps: the message holds it too, raw (content key `document`), with its manifest entry (URL, kind, size, SHA-256, the answer's headers, the final URL after redirects). |
| `unchanged` | Only in a [recrawl](#a-recrawl): the document an earlier crawl stored. The message does not hold it; the record says where it is. |
| `not-kept` | A document of another kind: fetched and not stored. |
| `noindex` | A document whose page or `X-Robots-Tag` says `noindex`: fetched and not stored; its links are read. |
| `gone` | 404 or 410. |
| `refused` | Another 4xx (a 401 after the login was renewed too), a 1xx, a 3xx dc does not follow, or an answer dc cannot decode (with its `code`). |
| `failed` | A 5xx, a 429 or no answer, after the attempts the host's retry budget allows. |
| `too-large` | A body over the most a body may be (`response.too-large`). |
| `redirect` | A redirect dc does not follow, with its `code`: `crawl.left-scope` (a hop out of the scope), `crawl.disallowed` (a hop to a URL its origin's `robots.txt` disallows, with no override), `redirect.loop`, `redirect.too-many`, `redirect.https-to-http`, `redirect.bad-location` or `address.refused`. |

A record's manifest entry has the resource type `record` and no URL, kind or HTTP info: it is dc's, not the site's.

**Batches and commits.** F is cut into batches of 16 entries. The entries of a batch are fetched at once, as many as
the run's places (`data.collector.worker.threads`), and written in F's order; the stream is never more than one batch
past the last commit. When every entry of a batch is written, its commit record is written to the page topic (content
key `commit`, under a position that names the crawl, its fingerprint and the commit's number): the batch's place in
F, the links it appended (`appended`, each with `from`), the final URLs of redirects it saw (`seen`, their positions),
how many entries in a row that failed it ends with, those of the batches before it counted on (`failing`, when there
are any), and whether F is exhausted (`ended`): F is exhausted when the batch is its last and appended no link. The seeding's records come first: the entries it appended, at most 16 384 a
record, the sitemaps it read with what came of each (`read`, `incomplete`, `cut`, `gone`, `refused`, `redirect`,
`too-large`, `out-of-scope`, `disallowed`, `too-deep`, `too-many`), and on the last, `seeded`. Every record names the
rule of the canonical form it was written by.

**Resume.** A run after one that was stopped, failed or ended by the task's limit replays the commit records and
starts at the batch after the last commit: it fetches that batch's entries again, and writes only those after the
topic's last position, so each entry is one message, once, in F's order. A seeding that did not end is read again
from the start, and writes only what it had not. A crawl resumes only from a store that keeps content (`rawdata`):
it reads its page topic back, which the `discarding` store cannot give.

**The run fails**, writing nothing of the entry, when its host blocks it (the signals of its `limits`), at the tenth
entry in a row that failed (`data.collector.crawl.failures-in-a-row`), and when a sitemap cannot be read (5xx, 429,
no answer). The entries in a row that failed are counted in F's order across runs: a resume goes on from the number
the last commit record ends with, so a site that is still down fails the resume about where the run before it would
have gone on failing (an entry fetched again counts by its new answer), whatever batch that run stopped in. A failure names a host or a key, never a path or a query.

**Limits.** A host of the scope that the text gives no `limits` has the crawl's defaults: at most 2 at once
(`data.collector.limits.crawl-default.at-once`), a start every half second (`.spacing`), starting with one. A
`robots.txt` and a sitemap are not read for the size of their answer (`blocked when body under`); a document is. The
task's `limit` counts the entries started: at it no entry starts, and the batch it cut does not commit, so a later run
fetches that batch again. `read-ahead` is not a crawl's.

| Key | Default | What it sets |
|---|---|---|
| `data.collector.crawl.max-pages` | 10 000 | The most entries of a crawl: of one without `pages at most`, and the most a text may say. |
| `data.collector.crawl.robots-override-hosts` | none | The hosts a `robots allow` may apply on, exact or `*.example.no`, joined with `,`. |
| `data.collector.crawl.max-crawl-delay` | `PT30S` | The longest `crawl-delay` a crawl keeps to; a longer one fails the run at its start. |
| `data.collector.crawl.failures-in-a-row` | 10 | The entries in a row, in F's order, that failed, at which the run fails. |
| `data.collector.limits.crawl-default.at-once` | 2 | At most at once at a host of the scope without `limits`. |
| `data.collector.limits.crawl-default.spacing` | `PT0.5S` | The least time between two starts at such a host. |

## A recrawl

A recrawl is a crawl into a new topic that is told the topic of an earlier crawl to compare with, and stores only what
changed. The earlier topic is a setting of the task, not a word of the text: `PUT /tasks?previous=<topic>`
([REST API](../rest-api.md#put-tasks)), or `previous(topic)` of the worker's builder. The recrawl writes a topic of its
own, so the text's topic names one (`topic "site-${run}"`, with `run` given by the task).

Before it sends anything, the run reads the earlier topic and its pages topic from its content store. They must hold an
ended crawl of the same name, else the run fails. The earlier crawl may itself be a recrawl.

A recrawl is a crawl: its frontier is built from the text and the site as they are now, nothing is taken from the
earlier frontier, `robots.txt`, the scope, `keep` and a page's directives hold as they say now, and every entry is a
message with its record. What differs is an entry whose document the earlier crawl has (its outcome there `stored` or
`unchanged`). Its outcome is `unchanged`, with no document, in three cases:

- **Its answer is a `2xx` with the same bytes** (the SHA-256 of the document), which the crawl would store.
- **The source answers `304`.** dc asks with `If-None-Match` and `If-Modified-Since`, from the `ETag` and
  `Last-Modified` the source gave. They go only to the URL whose answer gave them: for an entry that was redirected, to
  the final URL, not to the hops before it. A source for which the text or the worker writes either header gets none
  from dc.
- **No request is needed**, only with `revisit after n days`: the entry's sitemap gives the `lastmod` it gave then, and
  the entry was last asked for fewer than `n` days before this crawl started. An entry without a `lastmod` is asked
  for.

**The record** of an `unchanged` entry has `document`, with the `topic` and `position` of the message that holds the
document (through a chain of recrawls, the crawl that stored it, so that topic is kept as long as a recrawl points to
it); `sha-256`; the `etag` and `last-modified` the next recrawl asks with; and `final-url` when it was redirected. Its
`status` is `304` or the `2xx`, and is not there when nothing was asked.

**Asked in full.** Without a body, dc knows of a page only what the earlier record says. So it asks with no condition,
whatever `revisit after` says, and compares the bytes, when

- the earlier crawl was of other values (another URL, scope, sitemaps, `follow`, `keep`, bound, override or fetcher),
  whose record may read the page otherwise;
- the crawl follows links and the page is HTML with more links than its record lists (4096);
- the URL the entry was redirected to is outside the scope now, or disallowed.

**The links of an unchanged page** without a body are those its earlier record lists, each given this crawl's own fate,
so the frontier is what a full crawl would give. The directives of a `304`'s `X-Robots-Tag` hold, as of any answer; a
`noindex` there gives the outcome `noindex`.

**Everything else is asked for anew**: an entry the earlier crawl had no document of (`failed`, `gone`, `refused`,
`redirect`, `too-large`, `noindex`, `not-kept`), and one that is new. An entry the site no longer lists or links is not
in the frontier, so it has no message.

**With a fetcher** (`fetch with`), an HTML page is rendered again and compared by the SHA-256 of what was rendered,
and its links are read from that: its `HEAD` carries no conditions, as a `304` would say that the source's HTML is the
same, not what its scripts show. A rendering that differs in one byte is stored again. For a document the fetcher does
not render (a PDF and the like), the `HEAD` carries the conditions, and a `304` there ends the entry. `revisit after`
leaves a rendered page unasked as it does any entry: the text says how long that is safe.

**Time.** Only `revisit after` reads the clock. A crawl with it keeps in the record of each `stored` and `unchanged`
entry `requested`, when the document was last asked for: the time the crawl that asked started, to the second. It keeps
its own start in its first commit record (`started`), so a resumed run decides as the run would have. The earlier crawl
must have had `revisit after` for the next to leave an entry unasked. An entry nothing was asked for neither counts as
a failed entry in a row nor ends the count.

**Resume.** A recrawl resumes as a crawl does, with the same `previous`, and reads the earlier topics again. The first
commit record of a recrawl, and of a crawl with `revisit after`, has `base`, the fingerprint of its values without
`previous` and `revisit after`.

What the earlier records say of each entry is held in memory while the run lasts; the lists of links are in a temporary
file, encrypted with a key that is only in memory. A recrawl needs a content store that keeps content (`rawdata`).

## A dry run of a crawl

`POST /specifications/dry-run?function=site` ([REST API](../rest-api.md#post-specificationsdry-run)) tries one entry of
a crawl against a saved response, with nothing sent and nothing stored: the crawl's URL, or the argument `url` (a URL
of the scope), at the depth of the argument `depth` (0 when it is not given; a crawl takes no other argument). It
fetches the entry as a run does, from the saved response, and gives what the run would write: the record and the
document, and in `crawl` its outcome, kind, the directives of its page (`noindex`, `nofollow`, `overridden`) and its
links with their fates, against a frontier that holds the entry alone. `robots.txt` is not read, so no URL is
`disallowed`, and `crawl.robots` says so; no sitemap is read, no link is followed and no redirect is followed (its
outcome is `redirect`, with the code `redirect.dry-run`). A crawl with `fetch with` is tried the same way: no `HEAD`
is asked and no fetcher is called, and the saved response stands for what would fetch the entry, so a saved rendered
page shows the links a run reads from it. A dry run takes no earlier topic.

## Checks on the model

dc checks a crawl before it runs, with the checks of [`api`](api.md#checks-on-the-model) (`check.unknown-auth`,
`check.not-for-host` on its URL, `check.no-source` on each value that starts with `/`). A value is checked when the text
writes it whole, without a name or a call in it (and, when it starts with `/`, with the source's URL written whole);
a value a parameter fills is checked when the run starts.

- **`crawl.not-alone`**: a crawl beside another function.
- **`crawl.not-a-prefix`**: a `within`, an `except` or a `robots allow` that is not an absolute `http` or `https` URL
  with a host, without user information and without a fragment; or an `except` that does not start with its
  `within`.
- **`crawl.out-of-scope`**: the crawl's URL outside the scope, a sitemap of an origin that is none of the scope's, or
  a `robots allow` that reaches nothing of the scope; checked when every `within` and `except` is written whole.
- **`crawl.unknown-kind`**: a kind in `keep` that is not one dc tells.
- **`crawl.region-not-css`**: the query of `follow links in` is not one query of `css`, without `|` or `input`.
- **`crawl.secret`**: a value of a crawl that reads a secret, a setting or a call, directly, through a parameter, or,
  when it starts with `/`, through the source's URL. A crawl writes its URLs to the stream, so they read none.
- **`model.duplicate-kind`** and **`model.out-of-range`**: a kind written twice in `keep`, and a `pages at most`, a
  depth of `follow` or the days of `revisit after` below 1, when the text is read.
- **`model.duplicate-sitemap`**: a source written twice in `sitemaps from`: `robots`, or the same URL. Reading the
  text finds one written the same way; the compile finds two URLs written whole whose canonical forms are the same
  (`"/sitemap.xml"` and `"https://www.example.no/sitemap.xml"` under that source).

## Blocks and words

### Blocks

<!-- generated blocks -->
| Block | What it is | Its lines, in order | Has one at least of |
|---|---|---|---|
| `crawl` | The login of a crawl, the fetcher of its HTML pages, its scope, where its URLs come from besides its own (its sitemaps, the links it follows, or both), the kinds it keeps, its bound, when a recrawl asks again, and where it overrides robots.txt. | the login, then the fetcher, then the scope, then where URLs come from, then what is kept, then the bound, then recrawls, then robots | a source of URLs |
<!-- end generated blocks -->

### Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `crawl` | `specification`, the functions | `"crawl" name value "{" crawl-block "}"` |  | A function that crawls a web site: it starts at its URL, takes the URLs of the sitemaps it names and of the links it follows, fetches each document of its scope once, and stores the kinds it keeps. It is the only function of its specification. |
| `within` | `crawl`, the scope | `"within" value [ "except" value { "," value } ]` | required | A prefix of the scope: a URL is in the scope when its canonical form starts with the canonical form of a within and with none of its excepts; a plain prefix, so "/docs/" is a folder and "/docs" takes /docs-old too. dc fetches nothing outside the scope. |
| `sitemaps` | `crawl`, where URLs come from | `"sitemaps" "from" ( "robots" \| value ) { "," ( "robots" \| value ) }` | once | The sitemaps whose entries the crawl takes, read in the order written: robots, the Sitemap lines of the robots.txt of each origin of the scope, or a sitemap's URL. dc guesses no sitemap. A sitemap of an origin outside the scope is not read. |
| `follow` | `crawl`, where URLs come from | `"follow" "links" [ "in" query ] "to" "depth" number` | once | Follows the links of the HTML pages the crawl fetches: the a and area elements with an href, as the HTML standard has them, each resolved against the page's base and in canonical form; a link of a page at depth d is at depth d + 1, and is fetched when it is in the scope, robots.txt allows it, it is not seen and its depth is at most the one written. A link whose rel holds nofollow is not followed, nor any link of a page whose robots meta or X-Robots-Tag says nofollow; a page that says noindex is not stored. With in, only the links inside what the css query matches are read. |
| `keep` | `crawl`, what is kept | `"keep" name { "," name }` | once; without it: `every kind` | The kinds of document the crawl stores, each told by its Content-Type, then by its first bytes, never by its URL; a document of another kind is fetched and not stored. |
| `pages` | `crawl`, the bound | `"pages" "at" "most" number` | once; without it: `the most the operator sets` | The most entries the crawl fetches; it ends when it has as many. Above the most the operator sets, the run fails at its start. |
| `revisit` | `crawl`, recrawls | `"revisit" "after" number "days"` | once; without it: `every entry is asked` | How long a recrawl, a run told an earlier crawl's topic to compare with, takes an entry for unchanged without asking for it: one whose sitemap gives the lastmod it gave then, and that was last asked for fewer than this many days before the recrawl started. An entry without a lastmod is asked for all the same. |
| `robots` | `crawl`, robots | `"robots" "allow" value` |  | Overrides robots for a URL under the prefix, on a host the operator lists for it (data.collector.crawl.robots-override-hosts): the URL is fetched although the robots.txt of its origin disallows it, and a page's noindex and nofollow do not hold. A prefix that is an origin's root bypasses that origin's robots.txt: one that cannot be read does not fail the run, and the sitemaps the crawl names are read whatever it says. It never lifts a crawl-delay of a robots.txt that can be read, or a limit. For one's own services. |
<!-- end generated words -->

### Words of api it takes

<!-- generated takes -->
| Word | Of | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|---|
| `fetch` | `api` | `crawl`, the fetcher | `"fetch" "with" name "(" [ fetch-option { "," fetch-option } ] ")"` | once | The fetcher the crawl's HTML pages are fetched through, with its options, in place of http, dc's own: each entry is asked first with a HEAD through http, and an answer of HTML, or a 405 or 501, is fetched again through the fetcher, while any other answer is fetched through http, as is robots.txt and every sitemap. The fetcher is given the entry's URL and the headers dc adds, never the source's, and follows no redirect: dc follows each one under the scope and robots.txt. A crawl through another fetcher has no login. |
<!-- end generated takes -->

## Codes

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `model.duplicate-function` | Two functions with the same id. |
| `model.duplicate-kind` | A kind written twice in keep. |
| `model.duplicate-sitemap` | A source written twice in sitemaps from: robots, or a sitemap's URL written in full whose canonical form is that of one before it. |
| `model.out-of-range` | A pages at most, a depth of follow links, or the days of a revisit after, below 1. |
| `check.no-source` | A URL or a prefix written with / first in a specification without a source. |
| `crawl.not-alone` | A crawl beside another function: a crawl is the only function of its specification. |
| `crawl.not-a-prefix` | A within, an except or a robots allow, written in full, that is not an absolute http or https URL with a host, without user information and without a fragment; or an except that does not start with its within. |
| `crawl.out-of-scope` | The crawl's URL, a sitemap's URL (its origin) or a robots allow, written in full, outside the scope. |
| `crawl.region-not-css` | A follow links in whose query is not one query of css: the regions of a page are read as HTML. |
| `crawl.unknown-kind` | A kind in keep that is not a kind of document dc tells. |
| `crawl.secret` | A value of a crawl that reads a secret, a setting or a call, directly, through a parameter or through the source's URL: a crawl's URLs are written to the stream. |
<!-- end generated codes -->
