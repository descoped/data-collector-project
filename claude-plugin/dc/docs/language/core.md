---
title: "core 1"
description: >-
  The core of every specification: tokens, blocks, the uses line, parameters, values, diagnostics, formatting.
order: 1
---

# core 1: the core of the specification language

<!-- generated about -->
| | |
|---|---|
| Feature | `core` |
| Version | 1 |
| Kind | core |
| Uses line | never named: every specification uses the core |
| JSON document | [`core-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/core-1.json) |
<!-- end generated about -->

This document is the reference for the core of dc's specification language. The core is the part every
[specification](../glossary.md#specification) shares, regardless of what it collects. It covers the grammar, the
characters and tokens, the syntax of statements and blocks, the `uses` line and its conformance rules, parameters and
the topic, values, plug-in features, the diagnostics dc reports, and the canonical formatting. It is for people who
write specifications and for those who build tools that parse them.

The core has no HTTP, no feed and no query language. Those belong to [features](../glossary.md#feature), each with its
own document ([The specification language](README.md)). A specification never names the core on its `uses` line, because
every specification uses the core.

- [An example](#an-example)
- [Grammar](#grammar)
- [Lexical rules](#lexical-rules)
- [Statements and blocks](#statements-and-blocks)
- [The uses line and conformance](#the-uses-line-and-conformance)
- [Parameters and the topic](#parameters-and-the-topic)
- [Values](#values)
- [Plug-in features](#plug-in-features)
- [Diagnostics](#diagnostics)
- [Limits](#limits)
- [Formatting](#formatting)
- [Blocks, slots and keywords](#blocks-slots-and-keywords)
- [Codes](#codes)

## An example

This specification collects the Acme API's orders that changed since a given time, page by page, and stores each order:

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

The core defines the `specification` block, the `uses` line, `topic`, `parameter` and strings. The keywords `source`,
`header`, `feed`, `start`, `items`, `store`, `next` and `carry` belong to [`api 1`](api.md), and `jq '...'` is a query
of [`jq 1`](jq.md). [Collecting from an API](../user/specifications.md#carried-values-for-the-next-pass) runs it.

## Grammar

The grammar is written in EBNF: `[ ... ]` is optional, `{ ... }` repeats zero or more times, `|` separates alternatives,
and a quoted word or sign is literal. `name`, `string`, `raw` and `integer` are the tokens that the [lexical
rules](#lexical-rules) below define.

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

The core defines no `function`, so a specification needs a feature that defines one. The features extend this grammar:

- [`api 1`](api.md#grammar) adds `source` to `header` and defines `function`.
- [`crawl 1`](crawl.md#grammar) and [`journey 1`](journey.md#grammar) each add a kind of `function`.
- [`auth 1`](auth.md#grammar) adds a login to `header`, and an `auth` line to requests, feeds, crawls, a journey's
  requests and a login's requests.
- Each query language defines a `term` of a query.
- Each [connector](README.md#connectors) adds a kind of `function`, parsed from its tables.

### Names that another system reads

A `data-name` is the name of a header, a claim, a part or an entry of a store's state. dc sends it to another system, or
that system reads it, so it need not be a valid name in the language. It is a name or a string, as in
`header "X-Api.Version" = "1"` and `claim "https://example.org/role" = "reader"`. Such a string is plain text. It
contains no placeholder (`syntax.placeholder-in-name`; a `$` before `{` is written `\$`), it is not empty, and it
contains no control character, not even one written as an escape (`syntax.invalid-name`).

Every other name, of a function, a parameter, a variable, a login, a paging value, a binding, an argument or a query
language, follows the rules of [Names and keywords](#names-and-keywords), and a string in its place is an error.

## Lexical rules

The lexer splits the source into tokens. Whitespace and line ends separate tokens and have no other meaning. A line ends
at `\n` or at `\r\n`. No token spans a line end.

### Comments

A comment starts with `//` and runs to the end of the line. A `//` inside a string or a raw literal is part of it and
does not start a comment. The language has no multi-line comments. The formatter keeps every comment
([Formatting](#formatting)).

### Names and keywords

A name (identifier) starts with an ASCII letter or `_`, followed by ASCII letters, digits, `_` and `-`. Examples are
`loop-pages-until-done`, `ACME-ORDERS` and `Content-Type`. A name may end with `-`, and `a-1` is one name.

Keywords are contextual. Every keyword can also be used as a name, as in `store file`, `header accept` or a function
named `items`. A word is a keyword only where the grammar expects it.

### Strings

A string is written in double quotes, `"..."`, and is a template: text with placeholders. The escapes are `\"`, `\\`,
`\$`, `\n` (a line feed), `\r` (a carriage return) and `\t` (a tab). Any other backslash is the error
`syntax.unknown-escape`.

A string can contain a line break only as an escape, so a two-line body is written `"line one\nline two"`. A string that
is not closed on its line is `syntax.unclosed-string`, reported at its start. It ends at the line end, so the lexer
reads the next line normally.

A placeholder is `${name}` or `${provider.function(argument, ...)}`. It must be on the same line as its string and
contains one name, or one function call, and its `}`. An argument of such a call is a name, a raw literal, a whole
number, `true`, `false` or `setting '...'`. Spaces are allowed only after a `,` and between `setting` and its quote.

Anything else after `${` is the error `syntax.placeholder`, reported at the `${`, and the rest of the string is read as
text. A `"` inside a raw literal of a placeholder belongs to the raw literal.

A `$` that is not followed by `{` is literal. The escape `\$` writes a literal `$` before `{`, as in a [name that
another system reads](#names-that-another-system-reads).

Not finished: a string that is a value cannot yet contain a literal `${`. The lexer accepts `\${`, and the model reader
refuses it in a value with `model.escaped-placeholder`.

### Raw literals

A raw literal is written in single quotes, `'...'`. It contains a query, the name of a setting or of a secret, or a text
argument of a call. It has no escapes or placeholders, and a `'` in it is written `''`. A raw literal has no escape for
a line break; a query uses its own language's escape. A raw literal that is not closed on its line is
`syntax.unclosed-literal`.

### Numbers, durations and versions

A number is an integer, from the smallest to the largest 64-bit integer (`-9223372036854775808` to
`9223372036854775807`), and may start with `-`, as in `20` and `-1`. A number outside that range is
`syntax.number-too-large`. A `-` belongs to a number only when a digit follows it. Inside a name it is part of the name,
and by itself it is the sign `-`.

A duration is a number followed by a unit, without a space between them: `500ms`, `15s`, `2m`, `1h`. The units
are `ms`, `s`, `m` and `h`, and any other is `syntax.unknown-unit`.

A range of status codes such as `200..206` is a number, the sign `..` and a number.

A version on the `uses` line is a major and, when the minor is not 0, a `.` and the minor: `1`, `1.2`.

### Booleans and signs

Where a value is expected, `true` and `false` are the booleans.

The signs are `{`, `}`, `(`, `)`, `=`, `,`, `|`, `+`, `-`, `.`, `..`, `<`, `<=`, `>`, `>=` and `!=`. A `.` separates a
provider from its function in a call, as in `sign.hmac(body)`. A character that starts no token, such as `#` or a `$`
outside a string, is `syntax.unexpected-character`. A run of such characters is reported once.

## Statements and blocks

Every statement except an entry starts with a keyword, so the grammar needs no line ends. An entry is a line of a block
that starts with a name the author chooses, such as `title = "${title}"` in the state of a `store`. The lines between a
`{` and its `}` are a block. Every line of a block starts with a keyword allowed in that block, and a block's keywords
belong to the feature that defines it.

Each feature's [keyword table](#blocks-slots-and-keywords) lists, for each keyword, the block where it is allowed and
what follows it. The parser reads the same tables and enforces these rules:

- **Order.** A block's lines are grouped in sections, in the order the block specifies. A specification has its `uses`
  line first, then its headers, then its functions. A line of a later section before a line of an earlier one is
  `syntax.out-of-order`, an error like every diagnostic of the parser. The parser still parses the line and continues,
  so later errors are reported too.
- **Required.** A block without a required line is `syntax.missing`, reported at the block, such as a specification
  without its `uses` line or its `topic`. A block that requires at least one keyword of a group and has none is the same
  error, such as a specification without a function.
- **Once.** A second line of a keyword that is allowed once in its block is `syntax.repeated`, reported at the second
  line, such as a second `topic`.
- **Excludes.** Two mutually exclusive lines in a block are `syntax.excluded`, reported at the later line.

A file contains one specification. A second one is `syntax.second-specification`, and text after the `}` that closes the
specification is `syntax.after-end`. Comments and blank lines are allowed before and after it.

### Reserved keywords

These keywords are reserved for later versions of the language:

<!-- generated reserved -->
`delay`, `backoff`, `if`, `else`, `poll`, `fragment`, `use`
<!-- end generated reserved -->

Where a statement is expected, each is refused as not yet supported (`syntax.not-yet-supported`). Elsewhere they are
ordinary names.

## The uses line and conformance

The first line of every specification is its `uses` line. It names each feature the specification uses, with its
[version](README.md#versions):

<!-- fragment -->
```dc
uses api 1, jq 1
topic "acme-orders"
```

Conformance is strict, because dc collects data and a guess is worse than a refusal. These are the rules:

- A specification whose first line is not its `uses` line is `spec.missing-uses`. A feature named twice is
  `spec.duplicate-feature`. The core named on the line is `spec.core-named`.
- A specification uses a feature only when its `uses` line names it. A keyword of `api` needs `api`, a crawl needs
  `crawl`, a journey needs `journey`, a login needs `auth`, a query in `xpath` needs `xpath`, a call `sign.hmac(...)`
  needs `sign`, a signer `signed by hmac.sha256(...)` needs `hmac`, a fetcher `fetch with browser(...)` needs `browser`,
  and a function `catalog books { ... }` needs the connector `catalog`. A keyword or a query of a feature the line does
  not name is `spec.not-in-uses`, reported at the keyword, once for each feature.
- A keyword that a feature takes from a feature it builds on still belongs to its owner. The block of a login by
  requests in `auth` takes the request keywords of `api` (`post`, `header`, `body`, `next` and others), so a
  specification with such a login names `api` as well as `auth` ([Keywords a feature
  takes](README.md#keywords-a-feature-takes)).
- When dc validates a specification, the server must have each feature on the line (`spec.unknown-feature`, whose
  message names the features it has), in a version it can read (`spec.unknown-version`). `api` must always be named,
  `crawl` when the specification has a crawl, `journey` when it has a journey, and `auth` when it has a login or a
  function that names one, also in a connector's block. A specification that fails here is validated no further. The
  parser parses the keywords of `api`, `crawl`, `journey` and `auth` from their tables, so it refuses an unreadable
  version of one of them at the `uses` line, before anything else is validated.
- A keyword introduced in a later minor version of its feature than the line names is `spec.later-word`, reported at the
  keyword: a specification that names `api 1.1` and uses a keyword introduced in `api 1.3` is not written for `api 1.1`
  ([Versions](README.md#versions)).
- No feature takes a keyword of the core or of another feature as its name. dc refuses a query language, a function
  provider, a signer provider, a fetcher or a connector whose name is a keyword of a built-in feature (`core`, `api`,
  `crawl`, `journey`, `auth`), a reserved keyword, or the name of a built-in feature. A fetcher may not be named `http`,
  the name of dc's own fetcher. Two providers with the same name are refused too, even when they are of different kinds.

A version is a major and a minor number: `1` is `1.0`, and `1.2` is major 1, minor 2. dc accepts a specification written
for a version with the same major and the same or an earlier minor. If the server has `jq 1.2`, it accepts `uses jq 1`
and `uses jq 1.1`, and refuses `uses jq 1.3` and `uses jq 2`.

`POST /specifications/validate` reports these errors with their locations. Here the specification requests a version of
`jq` the server does not have and a feature it does not have at all:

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
      "message": "dc has jq 1, which does not parse jq 2: a version parses a specification of its major, written for its minor or an earlier one"
    },
    {
      "severity": "ERROR",
      "code": "spec.unknown-feature",
      "address": null,
      "field": "uses[yaml]",
      "range": null,
      "line": 2,
      "column": 21,
      "message": "The feature yaml is not a feature dc has: it has api 1, crawl 1, journey 1, auth 1, css 1, jq 1, regex 1, xpath 1, browser 1, sharepoint 1"
    }
  ]
}
```

`$DC` is the server's address and `$AUTH` the header with the [server's token](../glossary.md#servers-token), as in the
[REST API](../user/rest-api.md). The message lists the features of the server image.

## Parameters and the topic

A specification's parameters are the values a task may set, and its topic is where its run publishes.

### Parameters

A line `parameter name = value` declares a value that a [task](../glossary.md#task) may set, with its default.
Parameters are visible to every function, and to the topic, the source's URL and the source's headers.

The defaults are evaluated once, when the run is created and before anything is sent, in declaration order. Each default
is a [value](#values): a string is its interpolated text, a whole number is a whole number, `true` or `false` a boolean,
a setting is its text or nothing when it is not set, and a call is the function's result.

A default may read the parameters declared before it. Reading any other name refuses the specification
(`variable.unset`).

A parameter is never named `key`, the key of an item, nor `limit`, `read-ahead`, `debug` or `previous`, the names of the
[task settings](../glossary.md#task-settings) (`check.reserved-name`). Two parameters with the same name are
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

### Values from a task

A task sets a parameter's value with a query parameter of `PUT /tasks`, as in `PUT /tasks?kind=roles` ([Start a
task](../user/rest-api.md#start-a-task)). An application that embeds dc passes them in Java
([Embedding](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md)).

A task's value is a string. It is parsed as the type of the parameter's default: a whole number, `true` or `false`, or
any string. It is never interpolated, so a `${` in it is literal, and the parameter's default is then not evaluated at
all. A name that is not one of the specification's parameters is refused (`variable.unknown-parameter`), and so is a
value that does not parse as the type (`variable.parameter-type`). `POST /specifications/validate` accepts the same
query parameters and validates them in the same way.

A default that cannot be evaluated fails the run before it starts. Such a default interpolates a name that has no value,
or calls a function that fails. The message names the parameter and shows no value.

### The topic

`topic` is the [topic](../glossary.md#topic) the run publishes to. It is a template, interpolated with the parameters
when the run is created, as in `topic "acme-${kind}"`. One specification therefore collects to a separate topic for each
value a task sets.

## Values

A value is one of the kinds below, and none of them executes code.

- **A string**, `"..."`, is a template with names and calls. `${name}` is replaced by the name's value as text, and
  `${provider.function(argument, ...)}` by the function's result as text. The rest of the string is kept as it is.
- **A whole number**, `true` or `false`, is a literal: an integer or a boolean, as in `parameter pageSize = 20`.
- **`setting 'name'`** is the value of the server's configuration key `data.collector.settings.name`, as text, or
  nothing when the key is not set. No other configuration key can be read. Use a setting for values that are not secret,
  such as a region or an id. [Values a specification reads](../user/configuration.md#values-a-specification-reads)
  describes how an operator sets one.
- **`secret 'name'`** is the text of the secret of that name in the server's secrets provider, decoded as UTF-8. It is
  described under [Secrets](#secrets).
- **A call**, `provider.function(argument, ...)`, is the result of a plug-in function for its arguments ([Plug-in
  features](#plug-in-features)). An argument is a name, a raw literal (plain text that contains no `${`;
  `model.not-plain-text`), a whole number, `true`, `false` or a setting. An argument is never another call, a secret or
  a query. A call is a whole value, and each `${...}` in a string contains one.

A feature may accept more where it accepts a value. `api` accepts a query in some places, and its `next` may add a whole
number to one ([api 1](api.md)). Nothing else computes with a value.

A string that must name something cannot be empty or blank, and neither can the name of a setting or a secret
(`model.blank-text`). A string value that contains the escaped `\${` is `model.escaped-placeholder`
([Strings](#strings)).

### String conversion

A string is inserted as it is. A number is written in decimal, without an exponent, and without a fraction when it is
whole (`5`, never `5.0`). A boolean is written `true` or `false`. A field that requires a string and receives another
type, such as `header X-Size = 20`, converts it in the same way.

A missing value is never written. A name with no value, a setting that is not set and a call that returns nothing fail
the step. The message names the field and the name, the setting or the function, and never a value:

```
The name nextPage in url is null: a null cannot be written into a string
```

A function that throws fails the step too. The message names the function and the class of the exception, never the
function's message.

### Scope

A value can read the names that are in scope at its location, which the feature of that location defines. The
specification's parameters are in scope everywhere. In `api` the names of the enclosing step are in scope as well ([api
1](api.md)). Reading a name that is not in scope refuses the specification before it runs (`variable.unset`). A setting
is not a name, and validation does not detect an unset setting; it fails the step that reads it.

A parameter value from a task, or a header that an application passes to the worker, is used as it is. It is never
interpolated, and a `${` in it is literal.

### Secrets

`secret 'name'` reads a secret of the [secrets provider](../glossary.md#secrets-provider) the operator configures. A
[secret](../glossary.md#secret) is sent only to the origins the operator binds it to, with the key
`data.collector.credentials.<name>.origins`. [Secrets in a
specification](../user/security.md#secrets-in-a-specification) describes how an operator binds one. These rules apply:

- A specification that names a secret bound to no origin is refused when its run starts, before anything is sent. The
  message contains the secret's location and its name.
- A request that reads a secret is checked before it is sent: its URL, its headers and its body, and also a login's
  requests and the headers a login provides. A secret that is not bound to the request's origin fails the request, with
  a message such as `The secret name may not go to https://host`.
- A secret is read directly, through a name that contains one, through a name whose default is built from one
  (`parameter auth = "Basic ${password}"`), and through an argument of a call (`${hash.sha(password)}`, where `password`
  is a parameter whose default is a secret).
- The secret is read into guarded memory only where a request's string is interpolated, and that memory is closed once
  the string is copied into the request. The run's variables contain the secret's name, never its text.
- A parameter, a header, an argument or a value that reads a secret is masked like a secret header. A secret is never
  written to the stream, a page mark, a topic, a content key, a state value or a query. It may not be part of the
  source's URL, an issuer or an origin. These fail instead with a message that the secret goes only into the URL, a
  header or the body of a request.
- A [dry run](../glossary.md#dry-run) reads no secret and shows `****` in its place.
- A missing secret, or a server without a secrets provider, fails the step with the name of the secret.

A secret is a whole value. A call reads one only through a name.

## Plug-in features

A deployment may add its own features as [plug-ins](../glossary.md#plug-in): query languages, function providers, signer
providers, fetchers and connectors. Each is a feature with a name and a version, and the `uses` line names it, as in
`uses api 1, sign 1`. `GET /language` lists those a server has, and `GET /language/<name>/<version>` returns the JSON
document of one ([The language](../user/rest-api.md#the-language)). [Plug-ins](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md) describes how to
write one.

A function provider supplies functions that a value calls, as in `"${sign.hmac(body, 'key-id')}"`. dc validates every
call before the run:

| Code | Error |
|---|---|
| `spec.unknown-feature` | The `uses` line names a provider the server does not have. |
| `spec.not-in-uses` | A call names a provider that the `uses` line does not name. |
| `function.unknown` | A call names a function that its provider does not have. |
| `function.arguments` | A call passes a different number of arguments than the function takes. |

Each invalid call is one diagnostic, at the value that contains it. Its message names the call and the provider's
functions. `PUT /tasks` refuses such a specification with its diagnostics, and `POST /specifications/validate` returns
them without running anything ([Check a specification](../user/rest-api.md#check-a-specification)).

A signer provider is a feature in the same way, as in `uses api 1, hmac 1`. Its signers sign the requests of `api`, as
in `signed by hmac.sha256(...)`, and [api 1](api.md#signers) describes how. A signer's arguments follow the rules of a
call's arguments, and its codes are `signer.unknown` and `signer.arguments`.

A fetcher is a feature too, as in `uses api 1, browser 1`. It fetches the requests of `api` that name it, as in
`fetch with browser(wait = 'load')`, and [api 1](api.md#fetchers) describes how. Its options follow the rules of a
call's arguments, and its codes are `fetch.unknown`, `fetch.options` and `fetch.credentials`.

A connector is a feature in the same way, as in `uses api 1, catalog 1`. It provides a function with its own keywords,
which dc parses from its tables, and [Connectors](README.md#connectors) describes how. Its codes are `connector.*` and
the connector's own.

## Diagnostics

Each error dc finds in a specification is a [diagnostic](../glossary.md#diagnostic). It has a code, the file name, its
location (the character offsets, and the line and column of its start, counted from 1) and a human-readable message. The
parser reports codes that start with `syntax.` for syntax errors, and `spec.` for conformance to the `uses` line. Every
diagnostic of the parser is an error, and the diagnostics are listed in source order. The core's codes are under
[Codes](#codes), and a feature's codes are in its own document.

The parser reports an error at these locations:

- A run of characters that start no token, once, at its first character.
- An invalid placeholder at its `${`.
- A block whose `}` is missing (`syntax.unclosed-block`) where the next function or the end of the file starts, because
  nothing else ends a statement. A function starts with a function keyword, first on its line, that is not followed by
  `=`.
- A missing line at its block, a duplicate line at the second occurrence, and two mutually exclusive lines at the later
  one.

A message states what was expected, listing the keywords that fit, and what was found. In this specification `store` is
misspelt on line 7, and the `}` of the `items` block is missing:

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

The parser reports both, each with the line and column where it starts:

```
7:7: expected var, a step (call, items, each, store, process) or '}', found 'sotre'
10:3: expected '}' to close the request 'first' opened at 5:41, found 'get'
```

The first is `syntax.expected` and the second `syntax.unclosed-block`. The `}` on line 8 closes the `items` block, so
the request `first` is the block still open when the function `second` starts.

A message never shows the content of a string or a raw literal, because it may contain a secret and a diagnostic is
returned to callers and may be logged. Such a token is named by its kind, such as "a string". A keyword, a name, a
number or a sign is shown, truncated to 40 characters, with a control character written as its code point (`U+0007`).

After an error the parser recovers. It skips to the next statement of the block and reports later errors too, without
those that the first one causes.

`POST /specifications/validate` returns the diagnostics as JSON objects, and [The diagnostic
object](../user/rest-api.md#the-diagnostic-object) describes their fields. The validation that follows parsing reports
the features' codes, such as `variable.*`, `check.*` and `query.*`.

## Limits

A specification is untrusted input, so the parser enforces these limits:

- It reads the source once, in time linear in its length, and uses no regular expressions.
- `items` and `each` blocks nest at most 64 deep (`syntax.too-deep`). No other recursion depends on the input.
- It reports at most 100 diagnostics for one specification, then one that says the rest are not reported
  (`syntax.too-many-mistakes`), and stops parsing.

## Formatting

A specification has one canonical layout, which dc's formatter prints. The output does not depend on the input's layout:
the same tokens, comments and blank lines give the same output. The formatter has no options and no line width. A
specification with an error is never formatted. The formatter is part of dc's Java library ([Formatting a
text](https://github.com/descoped/data-collector-project/blob/master/docs/developer/embedding.md#formatting-a-text)); the server has no endpoint for it.

The rules:

1. **Indentation.** The content of a block is indented two spaces further than the line that opens it. The
   specification, and the comments before and after it, start in the first column.
2. **One statement per line.** A block's `{` ends the line that opens it, and its `}` is on its own line at that line's
   indentation, also when the block is empty. A statement is on one line regardless of its length, except the call of
   rule 4.
3. **Spaces.** One space separates two tokens, except none before `,` and `)`, none after `(`, none between a function
   and the `(` of its call or of its parameters, none around the `..` of a range of codes, and none around the `.` of a
   function call (`sign.hmac(body, 'x')`). The bindings of a query are written `with { a, b = c }`.
4. **Calls.** A call with two or more arguments that each have a query (`name = query`) puts each argument on its own
   line, one level deeper, each but the last followed by `,`, and its `)` on its own line at the call's indentation. Any
   other call is on one line: one with no argument, with one argument, or with arguments that are all plain names except
   at most one (`call download(folderId, file = key)`).
5. **Bodies.** A `body` is one statement on one line, its value after its encoding, even when the author wrote the value
   on the next line.
6. **Aligned parameters.** Consecutive `parameter` lines of a specification form a run. Their names are padded to the
   longest name of the run, so that their `=` signs align. A blank line, a comment on its own line or a line of another
   kind ends a run.
7. **Nothing else aligned.** Only the parameters of rule 6 are aligned. A `header`, a `claim`, the `var` lines of an
   items block, the entries of a `with` block, the lines of a login and the arguments of a call are not. Each has one
   space after each word.
8. **Blank lines.** Where the author wrote one or more blank lines between two statements, or before or after a comment
   on its own line, there is one. There is none at the start of the file, directly after a `{`, directly before a `}` or
   after the last line.
9. **Blank lines between functions.** There is always one blank line between the last header and the first function, and
   between two functions. When comments precede a function, the blank line is before them.
10. **Own-line comments.** A comment on its own line stays on its own line, in its order, indented like the statement
    after it, or like the content of the block when a `}` follows it.
11. **Trailing comments.** A comment after the last token of a statement stays at the end of the statement's last line,
    one space after its last token. For a block, that is the line of its `}`.
12. **Comments inside a statement.** A comment after the `{` of a block stays at the end of that line. Every other
    comment between the tokens of a statement moves to its own line before the statement, after the comments that
    precede it, in its order. The statement is printed on one line, so the comment's position cannot be kept.
13. **As written.** Keywords, names, strings, raw literals, numbers and durations are printed as the author wrote them.
    Nothing is re-escaped or changed. A comment is printed as written, without trailing whitespace.
14. **Line ends.** Every line ends with `\n`, regardless of the line ends in the input. No line ends with whitespace,
    and the file ends with exactly one `\n`.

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

## Blocks, slots and keywords

The tables below are generated from the tables the parser reads, like the core's JSON document. A keyword's "Written"
column shows the keyword and what follows it, in the notation of the [grammar](#grammar), with a block it opens written
as `"{" name-block "}"`.

### Blocks

<!-- generated blocks -->
| Block | Description | Lines, in order | Requires at least one |
|---|---|---|---|
| `file` | A file: one specification, and the comments and blank lines around it. | the specification |  |
| `specification` | A specification: its uses line first, then its headers, then its functions, at least one. The features define the keywords of its headers and functions. | the uses line, then the headers, then the functions | a function |
<!-- end generated blocks -->

### Slots

A slot is a part of a statement that the author fills in. A feature may define more slots, and [`api 1`](api.md#slots)
does.

<!-- generated slots -->
| Slot | Value |
|---|---|
| `name` | A name: an ASCII letter or \_, then ASCII letters, digits, \_ and -. |
| `data-name` | A header, claim, part or entry name, which another system reads: a name, or a non-empty plain string without control characters. |
| `string` | A string "...", which can contain ${name} and ${provider.function(...)}; the escapes are \\", \\\\, \\$, \\n, \\r and \\t. |
| `raw` | A raw literal '...': a query, a setting or secret name, or a string argument of a call. It has no escapes, and a ' in it is written ''. |
| `number` | A whole number in the range of a long; a leading - makes it negative. |
| `duration` | A whole number and a unit, ms, s, m or h, without a space: 15s. |
| `value` | A string, a whole number, true, false, setting '...', secret '...', or a provider function call, provider.function(argument, ...). |
| `call-argument` | A call argument: a name, a raw literal, a whole number, true, false or setting '...'; never another call. |
| `function` | The name of a provider's function. |
| `version` | A version: a major number, followed by . and a minor number when the minor is not 0, such as 1 or 1.2. |
<!-- end generated slots -->

### Keywords

<!-- generated words -->
| Keyword | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|
| `specification` | `file`, the specification | `"specification" name string "{" specification-block "}"` | required; once | The specification: its id, its name, and its lines in a block. A file contains one. |
| `uses` | `specification`, the uses line | `"uses" name version { "," name version }` | required; once | The features the specification uses, each with its version; the first line of the specification. The core is never named: every specification uses the core. |
| `topic` | `specification`, the headers | `"topic" string` | required; once | The topic the run publishes to. |
| `parameter` | `specification`, the headers | `"parameter" name "=" value` |  | A value a task may set, with its default; every function can read it. |
| `setting` | a value | `"setting" raw` |  | The value of a setting in the worker's configuration, as a string, or no value when it is not set; for values that are not secret. |
| `secret` | a value | `"secret" raw` |  | A secret from the worker's secrets provider, as a string: read into guarded memory where it is substituted, and secret wherever it is used. A value, never a call argument. |
| `true` | a value | `"true"` |  | The boolean true. |
| `false` | a value | `"false"` |  | The boolean false. |
<!-- end generated words -->

## Codes

The codes of the diagnostics the core can report: the parser's syntax errors (`syntax.*`), conformance (`spec.*`), what
the model of a specification cannot represent (`model.*`), and what a value reads (`variable.*`).

<!-- generated codes -->
| Code | Meaning |
|---|---|
| `syntax.unexpected-character` | A character that starts no token, such as #, or a $ outside a string. |
| `syntax.unclosed-string` | A string without its closing " before the end of its line. |
| `syntax.unclosed-literal` | A raw literal without its closing ' before the end of its line. |
| `syntax.unknown-escape` | A backslash in a string that is not \\", \\\\, \\$, \\n, \\r or \\t. |
| `syntax.unknown-unit` | A duration whose unit is not ms, s, m or h. |
| `syntax.number-too-large` | A whole number outside the range of a long. |
| `syntax.expected` | The parser found something else where the grammar expects a keyword, a name, a value or a sign. |
| `syntax.placeholder` | A ${ in a string that is not followed by one name, or one call, and a }. |
| `syntax.placeholder-in-name` | A name written as a string that contains a placeholder. |
| `syntax.invalid-name` | A name written as a string that is empty or contains a control character. |
| `syntax.unclosed-block` | A block without its closing }. |
| `syntax.out-of-order` | A line of a later section of a block before a line of an earlier section. |
| `syntax.missing` | A block without a required line, or without any keyword of the group it requires at least one of. |
| `syntax.repeated` | A second line of a keyword that is allowed once in its block. |
| `syntax.excluded` | Two lines of a block that exclude each other. |
| `syntax.not-yet-supported` | A word reserved for a later version, where a statement is expected. |
| `syntax.second-specification` | A second specification in the file. |
| `syntax.after-end` | Content after the } that closes the specification. |
| `syntax.too-deep` | Items and each blocks nested more than 64 deep. |
| `syntax.too-many-mistakes` | The last diagnostic of a file with more than 100 errors: the rest are not reported. |
| `spec.missing-uses` | The first line of the specification is not its uses line. |
| `spec.duplicate-feature` | A feature named twice on the uses line. |
| `spec.core-named` | The core named on the uses line; every specification uses the core. |
| `spec.not-in-uses` | A keyword, query language, function provider, signer provider or fetcher of a feature that the uses line does not name. |
| `spec.unknown-feature` | A feature the server does not have; the message lists the features it has. |
| `spec.unknown-version` | A feature version the server does not support; the message names the version it has. |
| `spec.later-word` | A keyword of a later minor version of its feature than the uses line names. |
| `model.duplicate-parameter` | Two parameters with the same name in the specification or in a function. |
| `model.escaped-placeholder` | A string that contains an escaped ${. |
| `model.not-plain-text` | A placeholder where a plain string is required, or a ${ in a string argument of a call. |
| `model.blank-text` | An empty or blank string where a name or a string is required, or a blank setting or secret name. |
| `variable.unset` | A value reads a name that is not in scope at its location. |
| `variable.unknown-parameter` | A task sets a parameter that the specification does not declare. |
| `variable.parameter-type` | A task sets a parameter to a value its type does not accept. |
<!-- end generated codes -->
