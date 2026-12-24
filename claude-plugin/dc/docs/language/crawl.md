---
title: "crawl 1"
description: "The reference of crawl 1, the language feature that crawls a web site."
order: 3
---

# crawl 1: crawling a web site

<!-- generated about -->
| | |
|---|---|
| Feature | `crawl` |
| Version | 1 |
| Kind | domain |
| Uses line | `uses crawl 1` |
| Builds on | `api` |
| JSON document | [`crawl-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/crawl-1.json) |
<!-- end generated about -->

This document is the reference of `crawl 1`, the language [feature](../glossary.md#feature) that crawls a web site. It
describes the grammar of a crawl, the rules of each keyword, what each keyword does when the crawl runs, the record dc
writes for each URL, a recrawl, the dry run of a crawl, and its diagnostic codes. It is for people who write crawls and
need the exact rule. [Crawling a site](../user/crawling.md) is the guide: it shows how to write a crawl, try it and run
it, step by step.

A [crawl](../glossary.md#crawl) is a function of a specification. It starts at a URL, discovers more URLs from the
sitemaps it names and from the links of its pages, stays within a [scope](../glossary.md#scope) the specification
declares, obeys `robots.txt`, fetches each document in its scope once and stores the document kinds it keeps, byte for
byte as the site served them. `crawl` builds on [`api`](api.md): the source, its headers and its `limits` are `api`'s,
so a specification with a crawl names both on its [uses line](../glossary.md#uses-line) (`uses api 1, crawl 1`). The
block of a crawl takes one keyword of `api`, `fetch with`, and [`auth`](auth.md) adds one line to it, `auth name`.

## An example

Acme's web site and its file server. The crawl reads the sitemaps that the site's `robots.txt` lists and one more,
follows the links of its pages to depth 2, and keeps four document kinds. It stops at 5000 URLs, lets a recrawl skip
requesting a URL for a week, and overrides `robots.txt` for one folder:

```dc
specification AcmeSite "The web site of Acme" {
  uses api 1, crawl 1
  topic "acme-site-${run}"
  parameter run = "1"

  source "https://www.example.com" {
    limits {
      at most 2 at once
      blocked when body under 2 KB
    }
    limits for "https://files.example.com" {
      at most 1 at once
    }
  }

  crawl site "/" {
    within "/" except "/sign-in", "/search"
    within "https://files.example.com/"
    sitemaps from robots, "/sitemap-extra.xml"
    follow links to depth 2
    keep html, pdf, docx, xlsx
    pages at most 5000
    revisit after 7 days
    robots allow "/data/"
  }
}
```

A site whose `robots.txt` lists no sitemap names its sitemap explicitly:

```dc
specification AcmeSite "A site with sitemaps of its own" {
  uses api 1, crawl 1
  topic "acme-site"

  source "https://www.example.com"

  crawl site "/" {
    within "/"
    sitemaps from "/sitemap.xml"
  }
}
```

A site without sitemaps is crawled from its start URL and the links of its pages. With `in css 'main'` the crawl reads
only the links inside the page's `main` element, so it does not follow the links of its menus. The query is a
[`css`](../extensions/css.md) query, so the uses line names `css 1`:

```dc
specification AcmeSite "A site without sitemaps" {
  uses api 1, crawl 1, css 1
  topic "acme-site"

  source "https://www.example.com"

  crawl site "/" {
    within "/"
    follow links in css 'main' to depth 3
  }
}
```

Each of these specifications passes validation.

## Grammar

The grammar is written in the notation of [the core's grammar](core.md#grammar). `crawl` adds a crawl to the `function`
of [`api`](api.md#grammar):

```ebnf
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

`fetch` is the `fetch with` line of [`api`'s grammar](api.md#grammar), which a crawl takes. [`auth`'s
grammar](auth.md#grammar) adds `crawl-line = "auth" name ;`.

`value` is the core's: a string interpolated with the specification's parameters. A setting, a secret or a call is a
value too, and a crawl refuses each of them (`crawl.secret`). `query` is `api`'s: a query in a language that the uses
line names. A crawl accepts only one `css` query (`crawl.region-not-css`).

After `sitemaps from`, `robots` is the keyword unless a `.` follows it. `robots.url('x')` is a call of a function of a
provider named `robots`, which the uses line must name.

## Syntax rules

**Line order.** The lines of a crawl appear in this order: `auth`, then `fetch with`, then the `within` lines, then
`sitemaps` and `follow` (in either order), then `keep`, then `pages at most`, then `revisit after`, then the
`robots allow` lines. A line that appears after a line it should precede is an error, `syntax.out-of-order`, and the
specification is invalid. This crawl writes `follow` before `within`:

<!-- mistake: syntax.out-of-order -->
```dc
specification AcmeSite "Out of order" {
  uses api 1, crawl 1
  topic "acme-site"

  source "https://www.example.com"

  crawl site "/" {
    follow links to depth 2
    within "/"
  }
}
```

The image's validation of the file, saved as `order.dc`, reports one [diagnostic](../glossary.md#diagnostic):

```console
$ docker run --rm -v "$PWD/order.dc:/order.dc:ro" \
    --entrypoint java data-collector:dev @/opt/dc/check.args /order.dc
/order.dc: ERROR syntax.out-of-order (specification) [170-176] at /order.dc:9:5: 'within' belongs before where URLs come from of the crawl
```

[Check a specification](../user/specifications.md#check-a-specification) describes the command further.

**Required and single lines.** A crawl has at least one `within`, and at least one source of URLs besides its start URL:
a `sitemaps` line, a `follow` line, or both. A crawl without them is refused with `syntax.missing`, as in
`the crawl 'site' has no 'within' and source of URLs (sitemaps, follow), which it must have`. `auth`, `fetch with`,
`sitemaps`, `follow`, `keep`, `pages at most` and `revisit after` are allowed once each; a second is `syntax.repeated`.
`within` and `robots allow` repeat. The [keyword table](#keywords) states this for each keyword.

**One rule for `/`.** A crawl value that starts with `/` (its URL, a `within`, an `except`, a sitemap or a
`robots allow`) is appended to the source's URL, as an `api` URL is. Under the source `"https://www.example.com"`,
`"/search"` is `https://www.example.com/search`. A specification without a source cannot use such a value
(`check.no-source`), and its crawl writes each URL in full.

**A crawl is the only function of its specification** (`crawl.not-alone`). A crawl determines the order of its topic and
of its page topic, and a feed beside it would interleave with them. Collect a site and an API with two specifications.
One function is allowed beside it: a [journey](journey.md) in a browser, the specification's start, with no steps on its
page, that provides the session for the crawl's login. [A site behind a
login](../user/crawling.md#a-site-behind-a-login) shows such a specification. These rules apply:

- The journey only logs in and writes nothing. The crawl runs with the session's cookies, which are sent to the login's
  origins only.
- The rules of a journey's browser apply: the operator's allowed origins and an encrypted topic ([A login from a
  journey](journey.md#a-login-from-a-journey)).
- Each run, including a resume, runs the journey again, so it requires the person again. A crawl that outlives the
  session ends with `login.expired`.
- The crawl's fingerprint includes the name of its login. A crawl with a login has no `fetch with`
  (`fetch.credentials`), so it fetches through `http`.
- A dry run of the crawl tries only its entry, and the journey does not run.

Not finished: when a journey accompanies the crawl, validation skips the crawl, so its values, its queries and its
fetcher are not validated, by `POST /specifications/validate` or by `PUT /tasks`. An invalid query, such as
`follow links in css 'a[[['`, passes, and so does a crawl with `fetch with` beside `auth`. Validate the crawl first in a
separate specification, without the journey and its login.

**Parameters.** A crawl declares no parameters. The specification's parameters are interpolated into its values, and a
task sets them ([Start a task](../user/rest-api.md#start-a-task)). A topic with a parameter, such as
`"acme-site-${run}"`, gives each crawl of a site a separate topic, which a recrawl requires ([A recrawl](#a-recrawl)).

**Conformance.** A keyword of `crawl` needs `crawl` on the uses line (`spec.not-in-uses`, at the first such keyword),
and a crawl needs `api` too. The query of `follow links in` needs its language on the uses line (`spec.not-in-uses`).

## The canonical form of a URL

dc requests, compares and stores each URL of a crawl in its [canonical form](../glossary.md#canonical-url), according to
rule 1. Every record of a crawl names the rule it was written with (`"rule": 1`). The rule:

1. Leading and trailing C0 controls and spaces are removed, as is every tab, CR and LF, as in the WHATWG URL standard.
2. A reference is resolved against its base by RFC 3986 section 5.2.
3. The scheme is lower-cased. A crawl accepts only `http` and `https` URLs. A URL with user information is rejected.
4. The host is lower-cased, an internationalised domain name is converted to its A-label (`blåbær.example` is
   `xn--blbr-roah.example`), and a trailing dot is removed. No name is resolved. These hosts have no canonical form, so
   a crawl rejects a URL with one:
   - a host with a UTS 46 deviation character (`ß`, `ς`, the zero width joiner U+200D or the zero width non-joiner
     U+200C), which dc's IDNA2003 maps to other letters and so to another domain;
   - a host name written with more than 8192 characters, escapes counted as written;
   - a host whose last label is a number (digits, or `0x` and hex digits) and that is not four decimal numbers from 0 to
     255 without leading zeros (`127.0.0.1` is one; `0x7f.0.0.1`, `2130706433` and `127.1` are not).

   An IPv6 address is written as specified in RFC 5952.
5. The default port (80, 443) is dropped, and an empty path is `/`.
6. In the path and the query, percent-encoding is normalised (hex digits in upper case, an encoded unreserved
   character decoded, RFC 3986 section 6.2.2). Characters that a URI cannot contain are percent-encoded as UTF-8: a
   space, ``"<>\^`{|}``, `[` and `]`, a `%` that starts no escape, and every character outside ASCII.
7. Dot segments are removed from the path (RFC 3986 section 5.2.4), after the encoding is normalised, so `%2E%2E` is
   `..`.
8. The fragment is dropped. The query is kept as it is, never sorted and with no parameter removed.
9. A canonical URL is shorter than 2048 characters, the limit for a URL in a sitemap. A crawl rejects a longer one.

Canonicalising a canonical URL returns it unchanged. dc does not read `<link rel="canonical">`.

## Keyword reference

Each keyword of a crawl, in line order. The [keyword table](#keywords) summarises them.

### `crawl`

<!-- fragment -->
```dc
crawl site "/" {
  within "/"
  follow links to depth 2
}
```

`crawl` declares a function, `site` here, and the URL of its first entry. The URL must be in the scope, or validation
refuses it (`crawl.out-of-scope`); a URL that is not an `http` or `https` URL that a crawl can fetch is refused with the
same code. The function's id must be unique in the specification (`model.duplicate-function`).

### `within`

<!-- fragment -->
```dc
within "/docs/" except "/docs/old/", "/docs/draft/"
within "/docs-archive/"
```

Each `within` line is a URL prefix of the scope, with the sub-prefixes it excludes after `except`. A URL is in the scope
when its canonical form starts with the canonical form of the prefix of a `within` line and with none of that line's
excepts. The prefixes are plain string prefixes: `"/docs/"` is a folder, and `"/docs"` also matches `/docs-old`.

- A prefix is an absolute `http` or `https` URL with a host, without user information and without a fragment, after the
  rule for `/` is applied (`crawl.not-a-prefix`).
- An except starts with the prefix of its `within` (`crawl.not-a-prefix`).
- Every `within` names its origin, so the origins of a crawl are known before it runs. dc reads `robots.txt` for each of
  them, and its [address guard](../glossary.md#address-guard) treats them as hosts the specification writes.

dc fetches nothing outside the scope: no entry, no link and no redirect hop.

### `sitemaps from`

<!-- fragment -->
```dc
sitemaps from robots, "/sitemap-extra.xml"
```

`sitemaps from` names the [sitemaps](../glossary.md#sitemap) whose entries the crawl adds, read in the order written.
`robots` stands for the `Sitemap:` lines of the `robots.txt` of each origin of the scope, in the order of the scope and
of each file. A value is the URL of one sitemap. dc guesses no sitemap: a site whose `robots.txt` lists none names its
sitemap explicitly (`sitemaps from "/sitemap.xml"`).

The validation rules:

- A source appears once in the line (`model.duplicate-sitemap`): `robots` once, and a URL once. Parsing detects two URLs
  written identically. Validation of the specification detects two URLs written in full whose canonical forms are equal
  (`"/sitemap.xml"` and `"https://WWW.example.com:443/sitemap.xml"` under the source `"https://www.example.com"`).
- A sitemap's URL is in an origin of the scope (`crawl.out-of-scope`, when the specification writes the URL and every
  `within` in full).

When the crawl runs:

- A sitemap is read only when its origin is one of the scope's. Its redirects are followed only to the origins of the
  scope.
- A sitemap that the specification names (or an index lists) is read only where `robots.txt` allows it, or where a
  `robots allow` covers it. A sitemap that a `robots.txt` lists is allowed by that listing.
- An index's sitemaps are read depth first, in the index's order, each sitemap once a run, and at most 1000 sitemaps a
  run. A sitemap that the specification or a `robots.txt` names is at depth 0, one an index lists is one level deeper.
  An index at depth 2 is read, and the sitemaps it lists are not.
- A sitemap is XML (a `urlset` or a `sitemapindex`) or a plain list of URLs in UTF-8, one per line, either of them
  gzip-compressed or not. dc detects the format from the first bytes. It reads at most 50 000 entries and 50 MiB
  uncompressed of a sitemap, as the standard specifies, and keeps the entries read before a limit. A sitemap with a
  DOCTYPE is refused.
- An entry is added only when its host is the host of its sitemap, it is in the scope, and `robots.txt` allows it or a
  `robots allow` covers it. Its `lastmod` is stored in its record.
- A sitemap that returns 404, 410 or another 4xx is skipped. One that returns 5xx or 429, or does not respond after all
  attempts, fails the run.

### `follow links`

<!-- fragment -->
```dc
// every link of a page, to depth 2
follow links to depth 2
```

<!-- fragment -->
```dc
// only the links inside the page's main element, to depth 3
follow links in css 'main' to depth 3
```

`follow links` reads the links of each HTML page the crawl fetches (a 2xx response of the kind `html`) and follows those
that pass the rules below. The depth is a whole number from 1 (`model.out-of-range`). The crawl's URL and each sitemap
entry are at depth 0, and a link on a page at depth d is at depth d + 1.

- **A page's links** are its `<a href>` and `<area href>` elements, in document order, parsed according to the HTML
  standard. The page is decoded with the charset of its byte order mark, else of its `Content-Type`, else of a
  `<meta charset>` in its first 1024 bytes, else UTF-8. Each `href` is resolved against the page's URL after its
  redirects, or against the page's first `<base href>`, and canonicalised.
- **A region.** With `in css '...'`, only the links inside the elements the query matches are read, in their order. The
  query is one `css` query, without a `|` (`crawl.region-not-css`).
- **Any kind.** A link to a PDF, an image or any other kind is followed like a link to a page. Only HTML is parsed for
  links.
- **At most 1024 new entries** come from one page. A link past that limit, or past the limit of `pages at most`, is
  `cut`.

Every link the crawl reads gets one fate. The fates are decided in frontier order, so the same specification and the
same site give the same fates regardless of timing:

| Fate | The link |
|---|---|
| `followed` | is added to the frontier at its batch's commit, one level deeper than its page, and fetched |
| `seen` | is in the frontier already, is waiting for a commit, or is the final URL of a redirect dc fetched |
| `out-of-scope` | is outside every `within`; a link to a loopback, private or metadata address is outside the scope, since the specification writes none |
| `excepted` | is under an `except` of the `within` it is in |
| `disallowed` | is disallowed for the crawl by its origin's `robots.txt`, and no `robots allow` covers it |
| `too-deep` | would be deeper than the depth of `follow links` |
| `nofollow` | has `rel="nofollow"`, or is on a page that declares `nofollow` |
| `cut` | would exceed a limit: 1024 new entries from one page, or `pages at most` entries in the frontier and among the links that wait for a commit |
| `not-a-url` | is not an `http` or `https` URL a crawl can fetch (`mailto:`, `javascript:`, a malformed URL) |

**Page directives.** Every crawl reads the robots directives of its pages, whether it follows links or not: an
`X-Robots-Tag` header of any response, for every crawler or for `data-collector`
(`X-Robots-Tag: data-collector: noindex`), and in an HTML page a `<meta name="robots">` or a
`<meta name="data-collector">`. `noindex` stores no document; the entry's outcome is `noindex`, and its links are still
read. `nofollow` follows none of the page's links. `none` is both. A `robots allow` overrides them, and a link's
`rel="nofollow"` too.

### `keep`

<!-- fragment -->
```dc
keep html, pdf, docx, xlsx
```

`keep` names the document kinds the crawl stores. A document of another kind is fetched and not stored. Without `keep`,
every kind is stored. dc determines a document's kind from its `Content-Type`, and from its first bytes when that is
missing or `application/octet-stream`, never from its URL.

The kinds are `html`, `xml`, `json`, `text`, `other`, `pdf`, `docx`, `xlsx`, `pptx`, `png`, `jpeg`, `gif`, `webp`,
`gzip`, `zip` and `binary`. Another name is refused (`crawl.unknown-kind`), and so is a kind written twice
(`model.duplicate-kind`).

### `pages at most`

<!-- fragment -->
```dc
pages at most 5000
```

`pages at most n` is the maximum number of entries the crawl fetches, a whole number from 1 (`model.out-of-range`). The
crawl ends when its frontier contains that many and each is fetched. Without the line, the limit is the operator's
maximum, `data.collector.crawl.max-pages`. A number above the operator's maximum fails the run at its start
([Crawls](../user/configuration.md#crawls)).

### `revisit after`

<!-- fragment -->
```dc
revisit after 7 days
```

`revisit after n days` lets a [recrawl](../glossary.md#recrawl) treat an entry as unchanged without requesting it. This
applies to an entry whose sitemap has the same `lastmod` as in the earlier crawl, and that was last requested fewer than
n days before the recrawl started. An entry without a `lastmod` is requested. The number is a whole number from 1
(`model.out-of-range`). The earlier crawl must have had the line too, since only then does dc record the time of each
request ([A recrawl](#a-recrawl)).

### `robots allow`

<!-- fragment -->
```dc
robots allow "/data/"
```

`robots allow` overrides `robots.txt` under a prefix, for your own services. A URL under the prefix is fetched although
its origin's `robots.txt` disallows it, and a page's `noindex` and `nofollow` and a link's `rel="nofollow"` do not apply
there. The record of an entry that the override allowed, or whose directive it overrode, has `"robots": "overridden"`.

- The prefix is written like a `within` prefix (`crawl.not-a-prefix`), and covers part of the scope
  (`crawl.out-of-scope`).
- The override applies only on a host that the operator lists in `data.collector.crawl.robots-override-hosts` (exact
  hosts, or `*.example.com`; none by default). At the start of a run every host that a `robots allow` applies to must be
  listed, or the run fails before it sends anything. A specification never overrides `robots.txt` without the operator.
- **A whole origin.** A `robots allow` of an origin's root (`robots allow "/"`, or
  `robots allow "https://files.example.com/"`) bypasses that origin's `robots.txt`. An unreachable one does not fail the
  run, and the sitemaps the crawl names are read regardless of its rules.
- The override never lifts the `crawl-delay` of a `robots.txt` that can be read, nor a host's limits.

[The robots.txt override for your own site](../user/crawling.md#the-robotstxt-override-for-your-own-site) shows a run
with it.

### `fetch with`

```dc
specification AcmeSite "Through a browser" {
  uses api 1, crawl 1, browser 1
  topic "acme-site"

  source "https://www.example.com"

  crawl site "/" {
    fetch with browser(wait = 'networkidle', selector = 'main a')
    within "/"
    follow links to depth 2
  }
}
```

`fetch with` is an `api` keyword, which the block of a crawl takes. It names the [fetcher](../glossary.md#fetcher) for
the crawl's HTML pages and its options. Without it, a crawl fetches everything through `http`, dc's own client. The
fetcher is a plug-in, such as `browser`, which renders a page in Lightpanda ([Pages made by
scripts](../user/crawling.md#script-rendered-pages-the-browser)).

The uses line names the fetcher. A feature the server does not have is refused there (`spec.unknown-feature`), and a
name that is not a fetcher, such as `css`, is refused with `fetch.unknown`.

- **A `HEAD` first.** dc first sends a `HEAD` for each entry through `http`, with the rules of a `GET`: the host
  limiter, each redirect in the scope and allowed by `robots.txt`, and the address guard. An HTML response (a 2xx with
  an HTML `Content-Type`), or a 405 or a 501, which a site returns when it does not support `HEAD`, makes dc fetch the
  entry through the fetcher. Any other response makes dc fetch it through `http`. So a PDF, `robots.txt` and every
  sitemap go through `http`.
- Only the `Content-Type` of the `HEAD` response decides, since a `HEAD` has no body. A page served without a
  `Content-Type`, or as `application/octet-stream`, is fetched through `http` and never rendered.
- A `HEAD` that returns 5xx or 429, or gets no response, is retried as a `GET` would be, within the host's retry budget,
  and then fails the entry.
- **The fetcher returns** the document, which gets the same record as through `http`. Its links are read from the
  returned document, so links that a page's scripts generate are followed. The fetcher follows no redirect. dc follows
  each one, hop by hop, with the same fetcher and the same rules. A final URL that differs from the request's is checked
  like a redirect hop (the scope, then `robots.txt`, then the address guard), and fails the entry as the hop would.
- **No credentials.** The fetcher receives the entry's URL and the headers dc adds, never the source's headers. A crawl
  with both `auth` and `fetch with` is refused before it runs (`fetch.credentials`), since a fetcher may send its own
  requests, which dc cannot sign.
- **The limiter** counts the `HEAD` and the fetch, each an attempt at the host's [gate](../glossary.md#gate).
- **The fetcher's own requests**, such as for a page's scripts and images, are admitted by the host limiter like dc's
  own requests, when the fetcher asks dc for admission first, as `browser` does. They are not restricted to the scope or
  by `robots.txt`, and go to the page's origin or where the address guard allows
  ([`browser 1`](../extensions/browser.md#a-pages-requests-and-the-host-limiter)).
- **A page, not a session.** A crawl's fetcher renders pages. `browser` renders them with its default engine,
  Lightpanda. Its engine `chromium` opens a [journey](journey.md#the-fetcher-of-a-journey)'s session and fails every
  page a crawl passes to it, although the specification passes validation.
- The fetcher is part of the crawl's fingerprint, so a crawl resumes only with the same `fetch with` line. So is the
  name of its login.

### `auth`

```dc
specification AcmeCustomers "The customer pages of Acme" {
  uses api 1, crawl 1, auth 1, jq 1
  topic "acme-customers"

  source "https://www.example.com"

  auth customer {
    post "/login" {
      body form "user=reader"
      next token = jq '.token'
    }
    header Authorization = "Bearer ${token}"
  }

  crawl site "/" {
    auth customer
    within "/"
    follow links to depth 2
  }
}
```

`auth` is a keyword of [`auth`](auth.md), the first line of a crawl. It names the [login](../glossary.md#login) whose
session every request of the crawl uses, including `robots.txt` and the sitemaps, when the request goes to the origin of
the source's URL or to an origin the login lists. A crawl with `auth` has no `fetch with` (`fetch.credentials`).
[Logins](../user/logins.md) describes how to write one.

## A run

A crawl runs as a [task](../glossary.md#task), started with `PUT /tasks`. [Running, stopping and
resuming](../user/crawling.md#running-stopping-and-resuming) shows it. [The engine](https://github.com/descoped/data-collector-project/blob/master/docs/developer/engine.md) describes
how the code implements this section.

### The start

Before it sends anything, a run interpolates the parameters into the crawl's values, canonicalises each, and validates
the parameter-filled values as specification validation checks the values written in full. It checks the operator's
limits (`pages at most`, and the hosts of each `robots allow`). An invalid value, or an exceeded limit, fails the run.
Its message names the crawl, the line and a host, never a path or a query.

The run then reads the page topic, `<topic>-pages`:

- A page topic whose commit records belong to this crawl, with the same fingerprint, is resumed ([Resume](#resume)). A
  crawl whose last record says it ended starts nothing, and the run ends immediately.
- A page topic of another crawl, or of this crawl with other values, fails the run
  (`The topic contains another crawl than site, or this crawl with other values: give the run a new topic`). The values
  form the crawl's [fingerprint](../glossary.md#fingerprint): its id, its URL, its `within` and `except` lines, its
  sitemaps, its `follow links`, its `keep`, its page limit (its `pages at most`, or the operator's
  `data.collector.crawl.max-pages` when it has none), its `robots allow` lines, its fetcher, its login, its
  `revisit after`, and for a recrawl the earlier topic.
- A topic with messages and no commit record fails the run.

Then the run reads `/robots.txt` of each origin of the scope (RFC 9309), in the order of the scope, with the crawl's
login where it applies, through the [host limiter](../glossary.md#host-limiter), and following at least five redirects
(the larger of five and `data.collector.http.redirects.max`) to any origin the address guard allows.

- The response at the end of the redirects applies. A 2xx is parsed, at most 500 KiB of it. A 4xx other than 429 means
  the site has no file, and allows everything.
- An unreachable file (a 5xx, a 429, no response after all attempts, a redirect not followed) fails the run before
  anything is written, unless a `robots allow` of the origin's root bypasses it.
- The crawl obeys the groups of the file that name `data-collector`, else those of `*`.
- A `crawl-delay` sets the minimum interval between two requests to its host. A delay longer than
  `data.collector.crawl.max-crawl-delay` fails the run.

Last, the run seeds its [frontier](../glossary.md#frontier) with its URL and the entries of its sitemaps.

### The frontier and positions

The frontier is the list of the crawl's entries in discovery order: the crawl's URL first, then the entries of its
sitemaps, in the order the sitemaps are read and the order each lists them, then the followed links, added at the commit
of their page's batch, in the frontier order of their pages and the document order of each page's links. An entry is
added when it is in the scope, `robots.txt` allows it (or a `robots allow` covers it), it is not in the frontier
already, and the frontier contains fewer than the limit. When the frontier is full, seeding ends.

Each entry is one message of the topic, in frontier order. Its [position](../glossary.md#position) is the first 128 bits
of the SHA-256 of its canonical URL, written as 32 lower-case hex digits, so a URL has the same position in every topic.

### Each entry

Each entry is fetched with a `GET` like an `api` request: with the source's headers, the crawl's login where it applies,
the host limiter, the address guard, body decoding and the maximum body size. dc follows each redirect itself, one hop
at a time. Each hop stays in the scope and is allowed by its origin's `robots.txt` (or covered by a `robots allow`), and
dc checks it before sending it. The final URL of a redirect is marked seen immediately: a later link to it has the fate
`seen`, and it is never fetched as a separate entry. A URL that is in the frontier before the redirect is fetched stays
an entry of its own, so its document is stored at its own position and again at the position of the redirected URL. dc
knows where a redirect ends only once it has fetched it, and each entry keeps the document its URL gave.

A document of a kind the crawl keeps is stored as the site served it. dc converts nothing and never poses as a browser.

### The record of an entry

Each message contains the entry's record, under the [content key](../glossary.md#content-key) `crawl`: JSON that dc
writes, with its fields in this order. `rule`, the canonicalisation rule; `url`, the canonical URL requested; `found`,
how it was discovered (`start`, `sitemap` or `link`); `depth`; `lastmod`, when its sitemap had one; `from`, the position
of the page that contains the link; `outcome`; `status`, when there was a response; `kind`, of a document read; `code`,
of a redirect not followed or a body refused; `"robots": "overridden"`, when a `robots allow` allowed it or overrode a
directive of its page; and `links`, of a page whose links the crawl read: `total`, their number, and `listed`, the first
4096, each with its URL and fate. A record of a recrawl has more fields ([A recrawl](#a-recrawl)).

| `outcome` | Result for the entry |
|---|---|
| `stored` | A document of a kind the crawl keeps. The message contains it too, under the content key `document`, with its manifest entry. |
| `unchanged` | Only in a recrawl: the document an earlier crawl stored. The message does not contain it, and the record states where it is. |
| `not-kept` | A document of another kind, fetched and not stored. |
| `noindex` | A document whose page or `X-Robots-Tag` declares `noindex`, fetched and not stored. Its links are read. |
| `gone` | A 404 or 410 response. |
| `refused` | Another 4xx (including a 401 after the login was renewed), a 1xx, a 3xx dc does not follow, or a body dc cannot decode. |
| `failed` | A 5xx, a 429 or no response, after the attempts the host's retry budget allows. |
| `too-large` | A body larger than the maximum body size (`response.too-large`). |
| `disallowed` | A URL that the `robots.txt` this run read disallows, although an earlier run added it to the frontier according to the `robots.txt` that run read. No request was sent: no document, no links. It neither counts as a failed entry nor resets the failure count. |
| `redirect` | A redirect dc does not follow, with its `code` (below). |

The manifest entry of a `stored` document has its URL, kind, size, SHA-256, the response headers and the final URL after
redirects. A `refused` entry with a body dc cannot decode has its `code`. The `code` of a `redirect` is one of these:

- `crawl.left-scope`, a hop out of the scope;
- `crawl.disallowed`, a hop to a URL its origin's `robots.txt` disallows;
- `redirect.loop`, `redirect.too-many`, `redirect.https-to-http`, `redirect.bad-location` or `address.refused`.

The manifest entry of a record has the resource type `record` and no URL, kind or HTTP information, since dc wrote the
record, not the site.

### Batches and commit records

The frontier is split into batches of 16 entries. The entries of a batch are fetched concurrently, up to the run's
concurrency (`data.collector.worker.threads`), and written in frontier order. The topic is never more than one batch
past the last commit record. When every entry of a batch is written, dc writes the batch's [commit
record](../glossary.md#commit-record) to the page topic, under the content key `commit`. It contains the batch's
position in the frontier, the links it added (`appended`, each with `from`), the final URLs of the redirects it saw
(`seen`), the number of consecutive failed entries it ends with (`failing`), and whether the frontier is exhausted
(`ended`): the batch is the last and added no link.

The seeding records come first: the entries it added, at most 16 384 per record, and the sitemaps it read, each with its
result (`read`, `incomplete`, `cut`, `gone`, `refused`, `redirect`, `too-large`, `out-of-scope`, `disallowed`,
`too-deep` or `too-many`). The last of them says `seeded`.

### Resume

A run after one that was stopped, failed or ended at the task's `limit` [resumes](../glossary.md#resume) when it gets
the same specification, the same parameters and the same topic. It replays the commit records and starts at the batch
after the last commit. It fetches that batch's entries again and writes only those after the topic's last position, so
each entry is one message, written once, in frontier order. An unfinished seeding reads its sitemaps again from the
start and writes only what it had not written.

Every run re-reads `robots.txt`, and applies it to the frontier entries from an earlier run as it does to new links. An
entry that the file now disallows is not requested: its message is a record with the outcome `disallowed`, at its place
in frontier order, as a redirect to the same URL is refused with `crawl.disallowed`.

A crawl resumes only from a [content store](../glossary.md#content-store) that persists content, such as `rawdata`,
since it reads its page topic back. With `rawdata.client.provider=discard` there is nothing to read back.

### When a run fails

The run fails, and writes nothing for the current entry, when:

- a host blocks it ([A block](../user/limits.md#a-block));
- a `robots.txt` or a sitemap cannot be read;
- the crawl's [login](#auth) fails, including a renewal after a `401`: the message names the login, and a later run
  resumes from the last commit;
- ten consecutive entries fail (`data.collector.crawl.failures-in-a-row`). An entry fails on a 5xx, a 429 or no
  response.

Fewer consecutive failed entries than that are written with the outcome `failed`. Consecutive failures are counted in
frontier order across runs: a resume continues from the count in the last commit record. An entry dc did not request in
a recrawl neither counts as a failure nor resets the count.

### Limits per host

Every request of a crawl is queued at dc's host limiter, like an `api` request ([Rate limits per
host](../user/limits.md)). A host of the scope for which the specification declares no `limits` gets the crawl defaults:
at most 2 concurrent requests (`data.collector.limits.crawl-default.at-once`), a minimum interval of half a second
between request starts (`.spacing`), and an initial concurrency of one. `blocked when body under` never applies to the
response size of a `robots.txt`, a sitemap or a `HEAD`; it applies to a document's. [A crawl's request
rate](../user/crawling.md#a-crawls-request-rate) shows them in operation, and
[Configuration](../user/configuration.md#crawls) lists the keys.

Of the [task settings](../user/rest-api.md#task-settings), a crawl reads `limit`, `debug` and `previous`, never
`read-ahead`. The `limit` counts started entries: once it is reached no entry starts, and the interrupted batch does not
commit, so a later run fetches that batch again.

## A recrawl

A recrawl is a crawl into a new topic that is given an earlier crawl's topic, and stores only what changed. The earlier
topic is the task setting `previous` (`PUT /tasks?previous=<topic>`), never a keyword of the specification. A recrawl
writes a separate topic, so the specification's topic includes a parameter (`topic "acme-site-${run}"`). A task with
`previous` on a specification without a crawl, or with `previous` equal to its own topic, is refused.

Before it sends anything, the run reads the earlier topic and its page topic from its content store. They must contain
an ended crawl of the same name, or the run fails. The earlier crawl may itself be a recrawl.

A recrawl is a crawl. Its frontier is built from the specification and the site as they are now, and nothing is taken
from the earlier frontier. `robots.txt`, the scope, `keep` and page directives apply as they are now, and every entry is
a message with its record. The difference is for an entry whose document the earlier crawl has (its outcome there
`stored` or `unchanged`). Its outcome is `unchanged`, with no document, in three cases:

- **The response is a 2xx with identical bytes**, by the SHA-256 of the document, for a document the crawl would store.
- **The source returns 304.** dc sends a conditional request with `If-None-Match` and `If-Modified-Since`, from the
  `ETag` and `Last-Modified` the source returned. They are sent only to the URL whose response had them: for an entry
  that was redirected, the final URL. When the specification or the worker sets either header for a source, dc sends
  neither header to that source.
- **No request is needed**, only with `revisit after n days`: the entry's sitemap has the same `lastmod` as then, and
  the entry was last requested fewer than n days before this crawl started.

**The record of an `unchanged` entry** has `document`, with the `topic` and `position` of the message that contains the
document. Through a chain of recrawls that is the crawl that stored it, so keep a topic as long as a later recrawl
points to it. The record has the `sha-256`, the `etag` and `last-modified` for the next recrawl's conditional request,
and `final-url` when the entry was redirected. Its `status` is 304 or the 2xx, and is missing when no request was sent.
A crawl with `revisit after` keeps `requested` in the record of each `stored` and `unchanged` entry: the start time, to
the second, of the crawl that last requested it.

**Unconditional requests.** Without a body, dc knows about a page only what the earlier record contains. So it sends an
unconditional request, regardless of `revisit after`, and compares the bytes, when:

- the earlier crawl had other values (another URL, scope, sitemaps, `follow links`, `keep`, page limit, `robots allow`
  or fetcher);
- the crawl follows links, and the page is HTML with more links than its record lists (4096);
- the URL the entry was redirected to is now outside the scope, or disallowed.

**The links of an unchanged page** without a body are those its earlier record lists, each given this crawl's own fate,
so the frontier is the same as a full crawl would produce. The directives of a 304's `X-Robots-Tag` apply, and a
`noindex` there gives the outcome `noindex`.

**With `fetch with`**, an HTML page is rendered again and compared by the SHA-256 of the rendering, and its links are
read from it. Its `HEAD` is unconditional, since a 304 means only that the source's HTML is unchanged and says nothing
about what its scripts render. A rendering that differs in one byte is stored again. For a document the fetcher does not
render, such as a PDF, the `HEAD` is conditional, and a 304 there ends the entry. `revisit after` leaves a rendered page
unrequested as it does any entry.

**Everything else is requested unconditionally**: an entry for which the earlier crawl has no document (`failed`,
`gone`, `refused`, `redirect`, `too-large`, `disallowed`, `noindex`, `not-kept`), and a new one. An entry the site no
longer lists or links is not in the frontier, so it has no message.

**Time.** Only `revisit after` reads the clock. A crawl with it records its own start time in its first commit record
(`started`), so a resumed run decides as the previous run would have. The first commit record of a recrawl, and of a
crawl with `revisit after`, has `base`, the fingerprint of its values without `previous` and `revisit after`.

**Resume.** A recrawl resumes like a crawl, with the same `previous`, and reads the earlier topics again. The earlier
records' data about each entry is held in memory while the run lasts. The link lists are in a temporary file of the run,
encrypted with a key that exists only in memory, and deleted at the end. A recrawl needs a content store that persists
content, such as `rawdata`.

[Recrawling](../user/crawling.md#recrawling-storing-only-what-changed) shows a recrawl and its records.

## A dry run of a crawl

`POST /specifications/dry-run?function=site` tries one entry of a crawl against a saved response, sending and storing
nothing ([Try one page](../user/rest-api.md#try-one-page)). The entry is the crawl's URL, or the argument `url`, a URL
in the scope, at the depth of the argument `depth`, a whole number from 0 (0 when it is not given). A crawl accepts no
other argument.

The [dry run](../glossary.md#dry-run) fetches the entry as a run does, from the saved response, and returns what the run
would write: the record and the document, and in `crawl` the entry's outcome, kind, page directives (`noindex`,
`nofollow`, `overridden`) and links with their fates, against a frontier that contains only the entry.

- `robots.txt` is not read, so no link is `disallowed`, and the response's `crawl.robots` says so.
- No sitemap is read, no link is followed, and no redirect is followed: the outcome of a saved redirect is `redirect`,
  with the code `redirect.dry-run`.
- With `fetch with`, no `HEAD` is sent and no fetcher is called. The saved response replaces the fetch of the entry, so
  a saved rendered page shows the links a run reads from it.
- A dry run takes no earlier topic.

## The model

A crawl is parsed into a `Crawl` of the model, a function type beside `Request` and `Feed`. The model is the parsed form
of a specification, which tools and embedding applications use ([Embedding dc](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md)):

| Record | Contains |
|---|---|
| `Crawl` | the crawl's id, its URL and each of its lines, below |
| `FollowLinks` | `depth`, 1 or more; `region`, the query whose matches contain the links read, or none for the whole page |
| `Within` | `prefix`, and `except`, the prefixes it excludes |
| `SitemapSource` | `RobotsSitemaps`, the `Sitemap:` lines of each `robots.txt` of the scope, or `SitemapUrl` with its `url` |

A `Crawl` contains:

- `id`, and `url`, the first entry;
- `login`, or none, and `fetch`, the fetcher of its HTML pages, or none for `http`;
- `within`, at least one, and `sitemaps`, at least one unless the crawl follows links;
- `follow`, or none, and `keep`, the kinds, empty for every kind;
- `pages`, the maximum number of entries, or none for the operator's maximum, and `revisit`, the days of
  `revisit after`, or none;
- `robotsAllow`, the prefixes of the override.

A validation diagnostic has an address, which the model's source map turns into a line and a column. The address of a
crawl is its id (`site`), and the parts under it are these, with indexes that start at 0:

| Line | Address or field |
|---|---|
| `auth` | the field `login` of the crawl |
| `fetch with` | `fetch`, each of its options under it as a request's are |
| `within` | `within[i]` (`site:within[0]`), its prefix the field `prefix` |
| `except` | `except[j]` under its `within` (`site:within[0]:except[0]`) |
| `sitemaps from` | `sitemaps[k]`, each source |
| `follow links` | `follow`, with the fields `depth` and `region` |
| `keep` | `keep[k]`, each kind |
| `pages at most` | `pages` |
| `revisit after` | `revisit` |
| `robots allow` | `robotsAllow[i]` |

## Validation before a run

dc validates a crawl when a specification is validated (`POST /specifications/validate`) and before a task runs, with
the checks of [`api`](api.md) too (`check.unknown-auth`, `check.not-for-host` on its URL, and `check.no-source` on each
value that starts with `/`). A value is validated when the specification writes it in full, without a name or a call in
it, and, when it starts with `/`, with the source's URL written in full. A parameter-filled value is validated when the
run starts. A specification with a parse error (a `syntax.*` or a `model.*` code) is not validated further, so a second
error may appear only after the first is fixed.

- **`crawl.not-alone`**: a crawl beside another function, other than a browser journey that provides the session for its
  login.
- **`crawl.not-a-prefix`**: a `within`, an `except` or a `robots allow` that is not an absolute `http` or `https` URL
  with a host, without user information and without a fragment; or an `except` that does not start with its `within`.
- **`crawl.out-of-scope`**: the crawl's URL outside the scope, a sitemap of an origin that is none of the scope's, or a
  `robots allow` that covers nothing in the scope; checked when every `within` and `except` is written in full.
- **`crawl.unknown-kind`**: a kind in `keep` that dc does not detect.
- **`crawl.region-not-css`**: the query of `follow links in` is not one `css` query, without a `|`.
- **`crawl.secret`**: a crawl value that reads a secret, a setting or a call, directly, through a parameter, or, when it
  starts with `/`, through the source's URL. A crawl writes its URLs to the stream, so they read none.
- **`model.duplicate-kind`** and **`model.out-of-range`**: a kind written twice in `keep`; a `pages at most`, a depth of
  `follow links` or the days of `revisit after` below 1. Parsing detects both.
- **`model.duplicate-sitemap`**: a source written twice in `sitemaps from`. Parsing detects `robots` twice, or a URL
  written twice identically; validation detects two URLs written in full whose canonical forms are equal.

Validating this crawl, whose scope is `/docs/` and whose sitemap and `robots allow` are of another origin, reports three
diagnostics:

<!-- mistake: crawl.out-of-scope -->
```dc
specification AcmeSite "Out of scope" {
  uses api 1, crawl 1
  topic "acme-site"

  source "https://www.example.com"

  crawl site "/" {
    within "/docs/"
    sitemaps from "https://files.example.com/sitemap.xml"
    robots allow "https://files.example.com/"
  }
}
```

| Code | Address | Message |
|---|---|---|
| `crawl.out-of-scope` | `site`, field `url` | The URL of the crawl site is not in its scope |
| `crawl.out-of-scope` | `site:sitemaps[0]` | The sitemap 1 of the crawl site is of the origin https://files.example.com, which is none of the scope's: https://www.example.com |
| `crawl.out-of-scope` | `site:robotsAllow[0]` | The robots allow 1 of the crawl site reaches nothing of the scope: it overrides robots only where the crawl fetches |

## Blocks and keywords

The tables below are generated from the tables the parser reads, like the JSON document of `crawl`.

### Blocks

<!-- generated blocks -->
| Block | Description | Lines, in order | Requires at least one |
|---|---|---|---|
| `crawl` | The crawl's login, the fetcher of its HTML pages, its scope, its additional URL sources (its sitemaps, the links it follows, or both), the document kinds it keeps, its page limit, when a recrawl requests an entry again, and where it overrides robots.txt. | the login, then the fetcher, then the scope, then the URL sources, then the kept kinds, then the page limit, then recrawls, then robots | a source of URLs |
<!-- end generated blocks -->

### Keywords

<!-- generated words -->
| Keyword | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|
| `crawl` | `specification`, the functions | `"crawl" name value "{" crawl-block "}"` |  | A function that crawls a web site: it starts at its URL, adds the URLs from the sitemaps it names and from the links it follows, fetches each document in its scope once, and stores the document kinds it keeps. It is the only function of its specification. |
| `within` | `crawl`, the scope | `"within" value [ "except" value { "," value } ]` | required | A URL prefix of the scope: a URL is in scope when its canonical form starts with the canonical form of a within and matches none of that within's excepts. The match is a plain string prefix, so "/docs/" is a folder and "/docs" also matches /docs-old. dc fetches nothing outside the scope. |
| `sitemaps` | `crawl`, the URL sources | `"sitemaps" "from" ( "robots" \| value ) { "," ( "robots" \| value ) }` | once | The sitemaps whose entries the crawl adds, read in the order written: robots, which means the Sitemap lines of the robots.txt of each origin in the scope, or a sitemap's URL. dc does not guess sitemap URLs, and does not read a sitemap whose origin is outside the scope. |
| `follow` | `crawl`, the URL sources | `"follow" "links" [ "in" query ] "to" "depth" number` | once | Follows the links of the HTML pages the crawl fetches: the a and area elements with an href, as the HTML standard defines them, each resolved against the page's base URL and canonicalized. A link on a page at depth d has depth d + 1, and is fetched when it is in scope, robots.txt allows it, it has not been seen and its depth is at most the written depth. dc does not follow a link whose rel contains nofollow, nor any link of a page whose robots meta or X-Robots-Tag contains nofollow; it does not store a page that declares noindex. With in, dc reads only the links inside the elements the css query matches. |
| `keep` | `crawl`, the kept kinds | `"keep" name { "," name }` | once; default: `every kind` | The document kinds the crawl stores. dc determines a document's kind from its Content-Type, then from its first bytes, never from its URL; a document of another kind is fetched but not stored. |
| `pages` | `crawl`, the page limit | `"pages" "at" "most" number` | once; default: `the operator's maximum` | The maximum number of entries the crawl fetches; the crawl ends when it reaches it. A value above the operator's maximum fails the run at its start. |
| `revisit` | `crawl`, recrawls | `"revisit" "after" number "days"` | once; default: `every entry is requested` | How long a recrawl, a run that compares with an earlier crawl's topic, treats an entry as unchanged without requesting it. This applies to an entry whose sitemap lists the same lastmod as before and that was last requested fewer than this many days before the recrawl started. An entry without a lastmod is always requested. |
| `robots` | `crawl`, robots | `"robots" "allow" value` |  | Overrides robots rules for URLs under the prefix, on a host the operator lists for the override (data.collector.crawl.robots-override-hosts): dc fetches the URL even though the robots.txt of its origin disallows it, and ignores a page's noindex and nofollow. A prefix that is an origin's root bypasses that origin's robots.txt: an unreadable robots.txt does not fail the run, and dc reads the sitemaps the crawl names regardless of its rules. The override never lifts a limit, or the crawl-delay of a readable robots.txt. Use it for your own services. |
<!-- end generated words -->

### Keywords taken from api

<!-- generated takes -->
| Keyword | Feature | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|---|
| `fetch` | `api` | `crawl`, the fetcher | `"fetch" "with" name "(" [ fetch-option { "," fetch-option } ] ")"` | once | The fetcher for the crawl's HTML pages, with its options, used instead of http, dc's built-in fetcher. dc first sends a HEAD through http for each entry. A response of HTML, a 405 or a 501 is fetched again through the named fetcher; every other response, robots.txt and every sitemap are fetched through http. The fetcher receives the entry's URL and the headers dc adds, never the source's headers, and follows no redirect: dc follows each redirect within the scope and robots.txt. A crawl with another fetcher has no login. |
<!-- end generated takes -->

## Codes

<!-- generated codes -->
| Code | Meaning |
|---|---|
| `model.duplicate-function` | Two functions with the same id. |
| `model.duplicate-kind` | A kind written twice in keep. |
| `model.duplicate-sitemap` | A source written twice in sitemaps from: robots, or a sitemap URL written in full whose canonical form equals that of an earlier one. |
| `model.out-of-range` | A pages at most, a depth of follow links, or the days of a revisit after, below 1. |
| `check.no-source` | A URL or a prefix written with / first in a specification without a source. |
| `crawl.not-alone` | A crawl with another function in the specification: a crawl is the only function, except for a browser journey that is the start, has no steps on its page and provides the session of the crawl's login. |
| `crawl.not-a-prefix` | A within, an except or a robots allow, written in full, that is not an absolute http or https URL with a host, without user information and without a fragment; or an except that does not start with its within. |
| `crawl.out-of-scope` | The crawl's URL, the origin of a sitemap's URL or a robots allow, written in full, is outside the scope. |
| `crawl.region-not-css` | A follow links in whose query is not a single css query: the regions of a page are parsed as HTML. |
| `crawl.unknown-kind` | A kind in keep that is not a document kind dc detects. |
| `crawl.secret` | A crawl value that reads a secret, a setting or a call, directly, through a parameter or through the source's URL: dc writes a crawl's URLs to the stream. |
<!-- end generated codes -->
