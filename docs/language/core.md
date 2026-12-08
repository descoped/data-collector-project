# core 1: the core of the specification language

<!-- generated about -->
| | |
|---|---|
| Feature | `core` |
| Version | 1 |
| Kind | core |
| Uses line | never named: every text is the core |
| JSON document | [`core-1.json`](core-1.json) |
<!-- end generated about -->

The core is what every text of the specification language is, whatever it collects: the characters and tokens, the
file, how a statement and a block are written, the values, the parameters, the topic and the `uses` line, and the
rules of conformance. It knows no HTTP, no feed and no query language: those are features, each a specification of its
own ([the specs](README.md)). A text never names the core; every text is the core.

- [An example](#an-example)
- [Lexical rules](#lexical-rules)
- [Grammar](#grammar)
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

```
specification Enhetsregisteret "Collect enhetsregiseret" {
  uses api 1, jq 1
  topic "enhetsregister"
  parameter pageSize = 20

  source "https://data.brreg.no/enhetsregisteret/api" {
    header accept = "application/json"
  }

  feed enheter "/enheter/?page=${page}&size=${pageSize}" {
    start page = 0
    items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
      store enhet
    }
    next page = jq '.page.number' + 1
  }
}
```

The core gives the `specification` block, the `uses` line, `topic`, `parameter` and the values (`20`, the strings).
`source`, `feed`, `start`, `items`, `store` and `next` are words of [`api 1`](api.md), and `jq '...'` is a query of
[`jq 1`](jq.md).

## Lexical rules

- **Comments:** `//` to the end of the line. `//` inside a string or a raw literal is not a comment.
- **Names:** an ASCII letter or `_`, then ASCII letters, digits, `_` and `-` (`loop-pages-until-done`,
  `SKE-FREG-PLAYGROUND`, `Content-Type`). A name may end with `-`.
- **Strings** `"..."` are templates: text with placeholders in it. The escapes are `\"`, `\\`, `\$`, `\n`
  (a line feed), `\r` (a carriage return) and `\t` (a tab); any other backslash is a mistake. A `$` that is not
  before `{` is text, and `\$` keeps one before `{` as text. A string holds a line break only as an escape, so a body
  of several lines is written `"line one\nline two"`.
- **Placeholders** in a string are `${name}` and `${provider.function(argument, ...)}`, read on the line of the
  string: one name, or one call, and its `}`. An argument of the call is a name, a raw literal, a whole number, `true`,
  `false` or `setting '...'`; spaces stand only after a `,` (and between `setting` and its quote). Anything else after
  a `${` is a mistake at the `${` (`syntax.placeholder`), and the rest of the string is read as text. A `"` inside a
  raw literal of a placeholder belongs to the raw literal.
- **Raw literals** `'...'` hold a query, the name of a setting or of a secret, or a text argument of a call. Nothing in them is an
  escape or a template; a `'` is written `''`. A raw literal has no escape for a line break: a query says one in its
  own language.
- **Numbers** are whole, from the smallest to the largest `long`, and may start with `-`: `20`, `-1`. A `-` is a
  number's only when a digit follows it: in a name it is part of the name (`a-1` is a name), and alone it is
  the sign `-`. A **duration** is a number and a unit, `ms`, `s`, `m` or `h`: `15s`, `2m`, `500ms`. `200..206` is a
  number, `..` and a number. A `.` stands between a provider and its function in a call (`sign.hmac(body)`).
- **Versions** on the `uses` line are a major and, when the minor is not 0, a `.` and the minor: `1`, `1.2`.
- **Booleans:** where a value is expected, the words `true` and `false` are the booleans.
- White space and line ends mean nothing between tokens. A line ends at `\n` or `\r\n`.
- **No token spans a line end:** a string or a raw literal that is not closed on its line is reported at its start
  and ends at the line end, so it does not swallow the rest of the file.
- **Words are contextual:** every word of the language can also be a name (`store file`, `header accept`, a function
  named `items`). A word is a keyword only where the grammar expects it.

## Grammar

```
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

A feature adds to the core's grammar: [`api 1`](api.md#grammar) adds `source` to `header` and defines `function`,
[`crawl 1`](crawl.md#grammar) adds `crawl` to `function`, [`auth 1`](auth.md#grammar) adds `auth`, a login, to
`header` and the `auth` line to `request-line` and `crawl-line`, and a query language defines a `term` of a query. The core defines no `function`: a text without
a feature that gives one cannot be written.

**Names that another system reads.** A `data-name` is the name of a header, of a claim, of a part or of an entry of a
store's state: dc sends it to another system or that system reads it, so it need not be a name of the language. It is
a name or a string: `header "X-Api.Version" = "1"`, `claim "https://example.org/role" = "reader"`. Such a string is
plain text: it holds no placeholder (a `$` before `{` is written `\$`), it is not empty, and it holds no control
character, also none written as an escape. Every other name (of a function, a parameter, a variable, a login, a
paging value, a binding, an argument, a query language) is a name as the lexical rules say, and a string there is a
mistake.

## Statements and blocks

Every statement but an entry starts with its own word, so the grammar needs no line ends. The lines between a `{` and
its `}` are a block, and every line of a block starts with a word that stands in that block: the words inside a block
belong to the feature that defines the block. The [table of words](#blocks-slots-and-words) of each feature says, for
each word, the block it stands in, what follows it, and these rules, which the parser reads from the same tables:

- **Order.** A block's lines stand in sections, in the order the block gives: the specification has its `uses` line
  first, then its headers, then its functions. A line of a later section before a line of an earlier one is
  `syntax.out-of-order`, reported and read all the same.
- **Required.** A line a block must have and does not is `syntax.missing`, at the block: a specification without its
  `uses` line or its `topic`. A block that must have one word of a group at least and has none is the same: a
  specification without a function.
- **Once.** A second line of a word that stands once in its block is `syntax.repeated`, at the second: a second
  `topic`.
- **Excludes.** Two lines that may not stand together in a block are `syntax.excluded`, at the later.

A file holds one specification (`syntax.second-specification`), and nothing after the `}` that closes it
(`syntax.after-end`).

**Reserved words.** These words are kept for later versions of the language. Where a statement is expected, each is
refused with "not yet supported" (`syntax.not-yet-supported`); elsewhere they are names like any other word:

<!-- generated reserved -->
`delay`, `backoff`, `if`, `else`, `poll`, `fragment`, `use`
<!-- end generated reserved -->

## The uses line and conformance

The first line of every specification names the features it uses, each with its version:

```
specification Enhetsregisteret "Collect enhetsregiseret" {
  uses api 1, jq 1
  topic "enhetsregister"
  ...
```

**Conformance is strict:** dc collects data, and a guess is worse than a refusal.

- A text without its `uses` line first is `spec.missing-uses`, a feature named twice `spec.duplicate-feature`, and the
  core named `spec.core-named`: every text is the core.
- A text uses a feature only when its `uses` line names it: a word of `api` when `api` is named, a crawl when
  `crawl` is, a login when `auth` is, a query in `xpath` when `xpath` is, a call `sign.hmac(...)` when `sign` is, a signer `signed by hmac.sha256(...)` when `hmac` is, a fetcher `fetch with files(...)` when `files` is. The
  parser reports a word of a feature the line does not name at the word (`spec.not-in-uses`, once for each feature).
- A word a feature takes from one it builds on stays its owner's: `auth` builds on `api`, and the block of a login by
  requests takes `api`'s request words (`post`, `header`, `body`, `next` and the others), so a text with such a login
  names `api` as well as `auth` ([Words a feature takes](README.md#how-the-specs-are-governed)).
- When dc checks a specification, each feature named must be one it has (`spec.unknown-feature`, whose message names
  the features dc has) in a version it reads (`spec.unknown-version`), `api` must be named, `crawl` when the
  specification has a crawl, and `auth` when it has a login or a request, a feed or a crawl that names one. A specification that
  fails here is checked no further.
- No feature takes a word of the core or of another feature, and one thing has one way to be said: dc refuses a query
  language, a provider of functions, a provider of signers or a fetcher whose name is a word of the core, of `api`,
  of `crawl` or of `auth`, a reserved word, or the name of a feature dc builds in (`core`, `api`, `crawl`, `auth`), or `http`, the fetcher of `api`, and two of
  them that give one name.

**Versions.** A version is a major and a minor: `1` is `1.0`, `1.2` is major 1, minor 2. dc reads a text written for a
version of the same major and the same or an earlier minor: dc's `jq 1.2` reads `uses jq 1` and `uses jq 1.1`, not
`uses jq 1.3` or `uses jq 2`. A minor version only adds: new words, new lines, new codes; a text that one minor reads,
every later minor of that major reads alike. A major version may remove or change what a word means, and what it
removes is gone, never kept as a second word. How the versions of the specs are governed is in [the specs](README.md).

## Parameters and the topic

- **`parameter name = value`** lines are read once, when the worker is built, before the run, in the written
  order, each value as [Values](#values) says: a string is its text, filled in; a whole number is a `Long` and `true`
  or `false` a `Boolean` (`parameter pageSize = 20`); a setting is its text, or nothing; a call what its function
  gives. A default reads the parameters written before it; a name that is none of them refuses the specification
  (`variable.unset`). A parameter whose default reads a setting, makes a call, or reads a secret name, is secret.
- **A task gives a parameter a value**: `PUT /tasks?event=fastsatt` on the server
  ([REST API](../rest-api.md#put-tasks)), `WorkerBuilder.parameter(name, text)` in Java. A given value is text, read as
  the type of the parameter's default (a whole number, `true` or `false`, or any text), never filled in, and its
  parameter's default is then not read at all; a name the specification has no parameter of is refused
  (`variable.unknown-parameter`), and so is a value its type does not take (`variable.parameter-type`). A default
  that cannot be had (a name in it that holds nothing, a function that fails) fails the build, with a
  `ParameterException` that names the parameter and shows no value. Every part of the text a feature defines sees the
  parameters.
- **`topic`** is the topic the run publishes to, a template that the parameters fill in when the worker is built
  (`topic "sirius-person-${event}"`): one text collects to one topic for each value a task gives. A topic given to the
  worker (`WorkerBuilder.topic`) replaces it for the whole run.

## Values

A value is one of these, and nothing in it is run as code:

- **A string**, `"..."`: text with names and calls in it. `${name}` is the text of the value of the name, and
  `${provider.function(argument, ...)}` the text of what the function gives; the text around them is kept as it is.
  A `${` holds one name, or one call, and its `}`; anything else is a mistake at the `${` (`syntax.placeholder`). A
  `$` before `{` that is text is written `\$`.
- **A whole number**, `true` or `false`: itself, a `Long` or a `Boolean` (`parameter pageSize = 20`).
- **`setting 'name'`**: the value of the key `spec.name` of the worker's configuration, as text, or nothing when the
  key is not set. No other key of the configuration can be read. In the server the configuration is the server's:
  configuration files, environment variables with the prefix `DC_` (keyed without it) and system properties. A
  setting is for what is not secret; a password, a key or a token is a secret.
- **`secret 'name'`**: the text of the secret of the name in the worker's secrets provider
  (`data.collector.secrets.provider`, [Administration](../administration.md#secret-and-credential-settings)), read as
  UTF-8. It goes only to the origins the operator binds it to (`data.collector.credentials.<name>.origins`): a
  specification that names a secret bound to no origin is refused when its run starts, before anything is sent, with
  the place of the secret and its name, and a request that reads a secret is checked before it is sent, its URL, its
  headers and its body, and a login's requests and the headers a login gives too: a secret its origin is not bound
  to fails it ("The secret name may not go to https://host"). A secret is read so directly, through a name that
  holds one, through a name whose default is made of one (`parameter auth = "Basic ${password}"`), and through an
  argument of a call (`${hash.sha(password)}`). It is read into guarded memory where a text of a request is filled in
  with it, and closed once its text is copied into the request it goes with; the run's variables hold its name, or
  the value as written that reads it, never its text. It is secret wherever it goes: a parameter whose default reads
  a secret, and a header, an argument or a value that reads one, is masked as a secret header is; it is never written
  to the stream, a page mark, a topic, a content key, a state value or a query, nor into the source's URL, an issuer
  or an origin, which fail instead ("reads a secret, which goes only into the URL, a header or the body of a
  request"); a dry run reads no secret and shows `****` in its place. A secret that is not there, or a worker without
  a secrets provider, fails the step with the secret's name. A secret is a whole value; a call reads one through a
  name.
- **A call**, `provider.function(argument, ...)`: what a function a deployment gives returns for the values of its
  arguments ([Functions of a deployment](#functions-of-a-deployment)). A call is a whole value, and in a string each
  `${...}` holds one. An argument is a name, a text in quotes (`'...'`, a `'` in it written `''`; plain text, which
  holds no `${`), a whole number, `true`, `false` or a setting: never another call and never a query. In a string,
  spaces stand only after a `,`.

A feature may take more where it takes a value: `api` takes a query in some places, and its `next` adds a whole number
([api 1](api.md#values-of-a-run)). Nothing else reckons with a value.

**How a value is written into a text.** A text is written as it is, a number in decimal, without an exponent and,
when it is whole, without a fraction (`5`, never `5.0`), and a boolean `true` or `false`. A field that needs text and
holds another value (`header X-Size = 20`) is written so. Nothing (`null`) is never written: a name that holds
nothing, a setting that is not set and a call that gives nothing fail the step with an `EvaluationException` that
names the field and the name, the setting or the function, never a value
(`The name nextPage in url is null: a null cannot be written into a text`). A function that throws fails the step
too, with a message that names the function and the class of what it threw, never its message.

**What a value sees.** The names that stand where it stands, which the feature that defines the place says: the
parameters of the specification everywhere, and in `api` the names of the step it is in
([api 1](api.md#a-variable-that-is-not-set)). A read of a name that is not seen is refused before the run
(`variable.unset`). A setting is no name: it reads the configuration, and is never a finding.

A parameter value or a header given to the worker is a value as it is: it is never filled in, and a `${` in it is
text.

## Functions of a deployment

A provider of functions is a feature: the `uses` line names it with its version, `uses api 1, sign 1`, and dc says
what it gives at `GET /language/<name>/<version>` ([REST API](../rest-api.md#get-languagefeatureversion)). How a
deployment adds one is in the [developer guide](../developer-guide.md#functions).

A specification that names a provider dc does not have is refused at its `uses` line (`spec.unknown-feature`, whose
message names the features dc has), one that calls a provider its `uses` line does not name at the call
(`spec.not-in-uses`), and one that calls a function its provider does not give (`function.unknown`), or gives a call
another number of arguments than the function takes (`function.arguments`), does not run either: `WorkerBuilder.build()`
refuses it with a `PlanException`; the server answers `PUT /tasks` with the diagnostics, and
`POST /specifications/validate` gives them without running anything
([REST API](../rest-api.md#post-specificationsvalidate)). Every call of every value a run fills in is looked up, and
each call that is not there is one diagnostic, at the value that holds it, with a message that names the call and the
functions of the provider. For example, in a dc whose provider `sign` gives the function `hmac` only, the start
function

```
get start "https://api.example.test/${sign.md5(page)}" { ... }
```

is refused with

```text
ERROR function.unknown start (url) [25-42]: The call sign.md5 names a function the provider sign does not give: it has hmac
```

A provider of **signers** is a feature in the same way, `uses api 1, hmac 1`: its signers sign the requests of `api`
(`signed by hmac.sha256(...)`), and [`api`'s Signers](api.md#signers) says how. Its arguments follow the rules of a
call's arguments; `signer.unknown` and `signer.arguments` are its codes, as `function.unknown` and
`function.arguments` are a provider of functions'.

A **fetcher** is a feature too, `uses api 1, files 1`: it fetches the requests of `api` that name it
(`fetch with files(root = 'site')`), and [`api`'s Fetchers](api.md#fetchers) says how. Its options follow the rules
of a call's arguments; `fetch.unknown`, `fetch.options` and `fetch.credentials` are its codes.

## Mistakes

Each mistake the parser finds is a diagnostic: a code that starts with `syntax.`, or `spec.` for the conformance of
a text to its `uses` line, the file, the place (the offsets in the text, and the line and the column of its start,
from 1) and a message for people. Every mistake of the text is an error. The diagnostics come in the order of the
text. The codes of the core are in [Codes](#codes), those of a feature in its document.

Where a mistake is reported: a run of characters that start no token (`syntax.unexpected-character`) once; a
placeholder at its `${`; a block whose `}` is missing (`syntax.unclosed-block`) where the next function (a function
word first on its line, not followed by `=`) or the end of the file starts, since nothing else ends a statement; a
line a block lacks at the block; a second line at the second; two lines that exclude each other at the later.

A message says what was expected there, with the words that fit, and what was found. Two of them, each after the
line and column of its origin:

```
15:7: expected var, a step (call, items, each, store, process) or '}', found 'sotre'
19:3: expected '}' to close the feed 'page' opened at 12:48, found 'get'
```

**A message never shows the text of a string or a raw literal**, since a specification may hold a secret there, and
diagnostics are sent back to callers and may be logged. Such a token is named by its kind ("a string"). A word, a
name, a number or a sign is shown, at most 40 characters of it, with a control character written as its code
(`U+0007`).

After a mistake the parser goes on: it skips the statement to the next one of its block and reports the later
mistakes too, without the ones the first causes.

## Limits

The text is input from outside, so a reader of it holds these limits:

- It reads the text once, in time linear in its length, and uses no regular expressions.
- Blocks nest at most 64 deep (`syntax.too-deep`). No other recursion depends on the text.
- At most 100 diagnostics for one text, then one that says the rest are not reported (`syntax.too-many-mistakes`),
  and the reading stops.

## Formatting

A text has one layout, the layout of the documents the language was designed with, which dc's formatter prints
(`SpecificationFormatter`, [developer guide](../developer-guide.md#formatting-a-text)). The layout does not depend on
how the text was laid out: the same tokens, comments and blank lines give the same text. It has no options and no
line width. A text with a mistake is never formatted.

The rules:

1. **Indentation.** Two spaces for each level of block: the content of a block is two spaces deeper than the line
   that opens it. The specification, and the comments before and after it, start in the first column.
2. **One statement per line.** A block's `{` ends the line that opens it, and its `}` stands on a line of its own at
   the level of that line, also when the block is empty. A statement is on one line however long it is, but for the
   call of rule 4.
3. **Spaces.** One space between two tokens, but none before `,` and `)`, none after `(`, none between the function
   of a call and its `(`, none between the name of a function and the `(` of its parameters, none around the `..`
   of a range of codes, and none around the `.` of a call of a function or before its `(`
   (`sign.hmac(body, 'x')`). The bindings of a query are written `with { a, b = c }`.
4. **Calls.** A call with two or more arguments that each have a query (`name = query`) has each argument on a line
   of its own, one level deeper, each but the last followed by `,`, and its `)` on a line of its own at the level of
   the call. Any other call is on one line: no argument, one argument, or arguments that are names alone but for at
   most one (`call download(folderId, file = key)`).
5. **Bodies.** A `body` is one statement on one line, its value after its encoding, also when the author wrote the
   value on the next line.
6. **Aligned parameters.** The `parameter` lines of a specification that follow one another make a run: their names
   are padded to the longest name of the run, so that their `=` line up. A blank line, a comment on a line of its own
   or a line of another kind ends a run.
7. **Nothing else aligned.** Only the parameters of rule 6 are aligned: not a `header`, a `claim`, the `var` lines of
   an items block, the entries of a `with` block, the lines of a login, an `oauth` login's among them, nor the
   arguments of a call. Each has one space after each word.
8. **Blank lines.** Where the author wrote one or more blank lines between two statements, or before or after a
   comment on a line of its own, there is one. There is none at the start of the file, directly after a `{`,
   directly before a `}` or after the last line.
9. **Blank lines between functions.** There is always one blank line between the last header and the first
   function, and between two functions; when comments stand before the function, the blank line is before them.
10. **Comments on lines of their own.** A comment on a line of its own stays on a line of its own, in its order,
    indented as the statement after it, or as the content of the block when a `}` follows it.
11. **Comments at the end of a line.** A comment after the last token of a statement stays at the end of the
    statement's last line, one space after its last token. For a block, that is the line of its `}`.
12. **Comments inside a statement.** A comment after the `{` of a block stays at the end of that line. Every other
    comment between the tokens of a statement goes on a line of its own before the statement, after the comments
    that stand before it, in its order: the statement is printed on one line, so the place it had cannot be kept.
13. **As written.** Words, names, strings, raw literals, numbers and durations are printed as the
    author wrote them: nothing is escaped again or changed. A comment is printed as written, but for the white
    space at its end.
14. **Line ends.** Every line ends with `\n`, whatever the text used, no line ends with white space, and the file ends
    with exactly one `\n`.

Before and after (rules 1, 2, 3, 4, 6, 9, 11 and 12):

```
specification EXAMPLE "Example" { uses api 1, jq 1 topic "example"
parameter pageSize = 20 // per page
parameter sort="name"
source "https://example.org/api" { header accept="application/json" }
    feed page "/items?page=${page}&size=${pageSize}&sort=${sort}" { start page = 1 items jq '.items[]' key jq '.id' {
  call item(id=jq '.id', name = jq '.name') }
next page = // the next page
  jq '.next' } }
```

```
specification EXAMPLE "Example" {
  uses api 1, jq 1
  topic "example"
  parameter pageSize = 20 // per page
  parameter sort     = "name"
  source "https://example.org/api" {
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
}
```

Each rule has a pair of golden files in `data-collector-dsl/src/test/resources/formatting`: `input/<rule>.dc` and
its formatted text `output/<rule>.dc`, named for the rule's number and name here (`06-aligned-parameters.dc`).

## Blocks, slots and words

The tables below are written from the tables the parser reads, as is the JSON document of the core: a word's
"Written" is the word and what follows it, in the notation of the [grammar](#grammar), with a block it opens as
`"{" name-block "}"`.

### Blocks

<!-- generated blocks -->
| Block | What it is | Its lines, in order | Has one at least of |
|---|---|---|---|
| `file` | A text: one specification, and the comments and blank lines around it. | the specification |  |
| `specification` | What a specification is: its uses line first, then its headers, then its functions, at least one; the features give the words of its headers and of its functions. | the uses line, then the headers, then the functions | a function |
<!-- end generated blocks -->

### Slots

What an author writes in a part of a statement. A feature may define more; [`api 1`](api.md#slots) does.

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
(`spec.*`), and what a model of the core cannot hold (`model.*`) or a value reads (`variable.*`).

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
| `model.duplicate-parameter` | Two parameters of the specification, or of a function, with the same name. |
| `model.escaped-placeholder` | A string that holds an escaped ${. |
| `model.not-plain-text` | A placeholder where the text is plain text, or a ${ in a text argument of a call. |
| `model.blank-text` | An empty or blank string where a name or a text is needed, or the blank name of a setting or of a secret. |
| `variable.unset` | A value reads a name that is not seen where it stands. |
| `variable.unknown-parameter` | A task gives a value for a parameter the specification does not have. |
| `variable.parameter-type` | A task gives a parameter a value its type does not take. |
<!-- end generated codes -->
