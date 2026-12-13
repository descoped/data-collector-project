---
title: "crawl 1"
description: "The reference of crawl 1, the feature of the specification language that crawls a web site."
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

This document is the reference of `crawl 1`, the [feature](../glossary.md#feature) of the specification language that
crawls a web site. It gives the grammar of a crawl, the rules of each of its words, what each word does when the crawl
runs, the record dc writes of each URL, a recrawl, the dry run of a crawl, and the codes of its checks. It is for
people who write crawls and want the exact rule. [Crawling a site](../user/crawling.md) is the guide: it shows how to
write a crawl, try it and run it, step by step.

A [crawl](../glossary.md#crawl) is a function of a specification. It starts at a URL, takes more URLs from the
sitemaps it names and from the links of its pages, keeps to a [scope](../glossary.md#scope) the text declares, obeys
`robots.txt`, fetches each document of its scope once and stores the kinds of document it keeps, as the site gave
them. `crawl` builds on [`api`](api.md): the source, its headers and its `limits` are `api`'s, so a text with a crawl
names both on its [uses line](../glossary.md#uses-line) (`uses api 1, crawl 1`). The block of a crawl takes one word
of `api`, `fetch with`, and [`auth`](auth.md) adds one line to it, `auth name`.

## An example

Acme's web site and its file server. The crawl takes the sitemaps that the site's `robots.txt` lists and one more,
follows the links of its pages to depth 2, and keeps four kinds of document. It stops at 5000 URLs, lets a recrawl
leave a URL unasked for a week, and overrides `robots.txt` for one folder:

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

A site whose `robots.txt` lists no sitemap names its sitemap itself:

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

A site without sitemaps is crawled from its URL and the links of its pages. With `in css 'main'` the crawl reads only
the links inside the page's `main` element, so the links of its menus are not followed. The query is a query of
[`css`](../extensions/css.md), so the uses line names `css 1`:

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

Each of these texts passes the check.

## Grammar

The grammar is written in the notation of [the core's grammar](core.md#grammar). `crawl` adds a crawl to the
`function` of [`api`](api.md#grammar):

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

`value` is the core's: a string that the specification's parameters fill in. A setting, a secret or a call is a value
too, and a crawl refuses each of them (`crawl.secret`). `query` is `api`'s: a query in a language that the uses line
names. A crawl takes one query of `css` only (`crawl.region-not-css`).

After `sitemaps from`, `robots` is the keyword unless a `.` follows it. `robots.url('x')` is a call of a function of a
provider named `robots`, which the uses line must name.

## The rules of a text

**The order of the lines.** The lines of a crawl stand in this order: `auth`, then `fetch with`, then the `within`
lines, then `sitemaps` and `follow` (in either order), then `keep`, then `pages at most`, then `revisit after`, then
the `robots allow` lines. A line before one that belongs before it is an error, `syntax.out-of-order`, and the text is
not valid. This crawl writes `follow` before `within`:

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

The image's check of the file, saved as `order.dc`, gives one [diagnostic](../glossary.md#diagnostic):

```console
$ docker run --rm -v "$PWD/order.dc:/order.dc:ro" \
    --entrypoint java data-collector:dev @/opt/dc/check.args /order.dc
/order.dc: ERROR syntax.out-of-order (specification) [170-176] at /order.dc:9:5: 'within' belongs before where URLs come from of the crawl
```

[Check a specification](../user/specifications.md#check-a-specification) tells more of the check.

**What a crawl must have, and what stands once.** A crawl has at least one `within`, and at least one source of URLs
besides its own URL: a `sitemaps` line, a `follow` line, or both. A crawl without them is refused with
`syntax.missing`, as in `the crawl 'site' has no 'within' and source of URLs (sitemaps, follow), which it must have`.
`auth`, `fetch with`, `sitemaps`, `follow`, `keep`, `pages at most` and `revisit after` stand once each; a second is
`syntax.repeated`. `within` and `robots allow` repeat. The [table of words](#words) says it for each word.

**One rule for `/`.** A value of a crawl that starts with `/` (its URL, a `within`, an `except`, a sitemap or a
`robots allow`) is the source's URL followed by it, as a URL of `api` is. Under the source
`"https://www.example.com"`, `"/search"` is `https://www.example.com/search`. A specification without a source has no
such value (`check.no-source`), and its crawl writes each URL whole.

**A crawl is the only function of its specification** (`crawl.not-alone`). A crawl decides the order of its topic
and of its page topic, and a feed beside it would mix them. A site and an API are collected by two specifications.
One function may stand beside it: a [journey](journey.md) in a browser, the specification's start, with no steps on
its page, that gives the crawl's login its session. [A site behind a login](../user/crawling.md#a-site-behind-a-login)
shows such a text. These rules hold for it:

- The journey only logs in and writes nothing. The crawl runs with the session's cookies, which go to the login's
  origins only.
- The rules of a journey's browser hold: the operator's allowed origins and an encrypted topic
  ([A login from a journey](journey.md#a-login-from-a-journey)).
- Each run, a resume too, runs the journey again, so it needs the person again. A crawl that outlives the session
  ends with `login.expired`.
- The crawl's fingerprint counts the name of its login. A crawl with a login has no `fetch with`
  (`fetch.credentials`), so it fetches through `http`.
- A dry run of the crawl tries its entry alone, and the journey does not run.

Not finished: when a journey stands beside the crawl, the check does not reach the crawl, so its values, its queries
and its fetcher are not checked, by `POST /specifications/validate` nor by `PUT /tasks`. A query with a mistake, such
as `follow links in css 'a[[['`, passes, and so does a crawl with `fetch with` beside `auth`. Check the crawl first in
a text of its own, without the journey and its login.

**Parameters.** A crawl takes no parameters of its own. The specification's parameters fill its values, and a task
gives them their values ([Start a task](../user/rest-api.md#start-a-task)). A topic that a parameter fills, as
`"acme-site-${run}"`, lets each crawl of a site have a topic of its own, which a recrawl needs
([A recrawl](#a-recrawl)).

**Conformance.** A word of `crawl` needs `crawl` on the uses line (`spec.not-in-uses`, at the first such word), and a
crawl needs `api` too. The query of `follow links in` names its language on the uses line (`spec.not-in-uses`).

## The canonical form of a URL

dc requests, compares and keeps each URL of a crawl in its [canonical form](../glossary.md#canonical-url), by rule 1.
Every record of a crawl names the rule it was written by (`"rule": 1`). The rule:

1. The C0 controls and spaces at its ends are dropped, and every tab, CR and LF in it, as the WHATWG URL standard
   does.
2. A reference is resolved against its base by RFC 3986 section 5.2.
3. The scheme is in lower case. Only `http` and `https` are URLs of a crawl. A URL with user information is not one.
4. The host is in lower case, an internationalised domain name is its A-label (`blåbær.example` is
   `xn--blbr-roah.example`), and a trailing dot is dropped. No name is looked up. These hosts have no canonical form,
   so a URL with one is no URL of a crawl:
   - a host with a deviation character of UTS 46 (`ß`, `ς`, the zero width joiner U+200D or the zero width non-joiner
     U+200C), which dc's IDNA2003 maps to other letters and so to another domain;
   - a host name written with more than 8192 characters, escapes counted as written;
   - a host whose last label is a number (digits, or `0x` and hex digits) and that is not four decimal numbers from 0
     to 255 without leading zeros (`127.0.0.1` is one; `0x7f.0.0.1`, `2130706433` and `127.1` are not).

   An IPv6 address is written as RFC 5952 says.
5. The default port (80, 443) is dropped, and an empty path is `/`.
6. In the path and the query, percent-encoding is normalised (hex digits in upper case, an encoded unreserved
   character decoded, RFC 3986 section 6.2.2). What a URI cannot hold is percent-encoded as UTF-8: a space,
   ``"<>\^`{|}``, `[` and `]`, a `%` that starts no escape, and every character outside ASCII.
7. Dot segments are removed from the path (RFC 3986 section 5.2.4), after the encoding is normalised, so `%2E%2E` is
   `..`.
8. The fragment is dropped. The query is kept as it is, never sorted and with no parameter removed.
9. A canonical URL is shorter than 2048 characters, as a URL in a sitemap is. A longer one is no URL of a crawl.

The canonical form of a canonical form is itself. dc does not read `<link rel="canonical">`.

## The words

Each word of a crawl, in the order its lines stand. The [table of words](#words) gives the same in short.

### `crawl`

<!-- fragment -->
```dc
crawl site "/" {
  within "/"
  follow links to depth 2
}
```

`crawl` names a function, `site` here, and the URL of its first entry. The URL is in the scope, or the check refuses
it (`crawl.out-of-scope`); a URL that is no `http` or `https` URL a crawl can fetch is refused with the same code. The
function's id must be unique in the specification (`model.duplicate-function`).

### `within`

<!-- fragment -->
```dc
within "/docs/" except "/docs/old/", "/docs/draft/"
within "/docs-archive/"
```

Each `within` line is a prefix of the scope, with the prefixes under it that it leaves out after `except`. A URL is in
the scope when its canonical form starts with the canonical form of the prefix of a `within` line and with none of
that line's excepts. The prefixes are plain text: `"/docs/"` is a folder, and `"/docs"` also takes `/docs-old`.

- A prefix is an absolute `http` or `https` URL with a host, without user information and without a fragment, after
  the rule for `/` (`crawl.not-a-prefix`).
- An except starts with the prefix of its `within` (`crawl.not-a-prefix`).
- Every `within` names its origin, so the origins of a crawl are known before it runs. dc reads `robots.txt` for each
  of them, and its [address guard](../glossary.md#address-guard) counts them as hosts the text writes.

dc fetches nothing outside the scope: no entry, no link and no hop of a redirect.

### `sitemaps from`

<!-- fragment -->
```dc
sitemaps from robots, "/sitemap-extra.xml"
```

`sitemaps from` names the [sitemaps](../glossary.md#sitemap) whose entries the crawl takes, read in the order written.
`robots` stands for the `Sitemap:` lines of the `robots.txt` of each origin of the scope, in the order of the scope and
of each file. A value is the URL of one sitemap. dc guesses no sitemap: a site whose `robots.txt` lists none names its
own (`sitemaps from "/sitemap.xml"`).

The rules of the text:

- A source stands once in the line (`model.duplicate-sitemap`): `robots` once, and a URL once. Two URLs written the same
  way are found when the text is read, and two written whole whose canonical forms are the same (`"/sitemap.xml"` and
  `"https://WWW.example.com:443/sitemap.xml"` under the source `"https://www.example.com"`) when the specification is
  checked.
- A sitemap's URL is of an origin of the scope (`crawl.out-of-scope`, when the text writes the URL and every `within`
  whole).

When the crawl runs:

- A sitemap is read only when its origin is one of the scope's. Its redirects are followed only to the origins of the
  scope.
- A sitemap the text names (or an index lists) is read only where `robots.txt` allows it, or where a `robots allow`
  takes it. A sitemap that a `robots.txt` lists is allowed by that listing.
- An index's sitemaps are read depth first, in the index's order, each sitemap once a run, and at most 1000 sitemaps a
  run. A sitemap the text or a `robots.txt` names is at depth 0, one an index lists one deeper. An index at depth 2 is
  read, and the sitemaps it lists are not.
- A sitemap is XML (a `urlset` or a `sitemapindex`) or a plain list of URLs in UTF-8, one a line, either of them
  compressed with gzip or not. dc tells which from its first bytes. It reads at most 50 000 entries and 50 MiB
  uncompressed of a sitemap, as the standard says, and keeps the entries before a limit. A sitemap with a DOCTYPE is
  refused.
- An entry is taken only when its host is the host of its sitemap, it is in the scope, and `robots.txt` allows it or
  a `robots allow` takes it. Its `lastmod` is kept in its record.
- A sitemap answered 404, 410 or another 4xx is skipped. One answered 5xx or 429, or not answered after the attempts,
  fails the run.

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

`follow links` reads the links of each HTML page the crawl fetches (an answer with a 2xx status, of the kind `html`)
and follows those that pass the rules below. The depth is a whole number from 1 (`model.out-of-range`). The crawl's URL
and each entry of a sitemap are at depth 0, and a link of a page at depth d is at depth d + 1.

- **The links of a page** are its `<a href>` and `<area href>` elements, in the page's order, read as the HTML standard
  reads them. The page is read in the charset of its byte order mark, else of its `Content-Type`, else of a
  `<meta charset>` in its first 1024 bytes, else UTF-8. Each `href` is resolved against the page's URL after its
  redirects, or against the page's first `<base href>`, and put in the canonical form.
- **A region.** With `in css '...'`, only the links inside the elements the query matches are read, in their order.
  The query is one query of `css`, without a `|` (`crawl.region-not-css`).
- **Any kind.** A link to a PDF, an image or any other kind is followed as a link to a page is. Only HTML is read for
  links.
- **At most 1024 new entries** come from one page. A link past that bound, or past the bound of `pages at most`, is
  `cut`.

Every link the crawl reads gets one fate. The fates are decided in the order of the frontier, so the same text and the
same site give the same fates whatever the timing:

| Fate | The link |
|---|---|
| `followed` | is added to the frontier at its batch's commit, one deeper than its page, and fetched |
| `seen` | is in the frontier already, waits for a commit, or is the final URL of a redirect dc fetched |
| `out-of-scope` | is outside every `within`; a link to a loopback, private or metadata address is outside the scope, since the text writes none |
| `excepted` | is under an `except` of the `within` it is in |
| `disallowed` | is where its origin's `robots.txt` disallows the crawl, and no `robots allow` takes it |
| `too-deep` | would be deeper than the depth of `follow links` |
| `nofollow` | has `rel="nofollow"`, or is on a page that says `nofollow` |
| `cut` | would pass a bound: 1024 new entries from one page, or the frontier and the links that wait for a commit at `pages at most` |
| `not-a-url` | is no `http` or `https` URL a crawl can fetch (`mailto:`, `javascript:`, a broken URL) |

**What a page says of itself.** Every crawl reads the directives of its pages, whether it follows links or not: an
`X-Robots-Tag` header of any answer, for every crawler or for `data-collector` (`X-Robots-Tag: data-collector:
noindex`), and in an HTML page a `<meta name="robots">` or a `<meta name="data-collector">`. `noindex` stores no
document; the entry's outcome is `noindex`, and its links are still read. `nofollow` follows none of the page's links.
`none` is both. A `robots allow` lifts them, and a link's `rel="nofollow"` too.

### `keep`

<!-- fragment -->
```dc
keep html, pdf, docx, xlsx
```

`keep` names the kinds of document the crawl stores. A document of another kind is fetched and not stored. Without
`keep`, every kind is stored. dc tells the kind of a document from its `Content-Type`, and from its first bytes when
that is missing or `application/octet-stream`, never from its URL.

The kinds are `html`, `xml`, `json`, `text`, `other`, `pdf`, `docx`, `xlsx`, `pptx`, `png`, `jpeg`, `gif`, `webp`,
`gzip`, `zip` and `binary`. Another name is refused (`crawl.unknown-kind`), and so is a kind written twice
(`model.duplicate-kind`).

### `pages at most`

<!-- fragment -->
```dc
pages at most 5000
```

`pages at most n` is the most entries the crawl fetches, a whole number from 1 (`model.out-of-range`). The crawl ends
when its frontier holds as many and each is fetched. Without the line, the operator's most is the bound,
`data.collector.crawl.max-pages`. A number above the operator's most fails the run at its start
([Crawls](../user/configuration.md#crawls)).

### `revisit after`

<!-- fragment -->
```dc
revisit after 7 days
```

`revisit after n days` lets a [recrawl](../glossary.md#recrawl) take an entry for unchanged without asking for it: an
entry whose sitemap gives the `lastmod` it gave in the earlier crawl, and that was last asked for fewer than n days
before the recrawl started. An entry without a `lastmod` is asked for. The number is a whole number from 1
(`model.out-of-range`). The earlier crawl must have had the line too, since dc keeps the time of each request only
then ([A recrawl](#a-recrawl)).

### `robots allow`

<!-- fragment -->
```dc
robots allow "/data/"
```

`robots allow` overrides `robots.txt` under a prefix, for services of one's own. A URL under the prefix is fetched
although its origin's `robots.txt` disallows it, and a page's `noindex` and `nofollow` and a link's `rel="nofollow"`
do not hold there. The record of an entry that the override let through, or whose directive it lifted, has
`"robots": "overridden"`.

- The prefix is written as a `within` is (`crawl.not-a-prefix`), and reaches part of the scope
  (`crawl.out-of-scope`).
- The override applies only on a host that the operator lists in `data.collector.crawl.robots-override-hosts` (exact
  hosts, or `*.example.com`; none by default). At the start of a run every host a `robots allow` applies on must be
  listed, or the run fails before it sends anything. A text alone never overrides `robots.txt`.
- **A whole origin.** A `robots allow` of an origin's root (`robots allow "/"`, or
  `robots allow "https://files.example.com/"`) bypasses that origin's `robots.txt`. One that cannot be read does not
  fail the run, and the sitemaps the crawl names are read whatever it says.
- The override never lifts the `crawl-delay` of a `robots.txt` that can be read, nor the limits of a host.

[The override for a site of your own](../user/crawling.md#the-override-for-a-site-of-your-own) shows a run with it.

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

`fetch with` is `api`'s word, which the block of a crawl takes. It names the [fetcher](../glossary.md#fetcher) of the
crawl's HTML pages and its options. Without it, a crawl fetches everything through `http`, dc's own client. The
fetcher is a plug-in, such as `browser`, which renders a page in Lightpanda
([Pages made by scripts](../user/crawling.md#pages-made-by-scripts-the-browser)).

Its name is on the uses line. A feature the server does not have is refused there (`spec.unknown-feature`), and a
name that is no fetcher, such as `css`, is refused with `fetch.unknown`.

- **A `HEAD` first.** dc asks for each entry with a `HEAD` through `http`, with the rules of a `GET`: the host
  limiter, each redirect in the scope and where `robots.txt` allows it, and the address guard. An answer of HTML (a
  2xx whose `Content-Type` says HTML), or a 405 or a 501, which a site gives when it does not answer `HEAD`, fetches
  the entry through the fetcher. Any other answer fetches it through `http`. So a PDF, `robots.txt` and every sitemap
  go through `http`.
- The `HEAD` decides by its `Content-Type` alone, since it has no body. A page served without a `Content-Type`, or as
  `application/octet-stream`, is fetched through `http` and never rendered.
- A `HEAD` answered 5xx or 429, or not answered, is tried again as a `GET` would be, within the host's retry budget,
  and then fails the entry.
- **What the fetcher gives** is the document, with the same record as through `http`. Its links are read from what it
  gives, so a page whose scripts make its links is followed by those links. The fetcher follows no redirect. dc
  follows each one, hop by hop, with the same fetcher and the same rules. A final URL that differs from the request's
  is checked as a hop is (the scope, then `robots.txt`, then the address guard), and fails the entry as the hop would.
- **No credentials.** The fetcher is given the entry's URL and the headers dc adds, never the source's headers. A crawl
  with both `auth` and `fetch with` is refused before it runs (`fetch.credentials`), since a fetcher may make requests
  of its own, which dc cannot sign.
- **The limiter** counts the `HEAD` and the fetch, each an attempt at the host's [gate](../glossary.md#gate).
- **What the fetcher asks for on its own**, such as a page's scripts and images, waits for the host limiter as dc's
  own requests do, when the fetcher asks dc first, as `browser` does. It is not held to the scope or to `robots.txt`,
  and goes to the page's origin or where the address guard allows
  ([`browser 1`](../extensions/browser.md#a-pages-requests-and-the-host-limiter)).
- **A page, not a session.** A crawl's fetcher renders pages. `browser` renders them with its default engine,
  Lightpanda. Its engine `chromium` opens a [journey](journey.md#the-fetcher-of-a-journey)'s session and fails every
  page a crawl gives it, although the text passes the check.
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

`auth` is a word of [`auth`](auth.md), the first line of a crawl. It names the [login](../glossary.md#login) whose
session every request of the crawl sends, `robots.txt` and the sitemaps too, where the request goes to the origin of the
source's URL or to an origin the login lists. A crawl with `auth` has no `fetch with` (`fetch.credentials`).
[Logins](../user/logins.md) tells how to write one.

## A run

A crawl runs as a [task](../glossary.md#task), started with `PUT /tasks`. [Running, stopping and
resuming](../user/crawling.md#running-stopping-and-resuming) shows it. [The engine](https://github.com/descoped/data-collector-project/blob/master/docs/developer/engine.md) tells how
the code does what this section says.

### The start

Before it sends anything, a run fills in the crawl's values from the parameters, puts each in its canonical form, and
checks those a parameter filled as the check of the specification checks those the text writes whole. It checks the
operator's bounds (`pages at most`, and the hosts of each `robots allow`). A value that fails, or a bound that is
passed, fails the run. Its message names the crawl, the line and a host, never a path or a query.

The run then reads the page topic, `<topic>-pages`:

- A page topic whose commit records are of this crawl, with the same fingerprint, is resumed ([Resume](#resume)). A
  crawl whose last record says it ended starts nothing, and the run ends at once.
- A page topic of another crawl, or of this crawl with other values, fails the run (`The topic holds another crawl than
  site, or this crawl with other values: give the run a new topic`). The values are the crawl's
  [fingerprint](../glossary.md#fingerprint): its id, its URL, its `within` and `except` lines, its sitemaps, its
  `follow links`, its `keep`, its bound (its `pages at most`, or the operator's `data.collector.crawl.max-pages` when
  it has none), its `robots allow` lines, its fetcher, its login, its `revisit after`, and of a recrawl the earlier
  topic.
- A topic with messages and no commit record fails the run.

Then the run reads `/robots.txt` of each origin of the scope (RFC 9309), in the order of the scope, with the crawl's
login where it goes, through the [host limiter](../glossary.md#host-limiter), and through at least five redirects (the
larger of five and `data.collector.http.redirects.max`) to any origin the address guard allows.

- What counts is the answer at the end of the redirects. A 2xx is read, at most 500 KiB of it. Another 4xx than 429
  says the site has no file, and allows everything.
- A file that cannot be read (a 5xx, a 429, no answer after the attempts, a redirect not followed) fails the run
  before anything is written, unless a `robots allow` of the origin's root bypasses it.
- The crawl obeys the groups of the file that name `data-collector`, else those of `*`.
- A `crawl-delay` sets the least time between two requests to its host. One longer than
  `data.collector.crawl.max-crawl-delay` fails the run.

Last, the run seeds its [frontier](../glossary.md#frontier) with its URL and the entries of its sitemaps.

### The frontier and positions

The frontier is the list of the crawl's entries in the order dc found them: the crawl's URL first, then the entries
of its sitemaps, in the order the sitemaps are read and the order each lists them, then the links followed, added at
the commit of their page's batch, in the order of their pages in the frontier and of each page's links. An entry is
added when it is in the scope, `robots.txt` allows it (or a `robots allow` takes it), it is not in the frontier
already, and the frontier holds fewer than the bound. When the frontier is full, the seeding ends.

Each entry is one message of the topic, in the frontier's order. Its [position](../glossary.md#position) is the first
128 bits of the SHA-256 of its canonical URL, written as 32 lower-case hex digits, so a URL has the same position in
every topic.

### Each entry

Each entry is fetched with a `GET` as a request of `api` is: with the source's headers, the crawl's login where it
goes, the host limiter, the address guard, the decoding of the body and the most of a body. dc follows each redirect
itself, one hop at a time. Each hop stays in the scope and goes where its origin's `robots.txt` allows it (or a
`robots allow` takes it), and dc checks it before it sends it. The final URL of a redirect is seen at once: a link to
it later has the fate `seen`, and it is never fetched as an entry of its own.

A document of a kind the crawl keeps is stored as the site gave it. dc converts nothing and never poses as a browser.

### The record of an entry

Each message holds the entry's record, under the [content key](../glossary.md#content-key) `crawl`: JSON that dc
writes, with its fields in this order. `rule`, the rule of the canonical form; `url`, the canonical URL requested;
`found`, how it was found (`start`, `sitemap` or `link`); `depth`; `lastmod`, when its sitemap gave one; `from`, the
position of the page whose link it is; `outcome`; `status`, when it had an answer; `kind`, of a document read; `code`,
of a redirect not followed or a body refused; `"robots": "overridden"`, when a `robots allow` let it through or lifted
a directive of its page; and `links`, of a page whose links the crawl read: `total`, how many, and `listed`, the first
4096, each with its URL and fate. A record of a recrawl has more fields ([A recrawl](#a-recrawl)).

| `outcome` | What came of the entry |
|---|---|
| `stored` | A document of a kind the crawl keeps. The message holds it too, under the content key `document`, with its manifest entry. |
| `unchanged` | Only in a recrawl: the document an earlier crawl stored. The message does not hold it, and the record says where it is. |
| `not-kept` | A document of another kind, fetched and not stored. |
| `noindex` | A document whose page or `X-Robots-Tag` says `noindex`, fetched and not stored. Its links are read. |
| `gone` | An answer 404 or 410. |
| `refused` | Another 4xx (a 401 after the login was renewed too), a 1xx, a 3xx dc does not follow, or a body dc cannot decode. |
| `failed` | A 5xx, a 429 or no answer, after the attempts the host's retry budget allows. |
| `too-large` | A body over the most a body may be (`response.too-large`). |
| `disallowed` | A URL that the `robots.txt` this run read disallows, though an earlier run put it in the frontier under its own. Nothing was asked, no document, no links. It neither counts as a failed entry nor ends the count. |
| `redirect` | A redirect dc does not follow, with its `code` (below). |

The manifest entry of a `stored` document has its URL, kind, size, SHA-256, the answer's headers and the final URL
after redirects. A `refused` entry with a body dc cannot decode has its `code`. The `code` of a `redirect` is one of
these:

- `crawl.left-scope`, a hop out of the scope;
- `crawl.disallowed`, a hop to a URL its origin's `robots.txt` disallows;
- `redirect.loop`, `redirect.too-many`, `redirect.https-to-http`, `redirect.bad-location` or `address.refused`.

The manifest entry of a record has the resource type `record` and no URL, kind or HTTP information, since the record
is dc's and not the site's.

### Batches and commit records

The frontier is cut into batches of 16 entries. The entries of a batch are fetched at once, as many as the run's
places (`data.collector.worker.threads`), and written in the frontier's order. The topic is never more than one batch
past the last commit record. When every entry of a batch is written, dc writes the batch's
[commit record](../glossary.md#commit-record) to the page topic, under the content key `commit`. It holds the batch's
place in the frontier, the links it added (`appended`, each with `from`), the final URLs of the redirects it saw
(`seen`), how many entries in a row that failed it ends with (`failing`), and whether the frontier is exhausted
(`ended`): the batch is the last and added no link.

The records of the seeding come first: the entries it added, at most 16 384 a record, and the sitemaps it read, each
with what came of it (`read`, `incomplete`, `cut`, `gone`, `refused`, `redirect`, `too-large`, `out-of-scope`,
`disallowed`, `too-deep` or `too-many`). The last of them says `seeded`.

### Resume

A run after one that was stopped, failed or ended at the task's `limit` [resumes](../glossary.md#resume) when it is
given the same text, the same parameters and the same topic. It replays the commit records and starts at the batch
after the last commit. It fetches that batch's entries again and writes only those after the topic's last position, so
each entry is one message, once, in the frontier's order. A seeding that did not end reads its sitemaps again from the
start and writes only what it had not.

Every run reads `robots.txt` anew, and the entries the frontier holds from an earlier run are held to it as new links
are. One that the file now disallows is not asked for: its message is a record with the outcome `disallowed`, in its
place in the frontier's order, as a redirect to the same URL is refused with `crawl.disallowed`.

A crawl resumes only from a [content store](../glossary.md#content-store) that keeps content, such as `rawdata`, since
it reads its page topic back. The `discarding` store keeps nothing to read.

### When a run fails

The run fails, and writes nothing of the entry it was at, when:

- a host blocks it ([A block](../user/limits.md#a-block));
- a `robots.txt` or a sitemap cannot be read;
- the crawl's [login](#auth) fails, at a renewal after a `401` too: the message names the login, and a later run goes on
  from the last commit;
- the tenth entry in a row fails (`data.collector.crawl.failures-in-a-row`). An entry fails on a 5xx, a 429 or no
  answer.

Fewer failed entries than that are written with the outcome `failed`. The entries in a row that failed are counted in
the frontier's order across runs: a resume goes on from the number the last commit record ends with. An entry dc did
not ask for in a recrawl neither counts as a failure nor ends the count.

### Limits per host

Every request of a crawl waits for dc's host limiter, as a request of `api` does
([Being gentle with hosts](../user/limits.md)). A host of the scope that the text gives no `limits` has the crawl's
defaults: at most 2 at once (`data.collector.limits.crawl-default.at-once`) and a start every half second
(`.spacing`), starting with one at once. The size of the answer to a `robots.txt`, a sitemap or a `HEAD` is never read
for `blocked when body under`; that of a document is. [How fast a crawl asks](../user/crawling.md#how-fast-a-crawl-asks)
shows them at work, and [Configuration](../user/configuration.md#crawls) has the keys.

Of the [task settings](../user/rest-api.md#task-settings), a crawl reads `limit`, `debug` and `previous`, never
`read-ahead`. The `limit` counts the entries started: at it no entry starts, and the batch it cut does not commit, so
a later run fetches that batch again.

## A recrawl

A recrawl is a crawl into a new topic that is told the topic of an earlier crawl, and stores only what changed. The
earlier topic is the task setting `previous` (`PUT /tasks?previous=<topic>`), never a word of the text. A recrawl writes
a topic of its own, so the text's topic takes a parameter (`topic "acme-site-${run}"`). A task with `previous` on a
specification without a crawl, or with `previous` equal to its own topic, is refused.

Before it sends anything, the run reads the earlier topic and its page topic from its content store. They must hold an
ended crawl of the same name, or the run fails. The earlier crawl may itself be a recrawl.

A recrawl is a crawl. Its frontier is built from the text and the site as they are now, and nothing is taken from the
earlier frontier. `robots.txt`, the scope, `keep` and the directives of a page hold as they say now, and every entry
is a message with its record. The difference is an entry whose document the earlier crawl has (its outcome there
`stored` or `unchanged`). Its outcome is `unchanged`, with no document, in three cases:

- **The answer is a 2xx with the same bytes**, by the SHA-256 of the document, of a document the crawl would store.
- **The source answers 304.** dc asks with `If-None-Match` and `If-Modified-Since`, from the `ETag` and
  `Last-Modified` the source gave. They go only to the URL whose answer gave them: for an entry that was redirected,
  the final URL. A source for which the text or the worker writes either header gets neither from dc.
- **No request is needed**, only with `revisit after n days`: the entry's sitemap gives the `lastmod` it gave then,
  and the entry was last asked for fewer than n days before this crawl started.

**The record of an `unchanged` entry** has `document`, with the `topic` and `position` of the message that holds the
document. Through a chain of recrawls that is the crawl that stored it, so keep a topic as long as a later recrawl
points to it. It has the `sha-256`, the `etag` and `last-modified` the next recrawl asks with, and `final-url` when the
entry was redirected. Its `status` is 304 or the 2xx, and is missing when nothing was asked. A crawl with
`revisit after` keeps `requested` in the record of each `stored` and `unchanged` entry: the start of the crawl that
last asked for it, to the second.

**Asked in full.** Without a body, dc knows of a page only what the earlier record says. So it asks with no
condition, whatever `revisit after` says, and compares the bytes, when:

- the earlier crawl had other values (another URL, scope, sitemaps, `follow links`, `keep`, bound, `robots allow` or
  fetcher);
- the crawl follows links, and the page is HTML with more links than its record lists (4096);
- the URL the entry was redirected to is outside the scope now, or disallowed.

**The links of an unchanged page** without a body are those its earlier record lists, each given this crawl's own
fate, so the frontier is the one a full crawl would give. The directives of a 304's `X-Robots-Tag` hold, and a
`noindex` there gives the outcome `noindex`.

**With `fetch with`**, an HTML page is rendered again and compared by the SHA-256 of the rendering, and its links are
read from it. Its `HEAD` carries no conditions, since a 304 says that the source's HTML is the same and nothing of what
its scripts show. A rendering that differs in one byte is stored again. For a document the fetcher does not render,
such as a PDF, the `HEAD` carries the conditions, and a 304 there ends the entry. `revisit after` leaves a rendered page
unasked as it does any entry.

**Everything else is asked anew**: an entry the earlier crawl has no document of (`failed`, `gone`, `refused`,
`redirect`, `too-large`, `disallowed`, `noindex`, `not-kept`), and a new one. An entry the site no longer lists or links is not in the
frontier, so it has no message.

**Time.** Only `revisit after` reads the clock. A crawl with it keeps its own start in its first commit record
(`started`), so a resumed run decides as the run before it would have. The first commit record of a recrawl, and of a
crawl with `revisit after`, has `base`, the fingerprint of its values without `previous` and `revisit after`.

**Resume.** A recrawl resumes as a crawl does, with the same `previous`, and reads the earlier topics again. What the
earlier records say of each entry is held in memory while the run lasts. The lists of links are in a temporary file
of the run's own, encrypted with a key that is only in memory, and deleted at the end. A recrawl needs a content store
that keeps content, such as `rawdata`.

[Recrawling](../user/crawling.md#recrawling-storing-only-what-changed) shows a recrawl and its records.

## A dry run of a crawl

`POST /specifications/dry-run?function=site` tries one entry of a crawl against a saved response, with nothing sent
and nothing stored ([Try one page](../user/rest-api.md#try-one-page)). The entry is the crawl's URL, or the argument
`url`, a URL of the scope, at the depth of the argument `depth`, a whole number from 0 (0 when it is not given). A
crawl takes no other argument.

The [dry run](../glossary.md#dry-run) fetches the entry as a run does, from the saved response, and gives what the run
would write: the record and the document, and in `crawl` the entry's outcome, kind, the directives of its page
(`noindex`, `nofollow`, `overridden`) and its links with their fates, against a frontier that holds the entry alone.

- `robots.txt` is not read, so no link is `disallowed`, and the answer's `crawl.robots` says so.
- No sitemap is read, no link is followed, and no redirect is followed: the outcome of a saved redirect is `redirect`,
  with the code `redirect.dry-run`.
- With `fetch with`, no `HEAD` is asked and no fetcher is called. The saved response stands for what would fetch the
  entry, so a saved rendered page shows the links a run reads from it.
- A dry run takes no earlier topic.

## The model

A crawl is read into a `Crawl` of the model, a function beside `Request` and `Feed`. The model is the form a
specification has once it is read, which tools and embedding applications use
([Embedding dc](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md)):

| Record | Holds |
|---|---|
| `Crawl` | the crawl's id, its URL and each of its lines, below |
| `FollowLinks` | `depth`, 1 or more; `region`, the query whose matches hold the links read, or none for the whole page |
| `Within` | `prefix`, and `except`, the prefixes it leaves out |
| `SitemapSource` | `RobotsSitemaps`, the `Sitemap:` lines of each `robots.txt` of the scope, or `SitemapUrl` with its `url` |

A `Crawl` holds:

- `id`, and `url`, the first entry;
- `login`, or none, and `fetch`, the fetcher of its HTML pages, or none for `http`;
- `within`, at least one, and `sitemaps`, at least one unless the crawl follows links;
- `follow`, or none, and `keep`, the kinds, empty for every kind;
- `pages`, the most entries, or none for the operator's most, and `revisit`, the days of `revisit after`, or none;
- `robotsAllow`, the prefixes of the override.

A diagnostic of a check has an address, which the places of the text turn into a line and a column. The address of a
crawl is its id (`site`), and the parts under it are these, with indexes that count from 0:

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

## Checks before a run

dc checks a crawl when a specification is checked (`POST /specifications/validate`) and before a task runs, with the
checks of [`api`](api.md) too (`check.unknown-auth`, `check.not-for-host` on its URL, and `check.no-source` on each
value that starts with `/`). A value is checked when the text writes it whole, without a name or a call in it, and,
when it starts with `/`, with the source's URL written whole. A value a parameter fills is checked when the run
starts. A text whose reading finds an error (a `syntax.*` or a `model.*` code) is not checked further, so a second
fault may show only once the first is mended.

- **`crawl.not-alone`**: a crawl beside another function, but a browser journey that gives its login its session.
- **`crawl.not-a-prefix`**: a `within`, an `except` or a `robots allow` that is not an absolute `http` or `https` URL
  with a host, without user information and without a fragment; or an `except` that does not start with its
  `within`.
- **`crawl.out-of-scope`**: the crawl's URL outside the scope, a sitemap of an origin that is none of the scope's, or
  a `robots allow` that reaches nothing of the scope; checked when every `within` and `except` is written whole.
- **`crawl.unknown-kind`**: a kind in `keep` that dc does not tell.
- **`crawl.region-not-css`**: the query of `follow links in` is not one query of `css`, without a `|`.
- **`crawl.secret`**: a value of a crawl that reads a secret, a setting or a call, directly, through a parameter, or,
  when it starts with `/`, through the source's URL. A crawl writes its URLs to the stream, so they read none.
- **`model.duplicate-kind`** and **`model.out-of-range`**: a kind written twice in `keep`; a `pages at most`, a depth
  of `follow links` or the days of `revisit after` below 1. Both are found when the text is read.
- **`model.duplicate-sitemap`**: a source written twice in `sitemaps from`. The reading finds `robots` twice, or a URL
  written twice the same way; the check finds two URLs written whole whose canonical forms are the same.

A check of this crawl, whose scope is `/docs/` and whose sitemap and `robots allow` are of another origin, gives three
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

## Blocks and words

The tables below are written from the tables the parser reads, as the JSON document of `crawl` is.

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
| `crawl.not-alone` | A crawl beside another function: a crawl is the only function of its specification, but for a browser journey, its start, with no steps on its page, that gives the crawl's login its session. |
| `crawl.not-a-prefix` | A within, an except or a robots allow, written in full, that is not an absolute http or https URL with a host, without user information and without a fragment; or an except that does not start with its within. |
| `crawl.out-of-scope` | The crawl's URL, a sitemap's URL (its origin) or a robots allow, written in full, outside the scope. |
| `crawl.region-not-css` | A follow links in whose query is not one query of css: the regions of a page are read as HTML. |
| `crawl.unknown-kind` | A kind in keep that is not a kind of document dc tells. |
| `crawl.secret` | A value of a crawl that reads a secret, a setting or a call, directly, through a parameter or through the source's URL: a crawl's URLs are written to the stream. |
<!-- end generated codes -->
