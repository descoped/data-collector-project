---
title: "browser 1"
description: >-
  The fetcher browser 1, a plug-in: a page rendered in a headless browser before its steps read it, its
  options, the page's own requests under dc's guard and host limiter, and the browser session of a journey.
---

# browser 1: pages rendered in a browser

<!-- generated about -->
| | |
|---|---|
| Feature | `browser` |
| Version | 1 |
| Kind | fetcher |
| Uses line | `uses browser 1` |
| JSON document | [`browser-1.json`](browser-1.json) |
<!-- end generated about -->

This document is the reference of `browser 1`, the [fetcher](../../../docs/glossary.md#fetcher) that renders a page in
a headless browser before dc reads it. It tells how a text names the fetcher, what each option does, how a page is
rendered, what the page may reach, what a fetch reports, how the fetcher opens the browser session of a journey, and
which mistakes dc reports. It is for people who write specifications for sites whose pages are made by scripts, and
for crawls of such sites. What changes in a crawl with the browser is in the guide
[Crawling: pages made by scripts](../../../docs/user/crawling.md#pages-made-by-scripts-the-browser), and how to run
the browsers beside dc is in [Operations](../../../docs/user/operations.md#the-browsers).

The fetcher is a [plug-in](../../../docs/glossary.md#plug-in) that the server image ships. A text that uses it names it
on its `uses` line, as in `uses api 1, crawl 1, browser 1`, and names it where a request or a crawl is fetched.

## An example

This specification crawls the Acme web site and renders each HTML page in the browser before dc reads its links:

```dc
specification AcmeSiteRendered "The web site of Acme, rendered in a browser" {
  uses api 1, crawl 1, browser 1
  topic "acme-site-rendered"

  source "https://www.example.com" {
    limits {
      at most 4 at once
    }
  }

  crawl site "/" {
    fetch with browser(wait = 'networkidle', selector = 'main a')
    within "/"
    sitemaps from robots
    follow links to depth 2
    keep html
  }
}
```

The crawl starts at `/` and follows the links of each page to depth 2, within the site. Each page is asked for with
`HEAD` first, and an HTML page is fetched through the browser, which takes it when no request of the page has been open
for half a second and the page has a link in its `main` element. The links dc follows are those of the rendered page.

`fetch with` is a word of [`api 1`](../../../docs/language/api.md#fetchers), which a request, a feed and a crawl
([crawl 1](../../../docs/language/crawl.md#fetch-with)) take. A journey opens its browser session through the same
fetcher, with `engine = 'chromium'` ([journey 1](../../../docs/language/journey.md#the-fetcher-of-a-journey)). The
Acme stand-in cannot run this text: it answers dc's own requests, and a browser would ask the internet.
`examples/compose/crawl` crawls a small site through the browser, and
[Crawling](../../../docs/user/crawling.md#a-crawl-through-the-browser) shows its run.

## Grammar

In the notation of [the core's grammar](../../../docs/language/core.md#grammar). `browser 1` gives the name and the
options that follow `fetch with` in [`api`'s `fetch`](../../../docs/language/api.md#grammar):

```ebnf
fetcher    = "browser" "(" [ fetch-option { "," fetch-option } ] ")" ;
```

`fetch-option` is the production of `api`, `name = value` or a name alone, which passes the value of that name
([api 1](../../../docs/language/api.md#grammar)).

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `browser` | a fetcher | `"browser" "(" [ fetch-option { "," fetch-option } ] ")"` |  | Renders a page in a headless browser (Lightpanda, over the Chrome DevTools Protocol) and gives the rendered HTML, holding every request the page makes to dc's guard; a redirect, and an answer that is not HTML or not a success, is given as the source gave it. With engine = 'chromium', opens the browser session of a journey in a Chromium of its own, used once. |
<!-- end generated words -->

## Options

Each option is written by its name, `name = value`. None is required.

<!-- generated options -->
| Option | Type | Required | What it is |
|---|---|---|---|
| `wait` | text | no | When the page is taken: load, domcontentloaded or networkidle, the default, when no request of the page has been open for half a second. |
| `selector` | text | no | A CSS selector the page must match before it is taken, waited for after wait within the time of the attempt. |
| `engine` | text | no | The browser: lightpanda, the default, which renders pages, or chromium, which opens the browser session of a journey. |
<!-- end generated options -->

The check refuses a `wait` or an `engine` that is none of its values, and a `selector` that is blank, longer than 1024
characters or holds a control character. Every problem is in one diagnostic (`fetch.options`). An option given as a
name or a setting is checked when the run uses it, and a wrong value then fails each attempt of the request.

The engine decides what the fetcher does. `lightpanda` renders the page of a request, a feed or a crawl. `chromium`
opens the browser session of a journey and renders no page. The check does not tell the two apart. A request or a
crawl with `engine = 'chromium'`, and a journey without it, pass `POST /specifications/validate` and fail when the run
uses the fetcher. `wait` and `selector` are a page's options, and a journey's session refuses them.

## How a page is rendered

Each attempt of a request through the browser renders its page in a browser of Lightpanda of its own, over one
connection of the Chrome DevTools Protocol.

- **A slot.** The page takes a slot of a browser. `data.collector.browser.endpoints` lists the browsers and
  `data.collector.browser.slots-per-endpoint` the pages each renders at once. Slots are given in the order they are
  asked for, from the browser with the fewest in use, and a browser whose connection failed is passed over for ten
  seconds while another has a free slot. Every run of the server that names the same browsers shares their slots. A
  page that gets no slot within the time of its attempt fails.
- **A `GET` only.** The browser renders a `GET`. A request of another method through it fails each attempt.
- **The document.** The page's own request is sent with the request's headers and those dc adds
  ([api 1](../../../docs/language/api.md#fetchers)), and with the browser's own headers where those set none. A
  request through the browser has no login and no signer (`fetch.credentials`). The answer decides what is given:
  - a redirect (`301`, `302`, `303`, `307` or `308` with a `Location`) is given back unfollowed. dc follows it, one hop
    at a time, with the same fetcher ([Redirects](../../../docs/language/api.md#redirects));
  - a `2xx` answer of HTML (`text/html` or `application/xhtml+xml`) is rendered;
  - any other answer is given as the source gave it, its body unrendered.
- **When the page is taken.** The page is taken when its document reaches `wait`. With `selector`, the browser is
  then asked every tenth of a second whether the page matches it, and the page is taken when it does.
- **The time.** Everything happens within the time of one attempt, `data.collector.http.request-timeout`, less a tenth
  of it, but never more than a second less. A fetch that is not done by then fails with its reason, such as
  `The page did not reach networkidle within the time of the attempt`. The slot is given back however the page ended.
  Closing the connection drops the page, its requests and its cookies.
- **A navigation is stopped.** When a script or a `meta refresh` moves the page to another document, the navigation
  is not made. The page is taken as it stands, and the fetch reports `navigation: blocked`. A navigation that comes
  before the document was rendered fails the attempt. A frame's or a window's document (an `iframe`,
  `window.open`) is never loaded.
- **What is given.** A rendered page is the HTML the browser holds, in UTF-8, with the content type
  `text/html; charset=utf-8`. It has the source's answer headers besides, without `Content-Length`,
  `Content-Encoding` and `Transfer-Encoding`, which describe the source's body. `ETag` and `Last-Modified` are kept,
  since they describe the source's document. A rendered page, or a body given unrendered, larger than
  `data.collector.http.max-body-bytes` fails the request (`response.too-large`).

A [dry run](../../../docs/glossary.md#dry-run) calls no fetcher. It answers the request with the saved response.

## What a page may reach

What the browser may reach is dc's to decide. Every request a page makes goes only to the page's origin or where dc's
[address guard](../../../docs/glossary.md#address-guard) allows, at most `data.collector.browser.page-requests` of them
a page, with dc's `User-Agent` and none of the request's headers. The requests let through and those that wait for the
host limiter count toward that most, and one past it is refused. A request the guard does not let go is refused in
the browser, and the page renders without it.

## A page's requests and the host limiter

Each request a page makes waits for dc's [host limiter](../../../docs/glossary.md#host-limiter) of its host before it
is sent, as dc's own requests do. It counts against the host's `at most n per second|minute`, its budgets (a
`cost ... for "path"` line holds for it too), a pause a `Retry-After` asked for, and a block. A request to the page's
own host runs under the place the page holds there: it is not counted against `at most n at once`, so a page under
`at most 1 at once` still gets its scripts, and may have as many of them at its host at once as
`data.collector.browser.page-requests` allows; the rate caps, the budgets, a pause and a block still hold for each. A
request to another host takes a place at that host, and gives it back with its answer.

Its answer is read as dc's own: a `429` or a `503` with `Retry-After` pauses the host, a failed connection counts as
a busy host, and `busy when` and `blocked when status` decide what it was. Its size is no signal, since a small
script is no block page. The time a request to the page's own host took is not taken as the host's: a script
answers faster than a page renders, and the limiter would take the pages for slow.

A request the limiter refuses (the host blocked dc, a budget is spent, or it would not start before the page's time
is up) is failed in the browser and counted in `requests-refused`, and the page renders without it. An answer that is
a block is failed too. dc never tries such a request again. Two pages rendered at once may each wait for the other's
host: a page on host A whose script is on host B, and a page on B whose script is on A, both under
`at most 1 at once`. Neither waits past its page's time; the script is then refused and the page renders without it.

## What a fetch reports

A fetch through the browser reports these details. The [manifest](../../../docs/glossary.md#manifest) of a stored
document keeps them under `fetch-info`, with the fetcher's name, the URL it ended at and the status
([api 1](../../../docs/language/api.md#fetchers)). [Crawling](../../../docs/user/crawling.md#what-changes-with-the-browser)
shows one.

| Detail | What it says |
|---|---|
| `rendered` | `true` for a rendered page, `false` for an answer given as the source gave it. |
| `wait` | The `wait` the page was taken at, for a rendered page. |
| `requests` | The requests of the page that were let through. |
| `requests-refused` | The requests of the page that were refused: past `data.collector.browser.page-requests`, where dc's guard does not let them go, the document of a frame or a window, or refused by the host limiter. |
| `navigation` | `blocked`, when the page tried to move to another document and was taken as it stood. |
| `browser` | The browser's name and version, as the browser tells them. Lightpanda gives a Chrome version. |
| `js-errors` | The script errors on a rendered page, as Lightpanda counts them. |
| `bot-challenge` | `true` when Lightpanda found a challenge for bots on a rendered page. |

## The browser session of a journey

With `engine = 'chromium'` the fetcher opens the browser session of a [journey](../../../docs/glossary.md#journey)
in Chromium. The rules of a journey, its steps, its secrets and its run are in
[journey 1](../../../docs/language/journey.md#the-fetcher-of-a-journey). This is what the fetcher does.

- **One session to a browser.** `data.collector.browser.chromium.endpoints` lists the browsers, each by the `http`
  URL of its DevTools server, with a host and a port. Each holds one session at a time. A session waits for a free
  browser within the time of its opening, and fails when none is free.
- **Each browser is used once.** When the session ends, the fetcher closes the browser, whose process ends, and the
  platform starts a fresh one
  ([Operations](../../../docs/user/operations.md#chromium-behind-an-egress-proxy-for-journeys)). A browser that still
  holds an earlier session is closed, and its fresh one waited for.
- **Through the egress proxy.** The session goes out through the
  [egress proxy](../../../docs/glossary.md#egress-proxy) that `data.collector.browser.chromium.egress-proxy` names,
  for every address, loopback too. Without the key no session opens. dc checks each URL the session opens itself
  against its address guard before the browser is asked.
- **dc says it is dc.** The session's `User-Agent` is the browser's own, followed by dc's.
- **No download.** A click that would download a file saves nothing.
- **The browser reports nothing.** The session turns on no part of the DevTools Protocol that reports what a page
  does, so the browser tells dc nothing of its traffic, the page's scripts or its document. A step runs a function of
  the plug-in's in a world of its own beside the page's scripts, and gets back only a yes or a no, a code or the
  place of an element. The one exception is the redirect that ends a login through the journey: one pattern catches
  it, and it is failed in the browser
  ([A login through a journey](../../../docs/language/journey.md#a-login-through-a-journey)).
- **A click and a choice as a person makes them.** A `click` presses and releases the mouse at the middle of the
  element. A `select` sets the option and tells the page with `input` and `change` events.
- **A secret typed over a connection of its own.** A `type` writes its secret into a field of the top document only,
  after it checked that the document's origin is one the secret is bound to, in one message built in guarded memory
  ([Secrets](../../../docs/language/journey.md#secrets)).

## Codes

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `fetch.options` | A fetch with that misses an option the fetcher requires, gives one it does not take or a value of another type, or gives options the fetcher's own check refuses. |
<!-- end generated codes -->
