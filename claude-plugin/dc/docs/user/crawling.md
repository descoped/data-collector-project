---
title: "Crawling a site"
description: >-
  Crawl a web site with dc: the scope, robots.txt and sitemaps, links, the kinds of document kept, pages that need a
  browser, a site behind a login, resume, and a recrawl that stores only what changed.
order: 4
---

# Crawling a site

This guide shows how to crawl a web site with Data Collector (dc): write a crawl, run it, read what it stored, and
crawl the site again to store only what changed. It is for people who write specifications and run the server, and it
assumes [Key concepts](concepts.md) and [Getting started](getting-started.md). Every rule of the words is in the
reference, [crawl 1](../language/crawl.md).

## When to crawl

A [crawl](../glossary.md#crawl) reads a web site. It starts at a URL, takes more URLs from the site's sitemaps and
from the links of its pages, keeps to a [scope](../glossary.md#scope) you declare, and stores each document once, as
the site gave it. When the source has an API that answers JSON or XML page by page, collect from the API instead
([Collecting from an API](specifications.md), and [the collection modes](concepts.md#collection-modes)).

A crawl is the only function of its specification, so a site and an API are collected by two specifications. The one
function that may stand beside a crawl is a journey that logs it in ([A site behind a login](#a-site-behind-a-login)).

## A first crawl

Acme's web site, `https://www.example.com`, is a small site: a home page, products, an about page and a blog. Its
`robots.txt` keeps crawlers out of `/private/` and names its sitemap. The Acme stand-in answers for it
([How the examples were run](getting-started.md#how-the-examples-were-run)), and its
[README](../../assets/acme/README.md#wwwexamplecom) lists every page.

The specification is the file `examples/compose/acme/acme-site-crawl.dc`:

```dc
specification AcmeSite "Crawl the web site of Acme" {
  uses api 1, crawl 1
  topic "acme-site"

  source "https://www.example.com"

  crawl site "/" {
    within "/"
    sitemaps from robots
    follow links to depth 2
    keep html
  }
}
```

The crawl `site` starts at `https://www.example.com/` and may fetch every URL under it (`within`). It takes the URLs
of the sitemaps that `robots.txt` lists, follows links two deep, and stores the HTML pages. The uses line names `api`
too, because a crawl builds on it: the source, its headers and its `limits` are `api`'s.

### Run it

Start dc and the stand-in with the crawl's topic written as files, and start the crawl as a task, with `DC` and
`DC_TOKEN` set as in [Getting started](getting-started.md#start-dc-and-the-acme-api):

```sh
ACME_DUMP_TOPIC=acme-site just up acme
```

```console
$ curl -si -X PUT "$DC/tasks" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-site-crawl.dc
HTTP/1.1 201 Created
Content-Length: 0
```

The task ends within seconds. Its report, read from `GET /health` as in
[Getting started](getting-started.md#run-it):

```json
{
  "status": "COMPLETED",
  "specificationId": "AcmeSite",
  "started": "2026-12-13T13:06:11.730Z",
  "ended": "2026-12-13T13:06:16.464Z",
  "requests": 9,
  "published": 7
}
```

### What dc did with each URL

The stand-in's access log shows what dc asked for. dc fetches several URLs at once, so the order can differ from run
to run:

```console
$ docker logs dc-acme-1 2>/dev/null \
    | awk '/data-collector/ {print $6, $7, $9}'
"GET /robots.txt 200
"GET /sitemap.xml 200
"GET / 200
"GET /products 200
"GET /about 200
"GET /blog/first-post 200
"GET /blog/ 200
"GET /news/draft 200
"GET /old-products 301
"GET /products 200
```

dc read `robots.txt` first, then the sitemap, then the pages. It counts 9 requests where the stand-in saw 10, because
`/old-products` and the redirect it followed are one request. This is what came of each URL the crawl met:

| URL | Found by | What dc did |
|---|---|---|
| `/` | start | Stored the page. |
| `/products` | sitemap | Stored the page. |
| `/about` | sitemap | Stored the page. |
| `/blog/first-post` | sitemap | Stored the page. |
| `/blog/` | link | Stored the page. |
| `/old-products` | link | Followed the `301` to `/products`, and stored what it gave. |
| `/news/draft` | link | Fetched it, and stored no page: it says `noindex`. |
| `/private/report` | link | Did not fetch it: `robots.txt` disallows it. |
| `files.example.com` | link | Did not fetch its `/catalogue.pdf`: that host is out of the scope. |

The URLs of the sitemap are at depth 0, and the links of the home page at depth 1. Their links lead nowhere new, so
the crawl ended there.

### What the stream holds

The topic `acme-site` has one message for each URL dc fetched, seven in all, each at a
[position](../glossary.md#position) that is a hash of the URL. The setup writes the topic as files, a folder for each
position ([A topic as files](operations.md#a-topic-as-files)). Each holds `crawl.json`, the crawl's record of the
URL, and `manifest.json`, and a stored page `document.html` too. This command lists the records in the order dc wrote
them, the order of the stream:

```console
$ cd data-collector-server/local/rawdata/dump/acme-site
$ jq -c '{url, found, depth, outcome}' $(ls -1tr */crawl.json)
{"url":"https://www.example.com/","found":"start","depth":0,"outcome":"stored"}
{"url":"https://www.example.com/products","found":"sitemap","depth":0,"outcome":"stored"}
{"url":"https://www.example.com/about","found":"sitemap","depth":0,"outcome":"stored"}
{"url":"https://www.example.com/blog/first-post","found":"sitemap","depth":0,"outcome":"stored"}
{"url":"https://www.example.com/blog/","found":"link","depth":1,"outcome":"stored"}
{"url":"https://www.example.com/old-products","found":"link","depth":1,"outcome":"stored"}
{"url":"https://www.example.com/news/draft","found":"link","depth":1,"outcome":"noindex"}
```

The record of a page lists its links, each with its fate. The home page is the position
`49365e2b6b265ccba4bed01f5fa3cbcf`:

```console
$ jq -c '.links.listed[]' 49365e2b6b265ccba4bed01f5fa3cbcf/crawl.json
{"url":"https://www.example.com/products","fate":"seen"}
{"url":"https://www.example.com/about","fate":"seen"}
{"url":"https://www.example.com/blog/","fate":"followed"}
{"url":"https://www.example.com/old-products","fate":"followed"}
{"url":"https://www.example.com/news/draft","fate":"followed"}
{"url":"https://www.example.com/private/report","fate":"disallowed"}
{"url":"https://files.example.com/catalogue.pdf","fate":"out-of-scope"}
```

`seen` says the sitemap had given the URL already. A link that is `disallowed` or `out-of-scope` is only in this
list. The `noindex` page has a message with its record and no document:

```console
$ jq . fdc6f2418e6c82b149439efda9a94a41/crawl.json
{
  "rule": 1,
  "url": "https://www.example.com/news/draft",
  "found": "link",
  "depth": 1,
  "from": "49365e2b6b265ccba4bed01f5fa3cbcf",
  "outcome": "noindex",
  "status": 200,
  "kind": "html",
  "links": {
    "total": 1,
    "listed": [
      {
        "url": "https://www.example.com/",
        "fate": "seen"
      }
    ]
  }
}
```

`from` is the position of the page that linked to it. The manifest's first entry is the record, which is dc's own.
Its second is the page: the URL asked for, its kind, size and SHA-256, and the `etag` and `last-modified` a
[recrawl](#recrawling-storing-only-what-changed) asks with:

```console
$ jq 'map(.metadata)' 49365e2b6b265ccba4bed01f5fa3cbcf/manifest.json
[
  {
    "resource-type": "record",
    "topic": "acme-site",
    "position": "49365e2b6b265ccba4bed01f5fa3cbcf",
    "content-key": "crawl",
    "content-length": 584
  },
  {
    "resource-type": "document",
    "correlation-id": "",
    "url": "https://www.example.com/",
    "topic": "acme-site",
    "position": "49365e2b6b265ccba4bed01f5fa3cbcf",
    "content-key": "document",
    "content-type": "text/html",
    "content-length": 701,
    "request-duration-nano-time": 490319625,
    "kind": "html",
    "size": 701,
    "sha-256": "debe06ae99f0d85bb24de19ac03e2894391875ae467624cc5b988c5e76e2b66a",
    "last-modified": "Sun, 13 Dec 2026 12:54:13 GMT",
    "etag": "\"6b1e9575-2bd\""
  }
]
```

Beside `metadata`, the page's entry has `http-info`, the status and the headers of the request and the answer. The
manifest of `/old-products` keeps where its redirect ended:

```console
$ jq '.[1].metadata | {url, "final-url", redirects, kind, size}' \
    eb169c50133417a4193ae915d2ae4610/manifest.json
{
  "url": "https://www.example.com/old-products",
  "final-url": "https://www.example.com/products",
  "redirects": 1,
  "kind": "html",
  "size": 418
}
```

So `/products` is in the topic twice: as itself, and as where `/old-products` ends.

## Writing a crawl

A crawl needs a start, a scope, and a way to find more URLs than the start: sitemaps, links, or both. Its lines stand
in this order, `sitemaps` and `follow` in either; a line out of order is refused (`syntax.out-of-order`):

| Line | What it does |
|---|---|
| `auth` | Sends a login with the crawl's requests ([A site behind a login](#a-site-behind-a-login)). |
| `fetch with` | Renders the HTML pages in a browser ([Pages made by scripts](#pages-made-by-scripts-the-browser)). |
| `within` | A prefix of the scope, with the prefixes it leaves out after `except`. It repeats. |
| `sitemaps from` | The sitemaps to take URLs from: `robots`, or a sitemap's URL. |
| `follow links` | Follows the links of the HTML pages, to a depth. |
| `keep` | The kinds of document to store. Without it, every kind is stored. |
| `pages at most` | The most URLs the crawl fetches. |
| `revisit after` | Lets a recrawl leave a URL unasked for some days ([Recrawling](#recrawling-storing-only-what-changed)). |
| `robots allow` | Fetches what `robots.txt` closes, on a host of your own ([The override](#the-override-for-a-site-of-your-own)). |

A crawl has at least one `within`, and a `sitemaps` line, a `follow` line or both. The specification's parameters
may fill in its values, which never read a setting, a secret or a call (`crawl.secret`): the URLs go to the topic.

### The scope

A URL is in the scope when it starts with the prefix of a `within` line and with none of the prefixes after its
`except`. The prefixes are plain text: `"/blog/"` is a folder, and `"/blog"` also takes `/blog-archive`. dc compares
URLs in their [canonical form](../language/crawl.md#the-canonical-form-of-a-url), which keeps the query as it is.

A crawl may span origins. Each `within` with a whole URL adds one:

<!-- fragment -->
```dc
crawl site "/" {
  within "/" except "/private/", "/search"
  within "https://files.example.com/catalogue/"
  sitemaps from robots
  follow links to depth 2
}
```

dc fetches nothing outside the scope: no URL, no link and no hop of a redirect. The crawl's own URL must be in it
(`crawl.out-of-scope`). dc reads the `robots.txt` of each origin of the scope before it fetches anything else.

### Sitemaps

`sitemaps from robots` takes the sitemaps that the `robots.txt` of each origin of the scope lists. A URL names a
sitemap directly, as in `sitemaps from robots, "/sitemap-news.xml"`. dc guesses no sitemap.

dc reads XML sitemaps, sitemap indexes and plain lists of URLs, gzipped or not. It takes an entry that is in the
scope, on the sitemap's host and allowed by `robots.txt`, and keeps its `lastmod`. A sitemap answered `404` or another
`4xx` is skipped, and one answered `5xx` or `429`, or not at all, fails the run
([`sitemaps from`](../language/crawl.md#sitemaps-from)).

### Links and depth

`follow links to depth n` reads the `<a href>` and `<area href>` links of every HTML page fetched with a `2xx`
answer. The start and the URLs of sitemaps are at depth 0, and a link of a page at depth d is at depth d + 1. A link
to a PDF is fetched as a page is, but only HTML is read for links.

`follow links in css 'main' to depth 3` reads only the links inside what the query matches, so a site's menus are
not followed. The uses line then names `css 1` too.

Every link a page has gets one fate, which the page's record lists:

| Fate | The link |
|---|---|
| `followed` | is added to the crawl. |
| `seen` | is in the crawl already. |
| `out-of-scope` | is outside every `within`. |
| `excepted` | is under an `except`. |
| `disallowed` | is closed by its origin's `robots.txt`. |
| `too-deep` | would be deeper than the depth of `follow`. |
| `nofollow` | has `rel="nofollow"`, or is on a page that says `nofollow`. |
| `cut` | would pass a bound: `pages at most`, or 1024 new URLs from one page. |
| `not-a-url` | is no `http` or `https` URL, such as `mailto:`. |

### What is stored, and the bound

dc tells the kind of a document from its `Content-Type`, or its first bytes when that says nothing, never from its
URL. `keep html, pdf` stores HTML pages and PDF files. A document of another kind is fetched and not stored
(`not-kept`). dc converts nothing. [`keep`](../language/crawl.md#keep) lists the kinds.

`pages at most n` is the most URLs the crawl fetches. Without it, the bound is the operator's
`data.collector.crawl.max-pages`, 10,000 by default ([Crawls](configuration.md#crawls)). Start small, and raise the
bound when the scope is right.

## Checking a crawl before it runs

`POST /specifications/validate` checks a text and sends nothing ([Check a
specification](rest-api.md#check-a-specification)). This command makes a copy of the Acme crawl whose scope is
`/blog/` only, in a folder that git ignores:

```sh
sed 's|within "/"|within "/blog/"|' examples/compose/acme/acme-site-crawl.dc \
  > data-collector-server/local/blog-only.dc
```

dc refuses the copy, because the crawl starts at `/`, which is outside its scope:

```console
$ curl -s -X POST "$DC/specifications/validate" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @data-collector-server/local/blog-only.dc
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "crawl.out-of-scope",
    "address" : "site",
    "field" : "url",
    "range" : null,
    "line" : 7,
    "column" : 14,
    "message" : "The URL of the crawl site is not in its scope"
  } ]
}
```

[Checks before a run](../language/crawl.md#checks-before-a-run) lists the other codes of a crawl.

A [dry run](../glossary.md#dry-run) tries one URL of the crawl against a saved page, and sends and stores nothing
([Try one page](rest-api.md#try-one-page)). It shows the fate of each link of the page, and what the host limiter
would do with the host. These commands save Acme's home page from the stand-in, put it in the body of a dry run with
the text of the crawl, and try the crawl's start with it:

```sh
curl -s http://localhost:9981/ > data-collector-server/local/home.html
jq -n --rawfile spec examples/compose/acme/acme-site-crawl.dc \
      --rawfile page data-collector-server/local/home.html \
      '{specification: $spec,
        response: {headers: {"Content-Type": "text/html"}, body: $page}}' \
  > data-collector-server/local/dry-run.json
```

```console
$ curl -s -X POST "$DC/specifications/dry-run?function=site" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: application/json" \
       --data-binary @data-collector-server/local/dry-run.json \
    | jq '{crawl: (.crawl | {outcome, kind, listed, robots}),
           limits: (.limits | {host, atOnce, spacingMillis})}'
{
  "crawl": {
    "outcome": "stored",
    "kind": "html",
    "listed": [
      {
        "url": "https://www.example.com/products",
        "fate": "followed"
      },
      {
        "url": "https://www.example.com/about",
        "fate": "followed"
      },
      {
        "url": "https://www.example.com/blog/",
        "fate": "followed"
      },
      {
        "url": "https://www.example.com/old-products",
        "fate": "followed"
      },
      {
        "url": "https://www.example.com/news/draft",
        "fate": "followed"
      },
      {
        "url": "https://www.example.com/private/report",
        "fate": "followed"
      },
      {
        "url": "https://files.example.com/catalogue.pdf",
        "fate": "out-of-scope"
      }
    ],
    "robots": "robots.txt is not read in a dry run: a run reads it first, fetches no URL it disallows, and gives a link to one the fate disallowed"
  },
  "limits": {
    "host": "www.example.com",
    "atOnce": 2,
    "spacingMillis": 500
  }
}
```

A dry run's frontier holds its one URL, so `/products` and `/about` are `followed` here where the run found them
`seen`. It reads no `robots.txt`, so `/private/report` is `followed` too, as `robots` says. It reads no sitemap,
follows no redirect, and calls no browser. The argument `url` tries another URL of the scope
([A dry run of a crawl](../language/crawl.md#a-dry-run-of-a-crawl)).

## robots.txt, noindex and nofollow

Before it sends anything else, a crawl reads `/robots.txt` of each origin of its scope (RFC 9309), and obeys the
groups that name `data-collector`, or else those of `*`. A URL that it closes is not fetched, and a link to one has the
fate `disallowed`. Acme's `robots.txt`:

```text
User-agent: *
Disallow: /private/

Sitemap: https://www.example.com/sitemap.xml
```

A `robots.txt` answered `404` or another `4xx` allows everything. One answered `5xx` or `429`, or not at all, fails
the run before anything is written. A `crawl-delay` sets the least time between two requests to its host.

A page can say more about itself, in a `<meta name="robots">` or an `X-Robots-Tag` header. `noindex` stores no
document, as for `/news/draft`, and its links are still read. `nofollow` follows none of the page's links, and a link
with `rel="nofollow"` is not followed.

dc names itself in every request, `User-Agent: data-collector/<version>`, and never poses as a browser. Set
`data.collector.http.contact` to where a site's owner can reach you, and dc adds it
([The HTTP client](configuration.md#the-http-client)).

### The override for a site of your own

For a site of your own you can fetch what its `robots.txt` closes. The text says where, with `robots allow`:

<!-- fragment -->
```dc
crawl site "/" {
  within "/"
  sitemaps from robots
  follow links to depth 2
  keep html
  robots allow "/private/"
}
```

The operator must list the host too, in `data.collector.crawl.robots-override-hosts`, so a text alone never
overrides `robots.txt`. The Acme crawl with the line above, on the stack of `just up acme`, which lists no host, sent
nothing and failed. The first line of the `failure-cause` of its report, without the name of the exception in front:

```text
The robots allow 1 of the crawl site is for the host www.example.com, which the operator does not list in data.collector.crawl.robots-override-hosts: a text alone never overrides robots.txt
```

With the line `data.collector.crawl.robots-override-hosts=www.example.com` in
`data-collector-server/local/conf/application.properties` and the stack started again, the crawl stored
`/private/report`, and its record says so:

```json
{
  "rule": 1,
  "url": "https://www.example.com/private/report",
  "found": "link",
  "depth": 1,
  "from": "49365e2b6b265ccba4bed01f5fa3cbcf",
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

Under the prefix, a page's `noindex` and `nofollow` do not hold either. The override never lifts a `crawl-delay` or
the limits of a host ([`robots allow`](../language/crawl.md#robots-allow)).

## Redirects

dc follows each redirect itself, one hop at a time, at most 10 hops (`data.collector.http.redirects.max`). Each hop
must stay in the scope and be allowed by `robots.txt`, or it is not followed: the URL's outcome is `redirect`, with a
code such as `crawl.left-scope` ([the record of an entry](../language/crawl.md#the-record-of-an-entry)). A later link
to the URL a redirect ended at is `seen`. The manifest gives the final URL whole, as for `/old-products`
[above](#what-the-stream-holds).

## Pages made by scripts: the browser

dc's own fetcher, `http`, gets what the server sends. Some sites make their text or their links with scripts, which
only a browser runs. For those, the crawl names the [fetcher](../glossary.md#fetcher) `browser`
([`browser 1`](../extensions/browser.md)), which renders each HTML page in
[Lightpanda](../glossary.md#lightpanda), a headless browser in a container of its own. Use it only when `curl` of a
page does not show what you want: a rendered page costs the site more requests and takes more time.

### A crawl through the browser

`examples/compose/crawl` runs dc, two Lightpanda browsers and a small site, and crawls the site
([`examples/README.md`](https://github.com/descoped/data-collector-project/blob/master/examples/README.md#a-crawl-through-a-browser) says how to start it). The Acme stand-in
cannot show the browser: it answers dc's own requests, and a browser would ask the internet. The example's
`crawl.dc`, without its comments:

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

`site` is the site's name on the example's Docker network ([A site on a private
network](#a-site-on-a-private-network)). Its home page has no links to its news in its HTML: a script adds them. A
run of the example printed one line for each URL:

```text
outcome  kind  found    url
stored   html  start    http://site/
stored   html  link     http://site/about.html
stored   html  sitemap  http://site/archive.html
stored   pdf   link     http://site/files/guide.pdf
gone     -     link     http://site/gone.html
stored   html  link     http://site/news/first.html
stored   html  link     http://site/news/second.html
```

The two news pages are there only because the browser ran the home page's script.

### What changes with the browser

With `fetch with`, dc asks for each URL with a `HEAD` first. HTML, or a `405` or `501` from a site that does not
answer `HEAD`, is fetched through the browser, and anything else through `http`. The site's access log, read in
`examples/compose/crawl`, shows it, with dc at the address ending in `.4` and the browsers at `.2` and `.3`:

```console
$ docker compose logs --no-log-prefix site \
    | awk '/HTTP\/1/ {print $1, $6, $7, $9}'
10.231.77.4 "GET /robots.txt 200
10.231.77.4 "GET /sitemap.xml 200
10.231.77.4 "HEAD /archive.html 200
10.231.77.4 "HEAD / 200
10.231.77.2 "GET / 200
10.231.77.3 "GET /archive.html 200
10.231.77.2 "GET /news.js 200
10.231.77.2 "GET /news.json 200
10.231.77.4 "HEAD /files/guide.pdf 200
10.231.77.4 "HEAD /news/second.html 200
10.231.77.4 "HEAD /news/first.html 200
10.231.77.4 "HEAD /gone.html 404
10.231.77.4 "HEAD /about.html 200
10.231.77.4 "GET /files/guide.pdf 200
10.231.77.4 "GET /gone.html 404
10.231.77.2 "GET /news/second.html 200
10.231.77.3 "GET /news/first.html 200
10.231.77.2 "GET /about.html 200
```

The PDF and the missing page went through `http`. The browser fetched the HTML pages and the home page's `news.js`
and `news.json`. What else changes:

- **The document** is the page after its scripts ran, and its links are read from it.
- **The page's own requests** go only to its origin or where dc's address guard allows, and wait for the host
  limiter as dc's own do.
- **A script or a `meta refresh`** that moves to another page is stopped. dc follows the document's redirects.
- **No login.** A crawl with both `auth` and `fetch with` is refused (`fetch.credentials`).
- **The manifest** has `fetch-info` in place of `http-info`.

The `fetch-info` of the home page:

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

`requests` counts the page's own two requests. The options `wait` and `selector` say when a page is taken. Leave out
`engine`, which is for a journey. [`browser 1`](../extensions/browser.md) has every option, and
[Lightpanda, for the fetcher `browser`](operations.md#lightpanda-for-the-fetcher-browser) tells how to run the
browsers.

## A site behind a login

`auth name`, the first line of a crawl, names a [login](../glossary.md#login) of the specification. Its session goes
with every request to the source's origin and the origins the login lists with `for`, `robots.txt` and the sitemaps
too, and with no other request. A crawl with a login fetches through `http` only. [Logins](logins.md) tells how to
write each kind of login.

A site whose login needs a person in a browser is crawled with a [journey](../glossary.md#journey) beside the crawl.
The journey logs in and gives the login its session:

```dc
specification AcmeInvoices "The invoices of an Acme customer" {
  uses api 1, crawl 1, journey 1, auth 1, css 1, browser 1
  topic "acme-invoices"

  source "https://www.example.com"

  auth customer from signin

  journey signin "/sign-in" {
    fetch with browser(engine = 'chromium')
    click css 'button[type=submit]'
    wait for url "/account/" up to 2m
  }

  crawl invoices "/account/invoices/" {
    auth customer
    within "/account/invoices/"
    follow links to depth 1
    keep html, pdf
  }
}
```

The journey is the first function, runs in a browser, has no steps on its last page, and gives its session to the
crawl's login. Otherwise the check refuses the crawl (`crawl.not-alone`). This text passes the check. Each run, a
resume too, runs the journey first, so it may need the person again. A journey needs what the operator provides
([What the operator provides](journeys.md#what-the-operator-provides)), and the stand-in has no login page, so no run
is shown.

Not finished: when a journey stands beside the crawl, the check does not reach the crawl's values, queries and
fetcher. A mistake such as `follow links in css 'a[[['` passes. Check the crawl first in a text of its own, without the
journey and its login.

## How fast a crawl asks

Every request waits for dc's [host limiter](../glossary.md#host-limiter), which all tasks of a server share
([Limits per host](limits.md)). A host of the scope that the text gives no `limits` gets the
defaults of a crawl: at most 2 requests at once, and a start at most every half second, as the dry run
[above](#checking-a-crawl-before-it-runs) showed. A `limits` block for the host replaces both:

<!-- fragment -->
```dc
source "https://www.example.com" {
  limits {
    at most 2 at once
    at most 1 per second
    blocked when body under 2 KB
  }
}
```

`blocked when body under` reads the size of documents only, never of `robots.txt`, a sitemap or a `HEAD`. With
`fetch with`, an HTML page is two requests at the limiter. [Limits](../language/api.md#limits) has every word of a
`limits` block, and [Read the limits](rest-api.md#read-the-limits) shows a host's state now.

## Running, stopping and resuming

A crawl runs as a [task](../glossary.md#task) ([Start a task](rest-api.md#start-a-task)). It reads the task settings
`limit` (the most URLs the run starts), `debug` and `previous`. `DELETE /tasks/<task-id>` stops it. To resume or
recrawl, it needs a content store that keeps what it writes, such as `rawdata`.

![Batches of the frontier become messages and commits; followed links join the frontier](https://github.com/descoped/data-collector-project/blob/master/docs/user/images/crawl-loop.svg)

The figure shows how a crawl goes through its URLs:

- **[Frontier](../glossary.md#frontier).** The crawl's URLs, in the order dc found them: the start, the sitemaps'
  entries, then the links.
- **Batches.** dc fetches 16 URLs at a time, several at once, and writes them in the frontier's order.
- **Commits.** After each batch, dc writes a [commit record](../glossary.md#commit-record) to `<topic>-pages`.
- **Links.** A link that passes the checks joins the frontier when its batch commits.

So the order of the topic depends on the text and the site, never on timing.

### Resume

To go on after a crawl that stopped, failed or ended at the task's `limit`, start the same text again, with the same
parameters and topic. The run replays the commit records, fetches the batch after the last one again, and writes only
the URLs that the topic does not have.

On a stack started from nothing, the Acme crawl with the task setting `limit=3` started three URLs and stopped:

```console
$ curl -si -X PUT "$DC/tasks?limit=3" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-site-crawl.dc
HTTP/1.1 201 Created
Content-Length: 0
```

Its report said `"requests": 5` and `"published": 3`, and the stand-in saw these requests:

```text
"GET /robots.txt 200
"GET /sitemap.xml 200
"GET /about 200
"GET /products 200
"GET / 200
```

The limit cut the first batch of four URLs, so the batch did not commit. The same command without `?limit=3` resumed
the crawl. Its report said `"requests": 8` and `"published": 4`, and it added these lines to the log:

```text
"GET /robots.txt 200
"GET / 200
"GET /products 200
"GET /blog/first-post 200
"GET /about 200
"GET /blog/ 200
"GET /old-products 301
"GET /news/draft 200
"GET /products 200
```

The second run read `robots.txt` again but not the sitemap, whose seeding had committed. It fetched the first batch
again, wrote only `/blog/first-post`, and went on. The topic then held the seven messages of a crawl that never
stopped, each once. A third run sent nothing: a crawl that has ended does nothing more on its topic.

A run resumes only the same crawl, by its [fingerprint](../glossary.md#fingerprint): the crawl's id and its values, as
the parameters filled them in. A changed crawl on an old topic fails before it sends anything, and its log says `The
topic holds another crawl than site, or this crawl with other values: give the run a new topic`.
[Resume](../language/crawl.md#resume) has the rule.

### When a run fails

A run fails when a host blocks it, when a `robots.txt` or a sitemap cannot be read, and at the tenth URL in a row that
failed with a `5xx`, a `429` or no answer. Fewer failed URLs are written with the outcome `failed`, so read the
outcomes of a run that ended well too ([When a run fails](../language/crawl.md#when-a-run-fails)).

## Recrawling: storing only what changed

A [recrawl](../glossary.md#recrawl) crawls the site into a new topic, compares each document with an earlier run of
the same crawl, named by the task setting `previous`, and stores only what changed. Since each recrawl writes a topic
of its own, the topic takes a parameter. The file `examples/compose/acme/acme-site-recrawl.dc` is the Acme crawl with
the topic `acme-site-<run>`:

```dc
specification AcmeSiteRecrawl "Crawl the web site of Acme again" {
  uses api 1, crawl 1
  topic "acme-site-${run}"
  parameter run = "2"

  source "https://www.example.com"

  crawl site "/" {
    within "/"
    sitemaps from robots
    follow links to depth 2
    keep html
  }
}
```

With the stack started again to write the new topic as files (`ACME_DUMP_TOPIC=acme-site-2 just up acme`), the
recrawl compares with `acme-site`:

```console
$ curl -si -X PUT "$DC/tasks?previous=acme-site" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-site-recrawl.dc
HTTP/1.1 201 Created
Content-Length: 0
```

`run` kept its default, so the topic is `acme-site-2`. The report said `"requests": 9` and `"published": 7`, and the
stand-in saw these requests:

```text
"GET /robots.txt 200
"GET /sitemap.xml 200
"GET / 304
"GET /blog/first-post 304
"GET /about 304
"GET /products 304
"GET /blog/ 304
"GET /news/draft 200
"GET /old-products 301
"GET /products 304
```

dc sent back the `ETag` and `Last-Modified` the stand-in had given, and the stand-in answered `304 Not Modified` for
every page dc had stored. The records of the new topic:

```console
$ cd data-collector-server/local/rawdata/dump/acme-site-2
$ jq -c '{url, outcome, status}' $(ls -1tr */crawl.json)
{"url":"https://www.example.com/","outcome":"unchanged","status":304}
{"url":"https://www.example.com/products","outcome":"unchanged","status":304}
{"url":"https://www.example.com/about","outcome":"unchanged","status":304}
{"url":"https://www.example.com/blog/first-post","outcome":"unchanged","status":304}
{"url":"https://www.example.com/blog/","outcome":"unchanged","status":304}
{"url":"https://www.example.com/old-products","outcome":"unchanged","status":304}
{"url":"https://www.example.com/news/draft","outcome":"noindex","status":200}
```

An `unchanged` message holds no document. Its record names the topic and position that hold it, and the `etag`,
`last-modified` and `sha-256` the next recrawl compares with. The record of `/old-products`, without its links:

```console
$ jq 'del(.links)' eb169c50133417a4193ae915d2ae4610/crawl.json
{
  "rule": 1,
  "url": "https://www.example.com/old-products",
  "found": "link",
  "depth": 1,
  "from": "49365e2b6b265ccba4bed01f5fa3cbcf",
  "outcome": "unchanged",
  "status": 304,
  "kind": "html",
  "document": {
    "topic": "acme-site",
    "position": "eb169c50133417a4193ae915d2ae4610"
  },
  "etag": "\"6b1e9575-1a2\"",
  "last-modified": "Sun, 13 Dec 2026 12:54:13 GMT",
  "sha-256": "28edeab0f3d84870f5e5d523ed985bb0c7a46cbb97c3145eef39808f68ea037f",
  "final-url": "https://www.example.com/products"
}
```

The next recrawl compares with this one: `?run=3&previous=acme-site-2`. Its records still name `acme-site`, where
the documents are, so keep a topic as long as a later one points to it. `previous` equal to the run's own topic is
refused with `400 Bad Request`.

A URL is `unchanged` in three cases:

- **The same bytes.** The answer is a `2xx` whose document has the same SHA-256.
- **A `304`.** dc asks with `If-None-Match` and `If-Modified-Since`, and only the URL that gave them: for
  `/old-products`, its final URL `/products`.
- **No request.** With `revisit after n days` in both crawls, a URL whose sitemap gives the same `lastmod` and that
  was asked for fewer than n days ago is not asked. Use it only for a site whose `lastmod` you trust.

A URL with no earlier document, such as the `noindex` page, is asked for in full. With `fetch with`, an HTML page is
rendered again and compared by the bytes of the rendering. [A recrawl](../language/crawl.md#a-recrawl) has every
rule.

## Reading what was collected

Each message holds the record under the content key `crawl`, the document under `document` when it was stored, and
the manifest ([What the stream holds](#what-the-stream-holds)). The outcome of a record is one of these, and
[the record of an entry](../language/crawl.md#the-record-of-an-entry) lists every field:

| Outcome | What came of the URL |
|---|---|
| `stored` | A document of a kind the crawl keeps, stored with the message. |
| `unchanged` | In a recrawl, a document an earlier crawl stored. |
| `not-kept` | A document of another kind: fetched and not stored. |
| `noindex` | A document whose page or `X-Robots-Tag` says `noindex`: fetched and not stored. |
| `gone` | A `404` or `410`. |
| `refused` | Another `4xx`, a `1xx`, a `3xx` dc does not follow, or an answer dc cannot decode. |
| `failed` | A `5xx`, a `429` or no answer, after the attempts. |
| `too-large` | A body over the most a body may be. |
| `disallowed` | A URL that the `robots.txt` of this run disallows, though an earlier run queued it: not asked for. |
| `redirect` | A redirect dc did not follow, with its code ([Redirects](#redirects)). |

Read the topics with [rawdata-client](https://github.com/descoped/rawdata-client-project), or have the server write
one topic as files, as the Acme setup does.

## A site on a private network

dc keeps away from loopback, private, link-local and metadata addresses, so that a link, a redirect or a script
cannot reach into your network ([The address guard](security.md#the-address-guard)). A host the text writes passes,
except a metadata address. So a site of your own on a private address needs its host in the text: the `source`, the
crawl's URL or a `within`. A private host the text does not write, such as one a page's script asks for, goes in
`data.collector.http.allowed-addresses` ([Configuration](configuration.md#redirects-and-the-address-guard)). In
Lightpanda, keep `--block-private-networks` and let the one address through with `--block-cidrs -<address>/32`, as
`examples/compose/crawl` does.
