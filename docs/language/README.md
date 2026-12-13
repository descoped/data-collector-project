---
title: "The specification language"
description: "How the language is made of a core and versioned features, and its documents for people and tools."
order: 0
---

# The specification language

This document is the home page of dc's specification language. It tells how the language is made of a small core
and versioned features, how those are governed, what each document of the language holds, and what the JSON
documents for tools contain. It is for people who write [specifications](../glossary.md#specification) and for those
who build tools that read them, such as an editor or a language server.

[Writing specifications](../user/specifications.md) shows how to write one, step by step. The documents listed here
are the reference: they give the rules of every word.

## The core and the features

Every text is the core, which gives the file, statements and blocks, values, parameters, the topic and the `uses`
line. Everything else belongs to a [feature](../glossary.md#feature) with a name and a version. A text names the
features it uses on its [`uses` line](../glossary.md#uses-line), as in `uses api 1, jq 1`. Each feature has a
document for people, listed below, and a JSON document for tools, written from the tables the parser reads.

| Feature | Version | What it is | For tools |
|---|---|---|---|
| [core](core.md) | 1 | What every text is: the characters and tokens, the file, statements and blocks, values, parameters, the topic, the `uses` line, conformance, mistakes and the layout | [`core-1.json`](core-1.json) |
| [api](api.md) | 1 | Collecting from an API: the source, requests and feeds, the steps that split a response into items and store them, the terms of a query, the checks, the content stream | [`api-1.json`](api-1.json) |
| [crawl](crawl.md) | 1 | Crawling a web site: a function that starts at a URL and the sitemaps it names, follows the links of its pages to a depth, keeps to a declared scope, obeys `robots.txt` and a page's directives, and stores the kinds of document it keeps. Builds on `api` | [`crawl-1.json`](crawl-1.json) |
| [journey](journey.md) | 1 | What prepares what `api` reads: steps in a browser (a session opened at a URL through a fetcher that offers sessions, which goes to pages, types a secret, clicks, selects and waits), or requests sent one after the other, each reading values from its answer (a journey by requests); then `api`'s steps on the page or the answer it ends on. Builds on `api` | [`journey-1.json`](journey-1.json) |
| [auth](auth.md) | 1 | Logins: by requests the text writes, `oauth`, a standard OAuth 2.0 login (the client credentials, JWT bearer, refresh token and authorization code grants), or the session a journey ends with (`auth name from journey`); the `auth` line of a request, a feed, a crawl, a journey's request and a login's request. Builds on `api`, `crawl` and `journey` | [`auth-1.json`](auth-1.json) |
| [jq](jq.md) | 1 | Queries in jq, on JSON | [`jq-1.json`](jq-1.json) |
| [xpath](xpath.md) | 1 | Queries in XPath, on XML | [`xpath-1.json`](xpath-1.json) |
| [regex](regex.md) | 1 | Regular expressions, on the text of the query before | [`regex-1.json`](regex-1.json) |
| a provider of functions | its own | The functions a deployment adds, called as `name.function(...)` ([core](core.md#functions-of-a-deployment)) | from the server, `GET /language/<name>/<version>` |
| a provider of signers | its own | The signers a deployment adds, named as `signed by name.signer(...)` ([api](api.md#signers)) | from the server, `GET /language/<name>/<version>` |
| a fetcher | its own | A way to fetch a request that a deployment adds, named as `fetch with name(...)` ([api](api.md#fetchers)) | from the server, `GET /language/<name>/<version>` |
| a connector | its own | The words of one product's API that a deployment adds: a function `name id { ... }` whose lines are words of its own ([Connectors](#connectors)). Builds on `api`, and on `auth` when its block takes `auth`'s login line or a word of it names a login | from the server, `GET /language/<name>/<version>` |

A plug-in that adds a feature keeps the feature's documents in its own module, in its `docs` folder, written from its
own tables as dc's are: its reference, its JSON document, and its TextMate grammar, `<name>.tmLanguage.json`, which an
editor or a highlighter adds beside `dc.tmLanguage.json` to colour what the plug-in adds. The references of the
plug-ins of this repository, among them `css`, `browser` and `sharepoint`, are the section
[Extension languages](../extensions/README.md).

`core`, `api`, `crawl`, `journey`, `auth`, `jq`, `xpath` and `regex` are built into dc. `css` is a
[plug-in](../glossary.md#plug-in) that the server image ships, and so are the fetcher `browser 1` and the
connector `sharepoint 1`. A deployment adds
more features as plug-ins ([Plug-ins](../developer/plugins.md)). `GET /language` on a server lists every feature it
has ([The language](../user/rest-api.md#the-language)).

## How the language is governed

The language is governed as a set of specifications, as a standard is. These rules hold for every feature.

### The core and the domains

The core knows no HTTP, no feed and no query language. Every other word belongs to a feature. `api`, `crawl` and
`journey` are the three [collection modes](../glossary.md#collection-mode), which differ in how a run decides its
next request: `api` reads (the text writes each request and how it pages), `crawl` discovers (dc follows the links and
sitemaps of a web site within a scope) and `journey` prepares (steps in a browser, or requests, one after the other,
before `api`'s steps read the page or the answer they end on). `auth` is logging in, which is not a mode: it says how
a request is allowed, not how it is chosen. Each query language is a feature of its own, and so is each provider of
functions, of signers or of a fetcher that a deployment adds, and so is each connector, which reads one product in
its own words. A crawl is never part of `api`. `crawl` builds on `api`, whose source, headers and limits it uses, and
has words of its own.

### Every word has one owner

No feature redefines a word of the core or of another feature. One thing has one way to be said, with no second word
for it and no alias. dc refuses a plug-in whose name is a word of the language or the name of a built-in feature
([The uses line and conformance](core.md#the-uses-line-and-conformance)). One owner holds across the core, the
built-in features and the name of every feature, a connector's too.

A connector's other words are the one exception: they stand in its own blocks alone, where no other feature's word
stands but those it takes, so they are scoped to them. There a word of the connector is its own even when another
feature has the same word, or keeps it for later, and two connectors may each have one. Outside its blocks a
connector's word means nothing.

### Words a feature takes

A feature may build on another and let its own blocks take words of that one, as they are. The words stay their
owner's. A text that writes such a word names the owner on its `uses` line too.

`auth` builds on `api`, `crawl` and `journey`. The block of a login by requests takes `api`'s request words (`get`,
`post`, `header`, `body`, `next` and the others), so a text with a login by requests names both, as in
`uses api 1, auth 1`. A text that does not is refused at the first such word (`spec.not-in-uses`). A taken word means
in the block that takes it what it means in its owner's block, and a new version of the owner reaches it there too. A
feature's document lists the words it takes, each where it stands, and its JSON document has them as `buildsOn` and
`takes`.

### Versions

A version is a major and a minor, and `1` is `1.0`. A minor version only adds: new words, new lines and new codes.
A text written for `api 1.0` therefore reads on a server with `api 1.3`. A major version may change or remove what
the one before it had, and what it removes is gone, never kept as an alias.

A server has one version of each feature. It reads a text written for the same major and the same or an earlier
minor, and refuses any other ([The uses line and conformance](core.md#the-uses-line-and-conformance)). What a
feature says changes only with a new version of it: a new minor when it only adds, and a new major when it changes
or removes.

Each word says the minor of its feature it came in. A word of the first version says nothing, and its JSON document
has no `since`; a word that `api 1.3` adds has `since` 3. A text that names `api 1.1` and writes a word of `api 1.3`
is refused at the word (`spec.later-word`): it is not written for the version it names, and a server with only
`api 1.1` would not read it. The text names the version it is written for, `uses api 1.3`.

Not finished: dc is not released yet. Until it is, no text has been written against a published version, so the
built-in features (`core 1`, `api 1`, `crawl 1`, `journey 1`, `auth 1`, `jq 1`, `xpath 1` and `regex 1`) and the
features of this repository's plug-ins (`css 1`, `browser 1` and `sharepoint 1`) stay at their first version and
change in place. Each change comes with its documents. From the first release on, the rules above hold without
exception.

### Connectors

A connector is a feature a plug-in brings to read one product's API in that product's words. Its name is the word of
its function, which stands where the other functions do, and the lines of its block are words of its own. The server
image ships the connector `sharepoint 1`, which reads SharePoint Online through Microsoft Graph
([sharepoint 1](../../plugins/connector-sharepoint/docs/sharepoint.md)).
[Collecting with a connector](../user/connectors.md) shows how an operator runs one.

```dc
specification SHAREPOINT "The sites of a tenant" {
  uses api 1, auth 1, sharepoint 1
  topic "sharepoint-${tenant}"
  parameter tenant = "00000000-0000-0000-0000-000000000000"

  source "https://graph.microsoft.com/v1.0"

  auth graph oauth {
    issuer "https://login.microsoftonline.com/${tenant}/v2.0"
    client id setting 'entra.clientId'
    client secret "sharepoint-client-secret"
    grant client credentials
    scope "https://graph.microsoft.com/.default"
  }

  auth rest oauth {
    issuer "https://login.microsoftonline.com/${tenant}/v2.0"
    client id setting 'entra.clientId'
    client certificate "sharepoint-certificate"
    audience token endpoint
    grant client credentials
    scope "https://contoso.sharepoint.com/.default"
    for "https://contoso.sharepoint.com"
  }

  sharepoint contoso {
    auth graph
    sites all except personal
    drives all
    files up to 100 MB
    site-permissions sites with auth rest
  }
}
```

Here `sharepoint` is the connector's function word and `contoso` the function's id. `sites`, `drives`, `files` and
`site-permissions` are the connector's own words, in its own block. The block takes the `auth` line of `auth`, so the
uses line names `auth` too. A word of a connector may also name another login, in a slot of the kind `login` of
`auth`: `site-permissions sites with auth rest` reads the role assignments of the sites with the login `rest`, and
everything else goes with `graph`, the block's own login. A login beside the block's own goes only to the origins it
lists with `for`, never to the source's, so it lists at least one. A connector whose block takes the `auth` line, or
with such a slot, builds on `auth`.

A text that does not name the connector on its uses line reads as if the server did not have it: its name is no word
there, and a line that starts with it is refused (`spec.not-in-uses`). A text that names a connector the server does
not have is refused at the uses line when dc checks it, and its function is refused at its first line
(`spec.unknown-feature`). A version of it the server does not read is refused at the uses line
(`spec.unknown-version`).

One grammar reads every connector by the connector's tables, so a connector brings no code that parses. Its words are
held to rules, most of which let that grammar read them by the next token alone:

- A word is followed by keywords, signs (`=`, `(` or `)`) and slots. A slot is of the kind `name`, `data-name`,
  `string`, `number`, `duration`, `value` or `login`, and has a name.
- An option starts with a keyword or a sign. A choice has two alternatives at least, each starts with a keyword, and
  at most one starts with a slot or with a repeat that starts with a slot instead. A repeat starts with a keyword or a
  slot, holds only keywords, signs and slots, one slot at least, and is separated by `,`.
- The block a word opens is its last part, and is one of the connector's own blocks, never its function's. No block
  opens itself again through the blocks it opens.
- A block holds words, never entries. A connector keeps no word for later, and takes no word of another feature but
  `auth`'s login line, in its function's block.
- The keywords and signs that a word's options and alternatives start with are all different, so what a text wrote
  is told by them alone.

Its blocks are named after it, `<name>` for its function's and `<name>-<block>` for the others, and its codes are
`<name>.<words>`.

dc finds a connector among the plug-ins as it finds a fetcher, reads its text into the model and prints it back. It
checks what dc keeps for itself in a connector's block, in every line, whatever made the model:

- No value reads a `secret '...'`, directly or through a parameter (`connector.secret`). A connector's credentials
  are its login's.
- A value reads a `setting '...'` or a call only in a slot the connector keeps hidden (`connector.hidden-value`).
- A line whose word is not one of its block (`connector.unknown-word`), a field that is no slot of its word
  (`connector.unknown-slot`), and lines under a word that opens no block (`connector.no-block`) are refused. A text
  cannot write these; a model built in code can.
- A slot of the kind `login` names a login the specification declares (`connector.unknown-login`). That login lists
  the origins it goes to with `for` unless it is the block's own (`connector.login-origins`), and a login stands in no
  other slot (`connector.login-slot`).
- A connector is the one function of its specification, beside its logins (`connector.not-alone`), and its
  specification has a source (`connector.no-source`).

Then the connector checks the block itself, and dc gives each problem it finds at its line, with one of the
connector's own codes. A problem whose code the connector's words do not declare (`connector.unknown-code`), or at
a line that is not one of the block it was given (`connector.unknown-line`), is refused. A check that throws or gives
no list is refused at the function (`connector.check-failed`), with the class of the failure alone.

A connector's requests go to the source's origin, or to an origin their login lists with `for`. A request goes with the
block's login, or with another login of the block when the connector sends it with that one, and then only to an origin
that login lists. So no login's session goes where it is not for. dc runs the connector as a [walk](../glossary.md#walk)
of the source, which writes each entry once, also after a run that stopped, and whose later
[passes](../glossary.md#pass) write what the source changed. A dry run refuses a connector.

### New features

A new built-in feature, or a new major version of one, is decided by the project's owner. A plug-in brings its own
feature and version, and follows the same rules of conformance.

## The documents

Each feature's document gives its version, its grammar, its rules, what it does when a specification runs, its
examples and its codes. Some of its tables are written from the tables of the language, as the JSON documents are:
the feature and its version, its blocks, slots and words, the words it takes, what a query language reads and gives,
and its codes. Such a table stands between a line `<!-- generated NAME -->` and a line `<!-- end generated NAME -->`
and is never edited by hand. dc's tests fail when a document and the tables differ.
[The language in code](../developer/language.md) tells how a feature is changed and its documents written again.

A word's "Written" column uses the notation of [the core's grammar](core.md#grammar). Its "Rules" column says
whether the word is required, whether it stands once in its block, which words it excludes, its default, and the
version it came in when that is not the feature's first.

## The JSON documents

The file `<name>-<version>.json` is a feature as tools read it. It gives an editor enough to complete the next word,
to show what a word means and to check a text as it is typed. Its form is
[`feature.schema.json`](feature.schema.json), a JSON Schema of draft 2020-12, and dc's tests check every document
against it. The members, in order:

| Member | What it holds |
|---|---|
| `feature`, `version`, `kind`, `title`, `meaning` | The name, the version as a `uses` line writes it (`1`, `1.2`), the kind (`core`, `domain`, `query-language`, `functions`, `signers`, `fetcher` or `connector`), a title, and one or two sentences of what it is |
| `buildsOn` | Only for a feature that builds on others: their names |
| `blocks` | Each block it defines: `name`, `noun`, `meaning`, `sections` (the sections of its lines, in order), `atLeastOne` (the group of words it has at least one of, or `null`), `entry` (what a line is when its lines are entries) |
| `slots` | Each kind of slot it defines, what an author writes in a part of a statement: `kind`, `meaning` |
| `words` | Each word where it stands: `word`, `in` (its block, or `query` or `value`), `group`, `order` (the index of its section in its block), `follows` (the parts after it, in order; a slot of a connector's word has its `name` too), `required`, `repeats`, `excludes`, `default`, `meaning`, `codes`, and `since`, the minor it came in, when it is not the feature's first |
| `takes` | Only for a feature whose blocks take words of a feature it builds on: each such word as `words` has it, with its `owner` |
| `reserved` | The words kept for a later version |
| `queries` | A query language only: `gives` (what a query gives, with its type), `readsInput`, `takesBindings`, `splits` |
| `functions` | A provider of functions only: each function's `name`, `meaning`, `arguments` (`name`, `type`, `meaning`) and `gives`. The type is `text`, `whole number`, `boolean` or `any` |
| `signers` | A provider of signers only: each signer's `name`, `meaning`, `arguments` (as a function's, with the type `key` too) and `headers`, the names of the headers it adds. An argument of type `key` is the name of a private key in the secrets provider; the signer can sign with it and never gets its bytes |
| `options` | A fetcher only: each option's `name`, `type` (as an argument's), `meaning` and `required` |
| `codes` | Each code of a diagnostic it can give: `code`, `meaning` |

A part of what follows a word is an object with one member, which names its kind: `{"keyword": "jwt"}`,
`{"sign": "="}`, `{"slot": "name", "role": "the id of the function"}`, `{"option": [...]}`,
`{"choice": [[...], [...]]}`, `{"repeat": [...], "separator": ","}`, or `{"opens": "feed"}`, the block the
statement opens. This is the word `feed` of `api 1`:

```json
{
  "word": "feed",
  "in": "specification",
  "group": "function",
  "order": 2,
  "follows": [
    {
      "slot": "name",
      "role": "the id of the function"
    },
    {
      "option": [
        {
          "sign": "("
        },
        {
          "repeat": [
            {
              "slot": "name",
              "role": "a parameter"
            }
          ],
          "separator": ","
        },
        {
          "sign": ")"
        }
      ]
    },
    {
      "slot": "value",
      "role": "the URL; one that starts with / is relative to the source's; it reads the paging value"
    },
    {
      "opens": "feed"
    }
  ],
  "required": false,
  "repeats": true,
  "excludes": [],
  "default": null,
  "meaning": "A function that asks for a source page by page: one request for each page, its steps on each page, and the paging value moved on from page to page; dc resumes it.",
  "codes": [
    "model.duplicate-function",
    "variable.paging-unread",
    "check.unreachable-function",
    "check.start-parameters"
  ]
}
```

### From the server

A server gives the documents of the features it has, the plug-ins it loaded among them. `GET /language` lists them,
and `GET /language/<feature>/<version>` gives one. The version is the one a `uses` line asks for, and the server
answers with its own version of the feature when that version reads the one asked for. A server with `jq 1` answers
`GET /language/jq/1` and `GET /language/jq/1.0`, and answers 404 to `GET /language/jq/1.3` and `GET /language/jq/2`
([The language](../user/rest-api.md#the-language)).

With these documents, `POST /specifications/validate`, which gives each diagnostic with its place in the text, and
the dry run of one page (`POST /specifications/dry-run`), a tool has what it needs without reading dc's code. A
provider of functions has a document of the same form. The test provider `sign` of dc's integration tests gives
[`sign-1.json`](../../data-collector-integration-tests/src/test/resources/language/sign-1.json).

## The grammar of the colours

[`dc.tmLanguage.json`](dc.tmLanguage.json) is a TextMate grammar of the language. Editors such as VS Code and
highlighters such as Shiki use it to colour a text, and this site colours its examples with it. A code block of
Markdown names the language `dc`, as the extension of a specification's file, or `dcl`. The grammar is written from
the same tables as the documents, so a word a feature adds is coloured as the others are. A TextMate grammar reads a
line by patterns, not by the grammar of the language, so it colours a word by where it stands. A word that starts a
statement is coloured at the start of a line. The name of a query language is coloured before its query. A name that
is also a word may now and then be coloured as the word.

A plug-in's grammar, `<name>.tmLanguage.json`, is injected into `source.dc`, the scope of this grammar, so a
highlighter that has both colours the plug-in's words too. dc's extension of VS Code colours `.dc` files and Markdown
blocks named `dc` or `dcl` with this grammar and those of the plug-ins this repository ships
([Editing in VS Code](../user/specifications.md#editing-in-vs-code)).
