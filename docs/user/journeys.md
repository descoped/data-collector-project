---
title: "Walking a journey"
description: >-
  Walk a journey: start an export job at an API, wait until it is done and read its file, or log in through a
  browser before the requests that need the login.
order: 5
---

# Walking a journey

This guide tells how to write and run a [journey](../glossary.md#journey): steps that must happen in order before
there is data to read. It shows a journey by requests, which starts an export job and reads its file, and a journey in
a browser, which logs in to a site. It is for people who write specifications and run them on a dc server, and it
assumes the [collection modes](concepts.md#collection-modes). The rules of every word are in
[journey 1](../language/journey.md), and the logins a journey can give in [Logins](logins.md).

## Two ways to walk

A journey walks in one of two ways. Both end the same way: the steps of the api mode run on what the journey ends on,
which dc calls the [hand-over](../glossary.md#hand-over).

| Way | Use it when | Its steps | What the api steps read |
|---|---|---|---|
| By requests | an API makes the data in a job first | `get`, `post`, `put`, `delete`, each with `next` and `wait for` | the answer to the last request |
| In a browser | a site lets a client in only through a login page | `go to`, `type`, `click`, `select`, `wait for` | the page the browser ends on |

A journey is the first function of its specification, and a specification has one journey at most. A journey takes
no parameters. The specification's parameters fill its values.

## A journey by requests

Acme's API makes an export of every order in a job. A client starts the job with `POST /exports`, asks for the job
with `GET /exports/<id>` until it says `done`, and then reads the job's file. The examples of this guide run against
the Acme stand-in, as [How the examples were run](getting-started.md#how-the-examples-were-run) says. This is the file
`examples/compose/acme/acme-export-journey.dc`:

```dc
specification AcmeExport "Export the orders of the Acme API and collect the file" {
  uses api 1, journey 1, jq 1
  topic "acme-export"

  source "https://api.example.com"

  journey export {
    post "/exports" {
      accept 202
      next exportId = jq '.id'
    }
    get "/exports/${exportId}" {
      next file = jq '.file'
      wait for jq '.status' = jq '"done"' every 1s up to 1m
    }
    restart when status 404
    call orders(file = file)
  }

  get orders(file) "${file}" {
    items json-items key jq '.id' {
      store order
    }
  }
}
```

The uses line names `journey 1` beside `api 1`, since the steps after the journey are the api mode's. Each line of the
journey says one thing:

| Line | What it says |
|---|---|
| `journey export` | A journey by requests: it has a name and no URL. |
| `post "/exports"` | The first request. A request of a journey has no name, and is sent as any request of the source is. |
| `accept 202` | The status the answer must have. Without an `accept` line it is `200`. |
| `next exportId` | A value of the journey, read from the answer. The requests after it see it. |
| `wait for ... every 1s up to 1m` | Sends the `get` again every second until the job's `status` is `done`, for at most a minute. |
| `restart when status 404` | The status with which the source refuses a job an earlier run left. |
| `call orders(file = file)` | The hand-over: the steps after the requests run on the last answer, with the journey's values. |
| `items json-items` | Splits the file, a JSON array, into its orders without holding it in memory. |

A `wait for` stands only on a `get`. A `post` sent again would start another job. A value that `next` reads comes
from the answer only, never from a secret, a setting or a call, because dc keeps it in the page topic.

### Run it

Start dc and the stand-in with the export's topic written as files
([A topic as files](operations.md#a-topic-as-files)), then start the journey as a task:

```sh
ACME_DUMP_TOPIC=acme-export just up acme
```

```console
$ curl -si -X PUT "$DC/tasks" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-export-journey.dc
HTTP/1.1 201 Created
Content-Length: 0
```

The report of the run, from `GET /health`, with the command of
[Getting started](getting-started.md#run-it):

```json
{
  "status": "COMPLETED",
  "specificationId": "AcmeExport",
  "started": "2026-12-13T12:56:37.500Z",
  "ended": "2026-12-13T12:56:38.613Z",
  "requests": 4,
  "published": 12
}
```

The stand-in's access log shows the four requests
([`examples/compose/acme`](../../examples/compose/acme/README.md#what-each-run-gives) has the command):

```
"POST /exports 202
"GET /exports/E-1 200
"GET /exports/E-1 200
"GET /exports/E-1/orders.json 200
```

dc made job `E-1` and asked for it twice. The first answer said `running`. The second, a second later, said `done`
and named the file. Then `orders` read the file and stored its 12 orders, `A-1001` to `A-1012`. The manifest of each
order names the file it came from:

```console
$ jq -r '.[0].metadata.url' \
    data-collector-server/local/rawdata/dump/acme-export/A-1001/manifest.json
https://api.example.com/exports/E-1/orders.json
```

### Run it again

A second run of the same text makes a new job and writes every order again. Its report says `"requests": 4` and
`"published": 12`, as the first did, and the stand-in's log gains these lines:

```
"POST /exports 202
"GET /exports/E-2 200
"GET /exports/E-2 200
"GET /exports/E-2/orders.json 200
```

The topic now holds two messages for each order, and the manifest of `A-1001` names the file of job `E-2`. This is
how a journey by requests works, and it differs from a feed. The first run ended its journey, so the second run
starts a new pass from the first request. The new job's file has another URL, so `orders` reads it with other values,
and its listing starts over. dc writes a position again when the source gives it in a new pass with other values
([what the stream guarantees](concepts.md#what-the-stream-guarantees)).

To collect only what changed, give the export a starting point that the task sets, such as a parameter in the URL of
the `post` (`PUT /tasks?since=...`, see [Start a task](rest-api.md#start-a-task)), if the source's export takes
one.

### A run that stops after the job is made

A journey keeps what it has done in the page topic, `acme-export-pages`: a record after each request's answer, then
the [hand-over](../glossary.md#hand-over) with the last answer beside it, then a record that ends the pass once the
steps are done. A run that stops before the end leaves the pass open, and the next run with the same parameters goes
on from it:

- **Stopped before the hand-over.** The next run sends the requests after the last one recorded, with the values
  read so far. No new job is made.
- **Stopped after the hand-over.** The next run sends none of the journey's requests. The steps run on the answer the
  hand-over kept, and each listing goes on from its own records.

The task setting `limit=5` stops a run after five orders, which leaves the pass open after the hand-over:

```console
$ curl -si -X PUT "$DC/tasks?limit=5" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-export-journey.dc
HTTP/1.1 201 Created
Content-Length: 0
```

Its report says `"requests": 4` and `"published": 5`. It made job `E-3`, and stored `A-1001` to `A-1005`.

### When the job is gone: restart when status

A job does not wait forever. When the next run goes on after the hand-over, the job it asks for may have expired.
The stand-in forgets its jobs when it starts again, so a restart of its container stands for that:

```sh
docker restart dc-acme-1
```

A copy of the text without the line `restart when status 404` then fails. dc goes on after the hand-over and asks for
the file of `E-3`, which the stand-in answers `404`. dc tries a request three times
(`data.collector.http.attempts`), and the run fails:

```
"GET /exports/E-3/orders.json 404
"GET /exports/E-3/orders.json 404
"GET /exports/E-3/orders.json 404
```

```json
{
  "status": "FAILED",
  "specificationId": "AcmeExport",
  "started": "2026-12-13T12:57:07.618Z",
  "ended": "2026-12-13T12:57:08.108Z",
  "requests": 1,
  "published": 0
}
```

The cause in the report's `failure-cause` names the answer:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
    | jq -r '."worker-history"[0]."failure-cause"' \
    | grep '^Caused by' | sed 's/.*Exception: //'
Error dealing with response: https://api.example.com/exports/E-3/orders.json [404] Not Found
```

With the line, the same refusal starts the journey over. These are the lines the run of
`acme-export-journey.dc` added to the stand-in's log:

```
"GET /exports/E-3/orders.json 404
"POST /exports 202
"GET /exports/E-1 200
"GET /exports/E-1 200
"GET /exports/E-1/orders.json 200
```

The first request after the hand-over was answered `404`, one of the statuses of `restart when status`. dc took it as
an answer, not a failure, and started a new pass at the journey's first request: a new job, then its file. The
listing of `orders` replaces the pass the stopped run did not end, and is meant to skip the orders that pass wrote.

Not finished: in this run one order that the stopped pass wrote, A-1002, was written a second time, so the run
published 8 orders where 7 is right. It is a defect of dc, tracked in
[issue 313](https://github.com/descoped/data-collector-project/issues/313); until it is fixed, a journey restarted
after its hand-over may repeat an order.

`restart when status` holds for the first request a run sends after what an earlier run left: the next request of the
journey, or, after the hand-over, the first request the steps send. A second refusal in the same run fails it. The
statuses are a `4xx` or a `5xx`, never `401`, `429` or `503`, which dc answers itself: a `401` runs the login again,
and a `429` or `503` makes the [host limiter](../glossary.md#host-limiter) wait.

### What a journey by requests does not do

- **No dry run.** A [dry run](../glossary.md#dry-run) tries one page, and a journey reads one answer after another. A
  dry run can try the function the journey hands over to, with the journey's values as its arguments
  ([Try one page with a dry run](specifications.md#try-one-page-with-a-dry-run)).
- **No values longer than 64 KiB.** A value of the journey is kept in the page topic, so a longer one fails the run
  (`carry.too-long`).
- **No secret in a value.** A `next` that reads a secret, a setting or a call is refused (`journey.secret`). A
  request may still send a secret in its headers or body, to the origins the secret is bound to.

A request of a journey can name a login with `auth name`, as any request can ([Logins](logins.md)).

## A journey in a browser

Some sites let a client in only through a login page in a browser, sometimes with a person who approves the login in
an app. A journey in a browser opens a real browser at its URL, runs its steps there one at a time, and then runs the
api steps on the page the browser ends on. A login from the journey gives the requests after it the cookies the
browser holds ([A login from a journey](logins.md#a-login-from-a-journey)).

### An example

The repository's example `examples/compose/journey` runs a journey against a small site, served in the compose
network under the name `site`. The site has a login page with an account to choose and a password field, a page of
accounts behind it, and a list of transactions that needs the session's cookie. This is its file
`examples/compose/journey/journey.dc`:

```dc
// A login through a browser at the demo site that compose.yaml serves: an account is chosen, the password typed from the
// secret demo.password, the login sent, and the accounts on the page the browser ends on stored; then the transactions
// are read with the session it ended with.
specification demo-bank "Log in to the demo site through a browser" {
  uses api 1, journey 1, auth 1, css 1, jq 1, browser 1
  topic "demo-bank"

  // The text writes the host "site", the compose network's name of the site, so dc may reach it although its address
  // is private; the egress proxy lets the browser reach it too (egress/allowed-hosts).
  source "http://site"
  auth demo from login

  journey login "/login.html" {
    fetch with browser(engine = 'chromium')
    select css '#account' option "savings"
    type css '#password' from secret 'demo.password'
    click css 'button[type=submit]'
    wait for url "/overview.html" up to 30s
    items css '.account' key css '.number' {
      store item
    }
    call transactions()
  }

  get transactions "/transactions.json" {
    auth demo
    items jq '.transactions[]' key jq '.id' {
      store item
    }
  }
}
```

| Line | What it says |
|---|---|
| `journey login "/login.html"` | A journey in a browser: it opens the browser at its URL. |
| `fetch with browser(engine = 'chromium')` | The browser of the session. The option is required. |
| `select`, `type`, `click` | Steps in the browser, each on the first element its css selector finds. |
| `type ... from secret` | Types a secret from the secrets provider. A `type` takes nothing else. |
| `wait for url ... up to 30s` | Waits until the browser is on the accounts page, for at most 30 seconds. |
| `items css '.account'` | The hand-over: stores the accounts on the page the browser ended on. |
| `auth demo from login` | A login whose session is the cookies the browser holds when the steps end. |
| `auth demo` | The request of `transactions` carries those cookies. |

The uses line names `browser 1`, the fetcher whose session the journey runs in, and `css 1` for its selectors. The
option `engine = 'chromium'` matters: without it the fetcher uses Lightpanda, which renders pages for a crawl and
opens no session. The text then passes the check and fails when the session opens.

The steps in the browser are `go to`, `type`, `click`, `select` and `wait for`. A `wait for` waits for a URL, a text or
an element, up to its bound. A bound of minutes gives a person time to approve a login in an app: dc never automates
such an approval. [The steps in the browser](../language/journey.md#the-steps-in-the-browser) has each step's rules.

### What the operator provides

A journey in a browser runs only where the operator has set up four things. Without any one of them, the run is
refused before the browser opens. Each key starts with `data.collector.`:

| What | Key | Why |
|---|---|---|
| A Chromium | `browser.chromium.endpoints` | The browser of the session, used once and ended with the session. |
| An egress proxy | `browser.chromium.egress-proxy` | The browser's only way out. It refuses private and metadata addresses. |
| Allowed origins | `journey.allowed-origins` | The site and its identity providers. dc checks each URL a journey opens. |
| Encryption | `content.rawdata.encryption.keys` | A journey that types a secret or gives a login its session stores only to an encrypted topic. |

In a session the browser follows its own redirects, as a login through an identity provider needs. dc checks every
URL it opens itself against the [address guard](../glossary.md#address-guard), and the
[egress proxy](../glossary.md#egress-proxy) holds what the browser reaches on its own.
`examples/compose/journey/conf/application.properties` is a complete setup.
[Chromium behind an egress proxy](operations.md#chromium-behind-an-egress-proxy-for-journeys) tells how to run the
browser and the proxy, and [A journey's network](security.md#a-journeys-network) why its network is closed.

### Typed secrets

A `type` step reads its secret from the secrets provider into guarded memory and hands it to the browser without a
copy on dc's heap. The operator binds the secret to the origins of the pages it may be typed into, as the example's
setup does:

```properties
data.collector.credentials.demo.password.origins=http://site
```

A secret bound to no origin refuses the run before the browser opens. dc checks the page's origin before it types and
again after, and reads nothing back from the page it typed into
([Secrets](../language/journey.md#secrets) in journey 1).

### Run the example

The example starts dc built from the repository, a Chromium on a network of its own, the egress proxy Squid, the site,
and a container that runs `journey.dc` once. It publishes dc on port 9990, so stop the stack of
[Getting started](getting-started.md) first:

```sh
just down acme
./mvnw -pl data-collector-server -am package -DskipTests
cd examples/compose/journey
mkdir -p secrets && openssl rand -hex 32 > secrets/bearer-token
chmod 755 secrets && chmod 644 secrets/bearer-token
docker compose up --build --detach
docker wait dc-journey-journey-1
docker compose logs --no-log-prefix journey
```

The container `journey` first asks the proxy for a few URLs, as the browser would, and then runs the task. Its log:

```
What the browser reaches through the proxy:
  http://site/login.html                        200
  http://example.com/                           403
  http://dc:9990/health                         403
  http://127.0.0.1:9222/json/version            403
  http://site/ without the proxy                000
(200: let through; 403: refused by the proxy; 000: no way there)

The journey has started.
The task has ended: COMPLETED.
What the site was asked, the transactions with the session's cookie: docker compose logs site
```

A line for the metadata address of a cloud, `169.254.169.254`, is left out here: the proxy refused it with `403`.
The browser reaches the site and nothing else. The report of the run, from `GET /health` with the token of
`secrets/bearer-token`:

```json
{
  "status": "COMPLETED",
  "specificationId": "demo-bank",
  "started": "2026-12-13T13:00:47.238Z",
  "ended": "2026-12-13T13:00:47.974Z",
  "requests": 1,
  "published": 5
}
```

The run stored 5 positions: the 2 accounts of the page and the 3 transactions. dc counts its own requests only, the
one for the transactions. The site's log (`docker compose logs site`), cut to the method, the path and the status
of each request, shows the browser's requests, then dc's. The container's own check of the site is left out:

```
"GET /login.html 200
"POST /login 303
"GET /overview.html 200
"GET /transactions.json 200
```

The browser sends its own `User-Agent` with dc's after it, so the site sees that dc drives it. The topic is encrypted,
as the setup requires. `docker compose down --volumes` stops the example and removes its topic.

### After the steps

- **The page and the cookies are read once,** when the steps in the browser end, and the session is closed. A login
  from the journey with no cookie for its origins fails the run (`journey.no-session`).
- **A step that does not end in time** fails the run (`journey.timeout`). So does a selector that finds nothing.
- **A login from the journey is never run again in a run.** When its cookies end or a request is answered `401`,
  the run fails with `login.expired`. A later run, with the person there, walks the journey again, and its listings
  resume from the pages committed before.
- **A dry run refuses a journey,** since it would open a browser.

## A journey before a crawl

A crawl is the only function of its specification, with one exception: a journey in a browser that logs in for it.
The journey has no steps on its page and gives its session to the login the crawl names. Each run, a resume too,
walks the journey first. [A site behind a login](crawling.md#a-site-behind-a-login) shows such a text.

## A person's login at an issuer

An `oauth` login of the authorization code grant goes through a journey: a person logs in at the issuer in the
journey's browser, and dc gets the token. Such a journey has no URL and ends with `wait for redirect`.
[A person's login through a journey](logins.md#a-persons-login-through-a-journey) shows it.

## Next

- [journey 1](../language/journey.md): every word, its rules and its codes, and what a later run does.
- [Logins](logins.md): the logins a journey can give, and the other kinds of login.
- [Collecting from an API](specifications.md): the api steps that run after the hand-over.
- [Security](security.md#a-journeys-network): the network of a journey's browser.
