---
title: "The specification language"
description: "How the language is split into a core and versioned features, and its documents for people and tools."
order: 0
---

# The specification language

This document is the home page of dc's specification language. It describes how the language is split into a small core
and versioned features, how they are governed, what each language document contains, and what the JSON documents for
tools contain. It is for people who write [specifications](../glossary.md#specification) and for those who build tools
that parse them, such as an editor or a language server.

[Collecting from an API](../user/specifications.md) shows how to write one, step by step. The documents listed here are
the reference: they state the rules of every keyword.

## The core and the features

Every specification uses the core, which defines the file, statements and blocks, values, parameters, the topic and the
`uses` line. Everything else belongs to a [feature](../glossary.md#feature) with a name and a version. A specification
names the features it uses on its [`uses` line](../glossary.md#uses-line), as in `uses api 1, jq 1`. Each feature has a
document for people, listed below, and a JSON document for tools, generated from the tables the parser reads.

| Feature | Version | What it is | For tools |
|---|---|---|---|
| [core](core.md) | 1 | The base of every specification: tokens, statements and blocks, values, parameters, the topic, the `uses` line, errors and formatting | [`core-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/core-1.json) |
| [api](api.md) | 1 | Collecting from an API: the source, requests and feeds, the steps that split a response into items and store them, queries | [`api-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/api-1.json) |
| [crawl](crawl.md) | 1 | Crawling a web site from a URL and its sitemaps, by links to a depth, within a scope and `robots.txt`. Builds on `api` | [`crawl-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/crawl-1.json) |
| [journey](journey.md) | 1 | Steps in a browser, or sequential requests, then `api`'s steps on the final page or response. Builds on `api` | [`journey-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/journey-1.json) |
| [auth](auth.md) | 1 | Logins: by requests, `oauth` (OAuth 2.0), or from a journey; the `auth` line. Builds on `api`, `crawl` and `journey` | [`auth-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/auth-1.json) |
| [jq](jq.md) | 1 | Queries in jq, on JSON | [`jq-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/jq-1.json) |
| [xpath](xpath.md) | 1 | Queries in XPath, on XML | [`xpath-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/xpath-1.json) |
| [regex](regex.md) | 1 | Regular expressions, on the preceding query's result as text | [`regex-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/regex-1.json) |
| functions | its own | The functions a provider adds, called as `name.function(...)` ([core](core.md#plug-in-features)) | `GET /language/<name>/<version>` |
| signers | its own | The signers a provider adds, as `signed by name.signer(...)` ([api](api.md#signers)) | `GET /language/<name>/<version>` |
| a fetcher | its own | Another way to fetch a request, as `fetch with name(...)` ([api](api.md#fetchers)) | `GET /language/<name>/<version>` |
| a connector | its own | One product's keywords, in a function `name id { ... }` ([Connectors](#connectors)). Builds on `api`, and on `auth` when it names a login | `GET /language/<name>/<version>` |

A deployment's plug-ins add the last four, and a server serves their JSON documents ([From the
server](#from-the-server)).

A plug-in that adds a feature keeps the feature's documents in its own module, in its `docs` folder, generated from its
own tables like dc's: its reference, its JSON document, and its TextMate grammar, `<name>.tmLanguage.json`, which an
editor or a highlighter loads beside `dc.tmLanguage.json` to highlight the plug-in's keywords. The references of this
repository's plug-ins, including `css`, `browser` and `sharepoint`, are in the section [Extension
languages](../extensions/README.md).

`core`, `api`, `crawl`, `journey`, `auth`, `jq`, `xpath` and `regex` are built into dc. `css` is a
[plug-in](../glossary.md#plug-in) that the server image ships, and so are the fetcher `browser 1` and the connector
`sharepoint 1`. A deployment adds more features as plug-ins ([Plug-ins](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md)). `GET /language` on a
server lists every feature it has ([The language](../user/rest-api.md#the-language)).

## How the language is governed

The language is governed as a set of specifications, as a standard is. These rules apply to every feature.

### The core and the domains

The core has no HTTP, no feed and no query language. Every other keyword belongs to a feature. The [collection
modes](../user/concepts.md#collection-modes) differ in how a run decides its next request, and each is a feature:

- `api` reads: the specification declares each request and its pagination.
- `crawl` discovers: dc follows the links and sitemaps of a web site within a scope. A crawl is never part of `api`.
  `crawl` builds on `api`, whose source, headers and limits it uses, and has its own keywords.
- `journey` prepares: browser steps, or sequential requests, before `api`'s steps read the final page or response.
- A connector reads one product with its own keywords, with a separate feature for each connector.

`auth` is login, which is not a mode: it specifies how a request is authorised, not how it is chosen. Each query
language is a separate feature, and so is each function provider, signer provider or fetcher that a deployment adds.

### Every keyword has one owner

No feature redefines a keyword of the core or of another feature. There is one way to express one thing, with no second
keyword and no alias. dc refuses a plug-in whose name is a keyword or the name of a built-in feature ([The uses line and
conformance](core.md#the-uses-line-and-conformance)). The one-owner rule applies across the core, the built-in features
and the name of every feature, including a connector's.

A connector's other keywords are the one exception. They appear only in its own blocks, where the only keywords of other
features allowed are the ones it takes, so they are scoped to those blocks. There a connector's keyword is its own even
when another feature has the same keyword, or reserves it, and two connectors may each define it. Outside its blocks a
connector's keyword means nothing.

### Keywords a feature takes

A feature may build on another and let its own blocks take keywords of that feature, unchanged. The keywords still
belong to their owner. A specification that uses such a keyword names the owner on its `uses` line too.

`auth` builds on `api`, `crawl` and `journey`. The block of a login by requests takes `api`'s request keywords (`get`,
`post`, `header`, `body`, `next` and the others), so a specification with a login by requests names both, as in
`uses api 1, auth 1`. A specification that does not is refused at the first such keyword (`spec.not-in-uses`). A taken
keyword has the same meaning in the block that takes it as in its owner's block, and a new version of the owner applies
there too. A feature's document lists the keywords it takes, with the block where each is allowed, and its JSON document
lists them in `buildsOn` and `takes`.

### Versions

A version is a major and a minor number, and `1` is `1.0`. A minor version only adds: new keywords, new lines and new
codes. A specification written for `api 1.0` therefore parses on a server with `api 1.3`. A major version may change or
remove what the previous one had, and what it removes is gone, never kept as an alias.

A server has one version of each feature. It accepts a specification written for the same major and the same or an
earlier minor, and refuses any other ([The uses line and conformance](core.md#the-uses-line-and-conformance)). A
feature's definition changes only with a new version: a new minor when it only adds, and a new major when it changes or
removes.

Each keyword records the minor version of its feature that introduced it. A keyword from the first version records none,
and its JSON document has no `since`. A keyword that `api 1.3` adds has `since` 3. A specification that names `api 1.1`
and uses a keyword of `api 1.3` is refused at the keyword (`spec.later-word`): it is not written for the version it
names, and a server with only `api 1.1` would fail to parse it. The specification names the version it is written for,
`uses api 1.3`.

Not finished: dc is not released yet. Until it is, no specification has been written against a published version, so the
built-in features (`core 1`, `api 1`, `crawl 1`, `journey 1`, `auth 1`, `jq 1`, `xpath 1` and `regex 1`) and the
features of this repository's plug-ins (`css 1`, `browser 1` and `sharepoint 1`) stay at their first version and change
in place. Each change comes with its documents. From the first release on, the rules above apply without exception.

### Connectors

A connector is a feature that a plug-in provides to read one product's API in that product's vocabulary. Its name is the
keyword of its function, which is allowed wherever other functions are, and the lines of its block have their own
keywords. The server image ships the connector `sharepoint 1` ([sharepoint
1](../extensions/sharepoint.md)). [Collecting with a connector](../user/connectors.md) shows
how a specification uses one, with `catalog 1`, a fictional connector for a catalog of books that dc's own tests
register. These lines are the connector's function from that guide's specification with two logins:

<!-- fragment -->
```dc
catalog books {
  auth library
  shelves "fiction", "history" {
    pages with auth reader at "https://pages.example.com"
  }
  files up to 10 MB
}
```

Here `catalog` is the connector's function keyword and `books` the function's id. `shelves`, `pages` and `files` are the
connector's own keywords, in its own block. The block takes the `auth` line of `auth`, so the uses line names `auth`
too. A connector's keyword may also name another login, in a slot of the kind `login` of `auth`:
`pages with auth reader` reads the pages with the login `reader`, and everything else uses `library`, the block's own
login.

A login other than the block's own is sent only to the origins it lists with `for`, never to the source's origin, so it
lists at least one. A connector whose block takes the `auth` line, or has such a slot, builds on `auth`.

When a specification does not name the connector on its uses line, it parses as if the server did not have it: the
connector's name is not a keyword, and a line that starts with it is refused (`spec.not-in-uses`). A specification that
names a connector the server does not have is refused at the uses line when dc validates it, and the connector's
function is refused at its first line (`spec.unknown-feature`). A version that the server cannot read is refused at the
uses line (`spec.unknown-version`).

One grammar parses every connector from the connector's tables, so a connector ships no parser code. Its keywords must
follow these rules, most of which let that grammar parse them with one token of lookahead:

- A leading keyword is followed by keywords, signs (`=`, `(` or `)`) and slots. A slot is of the kind `name`,
  `data-name`, `string`, `number`, `duration`, `value` or `login`, and has a name.
- An option starts with a keyword or a sign. A choice has two alternatives at least, each starts with a keyword, and at
  most one starts with a slot or with a repeat that starts with a slot instead. A repeat starts with a keyword or a
  slot, contains only keywords, signs and slots, at least one of them a slot, and is separated by `,`.
- The block a statement opens is its last part, and is one of the connector's own blocks, never its function's. No block
  opens itself again through the blocks it opens.
- A block contains statements, never entries. A connector reserves no keyword, and takes no keyword of another feature
  but `auth`'s login line, in its function's block.
- The keywords and signs that a statement's options and alternatives start with are all different, so they alone
  identify what the author wrote.

The connector's blocks are named after it, `<name>` for its function's block and `<name>-<block>` for the others, and
its codes are `<name>.<words>`.

dc discovers a connector among the plug-ins as it discovers a fetcher, parses the specification into the model and
prints the model back. It validates its own rules in every line of a connector's block, regardless of what built the
model:

- No value reads a `secret '...'`, directly or through a parameter (`connector.secret`). A connector's credentials are
  its login's.
- A value reads a `setting '...'` or makes a call only in a slot that the connector declares hidden
  (`connector.hidden-value`).
- A line whose keyword is not one of its block (`connector.unknown-word`), a field that is no slot of its keyword
  (`connector.unknown-slot`), and lines under a keyword that opens no block (`connector.no-block`) are refused. A
  specification cannot express these; a model built in code can.
- A slot of the kind `login` names a login the specification declares (`connector.unknown-login`). That login lists the
  origins it is sent to with `for` unless it is the block's own (`connector.login-origins`), and a login is not allowed
  in any other slot (`connector.login-slot`).
- A connector is the only function of its specification, beside its logins (`connector.not-alone`), and its
  specification has a source (`connector.no-source`).

Then the connector validates the block, and dc reports each problem at its line, with one of the connector's own codes.
A problem is refused when the connector's keywords do not declare its code (`connector.unknown-code`), or when its line
is not one of the block the connector was given (`connector.unknown-line`). A check that throws or returns no list is
refused at the function (`connector.check-failed`), with only the class of the failure.

A connector's requests go to the source's origin, or to an origin their login lists with `for`. A request uses the
block's login, or another login of the block when the connector sends it with that one, and then goes only to an origin
that login lists. So a login's session is never sent to an origin it is not for. dc runs the connector as a
[walk](../glossary.md#walk) of the source, which writes each entry once, also after a run that stopped, and whose later
[passes](../glossary.md#pass) write what the source changed. A dry run refuses a connector.

### New features

The project's owner decides on a new built-in feature, or a new major version of one. A plug-in provides its own feature
and version, and follows the same conformance rules.

## The documents

Each feature's document states its version, its grammar, its rules, what it does when a specification runs, its examples
and its codes. Some of its tables are generated from the language's tables, as the JSON documents are: the feature and
its version, its blocks, slots and keywords, the keywords it takes, a query language's input and result, and its codes.
Such a table is placed between a line `<!-- generated NAME -->` and a line `<!-- end generated NAME -->` and is never
edited manually. dc's tests fail when a document and the tables differ. [The language in code](https://github.com/descoped/data-collector-project/blob/master/docs/developer/language.md)
describes how to change a feature and regenerate its documents.

Every feature document, including a plug-in's, starts with the same two sections after a short opening: "An example", a
whole specification that uses the feature, and then "Grammar", its productions in the notation of [the core's
grammar](core.md#grammar).

A keyword's "Written" column uses the notation of [the core's grammar](core.md#grammar). Its "Rules" column states
whether the keyword is required, whether it is allowed only once in its block, which keywords it excludes, its default,
and the version that introduced it when that is not the feature's first.

## The JSON documents

The file `<name>-<version>.json` describes a feature for tools. It contains enough for an editor to complete the next
keyword, to show what a keyword means and to validate a specification as it is typed. Its format is
[`feature.schema.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/feature.schema.json), a JSON Schema of draft 2020-12, and dc's tests validate every document
against it. The members, in order:

| Member | What it contains |
|---|---|
| `feature` | The name |
| `version` | The version as a `uses` line writes it: `1`, `1.2` |
| `kind` | `core`, `domain`, `query-language`, `functions`, `signers`, `fetcher` or `connector` |
| `title` | A title |
| `meaning` | One or two sentences describing it |
| `buildsOn` | Only for a feature that builds on others: their names |
| `blocks` | Each block it defines, with its `sections`, `atLeastOne` and `entry` (below) |
| `slots` | Each kind of slot it defines, a part of a statement that the author fills in: `kind`, `meaning` |
| `words` | Each keyword in the block where it is allowed, with what follows it and its rules (below) |
| `takes` | Only for a feature whose blocks take keywords of a feature it builds on: each such keyword, with its `owner` |
| `reserved` | The keywords reserved for a later version |
| `queries` | A query language only: `gives` (a query's result, with its type), `readsInput`, `takesBindings`, `splits` |
| `functions` | A function provider only: each function's `name`, `meaning`, `arguments` and `gives` |
| `signers` | A signer provider only: each signer's `name`, `meaning`, `arguments` and `headers` |
| `options` | A fetcher only: each option's `name`, `type` (as an argument's), `meaning` and `required` |
| `codes` | Each diagnostic code it can report: `code`, `meaning` |

Some members have their own fields:

- A block has `name`, `noun`, `meaning`, `sections` (the sections of its lines, in order), `atLeastOne` (the group of
  keywords of which it has at least one, or `null`) and `entry` (what a line is when its lines are entries).
- An element of `words` has `word`, `in` (its block, or `query` or `value`), `group`, `order` (the index of its section
  in its block), `follows` (the parts after it, in order; a slot of a connector's keyword has its `name` too),
  `required`, `repeats`, `excludes`, `default`, `meaning`, `codes`, and `since`, the minor version that introduced it,
  when that is not the feature's first. An element of `takes` has the same members.
- An argument of a function has `name`, `type` and `meaning`. The type is `text`, `whole number`, `boolean` or `any`.
- An argument of a signer is like a function's, with the additional type `key`: the name of a private key in the secrets
  provider, which the signer signs with and never gets the bytes of. A signer's `headers` are the names of the headers
  it adds.

Each part that follows a keyword is an object with one member, which names its kind: `{"keyword": "jwt"}`,
`{"sign": "="}`, `{"slot": "name", "role": "the id of the function"}`, `{"option": [...]}`,
`{"choice": [[...], [...]]}`, `{"repeat": [...], "separator": ","}`, or `{"opens": "feed"}`, the block the statement
opens. This is the keyword `feed` of `api 1`:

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

A server serves the documents of its features, including those of the plug-ins it loaded. `GET /language` lists them,
and `GET /language/<feature>/<version>` returns one. The version is the one a `uses` line requests, and the server
responds with its own version of the feature when that version can read the requested one. A server with `jq 1` serves
`GET /language/jq/1` and `GET /language/jq/1.0`, and returns 404 for `GET /language/jq/1.3` and `GET /language/jq/2`
([The language](../user/rest-api.md#the-language)).

With these documents, `POST /specifications/validate`, which returns each diagnostic with its location in the
specification, and the dry run of one page (`POST /specifications/dry-run`), a tool has what it needs without reading
dc's code. A function provider has a document of the same format. The test provider `sign` of dc's integration tests
serves [`sign-1.json`](https://github.com/descoped/data-collector-project/blob/master/data-collector-integration-tests/src/test/resources/language/sign-1.json).

## Syntax highlighting

[`dc.tmLanguage.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/dc.tmLanguage.json) is a TextMate grammar of the language. Editors such as VS Code and
highlighters such as Shiki use it to highlight a specification, and this site highlights its examples with it. A
Markdown code block names the language `dc`, like a specification file's extension, or `dcl`. The grammar is generated
from the same tables as the documents, so a keyword a feature adds is highlighted like the others.

A TextMate grammar matches each line against patterns instead of parsing it with the language's grammar, so it
highlights a word by its position. A keyword that starts a statement is highlighted at the start of a line. A query
language's name is highlighted before its query. A name that is also a keyword may occasionally be highlighted as the
keyword.

A plug-in's grammar, `<name>.tmLanguage.json`, is injected into `source.dc`, the scope of this grammar, so a highlighter
that has both highlights the plug-in's keywords too. dc's VS Code extension highlights `.dc` files and Markdown blocks
named `dc` or `dcl` with this grammar and those of the plug-ins this repository ships ([Editing in VS
Code](../user/specifications.md#editing-in-vs-code)).
