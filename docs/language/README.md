# The specification language

dc's specification language is governed as a set of specifications, as a standard is: a small core, which every text
is, and features, each with a name and a version, which a text names on its `uses` line (`uses api 1, jq 1`). Each
spec has a document for people, below, and a JSON document for tools, written from the tables the parser reads.
A feature a deployment adds (a query language, a provider of functions or signers, a fetcher) is a plug-in, built on
the plug-in API alone ([The SDK](../sdk.md)).

| Spec | Version | What it is | For tools |
|---|---|---|---|
| [core](core.md) | 1 | What every text is: the characters and tokens, the file, statements and blocks, values, parameters, the topic, the `uses` line, conformance, mistakes and the layout | [`core-1.json`](core-1.json) |
| [api](api.md) | 1 | Collecting from an API: the source, requests and feeds, the steps that split a response into items and store them, the terms of a query, the checks, the content stream | [`api-1.json`](api-1.json) |
| [crawl](crawl.md) | 1 | Crawling a web site: a function that starts at a URL and the sitemaps it names, follows the links of its pages to a depth, keeps to a declared scope, obeys robots.txt and a page's directives, and stores the kinds of document it keeps. Builds on `api` | [`crawl-1.json`](crawl-1.json) |
| [journey](journey.md) | 1 | Steps in a browser: a function that opens a browser session at a URL through a fetcher that offers sessions, goes to pages, types a secret, clicks, selects and waits, then takes `api`'s steps on the rendered page. Builds on `api` | [`journey-1.json`](journey-1.json) |
| [auth](auth.md) | 1 | Logins: by requests the text writes, `oauth`, a standard OAuth 2.0 login (the client credentials, JWT bearer, refresh token and authorization code grants), or the session a journey ends with (`auth name from journey`); the `auth` line of a request, a feed and a crawl. Builds on `api` and `crawl` | [`auth-1.json`](auth-1.json) |
| [jq](jq.md) | 1 | Queries in jq, on JSON | [`jq-1.json`](jq-1.json) |
| [xpath](xpath.md) | 1 | Queries in XPath, on XML | [`xpath-1.json`](xpath-1.json) |
| [regex](regex.md) | 1 | Regular expressions, on the text of the query before | [`regex-1.json`](regex-1.json) |
| [css](css.md) | 1 | CSS selectors, on HTML | [`css-1.json`](css-1.json) |
| a provider of functions | its own | The functions a deployment gives, called as `name.function(...)` ([core](core.md#functions-of-a-deployment)) | from the server, `GET /language/<name>/<version>` |
| a provider of signers | its own | The signers a deployment gives, named as `signed by name.signer(...)` ([api](api.md#signers)) | from the server, `GET /language/<name>/<version>` |
| a fetcher | its own | A way to fetch a request a deployment gives, named as `fetch with name(...)` ([api](api.md#fetchers)) | from the server, `GET /language/<name>/<version>` |

## How the specs are governed

- **The core and the features.** The core knows no HTTP, no feed and no query language. Every other word belongs to
  a feature: `api` is collecting from an API, `crawl` is crawling a web site, `journey` is steps in a browser, `auth`
  is logging in, each
  query language is a feature of its own, and so is each provider of functions a deployment adds. Crawling is never
  folded into `api`: `crawl` builds on it (the source, its headers and its limits are `api`'s), and takes none of
  its words.
- **Every word has one owner.** No feature redefines a word of the core or of another feature, and one thing has one
  way to be said: no second word for it, no alias. A feature that says what an existing one says is refused.
- **Words a feature takes.** A feature may build on another and let its own blocks take words of that one, as they
  are; the words stay their owner's. A text that writes such a word names the owner on its `uses` line too:
  `auth` builds on `api`, the block of a login by requests takes `api`'s request words (`get`, `post`, `header`,
  `body`, `next` and the others), and a text with a login by requests names `api` (`uses api 1, auth 1`); a text
  that does not is refused at the first such word (`spec.not-in-uses`). A taken word means in the block that takes
  it what it means in its owner's, and a new version of the owner reaches it there too. The feature lists what it
  takes, each word where it stands, in its document (`buildsOn` and `takes` in its JSON document).
- **Versions.** A version is a major and a minor: `1` is `1.0`. A minor version only adds (new words, new lines, new
  codes), so a text written for `api 1.0` reads on a server with `api 1.3`. A major version may change or remove what
  the one before it had, and what it removes is gone, never kept as an alias. A server has one version of each
  feature, and reads a text written for the same major and the same or an earlier minor; it refuses any other
  ([conformance](core.md#the-uses-line-and-conformance)).
- **Before the first release.** Until dc 4.0.0 is released, nothing is published that a text could be written
  against, so the built-in features stay at their first version (`core 1`, `api 1`, `crawl 1`, `journey 1`, `auth 1`, `jq 1`,
  `xpath 1`, `regex 1`, `css 1`) and change in place, each change with its documents in the same pull request. From the release on, the
  rules above hold without exception.
- **A change to a spec is a change of its version.** What a spec says changes only with a new version of it: a new
  minor when it only adds, a new major when it changes or removes.
- **No proliferation.** A new feature, or a new major of one, needs the owner's decision.

## The documents

Each spec's document says its version, its grammar, its rules of conformance, its codes and its examples. Its tables
(the feature and its version, its blocks, slots and words, the words it takes, and its codes) stand between the lines
`<!-- generated NAME -->` and `<!-- end generated NAME -->`: they are written from the tables of the language, as the
JSON documents are, and never by hand. `LanguageDocumentsTest` (data-collector-core) fails when a document here and
the tables differ; `-Dgolden.update=true` writes them.

## The JSON documents

`<name>-<version>.json` is a feature as tools read it: enough for an editor to complete the next word, show what a
word means and check a text as it is typed. Its form is [`feature.schema.json`](feature.schema.json), a JSON Schema
2020-12, against which the tests check every document dc writes. The members, in order:

| Member | What it holds |
|---|---|
| `feature`, `version`, `kind`, `title`, `meaning` | The name, the version as a `uses` line writes it (`1`, `1.2`), the kind (`core`, `domain`, `query-language`, `functions`, `signers`, `fetcher`), a title, and one or two sentences of what it is |
| `buildsOn` | Only for a feature that builds on others: their names |
| `blocks` | Each block it defines: `name`, `noun`, `meaning`, `sections` (the sections of its lines, in order), `atLeastOne` (the group of words it has one of at least, or `null`), `entry` (what a line is when its lines are entries) |
| `slots` | Each kind of slot it defines, what an author writes in a part of a statement: `kind`, `meaning` |
| `words` | Each word where it stands: `word`, `in` (its block, or `query` or `value`), `group`, `order` (the index of its section in its block), `follows` (the parts after it, in order), `required`, `repeats`, `excludes`, `default`, `meaning`, `codes` |
| `takes` | Only for a feature whose blocks take words of a feature it builds on: each such word as `words` has it, with its `owner` |
| `reserved` | The words kept for a later version |
| `queries` | A query language only: `gives` (what a query gives, with its type), `readsInput`, `takesBindings`, `splits` |
| `functions` | A provider of functions only: each function's `name`, `meaning`, `arguments` (`name`, `type`: `text`, `whole number`, `boolean` or `any`, `meaning`) and `gives` |
| `signers` | A provider of signers only: each signer's `name`, `meaning`, `arguments` (as a function's, and the type `key`: the name of a private key in the worker's secrets provider, which the signer gets as a `SigningKey`, never its bytes) and `headers`, the names of the headers it adds |
| `options` | A fetcher only: each option's `name`, `type` (as an argument's), `meaning` and `required` |
| `codes` | Each code of a diagnostic it can give: `code`, `meaning` |

A part of what follows a word is an object of one member that names its kind: `{"keyword": "jwt"}`, `{"sign": "="}`,
`{"slot": "name", "role": "the id of the function"}`, `{"option": [...]}`, `{"choice": [[...], [...]]}`,
`{"repeat": [...], "separator": ","}`, or `{"opens": "feed"}`, the block the statement opens. The word `feed` of
`api 1`:

```json
{
  "word": "feed",
  "in": "specification",
  "group": "function",
  "order": 2,
  "follows": [
    {"slot": "name", "role": "the id of the function"},
    {
      "option": [
        {"sign": "("},
        {
          "repeat": [
            {"slot": "name", "role": "a parameter"}
          ],
          "separator": ","
        },
        {"sign": ")"}
      ]
    },
    {"slot": "value", "role": "the URL; one that starts with / is relative to the source's; it reads the paging value"},
    {"opens": "feed"}
  ],
  "required": false,
  "repeats": true,
  "excludes": [],
  "default": null,
  "meaning": "A function that asks for a source page by page: one request for each page, its steps on each page, and the paging value moved on from page to page; dc resumes it.",
  "codes": ["model.duplicate-function", "variable.paging-unread", "check.unreachable-function", "check.start-parameters"]
}
```

A server gives the documents of the features it has, the query languages and providers of functions it loaded
included: `GET /language` lists them and `GET /language/<feature>/<version>` gives the one of the version a `uses`
line asks for, in the version the server has when it reads that one
([REST API](../rest-api.md#language)). With `POST /specifications/validate`, which gives each diagnostic with its
place in the text, and the dry run of one page, that is what an editor, a language server or a web form needs, without
reading dc's code. A provider of functions has a document of the same form: the sample provider of the tests gives
[`sign-1.json`](../../data-collector-samples/enhetsregisteret-worker/src/test/resources/language/sign-1.json).
