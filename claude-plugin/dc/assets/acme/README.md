# The Acme stand-in

The documentation's examples collect from Acme, a made-up company with an API at `https://api.example.com`, a web site
at `https://www.example.com` and an OAuth issuer at `https://login.example.com`. Those hosts are reserved for examples
and answer nothing. This folder is a stand-in that answers as Acme would, so every example can be run on your own
machine. [Getting started](../../docs/user/getting-started.md) runs against it, and so do the guides of Using dc
that show an answer.

## What it answers

The stand-in is nginx, serving the files of this folder as [`nginx.conf`](nginx.conf) says. It answers for each origin
on a port of its own. Anything it does not list is answered `404`.

### api.example.com

Acme's API, from [`api/`](https://github.com/descoped/data-collector-project/tree/master/examples/compose/acme/api), on port 80 of the stand-in:

| Request | Answer |
|---|---|
| `GET /orders?page=n` | Page `n` of the orders, from `api/orders/<n>.json`: four orders and the next page's number. Page 3, the last, has `nextPage` `null`. |
| `GET /customers/<id>` | One customer, from `api/customers/<id>.json`. |
| `GET /v2/orders?page=n` | The same pages, only with `Authorization: Bearer` and the token of `login.example.com`. Without it: `401` and `WWW-Authenticate: Bearer`. |
| `POST /exports` | `202`, a new export job of every order: `{"id": "E-1", "status": "running"}`, its URL in `Location`. |
| `GET /exports/<id>` | The job: `"running"` the first time it is asked for, then `"done"` with its file, `"file": "/exports/<id>/orders.json"`. |
| `GET /exports/<id>/orders.json` | The file of a job that is done: the 12 orders, a JSON array with one order on each line. |
| `GET /reports` | The daily reports, from `api/reports/daily.json`. The first ask of each pair is answered `429` with `Retry-After: 3`. |
| `GET /partners/<id>` | `451`, as a source answers a client it has blocked. |

The orders and customers are for Getting started and Collecting from an API, the export job for a journey by
requests, `/v2/orders` for a login, and the reports and partners for Rate limits per host.

### www.example.com

Acme's web site, from [`www/`](https://github.com/descoped/data-collector-project/tree/master/examples/compose/acme/www), on port 8081 of the stand-in, for Crawling a site. Its pages link to each other:

| Path | What it is |
|---|---|
| `/` | The home page. It links to the pages below, to `/old-products`, to `/private/report` and to `https://files.example.com/catalogue.pdf`, a link out of the site. |
| `/products`, `/about` | Pages of the site, in the sitemap. |
| `/blog/`, `/blog/first-post` | The blog and its post. Only the post is in the sitemap. |
| `/news/draft` | A page with `<meta name="robots" content="noindex">`. |
| `/private/report` | A page that `robots.txt` disallows. |
| `/old-products` | `301` to `/products`, a `Location` of the path alone. |
| `/robots.txt` | `Disallow: /private/` for every crawler, and the sitemap. |
| `/sitemap.xml` | `/`, `/products`, `/about` and `/blog/first-post`, each with its `lastmod`. |

### login.example.com

Acme's OAuth issuer, from [`login/`](https://github.com/descoped/data-collector-project/tree/master/examples/compose/acme/login), on port 8082 of the stand-in, for an `oauth` login with the client
credentials grant:

| Request | Answer |
|---|---|
| `GET /.well-known/oauth-authorization-server` | RFC 8414's metadata of the issuer `https://login.example.com`, with its token endpoint `https://login.example.com/oauth/token`. |
| `POST /oauth/token` | With HTTP Basic of the client `dc-collector` and the secret of [`acme-client-secret`](acme-client-secret): `{"access_token": ..., "token_type": "Bearer", "expires_in": 3600}`, one fixed token. Without them: `401`, `invalid_client`. |

The token endpoint checks the client's Basic credentials and the method. It does not read the form, so it gives the
token to any grant and scope.

## Running it

The setup `acme` of the server's compose file starts the stand-in beside dc, from the root of the repository:

```sh
just up acme
```

The file [`compose.acme.yaml`](https://github.com/descoped/data-collector-project/blob/master/data-collector-server/compose.acme.yaml) adds these to the stack:

- the service `acme`, the stand-in. Its three origins are also published on this machine: the API on
  `http://localhost:9980`, the web site on `http://localhost:9981` and the issuer on `http://localhost:9982`
  (`ACME_PORT`, `ACME_WWW_PORT` and `ACME_LOGIN_PORT` move them);
- the configuration key `data.collector.http.host-mapping`, which sends dc's requests for the three `https` origins to
  the stand-in, each to its port. The manifest of what dc stores keeps the URL the specification asked for, and a
  mapped origin passes the address guard without being resolved;
- the dump of one topic to files, one folder for each position, in
  `data-collector-server/local/rawdata/dump/<topic>`: `acme-orders`, or the topic `ACME_DUMP_TOPIC` names, such as
  `ACME_DUMP_TOPIC=acme-site just up acme`. dc writes one topic as files at a time, so a new topic needs a new
  `just up acme`, which starts dc again with it;
- the secret store of the runs (`mounted`, in `/run/secrets/acme` of dc's container), which holds the made-up client
  secret of [`acme-client-secret`](acme-client-secret), and the binding of that secret to its issuer:
  `data.collector.credentials.acme-client-secret.issuers=https://login.example.com`.

`just down acme` stops it with the rest of the stack. `just clean acme` also removes the topics.

### Why the login works over http

dc requires that an issuer, its metadata's endpoints and the token endpoint are `https`. It checks the URLs as the
text and the metadata write them. The host mapping changes only where a request goes, at the moment it is sent.

So the specification writes `issuer "https://login.example.com"`, the metadata names
`https://login.example.com/oauth/token`, and every check of dc holds as written. The mapping then sends those requests
to the stand-in over plain http inside the compose network, as the test kit's `OAuthIssuer` is served. No TLS and no
test CA are needed, and nothing in dc is changed or turned off. The client secret goes only to the token endpoint, as
HTTP Basic, because the operator bound it to that issuer.

### Why the export job and the reports are JavaScript

A job must answer `running` first and `done` after, so the stand-in must count. nginx alone cannot, so the export job
is a small script, [`exports.js`](exports.js), in njs, the JavaScript module that the official nginx image ships. The
image is the one pinned in the compose file, with nothing added. It counts the jobs made and the times each one was
asked for, in memory. `just up acme` with another `ACME_DUMP_TOPIC` starts dc again and keeps the stand-in and its
jobs; `just down acme` and a new `just up acme` start the stand-in from job `E-1`.

The reports count the same way, in [`limits.js`](limits.js): every odd ask of `/reports` since the stand-in started
is answered `429`, so each run that reads them meets one busy answer, and its second attempt gets the reports.

The file of a job is a JSON array, which dc splits with `json-items` without holding it in memory. It is not JSON
lines: `json-items` reads an array at the top of a document, and dc has no split for one JSON value on each line.

## The specifications

Each specification here passes the check command (`just check examples/compose/acme/*.dc`) and is in the formatter's
layout.

| File | Mode | What it collects | Topic |
|---|---|---|---|
| [`acme-orders.dc`](acme-orders.dc) | request functions | Every order, page by page, each stored under its id. Getting started runs it. | `acme-orders` |
| [`acme-orders-customers.dc`](acme-orders-customers.dc) | request functions | The same, with each order's customer stored beside it. [Key concepts](../../docs/user/concepts.md) shows what it stores. | `acme-orders` |
| [`acme-orders-page.dc`](acme-orders-page.dc) | request functions | The first page of orders, one request. [Collecting from an API](../../docs/user/specifications.md) starts with it. | `acme-orders-page` |
| [`acme-order-changes.dc`](acme-order-changes.dc) | request functions | The orders changed since the last run, by a carried time (`GET /orders` reads only `page`, so each run asks for every order). | `acme-order-changes` |
| [`acme-site-crawl.dc`](acme-site-crawl.dc) | crawl | Every page of `www.example.com` that its sitemap lists or its links reach, to depth 2. | `acme-site` |
| [`acme-site-recrawl.dc`](acme-site-recrawl.dc) | crawl, a recrawl | The same crawl into a topic of each run, `acme-site-<run>`, which a recrawl compares with an earlier one. | `acme-site-2` |
| [`acme-export-journey.dc`](acme-export-journey.dc) | journey by requests | Starts an export job, waits until it is done, and stores each order of its file. | `acme-export` |
| [`acme-orders-oauth.dc`](acme-orders-oauth.dc) | request functions, `oauth` login | The orders of `/v2/orders`, with the token of the client credentials grant. | `acme-orders-oauth` |
| [`acme-orders-limits.dc`](acme-orders-limits.dc) | request functions, limits | The orders with their customers, within caps and budgets. [Rate limits per host](../../docs/user/limits.md) runs it. | `acme-orders-limits` |
| [`acme-reports.dc`](acme-reports.dc) | request functions, limits | The reports and the partner of each: a busy answer, then a block. | `acme-reports` |
| [`acme-slow.dc`](acme-slow.dc) | request functions, limits | The orders at two pages a minute, starting from `first`, slow enough to watch and stop. | `acme-orders-from` |

Beside them are two API documents of Acme, made up for [Drafting from an API document](../../docs/user/drafts.md):
[`acme-openapi.yaml`](acme-openapi.yaml), an OpenAPI document of `/orders`, `/v2/orders` and `/customers/{id}`, and
[`acme-metadata.xml`](acme-metadata.xml), an OData `$metadata` of a set of orders. The stand-in does not serve them:
the draft command reads the file it is given.

The first two write to the same topic. Run `just clean acme` between them, or a later run goes on from what the other
wrote.

## What each run gives

These are the outputs of one run of each specification, in this order, on a stack started from nothing
(`just clean acme` first). The commands are those of Getting started, with the address and the token in `DC` and
`DC_TOKEN`:

```sh
export DC=http://localhost:9990
export DC_TOKEN="$(cat data-collector-server/local/secrets/bearer-token)"
```

The report of a run comes from `GET /health`:

```sh
curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
  | jq '."worker-history"[0] | {status, specificationId, started, ended,
        requests: ."request-info"."request-count",
        published: ."content-stream"."published-position-count"}'
```

What the stand-in was asked for comes from its access log: the requests dc made, the health check of the compose file
left out by its user agent. The log keeps the requests of every run since the stand-in started, so each run below
shows the lines it added:

```sh
docker logs dc-acme-1 2>/dev/null | awk '/data-collector/ {print $6, $7, $9}'
```

The answers leave out the headers `Date` and `Connection`. Times, durations, the ids of tasks and the validators
(`etag`, `last-modified`) differ from one run to the next. The positions, the counts and the bodies do not.

### The crawl

Start the stack with the crawl's topic written as files, then run the crawl:

```sh
ACME_DUMP_TOPIC=acme-site just up acme
```

```console
$ curl -si -X PUT "$DC/tasks" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-site-crawl.dc
HTTP/1.1 201 Created
Location: /tasks/01a2a562-ebd8-7201-bb6a-5c5ee4d8b6c0
Content-Length: 0
```

The report:

```json
{
  "status": "COMPLETED",
  "specificationId": "AcmeSite",
  "started": "2026-12-13T12:48:55.916Z",
  "ended": "2026-12-13T12:49:00.658Z",
  "requests": 9,
  "published": 7
}
```

The stand-in's log, in the order the requests came. A crawl fetches several pages at once, so this is not the order of
the stream. `/old-products` and the `/products` after it are one request of dc, which followed the redirect, so dc
counts 9 where the stand-in saw 10:

```
"GET /robots.txt 200
"GET /sitemap.xml 200
"GET / 200
"GET /blog/first-post 200
"GET /about 200
"GET /products 200
"GET /blog/ 200
"GET /news/draft 200
"GET /old-products 301
"GET /products 200
```

`/private/report` was never asked for, and neither was `https://files.example.com/catalogue.pdf`. The topic has a
position for each URL of the site the crawl reached, named by a hash of the URL. Each holds `crawl.json`, the crawl's
record of the URL, and `document.html`, the page, except the `noindex` page, which has the record alone:

```console
$ jq -c '{url, found, depth, outcome}' \
    data-collector-server/local/rawdata/dump/acme-site/*/crawl.json
{"url":"https://www.example.com/about","found":"sitemap","depth":0,"outcome":"stored"}
{"url":"https://www.example.com/","found":"start","depth":0,"outcome":"stored"}
{"url":"https://www.example.com/blog/first-post","found":"sitemap","depth":0,"outcome":"stored"}
{"url":"https://www.example.com/blog/","found":"link","depth":1,"outcome":"stored"}
{"url":"https://www.example.com/old-products","found":"link","depth":1,"outcome":"stored"}
{"url":"https://www.example.com/products","found":"sitemap","depth":0,"outcome":"stored"}
{"url":"https://www.example.com/news/draft","found":"link","depth":1,"outcome":"noindex"}
```

The record of the home page, position `49365e2b6b265ccba4bed01f5fa3cbcf`, gives the fate of each of its links:

```console
$ jq -c '.links.listed[]' data-collector-server/local/rawdata/dump/acme-site/\
49365e2b6b265ccba4bed01f5fa3cbcf/crawl.json
{"url":"https://www.example.com/products","fate":"seen"}
{"url":"https://www.example.com/about","fate":"seen"}
{"url":"https://www.example.com/blog/","fate":"followed"}
{"url":"https://www.example.com/old-products","fate":"followed"}
{"url":"https://www.example.com/news/draft","fate":"followed"}
{"url":"https://www.example.com/private/report","fate":"disallowed"}
{"url":"https://files.example.com/catalogue.pdf","fate":"out-of-scope"}
```

The manifest of `/old-products`, position `eb169c50133417a4193ae915d2ae4610`, keeps the URL asked for and where the
redirect ended:

```console
$ jq '.[1].metadata | {url, "final-url", redirects, kind, size}' \
    data-collector-server/local/rawdata/dump/acme-site/\
eb169c50133417a4193ae915d2ae4610/manifest.json
{
  "url": "https://www.example.com/old-products",
  "final-url": "https://www.example.com/products",
  "redirects": 1,
  "kind": "html",
  "size": 418
}
```

### The recrawl

After the crawl, start the stack again with the recrawl's topic written as files, and run the recrawl with the topic
of the crawl as `previous`:

```sh
ACME_DUMP_TOPIC=acme-site-2 just up acme
```

```console
$ curl -si -X PUT "$DC/tasks?previous=acme-site" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-site-recrawl.dc
HTTP/1.1 201 Created
Location: /tasks/01a2a562-ede9-7f06-a214-410d9f3d6756
Content-Length: 0
```

The report:

```json
{
  "status": "COMPLETED",
  "specificationId": "AcmeSiteRecrawl",
  "started": "2026-12-13T13:07:56.936Z",
  "ended": "2026-12-13T13:08:01.752Z",
  "requests": 9,
  "published": 7
}
```

The lines the run added to the stand-in's log. dc asked with the `ETag` and `Last-Modified` the crawl had kept, and
the stand-in answered `304` for each page dc had stored:

```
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

The topic `acme-site-2` has a message for each URL, each `unchanged` with no document, but the `noindex` page, which
the crawl had stored no document of:

```console
$ jq -c '{url, outcome, status}' \
    data-collector-server/local/rawdata/dump/acme-site-2/*/crawl.json
{"url":"https://www.example.com/about","outcome":"unchanged","status":304}
{"url":"https://www.example.com/","outcome":"unchanged","status":304}
{"url":"https://www.example.com/blog/first-post","outcome":"unchanged","status":304}
{"url":"https://www.example.com/blog/","outcome":"unchanged","status":304}
{"url":"https://www.example.com/old-products","outcome":"unchanged","status":304}
{"url":"https://www.example.com/products","outcome":"unchanged","status":304}
{"url":"https://www.example.com/news/draft","outcome":"noindex","status":200}
```

The record of an `unchanged` URL names the topic and position that hold its document, `acme-site`.

### The export job

```sh
ACME_DUMP_TOPIC=acme-export just up acme
```

```console
$ curl -si -X PUT "$DC/tasks" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-export-journey.dc
HTTP/1.1 201 Created
Location: /tasks/01a2a562-f001-7953-9caa-5acc90d8b30c
Content-Length: 0
```

The report:

```json
{
  "status": "COMPLETED",
  "specificationId": "AcmeExport",
  "started": "2026-12-13T12:49:13.240Z",
  "ended": "2026-12-13T12:49:14.373Z",
  "requests": 4,
  "published": 12
}
```

The lines the run added to the stand-in's log: the job made, asked for twice (`running`, then `done` a second later,
as `every 1s` says), and its file:

```
"POST /exports 202
"GET /exports/E-1 200
"GET /exports/E-1 200
"GET /exports/E-1/orders.json 200
```

The topic holds the 12 orders, `A-1001` to `A-1012`, each an `order.json` as the file gave it. The manifest names the
file's URL:

```console
$ jq '.[0].metadata' \
    data-collector-server/local/rawdata/dump/acme-export/A-1001/manifest.json
{
  "resource-type": "entry",
  "correlation-id": "",
  "url": "https://api.example.com/exports/E-1/orders.json",
  "topic": "acme-export",
  "position": "A-1001",
  "content-key": "order",
  "content-type": "application/json",
  "content-length": 129,
  "request-duration-nano-time": 3164875
}
```

A second run of the same text makes a new job, `E-2`, and reads its file. Its report says `"requests": 4` and
`"published": 12` again, and it added these lines to the log:

```
"POST /exports 202
"GET /exports/E-2 200
"GET /exports/E-2 200
"GET /exports/E-2/orders.json 200
```

The journey had ended, so the second run started a new pass, and the file is at another URL, so its listing is
another one too: the 12 orders were published again.

### The orders behind the login

```sh
ACME_DUMP_TOPIC=acme-orders-oauth just up acme
```

```console
$ curl -si -X PUT "$DC/tasks" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-orders-oauth.dc
HTTP/1.1 201 Created
Location: /tasks/01a2a562-f212-70eb-9f06-5f50f94985fb
Content-Length: 0
```

The report. dc counts the issuer's metadata and the token request among the requests:

```json
{
  "status": "COMPLETED",
  "specificationId": "AcmeOrdersOAuth",
  "started": "2026-12-13T12:49:33.089Z",
  "ended": "2026-12-13T12:49:33.296Z",
  "requests": 5,
  "published": 12
}
```

The lines the run added to the stand-in's log: the issuer's metadata and the token, then the three pages with the
token:

```
"GET /.well-known/oauth-authorization-server 200
"POST /oauth/token 200
"GET /v2/orders?page=1 200
"GET /v2/orders?page=2 200
"GET /v2/orders?page=3 200
```

The topic holds the 12 orders, `A-1001` to `A-1012`. The manifest keeps the request's headers, the token masked (the
`User-Agent`, which names dc's version, left out):

```console
$ jq '.[0]."http-info"."request-headers" | del(."User-Agent")' \
    data-collector-server/local/rawdata/dump/acme-orders-oauth/A-1001/manifest.json
{
  "accept": "application/json",
  "Accept-Encoding": "gzip, deflate",
  "Authorization": "****"
}
```

A client secret the operator did not bind to the issuer refuses the run before anything is sent. A copy of the
specification with `client secret "unbound-secret"` in `data-collector-server/local/unbound.dc`, run the same way,
gives this report:

```json
{
  "status": "FAILED",
  "specificationId": "AcmeOrdersOAuth",
  "started": "2026-12-13T12:49:37.229Z",
  "ended": "2026-12-13T12:49:37.234Z",
  "requests": 0,
  "published": 0
}
```

Its cause, the first line of the report's `failure-cause`:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
    | jq -r '."worker-history"[0]."failure-cause"' | head -1
io.descoped.dc.api.error.RunFailedException: The login 'acme' is refused: its client secret 'unbound-secret' is not bound to its issuer. The operator binds a credential to the issuers it may go to with data.collector.credentials.unbound-secret.issuers
```

### The limits and the block

```sh
ACME_DUMP_TOPIC=acme-orders-limits just up acme
```

`acme-orders-limits.dc`, run the same way, spends its budget of 60 units a minute evenly, so each customer, at 2 units,
waits 2 seconds. The report:

```json
{
  "status": "COMPLETED",
  "specificationId": "AcmeOrdersLimits",
  "started": "2026-12-13T13:01:24.732Z",
  "ended": "2026-12-13T13:01:49.837Z",
  "requests": 15,
  "published": 12
}
```

`acme-reports.dc` after it meets a `429` with `Retry-After: 3`, waits, reads the reports, and is blocked by the `451`
of the first partner. The lines it added to the stand-in's log:

```
"GET /reports 429
"GET /reports 200
"GET /partners/P-1 451
```

The run ends `FAILED`, and the first line of its `failure-cause`:

```
io.descoped.dc.core.limits.HostBlockedException: The host api.example.com blocked dc (status 451, which the specification declares a block): its requests are not sent while the block is active, until 2026-12-13T13:16:53Z
```

The block holds for every task on `api.example.com` for 15 minutes. `DELETE /limits/api.example.com` ends it
([Rate limits per host](../../docs/user/limits.md#inspect-and-clear-a-hosts-state)).

### The stand-in seen from this machine

The published ports answer as dc's mapped requests are answered. Without the token, `/v2/orders` is refused:

```console
$ curl -si "http://localhost:9980/v2/orders?page=1"
HTTP/1.1 401 Unauthorized
Server: nginx
Content-Type: application/json
Content-Length: 26
WWW-Authenticate: Bearer realm="api.example.com"

{"error":"invalid_token"}
```

A job made by hand is the next job of the stand-in, after the two the runs above made:

```console
$ curl -si -X POST "http://localhost:9980/exports"
HTTP/1.1 202 Accepted
Server: nginx
Content-Type: application/json
Content-Length: 41
Location: /exports/E-3

{
  "id": "E-3",
  "status": "running"
}
```

The issuer's metadata:

```console
$ curl -s "http://localhost:9982/.well-known/oauth-authorization-server"
{
  "issuer": "https://login.example.com",
  "token_endpoint": "https://login.example.com/oauth/token",
  "grant_types_supported": [
    "client_credentials"
  ],
  "token_endpoint_auth_methods_supported": [
    "client_secret_basic"
  ],
  "scopes_supported": [
    "orders:read"
  ]
}
```
