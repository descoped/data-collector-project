---
title: "browser 1"
description: >-
  The fetcher browser 1, a plug-in: a page rendered in a headless browser before its steps read it, its
  options, and the browser session of a journey.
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

This document is the reference of `browser 1`, the fetcher that renders a page in a headless browser before dc reads
it. It tells how a text names the fetcher, what each option does, and which mistakes dc reports. It is for people who
write specifications for sites whose pages are made by scripts, and for crawls of such sites. How to run the browsers
beside dc, and what changes in a crawl with them, is in the guide
[Crawling: pages made by scripts](../../../docs/user/crawling.md#pages-made-by-scripts-the-browser).

The fetcher is a [plug-in](../../../docs/glossary.md#plug-in) that the server image ships. A text that uses it names it
on its `uses` line, as in `uses api 1, crawl 1, browser 1`, and names it where a request or a crawl is fetched:

```dc
crawl site "/" {
  fetch with browser(wait = 'networkidle', selector = 'main a')
  within "/"
  follow links to depth 2
}
```

`fetch with` is a word of [`api 1`](../../../docs/language/api.md); a crawl takes it ([crawl 1](../../../docs/language/crawl.md)).
A journey opens its browser session through the same fetcher, with `engine = 'chromium'`
([journey 1](../../../docs/language/journey.md)).

## Grammar

```ebnf
fetcher    = "browser" "(" [ option { "," option } ] ")" ;
option     = name "=" value ;
```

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

What the browser may reach is dc's to decide. Every request a page makes goes only to the page's origin or where dc's
guard against loopback, private and metadata addresses allows, at most `data.collector.browser.page-requests` of them
a page, with none of the request's headers. The browser follows no redirect of the document: dc follows it, hop
by hop. Only a page that answers `2xx` with HTML is rendered; any other answer is given as the source gave it.

Each request a page makes waits for dc's host limiter of its host before it is sent, as dc's own requests do. It
counts against the host's `at most n per second|minute`, its budgets (a `cost ... for "path"` line holds for it
too), a pause a `Retry-After` asked for, and a block. A request to the page's own host runs under the place the page
holds there: it is not counted against `at most n at once`, so a page under `at most 1 at once` still gets its
scripts, and may have as many of them at its host at once as `data.collector.browser.page-requests` allows; the rate
caps, the budgets, a pause and a block still hold for each. A request to another host takes a place at that host,
and gives it back with its answer. Its answer is read as dc's own: a `429` or a `503` with `Retry-After` pauses the
host, and `busy when` and `blocked when status` decide what it was; its size is no signal, since a small script is no
block page. The time a request to the page's own host took is not taken as the host's: a script answers faster than
a page renders, and the limiter would take the pages for slow. A request the limiter refuses (the host blocked dc,
a budget is spent, or it would not start before the page's time is up) is failed in the browser and counted in
`requests-refused`, and the page renders without it. An answer that is a block is failed too. dc never tries such a
request again. Two pages rendered at once may each wait for the other's host: a page on host A whose script is on
host B, and a page on B whose script is on A, both under `at most 1 at once`. Neither waits past its page's time;
the script is then refused and the page renders without it.

## Codes

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `fetch.options` | A fetch with that misses an option the fetcher requires, gives one it does not take or a value of another type, or gives options the fetcher's own check refuses. |
<!-- end generated codes -->
