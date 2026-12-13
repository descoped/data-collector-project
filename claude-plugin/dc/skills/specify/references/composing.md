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
4. **How it pages** ([Ways to page](../../../docs/user/specifications.md#ways-to-page)): a next page's number or link
   in the answer (`next`), an offset (`next ... + 100`), or the end by a condition (`stop when`).
5. **What a later run does** ([Carried values](../../../docs/user/specifications.md#carried-values-for-the-next-pass)):
   `carry` a time or a value from the end of the pass so the next pass starts from it, or nothing: then every run asks
   again and stores only the positions the topic lacks.
6. **What the source may refuse** (`accept` for statuses that are an answer, `retry while` for ones to try again,
   `limits` for caps, budgets and blocks): [user/limits.md](../../../docs/user/limits.md).

## An API (feed, items, call)

Start from `assets/acme/acme-orders.dc`. Add: a request for each entry's details with `call` to a second function with
a parameter (`acme-orders-customers.dc`); the changes since the last run (`acme-order-changes.dc`, `carry`).
Read in [language/api.md](../../../docs/language/api.md): *How a specification runs*, *Values of a run*, *Positions and the
content stream*. Try one page with a dry run before a run: it is where a wrong query is found cheaply.

## A web site (crawl)

Ask: the start URLs; what is in scope (hosts, paths) and what is not; how deep; whether the site has sitemaps; whether
pages are made by scripts (then the browser fetcher); whether the site is the user's own (robots.txt is obeyed
unless the operator lists the host in `data.collector.crawl.robots-override-hosts`). A crawl is not an API: it stores
each URL once, in the frontier's order, and a recrawl stores only what changed (`previous`).
[user/crawling.md](../../../docs/user/crawling.md) is the guide; [language/crawl.md](../../../docs/language/crawl.md) has the
words and the checks (`Checks before a run`: use them). `assets/acme/acme-site-crawl.dc` and `acme-site-recrawl.dc`.

## A login

Pick by what the source gives ([user/logins.md, Pick your login](../../../docs/user/logins.md#pick-your-login)):
requests (a token endpoint dc posts to), `oauth` (client credentials, JWT bearer, refresh token, authorization code in a
browser), or a journey. The client's secret is `secret 'name'`, bound by the operator to the issuer
(`data.collector.credentials.<name>.issuers`) and to the origins it may go to (`...origins`): say so to the user, because a
run without that binding is refused with a clear message. `assets/acme/acme-orders-oauth.dc` runs against the stand-in's
issuer, with the secret `acme-client-secret` that the setup `acme` mounts.

## A journey

A journey runs steps in a real browser (a login a person needs) or by requests in order (start a job, wait for it,
fetch its file). It needs the operator's allowed origins (`data.collector.journey.allowed-origins`) and, when it gives a
login its session, an encrypted topic. `assets/acme/acme-export-journey.dc` is a journey by requests that runs on the
stand-in; `assets/examples/journey.dc` is a browser journey, which needs the Chromium of
`examples/compose/journey` in dc's repository. [user/journeys.md](../../../docs/user/journeys.md).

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
