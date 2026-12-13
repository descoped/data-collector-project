---
title: "core 1"
description: "What every specification is: tokens, blocks, the uses line, parameters, values, mistakes, layout."
order: 1
---

# core 1: the core of the specification language

<!-- generated about -->
| | |
|---|---|
| Feature | `core` |
| Version | 1 |
| Kind | core |
| Uses line | never named: every text is the core |
| JSON document | [`core-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/core-1.json) |
<!-- end generated about -->

This document is the reference of the core of dc's specification language. The core is what every
[specification](../glossary.md#specification) is, whatever it collects. It covers the grammar of a text, its
characters and tokens, how statements and blocks are written, the `uses` line and its rules of conformance, parameters
and the topic, values, the functions a deployment adds, the mistakes dc reports, and the one layout of a text. It is
for people who write specifications and for those who build tools that read them.

The core knows no HTTP, no feed and no query language. Those belong to [features](../glossary.md#feature), each
with its own document ([The specification language](README.md)). A text never names the core on its `uses` line,
because every text is the core.

- [An example](#an-example)
- [Grammar](#grammar)
- [Lexical rules](#lexical-rules)
- [Statements and blocks](#statements-and-blocks)
- [The uses line and conformance](#the-uses-line-and-conformance)
- [Parameters and the topic](#parameters-and-the-topic)
- [Values](#values)
- [Functions of a deployment](#functions-of-a-deployment)
- [Mistakes](#mistakes)
- [Limits](#limits)
- [Formatting](#formatting)
- [Blocks, slots and words](#blocks-slots-and-words)
- [Codes](#codes)

## An example

This specification collects the orders of the Acme API that changed since a time, page by page, and stores each
order:

```dc
specification AcmeOrderChanges "The Acme orders changed since the last run" {
  uses api 1, jq 1
  topic "acme-order-changes"
  parameter since = "2026-11-01T00:00:00Z"

  source "https://api.example.com" {
    header accept = "application/json"
  }

  feed orders "/orders?page=${page}&updatedSince=${since}" {
    start page = 1
    items jq '.orders[]' key jq '.id + "@" + .updatedAt' {
      store order
    }
    next page = jq '.nextPage'
    carry since = started minus 10m as "uuuu-MM-dd'T'HH:mm:ss'Z'" in "UTC"
  }
}
```

The core gives the `specification` block, the `uses` line, `topic`, `parameter` and the strings. The words `source`,
`header`, `feed`, `start`, `items`, `store`, `next` and `carry` belong to [`api 1`](api.md), and `jq '...'` is a query
of [`jq 1`](jq.md). [Collecting from an API](../user/specifications.md#carried-values-for-the-next-pass) runs it.

## Grammar

The grammar is written in EBNF: `[ ... ]` is optional, `{ ... }` repeats zero or more times, `|` separates
alternatives, and a word or sign in quotes is written as it stands. `name`, `string`, `raw` and `integer` are the
tokens that the [lexical rules](#lexical-rules) below define.

```ebnf
file       = "specification" name string "{" uses { header } function { function } "}" ;
uses       = "uses" feature-use { "," feature-use } ;
feature-use
           = name version ;
version    = integer [ "." integer ] ;
header     = "topic" string
           | "parameter" name "=" value ;

value      = string | integer | "true" | "false" | setting | secret | function-call ;
setting    = "setting" raw ;
secret     = "secret" raw ;
function-call
           = name "." name "(" [ call-argument { "," call-argument } ] ")" ;
call-argument
           = name | raw | integer | "true" | "false" | setting ;
data-name  = name | string ;
```

The core defines no `function`, so a text needs a feature that gives one. The features add to this grammar:

- [`api 1`](api.md#grammar) adds `source` to `header` and defines `function`.
- [`crawl 1`](crawl.md#grammar) and [`journey 1`](journey.md#grammar) each add a kind of `function`.
- [`auth 1`](auth.md#grammar) adds a login to `header`, and an `auth` line to requests, feeds, crawls, the requests
  of a journey and the requests of a login.
- Each query language defines a `term` of a query.
- Each [connector](README.md#connectors) adds a kind of `function`, read by its tables.

### Names that another system reads

A `data-name` is the name of a header, a claim, a part or an entry of a store's state. dc sends it to another
system, or that system reads it, so it need not be a name of the language. It is a name or a string, as in
`header "X-Api.Version" = "1"` and `claim "https://example.org/role" = "reader"`. Such a string is plain text. It
holds no placeholder (`syntax.placeholder-in-name`; a `$` before `{` is written `\$`), it is not empty, and it holds
no control character, also none written as an escape (`syntax.invalid-name`).

Every other name, of a function, a parameter, a variable, a login, a paging value, a binding, an argument or a query
language, follows the rules of [Names and words](#names-and-words), and a string in its place is a mistake.

## Lexical rules

A text is read as a sequence of tokens. White space and line ends separate tokens and mean nothing else. A line
ends at `\n` or at `\r\n`. No token spans a line end.

### Comments

A comment starts with `//` and runs to the end of the line. A `//` inside a string or a raw literal is part of it
and starts no comment. The language has no comment of several lines. The formatter keeps every comment
([Formatting](#formatting)).

### Names and words

A name starts with an ASCII letter or `_`, followed by ASCII letters, digits, `_` and `-`. Examples are
`loop-pages-until-done`, `ACME-ORDERS` and `Content-Type`. A name may end with `-`, and `a-1` is one name.

Words are contextual. Every word of the language can also be a name, as in `store file`, `header accept` or a
function named `items`. A word is a keyword only where the grammar expects it.

### Strings

A string is written in double quotes, `"..."`, and is a template: text with placeholders in it. The escapes are
`\"`, `\\`, `\$`, `\n` (a line feed), `\r` (a carriage return) and `\t` (a tab). Any other backslash is the mistake
`syntax.unknown-escape`. A string holds a line break only as an escape, so a body of two lines is written
`"line one\nline two"`. A string that is not closed on its line is `syntax.unclosed-string`, reported at its start;
it ends at the line end, so the next line is read as it is.

A placeholder is `${name}` or `${provider.function(argument, ...)}`. It is read on the line of its string and holds
one name, or one call of a function, and its `}`. An argument of such a call is a name, a raw literal, a whole
number, `true`, `false` or `setting '...'`. Spaces may stand only after a `,` and between `setting` and its quote.

Anything else after `${` is the mistake `syntax.placeholder`, reported at the `${`, and the rest of the string is
read as text. A `"` inside a raw literal of a placeholder belongs to the raw literal.

A `$` that does not stand before `{` is text. The escape `\$` writes a `$` before `{` as text, as in a
[name that another system reads](#names-that-another-system-reads).

Not finished: a string that is a value cannot yet hold `${` as text. The lexer reads `\${`, and the reader of the
model refuses it in a value with `model.escaped-placeholder`.

### Raw literals

A raw literal is written in single quotes, `'...'`. It holds a query, the name of a setting or of a secret, or a text
argument of a call. Nothing in it is an escape or a placeholder, and a `'` in it is written `''`. A raw literal has
no escape for a line break; a query writes one in its own language. A raw literal that is not closed on its line is
`syntax.unclosed-literal`.

### Numbers, durations and versions

A number is whole, from the smallest to the largest 64-bit integer (`-9223372036854775808` to
`9223372036854775807`), and may start with `-`, as in `20` and `-1`. A number outside that range is
`syntax.number-too-large`. A `-` belongs to a number only when a digit follows it. Inside a name it is part of the
name, and alone it is the sign `-`.

A duration is a number followed by a unit, without a space between them: `500ms`, `15s`, `2m`, `1h`. The units
are `ms`, `s`, `m` and `h`, and any other is `syntax.unknown-unit`.

A range of status codes such as `200..206` is a number, the sign `..` and a number.

A version on the `uses` line is a major and, when the minor is not 0, a `.` and the minor: `1`, `1.2`.

### Booleans and signs

Where a value is expected, the words `true` and `false` are the booleans.

The signs are `{`, `}`, `(`, `)`, `=`, `,`, `|`, `+`, `-`, `.`, `..`, `<`, `<=`, `>`, `>=` and `!=`. A `.` stands
between a provider and its function in a call, as in `sign.hmac(body)`. A character that starts no token, such as
`#` or a `$` outside a string, is `syntax.unexpected-character`. A run of such characters is reported once.

## Statements and blocks

Every statement but an entry starts with its own word, so the grammar needs no line ends. An entry is a line of a
block that starts with a name of the author's, such as `title = "${title}"` in the state of a `store`. The lines
between a `{` and its `}` are a block. Every line of a block starts with a word that stands in that block, and the
words of a block belong to the feature that defines it.

The [table of words](#blocks-slots-and-words) of each feature tells, for each word, the block it stands in and what
follows it. The parser reads the same tables and checks these rules:

- **Order.** A block's lines stand in sections, in the order the block gives. A specification has its `uses` line
  first, then its headers, then its functions. A line of a later section before a line of an earlier one is
  `syntax.out-of-order`, an error like every mistake of the parser. The parser reads the line all the same and goes
  on, so the mistakes after it are reported too.
- **Required.** A block without a line it must have is `syntax.missing`, reported at the block. A specification
  without its `uses` line or its `topic` is one. A block that must have at least one word of a group and has none is
  the same mistake, such as a specification without a function.
- **Once.** A second line of a word that stands once in its block is `syntax.repeated`, reported at the second line,
  such as a second `topic`.
- **Excludes.** Two lines that may not stand together in a block are `syntax.excluded`, reported at the later line.

A file holds one specification. A second one is `syntax.second-specification`, and text after the `}` that closes
the specification is `syntax.after-end`. Comments and blank lines may stand before and after it.

### Reserved words

These words are kept for later versions of the language:

<!-- generated reserved -->
`delay`, `backoff`, `if`, `else`, `poll`, `fragment`, `use`
<!-- end generated reserved -->

Where a statement is expected, each is refused as not yet supported (`syntax.not-yet-supported`). Elsewhere they are
names like any other word.

## The uses line and conformance

The first line of every specification is its `uses` line. It names each feature the text uses, with its
[version](README.md#versions):

<!-- fragment -->
```dc
uses api 1, jq 1
topic "acme-orders"
```

Conformance is strict, because dc collects data and a guess is worse than a refusal. These are the rules:

- A text whose first line is not its `uses` line is `spec.missing-uses`. A feature named twice is
  `spec.duplicate-feature`. The core named on the line is `spec.core-named`.
- A text uses a feature only when its `uses` line names it. A word of `api` needs `api`, a crawl needs `crawl`, a
  journey needs `journey`, a login needs `auth`, a query in `xpath` needs `xpath`, a call `sign.hmac(...)` needs `sign`,
  a signer `signed by hmac.sha256(...)` needs `hmac`, a fetcher `fetch with browser(...)` needs `browser`, and a
  function `catalog books { ... }` needs the connector `catalog`. A word or a query of a feature the line does
  not name is `spec.not-in-uses`, reported at the word, once for each feature.
- A word that a feature takes from one it builds on stays its owner's. The block of a login by requests in `auth`
  takes the request words of `api` (`post`, `header`, `body`, `next` and others), so a text with such a login names
  `api` as well as `auth` ([Words a feature takes](README.md#words-a-feature-takes)).
- When dc checks a specification, each feature on the line must be one the server has (`spec.unknown-feature`, whose
  message names the features it has), in a version it reads (`spec.unknown-version`). `api` must always be named,
  `crawl` when the text has a crawl, `journey` when it has a journey, and `auth` when it has a login or a function that
  names one, also in a connector's block. A specification that fails here is checked no further. The parser reads the
  words of `api`, `crawl`, `journey` and `auth` by their tables, so it refuses a version of one of them it does not read
  at the `uses` line, before anything else is checked.
- A word of a later minor of its feature than the line names is `spec.later-word`, at the word: a text that names
  `api 1.1` and writes a word that came in `api 1.3` is not written for `api 1.1`
  ([Versions](README.md#versions)).
- No feature takes a word of the core or of another feature. dc refuses a query language, a provider of functions, a
  provider of signers, a fetcher or a connector whose name is a word of a built-in feature (`core`, `api`, `crawl`,
  `journey`, `auth`), a reserved word, or the name of a built-in feature. A fetcher may not be named `http`, the name of
  dc's own fetcher. Two providers that give the same name are refused too, also when they are of different kinds.

A version is a major and a minor: `1` is `1.0`, and `1.2` is major 1, minor 2. dc reads a text written for a version
of the same major and the same or an earlier minor. If the server has `jq 1.2`, it reads `uses jq 1` and
`uses jq 1.1`, and refuses `uses jq 1.3` and `uses jq 2`.

`POST /specifications/validate` reports these mistakes with their places. Here the text asks for a version of `jq`
the server does not have and a feature it does not have at all:

<!-- mistake: spec.unknown-version, spec.unknown-feature -->
```dc
specification Example "A feature dc does not have" {
  uses api 1, jq 2, yaml 1
  topic "example"

  get start "https://api.example.org/items" {
    store item
  }
}
```

```console
$ curl -i -H "$AUTH" -X POST $DC/specifications/validate \
    -H 'Content-Type: text/plain; charset=utf-8' --data-binary @uses.dc
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "spec.unknown-version",
      "address": null,
      "field": "uses[jq]",
      "range": null,
      "line": 2,
      "column": 15,
      "message": "dc has jq 1, which does not read jq 2: a version reads a text of its major, written for its minor or an earlier one"
    },
    {
      "severity": "ERROR",
      "code": "spec.unknown-feature",
      "address": null,
      "field": "uses[yaml]",
      "range": null,
      "line": 2,
      "column": 21,
      "message": "The feature yaml is not one dc has: it has api 1, crawl 1, journey 1, auth 1, css 1, jq 1, regex 1, xpath 1, browser 1, sharepoint 1"
    }
  ]
}
```

`$DC` is the address of the server and `$AUTH` the header with the [server's token](../glossary.md#servers-token),
as in the [REST API](../user/rest-api.md). The list of features in the message is that of the server image.

## Parameters and the topic

A specification's parameters are the values a task may give it, and its topic is where its run publishes.

### Parameters

A line `parameter name = value` declares a value that a [task](../glossary.md#task) may give, with its default.
Every function sees the parameters, and so do the topic, the source's URL and the source's headers.

The defaults are read once, when the run is made and before anything is sent, in the order they are written. Each
default is a [value](#values): a string is its text, filled in, a whole number is a whole number, `true` or `false` a
boolean, a setting is its text or nothing when it is not set, and a call is what its function gives.

A default may read the parameters written before it. A name that is not one of them refuses the specification
(`variable.unset`).

A parameter is never named `key`, the key of an item, nor `limit`, `read-ahead`, `debug` or `previous`, the names of
the [task settings](../glossary.md#task-settings) (`check.reserved-name`). Two parameters with the same name are
`model.duplicate-parameter`.

A parameter whose default reads a setting, makes a call or reads a secret is itself secret, and is masked wherever a
secret is.

```dc
specification Example "Parameters" {
  uses api 1, jq 1
  topic "example-${kind}"
  parameter kind     = "units"
  parameter pageSize = 20
  parameter path     = "/${kind}?size=${pageSize}"
  parameter region   = setting 'example.region'

  get start "https://api.example.org${path}&region=${region}" {
    header "X-Api.Version" = "1"
    items jq '.items[]' key jq '.id' {
      store item
    }
  }
}
```

### Values a task gives

A task gives a parameter a value with a query parameter of `PUT /tasks`, as in `PUT /tasks?kind=roles`
([Start a task](../user/rest-api.md#start-a-task)). An application that embeds dc gives them in Java
([Embedding](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md)).

A given value is text. It is read as the type of the parameter's default: a whole number, `true` or `false`, or any
text. It is never filled in, so a `${` in it is text, and the parameter's default is then not read at all. A name
the specification has no parameter of is refused (`variable.unknown-parameter`), and so is a value that the type
does not take (`variable.parameter-type`). `POST /specifications/validate` takes the same query parameters and
checks them in the same way.

A default that cannot be had fails the run before it starts. Such a default writes a name that holds nothing into
its text, or calls a function that fails. The message names the parameter and shows no value.

### The topic

`topic` is the [topic](../glossary.md#topic) the run publishes to. It is a template, and the parameters fill it in
when the run is made, as in `topic "acme-${kind}"`. One text therefore collects to one topic for each value
a task gives.

## Values

A value is one of the kinds below, and nothing in it runs as code.

- **A string**, `"..."`, is text with names and calls in it. `${name}` is the text of the value of the name, and
  `${provider.function(argument, ...)}` the text of what the function gives. The text around them is kept as it is.
- **A whole number**, `true` or `false`, is itself: a whole number or a boolean, as in `parameter pageSize = 20`.
- **`setting 'name'`** is the value of the configuration key `data.collector.settings.name` of the server, as text, or
  nothing when the key is not set. No other key of the configuration can be read. A setting is for what is not secret,
  such as a region or an id. [Values a specification reads](../user/configuration.md#values-a-specification-reads) tells
  how an operator sets one.
- **`secret 'name'`** is the text of the secret of that name in the server's secrets provider, read as UTF-8. It is
  described under [Secrets](#secrets).
- **A call**, `provider.function(argument, ...)`, is what a function of a deployment gives for its arguments
  ([Functions of a deployment](#functions-of-a-deployment)). An argument is a name, a raw literal (plain text that
  holds no `${`; `model.not-plain-text`), a whole number, `true`, `false` or a setting. An argument is never another
  call, a secret or a query. A call is a whole value, and each `${...}` in a string holds one.

A feature may take more where it takes a value. `api` takes a query in some places, and its `next` may add a whole
number to one ([api 1](api.md)). Nothing else computes with a value.

A string that must name something cannot be empty or blank, and neither can the name of a setting or a secret
(`model.blank-text`). A string value that holds the escaped `\${` is `model.escaped-placeholder`
([Strings](#strings)).

### How a value is written into a text

A text is written as it is. A number is written in decimal, without an exponent, and without a fraction when it is
whole (`5`, never `5.0`). A boolean is written `true` or `false`. A field that needs text and holds another value,
such as `header X-Size = 20`, is written so.

Nothing is never written. A name that holds nothing, a setting that is not set and a call that gives nothing fail
the step. The message names the field and the name, the setting or the function, and never a value:

```
The name nextPage in url is null: a null cannot be written into a text
```

A function that throws fails the step too. The message names the function and the class of what it threw, never the
message of the function.

### What a value sees

A value sees the names that stand where it stands, which the feature of that place defines. The parameters of the
specification are seen everywhere. In `api` the names of the step a value is in are seen as well
([api 1](api.md)). A read of a name that is not seen refuses the specification before it runs (`variable.unset`). A
setting is no name, and a setting that is not set is not found by the check; it fails the step that fills it in.

A value of a parameter given by a task, or a header given to the worker by an application, is used as it is. It is
never filled in, and a `${` in it is text.

### Secrets

`secret 'name'` reads a secret of the [secrets provider](../glossary.md#secrets-provider) the operator configures.
A [secret](../glossary.md#secret) goes only to the origins the operator binds it to, with the key
`data.collector.credentials.<name>.origins`.
[Secrets in a specification](../user/security.md#secrets-in-a-specification) tells how an operator binds
one. These rules hold:

- A specification that names a secret bound to no origin is refused when its run starts, before anything is sent.
  The message gives the place of the secret and its name.
- A request that reads a secret is checked before it is sent: its URL, its headers and its body, and also the
  requests of a login and the headers a login gives. A secret that may not go to the origin of the request fails it,
  with a message such as `The secret name may not go to https://host`.
- A secret is read directly, through a name that holds one, through a name whose default is made of one
  (`parameter auth = "Basic ${password}"`), and through an argument of a call (`${hash.sha(password)}`, where
  `password` is a parameter whose default is a secret).
- The secret is read into guarded memory only where the text of a request is filled in, and that memory is closed
  once the text is copied into the request. The run's variables hold the name of the secret, never its text.
- A parameter, a header, an argument or a value that reads a secret is masked as a secret header is. A secret is
  never written to the stream, a page mark, a topic, a content key, a state value or a query. It may not be part of
  the source's URL, an issuer or an origin, which fail instead with a message that the secret goes only into the URL,
  a header or the body of a request.
- A [dry run](../glossary.md#dry-run) reads no secret and shows `****` in its place.
- A secret that is not there, or a server without a secrets provider, fails the step with the name of the secret.

A secret is a whole value. A call reads one only through a name.

## Functions of a deployment

A deployment may add features of its own as [plug-ins](../glossary.md#plug-in): query languages, providers of functions,
providers of signers, fetchers and connectors. Each is a feature with a name and a version, and the `uses` line names
it, as in `uses api 1, sign 1`. `GET /language` lists the ones a server has, and `GET /language/<name>/<version>` gives
the JSON document of one ([The language](../user/rest-api.md#the-language)). [Plug-ins](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md) tells
how to write one.

A provider of functions gives functions that a value calls, as in `"${sign.hmac(body, 'key-id')}"`. dc checks
every call before the run:

| Code | Mistake |
|---|---|
| `spec.unknown-feature` | The `uses` line names a provider the server does not have. |
| `spec.not-in-uses` | A call names a provider that the `uses` line does not name. |
| `function.unknown` | A call names a function that its provider does not give. |
| `function.arguments` | A call gives another number of arguments than the function takes. |

Each call that does not fit is one diagnostic, at the value that holds it. Its message names the call and the
functions of the provider. `PUT /tasks` refuses such a specification with its diagnostics, and
`POST /specifications/validate` gives them without running anything
([Check a specification](../user/rest-api.md#check-a-specification)).

A provider of signers is a feature in the same way, as in `uses api 1, hmac 1`. Its signers sign the requests of
`api`, as in `signed by hmac.sha256(...)`, and [api 1](api.md#signers) tells how. Its arguments follow the rules of
a call's arguments, and its codes are `signer.unknown` and `signer.arguments`.

A fetcher is a feature too, as in `uses api 1, browser 1`. It fetches the requests of `api` that name it, as in
`fetch with browser(wait = 'load')`, and [api 1](api.md#fetchers) tells how. Its options follow the rules of a
call's arguments, and its codes are `fetch.unknown`, `fetch.options` and `fetch.credentials`.

A connector is a feature in the same way, as in `uses api 1, catalog 1`. It gives a function of its own
words, which dc reads by its tables, and [Connectors](README.md#connectors) tells how. Its codes are `connector.*` and
the connector's own.

## Mistakes

Each mistake dc finds in a text is a [diagnostic](../glossary.md#diagnostic). It has a code, the name of the file,
its place (the offsets in the text, and the line and the column of its start, counted from 1) and a message for
people. The parser gives codes that start with `syntax.`, and `spec.` for the conformance of a text to its `uses`
line. Every mistake of the text is an error, and the diagnostics come in the order of the text. The codes of the
core are under [Codes](#codes), and those of a feature in its own document.

This is where the parser reports a mistake:

- A run of characters that start no token, once, at its first character.
- A wrong placeholder at its `${`.
- A block whose `}` is missing (`syntax.unclosed-block`) where the next function or the end of the file starts,
  since nothing else ends a statement. A function starts with a function word first on its line that `=` does not
  follow.
- A line a block lacks at the block, a second line at the second, and two lines that exclude each other at the
  later.

A message says what was expected, with the words that fit, and what was found. In this text `store` is misspelt
on line 7, and the `}` of the `items` block is missing:

<!-- mistake: syntax.expected, syntax.unclosed-block -->
```dc
specification Example "Two mistakes" {
  uses api 1, jq 1
  topic "example"

  get first "https://api.example.org/a" {
    items jq '.items[]' key jq '.id' {
      sotre item
  }

  get second "https://api.example.org/b" {
    items jq '.items[]' key jq '.id' {
      store item
    }
  }
}
```

The parser reports both, each after the line and the column where it starts:

```
7:7: expected var, a step (call, items, each, store, process) or '}', found 'sotre'
10:3: expected '}' to close the request 'first' opened at 5:41, found 'get'
```

The first is `syntax.expected` and the second `syntax.unclosed-block`. The `}` on line 8 closes the `items` block,
so the request `first` is the block left open when the function `second` starts.

A message never shows the text of a string or a raw literal, because a specification may hold a secret there and a
diagnostic is sent back to callers and may be logged. Such a token is named by its kind, such as "a string". A word,
a name, a number or a sign is shown, at most 40 characters of it, with a control character written as its code
(`U+0007`).

After a mistake the parser goes on. It skips to the next statement of the block and reports the later mistakes too,
without those the first one causes.

`POST /specifications/validate` gives the diagnostics as JSON objects, and
[The diagnostic object](../user/rest-api.md#the-diagnostic-object) describes their fields. Its checks after the
parser give the codes of the features, such as `variable.*`, `check.*` and `query.*`.

## Limits

A text is input from outside, so the parser holds these limits:

- It reads the text once, in time linear in its length, and uses no regular expressions.
- `items` and `each` blocks nest in one another at most 64 deep (`syntax.too-deep`). No other recursion depends on
  the text.
- It reports at most 100 diagnostics for one text, then one that says the rest are not reported
  (`syntax.too-many-mistakes`), and stops reading.

## Formatting

A text has one layout, which dc's formatter prints. The layout does not depend on how the text was laid out: the
same tokens, comments and blank lines give the same text. It has no options and no line width. A text with a mistake
is never formatted. The formatter is part of dc's Java library
([Formatting a text](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md#formatting-a-text)); the server has no endpoint for it.

The rules:

1. **Indentation.** The content of a block is two spaces deeper than the line that opens it. The specification, and
   the comments before and after it, start in the first column.
2. **One statement per line.** A block's `{` ends the line that opens it, and its `}` stands on a line of its own at
   the level of that line, also when the block is empty. A statement is on one line however long it is, except the
   call of rule 4.
3. **Spaces.** One space stands between two tokens, except none before `,` and `)`, none after `(`, none between a
   function and the `(` of its call or of its parameters, none around the `..` of a range of codes, and none around
   the `.` of a call of a function (`sign.hmac(body, 'x')`). The bindings of a query are written
   `with { a, b = c }`.
4. **Calls.** A call with two or more arguments that each have a query (`name = query`) has each argument on a line
   of its own, one level deeper, each but the last followed by `,`, and its `)` on a line of its own at the level of
   the call. Any other call is on one line: one with no argument, with one argument, or with arguments that are names
   alone except at most one (`call download(folderId, file = key)`).
5. **Bodies.** A `body` is one statement on one line, its value after its encoding, also when the author wrote the
   value on the next line.
6. **Aligned parameters.** The `parameter` lines of a specification that follow one another make a run. Their names
   are padded to the longest name of the run, so that their `=` signs line up. A blank line, a comment on a line of
   its own or a line of another kind ends a run.
7. **Nothing else aligned.** Only the parameters of rule 6 are aligned. A `header`, a `claim`, the `var` lines of an
   items block, the entries of a `with` block, the lines of a login and the arguments of a call are not. Each has one
   space after each word.
8. **Blank lines.** Where the author wrote one or more blank lines between two statements, or before or after a
   comment on a line of its own, there is one. There is none at the start of the file, directly after a `{`,
   directly before a `}` or after the last line.
9. **Blank lines between functions.** One blank line always stands between the last header and the first function,
   and between two functions. When comments stand before a function, the blank line is before them.
10. **Comments on lines of their own.** A comment on a line of its own stays on a line of its own, in its order,
    indented as the statement after it, or as the content of the block when a `}` follows it.
11. **Comments at the end of a line.** A comment after the last token of a statement stays at the end of the
    statement's last line, one space after its last token. For a block, that is the line of its `}`.
12. **Comments inside a statement.** A comment after the `{` of a block stays at the end of that line. Every other
    comment between the tokens of a statement goes on a line of its own before the statement, after the comments
    that stand before it, in its order. The statement is printed on one line, so the place the comment had cannot
    be kept.
13. **As written.** Words, names, strings, raw literals, numbers and durations are printed as the author wrote
    them. Nothing is escaped again or changed. A comment is printed as written, without the white space at its end.
14. **Line ends.** Every line ends with `\n`, whatever the text used. No line ends with white space, and the file
    ends with exactly one `\n`.

Before and after (rules 1, 2, 3, 4, 6, 9, 11 and 12):

<!-- layout: before -->
```dc
specification EXAMPLE "Example" { uses api 1, jq 1 topic "example"
parameter pageSize = 20 // per page
parameter sort="name"
source "https://api.example.com" { header accept="application/json" }
    feed page "/items?page=${page}&size=${pageSize}&sort=${sort}" { start page = 1 items jq '.items[]' key jq '.id' {
  call item(id=jq '.id', name = jq '.name') }
next page = // the next page
  jq '.next' }
get item(id,name) "/items/${id}?name=${name}" {store item} }
```

```dc
specification EXAMPLE "Example" {
  uses api 1, jq 1
  topic "example"
  parameter pageSize = 20 // per page
  parameter sort     = "name"
  source "https://api.example.com" {
    header accept = "application/json"
  }

  feed page "/items?page=${page}&size=${pageSize}&sort=${sort}" {
    start page = 1
    items jq '.items[]' key jq '.id' {
      call item(
        id = jq '.id',
        name = jq '.name'
      )
    }
    // the next page
    next page = jq '.next'
  }

  get item(id, name) "/items/${id}?name=${name}" {
    store item
  }
}
```

## Blocks, slots and words

The tables below are written from the tables the parser reads, as the JSON document of the core is. A word's
"Written" column is the word and what follows it, in the notation of the [grammar](#grammar), with a block it opens
written as `"{" name-block "}"`.

### Blocks

<!-- generated blocks -->
| Block | What it is | Its lines, in order | Has one at least of |
|---|---|---|---|
| `file` | A text: one specification, and the comments and blank lines around it. | the specification |  |
| `specification` | What a specification is: its uses line first, then its headers, then its functions, at least one; the features give the words of its headers and of its functions. | the uses line, then the headers, then the functions | a function |
<!-- end generated blocks -->

### Slots

A slot is what an author writes in a part of a statement. A feature may define more slots, and
[`api 1`](api.md#slots) does.

<!-- generated slots -->
| Slot | What is written there |
|---|---|
| `name` | A name: an ASCII letter or \_, then ASCII letters, digits, \_ and -. |
| `data-name` | A name another system reads, of a header, a claim, a part or an entry: a name, or a string of plain text that is not empty and holds no control character. |
| `string` | A string "...": text with ${name} and ${provider.function(...)} in it; the escapes are \\", \\\\, \\$, \\n, \\r and \\t. |
| `raw` | A raw literal '...': a query, the name of a setting or of a secret, or a text argument of a call; nothing in it is an escape, and a ' in it is written ''. |
| `number` | A whole number, from the smallest to the largest long; a - before it makes it negative. |
| `duration` | A whole number and a unit, ms, s, m or h, without a space: 15s. |
| `value` | A string, a whole number, true, false, setting '...', secret '...', or a call of a function of a provider, provider.function(argument, ...). |
| `call-argument` | An argument of a call: a name, a raw literal, a whole number, true, false or setting '...'; never another call. |
| `function` | The name of a function of a provider. |
| `version` | A version: a major, and a . and a minor when the minor is not 0, such as 1 or 1.2. |
<!-- end generated slots -->

### Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `specification` | `file`, the specification | `"specification" name string "{" specification-block "}"` | required; once | The specification: its id, its name, and its lines in a block. A file holds one. |
| `uses` | `specification`, the uses line | `"uses" name version { "," name version }` | required; once | The features the text uses, each with its version; the first line of the specification. The core is never named: every text is the core. |
| `topic` | `specification`, the headers | `"topic" string` | required; once | The topic the run publishes to. |
| `parameter` | `specification`, the headers | `"parameter" name "=" value` |  | A value a task may give, with its default; every function sees it. |
| `setting` | a value | `"setting" raw` |  | The value of a setting of the worker's configuration, as text, or nothing when it is not set; for what is not secret. |
| `secret` | a value | `"secret" raw` |  | A secret of the worker's secrets provider, as text: read into guarded memory where a text is filled in, and secret wherever it goes. A value, never an argument of a call. |
| `true` | a value | `"true"` |  | The boolean true. |
| `false` | a value | `"false"` |  | The boolean false. |
<!-- end generated words -->

## Codes

The codes of the diagnostics the core can give: the parser's mistakes (`syntax.*`), the conformance of a text
(`spec.*`), what the model of a specification cannot hold (`model.*`), and what a value reads (`variable.*`).

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `syntax.unexpected-character` | A character that starts no token, such as #, or a $ outside a string. |
| `syntax.unclosed-string` | A string whose closing " is missing before the end of its line. |
| `syntax.unclosed-literal` | A raw literal whose closing ' is missing before the end of its line. |
| `syntax.unknown-escape` | A backslash in a string that is not \\", \\\\, \\$, \\n, \\r or \\t. |
| `syntax.unknown-unit` | A duration whose unit is not ms, s, m or h. |
| `syntax.number-too-large` | A whole number larger or smaller than a long holds. |
| `syntax.expected` | Something else stands where the grammar expects a word, a name, a value or a sign. |
| `syntax.placeholder` | A ${ in a string that does not hold one name, or one call, and its }. |
| `syntax.placeholder-in-name` | A name written as a string that holds a placeholder. |
| `syntax.invalid-name` | A name written as a string that is empty or holds a control character. |
| `syntax.unclosed-block` | A block whose closing } is missing. |
| `syntax.out-of-order` | A line of a later section of its block before a line of an earlier one. |
| `syntax.missing` | A block without a line it must have, or without any word of the group it has one of at least. |
| `syntax.repeated` | A second line of a word that stands once in its block. |
| `syntax.excluded` | Two lines of a block that may not stand together. |
| `syntax.not-yet-supported` | A word kept for a later version, where a statement is expected. |
| `syntax.second-specification` | A second specification in the file. |
| `syntax.after-end` | Text after the } that closes the specification. |
| `syntax.too-deep` | Items and each blocks nested in one another deeper than 64. |
| `syntax.too-many-mistakes` | The last diagnostic of a text with more than 100 mistakes: the rest are not reported. |
| `spec.missing-uses` | The first line of the specification is not its uses line. |
| `spec.duplicate-feature` | A feature named twice on the uses line. |
| `spec.core-named` | The core named on the uses line; every text is the core. |
| `spec.not-in-uses` | A word, a query language, a provider of functions, a provider of signers or a fetcher of a feature the uses line does not name. |
| `spec.unknown-feature` | A feature the server does not have; the message names those it has. |
| `spec.unknown-version` | A version of a feature the server does not read; the message names the version it has. |
| `spec.later-word` | A word of a later minor version of its feature than the uses line names. |
| `model.duplicate-parameter` | Two parameters of the specification, or of a function, with the same name. |
| `model.escaped-placeholder` | A string that holds an escaped ${. |
| `model.not-plain-text` | A placeholder where the text is plain text, or a ${ in a text argument of a call. |
| `model.blank-text` | An empty or blank string where a name or a text is needed, or the blank name of a setting or of a secret. |
| `variable.unset` | A value reads a name that is not seen where it stands. |
| `variable.unknown-parameter` | A task gives a value for a parameter the specification does not have. |
| `variable.parameter-type` | A task gives a parameter a value its type does not take. |
<!-- end generated codes -->
