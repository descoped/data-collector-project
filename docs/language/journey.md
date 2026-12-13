---
title: "journey 1"
description: "The feature journey: a path through a web site in a browser or an API by requests, its steps and logins."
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
| JSON document | [`journey-1.json`](journey-1.json) |
<!-- end generated about -->

This document is the reference of `journey 1`, the [feature](../glossary.md#feature) that walks a path through a
source step by step: through a web site in a real browser, as a person does, or through an API by a few requests in
order, each reading the answer of the one before. It covers the journey and its rules, each step in the browser, a
journey by requests, the fetcher a journey in a browser runs in, the two logins that use a journey's browser, how dc
handles a typed secret, what a run of a journey does, and every code. It is for people who write specifications. The
guide [Logins](../user/journeys.md#a-journey-in-a-browser) shows how a journey is used to log in, and what the operator
must set up before one can run.

A [journey](../glossary.md#journey) is a function, and it walks in one of two ways.

- **In a browser.** It opens a browser session at its URL, runs its steps in the browser one at a time (`go to`,
  `type`, `click`, `select`, `wait for`), and then runs the steps of [`api`](api.md) on the page the browser ends on.
- **By requests.** It has no URL and no fetcher. It sends its requests one at a time, in order, each as a request of
  `api` is sent. Each reads values from its answer (`next`), which the requests after it see, and may send itself again
  until its answer says it is ready (`wait for`). Then the steps of `api` run on the answer to the last request, and
  see the journey's values. This is the way to start a job at an API, wait for it, and hand its id over to the
  functions that read what it made ([A journey by requests](#a-journey-by-requests)).

A request of `api` asks a source for one document, a crawl of [`crawl`](crawl.md) explores a site, and a journey walks
one path through it: often a login where a person approves in an app, or a job an API runs before it has anything to
give.

`journey` builds on `api`. The source, its headers and its `limits` are `api`'s. The block of a journey takes these
words of `api`, which stay `api`'s: `fetch with`, the fetcher of the browser session, the request words `get`, `post`,
`put` and `delete` with the lines of a request (`header`, `body`, `part`, `signed by`, `retry while`, `accept`) and
`next`, `restart when status`, and the steps `call`, `items`, `each`, `store` and `process`. A text with a journey
therefore names `api` too. One in a browser names the fetcher and `css` for the selectors,
`uses api 1, journey 1, css 1, browser 1`, and one by requests the query languages it reads its answers with, such as
`uses api 1, journey 1, jq 1`. [`auth`](auth.md) adds two logins that use a journey's browser: a login from a journey,
whose session is the cookies the browser holds when the steps end, and a login of the authorization code grant through
a journey, in whose browser a person logs in at an [issuer](../glossary.md#issuer). It also adds the line `auth name`
to a request of a journey by requests.

## An example

A bank's web site. The person's national identity number is typed from the secrets provider, the person approves the
login in the BankID app, the accounts on the page the browser ends on are stored, and the transactions are read from
the bank's API with the cookies the login left in the browser.

```dc
specification BANK "Accounts of a bank" {
  uses api 1, journey 1, auth 1, css 1, jq 1, browser 1
  topic "bank"
  parameter month = "2026-12"

  source "https://www.example-bank.no"

  auth bank from login {
    for "https://api.example-bank.no"
  }

  journey login "/logg-inn" {
    fetch with browser(engine = 'chromium')
    click css '#bankid'
    type css '#ssn' from secret 'bank.ssn'
    click css 'button[type=submit]'
    wait for url "/oversikt" up to 2m
    items css '.account' key css '.number' {
      store item
    }
    call transactions()
  }

  get transactions "https://api.example-bank.no/transaksjoner?month=${month}" {
    auth bank
    items jq '.[]' key jq '.id' {
      store item
    }
  }
}
```

The journey is the first function, where the run starts. Its four steps in the browser run first. The `wait for url`
gives the person two minutes to approve the login. Then its `items` read the accounts from the rendered page, and its
`call` runs `transactions`, whose request sends the session of `auth bank`: the cookies the browser held for the
source's origin and for `https://api.example-bank.no`.

This text passes `POST /specifications/validate`. A run of it needs what the operator provides for a journey (see
[The fetcher of a journey](#the-fetcher-of-a-journey)).

## Grammar

In the notation of [the core's grammar](core.md#grammar). `journey` adds a journey to the `function` of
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

`fetch` is `api`'s `fetch with` line, and `step`, `query`, `method`, `request-line` and `comparison` are `api`'s: the
lines of a request are those of a login's request (`header`, `body`, `part`, `signed by`, `retry while`, `accept`), and
the comparison is that of a feed's `stop when`. The `restart when status` line is `api`'s too. `value`, `raw`, `integer`
and `duration` are the core's. [`auth`](auth.md#grammar) adds a login from a journey,
`"auth" name "from" name [ "{" { "for" value } "}" ]`, the line `grant authorization code through name` of an `oauth`
login, and the line `auth name` among the lines of a request of a journey by requests. A journey in a browser has no
URL only when a login of the authorization code grant goes through it, and only such a journey has `wait for redirect`
([A login through a journey](#a-login-through-a-journey)).

## The rules of a text

- **The order of the lines.** In a browser, `fetch with` comes first, then the steps in the browser in the order they
  run, then the steps on the page. By requests, the requests come first in the order they are sent, then the
  `restart when status` line, then the steps on the last answer. In a request, its request lines come before its
  `next` lines and its `wait for`. A line out of that order is reported as `syntax.out-of-order`, and the reading goes
  on.
- **One way.** A journey walks in a browser or by requests, never both: a request beside a URL, a `fetch with` or a
  step in the browser is `model.journey-mixed`. Only a journey by requests has a `restart when status` line. In a
  journey in a browser it is `model.journey-mixed`, since such a journey starts each run anew.
- **One fetcher.** A journey in a browser has one `fetch with` line, and a second is `syntax.repeated`. A journey with
  neither a `fetch with` nor a request is `syntax.missing`. The steps may repeat.
- **The start of its specification.** A journey is the first function of its specification, where a run starts. A run
  opens one browser, at its start, so a specification has at most one journey. A journey anywhere else is
  `journey.not-start`.
- **No parameters.** A journey takes no parameters. The specification's parameters fill its values. The functions it
  calls run after its steps in the browser.
- **One rule for `/`.** A URL of a journey that starts with `/` (its own URL, a `go to`, a `wait for url`) is the
  source's URL followed by it, as in `api`. A specification without a source has no such URL (`check.no-source`).
- **Only a secret is typed.** A `type` takes `from secret '...'` and nothing else: never a literal, a parameter, a
  setting or a call (`syntax.expected`). No other value of a journey in a browser may read a
  [secret](../glossary.md#secret), a [setting](../glossary.md#setting) or a call, directly or through a parameter
  (`journey.secret`). Its URLs, the option of a `select` and the text of a `wait for` go where the browser takes them,
  so they are never secret.
- **A selector is one css query.** The selector of a `type`, a `click`, a `select` and a `wait for` is one query of
  [`css`](../../plugins/query-css/docs/css.md), without `|` and without an input (`journey.selector-not-css`). The
  browser evaluates it against the page as it stands. The queries of the steps on the page are `api`'s, in any query
  language the `uses` line names, and dc evaluates them on the page the browser ends on.
- **A wait has a bound.** `up to` is a duration: a whole number and `ms`, `s`, `m` or `h`, such as `15s` or `2m`. A
  bound of zero, a negative one, or one too large to count is `model.out-of-range`.
- **Conformance.** A word of `journey` needs `journey 1` on the [`uses` line](../glossary.md#uses-line)
  (`spec.not-in-uses`, at the first such word), and a journey needs `api` there too. The fetcher of `fetch with` is a
  feature of its own and is named on the `uses` line, such as `browser 1`.

The [table of words](#words) gives, for each word, where it stands and how often.

## The steps in the browser

| Step | What the browser does |
|---|---|
| `go to value` | Opens the URL in the session and waits until the page has loaded. |
| `type query from secret 'name'` | Types the secret into the first element of the top document that the selector matches, as a person types it. |
| `click query` | Clicks the first element the selector matches. |
| `select query option value` | Chooses the option of the value in the first `select` element the selector matches. |
| `wait for url value up to d` | Waits until the URL of the page starts with the URL. |
| `wait for text value up to d` | Waits until the page shows the text. |
| `wait for query up to d` | Waits until the page has an element the selector matches. |
| `wait for redirect up to d` | Waits until the issuer sends the browser to the redirect URI of the login that goes through the journey. It is the last step in the browser of such a journey, and of no other. |

The steps run one at a time, in the order written, each under a deadline of dc's (see [A run](#a-run)). A selector
that matches nothing fails the step, and a failed step fails the run. A `wait for` that the page has not matched
within its bound fails the run with `journey.timeout`. dc never automates an approval, such as BankID, a one-time code
or a CAPTCHA. It waits for the person, at most the bound.

In a journey the browser follows its own redirects, since a login through a bank, BankID, OpenID Connect or SAML goes
through many. In a crawl dc follows each redirect itself, one hop at a time. A journey's browser still reaches no
loopback, private or metadata address. dc checks every URL the journey opens itself against its
[address guard](../glossary.md#address-guard), and the browser runs behind the operator's
[egress proxy](../glossary.md#egress-proxy), which refuses those addresses and allows only the hosts it lists.
Without the proxy no session opens.

This journey uses every step but `type`, `wait for url` and `wait for redirect`:

```dc
specification STEPS "Every step in the browser" {
  uses api 1, journey 1, css 1, browser 1
  topic "steps"

  source "https://www.example.org"

  journey tour "/start" {
    fetch with browser(engine = 'chromium')
    go to "/search"
    select css '#county' option "Oslo"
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

A journey by requests has no URL and no `fetch with`. Its block holds its requests, then its steps:

```dc
specification EXTRACT "An extract of the customer register" {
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
    call batches(jobId = jobId, parts = parts)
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

- **A request.** `get`, `post`, `put` or `delete`, its URL, and a block. It has no name. Its URL and its lines see the
  specification's parameters and the values of the requests before it. It is sent as a request of `api` is: with the
  source's headers and signer when it goes to the source, through the limiter of its host, its redirects followed one
  hop at a time, each credential only to the origins it is bound to. Its lines are those of a login's request:
  `auth name` (of [`auth`](auth.md)), `header`, `body`, `part`, `signed by`, `retry while` and `accept`. Its
  answer must have a status its `accept` lines take, `200` when it has none, or the run fails at it.
- **`next name = query`.** A value of the journey, read from the answer. The requests after it and the steps of the
  journey see it by its name. A name is given once in a journey (`model.duplicate-next`), is not a parameter of the
  specification (`check.name-taken`), and is not `key` (`check.reserved-name`). The value reads the answer only: a
  `next` that reads a name that reads a secret, a setting or a call is `journey.secret`, since a value of a journey is
  what its later requests and steps are given. The page topic keeps each value ([A later run](#a-later-run)), so a
  value is at most 64 KiB as text in UTF-8, and a longer one fails the run (`carry.too-long`).
- **`wait for left comparison right every d up to d`.** The request is sent again, every `d`, until the two values of
  its answer compare as the sign says, compared as a feed's `stop when` compares ([`api`](api.md)). Its `next` lines
  read the answer that matched. When an answer does not match and the next look would start past the bound, the run
  fails with `journey.timeout`. A text is a query too: `jq '"done"'` is the text `done`. Each look is a request of its
  own, which passes the limiter of its host. A request has one `wait for` at most, and only a `get` waits
  (`journey.wait-method`), as only a `get` has `retry while`: a `post`, `put` or `delete` sent again would do again
  what it does, such as make another job, so the job is made by its own request and waited for on a `get` of it. The
  wait between two looks is no longer than the longest wait (`journey.wait-every`).
- **`restart when status n, ...`.** Once in the journey, after its requests: the statuses with which the source
  refuses what an earlier run left, such as a job that expired ([what a later run does](#a-later-run)). Each status is
  a 4xx or a 5xx, named once, and never one dc answers itself: a `401` runs the login again, and a `429` or a `503`
  makes the host limiter wait and ask again (`check.restart-status`). In the example a job the source no longer has
  is answered `404` or `410`.
- **The hand-over.** The steps after the requests run on the answer to the last request, as a request function's steps
  run on its response, and see the journey's values beside the specification's parameters. A `call` hands the values
  over to the functions that read what the job made. In the example the batches count from 0, so the feed stops on
  the batch whose number plus one is `parts`, the last one; `stop when batch = parts` would ask for a batch the job
  does not have. The sum is a query's, `jq '$batch + 1' with { batch }`, since `stop when` compares two values as
  they are.

A journey by requests writes nothing to the stream; its steps store what they store, as a request function's steps do.
None of the rules of a browser hold: it opens no browser, needs no origin of the operator's list and no encrypted
topic. A login from or through a journey needs a journey in a browser (`auth.not-a-journey`).

### A later run

A journey by requests keeps what it has done in the page topic, `<topic>-pages`, as `journey` records under one key,
the hash of `journey` and its name ([pages and resume](../user/concepts.md#pages-page-marks-and-resume)). Each record
holds a hash of the parameters its requests read (a secret name left out), the last request done (`step`), the
values read so far (`journeyValues`), how the run came to the pass (`from`: `start`, `resumed` or `restart`, with the
`status`) and where the pass is:

- after each request's answer is read, and before the next request is sent, a record of that request;
- the last request's record is the hand-over (`handedOver`), written before the steps start, with the answer to the
  last request beside it: its body, and in its manifest its URLs as the stream keeps them (a secret, a setting or a
  call masked, a hop to another origin by its origin alone), its status, type, duration and validators (`ETag`,
  `Last-Modified`, `Content-Encoding`); no header sent and no other header of the answer;
- once the steps are done and every listing they reached has its `end`, the record that ends the pass (`ended`). A run
  that the task's `limit` stops writes none.

A later run with the same values of the parameters goes on from the last record:

| The last record | What the run does |
|---|---|
| none, or `ended` | a new pass, from the first request |
| a request done | the requests after it, with the values read: a request whose record was not written is sent again |
| `handedOver` | no request: the steps run on the answer the hand-over kept, and each listing goes on by its own records; a `store` of that answer writes the manifest an undisturbed run writes, but the headers the hand-over does not keep |

Other values of the parameters start a new pass from the first request, and the listings of the steps replace the
passes they did not end, as other values make them. So a job is made once, even when a run stops after it.

With `restart when status n`, the first request a run sends after a request an earlier run did is also taken with
those statuses, and so is, in a run that goes on after the hand-over, the first request the steps send: a job the
hand-over left may have expired since. Such an answer starts the journey over at its first request, in a new pass
(`from` `restart`), whose hand-over the steps then run on; each listing they reach replaces the pass it did not end,
as other values make it. A second refusal in the run fails it.

## The fetcher of a journey

A journey runs in the browser session of a [fetcher](../glossary.md#fetcher). The fetcher `browser`, which the image
ships, opens one with the option `engine = 'chromium'`:

```dc
    fetch with browser(engine = 'chromium')
```

- **`engine = 'chromium'` is required.** The default engine of `browser` is Lightpanda, which renders pages for a crawl
  and opens no session. `fetch with browser()` passes `POST /specifications/validate`, since the check knows only that
  the fetcher `browser` offers sessions, and the run then fails when it opens the session. Write the option.
- **No page options.** The options `wait` and `selector` of `browser` are a page's, for a crawl. A session refuses
  them when it opens, and the journey's own `wait for` steps take their place.
- **A fetcher that offers sessions.** A fetcher without browser sessions is `journey.no-sessions`. `fetch with http()`,
  or a name dc does not have, is `fetch.unknown`, and an option the fetcher does not take is `fetch.options`.
- **An option that reads a secret** may go only to the origin of the URL the session opens first, and the run is
  refused when the secret is not bound to it.
- **No login and no signer.** A journey in a browser has no `auth` line and no `signed by`. Its session is its own.

The operator gives the browser: a Chromium of its own (`data.collector.browser.chromium.endpoints`), used once and
ended with the session, and the egress proxy it goes out through (`data.collector.browser.chromium.egress-proxy`).
[Logins](../user/journeys.md#what-the-operator-provides) lists what a journey needs, and
[Security](../user/security.md#a-journeys-network) says why the browser's network is closed. What the browser does in
a session is in [browser 1](../../plugins/fetcher-browser/docs/browser.md#the-browser-session-of-a-journey).

## A login from a journey

`auth bank from login` is a [login](../glossary.md#login) of [`auth`](auth.md) whose session is the journey's. When
the journey's steps in the browser end, dc reads the browser's cookies, once, for the origin of the source's URL and
for the origins the login lists with `for`. A request, a feed or a crawl names the login with `auth bank`, as any
other login.

```dc
  auth bank from login {
    for "https://api.example-bank.no"
  }
```

- **The block is optional.** `auth bank from login` alone takes the cookies of the source's origin. The block holds
  only `for` lines.
- **The cookies are kept as a login by requests keeps its own.** They stay in memory for the run. They are never
  stored and never logged, and each goes only where both its own rules (domain, path, `Secure`, its end) and the
  login's origins allow.
- **A session is required.** A journey that ends its steps in the browser with no cookie for the login's origins fails
  the run at once with `journey.no-session`, before anything reads the source. The person may not have logged in, or
  the steps end before the login does.
- **It is never run again.** A person may have been needed. When the session ends, because a cookie of it ends or a
  request sent with it is answered `401`, the request fails with `login.expired`, and so does the run. A later run,
  with the person there, runs the journey again and [resumes](../glossary.md#resume) from the pages committed before.
- **An encrypted topic.** A journey that gives a login its session stores only to an encrypted
  [topic](../glossary.md#topic). Without `data.collector.content.rawdata.encryption.keys` the run is refused when it
  starts (`journey.not-encrypted`).
- **A journey in a browser.** The name after `from` is a journey in a browser of the specification
  (`auth.not-a-journey`).

## A login through a journey

A login of the authorization code grant, `grant authorization code through login` in an `oauth` login of `auth`, is a
person's login at the issuer in the journey's browser. [The authorization code
grant](auth.md#the-authorization-code-grant) describes the requests dc makes. The journey it goes through follows
these rules.

```dc
  journey login {
    fetch with browser(engine = 'chromium')
    wait for redirect up to 5m
    call records()
  }
```

- **The journey has no URL.** Its session opens at the issuer's `authorization_endpoint`, with the `client_id` and the
  `request_uri` of the request the login pushed, and nothing else of the request. A journey with a URL that such a login
  goes through, or a journey without a URL that no such login goes through, is `journey.url`.
- **One login.** One login goes through the journey, and no login is from it (`auth.journey-taken`).
- **It ends with `wait for redirect up to d`**, its last step in the browser. Steps before it may help the person
  along, such as a `click` that picks BankID. The session catches the navigation to the login's redirect URI whose query
  holds the state of the pushed request, before that request leaves the browser. The code in it never reaches the
  redirect URI, and dc serves nothing there. A redirect with another state is not caught, and the wait ends at its bound
  with `journey.timeout`. A `wait for redirect` anywhere else, or such a journey that does not end with one, is
  `journey.redirect`.
- **It has no page.** The browser is closed once the redirect is caught. The session gives no page and no cookies, so
  every step on the page is a call without arguments (`journey.no-page`). The functions it calls run with the login's
  token.
- **What a run requires.** The origin of the issuer's authorization endpoint is one the operator allows
  (`data.collector.journey.allowed-origins`), checked before the login's request is pushed
  (`journey.origin-not-allowed`). The topic is encrypted (`journey.not-encrypted`).
- **Once in a run.** A person's login is never run again in the run. A refresh token the issuer gave renews the token,
  in memory. Without one, the run ends with `login.expired` when the token ends.

## Secrets

A `type` step is the one place a journey reads a secret. dc keeps the secret off its own heap and checks where it goes.

- **Read into guarded memory.** The value is always `from secret '...'`, a secret of the server's secrets provider. It
  is read into guarded memory when the step runs and handed to the browser session from there, never as a Java string.
  It is wiped when the step ends, however it ends.
- **Bound to origins.** The operator binds the secret to the origins of the pages it may be typed into, with
  `data.collector.credentials.<name>.origins`. A secret bound to no origin refuses the run before anything is sent. A
  run with a `type` stores only to an encrypted topic (`journey.not-encrypted`).
- **Checked before it is typed.** The session focuses the field and checks that the origin of the top document is one
  the secret is bound to. When it is not, nothing is typed and the step fails.
- **The top document only.** The selector is looked for in the top document and never in a frame, of the same origin
  or another. A login form in a frame cannot be typed into: the step fails as for a selector that matches nothing. A
  journey can `go to` the frame's own URL instead.
- **Checked after it is typed.** The session checks that the document, its origin and the focused field are still the
  ones it checked, and the step fails when one is not. This check finds a change and fails the run. It cannot take the
  secret back from a page that moved the focus in that moment.
- **Never read back.** Once a step has typed into a page, the session gives neither that page nor the cookies until the
  browser is on another document, since a script of the page may have copied the secret into it. A `wait for` that
  matched on the page does not change that. A journey that types ends on another page, as a login does when its form is
  sent, and a journey that reads the page it typed into fails.
- **Nothing recorded.** No screenshot, no page dump and no traffic of the browser goes to a log, a message or a
  manifest. What is stored is what the steps on the page store.

The `browser` fetcher types the secret over a connection of its own to the browser, in one message built in guarded
memory and written from there. [Security](../user/security.md#a-journeys-network) describes the browser's network, and
[The engine](../developer/engine.md#journeys) how the run is built.

## A run

A run of a specification with a journey starts with the journey. This section is a journey in a browser's; a journey
by requests sends its requests and hands over, as [A journey by requests](#a-journey-by-requests) says.

1. **Before anything is sent**, each URL the browser opens or waits for is filled in: the journey's URL, each
   `go to`, each `wait for url`, and the issuer's authorization endpoint of a login through the journey, before its
   request is pushed. Each origin must be one the operator allows in `data.collector.journey.allowed-origins`, the
   sites and their identity providers separated by commas. An origin that is not listed, or a list that is not set,
   refuses the run (`journey.origin-not-allowed`). A journey that gives a login its session, or types a secret, requires
   an encrypted topic (`journey.not-encrypted`), and the secret of each `type` must be bound to origins.
2. **The session opens** at the journey's URL, and the steps in the browser run one at a time on a thread of the
   journey's own. Each runs under a deadline. The opening of the session has twice the time of an attempt
   (`data.collector.http.request-timeout`), a `wait for` its bound and the time of an attempt, and every other
   step the time of an attempt. A step past its deadline, or a `wait for` the page did not match within its bound,
   fails the run with `journey.timeout`. Any other failure of a step fails the run too. A failure names the step by its
   number and kind, never a URL, a selector or a value.
3. **The page and the cookies are read.** dc reads the page the browser ends on, then the cookies of each login from
   the journey, and closes the session, however the journey ended. A login with no cookie for its origins fails the run
   there (`journey.no-session`). A page larger than `data.collector.http.max-body-bytes` fails the run with
   `response.too-large`.
4. **The steps on the page run** on that page as a request's steps run on its response. Its `items` store their
   items, and its calls run, with the session of a login from the journey. The manifest keeps the journey's URL, and
   the URL of the page in `final-url`: by its origin alone, `https://portal.example/****`, when the browser ended at
   another origin than the journey's, as a redirect of a request to another origin is kept.

A [dry run](../glossary.md#dry-run) of a journey is refused: one in a browser would open a browser, and one by
requests sends more than the one page a dry run tries, each request reading the one before.

## Where a diagnostic points

A [diagnostic](../glossary.md#diagnostic) gives a line and a column in the text, and an `address` and a `field` in
the model of the specification. For a journey they are:

| What | `address` | `field` |
|---|---|---|
| The journey | its name, `login` | none, `url` for its URL, `browserSteps` for its steps in the browser |
| A step in the browser | `login:browserSteps[0]`, counted from 0 | `target` (a selector), `url` (of a `go to`), `option` (of a `select`), `until` (what a `wait for` waits for) |
| A request of a journey by requests | `extract:requests[0]`, counted from 0 | `url`, `login`, `signer`, as for a request's; a header is `extract:requests[0]:headers[name][0]` |
| A `next` of a request | `extract:requests[0]:next[0]` | `name`, `query` |
| The `wait for` of a request | `extract:requests[1]:until` | `left`, `right` |
| The `restart when status` line | `extract:restart` | `statuses` |
| A step on the page | `login#0`, counted from 0, as for a request's steps | none |
| A login from the journey | `auth bank` | `journey`; an origin of it is `auth bank:origins[0]` |

A diagnostic of the reading of the text, such as `syntax.*` and `model.*`, has no address and gives the range of the
text instead.

## Checks on the model

dc checks a journey before it runs, with the checks of [`api`](api.md) as well: `check.no-source` for a URL that starts
with `/` in a specification without a source, and the checks of the steps on the page that a call path from the
journey reaches.

- **`journey.not-start`**: a journey, of either kind, that is not the first function of its specification.
- **`journey.selector-not-css`**: a selector of a step in the browser that is not one query of `css`, without `|` and
  without an input.
- **`journey.secret`**: a URL of a journey in a browser, the option of a `select` or the text of a `wait for` that
  reads a secret, a setting or a call: directly, through a parameter, or through the source's URL when it starts with
  `/`; and a `next` of a journey by requests that reads a name that reads one.
- **`check.no-source`**, **`check.not-for-host`**, **`check.name-taken`** and **`check.reserved-name`**: a request of a
  journey by requests checked as a request of `api` is, and the names of its `next` values as a login's are.
- **`journey.wait-method`** and **`journey.wait-every`**: a `wait for` on a request that is not a `get`, or whose wait
  between two looks is longer than its longest wait.
- **`check.restart-status`**: a `restart when status` line that names a status that is not a 4xx or a 5xx, a status
  twice, or `401`, `429` or `503`.
- **`journey.no-sessions`**: the fetcher of `fetch with` offers no browser sessions.
- **`journey.url`**, **`journey.redirect`** and **`journey.no-page`**: a journey that a login of the authorization code
  grant goes through and that has a URL, does not end its steps in the browser with `wait for redirect`, or has a step
  on the page other than a call without arguments; or another journey that has no URL, or has a `wait for redirect`.
- **`fetch.unknown`** and **`fetch.options`**: the fetcher of `fetch with` is `http` or one dc does not have, or its
  options are not the fetcher's.
- **`auth.not-a-journey`**: a login from or through a name that is not a journey in a browser of the specification.

This journey's `select` takes its option from a parameter that reads a setting, and its `click` has an XPath selector:

```dc
specification FORM "A form on a page" {
  uses api 1, journey 1, css 1, xpath 1, browser 1
  topic "form"
  parameter county = setting 'form.county'

  source "https://www.example.org"

  journey search "/search" {
    fetch with browser(engine = 'chromium')
    select css '#county' option "${county}"
    click xpath '//button[@type="submit"]'
    wait for css '.results' up to 30s
    items css '.result' key css '.id' {
      store item
    }
  }
}
```

`POST /specifications/validate` answers:

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "journey.secret",
      "address": "search:browserSteps[0]",
      "field": "option",
      "range": null,
      "line": 10,
      "column": 33,
      "message": "The value of the option of the step 1 of the journey search reads a secret, a setting or a call, directly, through a parameter or through the source's URL: a journey types a secret with type only, and its other values go where the browser takes them"
    },
    {
      "severity": "ERROR",
      "code": "journey.selector-not-css",
      "address": "search:browserSteps[1]",
      "field": "target",
      "range": null,
      "line": 11,
      "column": 11,
      "message": "The selector of the step 2 of the journey search is not one query of css: the browser finds an element of the page by a css query alone"
    }
  ]
}
```

## Blocks and words

### Blocks

<!-- generated blocks -->
| Block | What it is | Its lines, in order | Has one at least of |
|---|---|---|---|
| `journey` | In a browser: the fetcher of the session, then the steps that run in the browser in the order written; by requests: the requests in the order written; then the steps of api that run on the page or the answer the journey ends on. | the fetcher, then the steps of the browser, or the requests, then the restart line of a journey by requests, then the steps on the page or the answer |  |
| `journey-request` | The lines of a request of a journey, the login it uses among them, then the values it reads and what its answer is waited for. | the request lines, then the next and wait lines |  |
<!-- end generated blocks -->

### Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `journey` | `specification`, the functions | `"journey" name [ value ] "{" journey-block "}"` |  | A function that prepares what api reads, its steps in the order written, one at a time, then the hand-over: the steps of api on the page or the answer it ends on. In a browser, with its fetch with: it opens a browser session at its URL, runs its steps in the browser, then runs its steps on the page as it stands. A journey that a login of the authorization code grant of auth goes through has no URL: its session opens at the issuer's authorization endpoint, the person logs in, and it ends at the issuer's redirect, with no page. By requests, with no URL and no fetch with: its requests in order, each sent as a request of api is, then its steps on the last answer, which see the values its requests read beside the parameters of the specification. It is the start of its specification, its first function, and a specification has one journey at most. A dry run tries no journey. |
| `go` | `journey`, the steps of the browser, or the requests | `"go" "to" value` |  | Opens the URL in the session, and waits until the page has loaded. |
| `type` | `journey`, the steps of the browser, or the requests | `"type" query "from" "secret" raw` |  | Types the secret into the first element the selector matches in the top document, never in a frame, as a person types it; never a literal, a parameter, a setting or a call. The secret goes only to a page of an origin the operator binds it to (data.collector.credentials.&lt;name>.origins). |
| `click` | `journey`, the steps of the browser, or the requests | `"click" query` |  | Clicks the first element the selector matches. |
| `select` | `journey`, the steps of the browser, or the requests | `"select" query "option" value` |  | Chooses the option of the value in the first select element the selector matches. |
| `wait` | `journey`, the steps of the browser, or the requests | `"wait" "for" ( "url" value \| "text" value \| "redirect" \| query ) "up" "to" duration` |  | Waits until the URL of the page starts with the URL, the page shows the text, or the page has an element the selector matches; or, as the last step in the browser of a journey a login of the authorization code grant goes through, until the browser is sent to the login's redirect URI, which dc catches before it leaves the browser. Past the longest wait the run fails. A person may act meanwhile: approve a login in an app, or type a code. |
| `wait` | `journey-request`, the next and wait lines | `"wait" "for" query comparison query "every" duration "up" "to" duration` | once | Sends the request, a get, again after the wait, each time through the limiter of its host, until the comparison of two values of its answer holds, as a stop when of a feed compares them; its next lines then read that answer. Past the longest wait, counted from its first sending, the run fails. The wait is no longer than the longest wait. |
<!-- end generated words -->

### Words of api it takes

<!-- generated takes -->
| Word | Of | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|---|
| `fetch` | `api` | `journey`, the fetcher | `"fetch" "with" name "(" [ fetch-option { "," fetch-option } ] ")"` | once | The fetcher whose browser session the journey runs in, with its options: one that offers sessions; required in a journey in a browser, and none in a journey by requests. It is given the journey's URL and its steps, one at a time; the browser follows its own redirects, behind the operator's egress filter. A journey through it has no login and no signer. |
| `get` | `api` | `journey`, the steps of the browser, or the requests | `"get" value "{" journey-request-block "}"` |  | A request of a journey by requests, sent in order with the others, as a request of api is sent: through the limiter of its host, its redirects followed one hop at a time, each credential only to the origins it is bound to. It has no name. The last request's answer is the one the steps of the journey run on. |
| `post` | `api` | `journey`, the steps of the browser, or the requests | `"post" value "{" journey-request-block "}"` |  | A request of a journey by requests, sent in order with the others, as a request of api is sent: through the limiter of its host, its redirects followed one hop at a time, each credential only to the origins it is bound to. It has no name. The last request's answer is the one the steps of the journey run on. |
| `put` | `api` | `journey`, the steps of the browser, or the requests | `"put" value "{" journey-request-block "}"` |  | A request of a journey by requests, sent in order with the others, as a request of api is sent: through the limiter of its host, its redirects followed one hop at a time, each credential only to the origins it is bound to. It has no name. The last request's answer is the one the steps of the journey run on. |
| `delete` | `api` | `journey`, the steps of the browser, or the requests | `"delete" value "{" journey-request-block "}"` |  | A request of a journey by requests, sent in order with the others, as a request of api is sent: through the limiter of its host, its redirects followed one hop at a time, each credential only to the origins it is bound to. It has no name. The last request's answer is the one the steps of the journey run on. |
| `header` | `api` | `journey-request`, the request lines | `"header" data-name "=" value` |  | A header of the request. |
| `signed` | `api` | `journey-request`, the request lines | `"signed" "by" name "." signer "(" [ signer-argument { "," signer-argument } ] ")"` | once | The signer of the request of the login, wherever it goes: called before each attempt, it adds the headers that sign the request, after every other header. |
| `body` | `api` | `journey-request`, the request lines | `"body" ( "form" \| "text" ) value` | once; not with `part` | The body of a post or a put: a form or a text, filled in once. |
| `part` | `api` | `journey-request`, the request lines | `"part" data-name [ "file" value ] "=" value [ "charset" string ]` | not with `body` | A part of a multipart body; the parts of a request make one body. |
| `retry` | `api` | `journey-request`, the request lines | `"retry" "while" number "every" duration` | once | Sends a get again after the wait while its answer has the status, with no limit; a fetch without a status is not sent again by it. |
| `accept` | `api` | `journey-request`, the request lines | `"accept" code { "," code } [ "when" query "is" string { "," string } ]` | without it: `200` | The answers that pass: the status codes, whatever the body, or, with when, those whose body gives one of the values; a fetch without a status passes. |
| `next` | `api` | `journey-request`, the next and wait lines | `"next" name "=" query` |  | A value of the journey, read from the answer of its request once its wait, if any, holds; the requests after it and the steps of the journey see it. It is kept with what the journey has done, so it reads the answer only, never a secret, a setting or a call. |
| `restart` | `api` | `journey`, the restart line of a journey by requests | `"restart" "when" "status" number "," number { "," "," number }` | once | The statuses with which the source refuses the first request a journey by requests sends after what an earlier run of it left, such as a job that expired. Such an answer starts the journey over at its first request, in a new pass. A second refusal in a run fails it. |
| `call` | `api` | `journey`, the steps on the page or the answer | `"call" name "(" [ argument { "," argument } ] ")"` |  | Runs another function, which gives back nothing; each of its parameters is given, read from the document of the step. |
| `items` | `api` | `journey`, the steps on the page or the answer | `"items" query "key" query "{" items-block "}"` |  | Splits the response into items, each with its key, and runs the block's steps for each item; the items are published in the order of the source. |
| `each` | `api` | `journey`, the steps on the page or the answer | `"each" query "{" each-block "}"` |  | Runs the block's steps for each element of the document, one after the other. |
| `store` | `api` | `journey`, the steps on the page or the answer | `"store" ( name \| value ) [ "with" "{" with-block "}" ]` |  | Buffers content under the position of the item it is in: the item itself directly in items, else the response of its function. |
| `process` | `api` | `journey`, the steps on the page or the answer | `"process" string [ "yields" name { "," name } ]` |  | Runs a processor of the deployment on the response; the names it yields are seen by the later steps. |
<!-- end generated takes -->

## Codes

The codes dc gives when it checks a text:

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `model.duplicate-function` | Two functions with the same id. |
| `model.out-of-range` | A wait for whose longest wait is zero or too long. |
| `model.blank-text` | The blank name of the secret of a type. |
| `check.no-source` | A URL written with / first in a specification without a source. |
| `journey.not-start` | A journey that is not the start of its specification, its first function: a run opens one browser, at its start, what a journey by requests does is where the run starts from, and a specification has one journey at most. |
| `model.journey-mixed` | A journey with both steps in the browser, a URL or a fetch with, and requests: a journey walks in a browser or by requests. |
| `journey.wait-method` | A wait for on a request of a journey that is not a get: a post, a put or a delete sent again does again what it does, such as make a job. |
| `journey.wait-every` | A wait for whose wait between two sendings is longer than its longest wait. |
| `journey.timeout` | At the run: a wait for whose comparison does not hold within its longest wait, or a step in the browser that does not end within its deadline. |
| `model.duplicate-next` | Two next lines of one journey with the same name. |
| `check.name-taken` | A next value of a journey named as a parameter of the specification. |
| `check.reserved-name` | key as the name of a next value of a journey. |
| `check.not-for-host` | A request of a journey whose URL, as its text says, goes to an origin its login or its signer is not for. |
| `journey.selector-not-css` | A selector of a type, a click, a select or a wait for that is not one query of css: the browser evaluates it. |
| `journey.secret` | A URL of a journey in a browser, the option of a select or the text of a wait for that reads a secret, a setting or a call, directly, through a parameter or through the source's URL: only a type takes a secret, and only from secret. A next of a journey by requests that reads a name that does: its values are kept. |
| `journey.no-sessions` | A journey whose fetcher offers no browser sessions. |
| `journey.url` | A journey in a browser without a URL that no login of the authorization code grant goes through, or one with a URL that such a login goes through: its session opens at the issuer's authorization endpoint. |
| `journey.redirect` | A wait for redirect that is not the last step in the browser of a journey a login of the authorization code grant goes through, or such a journey whose last step in the browser is not one. |
| `journey.no-page` | A step on the page other than a call without arguments in a journey a login of the authorization code grant goes through: it ends at the issuer's redirect, and has no page. |
| `fetch.unknown` | A fetch with that names http, or a name that is not a fetcher dc has. |
| `fetch.options` | A fetch with whose options its fetcher does not take. |
<!-- end generated codes -->

The codes a run fails with, at its start or while the journey runs:

| Code | What happened |
|---|---|
| `journey.origin-not-allowed` | A URL the journey opens or waits for, or the issuer's authorization endpoint of a login through it, has an origin that `data.collector.journey.allowed-origins` does not list, or the key is not set. |
| `journey.not-encrypted` | The journey gives a login its session or types a secret, and `data.collector.content.rawdata.encryption.keys` is not set. |
| `journey.timeout` | A step did not end within its deadline, a `wait for` was not matched within its bound, or a `wait for redirect` caught no redirect within its bound. |
| `journey.no-session` | The steps in the browser ended, and the browser held no cookie for the origins of a login from the journey. |
| `carry.too-long` | A value a request of a journey by requests read is longer than 64 KiB as text in UTF-8. |
| `login.expired` | The session of a login from the journey, or the token of a login through it, ended, and the login is never run again in the run. |
