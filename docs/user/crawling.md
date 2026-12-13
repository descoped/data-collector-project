---
title: "Crawling a site"
description: >-
  Write and run a crawl of a web site: scope, robots.txt, sitemaps, links, the browser, logins, limits, resume,
  recrawl and what is stored.
order: 4
section: Write
---

# Crawling a site

This guide tells how to crawl a web site with Data Collector (dc): when a crawl is the right tool, how to try one, how
to write one, what dc obeys and what an operator can override, how to render pages in a browser, how to crawl a site
behind a login, how fast dc asks, how a crawl runs, stops and resumes, how a later crawl stores only what changed, how
to read what was collected, and how to crawl a site on a private network. It is for people who write crawls and run
them on a dc server.

A [crawl](../glossary.md#crawl) is a function of a [specification](../glossary.md#specification) that starts at a URL,
takes more URLs from sitemaps and from the links of its pages, and stores each document of its
[scope](../glossary.md#scope) once, raw. The rules of every word are in [crawl 1](../language/crawl.md). This guide
shows how to use them and what to expect.

## About what is shown

- The commands were run against the debug variant of the image, built from the repository, on a port of its own.
  The addresses are written with the default port, 9990; nothing else differs.
- The site is the demo site of `examples/compose/crawl`, served by nginx on a Docker network of its own under the
  name `site`, with one Lightpanda browser beside it, started as that compose file starts them. dc has the address
  ending in `.3` on that network, and the browser the one ending in `.2`.
- `$DC_TOKEN` holds the server's bearer token ([Security](security.md)).
- A JSON answer is shown pretty-printed, with its fields in the order dc sent them. A record of a crawl is one line
  of JSON in the topic, and is shown pretty-printed here too.
- A message of the log is shown without its time, level and thread, and a long one is broken here. A line of the
  site's log is shown as its client's address, its request and its status.

## When to crawl

Write a crawl when what you want is a web site's documents: its pages, and the PDFs and other files they link to. A
crawl finds the URLs by itself, keeps to a scope you declare, obeys the site's `robots.txt`, and stores each document
as the site gave it.

Write a specification for an API instead ([Writing a specification](specifications.md)) when the source has an API:
a URL that answers JSON or XML, pages that follow each other by a value in the answer, and items you pick out with a
query. A feed of an API knows the order of its pages and where it ends. A crawl knows only the links it has seen.

A crawl is the only function of its specification (`crawl.not-alone`). A specification cannot crawl a site and read
an API at once; two specifications can. The one function that may stand beside a crawl is a journey in a browser that
logs the crawl in ([A site behind a login](#a-site-behind-a-login)).

## Trying it

`examples/compose/crawl` runs dc, two Lightpanda browsers and a small site with Docker Compose, and crawls the site.
`examples/README.md` says how to start it. Its `crawl.dc` is the crawl to start from:

```dc
specification demo-site "Crawl the demo site through a browser" {
  uses api 1, crawl 1, browser 1
  topic "demo-site"

  source "http://site" {
    limits {
      at most 4 at once
    }
  }

  crawl site "/" {
    fetch with browser(wait = 'networkidle')
    within "/"
    sitemaps from robots
    follow links to depth 2
    keep html, pdf
    pages at most 100
  }
}
```

The site has a front page whose script adds two links to news pages, an about page, a PDF, a page that is not
there, a folder its `robots.txt` closes, a link to another site, and a sitemap that lists one page no page links
to. A run of it took under two seconds and stored seven messages, one for each URL:

| URL | How it was found | Outcome |
|---|---|---|
| `http://site/` | `start` | `stored`, `html` |
| `http://site/archive.html` | `sitemap` | `stored`, `html` |
| `http://site/about.html` | `link` | `stored`, `html` |
| `http://site/files/guide.pdf` | `link` | `stored`, `pdf` |
| `http://site/gone.html` | `link` | `gone`, status 404 |
| `http://site/news/first.html` | `link` | `stored`, `html` |
| `http://site/news/second.html` | `link` | `stored`, `html` |

The two news pages are there only because the browser ran the front page's script. The folder that `robots.txt`
closes and the other site were not fetched. The rest of this guide explains each of these.

## Writing a crawl

A crawl needs a start, a scope, and a way to find more URLs than the start: sitemaps, links, or both. The smallest
useful crawl of a site:

```dc
specification site "The demo site" {
  uses api 1, crawl 1
  topic "site-${run}"
  parameter run = "1"

  source "http://site"

  crawl site "/" {
    within "/"
    sitemaps from robots
    follow links to depth 2
    keep html, pdf
  }
}
```

The [`uses` line](../glossary.md#uses-line) names `api` and `crawl`, because a crawl builds on `api`: the source, its
headers and its `limits` are `api`'s. A value that starts with `/` is the source's URL followed by it, so `"/"` is
`http://site/`. The topic takes a parameter, `run`, so that each crawl of the site can have a
[topic](../glossary.md#topic) of its own ([Recrawling](#recrawling-storing-only-what-changed) shows why).

The lines of a `crawl` block stand in this order, `sitemaps` and `follow` in either. A text with a line before one
that belongs before it is refused (`syntax.out-of-order`):

| Line | What it does |
|---|---|
| `auth shop` | Sends the login `shop` with the crawl's requests ([A site behind a login](#a-site-behind-a-login)). Not together with `fetch with`. |
| `fetch with browser(...)` | Renders the HTML pages in a browser ([Pages made by scripts](#pages-made-by-scripts-the-browser)). |
| `within "/docs/" except "/docs/old/"` | Declares what may be fetched. It repeats, one line for each folder or host. |
| `sitemaps from robots, "/extra.xml"` | Takes the URLs of the sitemaps that `robots.txt` lists, and of the ones named. |
| `follow links to depth 2` | Follows the links of the HTML pages, at most two links away from the start or a sitemap's URL. |
| `keep html, pdf` | Stores these kinds of document. Without it, every kind is stored. |
| `pages at most 500` | Fetches at most 500 URLs. |
| `revisit after 7 days` | Lets a recrawl leave a URL unasked for a week ([Recrawling](#recrawling-storing-only-what-changed)). |
| `robots allow "/data/"` | Fetches a folder that `robots.txt` closes, on a host of your own ([The override](#the-override-for-a-site-of-your-own)). |

A crawl has at least one `within`, and a `sitemaps` line, a `follow` line or both. Its values are text, which the
specification's parameters may fill in. A crawl's values never read a setting, a secret or a call (`crawl.secret`),
because its URLs are written to the topic.

### The scope

A URL is in the scope when it starts with the prefix of a `within` line and with none of the prefixes after its
`except`. The prefixes are plain text: `"/docs/"` is a folder, and `"/docs"` also takes `/docs-old`. Before the
comparison dc writes every URL in one canonical form: the scheme and host in lower case, the default port dropped,
percent-encoding normalised, `.` and `..` removed from the path, and the fragment dropped. The query is kept as it is.
[crawl 1](../language/crawl.md) has the whole rule.

A crawl may span hosts. A `within` with a whole URL adds another origin:

```dc
  crawl site "/" {
    within "/" except "/logg-inn", "/sok"
    within "https://filer.example.no/"
    follow links to depth 2
  }
```

dc fetches nothing outside the scope. The crawl's own URL must be in it (`crawl.out-of-scope`). Every origin of the
scope is known before the run starts, so dc reads each one's `robots.txt` first.

### Sitemaps

`sitemaps from` names where the URLs come from besides the crawl's own. `robots` takes the sitemaps that the
`robots.txt` of each origin of the scope lists in its `Sitemap:` lines. A URL names a sitemap directly. dc guesses no
sitemap: a site whose `robots.txt` lists none needs `sitemaps from "/sitemap.xml"`.

A sitemap may be XML, a sitemap index, or a plain list of URLs, each compressed with gzip or not, with at most 50 000
entries and 50 MiB. dc reads the sitemaps of an index too, two levels down, and at most 1000 sitemaps a run. It reads
a sitemap only of an origin of the scope, and takes an entry only when its host is the sitemap's host, it is in the
scope and `robots.txt` allows it. A sitemap answered `404`, `410` or another `4xx` is skipped. One answered `5xx` or
`429`, or not answered, fails the run. [crawl 1](../language/crawl.md#sitemaps-from) has every rule.

### Links and depth

`follow links to depth n` reads the links of every HTML page the crawl fetched with a `2xx` answer: its `<a href>` and
`<area href>` elements, in the page's order, resolved against the page's URL or its `<base href>`. The start and the
URLs of sitemaps are at depth 0, and a link of a page at depth d is at depth d + 1. A link to a PDF or an image is
fetched as a page is, but only HTML is read for links.

`follow links in css 'main' to depth 3` reads only the links inside the elements the query matches, so a site's menus
are not followed. The query is one query of `css`, so the `uses` line names `css 1` too.

Every link a page has gets a fate, which the page's record lists:

| Fate | The link |
|---|---|
| `followed` | is added to the crawl. |
| `seen` | is in the crawl already. |
| `out-of-scope` | is outside every `within`. |
| `excepted` | is under an `except`. |
| `disallowed` | is closed by its origin's `robots.txt`. |
| `too-deep` | would be deeper than the depth of `follow`. |
| `nofollow` | is on a page that says `nofollow`, or has `rel="nofollow"`. |
| `cut` | would pass the bound: `pages at most`, or 1024 new URLs from one page. |
| `not-a-url` | is no `http` or `https` URL (`mailto:`, `javascript:`, a broken URL). |

The record lists the first 4096 links of a page, and says how many it had.

### What is stored, and the bound

dc tells the kind of a document from its `Content-Type`, and from its first bytes when that is missing or
`application/octet-stream`; never from its URL. The kinds are `html`, `xml`, `json`, `text`, `other`, `pdf`, `docx`,
`xlsx`, `pptx`, `png`, `jpeg`, `gif`, `webp`, `gzip`, `zip` and `binary`. A document of a kind in `keep` is stored as
the site gave it. A document of another kind is fetched and not stored, and its outcome is `not-kept`. dc converts
nothing.

`pages at most n` is the most URLs the crawl fetches. Without it, the bound is the operator's,
`data.collector.crawl.max-pages`, 10 000 by default, and a text that says more fails at the start of its run. Start
small, and raise the bound when the scope is right. The key is in [Configuration](configuration.md#crawls), with the
other keys of a crawl.

## Checking a crawl before it runs

`POST /specifications/validate` checks the text and answers with its [diagnostics](../glossary.md#diagnostic)
([REST API](rest-api.md#check-a-specification)). Here is a crawl whose scope leaves out its own start:

```dc
specification demo-site "Crawl the demo site" {
  uses api 1, crawl 1
  topic "demo-site-http"

  source "http://site"

  crawl site "/" {
    within "/news/"
    follow links to depth 2
    keep html, pdf
  }
}
```

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" -H 'content-type: text/plain; charset=utf-8' \
    --data-binary @bad.dc localhost:9990/specifications/validate
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "crawl.out-of-scope",
      "address": "site",
      "field": "url",
      "range": null,
      "line": 7,
      "column": 14,
      "message": "The URL of the crawl site is not in its scope"
    }
  ]
}
```

A kind in `keep` that dc does not know is `crawl.unknown-kind`, and its message lists the kinds. The text of
`examples/compose/crawl/crawl.dc` answered `"valid": true` with no diagnostics.

A [dry run](../glossary.md#dry-run) tries one URL of the crawl against a saved response, and sends and stores nothing:
`POST /specifications/dry-run?function=site`, with the text and the saved page in one JSON body ([REST
API](rest-api.md#try-one-page)). Its answer has the record and the document a run would store, and under `crawl` the
outcome, the kind and each link with its fate. With the demo site's front page saved, the links were these:

```json
[
  {
    "url": "http://site/about.html",
    "fate": "followed"
  },
  {
    "url": "http://site/files/guide.pdf",
    "fate": "followed"
  },
  {
    "url": "http://site/gone.html",
    "fate": "followed"
  },
  {
    "url": "http://site/private/notes.html",
    "fate": "followed"
  },
  {
    "url": "https://example.org/",
    "fate": "out-of-scope"
  }
]
```

A dry run reads no `robots.txt`, so the closed folder shows as `followed`, and the answer says so under
`crawl.robots`. It reads no sitemap and follows no redirect, and with `fetch with` it calls no browser: the saved
response stands for the rendered page. So the two links the page's script adds in a browser are not in this list. Its
`limits` show what the host limiter would do with the host ([How fast a crawl asks](#how-fast-a-crawl-asks)). The
argument `url` tries another URL of the scope, at the depth of the argument `depth`.

## robots.txt, noindex and nofollow

Before it sends anything else, a crawl reads `/robots.txt` of each origin of its scope (RFC 9309) and obeys the groups
that name `data-collector`, or else those of `*`. A URL it closes is not fetched, and a link to one has the fate
`disallowed`. The demo site's `robots.txt`:

```text
User-agent: *
Disallow: /private/

Sitemap: http://site/sitemap.xml
```

dc follows at least five redirects of a `robots.txt`, to any origin the address guard allows, and what counts is the
answer at the end of them. A `2xx` is read, at most 500 KiB of it. A `4xx` other than `429` allows everything. A
`robots.txt` answered `5xx` or `429`, or not answered, fails the run before anything is written, because dc cannot
tell what the site allows.

A `crawl-delay` in `robots.txt` sets the least time between two requests to its host. One longer than
`data.collector.crawl.max-crawl-delay`, 30 seconds by default, fails the run at its start.

A page can say more about itself. A `<meta name="robots">` or `<meta name="data-collector">` in an HTML page, or an
`X-Robots-Tag` header on any answer, for every crawler or for `data-collector`, is obeyed. `noindex` stores no
document: the outcome is `noindex`, and the page's links are still read. `nofollow` follows none of the page's links.
`none` is both. A link with `rel="nofollow"` is not followed.

dc says who it is in every request: `User-Agent: data-collector/<version>`. It never poses as a browser. Set
`data.collector.http.contact` to a web page (`https://...`) or an address (`mailto:...`) where a site's owner can reach
you, and dc adds it to the `User-Agent`, as `data-collector/<version> (+https://www.example.no/crawler)`
([Configuration](configuration.md#the-http-client)). The groups of `robots.txt` dc obeys are those of
`data-collector`, whatever the `User-Agent` says.

## The override for a site of your own

For a service of your own you can fetch what its `robots.txt` closes. It takes two settings that must agree. The text
says where, with `robots allow`:

```dc
  crawl site "/" {
    within "/"
    sitemaps from robots
    follow links to depth 2
    keep html, pdf
    robots allow "/private/"
  }
```

The operator lists the hosts where an override may apply, exact or as `*.example.no`, separated by commas:

```properties
data.collector.crawl.robots-override-hosts=site
```

Without the host in the list the run fails before it sends anything, so a text alone never overrides `robots.txt`.
The demo site's crawl with `robots allow "/private/"` failed on a server without the list, and the log said why:

```text
The robots allow 1 of the crawl site is for the host site, which the operator does not list in
data.collector.crawl.robots-override-hosts: a text alone never overrides robots.txt
```

With `site` in the list, the crawl fetched the closed page, and its record says so:

```json
{
  "rule": 1,
  "url": "http://site/private/notes.html",
  "found": "link",
  "depth": 1,
  "from": "7117ed94a2238e734bfa278a34b1c5d7",
  "outcome": "stored",
  "status": 200,
  "kind": "html",
  "robots": "overridden",
  "links": {
    "total": 0,
    "listed": []
  }
}
```

Under the prefix of a `robots allow`, a page's `noindex` and `nofollow` and a link's `rel="nofollow"` do not hold
either. A `robots allow` of an origin's root (`robots allow "/"`) bypasses that origin's `robots.txt`: one that cannot
be read does not fail the run, and the sitemaps the crawl names are read whatever it says. The override never lifts a
`crawl-delay` of a `robots.txt` that can be read, nor the limits of the host.

## Pages made by scripts: the browser

dc's own fetcher, `http`, gets what the server sends. Some sites make their text or their links with scripts, which
only a browser runs. For those, the crawl names the [fetcher](../glossary.md#fetcher) `browser`
([`browser 1`](../../plugins/fetcher-browser/docs/browser.md)), which renders each
HTML page in [Lightpanda](../glossary.md#lightpanda), a headless browser that runs in containers of its own. The
fetcher is in the image; the text names it on its `uses` line and in the crawl:

```dc
  uses api 1, crawl 1, browser 1
  ...
  crawl site "/" {
    fetch with browser(wait = 'networkidle', selector = 'main a')
    within "/"
    follow links to depth 2
  }
```

`wait` is when the page is taken: `load`, `domcontentloaded`, or `networkidle`, the default, when no request of the
page has been open for half a second. `selector` is a CSS selector the page must also match before it is taken. Both
wait within the time of one attempt, and a page that does not get there fails the attempt.

Leave out the option `engine`. Its default, `lightpanda`, renders pages. `engine = 'chromium'` opens the browser
session of a [journey](#a-site-behind-a-login), and a crawl that names it passes the check but fails every page.

Use the browser only when it is needed. Look at what the server sends (`curl` the page): if what you want is in it,
leave the browser out. A rendered page costs more requests to the site and more time.

With `fetch with`, dc asks for each URL with a `HEAD` through `http` first. A `2xx` answer of HTML by its
`Content-Type`, or a `405` or `501` from a site that does not answer `HEAD`, is fetched through the browser. Any other
answer is fetched through `http`, as `robots.txt` and the sitemaps always are. The demo site's log of the crawl above
shows it, dc's requests from `.3` and the browser's from `.2`. Requests of one batch run at once, so their order in the
log can differ from run to run:

```text
10.231.91.3 "GET /robots.txt 200
10.231.91.3 "GET /sitemap.xml 200
10.231.91.3 "HEAD /archive.html 200
10.231.91.3 "HEAD / 200
10.231.91.2 "GET /archive.html 200
10.231.91.2 "GET / 200
10.231.91.2 "GET /news.js 200
10.231.91.2 "GET /news.json 200
10.231.91.3 "HEAD /about.html 200
10.231.91.3 "HEAD /news/first.html 200
10.231.91.3 "HEAD /files/guide.pdf 200
10.231.91.3 "HEAD /news/second.html 200
10.231.91.3 "HEAD /gone.html 404
10.231.91.3 "GET /files/guide.pdf 200
10.231.91.2 "GET /news/first.html 200
10.231.91.2 "GET /about.html 200
10.231.91.2 "GET /news/second.html 200
10.231.91.3 "GET /gone.html 404
```

What changes with the browser:

- The stored document is the page as the browser had it after its scripts ran. Its links are read from that, which
  is how the news pages were found.
- A page whose `HEAD` gives no `Content-Type`, or `application/octet-stream`, is fetched through `http` and never
  rendered.
- The browser gets no login and none of the source's headers. A crawl with both `auth` and `fetch with` is refused
  before it runs (`fetch.credentials`).
- The scripts, styles and data a page asks for go only to the page's own origin and to addresses dc's guard allows,
  at most `data.collector.browser.page-requests` of them a page (100 by default). They carry dc's `User-Agent` and
  none of the request's headers. They are not held to the scope or to `robots.txt`, and are not in the topic.
- Each request a page makes of its own waits for the [host limiter](../glossary.md#host-limiter) of its host, as dc's
  own requests do, and counts against its caps, its budgets, a pause and a block. A refused one is failed in the
  browser, and the page renders without it
  ([browser 1](../../plugins/fetcher-browser/docs/browser.md#a-pages-requests-and-the-host-limiter)).
- A page cannot lead the crawl away. The browser follows no redirect of the document; dc follows it, hop by hop, under
  the scope and `robots.txt`. A script or a `meta refresh` that moves to another page is stopped, and the page is
  taken as it stands, with `navigation: blocked` in its `fetch-info`. Frames and new windows are never loaded.
- The manifest of a rendered page has `fetch-info` in place of `http-info`
  ([Reading what was collected](#reading-what-was-collected)).

The server needs the addresses of the browsers, `data.collector.browser.endpoints`, and how many pages each renders
at once, `data.collector.browser.slots-per-endpoint` (5 by default; the browser's `--cdp-max-connections`)
([Configuration](configuration.md#the-browser-fetcher-and-chromium)).
[Operations](operations.md#lightpanda-for-the-fetcher-browser) tells how to run Lightpanda beside dc.

## A site behind a login

`auth name`, the first line of a crawl, names a [login](../glossary.md#login) of the specification. Its session goes
with every request of the crawl to the origin of the source's URL and to the origins the login lists with `for`,
`robots.txt` and the sitemaps too. A request to another origin of the scope goes without it. A crawl with a login
fetches everything through `http`: a crawl with both `auth` and `fetch with` is refused (`fetch.credentials`), since a
browser makes requests of its own, which dc does not give the session. [Logins](logins.md) tells how to write each kind
of login, and [crawl 1](../language/crawl.md#auth) has an example of a login by requests.

A site whose login needs a browser, perhaps with a person who approves it in an app, is crawled with a
[journey](../glossary.md#journey) beside the crawl. The journey is the one other function a crawl may have:

```dc
specification bank "Statements of a bank" {
  uses api 1, crawl 1, journey 1, auth 1, css 1, browser 1
  topic "bank-${run}"
  parameter run = "1"

  source "https://www.example-bank.no"
  auth bank from login

  journey login "/logg-inn" {
    fetch with browser(engine = 'chromium')
    click css 'button[type=submit]'
    wait for url "/oversikt" up to 2m
  }

  crawl statements "/kontoutskrifter/" {
    auth bank
    within "/kontoutskrifter/"
    follow links to depth 1
    keep html, pdf
  }
}
```

The server checked this text with `POST /specifications/validate` and found it valid. The journey may stand beside the
crawl only when it is the specification's first function, runs in a browser, has no steps on the page it ends on
(no `items`, no `store`, no `call`), and gives its session to the login the crawl names (`auth bank from login`, and
`auth bank` in the crawl). Otherwise the check refuses the crawl. The same text without the crawl's `auth bank`
answered `"valid": false` with one diagnostic:

| Code | Address | Line | Message |
|---|---|---|---|
| `crawl.not-alone` | `statements` | 15, column 3 | The crawl statements is not the only function of its specification: a crawl owns the order of its topic, so a specification with a crawl has no other function but a journey, its start, that only gives the crawl's login its session |

A run first runs the journey, which logs in and writes nothing, and then the crawl, with the cookies the browser held
when the journey's steps ended. The crawl writes the topic as any crawl does. What a journey needs holds here too: a
Chromium behind the operator's egress proxy, the origins the operator allows a journey, and an encrypted topic
([What the operator provides](logins.md#what-the-operator-provides)). A login from a journey is never run again within
a run. When the session ends, a request fails with `login.expired`, and so does the run. Every run runs the journey
again, a resume too and a run after the crawl has ended, so it may need the person again. The name of the crawl's login
is part of what a resume compares ([Resume](#resume)). A run of this crawl is not shown here, since it needs a
Chromium and an egress proxy, as `examples/compose/journey` sets them up.

Not finished: when a journey stands beside the crawl, dc does not check the values, queries and fetcher of the crawl,
neither in `POST /specifications/validate` nor in `PUT /tasks`. A query with a mistake, such as
`follow links in css 'a[[['`, passes. A crawl with `fetch with` beside `auth` passes too, and its task runs. The pages
it fetches through the fetcher go without the login. Check the crawl first in a text of its own, without the journey
and its login.

## How fast a crawl asks

Every request to a host passes dc's [host limiter](../glossary.md#host-limiter), which all tasks of a server share
([Limits per host](concepts.md#limits-per-host)). It slows down when a host is slow or answers `429` or `503`, waits as
`Retry-After` says, and stops asking a host that blocks the crawl.

A host of the scope that the text gives no `limits` gets defaults: at most 2 requests at once
(`data.collector.limits.crawl-default.at-once`), a new one at most every half second
(`data.collector.limits.crawl-default.spacing`), starting with one at once. A dry run of the smallest crawl above, which
has no `limits`, on a server that had not met the host yet, showed them:

```json
{
  "host": "site",
  "atOnce": 2,
  "spacingMillis": 500,
  "start": 1,
  "busyWhen": [],
  "blockedWhen": [],
  "blockedUnderBytes": null,
  "cost": null,
  "state": null
}
```

`state` is what the limiter holds of the host now, `null` here because it holds nothing yet.

A `limits` block for the host replaces both defaults, so say all you want in it. The signals of a block tell the
limiter what a site's refusal looks like:

```dc
  source "https://www.example.no" {
    limits {
      at most 2 at once
      at most 1 per second
      blocked when body under 2 KB
    }
  }
```

`blocked when body under` reads the size of each document, never of `robots.txt`, a sitemap, a `HEAD` or a request a
page makes of its own. A site with a quota gets a `budget` and `cost` lines in the same block, and dc then spends the
quota evenly over its window ([Budgets and costs](../language/api.md#budgets-and-costs)).
[api 1](../language/api.md#limits) has every word of a `limits` block.

`GET /limits` and `GET /limits/<host>` show what the limiter does with a host now
([Read the limits](rest-api.md#read-the-limits)). During a crawl with `at most 1 at once` and `at most 1 per second`:

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "host": "site",
  "limit": 1,
  "inFlight": 0,
  "waiting": 2,
  "spacingMillis": 1000,
  "pauseMillis": 0,
  "block": null,
  "tasks": 1,
  "tasksEnded": 0,
  "ceiling": null,
  "stored": false,
  "share": null,
  "instances": 1,
  "fallback": false,
  "shared": false,
  "egress": null,
  "storeRead": null,
  "budgets": []
}
```

With `fetch with`, each HTML page is two requests at the limiter, the `HEAD` and the rendering, and each request the
page makes of its own is one more.

## Redirects

dc follows each redirect itself, one hop at a time, at most `data.collector.http.redirects.max` hops (10 by default).
Each hop must stay in the scope and go where its origin's `robots.txt` allows, and dc checks it before it sends it. A
hop that does not is not followed, and the URL's outcome is `redirect`, with a code: `crawl.left-scope`,
`crawl.disallowed`, `redirect.loop`, `redirect.too-many`, `redirect.https-to-http`, `redirect.bad-location` or
`address.refused` (the [address guard](../glossary.md#address-guard) refused the hop's address).

The URL a redirect ends at is seen at once: a later link to it has the fate `seen`, and it is not fetched again. The
manifest of a stored document gives its final URL. A crawl keeps the final URL whole, since it is the document's
identity, also when it is at another origin than the request's.

## Running, stopping and resuming

A crawl runs as a [task](../glossary.md#task), with `PUT /tasks` ([Start a task](rest-api.md#start-a-task)). The
query parameters give the values of the specification's parameters and the
[task settings](../glossary.md#task-settings). A crawl reads `limit`, the most URLs the run starts, `debug` and
`previous` ([Recrawling](#recrawling-storing-only-what-changed)), and not `read-ahead`:

```console
$ curl -s -i -X PUT -H "Authorization: Bearer $DC_TOKEN" -H 'content-type: text/plain; charset=utf-8' \
    --data-binary @site.dc 'localhost:9990/tasks?run=2026-12-08'
HTTP/1.1 201 Created
Content-Length: 0
```
`GET /tasks` lists the tasks that run, `GET /health` has each running task's status and numbers as `worker-<task id>`
and those that ended under `worker-history`, and `debug=true` logs each answer. A second task on a topic that a task
writes now is answered `409 Conflict`. A crawl stores into the content store `rawdata`, which keeps what it reads back
to resume and to recrawl ([Operations](operations.md)).

`DELETE /tasks/<task-id>` stops a task, with the id `GET /tasks` gives. Here the crawl with `at most 1 per second`
of [How fast a crawl asks](#how-fast-a-crawl-asks), which runs long enough to be stopped:

```console
$ curl -s -i -H "Authorization: Bearer $DC_TOKEN" localhost:9990/tasks
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

[
  {
    "task-id": "01a26d13-4542-77e8-8dff-87652cf9374b",
    "specification-id": "slow",
    "description": "The demo site, slowly"
  }
]
```

```console
$ curl -s -i -X DELETE -H "Authorization: Bearer $DC_TOKEN" \
    localhost:9990/tasks/01a26d13-4542-77e8-8dff-87652cf9374b
HTTP/1.1 200 OK
```

Its status in `GET /health` is then `CANCELED`.

### Batches and commit records

dc keeps the list of the crawl's URLs, its [frontier](../glossary.md#frontier), in the order they were found: the
crawl's URL first, then the entries of its sitemaps, then the links followed. Each URL is one message of the topic, in
that order, and its [position](../glossary.md#position) is made from the URL alone (32 hex digits), so a URL has the
same position in every topic.

The frontier is fetched in batches of 16 URLs. The URLs of a batch are fetched at once, as many as the run's places,
and written in the frontier's order. When every URL of a batch is written, dc writes a commit record of the batch to
the topic `<topic>-pages`: which URLs it added, which redirects it saw, and whether the crawl has ended. The topic is
never more than one batch past the last commit record. The order depends on the text and the site, never on threads
or timing.

### Resume

To go on after a crawl that was stopped, failed, or ended at the task's `limit`, send the same text again, with the
same parameters (and the same `previous`, for a recrawl). The run replays the commit records, starts at the batch
after the last one, fetches that batch's URLs again, and writes only those the topic does not have, so each URL is
one message, once.

A crawl of the demo site was started with `limit=3`, which let it start three URLs: the front page, the archive and
the about page. The limit cut the second batch, so it did not commit. The same text was sent again without the limit,
and the site's log of that second run shows it read `robots.txt` again, fetched the about page again, and went on:

```text
10.231.91.3 "GET /robots.txt 200
10.231.91.3 "GET /about.html 200
10.231.91.3 "GET /files/guide.pdf 200
10.231.91.3 "GET /gone.html 404
```

The first run wrote three messages and the second two, the about page once. The sitemap was not read again, because
the seeding had committed. A third run of the same text sent nothing to the site and ended `COMPLETED` at once: a
crawl that has ended does nothing more on its topic.

A run resumes only the same crawl, by its [fingerprint](../glossary.md#fingerprint): its id, URL, `within` and
`except` lines, `sitemaps`, `follow`, `keep`, its bound, `robots allow`, `fetch with`, the name of its login,
`revisit after`, and of a recrawl `previous`, each as the parameters filled it in. The bound of a crawl without
`pages at most` is the operator's `data.collector.crawl.max-pages`, so a change of that key changes the crawl too. To
crawl the site again, or after such a change, give it a new topic, here with `?run=...`. A changed crawl on an old
topic fails before it sends anything, and the log says:

```text
The topic holds another crawl than site, or this crawl with other values: give the run a new topic
```

### When a run fails

A run fails when a host blocks it (the signals of its `limits`), when the units of a host's budget do not come free
within `data.collector.limits.budget-wait`, when a `robots.txt` or a sitemap cannot be read, and at the tenth URL in a
row that failed (`data.collector.crawl.failures-in-a-row`). Nothing of the URL it was at is written. A URL fails on a
`5xx`, a `429` or no answer, after the attempts the host's retry budget allows. Fewer failed URLs than that do not fail
the run: they are stored with the outcome `failed`. So look at the outcomes of a run that ended well, too. With the
browser, a browser that cannot be reached shows this way.

The count of failures in a row goes on across a resume, so a site that is still down fails the resume about where the
run before it would have gone on failing. A failure names a host or a key, never a path or a query.

## Recrawling: storing only what changed

A [recrawl](../glossary.md#recrawl) is a crawl into a new topic that is told the topic of an earlier crawl, and stores
only what changed. The earlier topic is the task setting `previous`. The earlier crawl must have ended and must be a
crawl of the same name, and it may itself be a recrawl:

```console
$ curl -s -i -X PUT -H "Authorization: Bearer $DC_TOKEN" -H 'content-type: text/plain; charset=utf-8' \
    --data-binary @site.dc 'localhost:9990/tasks?run=2026-12-15&previous=site-2026-12-08'
HTTP/1.1 201 Created
Content-Length: 0
```

`previous` on a specification without a crawl, or equal to the run's own topic, is answered `400 Bad Request` with
a message, such as `The setting previous is the run's own topic: a recrawl writes a new topic`. An earlier topic that
holds no ended crawl of the same name fails the run before it sends anything.

The recrawl builds its frontier from the text and the site as they are now, and writes a message for each URL as a
crawl does. A URL whose document the earlier crawl has gets the outcome `unchanged`, without the document, in three
cases:

- The answer is a `2xx` with the same bytes (the same SHA-256).
- The site answers `304`. dc asks with `If-None-Match` and `If-Modified-Since`, from the `ETag` and `Last-Modified`
  the site gave, and only to the URL that gave them.
- No request is needed. Only with `revisit after n days`: the URL's sitemap gives the same `lastmod` as then, and the
  URL was asked for fewer than n days before this crawl started. The first crawl needs the line too, because dc keeps
  the time of a request only then. Use it only for a site whose `lastmod` you trust.

nginx gives `ETag` and `Last-Modified`, so the recrawl of the demo site was answered `304` for each document, and
stored none again. Its log on the site:

```text
10.231.91.3 "GET /robots.txt 200
10.231.91.3 "GET /sitemap.xml 200
10.231.91.3 "GET /archive.html 304
10.231.91.3 "GET / 304
10.231.91.3 "GET /about.html 304
10.231.91.3 "GET /gone.html 404
10.231.91.3 "GET /files/guide.pdf 304
```

The message of an unchanged URL holds its record alone. The record names the topic and position that hold the
document, and the `etag`, `last-modified` and `sha-256` the next recrawl compares with:

```json
{
  "rule": 1,
  "url": "http://site/files/guide.pdf",
  "found": "link",
  "depth": 1,
  "from": "7117ed94a2238e734bfa278a34b1c5d7",
  "outcome": "unchanged",
  "status": 304,
  "kind": "pdf",
  "document": {
    "topic": "site-2026-12-08",
    "position": "2068f89386fd7baec96e5ac1983f0615"
  },
  "etag": "\"6b1df70d-259\"",
  "last-modified": "Sun, 13 Dec 2026 01:38:21 GMT",
  "sha-256": "71d4f2010144e98c89ae7437938210d74f3b2a0d82ab83efa4ac9b20d8a25793"
}
```

Through a chain of recrawls the record names the topic of the crawl that stored the document, so keep the older
topics as long as a later one points to them. The links of an unchanged page are those its earlier record lists, each
given this crawl's own fate.

A page is asked for in full, with no condition, when the earlier crawl had other values (URL, scope, sitemaps, `follow`,
`keep`, bound, override, fetcher or login), when the page has more links than its record lists (4096), or when the URL
it was redirected to is now outside the scope or closed. Only what changed is stored then too.

With `fetch with`, an HTML page is rendered again every time and compared by the bytes of the rendering. A `304`
would say only that the server's HTML is the same, and nothing of what its scripts show. A rendering that differs in
one byte is stored again. A document the browser does not render, such as a PDF, is asked with the conditions on its
`HEAD`.

A URL the earlier crawl has no document of (`failed`, `gone`, `noindex`, `not-kept` and the like) is asked for anew. A
URL the site no longer lists or links is not in the frontier, so the recrawl has no message of it.

## Reading what was collected

The topic has one message for each URL, in the frontier's order. A message holds up to three contents:

| Content key | What it is |
|---|---|
| `crawl` | dc's record of the URL, its fields in this order: `rule` (the rule of the [canonical form](../glossary.md#canonical-url) it was written by), `url`, `found` (`start`, `sitemap` or `link`), `depth`, `lastmod` when its sitemap gave one, `from` (the position of the page that linked to it), `outcome`, `status`, `kind`, `code` of a redirect not followed or a body refused, `robots` when the override let it past `robots.txt` or lifted a `noindex` or `nofollow`, for `unchanged` the `document` with the topic and position that hold it and the `etag`, `last-modified`, `sha-256` and `final-url` a recrawl compares with, `requested` in a crawl with `revisit after`, and `links` with their fates |
| `document` | the document as it was got, when the outcome is `stored` |
| `manifest.json` | what the message holds: the record, with the resource type `record`, and the document's URL, content type, kind, size and SHA-256, the `etag` and `last-modified` the site gave, and `http-info` (the request and answer headers) or, for a rendered page, `fetch-info` |

The outcomes:

| Outcome | What came of the URL |
|---|---|
| `stored` | A document of a kind the crawl keeps, stored with the message. |
| `unchanged` | In a recrawl, a document an earlier crawl stored. |
| `not-kept` | A document of another kind: fetched and not stored. |
| `noindex` | A document whose page or `X-Robots-Tag` says `noindex`: fetched and not stored. |
| `gone` | `404` or `410`. |
| `refused` | Another `4xx` (a `401` after the login was renewed too), a `1xx`, a `3xx` dc does not follow, or an answer dc cannot decode. |
| `failed` | A `5xx`, a `429` or no answer, after the attempts. |
| `too-large` | A body over the most a body may be. |
| `redirect` | A redirect dc did not follow, with its code ([Redirects](#redirects)). |

The manifest of the demo site's rendered front page had this `fetch-info`; `browser` is what the browser calls
itself, and Lightpanda gives a Chrome version:

```json
{
  "fetcher": "browser",
  "final-url": "http://site/",
  "status": 200,
  "details": {
    "rendered": "true",
    "wait": "networkidle",
    "requests": "2",
    "requests-refused": "0",
    "browser": "Chrome/124.0.6367.29",
    "js-errors": "0"
  }
}
```

`requests` is the two requests the page made of its own, for `news.js` and `news.json`. `requests-refused` counts
those dc failed in the browser, and `navigation` is there, as `blocked`, when the page tried to move away. The
`metadata` beside it has the `content-type` of the rendering, `text/html; charset=utf-8`, and the `etag` and
`last-modified` the site gave.

The topic `<topic>-pages` holds the crawl's commit records, which a later run reads. Read the topics with
[rawdata-client](https://github.com/descoped/rawdata-client-project) and the provider settings of the server. For a
look without it, the server can also write one topic as files, `/<location>/<topic>/<position>/<content key>`, as the
compose example does with `data.collector.dump.enabled`, `.topic` and `.directory`
([Configuration](configuration.md#the-servers-databases-the-integrity-check-recovery-and-the-dump)). The demo site's
front page was there as `crawl.json`, `document.html` and `manifest.json`. An `unchanged` URL of a recrawl is there
as `crawl.json` and `manifest.json` alone.

## A site on a private network

dc keeps away from loopback, private, link-local, shared and metadata addresses, so that a link, a redirect or a script
cannot reach into your network. The [address guard](../glossary.md#address-guard) checks each request after the name is
resolved ([The address guard](security.md#the-address-guard)). A host the text writes is the author's choice and passes,
except a metadata address, which never does. The demo site has a private address, and the crawl reached it because the
text writes the host `site`.

A site of your own on such an address needs this:

| Who | What to set |
|---|---|
| dc | Write the host in the text itself (the `source`, a `limits for` block, the crawl's URL or a `within`); a parameter that fills it in counts as written. A private host that the text does not write, such as one a rendered page's script asks for, goes in `data.collector.http.allowed-addresses`: addresses, CIDRs and host names, separated by commas or spaces ([Configuration](configuration.md#redirects-and-the-address-guard)). |
| The browser | Keep Lightpanda's `--block-private-networks`, and let the one address through with `--block-cidrs -10.1.2.3/32`. |

A link to a loopback, private or metadata address that is outside every `within` has the fate `out-of-scope`, as any
link outside the scope has. A host that is a number in any form but the four decimal parts of IPv4 (`2130706433`,
`0x7f.0.0.1`) is refused everywhere.

A site on the internet needs neither setting, because its addresses are public. The compose example needs the
browser's, because the containers of its network have private addresses.
