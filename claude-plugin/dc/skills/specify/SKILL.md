---
name: specify
description: >-
  Writes, checks and tries specifications in dc's language (dcl, the files ending .dc) for Data Collector: how to
  collect from a REST or JSON/XML API with paging (feed, items, next, stop when, carry), from OData or OpenAPI
  (a draft from the API document), a web site (crawl, robots, sitemaps, recrawl), a browser login (journey), a
  login by OAuth or requests (auth), a connector such as SharePoint, with queries in jq, xpath, regex or css, secrets
  and settings, and limits per host. Knows the grammar of every feature and where each rule is documented, checks a
  text with dc before it runs, tries one page with a dry run, and explains every diagnostic. Use this whenever the
  user wants to collect data from an API or a web site with dc, write, fix, review, explain or format a specification
  or a .dc file, asks what a word, a uses line, a feature or a diagnostic code means, or gets spec., syntax.,
  check., model., auth., crawl., journey. or connector. diagnostics, even if they never say "specification".
compatibility: dc 4.0 (not yet released); Claude Code
metadata:
  docs: https://dc.descoped.io/docs/language/
---

# Write a specification for dc

A specification is a text of dc's language, written in a `.dc` file. dc checks it before anything is sent, and runs it
as a task: it asks the source, keeps what it gets as *positions* on a *topic*, and goes on where it stopped when a
run is cut short. The language is a *core* and *versioned features* (`api`, `crawl`, `journey`, `auth`, the query
languages `jq`, `xpath`, `regex`, `css`, a connector such as `sharepoint`, a fetcher such as `browser`). A text names
every feature it uses on its `uses` line, and dc refuses a word of a feature the line does not name. The grammar is
exact and small; **write from the documents, never from memory**, because a word that looks right and is not is
refused and a guess is worse than a refusal.

`<plugin>` is the plug-in's folder, `${CLAUDE_PLUGIN_ROOT}`; its documents are in `<plugin>/docs` and its
examples in `<plugin>/assets` (copies of dc's repository: read them, never edit them).

## The shape of a text

This is the whole of `<plugin>/assets/acme/acme-orders.dc`, which collects every order of the made-up Acme API, page by
page (the rest of the language is variations of it):

```dc
specification AcmeOrders "Collect the orders of the Acme API" {
  uses api 1, jq 1
  topic "acme-orders"

  source "https://api.example.com" {
    header accept = "application/json"
  }

  feed orders "/orders?page=${page}" {
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = jq '.nextPage'
  }
}
```

A `specification` has a name and a title; the `uses` line (first, and every feature named there with its version); the
headers (`topic`, `parameter`); then functions, the first of which starts the run. `source` gives the origin every
request goes to and the headers that go with it. A `feed` pages: `start` gives the first value of the paging variable,
`items` cuts each page into entries (a query for the entries, a query for each entry's key, which is its position on
the topic), `store` keeps each entry under a name, and `next` reads the next page's value (a `null` ends the feed).

## Workflow

1. **Find out what is collected, from where, and how it pages.** Ask the user for the source's documentation or one
   sample answer (a URL they can give, or a saved file). Never call a real source with a credential of theirs unless
   they ask. If they have an OpenAPI 3.0/3.1 document or OData `$metadata`, draft first:
   `sh <plugin>/scripts/draft.sh document.yaml` lists the resources; add `--resource <path>` for a draft, then read
   it and complete it ([Drafting from an API document](../../docs/user/drafts.md)).
2. **Choose the mode** from the table below, then read its document before writing a line:
   [references/composing.md](references/composing.md) has the decisions, the questions to ask and the example to start
   from for each.
3. **Write the text** in a file the user keeps (`specs/<name>.dc`), starting from the nearest example of
   `<plugin>/assets` and the grammar of the feature's document. Names of the made-up Acme (`example.com`) go only in
   examples; the user's real hosts go in the user's text.
4. **Check it with dc**, with no source asked and nothing stored, and fix every diagnostic from its code: its
   message says what was expected, and the feature's document lists the code under *Codes*:
   ```sh
   sh <plugin>/scripts/check.sh specs/orders.dc            # in the image, no server needed
   sh <plugin>/scripts/dc-api.sh dc validate specs/orders.dc    # against the server dc:start started
   ```
5. **Try one page** before running it: `POST /specifications/dry-run` takes a saved answer and shows the requests,
   the entries, the keys and the next page that the text makes of it, sending nothing
   ([Try one page](../../docs/user/rest-api.md#try-one-page), [A dry run of one page](../../docs/language/api.md#a-dry-run-of-one-page)).
   Use it to get the queries right.
6. **Run it** with `dc:run`, on a small `limit` first.

## Which feature, which document

| The user wants to collect | Names on the `uses` line | Read first | Start from |
|---|---|---|---|
| a JSON or XML API, paged or not | `api`, a query language (`jq` for JSON, `xpath` for XML and HTML, `regex` for text, `css` for HTML) | [language/api.md](../../docs/language/api.md), [user/specifications.md](../../docs/user/specifications.md) | `assets/acme/acme-orders.dc` |
| an API that gives only what changed | `api`, `jq` | api.md (`carry`, `restart when status`) | `assets/acme/acme-order-changes.dc` |
| each entry's details, from another request | `api`, `jq` | api.md (`call`, a function with parameters) | `assets/acme/acme-orders-customers.dc` |
| a web site, page by page | `api`, `crawl`, `css` or `xpath` | [language/crawl.md](../../docs/language/crawl.md), [user/crawling.md](../../docs/user/crawling.md) | `assets/acme/acme-site-crawl.dc`, `acme-site-recrawl.dc` |
| a site that needs JavaScript | add `browser` and `fetch with browser(...)` | [extensions/browser.md](../../docs/extensions/browser.md) | `assets/examples/crawl.dc` |
| a source behind a login | `auth` and the request words of `api` | [language/auth.md](../../docs/language/auth.md), [user/logins.md](../../docs/user/logins.md) | `assets/acme/acme-orders-oauth.dc` |
| a login a person must do in a browser, or a job to start and wait for | `journey` (and `auth`) | [language/journey.md](../../docs/language/journey.md), [user/journeys.md](../../docs/user/journeys.md) | `assets/acme/acme-export-journey.dc`, `assets/examples/journey.dc` |
| a source with a quota or that blocks | `api` `limits` block | [user/limits.md](../../docs/user/limits.md) | `assets/acme/acme-orders-limits.dc`, `acme-reports.dc` |
| a source dc has a connector for | the connector (`sharepoint`) and `api`, `auth` | [extensions/sharepoint.md](../../docs/extensions/sharepoint.md), [user/connectors.md](../../docs/user/connectors.md) | the page's example |
| the basics of the language | | [language/core.md](../../docs/language/core.md): lexical rules, values, `uses`, formatting | |

[language/README.md](../../docs/language/README.md) explains how the language is split and versioned. Each feature's
document has the same order: *An example*, *Grammar* (every production), the rules, *Blocks and words* (a table
written from the code, one row for every word) and *Codes* (every diagnostic). To find a word, search the *Grammar*
and the table; to explain a diagnostic, search its code in the *Codes* table.

## Rules that save a failed check

These come from the documents; each is stated, with its code, in the document named.

- The `uses` line is the first line of the body and names **every** feature a word or query needs: `api` always; `jq`
  for a query in jq; `auth` for a login or a function that names one; a login by requests needs `api` too
  (`spec.not-in-uses`, [core.md](../../docs/language/core.md#the-uses-line-and-conformance)). Versions: `api 1`.
- A value is a string with `${name}` placeholders, a whole number, `true`, `false`, `setting '...'`, `secret '...'`,
  or a call `provider.function(...)`. There is no expression language and nothing in a text runs code: only the query
  languages and the functions a deployment installs ([Values](../../docs/language/core.md#values)).
- **A secret is only ever `secret 'name'`.** Never write a password, token or key into a text; dc reads it with its
  secrets client into guarded memory and sends it only to the origins the operator bound that secret to
  (`data.collector.credentials.<name>.origins`). A run is refused when a secret is bound to no origin. The text's own
  host names are what the operator binds ([Where credentials go](../../docs/language/api.md#where-credentials-go),
  [Security](../../docs/user/security.md)).
- `setting '...'` reads dc's configuration (`data.collector.settings.<name>`); use it for what differs between
  deployments (a tenant, a base URL), `parameter` for what a task gives (`PUT /tasks?name=value`).
- A key is the position of an entry on the topic: it must be unique and stable for the entry, because a resumed run
  skips by position. Use the source's own id.
- A feed ends when `next` reads `null`, `stop when` holds, or the task's `limit` is reached. `carry` keeps a value
  from the end of one pass for the start of the next, so a later run collects only what changed.
- dc follows redirects itself, one hop at a time, and sends a credential only to an origin it is bound to; a redirect
  to another origin is stored by its origin alone ([Redirects](../../docs/language/api.md#redirects)).
- dc never reaches loopback, private, link-local or metadata addresses for a host the text does not write
  (`data.collector.http.allowed-addresses` is the operator's way to allow one). Testing against `localhost` needs the
  operator's setting, or a stand-in mapped as in `<plugin>/assets/compose.acme.yaml` (`data.collector.http.host-mapping`).

## Formatting and style

dc has one layout for a text (two spaces, one statement a line, the order the grammar gives): the server formats with it
and a text that reads back to the same model prints back to the same layout. Follow
[core.md, Formatting](../../docs/language/core.md#formatting); a comment starts with `//` and runs to the end of the line, and the formatter keeps it.
Name the specification for what it collects (`AcmeOrders`), the topic for the data (`acme-orders`), and give the title
as a sentence a colleague understands.

## When the check refuses a text

Read the diagnostic's `code`, `line` and `column`; the message says what was expected. Fix the first, then check
again: after a mistake the parser goes on, but later diagnostics may follow from the first. The *Codes* table of the
feature's document says what each means. Do not weaken a text to get past a check (drop a `stop when`, widen an
`accept`) without saying so. If a word seems missing, it may belong to a feature that is not on the `uses` line, or to a
later minor than the line names (`spec.later-word`). The server tells which features and versions it has:
`dc-api.sh dc get /language` (the document of one feature: `/language/<feature>/<version>`).
