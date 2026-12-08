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

`journey` is the feature of a path through a web site in a browser, step by step, as a person walks it: logged in,
perhaps with the person there to approve the login in an app. A journey is a function that opens a browser session at
its URL, runs its steps in the browser one at a time (`go to`, `type`, `click`, `select`, `wait for`), then runs
[`api`](api.md)'s steps on the page the browser ends on. `api` calls, `crawl` explores, `journey` walks a path.

`journey` builds on `api`: the source, its headers and its `limits` are `api`'s, and the block of a journey takes
`api`'s `fetch with`, the fetcher of the browser session, and `api`'s steps (`call`, `items`, `each`, `store`,
`process`), which stay `api`'s, so a text with a journey names `api` too (`uses api 1, journey 1`). Its selectors are
queries of [`css`](css.md), which the browser evaluates (`css 1` on the `uses` line). [`auth`](auth.md) adds a login
from a journey, `auth name from journey`, whose session is the cookies the journey's browser holds when its steps in
the browser end, and a login of the authorization code grant through a journey, in whose browser a person logs in at
the issuer.

dc runs a journey ([A run](#a-run)) and types its secrets, which stay off the Java heap on their way to the browser
([Secrets](#secrets)). A dry run refuses a journey.

- [An example](#an-example)
- [Grammar](#grammar)
- [The rules of a text](#the-rules-of-a-text)
- [The model](#the-model)
- [The steps in the browser](#the-steps-in-the-browser)
- [A login from a journey](#a-login-from-a-journey)
- [A login through a journey](#a-login-through-a-journey)
- [Secrets](#secrets)
- [The session of a fetcher](#the-session-of-a-fetcher)
- [A run](#a-run)
- [Checks on the model](#checks-on-the-model)
- [Blocks and words](#blocks-and-words)
- [Codes](#codes)

## An example

A bank's website: the person's national identity number is typed from the vault, the person approves the login in
the BankID app, the accounts on the page the browser ends on are stored, and the transactions of each account are read
from the bank's API with the session the login ended with.

```
specification BANK "Balances" {
  uses api 1, journey 1, auth 1, css 1, jq 1, browser 1
  topic "bank-${run}"
  parameter run = "2026-12-08"

  source "https://www.example-bank.no"
  auth bank from login

  journey login "/logg-inn" {
    fetch with browser()
    type css '#ssn' from secret 'bank.ssn'
    click css 'button[type=submit]'
    wait for url "/oversikt" up to 2m // the person approves in the BankID app
    items css '.account' key css '.number' {
      store item
    }
    call transactions()
  }

  get transactions "/api/konto/transaksjoner" {
    auth bank
    items jq '.[]' key jq '.id' {
      store item
    }
  }
}
```

The journey is the first function, where the run starts. Its steps in the browser run first; then its `items` read
the accounts from the rendered page, and each account calls `transactions`, whose requests send the session of
`auth bank`: the journey's cookies for the source's origin.

## Grammar

In the notation of [the core's grammar](core.md#grammar). `journey` adds a journey to the `function` of
[`api`](api.md#grammar):

```
function     = journey ;
journey      = "journey" name [ value ] "{" fetch { journey-step } { step } "}" ;
journey-step = "go" "to" value
             | "type" query "from" "secret" raw
             | "click" query
             | "select" query "option" value
             | "wait" "for" ( "url" value | "text" value | "redirect" | query ) "up" "to" duration ;
```

`fetch` is [`api`'s](api.md#grammar) `fetch with` line, and `step` and `query` are `api`'s. `value`, `raw` and
`duration` are the core's. [`auth`](auth.md#grammar) adds `login = "auth" name "from" name [ "{" { "for" value } "}" ]`,
and `grant authorization code through name` in an `oauth` login. A journey has no URL only when a login of the
authorization code grant goes through it, and only such a journey has `wait for redirect`
([A login through a journey](#a-login-through-a-journey)).

## The rules of a text

The order of the grammar is a rule: `fetch with` first, then the steps in the browser in the order they run, then the
steps on the page (`syntax.out-of-order`, read all the same).

**What a block must have, and what stands once.** A journey has its `fetch with`, once (`syntax.missing`,
`syntax.repeated`); its steps repeat. The [table of words](#words) says it for each word.

**A journey is the start of its specification** (`journey.not-start`): its first function, where a run starts. A run
opens one browser, at its start, and closes it once the page and the cookies are read, before the journey's steps on
the page; a specification has one journey at most. A journey takes no parameters; the specification's parameters fill its values, and the functions it
calls run after its steps in the browser, with the session of a login from it.

**One rule for `/`.** Every URL of a journey that starts with `/` (its URL, a `go to`, a `wait for url`) is the
source's URL followed by it, as a URL of `api` is. A specification without a source has no such value
(`check.no-source`).

**Only a secret is typed.** A `type` takes `from secret '...'` and nothing else: never a literal, a parameter, a
setting or a call (`syntax.expected`). No other value of a journey reads a secret, a setting or a call
(`journey.secret`): its URLs, the option of a `select` and the text of a `wait for` are not secret, and go where
the browser takes them.

**A selector is css.** The selector of a `type`, a `click`, a `select` and a `wait for` is one query of `css`, without
`|` or `input` (`journey.selector-not-css`), which the browser evaluates against the page as it stands. The queries of
the steps on the page are `api`'s, of any language the `uses` line names, and dc evaluates them on the rendered page.

**A wait has a bound.** `up to` is a duration (`15s`, `2m`, `1h`); one of zero, or one too long for dc, is
`model.out-of-range`.

**Conformance.** A word of `journey` needs `journey` on the `uses` line (`spec.not-in-uses`, at the first such word),
and a journey needs `api` too. The fetcher of `fetch with` is a feature of its own, named on the `uses` line; a
fetcher that offers no sessions is `journey.no-sessions`.

## The model

A journey is a `Journey` of `io.descoped.dc.api.model`, a `Function` beside `Request`, `Feed` and `Crawl`:

| Record | Holds |
|---|---|
| `Journey` | `id`; `url`, the URL the session opens first, or `null` for a journey a login of the authorization code grant goes through; `fetch`, the fetcher of the session (a `Fetch` of `api`); `browserSteps`, the steps in the browser, in order; `steps`, `api`'s steps on the page, in order |
| `JourneyStep` | sealed: `GoTo` (`url`), `TypeSecret` (`target`, a query; `secret`, a `Secret` by its name), `Click` (`target`), `SelectOption` (`target`; `option`, a value), `WaitFor` (`until`; `upTo`, a duration longer than zero) |
| `WaitFor.Until` | sealed: `WaitFor.Url` (`url`, the start of the URL of the page), `WaitFor.Text` (`text`), `WaitFor.Element` (`selector`, a query), `WaitFor.Redirect` (the issuer's redirect of the login through the journey) |
| `JourneyLogin` | a `Login` of [`auth`](auth.md): `id`; `journey`, the id of the journey; `origins`, those beside the source's |

The source map gives each line its place: a journey's `fetch with` line is its `.part("fetch")`, each option under it
as a request's; each step in the browser `.part("browserSteps").index(i)` (`login:browserSteps[1]`), with its URL
`.part("url")`, its selector `.part("target")` (a `wait for`'s `.part("until")`), the option of a `select`
`.part("option")`, the secret of a `type` `.part("secret")` and the bound of a `wait for` `.part("upTo")` under it; its
steps on the page are under the journey as a request's are (`login[0]`). A login from a journey is at
`StepAddress.login(id)`, its journey `.part("journey")` and each origin `.part("origins").index(i)`.

## The steps in the browser

| Step | What the browser does |
|---|---|
| `go to value` | Opens the URL in the session, and waits until the page has loaded. |
| `type query from secret 'name'` | Types the secret into the first element the selector matches, as a person types it. |
| `click query` | Clicks the first element the selector matches. |
| `select query option value` | Chooses the option of the value in the first `select` element the selector matches. |
| `wait for url value up to d` | Waits until the URL of the page starts with the URL. |
| `wait for text value up to d` | Waits until the page shows the text. |
| `wait for query up to d` | Waits until the page has an element the selector matches. |
| `wait for redirect up to d` | Waits until the issuer sends the browser to the redirect of the login through the journey, which the session catches before it leaves the browser; the last step in the browser of such a journey, and of no other. |

The steps run one at a time, in the order written, each under dc's deadline. A selector that matches nothing fails the
step, and the run. Past the bound of a `wait for` the run fails (`journey.timeout`). dc never automates an approval (a
BankID, a one-time code, a CAPTCHA): it waits for the person, at most the bound. In a journey the browser follows its
own redirects (a bank's login, BankID, OpenID Connect and SAML go through many), not hop by hop by dc as in a crawl.
It still reaches no loopback, private or metadata address: dc checks every URL the journey opens, and the browser runs
behind the operator's egress filter, which refuses those addresses and allows only listed hosts; without one, no session
opens.

## A login from a journey

`auth bank from login` is a login of [`auth`](auth.md) whose session is the journey's: when the journey's steps in the
browser end, dc reads the cookies of the browser for the origin of the source's URL and the origins the login lists
with `for`, once, and keeps them as a login by requests keeps the cookies of its own answers (`LoginCookies`): in
memory for the run, never stored, never logged, and sent only where both a cookie's own rules and the login's origins
allow. A request or a feed names the login with `auth bank`, as any other.

```
  auth bank from login {
    for "https://api.example-bank.no"
  }
```

A journey that ends its steps in the browser with no cookie of the login's origins fails at once
(`journey.no-session`). A journey's session is not renewed in a run: when it ends (a cookie of it ends, or a request that sends it is
answered `401`) the request fails with `login.expired`, and so does the run; a later run, with the person, runs the
journey again and resumes from the pages committed before. A login that needed a person is never run again without
one. Its run requires an encrypted topic: what its session reads is stored encrypted, or not at all
(`journey.not-encrypted`, when the run starts, without `rawdata.encryption.key` and `rawdata.encryption.salt`). A login names a
journey of the specification (`auth.not-a-journey`).

## A login through a journey

A login of the authorization code grant of [`auth`](auth.md#the-authorization-code-grant),
`grant authorization code through login`, is a person's login at the issuer in the journey's browser:

- **The journey has no URL** (`journey login {`): its session opens at the issuer's `authorization_endpoint`, with the
  `client_id` and the `request_uri` of the request the login pushed, and nothing else of the request. A journey with a
  URL that such a login goes through, or one without a URL that none goes through, is `journey.url`. One login goes
  through a journey, and no login is from it (`auth.journey-taken`).
- **It ends with `wait for redirect up to d`**, its last step in the browser, after the steps that help the person
  along (a `click` that picks BankID, say). The session catches the navigation to the login's redirect URI whose query
  holds the request's state, before the request leaves the browser: the code in it never reaches the redirect URI, and
  dc serves nothing there. A redirect with another state is not caught, and the wait ends past its bound
  (`journey.timeout`). A `wait for redirect` elsewhere, or such a journey that does not end with one, is
  `journey.redirect`.
- **It has no page.** The redirect is caught and the browser is closed: the session gives no page and no cookies, and
  the steps on the page are calls without arguments (`journey.no-page`), which run with the login's token.
- **What a run requires.** The origin of the issuer's authorization endpoint is one the operator allows
  (`data.collector.journey.allowed-origins`), checked before the login's request is pushed, and the topic is encrypted (`journey.not-encrypted`), as for a login from
  a journey. A person's login is never run again in the run: a refresh token the issuer gave renews it, in memory, or
  the run ends with `login.expired` when the token ends.

## Secrets

- A value typed is always `from secret '...'`: a secret of the worker's secrets provider, read into guarded memory, and
  given to the fetcher's session as a `SecretInput`, which hands its bytes, and a workspace of guarded memory to build
  what it sends in, over inside a callback, never as a `String`. The secret is bound to origins as every
  `secret '...'` is (`data.collector.credentials.<name>.origins`); one bound to none refuses the run before anything is
  sent. A run with a `type` requires an encrypted topic (`journey.not-encrypted`).
- The secret goes only to a page of an origin the operator binds it to: before it types, the session focuses the field
  and checks the origin of the top document against the secret's origins, and types nothing when it is not one. Only
  a field of the top document is typed into: the selector is not looked for in a frame, of the same origin or another,
  so a login form in a frame cannot be typed into (the step fails, as for a selector that matches nothing); a journey
  goes to the frame's own URL instead.
- After it typed, the session checks that the document, its origin and the focused field are still the ones it
  checked, and the step fails, and with it the run, when one is not. That check finds out and does not prevent: a page
  that moves the focus or opens another document between the check and the typing has had the secret by then
  ([A typed secret](../architecture.md#a-typed-secret)).
- The fetcher `browser` types it over a connection of its own to the browser, whose one message that carries the
  secret is built in guarded memory and written from there; no copy of it is made on the Java heap
  ([A typed secret](../architecture.md#a-typed-secret)).
- What was typed is never read back: once a step has typed into a page, the session gives neither that page nor the
  cookies until the browser is on another document (a script of the page may have copied the secret into it), even
  when a `wait for` on it matched. A journey that types ends on another page, as a login does when its form is sent;
  one that reads the page it typed into fails.
- Nothing of a login is recorded: no screenshot, no page dump and no traffic of the browser in a log, a message or a
  manifest; what is stored is what the steps on the page store.

## The session of a fetcher

A journey runs in the browser session of a fetcher plug-in ([The SDK](../sdk.md)): a `FetcherProvider` whose
`sessions()` is `true` opens one for a run with `Fetcher.session(SessionRequest)`, at the journey's URL with the
options of `fetch with`. The `Session` (`io.descoped.dc.api.fetch`) takes the steps one at a time, with JDK types only:
`go(URI)`, `type(selector, SecretInput)`, `click(selector)`, `select(selector, value)`,
`waitFor(SessionWait, Duration)`, `waitForRedirect(Duration)` (the redirect of a login, which a session opened with a
`SessionRedirect` catches), `page()` (the rendered page as a `Fetched`), `cookies(origins)` (as `HttpCookie`s) and
`close()`. dc gives it the steps from one thread, the same for each, and closes the session once the page and the
cookies are read, or the journey failed, however it ended.

The fetcher `browser` opens it with `engine = 'chromium'`, in a Chromium of its own that is used once and goes out
only through the operator's egress proxy, and it asks the browser for nothing that would report what a page does with
what was typed ([A journey's session](../architecture.md#a-journeys-session-in-chromium)).
`JourneyRunTest` runs journeys through it against the scripted Chromium of the tests (`ScriptedChromium`).

## A run

A run of a specification with a journey starts with the journey
([A journey's run](../architecture.md#a-journeys-run)):

1. Before anything is sent, each URL the browser opens (the journey's, each `go to`, the issuer's authorization
   endpoint of a login through the journey, before its request is pushed) or waits for (`wait for url`) is
   filled in, and its origin must be one the operator allows (`data.collector.journey.allowed-origins`, the sites and
   their identity providers): one that is not, or a list that is not set, refuses the run
   (`journey.origin-not-allowed`). A journey that gives a login its session, or types a secret, requires an encrypted
   topic (`journey.not-encrypted`), and the secret of each `type` must be bound to origins.
2. The fetcher opens the session at the journey's URL, and the steps in the browser run one at a time, each under dc's
   deadline: a `wait for` its bound and the time of an attempt (`data.collector.http.request.timeout.seconds`), any
   other step the time of an attempt, the opening twice that. A step past its deadline, or a `wait for` the page did
   not match within its bound, fails the run with `journey.timeout`; any other failure of a step fails it too.
3. The page the browser ends on is read, then the cookies of each login from the journey, and the session is closed.
   A login the browser holds no cookie for, of its origins, fails the run there (`journey.no-session`), before anything
   reads the source: the person did not log in, or the steps end before the login does.
4. The journey's steps on the page run on that page as a request function's steps run on its response: its `items`
   store their items, and its calls run, with the session of a login from it.

A dry run of a journey is refused: it would open a browser.

## Checks on the model

dc checks a journey before it runs, with the checks of [`api`](api.md#checks-on-the-model) (`check.no-source` on each
URL that starts with `/`, and the checks of its steps on the page, which a call path from the journey reaches).

- **`journey.not-start`**: a journey that is not the start of its specification, its first function.
- **`journey.selector-not-css`**: a selector of a step in the browser that is not one query of `css`, without `|` or
  `input`.
- **`journey.secret`**: a URL of a journey, the option of a `select` or the text of a `wait for` that reads a secret, a
  setting or a call, directly, through a parameter, or, when it starts with `/`, through the source's URL.
- **`journey.no-sessions`**: the fetcher of `fetch with` offers no browser sessions.
- **`journey.url`**, **`journey.redirect`** and **`journey.no-page`**: a journey a login of the authorization code
  grant goes through that has a URL, does not end its steps in the browser with one `wait for redirect`, or has a step
  on the page that is not a call without arguments; or another journey without a URL, or with a `wait for redirect`.
- **`fetch.unknown`** and **`fetch.options`**: the fetcher of `fetch with` is `http` or one dc does not have, or its
  options are not the fetcher's.
- **`auth.not-a-journey`**: a login from or through a name that is not a journey of the specification.
- **`model.out-of-range`**: the bound of a `wait for` of zero, or too long, when the text is read.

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
