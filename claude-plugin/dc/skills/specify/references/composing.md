# Composing a specification: the questions and the decisions

Use this after `SKILL.md` has chosen the mode. Each section lists what to ask, what to decide, and where the rule is
written (`<plugin>/docs`). Ask the user in one batch, with a suggested answer to each; do not guess what the source does.

## Any specification

Ask: what is the source's base URL; what the collected data is called (the topic); whether a run is once, or repeated
to collect only what changed; whether the source needs a credential (then which kind: a header token, a login by
requests, OAuth, a person in a browser); and any limit the source states (requests per second, a quota, blocks).

Decide, in this order, because each depends on the one before:

1. **The source and its headers** (`source`, `header`): one origin; the text's own host is what credentials are bound
   to. [user/specifications.md, The topic and the source](../../../docs/user/specifications.md#the-topic-and-the-source).
2. **The first request** (`get`, `post`, `feed`): a path from the source, with `${name}` placeholders for the values
   that change between requests.
3. **What an answer holds**: entries (`items`), the key of each (the source's own id, stable and unique), and what is
   stored (`store`, named: the name is the file's name in the position).
4. **How it pages** ([Pagination styles](../../../docs/user/specifications.md#pagination-styles)): a next page's number or link
   in the answer (`next`), an offset (`next ... + 100`), or the end by a condition (`stop when`).
5. **What a later run does** ([Carried values](../../../docs/user/specifications.md#carried-values-for-the-next-pass)):
   `carry` a time or a value from the end of the pass so the next pass starts from it, or nothing: then every run asks
   again and stores only the positions the topic lacks.
6. **What the source may refuse** (`accept` for statuses that are an answer, `retry while` for ones to try again,
   `limits` for caps, budgets and blocks): [user/limits.md](../../../docs/user/limits.md).

## An API: a request, a feed, a call for each entry, a bulk file, the changes

An API is a set of URLs that answer with documents, usually JSON or XML. What decides the text is how it hands over
many entries; the first sections of `SKILL.md` list the ways. The examples named here are the made-up Acme's: shapes to
copy, with the user's own names in the user's text. Read in [language/api.md](../../../docs/language/api.md): *How a
specification runs*, *Feeds*, *Steps*, *Values of a run*, *Positions and the content stream*.

- **One answer holds the entries** (`acme-orders-page.dc`). A `get` or `post` with `items`: the query that finds the
  entries, the query that gives each its key, and `store`.
- **A list in pages** (`acme-orders.dc`). A `feed`. Decide what the answer gives for the next page and write the `start`
  and `next` lines for it: a page number (`next page = jq '.page' + 1`), a next page the source names, a whole next link
  (`feed name "${link}"`), a cursor inside a link (a `regex` of the link), a counter of its own, or a first value the
  source gives (`start id = get "..." query`). Decide how it ends: `next` reads nothing (null), the page is empty, or
  `stop when` a comparison holds (a total of pages, a flag). [Pagination styles](../../../docs/user/specifications.md#pagination-styles)
  has each.
- **A list whose entries need another request** (`acme-orders-customers.dc`). `call` a second function once for each
  entry, with the entry's fields as its parameters; what that function stores lands at the entry's own position.
- **One large file** (a dump or an export, one long JSON array or one XML document). `items json-items` or
  `items xml-items` splits it as it is read, without holding it in memory, and a gzip file is unzipped for the split.
  The file comes from one request, or from the last request of a job (see *A journey*). The most dc reads is a setting
  of the operator (`data.collector.http.max-stream-bytes`).
- **The changes since last time** (`acme-order-changes.dc`). Ask the source for what changed since a time or a link
  and `carry` it from the end of one pass to the start of the next. The key holds the version (`.id + "@" + .updatedAt`)
  so a changed entry is a new position. `restart when status 410` (or the status the source uses) starts over when the
  source refuses a carried value. [Carried values](../../../docs/user/specifications.md#carried-values-for-the-next-pass).
- **Any of these in XML, HTML or text:** the query language changes (`xpath`, `css`, `regex`), nothing else does; name it
  on the `uses` line.

Try one page with a dry run before a run: it is where a wrong query is found cheaply.

## A web site (crawl)

A crawl is for what has no API: pages reached by links. It starts at a URL, takes more URLs from the sitemaps it names and
from the links of its pages, keeps to a scope the text declares, obeys `robots.txt`, fetches each document of its scope
once and stores the kinds it keeps. Ask: the start URLs; what is in scope (hosts, paths) and what is not; how deep;
whether the site has sitemaps; whether pages are made by scripts (then the browser fetcher); whether the site is the
user's own (`robots.txt` is obeyed unless the operator lists the host in `data.collector.crawl.robots-override-hosts`);
what to keep (HTML, PDFs, images); and whether a later run should only refresh what changed (`previous`, `revisit after`).
A crawl stores each URL once, in the frontier's order. [user/crawling.md](../../../docs/user/crawling.md) is the guide;
[language/crawl.md](../../../docs/language/crawl.md) has the words and the checks (*Checks before a run*: use them).
Shapes: `assets/acme/acme-site-crawl.dc` and `acme-site-recrawl.dc`.

## A login

Pick by what the source gives ([user/logins.md, Pick your login](../../../docs/user/logins.md#pick-your-login)):
requests (a token endpoint dc posts to), `oauth` (client credentials, JWT bearer, refresh token, authorization code in a
browser), or a journey. The client's secret is `secret 'name'`, bound by the operator to the issuer
(`data.collector.credentials.<name>.issuers`) and to the origins it may go to (`...origins`): say so to the user, because a
run without that binding is refused with a clear message. `assets/acme/acme-orders-oauth.dc` runs against the stand-in's
issuer, with the secret `acme-client-secret` that the setup `acme` mounts.

## A journey

A journey is a path through a source with state: something that must happen, in order, before there is anything to
collect. It walks in one of two ways, so ask which the source needs.

- **By requests**: a job an API runs first (start an export, wait until it is ready, fetch the result), or a handshake of
  a few calls. Each request reads values from the answer of the one before (`next`), may ask again until a condition holds
  (`wait for ... every ... up to ...`), and the steps after it (a feed, a bulk file, a call) run on the last answer with the
  journey's values. `restart when status` starts it over when the source refuses a value a later run kept. Shape:
  `assets/acme/acme-export-journey.dc`, which runs on the stand-in.
- **In a browser**: a login or a step only a person can do (type, click, wait), or a page that is only there after steps.
  It needs the operator's allowed origins (`data.collector.journey.allowed-origins`) and a Chromium that
  `examples/compose/journey` in dc's repository shows; when it gives a login its session, the topic must be encrypted.
  Shape: `assets/examples/journey.dc`.

[user/journeys.md](../../../docs/user/journeys.md); [language/journey.md](../../../docs/language/journey.md).

## A connector

A connector is a feature that reads one kind of source with its own words (`sharepoint`). Its page is its reference:
read its *An example* and *Grammar* first, then *Blocks and words*. The connector needs the logins its page names and
the operator's origin bindings. [user/connectors.md](../../../docs/user/connectors.md).

## Before you hand the text over

- `check.sh` is clean, and a dry run of one page shows the entries and keys you expect.
- Every secret is `secret '...'`, every host is the user's own, no real credential or customer name is in the text.
- The user knows which `data.collector.*` settings and secrets the operator must provide (list them), and that the first
  run should use a small `limit`.
- The text is in the formatter's layout; the file is named for what it collects.
