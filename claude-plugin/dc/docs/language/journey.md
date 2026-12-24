---
title: "journey 1"
description: >-
  The feature journey: navigation of a web site in a browser or of an API by requests, its steps and logins.
order: 4
---

# journey 1: a journey through a web site or an API

<!-- generated about -->
| | |
|---|---|
| Feature | `journey` |
| Version | 1 |
| Kind | domain |
| Uses line | `uses journey 1` |
| Builds on | `api` |
| JSON document | [`journey-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/journey-1.json) |
<!-- end generated about -->

This document is the reference of `journey 1`, the [feature](../glossary.md#feature) that navigates a source step by
step: a web site in a real browser, as a user does, or an API with a sequence of requests, each reading the response to
the one before. It describes each keyword with its rules, what a run of a journey does, and every diagnostic code. It
is for people who write specifications. [Running a journey](../user/journeys.md) is the guide: it shows how to write
and run each kind, and what the operator configures for a journey in a browser.

A [journey](../glossary.md#journey) is a function, and it runs in one of two ways.

- **In a browser.** It opens a browser session at its URL, runs its browser steps one at a time (`go to`, `type`,
  `click`, `select`, `wait for`), and then runs the steps of [`api`](api.md) on the page the browser ends on.
- **By requests.** It has no URL and no fetcher. It sends its requests one at a time, in order, each like a request of
  `api`. Each request reads values from its response (`next`) and may be resent until the response shows that the
  source is ready (`wait for`). Then the steps of `api` run on the response to the last request, and can reference the
  journey's values ([A journey by requests](#a-journey-by-requests)).

A request of `api` fetches one document from a source, a crawl of [`crawl`](crawl.md) explores a site, and a journey
follows one path through it: often an interactive login that a user approves in an app, or an API job that must run
before there is data to fetch.

`journey` builds on `api`. The source, its headers and its `limits` belong to `api`. The block of a journey accepts
these keywords of `api`, which `api` still owns:

- `fetch with`, the fetcher of the browser session;
- the request keywords `get`, `post`, `put` and `delete`, with the lines of a request (`header`, `body`, `part`,
  `signed by`, `retry while`, `accept`) and `next`;
- `restart when status`;
- the steps `call`, `items`, `each`, `store` and `process`.

A specification with a journey therefore declares `api` too. A journey in a browser declares the fetcher, and `css`
for the selectors: `uses api 1, journey 1, css 1, browser 1`. A journey by requests declares the query languages it
reads its responses with, such as `uses api 1, journey 1, jq 1`.

[`auth`](auth.md) adds two logins that use a journey's browser: a login from a journey, whose session is the browser's
cookies when the browser steps end, and a login with the authorization code grant through a journey, in whose browser a
user logs in at an [issuer](../glossary.md#issuer). It also adds the line `auth name` to a request of a journey by
requests.

## An example

The customer pages of Acme's web site. The customer number is typed from the secrets provider, and a user approves the
login in an app. The invoices on the page the browser ends on are stored, and the orders are read from Acme's API with
the cookies the login set in the browser.

```dc
specification AcmeAccount "The account of an Acme customer" {
  uses api 1, journey 1, auth 1, css 1, jq 1, browser 1
  topic "acme-account"
  parameter month = "2026-12"

  source "https://www.example.com"

  auth customer from signin {
    for "https://api.example.com"
  }

  journey signin "/sign-in" {
    fetch with browser(engine = 'chromium')
    click css '#app-login'
    type css '#customer' from secret 'acme.customer'
    click css 'button[type=submit]'
    wait for url "/account/" up to 2m
    items css '.invoice' key css '.number' {
      store invoice
    }
    call orders()
  }

  get orders "https://api.example.com/orders?month=${month}" {
    auth customer
    items jq '.[]' key jq '.id' {
      store order
    }
  }
}
```

The journey is the first function, where the run starts. Its four browser steps run first. The `wait for url` gives the
user two minutes to approve the login. Then its `items` read the invoices from the rendered page, and its `call` runs
`orders`, whose request sends the session of `auth customer`: the browser's cookies for the source's origin and for
`https://api.example.com`.

This specification passes validation. A run of it requires what the operator provides for a journey
([Operator requirements](../user/journeys.md#operator-requirements)).

## Grammar

The notation is that of [the core's grammar](core.md#grammar). `journey` adds a journey to the `function` of
[`api`](api.md#grammar):

```ebnf
function     = journey ;
journey      = "journey" name ( [ value ] "{" fetch { journey-step }
                              | "{" journey-request { journey-request }
                                [ "restart" "when" "status" integer { "," integer } ] )
               { step } "}" ;
journey-step = "go" "to" value
             | "type" query "from" "secret" raw
             | "click" query
             | "select" query "option" value
             | "wait" "for" ( "url" value | "text" value | "redirect" | query ) "up" "to" duration ;
journey-request = method value "{" { request-line } { "next" name "=" query [ ( "+" | "-" ) integer ] }
                  [ "wait" "for" query comparison query "every" duration "up" "to" duration ] "}" ;
```

`fetch` is `api`'s `fetch with` line, and `step`, `query`, `method`, `request-line` and `comparison` are defined by
`api`: the lines of a request are those of a login's request (`header`, `body`, `part`, `signed by`, `retry while`,
`accept`), and the comparison is that of a feed's `stop when`. The `restart when status` line is `api`'s too. `value`,
`raw`, `integer` and `duration` are defined by the core. [`auth`](auth.md#grammar) adds a login from a journey,
`"auth" name "from" name [ "{" { "for" value } "}" ]`, the line `grant authorization code through name` of an `oauth`
login, and the line `auth name` among the lines of a request of a journey by requests. A journey in a browser omits the
URL only when a login with the authorization code grant goes through it, and only such a journey has `wait for redirect`
([A login through a journey](#a-login-through-a-journey)).

## Syntax rules

- **Line order.** In a browser, `fetch with` comes first, then the browser steps in the order they run, then the steps
  on the page. By requests, the requests come first in the order they are sent, then the `restart when status` line,
  then the steps on the last response. In a request, its request lines come before its `next` lines and its `wait for`.
  A line out of that order is reported as `syntax.out-of-order`, and parsing continues.
- **One mode.** A journey runs in a browser or by requests, never both: a request combined with a URL, a `fetch with`
  or a browser step is `model.journey-mixed`. Only a journey by requests has a `restart when status` line. In a journey
  in a browser it is `model.journey-mixed`, since such a journey starts from the beginning in every run.
- **One fetcher.** A journey in a browser has one `fetch with` line, and a second is `syntax.repeated`. A journey with
  neither a `fetch with` nor a request is `syntax.missing`. The steps may repeat.
- **The start of its specification.** A journey is the first function of its specification, where a run starts. A run
  opens one browser, at its start, so a specification has at most one journey. A journey anywhere else is
  `journey.not-start`.
- **No parameters.** A journey takes no parameters. The specification's parameters are interpolated into its values.
  The functions it calls run after its browser steps.
- **One rule for `/`.** A URL of a journey that starts with `/` (its own URL, a `go to`, a `wait for url`) is appended
  to the source's URL, as in `api`. A specification without a source has no such URL (`check.no-source`).
- **Only a secret is typed.** A `type` takes `from secret '...'` and nothing else: never a literal, a parameter, a
  setting or a call (`syntax.expected`). No other value of a journey in a browser may read a
  [secret](../glossary.md#secret), a [setting](../glossary.md#setting) or a call, directly or through a parameter
  (`journey.secret`). Its URLs, the option of a `select` and the string of a `wait for` are exposed to the
  browser, so they are never secret.
- **A selector is one css query.** The selector of a `type`, a `click`, a `select` and a `wait for` is one query of
  [`css`](../extensions/css.md), without `|` and without an input (`journey.selector-not-css`). The
  browser evaluates it against the current page. The queries of the steps on the page are `api`'s, in any query
  language the `uses` line declares, and dc evaluates them on the page the browser ends on.
- **A wait has a bound.** `up to` is a duration: a whole number and `ms`, `s`, `m` or `h`, such as `15s` or `2m`. A
  bound of zero, a negative one, or one too large to count is `model.out-of-range`.
- **Conformance.** A keyword of `journey` requires `journey 1` on the [`uses` line](../glossary.md#uses-line)
  (`spec.not-in-uses`, at the first such keyword), and a journey requires `api` there too. The fetcher of `fetch with`
  is a separate feature and is declared on the `uses` line, such as `browser 1`.

The [table of keywords](#keywords) lists, for each keyword, the blocks where it is allowed and how often.

## The steps in the browser

A journey in a browser runs these steps, each on the current page:

| Step | What the browser does |
|---|---|
| `go to value` | Opens the URL in the session and waits until the page has loaded. |
| `type query from secret 'name'` | Types the secret into the first element of the top document that the selector matches, as a user types it. |
| `click query` | Clicks the first element the selector matches. |
| `select query option value` | Selects the option with the value in the first `select` element the selector matches. |
| `wait for url value up to d` | Waits until the URL of the page starts with the URL. |
| `wait for text value up to d` | Waits until the page shows the text. |
| `wait for query up to d` | Waits until the page has an element the selector matches. |
| `wait for redirect up to d` | Waits until the issuer redirects the browser to the redirect URI of the login through the journey; its last step. |

The steps run one at a time, in order, each under a deadline that dc sets ([A run](#a-run)). A selector that matches
nothing fails the step, and a failed step fails the run. A `wait for` that the page has not matched within its bound
fails the run with `journey.timeout`. dc never automates an approval in an app, a one-time code or a CAPTCHA. It waits
for the user, at most the bound.

In a journey the browser follows its own redirects, since a login through OpenID Connect or SAML goes through many.
dc checks every URL the journey opens itself against its [address guard](../glossary.md#address-guard). The browser
runs behind the operator's [egress proxy](../glossary.md#egress-proxy), which refuses loopback, private and metadata
addresses, against server-side request forgery (SSRF), and allows only the hosts it lists. Without the proxy no session
opens ([A journey's network](../user/security.md#a-journeys-network)).

This journey uses every step but `type`, `wait for url` and `wait for redirect`:

```dc
specification AcmeSearch "Every step in the browser" {
  uses api 1, journey 1, css 1, browser 1
  topic "acme-search"

  source "https://www.example.com"

  journey tour "/start" {
    fetch with browser(engine = 'chromium')
    go to "/search"
    select css '#region' option "North"
    click css 'button.search'
    wait for css '.results' up to 30s
    wait for text "results" up to 10s
    items css '.result' key css '.id' {
      store item
    }
  }
}
```

## A journey by requests

A journey by requests has no URL and no `fetch with`. Its block contains its requests, then its steps. This one creates
an extract job at Acme's API, waits until it is done, and reads its batches of customers:

```dc
specification AcmeCustomers "An extract of the Acme customers" {
  uses api 1, journey 1, jq 1
  topic "customers"
  parameter since = 0

  source "https://api.example.com"

  journey extract {
    post "/v1/extracts?from-change=${since}" {
      accept 201
      next jobId = jq '.jobId'
    }
    get "/v1/extracts/${jobId}" {
      next parts = jq '.parts'
      wait for jq '.status' = jq '"done"' every 5s up to 30m
    }
    restart when status 404, 410
    call batches(
      jobId = jobId,
      parts = parts
    )
  }

  feed batches(jobId, parts) "/v1/extracts/${jobId}/batches/${batch}" {
    start batch = 0
    items jq '.customers[]' key jq '.id' {
      store customer
    }
    next batch = batch + 1
    stop when jq '$batch + 1' with { batch } = parts
  }
}
```

[A journey by requests](../user/journeys.md#a-journey-by-requests) in the guide runs such a journey against the Acme
stand-in. The keywords:

- **A request.** `get`, `post`, `put` or `delete`, its URL, and a block. It has no name. Its URL and its lines can
  reference the specification's parameters and the values of the requests before it. Its lines are those of a login's
  request: `auth name` (of [`auth`](auth.md)), `header`, `body`, `part`, `signed by`, `retry while` and `accept`. Its
  response must have a status code its `accept` lines allow, `200` when it has none, or the run fails at it.
- **How it is sent.** Like a request of `api`: with the source's headers and signer when it targets the source,
  through its host's limiter, its redirects followed one hop at a time, each credential only to the origins it is bound
  to.
- **`next name = query`.** A value of the journey, read from the response. The requests after it and the steps of the
  journey reference it by its name. A name is declared once in a journey (`model.duplicate-next`), is not a parameter of
  the specification (`check.name-taken`), and is not `key` (`check.reserved-name`).
- **A value reads only the response.** A `next` that references a name that reads a secret, a setting or a call is
  `journey.secret`, since the journey's later requests and steps receive its values. The page topic stores each value
  ([A later run](#a-later-run)), so a value is at most 64 KiB as text in UTF-8, and a longer one fails the run
  (`carry.too-long`).
- **`wait for left comparison right every d up to d`.** The request is resent every `d` until the two values of its
  response satisfy the comparison, evaluated as a feed's `stop when` is ([`api`](api.md)). Its `next` lines read the
  response that matched. A string literal is a query too: `jq '"done"'` returns the string `done`. Each poll is a
  separate request that goes through its host's limiter.
- **The bounds of a wait.** When a response does not match and the next poll would start past the bound, the run fails
  with `journey.timeout`. The interval between two polls is no longer than the `up to` bound (`journey.wait-every`).
- **Only a `get` waits** (`journey.wait-method`), as only a `get` has `retry while`, and a request has at most one
  `wait for`. A resent `post`, `put` or `delete` would repeat its effect, such as creating another job. So a dedicated
  request creates the job, and a `get` on the job waits for it.
- **`restart when status n, ...`.** Once in the journey, after its requests: the status codes with which the source
  rejects what an earlier run left, such as an expired job ([A later run](#a-later-run)). Each status is a 4xx or a
  5xx, listed once, and never one dc handles itself: a `401` runs the login again, and a `429` or a `503` makes the
  host limiter wait and retry (`check.restart-status`).
- **The hand-over.** The steps after the requests run on the response to the last request, as a request function's
  steps run on its response, and can reference the journey's values and the specification's parameters. A `call` passes
  the values to the functions that read the job's results.

In the example the batches are numbered from 0, so the feed stops on the batch whose number plus one is `parts`, the
last one. `stop when batch = parts` would request a batch the job does not have. The sum is computed by a query,
`jq '$batch + 1' with { batch }`, since `stop when` compares two values unchanged.

A journey by requests writes nothing to the stream; its steps store what they store, as a request function's steps do.
None of the browser rules apply: it opens no browser, needs no origin on the operator's list and no encrypted topic. A
login from or through a journey needs a journey in a browser (`auth.not-a-journey`).

### A later run

A journey by requests records its progress in the page topic, `<topic>-pages`, as `journey` records under one key, the
hash of `journey` and its name ([Pages, page marks and resume](../user/concepts.md#pages-page-marks-and-resume)).
Each record contains:

- a hash of the parameters its requests read, with secret names left out;
- the last completed request (`step`) and the values read so far (`journeyValues`);
- how the run entered the pass (`from`: `start`, `resumed` or `restart`, with the `status`);
- the state of the pass, as below.

A run writes these records:

- after each request's response is read, and before the next request is sent, a record of that request;
- after the last request, the hand-over (`handedOver`), written before the steps start, with the response to the last
  request beside it (below);
- once the steps are done and every listing they reached has its `end`, the record that ends the pass (`ended`). A run
  that the task's `limit` stops writes none.

The hand-over stores the response body, and in its manifest the URLs as the stream stores them (a secret, a setting or
a call masked, a redirect to another origin cut to its origin), the status code, type, duration and validators (`ETag`,
`Last-Modified`, `Content-Encoding`). It stores no request header and no other response header.

A later run with the same parameter values resumes from the last record:

| The last record | What the run does |
|---|---|
| none, or `ended` | a new pass, from the first request |
| a completed request | the requests after it, with the values read: a request whose record was not written is sent again |
| `handedOver` | no request: the steps run on the response the hand-over stored, and each listing resumes from its own records |

A `store` of the stored response writes the manifest an uninterrupted run writes, except for the headers the hand-over
does not keep. Other parameter values start a new pass from the first request, and the listings of the steps replace the
passes they did not end, as other values cause. So a job is created once, even when a run stops after creating it.

With `restart when status n`, two requests also accept those status codes: the first request a run sends after a
request that an earlier run completed, and, in a run that resumes after the hand-over, the first request the steps
send. A job that the hand-over left may have expired since. Such a response restarts the journey at its first request,
in a new pass (`from` `restart`), and the steps then run on its hand-over. Each listing they reach replaces the pass it
did not end, and a second rejection in the run fails it.

## The fetcher of a journey

A journey runs in the browser session of a [fetcher](../glossary.md#fetcher). The fetcher `browser`, which the image
ships, opens a session with the option `engine = 'chromium'`:

<!-- fragment -->
```dc
fetch with browser(engine = 'chromium')
```

- **`engine = 'chromium'` is required.** The default engine of `browser` is Lightpanda, which renders pages for a crawl
  and opens no session. `fetch with browser()` passes validation, since validation knows only that the fetcher
  `browser` supports sessions, and the run then fails when it opens the session. Declare the option.
- **No page options.** The options `wait` and `selector` of `browser` apply to a page in a crawl. A session refuses them
  when it opens, and the journey's own `wait for` steps replace them.
- **A fetcher that supports sessions.** A fetcher without browser sessions is `journey.no-sessions`.
  `fetch with http()`, or a name dc does not have, is `fetch.unknown`, and an option the fetcher does not accept is
  `fetch.options`.
- **An option that reads a secret** may be sent only to the origin of the first URL the session opens, and dc refuses
  the run when the secret is not bound to that origin.
- **No login and no signer.** A journey in a browser has no `auth` line and no `signed by`. It has its own session.

The operator provides the browser and the egress proxy for its outbound traffic
([Operator requirements](../user/journeys.md#operator-requirements)). [browser
1](../extensions/browser.md#the-browser-session-of-a-journey) describes what the browser does in a
session.

## A login from a journey

`auth customer from signin` is a [login](../glossary.md#login) of [`auth`](auth.md) whose session comes from the
journey. When the journey's browser steps end, dc reads the browser's cookies, once, for the origin of the source's URL
and for the origins the login lists with `for`. A request, a feed or a crawl references the login with `auth customer`,
like any other login.

<!-- fragment -->
```dc
auth customer from signin {
  for "https://api.example.com"
}
```

- **The block is optional.** `auth customer from signin` without a block takes the cookies of the source's origin. The
  block contains only `for` lines.
- **The cookies are kept like those of a login by requests.** They stay in memory for the run. They are never stored and
  never logged, and each is sent only where both its own rules (domain, path, `Secure`, expiry) and the login's origins
  allow.
- **A session is required.** A journey whose browser steps end with no cookie for the login's origins fails the run
  immediately with `journey.no-session`, before anything reads the source. The user may not have logged in, or the steps
  end before the login completes.
- **It never runs again.** It may have needed a user. When the session ends, because one of its cookies expires or a
  request sent with it receives a `401`, the request fails with `login.expired`, and so does the run. A later run, with
  the user present, runs the journey again and [resumes](../glossary.md#resume) from the previously committed pages.
- **An encrypted topic.** A journey that provides a login's session stores only to an encrypted
  [topic](../glossary.md#topic). Without `data.collector.content.rawdata.encryption.keys` dc refuses the run when it
  starts (`journey.not-encrypted`).
- **A journey in a browser.** The name after `from` is a journey in a browser of the specification
  (`auth.not-a-journey`).

## A login through a journey

A login with the authorization code grant, `grant authorization code through login` in an `oauth` login of `auth`, is
an interactive user login at the issuer in the journey's browser. [The authorization code
grant](auth.md#the-authorization-code-grant) describes the requests dc makes. The journey it goes through follows
these rules.

<!-- fragment -->
```dc
journey login {
  fetch with browser(engine = 'chromium')
  wait for redirect up to 5m
  call records()
}
```

- **The journey has no URL.** Its session opens at the issuer's `authorization_endpoint`, with the `client_id` and the
  `request_uri` of the pushed authorization request, and no other parameter of that request. A journey with a URL that
  such a login goes through, or a journey without a URL that no such login goes through, is `journey.url`.
- **One login.** One login goes through the journey, and no login is from it (`auth.journey-taken`).
- **It ends with `wait for redirect up to d`**, its last browser step. Steps before it may help the user, such as a
  `click` that selects a login method. The session intercepts the navigation to the login's redirect URI whose query
  contains the state of the pushed authorization request, before that request leaves the browser. The authorization
  code in it never reaches the redirect URI, and dc serves nothing there. A redirect with another state is not
  intercepted, and the wait ends at its bound with `journey.timeout`. A `wait for redirect` anywhere else, or such a
  journey that does not end with one, is `journey.redirect`.
- **It has no page.** The browser is closed once the redirect is intercepted. The session returns no page and no
  cookies, so every step on the page is a call without arguments (`journey.no-page`). The functions it calls run with
  the login's token.
- **What a run requires.** The origin of the issuer's authorization endpoint is one the operator allows
  (`data.collector.journey.allowed-origins`), checked before the login's authorization request is pushed
  (`journey.origin-not-allowed`). The topic is encrypted (`journey.not-encrypted`).
- **Once per run.** An interactive login never runs again in the run. A refresh token the issuer returned renews the
  access token, in memory. Without one, the run ends with `login.expired` when the token expires.

## Secrets

A `type` step is the only place a journey reads a secret. dc keeps the secret off its own heap and checks where it is
sent.

- **Read into guarded memory.** The value is always `from secret '...'`, a secret of the server's secrets provider. It
  is read into guarded memory when the step runs and passed to the browser session from there, never as a Java string.
  It is wiped when the step ends, however it ends.
- **Bound to origins.** The operator binds the secret to the origins of the pages it may be typed into, with
  `data.collector.credentials.<name>.origins`. For a secret bound to no origin dc refuses the run before anything is
  sent. A run with a `type` stores only to an encrypted topic (`journey.not-encrypted`).
- **Checked before it is typed.** The session focuses the field and checks that the origin of the top document is one
  the secret is bound to. When it is not, nothing is typed and the step fails.
- **The top document only.** The selector is evaluated in the top document and never in a frame, of the same origin or
  another. A login form in a frame cannot be typed into: the step fails as for a selector that matches nothing. A
  journey can `go to` the frame's own URL instead.
- **Checked after it is typed.** The session checks that the document, its origin and the focused field are still the
  ones it checked, and the step fails when one is not. This check detects a change and fails the run. It cannot retract
  the secret from a page that moved the focus in that moment.
- **Never read back.** Once a step has typed into a page, the session returns neither that page nor the cookies until
  the browser is on another document, since a script of the page may have copied the secret into it. A `wait for` that
  matched on the page does not change that. A journey that types ends on another page, as a login does when its form is
  submitted, and a journey that reads the page it typed into fails.
- **Nothing recorded.** No screenshot, no page dump and no browser traffic is written to a log, a message or a
  manifest. Only what the steps on the page store is stored.

The `browser` fetcher types the secret over a dedicated connection to the browser, in one message built in guarded
memory and written from there. [Security](../user/security.md#a-journeys-network) describes the browser's network, and
[The engine](https://github.com/descoped/data-collector-project/blob/master/docs/developer/engine.md#journeys) describes how the run is built.

## A run

A run of a specification with a journey starts with the journey. This section describes a run of a journey in a
browser; a journey by requests sends its requests and hands over, as [A journey by requests](#a-journey-by-requests)
describes.

1. **Before anything is sent**, each URL the browser opens or waits for is interpolated: the journey's URL, each
   `go to`, each `wait for url`, and the issuer's authorization endpoint of a login through the journey, before its
   authorization request is pushed. Each origin must be one the operator allows in
   `data.collector.journey.allowed-origins`, a comma-separated list of the sites and their identity providers. For an
   origin that is not listed, or a list that is not set, dc refuses the run (`journey.origin-not-allowed`).

   A journey that provides a login's session, or types a secret, requires an encrypted topic
   (`journey.not-encrypted`), and the secret of each `type` must be bound to origins.
2. **The session opens** at the journey's URL, and the browser steps run one at a time on a dedicated thread of the
   journey. Each runs under a deadline: twice the timeout of an attempt (`data.collector.http.request-timeout`) for the
   opening of the session, a `wait for`'s bound plus the timeout of an attempt, and the timeout of an attempt for every
   other step.

   A step past its deadline, or a `wait for` the page did not match within its bound, fails the run with
   `journey.timeout`. Any other failure of a step fails the run too. A failure names the step by its number and kind,
   never a URL, a selector or a value.
3. **The page and the cookies are read.** dc reads the page the browser ends on, then the cookies of each login from
   the journey, and closes the session, however the journey ended. A login with no cookie for its origins fails the run
   there (`journey.no-session`). A page larger than `data.collector.http.max-body-bytes` fails the run with
   `response.too-large`.
4. **The steps on the page run** on that page as a request's steps run on its response. Its `items` store their
   items, and its calls run, with the session of a login from the journey. The manifest records the journey's URL, and
   the URL of the page in `final-url`. When the browser ended at another origin than the journey's, the URL is cut to
   its origin, `https://login.example.com/****`, as for a redirect of a request to another origin.

A [dry run](../glossary.md#dry-run) of a journey is refused: a journey in a browser would open a browser, and a journey
by requests sends more than the one page a dry run tries, each request reading the response to the one before.

## Diagnostic locations

A [diagnostic](../glossary.md#diagnostic) reports a line and a column in the specification, and an `address` and a
`field` in the model. For a journey they are these, with indexes that start at 0:

| What | `address` | `field` |
|---|---|---|
| The journey | its name, `signin` | none, `url` for its URL, `browserSteps` for its browser steps |
| A browser step | `signin:browserSteps[0]` | `target` (a selector), `url` (of a `go to`), `option` (of a `select`), `until` (the condition of a `wait for`) |
| A request | `extract:requests[0]` | `url`, `login`, `signer`, as for a request's; a header is `extract:requests[0]:headers[name][0]` |
| A `next` | `extract:requests[0]:next[0]` | `name`, `query` |
| A `wait for` | `extract:requests[1]:until` | `left`, `right` |
| `restart when` | `extract:restart` | `statuses` |
| A page step | `signin#0`, as for a request's steps | none |
| A login from it | `auth customer` | `journey`; an origin of it is `auth customer:origins[0]` |

A diagnostic from parsing, such as `syntax.*` and `model.*`, has no address and reports the source range instead.

## Checks on the model

dc validates a journey before it runs, also with the checks of [`api`](api.md): `check.no-source` for a URL that starts
with `/` in a specification without a source, and the checks of the steps on the page that a call path from the
journey reaches.

- **`journey.not-start`**: a journey, of either kind, that is not the first function of its specification.
- **`journey.selector-not-css`**: a selector of a browser step that is not one query of `css`, without `|` and without
  an input.
- **`journey.secret`**: a URL of a journey in a browser, the option of a `select` or the string of a `wait for`
  that reads a secret, a setting or a call: directly, through a parameter, or through the source's URL when it starts
  with `/`; and a `next` of a journey by requests that references a name that reads one.
- **`check.no-source`**, **`check.not-for-host`**, **`check.name-taken`** and **`check.reserved-name`**: a request of a
  journey by requests is validated like a request of `api`, and the names of its `next` values like a login's.
- **`journey.wait-method`** and **`journey.wait-every`**: a `wait for` on a request that is not a `get`, or whose
  polling interval is longer than its `up to` bound.
- **`check.restart-status`**: a `restart when status` line that names a status that is not a 4xx or a 5xx, a status
  twice, or `401`, `429` or `503`.
- **`journey.no-sessions`**: the fetcher of `fetch with` supports no browser sessions.
- **`journey.url`**, **`journey.redirect`** and **`journey.no-page`**: a journey that a login with the authorization
  code grant goes through and that has a URL, does not end its browser steps with `wait for redirect`, or has a step
  on the page other than a call without arguments; or another journey that has no URL, or has a `wait for redirect`.
- **`fetch.unknown`** and **`fetch.options`**: the fetcher of `fetch with` is `http` or one dc does not have, or its
  options are not the fetcher's.
- **`auth.not-a-journey`**: a login from or through a name that is not a journey in a browser of the specification.

This journey's `select` takes its option from a parameter that reads a setting, and its `click` has an XPath selector:

<!-- mistake: journey.secret, journey.selector-not-css -->
```dc
specification AcmeSearch "A form on a page" {
  uses api 1, journey 1, css 1, xpath 1, browser 1
  topic "acme-search"
  parameter region = setting 'acme.region'

  source "https://www.example.com"

  journey search "/search" {
    fetch with browser(engine = 'chromium')
    select css '#region' option "${region}"
    click xpath '//button[@type="submit"]'
    wait for css '.results' up to 30s
    items css '.result' key css '.id' {
      store item
    }
  }
}
```

The image's `check` command on the file, saved as `form.dc`, reports two diagnostics, one for each step
([Check a specification](../user/specifications.md#check-a-specification)):

```console
$ docker run --rm -v "$PWD/form.dc:/form.dc:ro" \
    --entrypoint java data-collector:dev @/opt/dc/check.args /form.dc
/form.dc: ERROR journey.secret search:browserSteps[0] (option) at /form.dc:10:33: The value of the option of the step 1 of the journey search reads a secret, a setting or a call, directly, through a parameter or through the source's URL: a journey types a secret with type only, and its other values go where the browser takes them
/form.dc: ERROR journey.selector-not-css search:browserSteps[1] (target) at /form.dc:11:11: The selector of the step 2 of the journey search is not one query of css: the browser finds an element of the page by a css query alone
```

## Blocks and keywords

The tables below are generated from the tables the parser uses, like the JSON document of `journey`.

### Blocks

<!-- generated blocks -->
| Block | Description | Lines, in order | Requires at least one |
|---|---|---|---|
| `journey` | In a browser journey: the session's fetcher, then the browser steps in the order written. In a journey by requests: the requests in the order written. Then the api steps that run on the final page or response. | the fetcher, then the browser steps or the requests, then the restart line of a journey by requests, then the steps on the page or response |  |
| `journey-request` | The lines of a journey request, including its login, then the values it reads and the condition its response is polled for. | the request lines, then the next and wait lines |  |
<!-- end generated blocks -->

### Keywords

<!-- generated words -->
| Keyword | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|
| `journey` | `specification`, the functions | `"journey" name [ value ] "{" journey-block "}"` |  | A function that prepares the data api reads: it runs its steps in the order written, one at a time, then hands over to api's steps, which run on the final page or response. A browser journey, with its fetch with line, opens a browser session at its URL, runs its browser steps, then runs its api steps on the current page. A journey that a login of the authorization code grant of auth goes through has no URL: its session opens at the issuer's authorization endpoint, the person logs in, and it ends at the issuer's redirect, with no page. A journey by requests has no URL and no fetch with: it sends its requests in order, each as an api request is sent, then runs its api steps on the last response, which can use the values its requests read and the parameters of the specification. A journey is the start of its specification, its first function, and a specification has at most one. A dry run does not run a journey. |
| `go` | `journey`, the browser steps or the requests | `"go" "to" value` |  | Opens the URL in the session and waits until the page has loaded. |
| `type` | `journey`, the browser steps or the requests | `"type" query "from" "secret" raw` |  | Types the secret, with keyboard input, into the first element the selector matches in the top document, never in a frame. The value is never a literal, a parameter, a setting or a call. dc types the secret only into a page of an origin the operator binds it to (data.collector.credentials.&lt;name>.origins). |
| `click` | `journey`, the browser steps or the requests | `"click" query` |  | Clicks the first element the selector matches. |
| `select` | `journey`, the browser steps or the requests | `"select" query "option" value` |  | Selects the option with the value in the first select element the selector matches. |
| `wait` | `journey`, the browser steps or the requests | `"wait" "for" ( "url" value \| "text" value \| "redirect" \| query ) "up" "to" duration` |  | Waits until the page URL starts with the URL, the page displays the string, or the page contains an element the selector matches. As the last browser step of a journey that a login of the authorization code grant goes through, wait for redirect waits until the browser is redirected to the login's redirect URI, which dc intercepts before it leaves the browser. The run fails when the timeout expires. A person may act during the wait, such as approving a login in an app or entering a code. |
| `wait` | `journey-request`, the next and wait lines | `"wait" "for" query comparison query "every" duration "up" "to" duration` | once | Sends the request, a get, again after each interval, each time through its host's rate limiter, until the comparison of two values in its response holds, as a feed's stop when compares them; the next lines then read that response. The run fails when the timeout, counted from the first request, expires. The interval is at most the timeout. |
<!-- end generated words -->

### Keywords taken from api

<!-- generated takes -->
| Keyword | Feature | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|---|
| `fetch` | `api` | `journey`, the fetcher | `"fetch" "with" name "(" [ fetch-option { "," fetch-option } ] ")"` | once | The fetcher that provides the journey's browser session, with its options; it must support sessions. Required in a browser journey and not allowed in a journey by requests. It receives the journey's URL and its steps, one at a time. The browser follows its own redirects, behind the operator's egress filter. A journey with this fetcher has no login and no signer. |
| `get` | `api` | `journey`, the browser steps or the requests | `"get" value "{" journey-request-block "}"` |  | A request of a journey by requests, sent in order with the others, as an api request is sent: through its host's rate limiter, with redirects followed one hop at a time, and each credential sent only to the origins it is bound to. It has no name. The journey's api steps run on the last request's response. |
| `post` | `api` | `journey`, the browser steps or the requests | `"post" value "{" journey-request-block "}"` |  | A request of a journey by requests, sent in order with the others, as an api request is sent: through its host's rate limiter, with redirects followed one hop at a time, and each credential sent only to the origins it is bound to. It has no name. The journey's api steps run on the last request's response. |
| `put` | `api` | `journey`, the browser steps or the requests | `"put" value "{" journey-request-block "}"` |  | A request of a journey by requests, sent in order with the others, as an api request is sent: through its host's rate limiter, with redirects followed one hop at a time, and each credential sent only to the origins it is bound to. It has no name. The journey's api steps run on the last request's response. |
| `delete` | `api` | `journey`, the browser steps or the requests | `"delete" value "{" journey-request-block "}"` |  | A request of a journey by requests, sent in order with the others, as an api request is sent: through its host's rate limiter, with redirects followed one hop at a time, and each credential sent only to the origins it is bound to. It has no name. The journey's api steps run on the last request's response. |
| `header` | `api` | `journey-request`, the request lines | `"header" data-name "=" value` |  | A request header. |
| `signed` | `api` | `journey-request`, the request lines | `"signed" "by" name "." signer "(" [ signer-argument { "," signer-argument } ] ")"` | once | The request's signer, used instead of the source's; the request must target the origin of the source's URL. It is called before each attempt and adds the headers that sign the request, after every other header. |
| `body` | `api` | `journey-request`, the request lines | `"body" ( "form" \| "text" ) value` | once; not with `part` | The body of a post or a put: a form or a string, whose placeholders are resolved once. |
| `part` | `api` | `journey-request`, the request lines | `"part" data-name [ "file" value ] "=" value [ "charset" string ]` | not with `body` | A part of a multipart body; the parts of a request form one body. |
| `retry` | `api` | `journey-request`, the request lines | `"retry" "while" number "every" duration` | once | Retries a get after the delay while its response has the status, with no limit; it does not retry a fetch without a status. |
| `accept` | `api` | `journey-request`, the request lines | `"accept" code { "," code } [ "when" query "is" string { "," string } ]` | default: `200` | The accepted responses: the status codes, regardless of the body, or, with when, those whose body yields one of the values; a fetch without a status passes. |
| `next` | `api` | `journey-request`, the next and wait lines | `"next" name "=" query [ ( "+" \| "-" ) number ]` |  | A value of the journey, read from the response of its request after its wait, if any, holds; the later requests and the journey's steps can use it. dc persists it with the journey's progress, so it reads only the response, never a secret, a setting or a call. |
| `restart` | `api` | `journey`, the restart line of a journey by requests | `"restart" "when" "status" number { "," number }` | once | The status codes with which the source rejects the first request a resumed journey by requests sends using the state of an earlier run, such as an expired job. Such a response restarts the journey at its first request, in a new pass. A second rejection in the same run fails the run. |
| `call` | `api` | `journey`, the steps on the page or response | `"call" name "(" [ argument { "," argument } ] ")"` |  | Runs another function, which returns nothing; every one of its parameters is passed, read from the document of the step. |
| `items` | `api` | `journey`, the steps on the page or response | `"items" query "key" query "{" items-block "}"` |  | Splits the response into items, each with its key, and runs the block's steps for each item; the items are published in source order. |
| `each` | `api` | `journey`, the steps on the page or response | `"each" query "{" each-block "}"` |  | Runs the block's steps for each element of the document, sequentially. |
| `store` | `api` | `journey`, the steps on the page or response | `"store" ( name \| value ) [ "with" "{" with-block "}" ]` |  | Buffers content under the position of the enclosing item: the item itself when directly in items, otherwise the response of the function. |
| `process` | `api` | `journey`, the steps on the page or response | `"process" string [ "yields" name { "," name } ]` |  | Runs a processor of the deployment on the response; later steps can read the names it yields. |
<!-- end generated takes -->

## Codes

The diagnostic codes dc reports when it validates a specification:

<!-- generated codes -->
| Code | Meaning |
|---|---|
| `model.duplicate-function` | Two functions with the same id. |
| `model.out-of-range` | A wait for whose timeout is zero or too long. |
| `model.blank-text` | A type with a blank secret name. |
| `check.no-source` | A URL written with / first in a specification without a source. |
| `journey.not-start` | A journey that is not the start of its specification, its first function: a run opens one browser, at its start, a journey by requests is where its run starts, and a specification has at most one journey. |
| `model.journey-mixed` | A journey with both browser steps, a URL or a fetch with, and requests: a journey runs either in a browser or as requests. |
| `journey.wait-method` | A wait for on a journey request that is not a get: sending a post, a put or a delete again repeats its side effect, such as creating a job. |
| `journey.wait-every` | A wait for whose interval is longer than its timeout. |
| `journey.timeout` | At run time: a wait for whose comparison does not hold before its timeout, or a browser step that does not finish before its deadline. |
| `model.duplicate-next` | Two next lines of one journey with the same name. |
| `check.name-taken` | A next value of a journey with the name of a parameter of the specification. |
| `check.reserved-name` | key as the name of a next value of a journey. |
| `check.not-for-host` | A journey request whose URL, as written, targets an origin its login or its signer is not for. |
| `journey.selector-not-css` | A selector of a type, a click, a select or a wait for that is not a single css query: the browser evaluates it. |
| `journey.secret` | A URL of a browser journey, the option of a select or the string of a wait for that reads a secret, a setting or a call, directly, through a parameter or through the source's URL: only a type takes a secret, and only with from secret. Also a next of a journey by requests that reads such a name: dc persists its values. |
| `journey.no-sessions` | A journey whose fetcher does not support browser sessions. |
| `journey.url` | A browser journey without a URL that no login of the authorization code grant goes through, or one with a URL that such a login goes through: its session opens at the issuer's authorization endpoint. |
| `journey.redirect` | A wait for redirect that is not the last browser step of a journey that a login of the authorization code grant goes through, or such a journey whose last browser step is not a wait for redirect. |
| `journey.no-page` | A page step other than a call without arguments in a journey that a login of the authorization code grant goes through: the journey ends at the issuer's redirect and has no page. |
| `fetch.unknown` | A fetch with that names http, or a name that is not one of dc's fetchers. |
| `fetch.options` | A fetch with line whose options its fetcher does not accept. |
<!-- end generated codes -->

The codes a run fails with, at its start or while the journey runs:

| Code | Cause |
|---|---|
| `journey.origin-not-allowed` | A URL the journey opens or waits for, or a login's authorization endpoint, is on an origin `data.collector.journey.allowed-origins` does not list. |
| `journey.not-encrypted` | The journey provides a login's session or types a secret, and `data.collector.content.rawdata.encryption.keys` is not set. |
| `journey.timeout` | A step did not end within its deadline, or a `wait for` (including a `wait for redirect`) was not matched within its bound. |
| `journey.no-session` | The browser steps ended, and the browser had no cookie for the origins of a login from the journey. |
| `carry.too-long` | A value that a request of a journey by requests read is longer than 64 KiB as text in UTF-8. |
| `login.expired` | The session of a login from the journey, or the token of a login through it, expired; it never runs again in the run. |
