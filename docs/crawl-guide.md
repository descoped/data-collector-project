# Crawling a site

How to write a crawl and run it. The rules of every word are in [crawl 1](language/crawl.md); this guide says what to
write when, and what to expect.

- [Try it](#try-it)
- [Write a crawl](#write-a-crawl)
- [robots.txt](#robotstxt)
- [The browser](#the-browser)
- [What the limiter does](#what-the-limiter-does)
- [Run it, run it again](#run-it-run-it-again)
- [Store only what changed](#store-only-what-changed)
- [Read what was collected](#read-what-was-collected)
- [A site on a private network](#a-site-on-a-private-network)

## Try it

[`examples/compose/crawl`](../examples/README.md#a-crawl-through-a-browser) runs dc, two browsers and a small site with
Docker Compose, and crawls the site. Its [`crawl.dc`](../examples/compose/crawl/crawl.dc) is the crawl to start from.

## Write a crawl

A crawl needs a start, a scope (`within`) and a way to find more URLs than the start (`sitemaps`, `follow`, or both):

```
specification SITE "Example site" {
  uses api 1, crawl 1
  topic "example-${run}"
  parameter run = "1"

  source "https://www.example.no"

  crawl site "/" {
    within "/"
    follow links to depth 2
  }
}
```

The lines of the `crawl` block stand in the order of this table:

| Line | Write it to |
|---|---|
| `auth shop` | send the login `shop` ([auth 1](language/auth.md)) with the crawl's requests. Not together with `fetch with`. |
| `fetch with browser()` | render the HTML pages in [a browser](#the-browser). |
| `within "/docs/" except "/docs/old/"` | say what may be fetched. A prefix of the URL as text: `"/docs"` also takes `/docs-old`. Repeat it for another folder or host (`within "https://files.example.no/"`). |
| `sitemaps from robots, "/extra.xml"` | take the URLs of the sitemaps `robots.txt` lists, and of ones you name. dc guesses none. |
| `follow links to depth 2` | follow the links of the pages, at most two from the start or a sitemap's URL. |
| `follow links in css 'main' to depth 2` | follow only the links inside `main`, not the menus (add `css 1` to `uses`). |
| `keep html, pdf, docx` | store these kinds only. Other documents are still fetched. Without it, every kind is stored. |
| `pages at most 500` | stop after 500 URLs. Start small. |
| `revisit after 7 days` | let a [recrawl](#store-only-what-changed) leave a URL unasked for a week when its sitemap says it has not changed. |
| `robots allow "/data/"` | fetch a folder that [`robots.txt`](#robotstxt) closes, on a host of your own. |

Before the first run, check the text (`POST /specifications/validate`) and try one page without sending anything: save
the page's response, and [`POST /specifications/dry-run?function=site`](rest-api.md#post-specificationsdry-run) shows
what dc would store of it and what it would do with each of its links ([A dry run of a
crawl](language/crawl.md#a-dry-run-of-a-crawl)).

## robots.txt

A crawl reads the `robots.txt` of each host of its scope first and obeys it: a closed URL is not fetched, and a link
to one has the fate `disallowed`. A `crawl-delay` spaces the requests. A `robots.txt` that cannot be read (a `5xx`, a
`429`, no answer) stops the crawl before it starts. Pages' `noindex` and `nofollow` are obeyed too.

For a service of your own you can override it, with two settings that must agree. In the text:

```
  crawl site "/" {
    within "/"
    follow links to depth 2
    robots allow "/private/"
  }
```

and on the server, the operator's list of hosts where that is allowed (exact hosts or `*.example.no`):

```properties
data.collector.crawl.robots-override-hosts=intern.example.no
```

Without the host in the list the run fails before it sends anything, so a text alone never overrides a `robots.txt`.
The record of a URL fetched that way says `"robots":"overridden"`. `robots allow "/"` opens the whole host
([the exact rules](language/crawl.md#robotstxt-and-the-override)).

Two things are never overridden: a `crawl-delay` and the limits. And dc says who it is: it sends
`User-Agent: data-collector/<version>`, and does not pose as a browser. Set `data.collector.http.contact` to an address
or a page where a site's owner can reach you.

## The browser

dc's own fetcher, `http`, gets what the server sends. Use the browser only when that is not enough: when the text or
the links of a page are made by its scripts. To find out, look at what the server sends (`curl` the page): if what you
want is in it, leave the browser out, as it is slower and asks the site for more.

```
  uses api 1, crawl 1, browser 1
  ...
  crawl site "/" {
    fetch with browser(wait = 'networkidle', selector = 'main a')
    within "/"
    follow links to depth 2
  }
```

`wait` is when the page is taken (`load`, `domcontentloaded` or `networkidle`, the default); `selector` waits for an
element as well. The server needs the browsers' addresses, one for each
([the keys, and how to start Lightpanda](administration.md#the-fetcher-browser)).

What changes with it:

- dc asks each URL with a `HEAD` first and renders only HTML. A PDF or a sitemap goes through `http` as before.
- What is stored is the page as the browser had it, not the bytes the server sent.
- No login, and the source's headers are not sent for a rendered page.
- A page asks for scripts, styles and data of its own, from its own site and from other public ones, at most 100 a
  page. The limiter does not count those requests.
- The page cannot lead the crawl away: dc follows redirects itself, and a script that moves to another page is
  stopped.

[The browser fetcher](architecture.md#the-browser-fetcher) says how each of these holds.

## What the limiter does

Every request to a host passes dc's [host limiter](language/api.md#limits), shared by all tasks of a server. It slows
down when the host is slow or says `429` or `503`, waits as `Retry-After` says, and stops asking a host that blocks.

A crawl of a host the text says nothing about gets careful defaults: at most 2 requests at once, a new one at most
every half second. A `limits` block for the host **replaces** both, so say what you want:

```
  source "https://www.example.no" {
    limits {
      at most 2 at once
      at most 1 per second
      blocked when body under 2 KB   // a site that answers a crawler with an empty page
    }
  }
```

`GET /limits` shows what the limiter does with each host now.

## Run it, run it again

The token dc requires is the secret file it reads: with [`examples/compose/crawl`](../examples/compose/crawl/compose.yaml),
`secrets/bearer-token` there.

```sh
DC_TOKEN="$(cat secrets/bearer-token)"
curl -H "Authorization: Bearer $DC_TOKEN" -X PUT 'localhost:9990/tasks?run=2026-12-08' \
  -H 'content-type: text/plain; charset=utf-8' --data-binary @site.dc
```

`GET /tasks` lists it while it runs, `GET /health` has its numbers, and with `?debug=true` the log says what came of
each URL. A crawl stores each URL once in its topic:

- **Stopped or failed?** Send the same text again, with the same parameters and `previous`: it goes on after its last
  complete batch.
- **Finished?** Sending it again does nothing.
- **Want the site again, or changed the crawl** (its URL, `within`, `sitemaps`, `follow`, `keep`, `pages`, `revisit
  after`, `robots allow` or `fetch with`)? Give it a new topic, here with `?run=...`. A changed crawl on an old topic
  fails and says so.

A run fails when the host blocks it, when a sitemap cannot be read, and when ten URLs in a row fail. Fewer failed URLs
than that do not fail it: they are stored as `failed`, and a later run of the same topic does not fetch them again. So look at the outcomes of a run
that ended well, too. With the browser, a browser that cannot be reached shows this way, and the log says only that
requests failed.

## Store only what changed

To follow a site, crawl it again into a new topic and name the topic of the last crawl, which must have ended:

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X PUT 'localhost:9990/tasks?run=2026-12-15&previous=example-2026-12-08' \
  -H 'content-type: text/plain; charset=utf-8' --data-binary @site.dc
```

The new topic has a message for each URL as before, but a document that has not changed is not stored again. Its
outcome is `unchanged`, and its record says which topic and position hold the document, so **keep the older topics**.

What you save depends on the site:

- A server that gives `ETag` or `Last-Modified` is asked whether the page changed, and answers `304` without it.
- Another is asked for the whole document, which dc compares with the one it has: only the storing is saved.
- A page the browser renders is rendered again every time and compared, as the server cannot say what its scripts show.
- With `revisit after 7 days` in the crawl, a URL whose sitemap gives the same `lastmod` as then, and that was asked for
  less than seven days ago, is not requested at all. Use it only when you trust the site's `lastmod`. The first crawl
  needs the line too, as dc keeps the time of a request only then.

After a change to the crawl's URL, `within`, `sitemaps`, `follow`, `keep`, `pages`, `robots allow` or `fetch with`, the
next recrawl asks for every page in full once, and still stores only what changed. The exact rules are in
[A recrawl](language/crawl.md#a-recrawl).

## Read what was collected

The topic has one message for each URL, in the order the crawl found them. Its position is made from the URL alone
(32 hex digits), so a URL has the same position in every topic. A message holds:

| Content key | What it is |
|---|---|
| `crawl` | dc's record: `url`, `found` (`start`, `sitemap` or `link`), `depth`, `from` (the page that linked to it), `outcome`, `status`, `kind` and `links`, each with its fate; for `unchanged`, `document` with the topic and position that hold the document |
| `document` | the document as it was got, when the outcome is `stored` |
| `manifest.json` | what was got: for a `document`, its URL, content type, kind, size and SHA-256, with `http-info` (the headers) or, for a rendered page, `fetch-info` (the status, and how many requests the page made; `browser` there is what the browser calls itself, and Lightpanda gives a Chrome version) |

The outcomes are listed in [A run](language/crawl.md#a-run), the fates of links in [Links](language/crawl.md#links).
The topic `<topic>-pages` is the crawl's own bookkeeping, which a later run reads.

Read the topic with [rawdata-client](https://github.com/descoped/rawdata-client-project) and the provider settings of
the server. For a look without it, the server can also write one topic as files
([Rawdata dump](administration.md#rawdata-dump)), as the compose example does.

## A site on a private network

dc and the browser keep away from private and loopback addresses, so that a link or a script cannot reach into your
network. A site of your own on such an address needs this:

| Who | What to set |
|---|---|
| dc | Write the host in the text (the `source` or a `within`): dc reaches a host the text writes. A private host the text does not write, such as one a page's script asks, goes in `data.collector.http.allowed-addresses`. |
| The browser | Keep `--block-private-networks` and let the one address through: `--block-cidrs -10.1.2.3/32`. |

A site on the internet needs neither: its addresses are public. The compose example needs the second, because the
containers of its network have private addresses.
