---
title: "journey 1"
description: "The feature journey: a path through a web site in a real browser, its steps, logins and codes."
order: 4
---

# journey 1: a journey through a web site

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

This document is the reference of `journey 1`, the [feature](../glossary.md#feature) that walks a path through a web
site in a real browser, step by step, as a person does. It covers the journey and its rules, each step in the browser,
the fetcher a journey runs in, the two logins that use a journey's browser, how dc handles a typed secret, what a run
of a journey does, and every code. It is for people who write specifications. The guide
[Logins](../user/logins.md#a-login-in-a-browser) shows how a journey is used to log in, and what the operator must set
up before one can run.

A [journey](../glossary.md#journey) is a function. It opens a browser session at its URL, runs its steps in the
browser one at a time (`go to`, `type`, `click`, `select`, `wait for`), and then runs the steps of [`api`](api.md) on
the page the browser ends on. A request of `api` asks a source for one document, a crawl of [`crawl`](crawl.md)
explores a site, and a journey walks one path through it, often a login where a person approves in an app.

`journey` builds on `api`. The source, its headers and its `limits` are `api`'s. The block of a journey takes these
words of `api`, which stay `api`'s: `fetch with`, the fetcher of the browser session, and the steps `call`, `items`,
`each`, `store` and `process`. A text with a journey therefore names `api` too, and the fetcher, and `css` for the
selectors: `uses api 1, journey 1, css 1, browser 1`. [`auth`](auth.md) adds two logins that use a journey's browser:
a login from a journey, whose session is the cookies the browser holds when the steps end, and a login of the
authorization code grant through a journey, in whose browser a person logs in at an
[issuer](../glossary.md#issuer).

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

The journey is the first function, where the run starts. Its five steps in the browser run first. The `wait for url`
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
journey      = "journey" name [ value ] "{" fetch { journey-step } { step } "}" ;
journey-step = "go" "to" value
             | "type" query "from" "secret" raw
             | "click" query
             | "select" query "option" value
             | "wait" "for" ( "url" value | "text" value | "redirect" | query ) "up" "to" duration ;
```

`fetch` is `api`'s `fetch with` line, and `step` and `query` are `api`'s. `value`, `raw` and `duration` are the
core's. [`auth`](auth.md#grammar) adds `"auth" name "from" name [ "{" { "for" value } "}" ]`, a login from a journey,
and the line `grant authorization code through name` of an `oauth` login. A journey has no URL only when a login of
the authorization code grant goes through it, and only such a journey has `wait for redirect`
([A login through a journey](#a-login-through-a-journey)).

## The rules of a text

- **The order of the lines.** `fetch with` comes first, then the steps in the browser in the order they run, then the
  steps on the page. A line out of that order is reported as `syntax.out-of-order`, and the reading goes on.
- **One fetcher.** A journey has one `fetch with` line. Without one it is `syntax.missing`, and a second is
  `syntax.repeated`. The steps may repeat.
- **The start of its specification.** A journey is the first function of its specification, where a run starts. A run
  opens one browser, at its start, so a specification has at most one journey. A journey anywhere else is
  `journey.not-start`.
- **No parameters.** A journey takes no parameters. The specification's parameters fill its values. The functions it
  calls run after its steps in the browser.
- **One rule for `/`.** A URL of a journey that starts with `/` (its own URL, a `go to`, a `wait for url`) is the
  source's URL followed by it, as in `api`. A specification without a source has no such URL (`check.no-source`).
- **Only a secret is typed.** A `type` takes `from secret '...'` and nothing else: never a literal, a parameter, a
  setting or a call (`syntax.expected`). No other value of a journey may read a [secret](../glossary.md#secret), a
  [setting](../glossary.md#setting) or a call, directly or through a parameter (`journey.secret`). Its URLs, the
  option of a `select` and the text of a `wait for` go where the browser takes them, so they are never secret.
- **A selector is one css query.** The selector of a `type`, a `click`, a `select` and a `wait for` is one query of
  [`css`](../../plugins/data-collector-query-css/docs/css.md), without `|` and without an input (`journey.selector-not-css`). The browser evaluates it against the
  page as it stands. The queries of the steps on the page are `api`'s, in any query language the `uses` line names, and
  dc evaluates them on the page the browser ends on.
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

This journey uses every step but `type` and `wait for redirect`:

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
- **No login and no signer.** A journey has no `auth` line and no `signed by`. Its session is its own.

The operator gives the browser: a Chromium of its own (`data.collector.browser.chromium.endpoints`), used once and
ended with the session, and the egress proxy it goes out through (`data.collector.browser.chromium.egress-proxy`).
[Logins](../user/logins.md#what-the-operator-provides) lists what a journey needs, and
[Security](../user/security.md#a-journeys-network) says why the browser's network is closed.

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
  [topic](../glossary.md#topic). Without `rawdata.encryption.keys` the run is refused when it starts
  (`journey.not-encrypted`).
- **A journey of the specification.** The name after `from` is a journey of the specification (`auth.not-a-journey`).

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

A run of a specification with a journey starts with the journey.

1. **Before anything is sent**, each URL the browser opens or waits for is filled in: the journey's URL, each
   `go to`, each `wait for url`, and the issuer's authorization endpoint of a login through the journey, before its
   request is pushed. Each origin must be one the operator allows in `data.collector.journey.allowed-origins`, the
   sites and their identity providers separated by commas. An origin that is not listed, or a list that is not set,
   refuses the run (`journey.origin-not-allowed`). A journey that gives a login its session, or types a secret, requires
   an encrypted topic (`journey.not-encrypted`), and the secret of each `type` must be bound to origins.
2. **The session opens** at the journey's URL, and the steps in the browser run one at a time on a thread of the
   journey's own. Each runs under a deadline. The opening of the session has twice the time of an attempt
   (`data.collector.http.request.timeout.seconds`), a `wait for` its bound and the time of an attempt, and every other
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

A [dry run](../glossary.md#dry-run) of a journey is refused, as it would open a browser.

## Where a diagnostic points

A [diagnostic](../glossary.md#diagnostic) gives a line and a column in the text, and an `address` and a `field` in
the model of the specification. For a journey they are:

| What | `address` | `field` |
|---|---|---|
| The journey | its name, `login` | none, `url` for its URL, `browserSteps` for its steps in the browser |
| A step in the browser | `login:browserSteps[0]`, counted from 0 | `target` (a selector), `url` (of a `go to`), `option` (of a `select`), `until` (what a `wait for` waits for) |
| A step on the page | `login#0`, counted from 0, as for a request's steps | none |
| A login from the journey | `auth bank` | `journey`; an origin of it is `auth bank:origins[0]` |

A diagnostic of the reading of the text, such as `syntax.*` and `model.*`, has no address and gives the range of the
text instead.

## Checks on the model

dc checks a journey before it runs, with the checks of [`api`](api.md) as well: `check.no-source` for a URL that starts
with `/` in a specification without a source, and the checks of the steps on the page that a call path from the
journey reaches.

- **`journey.not-start`**: a journey that is not the first function of its specification.
- **`journey.selector-not-css`**: a selector of a step in the browser that is not one query of `css`, without `|` and
  without an input.
- **`journey.secret`**: a URL of a journey, the option of a `select` or the text of a `wait for` that reads a secret, a
  setting or a call: directly, through a parameter, or through the source's URL when it starts with `/`.
- **`journey.no-sessions`**: the fetcher of `fetch with` offers no browser sessions.
- **`journey.url`**, **`journey.redirect`** and **`journey.no-page`**: a journey that a login of the authorization code
  grant goes through and that has a URL, does not end its steps in the browser with `wait for redirect`, or has a step
  on the page other than a call without arguments; or another journey that has no URL, or has a `wait for redirect`.
- **`fetch.unknown`** and **`fetch.options`**: the fetcher of `fetch with` is `http` or one dc does not have, or its
  options are not the fetcher's.
- **`auth.not-a-journey`**: a login from or through a name that is not a journey of the specification.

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
| `journey` | The fetcher of the session, the steps that run in the browser in the order written, then the steps of api that run on the page the browser ends on. | the fetcher, then the steps of the browser, then the steps on the page |  |
<!-- end generated blocks -->

### Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `journey` | `specification`, the functions | `"journey" name [ value ] "{" journey-block "}"` |  | A function that opens a browser session at its URL, runs its steps in the browser one at a time, then runs its steps on the page as it stands. It is the start of its specification, its first function: a run opens one browser, at its start. A journey that a login of the authorization code grant of auth goes through has no URL: its session opens at the issuer's authorization endpoint, the person logs in, and it ends at the issuer's redirect, with no page. |
| `go` | `journey`, the steps of the browser | `"go" "to" value` |  | Opens the URL in the session, and waits until the page has loaded. |
| `type` | `journey`, the steps of the browser | `"type" query "from" "secret" raw` |  | Types the secret into the first element the selector matches in the top document, never in a frame, as a person types it; never a literal, a parameter, a setting or a call. The secret goes only to a page of an origin the operator binds it to (data.collector.credentials.&lt;name>.origins). |
| `click` | `journey`, the steps of the browser | `"click" query` |  | Clicks the first element the selector matches. |
| `select` | `journey`, the steps of the browser | `"select" query "option" value` |  | Chooses the option of the value in the first select element the selector matches. |
| `wait` | `journey`, the steps of the browser | `"wait" "for" ( "url" value \| "text" value \| "redirect" \| query ) "up" "to" duration` |  | Waits until the URL of the page starts with the URL, the page shows the text, or the page has an element the selector matches; or, as the last step in the browser of a journey a login of the authorization code grant goes through, until the browser is sent to the login's redirect URI, which dc catches before it leaves the browser. Past the longest wait the run fails. A person may act meanwhile: approve a login in an app, or type a code. |
<!-- end generated words -->

### Words of api it takes

<!-- generated takes -->
| Word | Of | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|---|
| `fetch` | `api` | `journey`, the fetcher | `"fetch" "with" name "(" [ fetch-option { "," fetch-option } ] ")"` | required; once | The fetcher whose browser session the journey runs in, with its options: one that offers sessions. It is given the journey's URL and its steps, one at a time; the browser follows its own redirects, behind the operator's egress filter. A journey through it has no login and no signer. |
| `call` | `api` | `journey`, the steps on the page | `"call" name "(" [ argument { "," argument } ] ")"` |  | Runs another function, which gives back nothing; each of its parameters is given, read from the document of the step. |
| `items` | `api` | `journey`, the steps on the page | `"items" query "key" query "{" items-block "}"` |  | Splits the response into items, each with its key, and runs the block's steps for each item; the items are published in the order of the source. |
| `each` | `api` | `journey`, the steps on the page | `"each" query "{" each-block "}"` |  | Runs the block's steps for each element of the document, one after the other. |
| `store` | `api` | `journey`, the steps on the page | `"store" ( name \| value ) [ "with" "{" with-block "}" ]` |  | Buffers content under the position of the item it is in: the item itself directly in items, else the response of its function. |
| `process` | `api` | `journey`, the steps on the page | `"process" string [ "yields" name { "," name } ]` |  | Runs a processor of the deployment on the response; the names it yields are seen by the later steps. |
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
| `journey.not-start` | A journey that is not the start of its specification, its first function: a run opens one browser, at its start, and a specification has one journey at most. |
| `journey.selector-not-css` | A selector of a type, a click, a select or a wait for that is not one query of css: the browser evaluates it. |
| `journey.secret` | A URL of a journey, the option of a select or the text of a wait for that reads a secret, a setting or a call, directly, through a parameter or through the source's URL: only a type takes a secret, and only from secret. |
| `journey.no-sessions` | A journey whose fetcher offers no browser sessions. |
| `journey.url` | A journey without a URL that no login of the authorization code grant goes through, or one with a URL that such a login goes through: its session opens at the issuer's authorization endpoint. |
| `journey.redirect` | A wait for redirect that is not the last step in the browser of a journey a login of the authorization code grant goes through, or such a journey whose last step in the browser is not one. |
| `journey.no-page` | A step on the page other than a call without arguments in a journey a login of the authorization code grant goes through: it ends at the issuer's redirect, and has no page. |
| `fetch.unknown` | A fetch with that names http, or a name that is not a fetcher dc has. |
| `fetch.options` | A fetch with whose options its fetcher does not take. |
<!-- end generated codes -->

The codes a run fails with, at its start or while the journey runs:

| Code | What happened |
|---|---|
| `journey.origin-not-allowed` | A URL the journey opens or waits for, or the issuer's authorization endpoint of a login through it, has an origin that `data.collector.journey.allowed-origins` does not list, or the key is not set. |
| `journey.not-encrypted` | The journey gives a login its session or types a secret, and `rawdata.encryption.keys` is not set. |
| `journey.timeout` | A step did not end within its deadline, a `wait for` was not matched within its bound, or a `wait for redirect` caught no redirect within its bound. |
| `journey.no-session` | The steps in the browser ended, and the browser held no cookie for the origins of a login from the journey. |
| `login.expired` | The session of a login from the journey, or the token of a login through it, ended, and the login is never run again in the run. |
