---
title: "Running a journey"
description: >-
  Run a journey: start an export job at an API, wait until it is done and read its file, or log in through a browser
  before the requests that need the login.
order: 5
---

# Running a journey

This guide describes how to write and run a [journey](../glossary.md#journey): steps that must run in order before
there is data to read. It shows a journey by requests, which starts an export job and reads its file, and a journey in
a browser, which logs in to a site. It is for people who write specifications and run them on a dc server, and it
assumes you know the [collection modes](concepts.md#collection-modes). [journey 1](../language/journey.md) has the
rules of every keyword, and [Logins](logins.md) the logins a journey can provide.

## Journey types

There are two types of journey. Both end the same way: the steps of the api mode run on the journey's final response or
page, which dc calls the [hand-over](../glossary.md#hand-over).

| Type | Use it when | Its steps | What the api steps read |
|---|---|---|---|
| By requests | an API first produces the data in a job | `get`, `post`, `put`, `delete`, each with `next` and `wait for` | the response to the last request |
| In a browser | a site admits a client only through a login page | `go to`, `type`, `click`, `select`, `wait for` | the page the browser ends on |

A journey is the first function of its specification, and a specification has at most one journey. A journey takes no
parameters. The specification's parameters fill its values.

## A journey by requests

Acme's API produces an export of every order in a job. A client starts the job with `POST /exports`, polls the job with
`GET /exports/<id>` until its status is `done`, and then reads the job's file. The examples in this guide run against
the Acme stand-in, as described in [How the examples were run](getting-started.md#how-the-examples-were-run). This is
the file `examples/compose/acme/acme-export-journey.dc`:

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

The uses line names `journey 1` beside `api 1`, since the steps after the journey belong to the api mode. Each line of
the journey declares one thing:

| Line | Meaning |
|---|---|
| `journey export` | A journey by requests: it has a name and no URL. |
| `post "/exports"` | The first request. A journey's request has no name, and is sent like any request to the source. |
| `accept 202` | The status the response must have. Without an `accept` line it is `200`. |
| `next exportId` | A value of the journey, read from the response. The requests after it can use it. |
| `wait for ... every 1s up to 1m` | Resends the `get` every second until the job's `status` is `done`, for at most a minute. |
| `restart when status 404` | The status with which the source refuses a job left by an earlier run. |
| `call orders(file = file)` | The hand-over: the steps after the requests run on the last response, with the journey's values. |
| `items json-items` | Splits the file, a JSON array, into its orders without loading it all into memory. |

A `wait for` is allowed only on a `get`, since resending a `post` would start another job. A `next` value is read from
the response only, never from a secret, a setting or a call, because dc persists it in the page topic.

### Run it

Start dc and the stand-in, with the export topic written as files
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
Location: /tasks/01a2a562-d3aa-7508-8e4d-324504d71250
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

dc created job `E-1` and requested its status twice. The first response said `running`. The second, a second later, said
`done` and named the file. Then `orders` read the file and stored its 12 orders, `A-1001` to `A-1012`. The manifest of
each order names its source file:

```console
$ jq -r '.[0].metadata.url' \
    data-collector-server/local/rawdata/dump/acme-export/A-1001/manifest.json
https://api.example.com/exports/E-1/orders.json
```

### Run it again

A second run of the same specification creates a new job and writes every order again. Its report says
`"requests": 4` and `"published": 12`, as the first did, and the stand-in's log gains these lines:

```
"POST /exports 202
"GET /exports/E-2 200
"GET /exports/E-2 200
"GET /exports/E-2/orders.json 200
```

The topic now contains two messages for each order, and the manifest of `A-1001` names the file of job `E-2`. This is
how a journey by requests works, and it differs from a feed. The first run completed its journey, so the second run
starts a new pass from the first request. The new job's file has another URL, so `orders` reads it with other values,
and its listing restarts. dc writes a position again when the source returns it in a new pass with other values
([what the stream guarantees](concepts.md#what-the-stream-guarantees)).

To collect only the changes, give the export a start point that the task sets, such as a parameter in the URL of the
`post` (`PUT /tasks?since=...`, see [Start a task](rest-api.md#start-a-task)), if the source's export accepts one.

### Resume after the job is created

A journey persists its progress in the page topic, `acme-export-pages`: a record after each request's response, then
the [hand-over](../glossary.md#hand-over) with the last response beside it, then a record that ends the pass once the
steps are done. A run that stops before the end leaves the pass open, and the next run with the same parameters resumes
it:

- **Stopped before the hand-over.** The next run sends the requests after the last one recorded, with the values read
  so far. No new job is created.
- **Stopped after the hand-over.** The next run sends none of the journey's requests. The steps run on the response the
  hand-over stored, and each listing resumes from its own records.

The task setting `limit=5` stops a run after five orders, which leaves the pass open after the hand-over:

```console
$ curl -si -X PUT "$DC/tasks?limit=5" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-export-journey.dc
HTTP/1.1 201 Created
Location: /tasks/01a2a562-d9b1-7dc9-bfc3-a774242100e1
Content-Length: 0
```

Its report says `"requests": 4` and `"published": 5`. It created job `E-3`, and stored `A-1001` to `A-1005`.

### Expired job: restart when status

A job does not exist forever. When the next run resumes after the hand-over, the job it requests may have expired.
The stand-in discards its jobs when it restarts, so restarting its container simulates that:

```sh
docker restart dc-acme-1
```

A copy of the specification without the line `restart when status 404` then fails. dc resumes after the hand-over and
requests the file of `E-3`, for which the stand-in returns `404`. dc attempts a request three times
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

The cause in the report's `failure-cause` names the response:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
    | jq -r '."worker-history"[0]."failure-cause"' \
    | grep '^Caused by' | sed 's/.*Exception: //'
Error dealing with response: https://api.example.com/exports/E-3/orders.json [404] Not Found
```

With the line, the same refusal restarts the journey. The run of `acme-export-journey.dc` added these lines to the
stand-in's log:

```
"GET /exports/E-3/orders.json 404
"POST /exports 202
"GET /exports/E-1 200
"GET /exports/E-1 200
"GET /exports/E-1/orders.json 200
```

The first request after the hand-over returned `404`, one of the statuses of `restart when status`. dc treated it as a
response, not a failure, and started a new pass at the journey's first request: a new job, then its file. The listing
of `orders` replaces the pass the stopped run did not end. It skips the orders that pass wrote, `A-1001` to `A-1005`,
and stores the seven after them, `A-1006` to `A-1012`, so the topic contains each order of the pass once.

`restart when status` applies to the first request a run sends after the progress of an earlier run: the journey's next
request, or, after the hand-over, the first request the steps send. A second refusal in the same run fails the run. The
statuses are `4xx` or `5xx`, never `401`, `429` or `503`, which dc handles itself: a `401` runs the login again, and a
`429` or `503` makes the [host limiter](../glossary.md#host-limiter) back off.

### Limitations of a journey by requests

- **No dry run.** A [dry run](../glossary.md#dry-run) tries one page, and a journey reads a sequence of responses. A
  dry run can try the function the journey hands over to, with the journey's values as its arguments
  ([Try one page with a dry run](specifications.md#try-one-page-with-a-dry-run)).
- **No values longer than 64 KiB.** A journey value is persisted in the page topic, so a longer one fails the run
  (`carry.too-long`).
- **No secret in a value.** A `next` that reads a secret, a setting or a call is refused (`journey.secret`). A
  request may still send a secret in its headers or body, to the origins the secret is bound to.

A journey's request can name a login with `auth name`, as any request can ([Logins](logins.md)).

## A journey in a browser

Some sites admit a client only through a login page in a browser, sometimes with a person who approves the login in an
app. A journey in a browser opens a real browser at its URL, runs its steps there one at a time, and then runs the api
steps on the page the browser ends on. A login from the journey adds the browser's cookies to the requests after it
([A login from a journey](logins.md#a-login-from-a-journey)).

### An example

The repository's example `examples/compose/journey` runs a journey against a small site, served in the compose network
under the name `site`. The site has a login page with an account selector and a password field, a page of accounts
behind it, and a list of transactions that requires the session cookie. This is its file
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

| Line | Meaning |
|---|---|
| `journey login "/login.html"` | A journey in a browser: it opens the browser at its URL. |
| `fetch with browser(engine = 'chromium')` | The session's browser. The option is required. |
| `select`, `type`, `click` | Browser steps, each on the first element its css selector matches. |
| `type ... from secret` | Types a secret from the secrets provider. A `type` accepts nothing else. |
| `wait for url ... up to 30s` | Waits until the browser is on the accounts page, for at most 30 seconds. |
| `items css '.account'` | The hand-over: stores the accounts on the page the browser ended on. |
| `auth demo from login` | A login whose session is the browser's cookies when the steps end. |
| `auth demo` | The request of `transactions` sends those cookies. |

The uses line names `browser 1`, the fetcher whose session the journey runs in, and `css 1` for its selectors. The
option `engine = 'chromium'` is necessary: without it the fetcher uses Lightpanda, which renders pages for a crawl and
opens no session. The specification then passes validation and fails when the session opens.

The browser steps are `go to`, `type`, `click`, `select` and `wait for`. A `wait for` waits for a URL, page text or
an element, until its timeout. A timeout of several minutes gives a person time to approve a login in an app: dc never
automates such an approval. [The steps in the browser](../language/journey.md#the-steps-in-the-browser) has each
step's rules.

### Operator requirements

A journey in a browser runs only where the operator has configured four things. If any of them is missing, dc refuses
the run before the browser opens. Each key starts with `data.collector.`:

| Requirement | Key | Purpose |
|---|---|---|
| A Chromium | `browser.chromium.endpoints` | The session's browser, used once and closed with the session. |
| An egress proxy | `browser.chromium.egress-proxy` | The browser's only route out. It refuses private and metadata addresses. |
| Allowed origins | `journey.allowed-origins` | The site and its identity providers. dc checks each URL a journey opens. |
| Encryption | `content.rawdata.encryption.keys` | A journey that types a secret or gives a login its session stores only to an encrypted topic. |

In a session the browser follows its own redirects, as a login through an identity provider needs. dc checks every URL
it opens itself against the [address guard](../glossary.md#address-guard), and the
[egress proxy](../glossary.md#egress-proxy) restricts what the browser connects to on its own.
`examples/compose/journey/conf/application.properties` is a complete setup.
[Chromium behind an egress proxy](operations.md#chromium-behind-an-egress-proxy-for-journeys) describes how to run the
browser and the proxy, and [A journey's network](security.md#a-journeys-network) why its network is closed.

### Typed secrets

A `type` step reads its secret from the secrets provider into guarded memory and passes it to the browser without a
copy on dc's heap. The operator binds the secret to the origins of the pages it may be typed into, as in the example's
setup:

```properties
data.collector.credentials.demo.password.origins=http://site
```

If the secret is bound to no origin, dc refuses the run before the browser opens. dc checks the page's origin before it
types and again after, and reads nothing back from the page it typed into
([Secrets](../language/journey.md#secrets) in journey 1).

### Run the example

The example starts dc built from the repository, a Chromium on its own network, the egress proxy Squid, the site, and a
container that runs `journey.dc` once. It publishes dc on port 9990, so stop the stack of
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

The container `journey` first requests a few URLs from the proxy, as the browser would, and then runs the task. Its log:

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

A line for a cloud's metadata address, `169.254.169.254`, is omitted here: the proxy refused it with `403`. The browser
reaches the site and nothing else. The report of the run, from `GET /health` with the token of `secrets/bearer-token`:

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

The run stored 5 positions: the 2 accounts of the page and the 3 transactions. dc counts only its own requests, here the
one for the transactions. The site's log (`docker compose logs site`), cut to the method, the path and the status of
each request, shows the browser's requests, then dc's. The container's own check of the site is omitted:

```
"GET /login.html 200
"POST /login 303
"GET /overview.html 200
"GET /transactions.json 200
```

The browser sends its own `User-Agent` with dc's appended, so the site sees that dc drives it. The topic is encrypted,
as the setup requires. `docker compose down --volumes` stops the example and removes its topic.

### After the steps

- **The page and the cookies are read once,** when the browser steps end, and the session is closed. A login from the
  journey with no cookie for its origins fails the run (`journey.no-session`).
- **A step that does not finish in time** fails the run (`journey.timeout`). So does a selector that matches nothing.
- **A login from the journey never runs again in the same run.** When its cookies expire or a request returns `401`,
  the run fails with `login.expired`. A later run, with the person present, runs the journey again, and its listings
  resume from the pages committed before.
- **A dry run refuses a journey,** since it would open a browser.

## A journey before a crawl

A crawl is the only function of its specification, with one exception: a journey in a browser that logs in for it. That
journey has no steps on its page and provides the session of the login the crawl names. Each run, including a resume,
runs the journey first. [A site behind a login](crawling.md#a-site-behind-a-login) shows such a specification.

## Interactive login at an issuer

An `oauth` login with the authorization code grant runs through a journey: a person logs in at the issuer in the
journey's browser, and dc gets the token. Such a journey has no URL and ends with `wait for redirect`.
[Interactive login through a journey](logins.md#interactive-login-through-a-journey) shows it.

## Next

- [journey 1](../language/journey.md): every keyword, its rules and its codes, and what a later run does.
- [Logins](logins.md): the logins a journey can provide, and the other kinds of login.
- [Collecting from an API](specifications.md): the api steps that run after the hand-over.
- [Security](security.md#a-journeys-network): the network of a journey's browser.
