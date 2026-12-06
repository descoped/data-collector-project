# Specification language

dc has a text language for specifications. This document describes it: the lexical rules, the grammar, the syntax
tree, the mistakes the parser reports, the layout the formatter prints, how a text is read into dc's model, and what
each part of a specification does when it runs: requests, feeds, steps, queries, values and positions.

What exists today: the module `data-collector-dsl` (JPMS `io.descoped.dc.dsl`) reads a text into a syntax tree and
reports the mistakes in it, and prints a text in one fixed layout. It stands alone: it depends on nothing but the JDK,
and knows nothing of dc's model, plan or engine. The module `data-collector-dsl-model` (JPMS
`io.descoped.dc.dsl.model`) reads a text into the model of `io.descoped.dc.api.model`, with the mistakes and a source
map, and prints a model as text. The engine in data-collector-core runs that model (see
[Architecture](architecture.md#execution-model)), and its tests run every example from its text; the server takes a
specification as text ([REST API](rest-api.md#put-tasks)).

- [An example](#an-example)
- [Lexical rules](#lexical-rules)
- [Grammar](#grammar)
- [Core and features](#core-and-features)
- [Reading a text](#reading-a-text)
- [The syntax tree](#the-syntax-tree)
- [Comments and blank lines](#comments-and-blank-lines)
- [Mistakes](#mistakes)
- [Limits](#limits)
- [Formatting](#formatting)
- [Reading a text into the model](#reading-a-text-into-the-model)
- [Printing a model](#printing-a-model)
- [Checks on the model](#checks-on-the-model)
- [How a specification runs](#how-a-specification-runs)
- [Values](#values)
- [Positions and the content stream](#positions-and-the-content-stream)
- [Configuration keys that affect a specification](#configuration-keys-that-affect-a-specification)
- [Further examples](#further-examples)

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
- **Raw literals** `'...'` hold a query, the name of a setting or a text argument of a call. Nothing in them is an
  escape or a template; a `'` is written `''`. A raw literal has no escape for a line break: a query says one in its
  own language.
- **Numbers** are whole, from the smallest to the largest `long`, and may start with `-`: `20`, `-1`. A `-` is a
  number's only when a digit follows it: in a name it is part of the name (`a-1` is a name), and alone it is
  the sign `-`, which only a `next` takes, as it takes `+` (`next page = jq '.page' - 1`). A **duration** is a number
  and a unit, `ms`, `s`, `m` or `h`: `15s`, `2m`, `500ms`. `200..206` is a number, `..` and a number. A `.` stands
  between a provider and its function in a call (`sign.hmac(body)`).
- **Booleans:** where a value is expected, the words `true` and `false` are the booleans, also after `store`.
- White space and line ends mean nothing between tokens. A line ends at `\n` or `\r\n`.
- **No token spans a line end:** a string or a raw literal that is not closed on its line is reported at its start
  and ends at the line end, so it does not swallow the rest of the file.
- **Words are contextual:** every word of the grammar can also be a name (`store file`, `header accept`, a function
  named `items`). A word is a keyword only where the grammar expects it. `body`, `json-items` and `xml-items` as a
  term of a query are always those terms, never the name of a query language.

## Grammar

```
file       = "specification" name string "{" uses { header } function { function } "}" ;
uses       = "uses" feature-use { "," feature-use } ;
feature-use
           = name version ;
version    = integer [ "." integer ] ;

header     = "topic" string
           | "parameter" name "=" value
           | source
           | identity
           | auth ;
source     = "source" value [ "{" { source-line } "}" ] ;
source-line
           = "header" data-name "=" value | "certificate" string ;
identity   = "identity" name "jwt" "{" { jwt-line } "}" ;
jwt-line   = "bundle" string | "issuer" value | "audience" value | "scope" value | "ttl" value
           | "claim" data-name "=" value ;
auth       = "auth" name "{" auth-request { auth-request } { "header" data-name "=" value } "}" ;
auth-request
           = method value "{" { request-line } { auth-step } "}" ;
auth-step  = next | "expires" "after" query "seconds" ;

function   = request | feed ;
request    = method name [ parameters ] value "{" { request-line } { step } "}" ;
parameters = "(" name { "," name } ")" ;
method     = "get" | "post" | "put" | "delete" ;
request-line
           = "header" data-name "=" value
           | "auth" name
           | "body" ( "form" | "text" ) [ "sign" name "as" name ] value
           | "part" data-name [ "file" value ] "=" value [ "charset" string ]
           | "retry" "while" integer "every" duration
           | "accept" codes [ "when" query "is" string { "," string } ] ;
codes      = code { "," code } ;
code       = integer [ ".." integer ] ;

feed       = "feed" name [ parameters ] value "{" { request-line } start { step } next [ stop ] "}" ;
start      = "start" name "=" ( value | "get" value query ) ;
stop       = "stop" "when" query comparison query ;
comparison = "=" | "!=" | "<" | "<=" | ">" | ">=" ;

step       = call | items | each | store | process ;
call       = "call" name "(" [ argument { "," argument } ] ")" ;
argument   = name [ "=" query ] ;
items      = "items" query "key" query "{" { "var" name "=" query } { step } "}" ;
each       = "each" query "{" { step } "}" ;
store      = "store" ( name | value ) [ "with" "{" { data-name "=" value } "}" ] ;
next       = "next" name "=" query [ ( "+" | "-" ) integer ] ;
process    = "process" string [ "yields" name { "," name } ] ;

query      = term { "|" term } | integer | "true" | "false" ;
term       = name raw [ "with" "{" binding { "," binding } "}" ]
           | "body" | "json-items" | "xml-items" | name ;
binding    = name [ "=" name ] ;

value      = string | integer | "true" | "false" | setting | function-call ;
setting    = "setting" raw ;
function-call
           = name "." name "(" [ call-argument { "," call-argument } ] ")" ;
call-argument
           = name | raw | integer | "true" | "false" | setting ;
data-name  = name | string ;
```

Every statement but an entry of a store's `with` block starts with its own word, so the grammar needs no line ends.
The order the grammar gives is a rule: the `uses` line first, headers before functions, a source's `header` lines
before its `certificate`, a request's lines before its steps, the `var` lines of an items block before its steps, in
a feed its request lines, then `start`, its steps, `next` and last `stop`, the requests of a login before its
headers, and a login request's lines before its `next` and `expires` lines. A line out of order is reported and read
all the same. A file holds one specification. A request of a login has no `auth` line: the parser takes the other
request lines there.

**What a block must have, and what stands once.** A specification has its `uses` line and its `topic`, once each, and
at least one function. An identity has each of `bundle`, `issuer`, `audience`, `scope` and `ttl` once. A login has at
least one request and one `header`. A feed has its `start` and its `next`, and at most one `stop`. A source has at
most one `certificate`; a request at most one `auth`, `body` and `retry`, and a `body` or `part` lines, never both;
a request of a login at most one `expires`. A line a block must have and does not is `syntax.missing` at the block, a
second line of a word that stands once is `syntax.repeated` at the second, and two lines that may not stand together
are `syntax.excluded` at the later. The parser reads these rules from the tables of the language (see
[Core and features](#core-and-features)), as it reads the order. Steps may repeat: two `items` in one request parse.
In a `store`, `true` and `false` are
values, not names: `store true` has the boolean `true` as its key, which is the key `true`. A name and a `.` start a
call wherever a value is expected, so `sign.hmac(x)` after `body text` and `get.first()` after `start name =` are
calls, not a signed body or a request. The `+ n` or `- n` of a `next` is a sign, a space and a whole number of 0 or
more: `- 1`, never `-1`, which is a number that would stand where the sign is expected. What each value gives is in
[Values](#values).

**Names that another system reads.** A `data-name` is the name of a header, of a claim, of a part or of an entry of a
store's state: dc sends it to another system or that system reads it, so it need not be a name of the language. It is
a name or a string: `header "X-Api.Version" = "1"`, `claim "https://example.org/role" = "reader"`,
`part "file[]" file "a.txt" = ...`, `with { "a b" = ... }`. Such a string is plain text: it holds no placeholder (a
`$` before `{` is written `\$`), it is not empty, and it holds no control character, also none written as an
escape. Every other name (of a function, a parameter, a variable, an identity, a paging value, a binding, an
argument, a query language)
is a name as the lexical rules say, and a string there is a mistake.

**The function words in a `with` block and in a login.** An entry of a `with` block starts its line with its name, and
that name can be `get`, `post`, `put`, `delete` or `feed`. A function word first on its line starts a function,
and closes the blocks before it that miss their `}`, only when `=` does not follow it: `get = "1"` in a `with` block is
an entry. In an `auth` block, a method word that a value follows starts a request of the login, which has no name:
`post "/token" {`; it also closes a request of the login before it that misses its `}`. In a feed, a `next`
or a `stop` first on its line closes the items or each block before it that misses its `}`. No other block has a line
that starts with a name.

The words `fetch`, `delay`, `backoff`, `if`, `else`, `poll`, `fragment`, `use` and `crawl` are kept for later
versions of the language. Where a statement is expected, each is refused with "not yet supported".
Elsewhere they are names like any other word.

## Core and features

The language is a small core and versioned features. The core is what every text has: the `specification` block, its
`uses` line, `topic`, `parameter`, and the values (strings with names and calls, numbers, `true`, `false`,
`setting`). Everything else is a feature with a name and a version:

| Feature | Version | What it gives |
|---|---|---|
| `api` | 1 | the HTTP collection: `source`, `identity`, `auth`, the functions `get`, `post`, `put`, `delete` and `feed`, their lines and steps, and the query terms `body`, `json-items` and `xml-items` |
| `jq` | 1 | the query language jq (data-collector-core) |
| `xpath` | 1 | the query language XPath (data-collector-core) |
| `regex` | 1 | regular expressions (data-collector-core) |
| `css` | 1 | CSS selectors on HTML (data-collector-query-css) |
| a provider of functions | its own | the functions of a call `name.function(...)`, such as `sign 1` |

The first line of every specification names the features it uses, each with its version:

```
specification Enhetsregisteret "Collect enhetsregiseret" {
  uses api 1, jq 1
  topic "enhetsregister"
  ...
```

**Conformance is strict.** The text uses a feature only when its `uses` line names it: a query in `xpath` when
`xpath` is named, a call `sign.hmac(...)` when `sign` is named. The parser reports a word of a feature the line does
not name at the word (`spec.not-in-uses`, once per feature); a text without its `uses` line first is
`spec.missing-uses`, a feature named twice `spec.duplicate-feature`, and the core named `spec.core-named`, since every
text is the core. When dc checks a specification, each feature named must be one it has (`spec.unknown-feature`, whose
message names the features dc has) in a version it reads (`spec.unknown-version`), and `api` must be named; a
specification that fails here is checked no further. The codes of conformance are the family `spec.*`.

**Versions.** A version is a major and a minor: `1` is `1.0`, `1.2` is major 1, minor 2. dc reads a text written for a
version of the same major and the same or an earlier minor: dc's `jq 1.2` reads `uses jq 1` and `uses jq 1.1`, not
`uses jq 1.3` or `uses jq 2`. A minor version only adds: new words, new lines, new codes; a text that one minor reads,
every later minor of that major reads alike. A major version may remove or change what a word means. A new feature,
or a new major of one, needs the owner's decision.

**Every word has one owner.** A feature declares its words as data: each word, the block it stands in, what follows
it, its section of the block (the order), whether the block must have it, whether it may repeat, the words it may not
stand with, what holds without it, what it means and its codes. The parser reads the core and hands each line to the
grammar of the feature that owns its first word; the order, the lines a block must have, those that stand once and
those that exclude each other are read from the same tables. No feature takes a word of the core or of another
feature: dc refuses a query language or a provider of functions whose name is a word of the core or of `api`, a word
kept for later, or the name of a feature dc builds in (`core`, `api`), and a query language and a provider of
functions that give one name. The tables are `io.descoped.dc.dsl.language` (`CoreFeature`, `ApiFeature`,
`Language`); a query language gives its version, what it reads and what it gives (`QueryLanguage.version()`,
`meaning()`, `gives()`), and a provider of functions its version and each function's arguments and result
(`FunctionProvider.version()`, `functions()` of `ProvidedFunction`). dc checks a call's number of arguments against
its function (`function.arguments`).

## Reading a text

```java
ParseResult result = SpecificationParser.parse("enhetsregisteret.dc", text);
SpecificationFile tree = result.tree();        // as much of the tree as could be read
List<SyntaxDiagnostic> mistakes = result.diagnostics(); // empty when the text is a specification
```

`SpecificationParser.parse` never throws for a mistake in the text, whatever the text is: an empty text, a text of
only comments, binary rubbish or a very long line each give diagnostics and a tree.

## The syntax tree

The tree is in `io.descoped.dc.dsl.syntax`: sealed interfaces and records, one kind for each production that carries
meaning. It is plain data. Every node knows where it is in the text (`Span`: the start and end offset, and the line
and column of its start, from 1).

| Production | Kinds |
|---|---|
| file | `SpecificationFile` (the specification and the comments after it), `Specification` |
| header | `Header`: `Topic`, `Parameter`, `Source`, `Identity`, `Auth` |
| source-line | `SourceLine`: `HeaderLine`, `Certificate` |
| jwt-line | `JwtLine`: `Bundle`, `Issuer`, `Audience`, `Scope`, `TimeToLive`, `Claim` |
| auth-request, auth-step | `AuthRequest` (with its `Method`); `AuthStep`: `Next`, `Expires` |
| function | `Function`: `Request` (with its `Method`), `Feed`, each with its parameters (`Name`s) |
| request-line | `RequestLine`: `HeaderLine`, `RequestAuth`, `Body` (with its `BodyEncoding` and an optional `Sign`), `Part`, `Retry`, `Accept` |
| codes, code | `Code` |
| start, next, stop | `FeedLine`: `Start`, `Next`, `Stop` (with its `Comparison`) |
| step | `Step`: `Call`, `Items`, `Each`, `Store`, `Process` |
| argument | `Argument` |
| `var` in items | `ItemVariable` |
| `with` of store | `State`, `StateEntry` |
| `+ n` or `- n` of a next | `Offset` |
| query, term, binding | `Query`, `Term`: `LanguageTerm`, `BodyTerm`, `JsonItemsTerm`, `XmlItemsTerm`, `NameTerm`, `LiteralTerm`; `Binding` |
| value | `Value`: `StringLiteral` (its `StringPart`s: `TextPart` and `Placeholder`), `IntegerLiteral`, `BooleanLiteral`, `SettingValue`, `CallValue` (its `CallArgument`s: `Name`, `RawLiteral`, `IntegerLiteral`, `BooleanLiteral`, `SettingValue`) |
| leaves | `Name`, `DurationLiteral`, `RawLiteral` |

A value keeps what the author wrote and gives its cooked form too: a `StringLiteral` has its text as written, with
its quotes and escapes, and its parts; a `TextPart` has its text as written and unescaped; a `Placeholder` has its
text as written, from `${` to `}`, and its name or its call; a `RawLiteral` has its text as written, with `''`, and
the text it holds; an `IntegerLiteral` has its text as written and its number, which is also the number of a status
code and a `retry`; a `BooleanLiteral` has its boolean; a `SettingValue` has the raw literal of its name, and a
`CallValue` its provider, its function and its arguments. A `Name` has its text and how it is written: the word, or,
for a `data-name` written as a string, the string with its quotes and escapes (`isString()`),
its text the string's text unescaped.

## Comments and blank lines

The tree keeps every comment and the blank lines between statements, so that a text can be printed again with them.
Nothing the author wrote is lost but the layout inside a statement (white space, and where a statement breaks its
lines).

- A **statement** is a node an author writes on a line of its own: the specification, a header, a line of an
  identity, a request of a login and its `next` and `expires` lines, a function, a request line, a feed's `start`,
  `next` and `stop`, a step, a `var` of an items block and an entry of a store's `with` block. Each has `Trivia`:
  - `leading`: the comments on lines of their own before it, each with the blank lines before it, and the blank lines
    after the last comment;
  - `inner`: the comments between its own tokens, each anchored to the token it follows (its index, from 0, among
    the statement's tokens; the tokens of the statements nested in it are not counted);
  - `lineEnd`: the comment after its last token on the same line.
- A **block** (the specification, an identity, a login and each of its requests, a request, a feed, an items or
  each block, a store's `with` block) has `close`: the comments and blank lines before its closing `}`.
- `SpecificationFile.end` holds the comments and blank lines after the specification.

## Mistakes

Each mistake is a `SyntaxDiagnostic` (`io.descoped.dc.dsl`): a code that starts with `syntax.`, or `spec.` for the
conformance of a text to its `uses` line ([Core and features](#core-and-features)), the file, the span
(the offsets in the text, and the line and the column of its start, from 1) and a message for people. Every syntax
diagnostic is a mistake, so it has no severity. Its `toString()` is `file:line:column code: message`. The diagnostics
come in the order of the text. A caller that needs dc's `io.descoped.dc.api.plan.Diagnostic` maps each
`SyntaxDiagnostic` to it.

| Code | What is wrong |
|---|---|
| `syntax.unexpected-character` | A character that starts no token, such as `#`, or a `$` outside a string. A run of such characters is reported once. |
| `syntax.unclosed-string` | A string whose closing `"` is missing before the end of its line. |
| `syntax.unclosed-literal` | A raw literal whose closing `'` is missing before the end of its line. |
| `syntax.unknown-escape` | A backslash in a string that is not `\"`, `\\`, `\$`, `\n`, `\r` or `\t`. |
| `syntax.unknown-unit` | A duration whose unit is not `ms`, `s`, `m` or `h`. |
| `syntax.number-too-large` | A whole number larger or smaller than a `long` holds. |
| `syntax.expected` | Something else stands where the grammar expects a word, a name, a value or a sign. A value is a string, a whole number, `true`, `false`, a setting or a call. |
| `syntax.placeholder` | A `${` in a string that does not hold one name, or one call of a function, and its `}`, on its line: `${name}` or `${provider.function(argument, ...)}`, the arguments names, raw literals, whole numbers, `true`, `false` and settings, each after a `,` and spaces. It is reported at the `${`. |
| `syntax.placeholder-in-name` | A name written as a string (a `data-name`) that holds a placeholder. |
| `syntax.invalid-name` | A name written as a string that is empty or holds a control character, also one written as an escape. |
| `syntax.unclosed-block` | A block whose closing `}` is missing. It is reported where the next function (a function word first on its line, not followed by `=`) or the end of the file starts, since nothing else ends a statement. |
| `syntax.out-of-order` | A line in the wrong order (see [Grammar](#grammar)). |
| `syntax.missing` | A block without a line it must have, or without any word of a group it has one of at least: a specification without `topic` or a function, an identity without one of its five lines, a login without a request or a `header`, a feed without `start` or `next`. At the block. |
| `syntax.repeated` | A second line of a word that stands once in its block: a second `topic`, `source`, `certificate`, `auth`, `body`, `retry`, `expires`, `start`, `next` or `stop`, or a second line but `claim` of an identity. |
| `syntax.excluded` | Two lines of a block that may not stand together: `body` and `part`. At the later. |
| `spec.missing-uses` | The first line of the specification is not its `uses` line. |
| `spec.duplicate-feature` | A feature named twice on the `uses` line. |
| `spec.core-named` | The core named on the `uses` line. |
| `spec.not-in-uses` | A word of a feature the `uses` line does not name: a query of a language, a call of a provider. Once per feature. |
| `syntax.not-yet-supported` | A word kept for a later version, where a statement is expected. |
| `syntax.second-specification` | A second specification in the file. |
| `syntax.after-end` | Text after the closing `}` of the specification. |
| `syntax.too-deep` | Items and each blocks nested in one another deeper than 64. |
| `syntax.too-many-mistakes` | The last diagnostic of a text with more than 100 mistakes: the rest are not reported. |

A message says what was expected there, with the words that fit, and what was found. Two of them, each after the
line and column of its origin:

```
15:7: expected var, a step (call, items, each, store, process) or '}', found 'sotre'
19:3: expected '}' to close the feed 'page' opened at 12:48, found 'get'
```

**A message never shows the text of a string or a raw literal**, since a specification may hold a
secret there, and diagnostics are sent back to callers and may be logged. Such a token is named by its kind ("a
string"). A word, a name, a number or a sign is shown, at most 40 characters of it, with a control character written
as its code (`U+0007`).

After a mistake the parser goes on: it skips the statement to the next one of its block and reports the later
mistakes too, without the ones the first causes.

## Limits

The text is input from outside, so the parser holds these limits:

- It reads the text once, in time linear in its length, and uses no regular expressions.
- Blocks nest through `items` and `each`: at most 64 of them in one another (`syntax.too-deep`). No other recursion
  depends on the text.
- At most 100 diagnostics for one text, then one that says the rest are not reported, and the parse stops.

## Formatting

`SpecificationFormatter` prints a specification in one fixed layout, the layout of the documents the language was
designed with. The layout does not depend on how the text was laid out: the same tokens, comments and blank lines
give the same text. It has no options and no line width.

```java
FormatResult result = SpecificationFormatter.format("enhetsregisteret.dc", text);
String formatted = result.text();                        // null when the text has mistakes
List<SyntaxDiagnostic> mistakes = result.diagnostics(); // empty when there is a text

String again = SpecificationFormatter.format(tree);      // a tree read without mistakes
```

**A text with a mistake is never formatted:** the result has its diagnostics and no text, since a tree read after a
mistake can lack parts, and printing it would lose what the author wrote. `format(tree)` takes a tree that
`SpecificationParser` read without mistakes, or one built to the same rules, and refuses a tree that lacks a part the
grammar requires or nests its blocks deeper than 64. The formatter reads the tree once, in time linear in the length
of the text, and its recursion is no deeper than the parser's.

`Tokens` writes the leaves of a tree built to be printed: `isName(text)` says whether a text is a name, and
`string(text)`, `template(text)` and `raw(query)` give a text written as a string without placeholders (with `"`,
`\` and a `$` before `{` escaped), as a string with placeholders (each `${` of the text starts one) and as `'...'`;
in a string a line feed, a carriage return and a tab are written `\n`, `\r` and `\t`. `name(text)` gives a
`data-name`: a name when the text is one, else a string. Each writes the token, reads it back with the lexer, and
gives it only when that gives back exactly the text; a text that no token can hold gives nothing: a raw literal with a
line break, a template with a `${` that does not start a placeholder, and a `data-name` that is empty or holds a
control character. A string without placeholders holds every text.

The rules:

1. **Indentation.** Two spaces for each level of block: the content of a block is two spaces deeper than the line
   that opens it. The specification, and the comments before and after it, start in the first column.
2. **One statement per line.** A block's `{` ends the line that opens it, and its `}` stands on a line of its own at
   the level of that line, also when the block is empty. A statement is on one line however long it is, but for the
   two in rules 4 and 5.
3. **Spaces.** One space between two tokens, but none before `,` and `)`, none after `(`, none between the function
   of a call and its `(`, none between the name of a function and the `(` of its parameters, none around the `..`
   of a range of codes, and none around the `.` of a call of a function or before its `(`
   (`sign.hmac(body, 'x')`). The bindings of a query are written `with { a, b = c }`.
4. **Calls.** A call with two or more arguments that each have a query (`name = query`) has each argument on a line
   of its own, one level deeper, each but the last followed by `,`, and its `)` on a line of its own at the level of
   the call. Any other call is on one line: no argument, one argument, or arguments that are names alone but for at
   most one (`call download(folderId, file = key)`).
5. **Signed bodies.** A `body` with `sign` has its value on the next line, one level deeper.
6. **Aligned parameters.** The `parameter` lines of a specification that follow one another make a run: their names
   are padded to the longest name of the run, so that their `=` line up. A blank line, a comment on a line of its own
   or a line of another kind ends a run.
7. **Aligned identities.** In an identity, the words `bundle`, `issuer`, `audience`, `scope` and `ttl` are padded to
   the width of `audience`, so that their values line up. Nothing else is aligned: not a `header`, a `claim`, the
   `var` lines of an items block, the entries of a `with` block, the lines of a login, nor the arguments of a call.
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

## Reading a text into the model

`SpecificationReader` (`data-collector-dsl-model`) reads a text into the model of a specification
(`io.descoped.dc.api.model`):

```java
ReadResult result = SpecificationReader.read("enhetsregisteret.dc", text);
Specification model = result.specification();      // null when there is a diagnostic
List<Diagnostic> mistakes = result.diagnostics();   // empty when there is a model
SourceMap places = result.sourceMap();              // null when there is no model
```

The reader parses the text first. When the parser reports a mistake, the reading stops there: each mistake is an
`io.descoped.dc.api.plan.Diagnostic` with the parser's code, message and place, and there is no model, since a tree
read after a mistake can lack parts. Otherwise the reader turns the tree into the model, and reports what the
grammar allows but the model cannot hold, in the same way. A model is given only for a text without a diagnostic. The
reader never throws for anything in the text, and its messages follow the parser's rule: they never show the text of
a string or a raw literal.

The reader checks one function at a time and only what the model holds. It keeps each header name as written, also
two names that differ only in upper and lower case (`Accept` and `accept`). Whether the records of the model fit
together is checked on the model, after the reading: see [Checks on the model](#checks-on-the-model).

### What the text means in the model

Most lines map to one record each, as their names say. Where the text alone does not say it:

- **The start function is the first function in the file.** The text has no word for it.
- **The `uses` line** is the specification's `uses`: each feature by its name with its `FeatureVersion` (a major and
  a minor, `1` is `1.0`), in the written order. The source map has the place of each (`SourceMap.use(feature)`).
- **Parameters.** `parameter name = value` is an entry of the specification's `parameters`, in the written order,
  its value the default. `source "url" { ... }` is the `Source`: its URL, a template, its `header` lines and its
  `certificate`. The names in `(...)` after a function's id are its `parameters`, in order. A call's argument written
  as a name alone, `call f(id)`, is the argument `id` with the query `Reference(id)`; so is a term that is a name
  alone in a query (`id = key`), which reads the value of that name. A name alone cannot be `true`, `false` or a word
  that starts a statement (`store`, `call`, `items`, `next`, ...).
- **A string is a `Template`**: its text, with each placeholder in it written as it is, `${name}` or
  `${provider.function(...)}`. A string that would hold a `${` the author escaped (`\${`) is refused, since a
  template cannot hold it yet.
- **A whole number and `true` or `false`** are a `Literal`: a `Long` or a `Boolean`. `store true` stores under the
  key `true`, a `Literal` too. Alone as a query, a whole number or a boolean is a `Literal` as well, which gives itself
  (`stop when jq '.count' = 0`).
- **`setting 'name'`** is a `Setting`, and **`provider.function(...)`** a `FunctionCall` of the provider, the
  function and the arguments: a name is a `Reference`, a whole number or a boolean a `Literal`, a setting a
  `Setting`, and a raw literal a `Template` of plain text, which holds no `${`.
- **A pipeline nests.** In `a | b | c` each later term takes the one before as its input: the model holds `c`, whose
  input is `b`, whose input is `a`. `body` is `ResponseBody`; `json-items` and `xml-items` are `StreamItems`. A
  binding `with { a }` binds the variable of the same name; `with { a = b }` binds the variable `b` to the name `a`.
- **`next name = query + n`** is a `Next` whose `add` is `n`, and `- n` one whose `add` is `-n`; without a sign the
  `add` is 0.
- **`store name`** stores under the key `name`, a template of that text. `store "..."`, `store setting '...'` and a
  call have that value as the key.
- **The lines of a request.** The `header` lines of the same name collect into that name's list, in order, both in
  the source and in a request. All `part` lines of a request make one multipart body. One `accept` line is one
  `Accept`: its codes, and its `when` when it has one; a single code is a range of one code. Without an `accept`
  line, only 200 is accepted.
- **A login.** `auth name { ... }` is a `Login` of the specification's `logins`, in the written order: its requests
  are `LoginRequest`s, each with its method, URL, the lines a request has (`header`, `body` or `part`, `retry`,
  `accept`), its `next` lines and its `expires` query; its `header` lines collect by name as a request's do. A
  request's `auth name` line is its `login`, the login's id. The names of the `next` lines of one login are its own.
- **A feed.** `feed name url { ... }` is a `Feed`: its request lines as a request's, its `start` a `Start` (a value,
  or `get url query`, a request whose answer the query reads), its steps, its `next` a `Next` and its `stop` a `Stop`
  of two queries and a `Comparison`.
- **Durations.** A duration (`15s`, `500ms`, `2m`, `1h`) is a `java.time.Duration`.
- **Plain text.** The name of the specification, the certificate, the bundle of an identity, the charset of a part,
  the processor of a `process` and the values of an `accept ... when` are plain text in the model: a string there
  holds no placeholder, and all but the values must not be empty. The topic is a template, which the parameters of
  the specification fill in, and must not be empty either.
- **A name written as a string** is its text, each escape replaced by its character: `header "X-Api.Version"` is the
  header `X-Api.Version`. The model holds no blank name, so a name of only white space is refused.

### What the model cannot hold

Each is a `Diagnostic` with a code of `ModelCodes`, at the part of the text it is about: for a name or a line written
twice, the second one.

| Code | What is wrong |
|---|---|
| `model.duplicate-function` | Two functions with the same id. |
| `model.duplicate-parameter` | Two `parameter` lines of the specification, or two parameters of a function, with the same name. |
| `model.duplicate-identity` | Two identities with the same id. |
| `model.duplicate-auth` | Two logins (`auth`) with the same name. |
| `model.duplicate-claim` | Two `claim` lines of an identity with the same name. |
| `model.duplicate-argument` | Two arguments of a `call` with the same name. |
| `model.duplicate-state` | Two entries of the `with` block of a `store` with the same name. |
| `model.duplicate-item-variable` | Two `var` lines of an `items` block with the same name. |
| `model.duplicate-binding` | Two bindings in the `with` of a query with the same name. |
| `model.duplicate-next` | Two `next` lines of one login with the same name. |

| `model.out-of-range` | A status code that is not from 100 to 599, or a duration of zero, below zero or too long to hold. |
| `model.reversed-range` | A range of status codes whose first code is above its last, such as `404..400`. |
| `model.misplaced-term` | A term that takes no input after a `\|`: `body`, `json-items` or `xml-items`, each of which reads the response, a name alone, or a whole number or a boolean. |
| `model.escaped-placeholder` | A string that holds an escaped `${`. |
| `model.not-plain-text` | A placeholder in a string where the model holds plain text (see above), or a `${` in a text argument of a call, which is plain text. |
| `model.blank-text` | An empty or blank string where the model needs a name (see above), a name of a header, a claim, a part or a state entry written as a blank string, or the empty or blank name of a setting. |

A specification without a function is the parser's mistake (`syntax.expected`), so the reader has no code for it.

### The source map

`SourceMap` gives the place in the text (`SourcePlace`: the file, the line and the column, and the offsets) of each
part of the model it was read with, so that a later finding about the model can point into the text. A place gives
itself as a diagnostic's `origin()` and `range()`.

- The parts of the specification are found by kind: `specification()`, `topic()`, `certificate()`,
  `header(name, index)`, `variable(name)`, `identity(id)`, `identityField(id, field)` and `claim(id, name)`, each the
  line the author wrote.
- A function is found by its id (`function(id)`, `functionName(id)`), and a step by the function's id and the step's
  index path (`step(id, index, nested...)`): its index in the function's steps, then its index in the steps of the
  `items` or `each` block it is in. The steps of a feed are its steps, between its `start` and its `next`.
- A function, a step and their fields are found by a `StepAddress`, as a diagnostic of the compile names them
  (`find(address)`): `StepAddress.of("page").step("steps", 0).part("split")` is the split of the first step of the
  function `page`. A field is named as the model record's component; an element of a list field by its index and an
  entry of a map field by its key, as `StepAddress` writes them. A field that holds a value, a query or a name is the
  text of it; a field that holds a line of its own (`body`, `retry`, an `accept` line, a part) is that line. The
  `start`, `next` and `stop` of a feed are `.part("start")`, `.part("next")` and `.part("stop")`, each the line: the
  start's `value`, or its `url` and `query`, the next's `query` and its `+ n` or `- n` (`add`), and the stop's `left`
  and `right` are under them. The input of a query is under its `input`, and the raw literal of a language query
  under `text`.
- An address with a call path, which a check on the model gives (`list#1/document#0`), is found in the last function
  on the path: `find` gives the place of the step in that function.
- A login is found by its id (`login(id)`, its whole block) or by an address from `StepAddress.login(id)`, written
  `auth id`: its requests are `.part("requests").index(i)`, each with its fields as a request's are, its `next` lines
  `.part("next").index(j)` (their `name` and `query` under them) and the query of its `expires` `.part("expires")`;
  its headers are `.part("headers").key(name).index(i)`. The `auth` line of a request is the request's
  `.part("login")`.

## Printing a model

`SpecificationPrinter` (`data-collector-dsl-model`) prints a model of `io.descoped.dc.api.model` as text, the other
direction of the reader:

```java
PrintResult result = SpecificationPrinter.print(model);
String text = result.text();                        // null when there is a diagnostic
List<Diagnostic> mistakes = result.diagnostics();   // empty when there is a text
```

The printer builds the syntax tree of the text and gives it to `SpecificationFormatter.format(tree)`, so the text is
always in the [layout](#formatting) of the language. It has no comments, and only the blank lines the layout always
has: after the headers and between functions.

**The law.** For every model `m` that prints, `SpecificationReader.read(file, print(m).text())` has no diagnostic
and gives a model equal to `m`: equal as records, and in the order of every list and map too. The one exception is
the order of the functions: the text starts at its first function, so the printer writes the start function first
and the others after it in their order, and the model read back has the start function first. Record equality does
not compare the order of a map, so the two are equal as records all the same.

### How the model is written

Each writing is the mirror of a reading in [What the text means in the model](#what-the-text-means-in-the-model):

- The lines of the specification are in the order `topic`, `parameter`, `source`, `identity`, `auth`; a source
  without headers and certificate is one line, `source "url"`, and one with them has its `header` lines, then its
  `certificate`, in a block. The lines of a request and of a feed are in the order `auth`, `header`, `body` or
  `part`, `retry`, `accept`. A feed has its request lines, then `start`, its steps, `next`, and `stop` when it has
  one. A login has its requests in order, each with its request lines, then its `next` lines, then its `expires`;
  then its headers. A header is one line for each of its values.
- A function's parameters follow its id in `(...)`; a function without parameters has none. An argument whose query
  is a `Reference` of its own name is the name alone (`call f(id)`); any other `Reference` is the name
  (`id = key`).
- A `Template` is a string: in the text between its placeholders a `"` and a `\` are escaped, a line feed, a
  carriage return and a tab are `\n`, `\r` and `\t`, and each `${...}` of the template is written as it is. Plain
  text (the name of the specification, the certificate, a bundle, a charset, a processor, a value of
  `accept ... when`) is a string escaped the same way, and with a `$` before `{` escaped too, so that it holds no
  placeholder. A `Literal` is its number, or `true` or `false`. A `Setting` is `setting 'name'`, and a
  `FunctionCall` is `provider.function(...)`, a text argument a raw literal.
- The name of a header, a claim, a part or a state entry is a name when it is a name of the language, the function
  words too, and else a string escaped as plain text is.
- A query with inputs is a pipeline, the innermost input first, and a binding of a variable to its own name is
  `with { a }`. A `Literal` query is its number, or `true` or `false`, and a `Next` with an `add` is its query, then
  `+ n` or `- n`.
- A store whose key is a template that is a name, but `true` and `false`, is `store name`; any other key is a string,
  a number, `true`, `false`, a setting or a call, and a template `true` is the string `"true"`. An empty state is no
  `with`.
- A multipart body is its `part` lines; one `Accept` is one `accept` line, and a range of one code is the code
  alone; a duration is written in the largest of `h`, `m`, `s` and `ms` that gives it in a whole number.

### What the text cannot say

Each is a `Diagnostic` with a code of `PrintCodes`, and then there is no text: the printer never gives a text that
reads back as another model, and never throws for anything in a model. A diagnostic has the address of the record
that holds the field, as the [source map](#the-source-map) names it (none for a field of the specification or of an
identity), and the field, the record's component; it has no origin and no range, since there is no text. A message
never shows the text of a template, a setting, a call or a query: it names the field. A name or an id is shown, at most
40 characters of it, with a control character written as its code (`U+0009`).

| Code | What the model holds |
|---|---|
| `print.not-a-name` | An id or a name that the text writes as a name (of a function, a parameter, a variable, an identity, a paging value, a binding, an argument, a query language) that is not a name of the language; a `Reference` to a word that starts a statement, which a name alone in a query cannot be; a query language named `body`, `json-items` or `xml-items`, which are terms of a query; a name of a header, a claim, a part or a state entry with a control character, which a name written as a string cannot hold. |
| `print.line-break` | A line break (`\n`) in a text written as a raw literal: the text of a query, the name of a setting, or a text argument of a call, also of a call in a template. A raw literal has no escape for it; a string holds one as `\n`. |
| `print.not-writable` | A text that the lexer would not read back as itself from a string, or from a raw literal for a reason other than a line break; and a call as the URL of a request of a login, where the text reads a method word and a name as a function: write that URL as a string, `"${provider.function(...)}"`. |
| `print.inexact-duration` | A duration with a part of a millisecond, which no unit gives in a whole number. |
| `print.out-of-range` | A duration in milliseconds, its only exact unit, past the largest `long`. |
| `print.empty-multipart` | A multipart body without a part: the text writes a multipart body as its `part` lines. |
| `print.no-function` | A specification without a function. |
| `print.unknown-start` | A start that is not a function of the specification. |
| `print.duplicate-identity` | Two identities with the same id. |
| `print.duplicate-auth` | Two logins with the same id. |
| `print.duplicate-next` | Two `next` values of one login with the same name. |
| `print.too-deep` | `Items` and `Each` steps nested deeper than 64. |
| `print.not-in-uses` | A feature the model uses that its `uses` does not name (`api`, a query language of a query, a provider of a call), or the core named in its `uses`. |

The printer takes time linear in the size of the model: it walks the inputs of a query in a loop, and its recursion
is no deeper than the items and each blocks of the model nest.

## Checks on the model

`ModelChecks.check(model)` (`io.descoped.dc.api.plan`, data-collector-api) checks whether the records of a model fit
together, as far as the structure of the model decides it: it fills in no value and compiles no query. It gives a
list of `Diagnostic`s with the codes of `ModelCheckCodes`, ordered by address, the findings about the whole
specification first; an empty list when the records fit together. The check of a specification in core runs it
first (see [Architecture](architecture.md#the-check-of-a-specification)).

A finding is an error when a specification that has it cannot do what it says, and a warning when it is legal and
probably a mistake.

| Code | Severity | What is wrong |
|---|---|---|
| `check.no-start-function` | error | The start of the specification is not one of its functions. No address; the field is `start`. |
| `check.unknown-function` | error | A call names a function the specification does not have. The field is `target`. |
| `check.cycle` | error | Functions that the start function reaches call each other in a cycle. Reported once for each cycle, at the call that closes it, with the functions on it (`a -> b -> a`); the cycle is not followed. |
| `check.unknown-identity` | error | A `body ... sign` names an identity the specification does not have. The address is the request's `body`, the field `sign`. |
| `check.unknown-auth` | error | A request's `auth` line names a login the specification does not have. The address is the request, the field `login`. |
| `check.more-than-one-items` | error | A request has more than one `items` step directly in it; each one after the first is reported. |
| `check.nested-items` | error | An `items` step is inside another `items` or an `each`, in its function or through the calls that reach it. |
| `check.next-name` | error | The `next` of a feed names another value than its `start`: a feed has one paging value, which its start sets and its next gives again. The address is the feed's `next`, the field `name`. |
| `check.store-outside-items` | error | A call path from the start function reaches a `store` outside any `items`: directly in a function, or in an `each`, with no `items` around it on that path. A function called both from inside `items` and from outside is reported for the path from outside. A function the start function does not reach is not followed: it is reported as unreachable only. |
| `check.misplaced-stream-items` | error | `json-items` or `xml-items` is somewhere else than as the split of an `items` step directly in a request or a feed: a key, a variable, an argument, an `each`, a feed's `start`, `next` or `stop`, a login's `next`, an `accept ... when`, or the input of another query. The field is the step's field that holds the query. |
| `check.header-name` | error | A header of a request, or of the source, has a name that is not a token of HTTP: ASCII letters, digits and the characters ``!#$%&'*+-.^_`\|~``, with no space. No request can be sent with it. The field is `headers` (`source.headers` for the source). |
| `check.missing-argument` | error | A call does not give a parameter of the function it calls: a function sees only what it is given. The field is `arguments`. |
| `check.unknown-argument` | error | A call gives an argument the function it calls does not take. The address is the argument (`:arguments[name]`). |
| `check.start-parameters` | error | The start function takes parameters, which nothing calls it to give. |
| `check.reserved-name` | error | `key`, the key of an item, as a parameter of the specification or of a function, a paging value or a variable of an item; or `limit`, `read-ahead` or `debug`, the settings of a task, as a parameter of the specification. |
| `check.name-taken` | error | A parameter of a function, a paging value or a variable of an item has the name of another value the function already sees: a parameter of the specification, a parameter of its function, or its feed's paging value. One name is one value. |
| `check.no-source` | error | A URL written with a `/` first, in a specification without a `source`, which it would be relative to. |
| `check.unreachable-function` | warning | No call path from the start function reaches a function, so it never runs. |
| `check.header-case` | warning | Two headers of one request, or of the source, have names that differ only in upper and lower case. HTTP reads them as one header. The field is `headers`. |
| `check.too-large` | error | The model is larger than the checks follow: more than 100 000 steps along its call paths, or an address more than 1 000 segments deep. |

The address of a finding is in the model's terms, as the source map reads it: the function's id, then the index path
of the step through the `steps` of the function and of the `items` and `each` steps it is in. A finding that depends on the call path (a cycle, a `store` outside `items`, an `items` inside
`items` through a call) has the address from the start function, through each call on the path
(`list#1/document#0`), and is reported once, at the first path that reaches it so. Every other finding has its
address in its function alone and is found in every function, reached or not. The field is the model record's
component at fault, or none for the whole step. A message names ids and names only, never the text of a template or
a query. A login is checked as a request function is, at its own address (`auth moveit`, then
`:requests[0]` and its fields): the names of its headers and of its requests' headers, the identity of a signed body,
the `when` queries of its `accept` lines, and a `json-items` or `xml-items` in a `next` or an `expires`
(`check.misplaced-stream-items`).

The checks never throw for a model the records allow, and they are bounded: a cycle is not followed, the checks walk
the model without recursion, and past their limits they stop with `check.too-large` and do not report which functions
are reached. The 15 example documents give no diagnostic.

What the checks do not look at: a value or a query (a name that a function does not see, which the
check of a specification finds ([A variable that is not set](#a-variable-that-is-not-set)), a feed whose URL
does not read its paging value, which it finds too), and what dc cannot run although the records fit together, which the check of a specification
reports with its `lower.` codes ([Architecture](architecture.md#the-check-of-a-specification)).

A diagnostic of a value or a query (`function.unknown`, `query.*`) has the address of the part of the model that
holds it, which the source map finds: the server places it at the text itself. A value of a record is its record's
address with the component as the field (a request's `url`, a body's `value`, a store's `key`, a language query's
`text`, a feed start's `value`); a
value in a list or a map has an address of its own and no field (a header's value `:headers[name][i]`, a state entry
`:state[name]`); the fields of the identity of a signed body are at the body's `sign` (`issuer`, `audience`, `scope`,
`timeToLive`, `claims[name]`). The topic, the
source's URL and headers and a parameter's default have no address; the field is `topic`, `source.url`,
`source.headers[name]` or `parameters[name]`, and the server places them through the source map.

## How a specification runs

A `Worker` (data-collector-core) runs the model of a specification: it reads the specification's parameters and
fills in its topic, then runs the start function, the first function of the text. How the engine is built is in
[Architecture](architecture.md#execution-model); this section says what each part of a specification does.

### The specification

- **`parameter name = value`** lines are read once, when the worker is built, before the run, in the written
  order, each value as [Values](#values) says: a string is its text, filled in; a whole number is a `Long` and `true`
  or `false` a `Boolean` (`parameter pageSize = 20`); a setting is its text, or nothing; a call what its function
  gives. A default reads the parameters written before it; a name that is none of them refuses the specification
  (`variable.unset`). A parameter whose default reads a setting, makes a call, or reads a secret name, is secret. A task gives a
  parameter a value: `PUT /tasks?event=fastsatt`
  on the server, `WorkerBuilder.parameter(name, text)` in Java. A given value is text, read as the type of the
  parameter's default (a whole number, `true` or `false`, or any text), never filled in, and its parameter's default
  is then not read at all; a name the specification has no parameter of is refused
  (`variable.unknown-parameter`), and so is a value its type does not take (`variable.parameter-type`). A default
  that cannot be had (a name in it that holds nothing, a function that fails) fails the build, with a
  `ParameterException` that names the parameter and shows no value. Every
  function sees the parameters, and so does every login.
- **`topic`** is the topic the run publishes to, a template that the parameters fill in when the worker is built
  (`topic "sirius-person-${event}"`): one text collects to one topic for each value a task gives. A topic given to the
  worker (`WorkerBuilder.topic`) replaces it for the whole run: the run reads its page marks from it and publishes
  to it.
- **`source "url" { ... }`** is where the functions' requests go. A request's URL that starts with `/`, once filled
  in, is the source's URL followed by it; any other URL is used as it is. So `"${url}"` is relative or absolute as
  its value is: a next link a source gives whole goes where it says, and a path goes to the source. A URL that is
  written with `/` first in a specification without a source is refused (`check.no-source`); one that only its value
  makes relative fails its request. The source's URL is a template the parameters fill in once.
  - Its **`header`** lines are sent with every request, the requests of a login too, each value a template that the
    parameters fill in, before the headers of the request's login and the request's own; a header that both have is
    sent with both values, the source's first. When the source has no header, the headers given to the worker
    (`WorkerBuilder.header`) are sent instead, as written.
  - Its **`certificate`** names the certificate bundle the HTTP client uses for TLS; see
    [Client certificates](developer-guide.md#client-certificates).

### Requests

A `get`, `post`, `put` or `delete` function sends one request, then runs its steps in order on the response. A step
that fails ends the function there, and the steps after it do not run.

- The URL and each header value are templates, filled once before the first attempt. A URL that is not a URI fails
  at once, without an attempt.
- **`body text`** and **`body form`** are a template filled once, sent in the platform's charset; a form has the
  `Content-Type` `application/x-www-form-urlencoded`, and its filled values are not URL-encoded. `body form sign
  identity as name "..."` signs a JWT grant with the identity (below) and fills it into the template under `name`.
  **`part`** lines make one multipart body (`multipart/form-data`, a random boundary): a value and a file name are
  filled in as every value is, a text part is sent in UTF-8 whatever charset it names, and a file part has no
  `Content-Type` of its own. A `put` sends its body as a `post` does; a `get` and a `delete` send none.
- **`accept`** says which answers pass: without it a 200 only; with it, each status code of its ranges that dc knows
  (200 to 206, 300 to 305, 400 to 415 and 500 to 505), either whatever the body, or, with `when query is "a", "b"`,
  when the query of the body gives one of the values. A code that one `accept` takes without a `when` is accepted
  whatever another says. Any other answer fails the attempt with an `HttpErrorException`, whose message masks the
  URL's query and the secret headers and gives the body by its size and type only.
- **Attempts.** An attempt that fails (no answer within `data.collector.http.request.timeout.seconds`, a refused
  connection, an answer `accept` does not take) is tried again after `data.collector.http.request.napOnRetryInMillis`,
  up to `data.collector.http.request.retryCount` attempts; then the request fails with `No response received` and the
  last failure as its cause. An attempt that is not waited for any more (a timeout, a stop, a failure of the run) is
  aborted: its connection is closed.
- **`retry while status every duration`** (a `get` only) sends the request again after the wait while its answer has
  that status, with no limit. Every request under a `get` with `retry while`, to any depth, follows the rule too,
  whatever its method.
- When a `get` splits its items with `json-items` or `xml-items`, its body goes to a temporary file, which the items
  are read from. The file is deleted when the steps of its function have ended, however they end, and when the
  request fails.

### Feeds

A `feed` asks for a source page by page: one request for each page, its steps on each page's response, and the paging
value, which its URL reads, moved on from page to page. A feed is a function, and is called as any function is.

```
feed enheter "/enheter/?page=${page}&size=${pageSize}" {
  start page = 0
  items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
    store enhet
  }
  next page = jq '.page.number' + 1
}
```

- **The request lines** (`auth`, `header`, `body` or `part`, `retry`, `accept`) are those of a request, and are sent
  with every page; a feed is a `get`. The URL must read the paging value: a URL that does not would ask for the same
  page again and again, and refuses the specification (`variable.paging-unread`).
- **`start name = value`** gives the paging value of the first page, with its type: `start page = 0` is the number 0.
  **`start name = get "url" query`** asks for it: the request is sent once, with the feed's request lines, and the
  query reads the first paging value from its answer (Enhetsregisteret's updates start at the first update of a page
  of one). A start reads the parameters, the specification's and the feed's, never its paging value. A start that gives
  `null` asks for no page: the feed has nothing to start from, and ends.
- **The steps** run on each page's response, as a request's steps do; a page sees the parameters and its paging
  value, under its name.
- **`next name = query`** reads the paging value of the next page from the page, with its type; with `+ n` or
  `- n` after the query, the query's whole number plus or minus `n` ([Values](#values)). The name is the start's: a
  feed has one paging value, and a `next` of another name refuses the specification (`check.next-name`).
- **`stop when query op query`** compares two values of the page, `=`, `!=`, `<`, `<=`, `>` or `>=`, by one rule
  whatever query gave them; a whole number, `true` or `false` alone is a query that gives itself
  (`stop when jq '.last' = true`). A number is a number of any type (`2` equals `2.0`), and so is a text that reads as
  one:
  an optional minus, digits, and an optional decimal part after a point (`"10"`, `"-2.5"`), spaces around it left
  out. XPath, regex and CSS give text, and their `"10"` is the number 10, so `"10" >= "9"` holds and `"2" >= "10"`
  does not.
  - `<`, `<=`, `>` and `>=` compare numbers only. A value that is not a number (a text that does not read as one, a
    boolean, `null`, a list) fails the page, with a message that names the feed and the side, never the value.
  - `=` and `!=` compare two numbers as numbers (`"2"` equals `2`), and any other two values as they are: a text
    equals the same text, a boolean the same boolean, `null` only `null`.

  A name that the feed does not see refuses the specification (`variable.unset`).

**A feed ends** at the first of these, and only there:

1. a page's `next` gives `null` (also when the query finds nothing);
2. a page has no items: its `items` step finds none (a feed without an `items` step goes on until 1 or 3);
3. its `stop when` holds on a page.

The page that ends the feed is complete, and kept when it has items. `stop when` is asked after the page's steps; a
page without items ends the feed before it is asked.

**Pages complete in order.** The next page is asked for once the last page's steps are done and the feed does not
end at it. How far ahead the feed reads is the task's read-ahead ([Task settings](#task-settings)): with 0, the
default, the next page is asked for when the last one is complete; with `n`, while fewer than `n` positions are counted
and not yet published, over all pages so far.

**Every complete page is kept**: its response body is written to `<topic>-pages` (content key `page`) under its page
mark, from which a later run resumes ([Resuming](#resuming)). A page the entry limit cut is not kept.

**A feed gives nothing back** to its caller. Its parameters are given by the call of it: a call's arguments are read
from the caller's document once, and are the same on every page. A feed that is the start function takes no
parameter (`check.start-parameters`).

### Steps

- **`items split key query { ... }`** splits the response into items and gives each its key, read by `key` from the
  item, as the name `key`, and its own `var` lines, read from the item. The items are counted first, and
  then each item's steps run on a thread of its own, at most `data.collector.worker.threads` items at once; the items
  of a response split by a query are waited for after every `data.collector.parallel.queueBuffer.threshold` items
  when that is set, and those of `json-items` or `xml-items` after every thousand. A response without items ends the
  stream, and the function's later steps do not run. Once an item has failed, or the task's entry limit has ended the
  stream, no item starts any more and the rest of the response is not read.
- **`store key`** buffers content under the position of the item it is in, with the content key `key` (a template).
  Directly in `items` it stores the item itself, with the state of its `with` block (each value a template); in an
  `each`, or in a function called from the item, it stores the response of its function, without state. An item that stores nothing is no message and holds nothing back. A `store` must be inside `items` on every
  call path ([Checks on the model](#checks-on-the-model)).
- **`call function(name = query, ...)`** runs another function, which says what it takes:
  `get person(id) "/personer/${id}"`. A call gives each parameter of the function, and nothing else
  (`check.missing-argument`, `check.unknown-argument`). Each argument is read from the document of the step the call
  is in (its function's response, the item, or the element of an `each`), with the names the step sees; a name alone,
  `call person(id)`, passes the value of that name (`id = id`), and `id = key` the item's key. The called function
  sees its parameters, the specification's, its paging value when it is a feed, and what its login gives: nothing of
  its caller. It gives nothing back. A request function fetches its own response, and its steps
  read that response, so a call nested to any depth reads what its own function fetched, and a step after a call
  reads its own function's response.
- **`each split { ... }`** runs its steps for each element of the document of its step, one after the other, on the
  thread it is on. Its split, and a query under it, is evaluated without the step's names, so it takes no binding.
- **`process "name" yields names`** runs a processor (`io.descoped.dc.api.Processor`): a new one of the given name
  for each step, made by the worker from a `ProcessorProvider` of that name or a class registered with
  `WorkerBuilder.processor(Class)`; no class is loaded by a name from a specification. The processor is given the
  response of the step's function and the names the step sees (`Processor.Input`), and the names it gives back are
  seen by the later steps of the function, and by an argument of their calls. The step fails when a name it `yields`
  is not among them. A processor can give back any name, so the check reads nothing after a `process` step in its
  function as not set: such a read is neither refused nor warned about, and fails the run when the processor did not
  set it. A function the step's function calls sees only what the call gives it.

### Task settings

Three things are how a run goes, not what it collects, and are settings of the task, not lines of
the text: `PUT /tasks?limit=…&read-ahead=…&debug=…` ([REST API](rest-api.md#put-tasks)), or the worker's builder
(`stopAtNumberOfIterations`, `readAhead`, `debug`). Every other query parameter of `PUT /tasks` gives a value for a
parameter of the specification; a specification cannot have a parameter named `limit`, `read-ahead` or `debug`
(`check.reserved-name`), so a name is never both. What a task does not give is the default of the configuration's
`data.collector.task.limit`, `data.collector.task.read-ahead` and `data.collector.task.debug`
([Administration](administration.md#task-settings)).

- **`limit`** ends the stream early: the count adds one for each `items` step that runs and one for each item
  started, from -1, and an item is not started once the count has reached the limit; the stream ends there. So a
  limit of 26 on pages of 10 writes 24 entries. The page the limit cuts is not kept, so a later run writes the rest of
  it. Without a limit, the stream ends where the source does.
- **`read-ahead`** is how many positions a feed reads ahead of what is published (above); 0 by default.
- **`debug`** logs, at INFO, each response a run fetches: its status and URL (masked), the names the step sees
  (secret values masked) and the document.

### Queries

A query reads a value or a list of parts from a document. A pipeline `a | b` gives the result of `a` to `b`.

A query in a **query language** is the language's name and its text in a raw literal: `jq '.id'`. A query language is
a feature: the `uses` line names it with its version, `uses api 1, jq 1`, and a query of a language the line does not
name is refused at the query (`spec.not-in-uses`). The name is looked up among the query languages dc has, `jq`,
`xpath`, `regex` and `css`, and among those a deployment adds
([developer guide](developer-guide.md#adding-a-query-language)); a specification never names a class. A name dc does
not have refuses the specification at its `uses` line (`spec.unknown-feature`), and a text the language does not read
at the query (`query.syntax`). A language reads the document at hand (the response, the item, or the element of an `each`),
or, as `regex` does, the text of the query before it in a pipeline. An item that one language split is read by
another from the bytes the first wrote for it: an item of `css` read by `jq` is its HTML parsed as JSON, and fails.

- **jq** (`jq '...'`, jackson-jq with the jq 1.6 function set) reads JSON. The document must be a JSON object at the
  top: an array at the top fails; `json-items` splits one. As a split every result is a part; as a value the first
  result is used.
- **XPath** (`xpath '...'`) reads XML, parsed without namespaces; a document with a DOCTYPE fails. As a split each
  node found becomes a document of its own, so a query on an item starts at the item's root element (`/entry/id`).
  As a value an element gives its text, an attribute or a text node its value, and a query that finds nothing fails.
- **regex** (`regex '...'`, a Java regular expression) reads the text of its input and gives the whole first match,
  or `null` when nothing matches. It needs an input and takes no binding.
- **CSS** (`css '...'`, a CSS selector as [jsoup](https://jsoup.org/cookbook/extracting-data/selector-syntax) reads
  it) reads HTML, parsed as a browser parses it, in the charset its bytes or its `<meta>` name (UTF-8 if none);
  nothing in it is run or fetched. As a split each element found becomes an item of its own, so a query on an item
  reads the element itself and what is in it (`css 'li::attr(data-id)'` on an item `<li data-id="b1">`), and the
  item is stored as the element's HTML, as it was in the page. As a value, `css 'h2'` gives the text of the first
  element found, its white space joined as a browser shows it, and a selector that ends in `::attr(name)` gives that
  element's attribute: `css 'a[rel=next]::attr(href)'` is the link of the next page. An element or an attribute that
  is not there gives `null`, so a feed whose last page has no next link ends there: its `next` gives `null`. A
  query that gives an attribute splits nothing, and as the split of `items` or `each` refuses the specification
  (`query.not-a-split`). CSS takes no binding.
- **A name** alone gives the value of that name, with its type (`id = key`), and **a whole number, `true` or
  `false`** alone gives itself. Neither takes an input, so neither stands after a `|`.
- **`body`** gives the body of the function's response as text, for example a token that a request of a login is
  answered with: `next altinnToken = body`.
- **`json-items`** and **`xml-items`** split a large body without holding it in memory, only as the split of `items`
  directly in a `get`. `json-items` gives each object of a JSON array at the top; query the items with jq.
  `xml-items` gives each child element of the root as a document of its own, read without namespaces as XPath reads
  a body, with the namespace declarations of the root: `<hendelser><hendelse>...</hendelse></hendelser>` gives each
  `hendelse`, queried as `/hendelse/sekvensnummer`.

**A value keeps its type.** jq gives a whole number as a `Long` (also one written `2.0`) and any other number as a
`BigDecimal`, a boolean as a `Boolean`, a string as a `String` and JSON's `null` as `null`; an object or an array
gives `null`. XPath, regex, CSS and `body` give text. A paging value, a call's argument, an item's `var` line and a
binding hold a value with its type. A number read as text (XPath, regex, CSS) is compared as a number by `stop when`
and added to by a `next`, both of which read a text that reads as a number as one. An item's key, its position, is
the text of its value, and so are the input of a regex and the value an `accept ... when` compares. A value is
written into a text as [Values](#values) says.

A query's text is never a template: a `${` in the text of a query that reads the document (jq, XPath, CSS) refuses
the specification (`query.template`). A value of the run reaches a jq or an XPath query through a **binding**,
`with { name }` or `with { name = other }`, which the query reads as `$name`; regex and CSS take none (a binding on
one refuses the specification, `lower.bindings-not-taken`). A bound value keeps its type: in jq a text is a string, a
number a number, a boolean a boolean, a JSON node itself and `null` is `null`; in XPath a text is a string, a number a
number and a boolean a boolean, and there is no `null`. Any other value is its text in both. A binding of a name
that the function does not see refuses the specification (`variable.unset`); a query whose bound name the run has
not set (after a `process` step), and in XPath one whose bound name is `null`, fails the step with a message that
names the binding and the name, never a value. In moveit's example the folder to download from is a parameter of
the specification, and the query that finds its id binds it:

```
call files(folderId = jq '.items[] | select(.path == $rootFolder) | .id' with { rootFolder })
```

### Identities

An `identity name jwt { ... }` signs a JWT grant for a `body ... sign name as ...`, as Maskinporten takes it. The grant
is signed with RS256 with the key of the certificate bundle of `bundle`; its header holds `alg` and `x5c`, the
bundle's certificates, each checked for validity. `iss` is the `issuer` and `aud` the `audience`; then every `claim`
and every line of the identity is sent under its own name, sorted by name; then `iat` (now), `exp` (now plus the
`ttl`) and `jti` (a random id). Every line and every claim is a value, filled in with the names the signing request
sees as every value is: a name in it that holds nothing fails the grant before it is sent.

### Logins

A login says how a source lets a run in, apart from the requests that collect: the requests that get a token, and
the headers the token gives. A request that needs it names it with one line, `auth name`, and carries no token
header or parameter of its own.

```
parameter username = setting 'moveIt.server.username'
parameter password = setting 'moveIt.server.password'

auth moveit {
  post "/api/v1/token" {
    body text "grant_type=password&username=${username}&password=${password}"
    next token = jq '.access_token'
    expires after jq '.expires_in' seconds
  }
  header Authorization = "Bearer ${token}"
}

feed files(folderId) "/api/v1/folders/${folderId}/files?page=${page}" {
  auth moveit
  ...
}
```

- **What it is.** `auth name { ... }` is a header line of the specification. It has one or more requests, each a
  method and a URL without a name, with the lines a request function has (`header`, `body` or `part`, `retry`,
  `accept`), then its `next` lines and at most one `expires`; then one or more `header` lines, which are what the
  login gives. A request names the login it uses with `auth name`, at most once; a function it calls uses a login
  only when it names one itself.
- **When it runs.** Before the first request that uses it, once for the run; every request that uses it is sent with
  the headers it gave. Several requests that need it at once wait for one login: a login runs one at a time, never
  twice at once. Its requests run in order, each sent as a request function's is, with the source's headers,
  its attempts and its `accept`. A run that resumes runs its logins again.
- **Renewal on a 401.** A request that uses a login and is answered `401`, which neither its `accept` nor its
  `retry while` takes, runs the login again and is sent again once with the new headers; that is not one of its
  attempts. The requests that got the `401` with the same headers wait for one new login. A second `401` is the
  request's failure, at once, with no more attempts.
- **Expiry.** `expires after query seconds` reads, from the response of its request, how many seconds the login's
  headers hold, a whole or a decimal number, counted from the start of the login; of several, the earliest wins.
  After that time the login runs again before the next request that uses it. Without `expires`, or with a time too
  long to count in milliseconds, the headers hold for the run, or until a `401`.
- **A login that fails fails the run**: its requests failed (after their attempts), a query or a header of it
  failed, or a renewal failed. The run's failure is "The login 'name' failed" with the cause; the request that needed
  it is not sent.
- **What it sees.** The parameters of the specification only, never a name of the request that uses it. A request
  of a login sees the `next` values of the requests
  before it, a `next` and an `expires` those of its own request before it too, and the headers all of them. A `next`
  of a login is set only inside it: no function sees it. The [variable check](#a-variable-that-is-not-set) checks a
  login's reads in that scope.
- **Its values are secret.** The `next` values of a login and the headers it gives never reach a log, an exception
  message, the health output, a manifest or a dry run's answer: every header a login gives, and every header its own
  requests fill in (a string with a `${...}`, a setting or a call), is masked wherever a run masks a secret header,
  whatever its name ([Masking](administration.md#secrets-in-logs-messages-and-health)). A login
  writes nothing to the stream.

### A dry run of one page

A dry run tries one request function, or one page of a feed, against a response saved from its source, with nothing sent and nothing stored,
and tells what a run would do with that response. The server answers it at
[`POST /specifications/dry-run?function=<id>`](rest-api.md#post-specificationsdry-run); in Java it is
`DryRun.run(model, function, savedResponse, parameters, arguments, configuration)` (`io.descoped.dc.core.executor`). Save a page
from the source once (`curl -i`, or a recording of a golden run), then change the text and try it again until the
page gives what it should, before a run writes anything.

The engine runs the function's own steps, as a run runs them, so what a dry run says a page gives is what a run gives
for that page:

1. The text is read and checked as `PUT /tasks` checks it; a text with an error is answered with its diagnostics.
2. The specification's parameters are read, as when a worker is built; the dry run gives values for them as a
   task does (`parameters`), and the check reads each as the type of its default.
3. The function is given its parameters as the arguments of the dry run (`arguments`), as a call gives them: one that
   is not given, and an argument the function does not take, is refused. A feed runs one page: its paging value is the
   argument of its name when the dry run gives one, or else its start's value. Give it to try a later page: with
   `start page = 0`, the argument `page = 3` tries page 3. A feed whose start is a request needs its paging value
   given: a dry run has one answer, the page's.
4. The function's request is made, as a run makes it, and answered with the saved response. `accept` checks the
   answer; an answer it refuses fails the page at once, without a second attempt. The request is told with its URL
   filled in, but each name that is secret, each setting and each call written as `****`, the source's URL too, and
   with its secret headers masked; so is the request a call would send.
5. The steps run on the response: the items are split and keyed, each item's steps run, and what a `store` would
   buffer is told by position. A `call` is told, with its own arguments and the request its function would send
   first, and is not followed: the called function sends nothing and stores nothing.
6. A feed's `next` is read and its `stop` asked: the dry run tells the next paging value, whether the feed ends at the
   page (`ends`), and the page mark the page would be kept under in `<topic>-pages`.

A step that fails ends the page, as in a run; the dry run tells the failure, with what the steps did before it.

What a dry run cannot do:

- **A `process` step** in the function is refused: a processor is code dc does not see into, which could send or
  store. What a `process` step of another function gives reaches the function as an argument of its call: give it as
  an argument of the dry run.
- **A signed body** (`body ... sign`) is refused, in the function or in a function it calls: a dry run loads no
  certificate bundle, and the request a call would send is made with its body.
- **`retry while`** is refused when the saved response has the status the rule sends the request again for: a dry
  run has one answer. Save the answer that ends the retry; with another status, the rule does not apply.
- **The task's entry limit** is not applied, and **the store's limits** are not checked: a dry run stores nothing.
- **The function runs alone**, not under the function that calls it in a run: a `retry while` of a `get` above it,
  which its requests follow in a run, does not apply.
- On the server, **no setting is set**, so that no configuration value reaches the answer: give a parameter whose
  default reads a setting as a parameter of the dry run.
- **No login runs.** A request that uses one is made with each header of its login as `****`, and the request names
  its login (`auth`), in the answer and for a call. A `401` in the saved response does not renew it: it is refused as
  any answer `accept` does not take. A signed body of a login is not refused, since the login does not run.

## Values

A value is one of these, and nothing in it is run as code:

- **A string**, `"..."`: text with names and calls in it. `${name}` is the text of the value of the name, and
  `${provider.function(argument, ...)}` the text of what the function gives; the text around them is kept as it is.
  A `${` holds one name, or one call, and its `}`; anything else is a mistake at the `${` (`syntax.placeholder`). A
  `$` before `{` that is text is written `\$`.
- **A whole number**, `true` or `false`: itself, a `Long` or a `Boolean` (`parameter pageSize = 20`).
- **`setting 'name'`**: the value of the key `spec.name` of the worker's configuration, as text, or nothing when the
  key is not set. No other key of the configuration can be read. In the server the configuration is the server's:
  configuration files, environment variables with the prefix `DC_` (keyed without it) and system properties.
- **A call**, `provider.function(argument, ...)`: what a function a deployment gives returns for the values of its
  arguments ([developer guide](developer-guide.md#functions)). A call is a whole value, and in a string each
  `${...}` holds one. An argument is a name, a text in quotes (`'...'`, a `'` in it written `''`; plain text, which
  holds no `${`), a whole number, `true`, `false` or a setting: never another call and never a query. In a string,
  spaces stand only after a `,`.
- **A query**, where the grammar takes one: the arguments of a call, the key and the `var` lines of an item, a
  feed's `next` and `stop when`, and the split of `items` and `each` ([Queries](#queries)). A name alone is a query
  that gives the value of the name, and a whole number, `true` or `false` alone one that gives itself
  (`stop when jq '.count' = 0`).

Two more rules, and nothing else reckons with a value:

- **A `next` adds a whole number.** `next name = query + n`, or `- n`, gives the query's whole number plus `n`
  (`next page = jq '.page.number' + 1`). A text that reads as a whole number counts as one, since XPath and regex
  give text; any other value fails the page, and so does a sum past what a `long` holds. A query that gives nothing
  gives nothing, which ends the feed. Anything else is reckoned in a query language: `jq '.page + 1'`.
- **Comparisons are in `stop when` only:** `=`, `!=`, `<`, `<=`, `>` and `>=` between two queries ([Feeds](#feeds)).

**How a value is written into a text.** A text is written as it is, a number in decimal, without an exponent and,
when it is whole, without a fraction (`5`, never `5.0`), and a boolean `true` or `false`. A field that needs text and
holds another value (`header X-Size = 20`) is written so. Nothing (`null`) is never written: a name that holds
nothing, a setting that is not set and a call that gives nothing fail the step with an `EvaluationException` that
names the field and the name, the setting or the function, never a value
(`The name nextPage in url is null: a null cannot be written into a text`). So a request with a `null` in its URL, a
header or its body is never sent, and a content key or a state value with a `null` is never published. A function
that throws fails the step too, with a message that names the function and the class of what it threw, never its
message.

**When a value is filled in.** The parameters' defaults, the topic and the source's URL once, when the worker is
built; the source's headers, a request's URL, headers and body (its `part` lines too), and the fields and claims of
the identity that signs it, for each request, once before its attempts; a feed's `start` when the feed starts from no
page mark; its `next` and `stop when` on each page; the key and the state of a `store` at each `store`. A parameter
value or a header given to the worker is a value as it is: it is never filled in, and a `${` in it is text.

**What a value sees.** The names of the step it is in: the parameters of the specification and of its function, a
feed's paging value, an item's `key` and `var` lines, and what a `process` step in its function set. A read of a name
that is not seen is refused before the run ([A variable that is not set](#a-variable-that-is-not-set)); after a
`process` step, a name that is not set fails the step with a message that names it, never a value. A setting is no
name: it reads the configuration, and is never a finding.

**Secret values.** A setting is how a credential reaches a specification, and a function may make a signature or a
token, so what holds one is secret, whatever its name: a parameter whose default reads a setting, also as an argument
of a call, makes a call, or reads a secret name; a parameter of a function that a call gives a value reading a secret
name of the caller (a name, or a binding of a query), and a `var` of an item that reads one, in that function only,
also through calls in `items` and `each` and calls of feeds; and a header of the source, of a function or of a
login's request whose value reads a setting, makes a call or reads a secret name. A secret parameter of a feed does
not count in its page mark. Their values are masked wherever a run masks a secret
([Masking](administration.md#secrets-in-logs-messages-and-health)), and the URL a dry run shows writes each secret
name, each setting and each call as `****`.

### A call of a function no provider gives

A provider of functions is a feature: the `uses` line names it with its version, `uses api 1, sign 1`. A
specification that names a provider dc does not have is refused at its `uses` line (`spec.unknown-feature`, whose
message names the features dc has), one that calls a provider its `uses` line does not name at the call
(`spec.not-in-uses`), and one that calls a function its provider does not give, or gives a call another number of
arguments than the function takes, does not run either: `WorkerBuilder.build()` refuses it with a `PlanException`;
the server answers `PUT /tasks` with the diagnostics, and `POST /specifications/validate` gives them without running
anything ([REST API](rest-api.md#post-specificationsvalidate)). Every call of every value a run fills in is looked
up. Each call that is not there is one `Diagnostic`, with

- the code `function.unknown`, or `function.arguments` for a call with the wrong number of arguments;
- the address of the part of the model that holds the value, and the field, as for any value: the record's component
  (`url`, `value` of a body, `key` of a store, `value` of a feed's start), or, for a value in a list or a map, an
  address of its own and no field (a header's value `:headers[name][i]`, a state entry `:state[name]`); the fields
  of the identity of a signed body are at the body's `sign`. The topic, the source and a parameter of the
  specification have no address, and the field `topic`, `source.url`, `source.headers[name]` or `parameters[name]`;
- a message that names the call and the functions of the provider.

The server gives each diagnostic its place in the text through the source map, so it points at the text itself. For
example, in a dc whose provider `sign` gives the function `hmac` only, the start function

```
get start "https://api.example.test/${sign.md5(page)}" { ... }
```

is refused with

```text
ERROR function.unknown start (url) [25-42]: The call sign.md5 names a function the provider sign does not give: it has hmac
```

### A wrong query

`WorkerBuilder.build()` refuses a specification with a wrong query in the same way, with a `Diagnostic` for each, at
the query's address and the field `text` (or `bindings`, or `language`):


- `query.syntax`: a query its language does not read: a jq query, an XPath expression, a regular expression or a CSS
  selector that does not compile. The message names the language and shows the query's text, which is the
  specification's, and the language's problem. The offsets are those of the character the language names (the end of
  the text when the text ended too soon); XPath and CSS do not say where, and their diagnostics have none, except for
  the name in `::attr( )` of a CSS query.
- `query.not-a-split`: the split of an `items` or an `each` step that gives one value, not a list: a regular
  expression, a CSS query that ends in `::attr(name)`, `body`, a name alone, or a whole number or a boolean, at the
  step and the field `split`.
  A split that does not compile is a `query.syntax` error only.
- `query.template`: a `${` in the text of a jq, an XPath or a CSS query, with the offsets of the `${...}`. The text is
  not compiled; a value is given to a jq or XPath query with a binding. The rule has no exception: a `${` inside a
  string of the query is refused too.
- `query.binding-name`: a binding whose name the query cannot read as `$name`. A name is a letter or an underscore,
  then letters, digits and underscores (jq reads `$a-b` as a subtraction).
- `query.binding-out-of-scope`: a binding on the split of an `each`, or on a query under it, which is evaluated
  without the step's names, so its bindings can have no value.

A query is reported once. For example, the items of the start function `start`

```
items jq '.items[] | select(.path == "${rootFolder}")' key jq '.id ]' { store item }
```

are refused with

```text
ERROR query.template start#0:split (text) [28-41]: A query text is not a template: the ${ at offset 28 is not evaluated; a value of the run is given to a query with a binding, which the query reads as $name
ERROR query.syntax start#0:key (text) [4-5]: The jq query ".id ]" does not compile: Encountered " "]" "] "" at line 1, column 5.
```

### A variable that is not set

`WorkerBuilder.build()` refuses a specification that reads a name where it is not seen, in the same way, with one
`Diagnostic` of the code `variable.unset` for each place and name. Each function is checked once, on its own, since
it sees only what it is given, whatever calls it. The check runs when the texts and queries compile. What it looks
at:

- every name of a value, in a string or as an argument of a call (a URL, a header, a body, the key and the state of a
  `store`, every field and claim of an identity), a name alone in a query (`call f(id)`), the topic, the source's URL
  and headers, and the default of a parameter of the specification;
- every binding of a query;
- the `start`, `next` and `stop when` of a feed, and whether its URL reads its paging value (`variable.paging-unread`);
- each login a request reached from the start function uses, once, in its own scope (below);
- the values a task gives: a name the specification has no parameter of (`variable.unknown-parameter`), and a value
  its parameter's type does not take (`variable.parameter-type`), at the field `parameters[name]`, with a message
  that names the type and never shows the value. `SpecificationCheck.of(model, parameters)` takes them;
  `POST /specifications/validate`, the dry run and `PUT /tasks` give them.

What each part sees, as the engine does it:

- the specification: a parameter's default sees the parameters written before it; the topic and the source see the
  parameters;
- a function: the parameters of the specification and its own, nothing of its caller;
- a feed: its `start` sees the parameters, the specification's and its own; each page sees them and the paging
  value, under the start's name, and so do its steps, its `next` and its `stop when`;
- a call: its arguments are read with the names its step sees;
- an item: its `key` and its `var` lines, each seeing those before it;
- a `process` step: anything. No read after a `process` step in its function is a finding, neither an error nor a
  warning: what a processor gives back cannot be known before the run;
- a login: it sees the parameters of the specification only, and its requests the `next` values of the requests
  before them (see [Logins](#logins)). A finding in a login has the login's address (`auth api:requests[0]`), and its
  message says what a login sees.

A setting is never a finding, nor the provider or the function of a call: neither is a name.

The diagnostic has the address of the part that holds what reads the variable, and its field, as for a call of a
function no provider gives (`url`, `value` of a body or of a feed's start, `key` of a store, `bindings`; none for a
name alone in a query), in its function. The topic, the source and a parameter of the specification have no address,
and the field `topic`,
`source.url`, `source.headers[name]` or `parameters[name]`. The message names the name and where it is read, and
says what a function sees, never a value or a text. For example, a feed whose start reads a variable nothing sets, and whose
URL does not read its paging value

```
feed loop "https://source.test/items" {
  start from = "${never}"
  items jq '.items[]' key jq '.id' {
    store item
  }
  next from = jq '.next'
}
```

is refused with

```text
ERROR variable.paging-unread loop (url): The URL of the feed loop does not read its paging value from: every page would ask for the same URL; write ${from} where the page goes
ERROR variable.unset loop:start (value): The variable never is read by the start of the feed loop: a function sees the parameters of the specification and its own, its paging value in a feed, and the key and the variables of an item; nothing of its caller
```

## Positions and the content stream

A position names one published item, for example an event id or a sequence number. dc buffers content in the
content store under a position, and publishes positions to the specification's topic. The content store provider is
chosen with `content.stream.connector` (`discarding`, the default of a `Worker` built without the setting, or
`rawdata`, which the server's `application-defaults.properties` sets and the only one in the server image); see
[Architecture](architecture.md#the-content-stream).

### Publishing order

Each item of `items` has its place in the stream, in the order its page gives the items, and pages in the order they
come. What an item stores is buffered at its position at once, and the item is done when its steps are. An item is
released when it and every item before it are done, so positions are published in the order of the source, while
items run at once. Several `store` steps with different keys add several documents to one position, and become one
message. A position twice, in a page or across pages, is published twice.

### Page documents

Each complete page of a feed is published to `<topic>-pages`, with the content key `page`, when every item of it, and
of every page before it, is published. Its position is its **page mark**, a JSON object:

```
{"feed":"enheter","values":"eb5f171d84bbe62d","page":4,"next":5}
```

- `feed`: the id of the feed;
- `values`: a hash (16 hex digits of a SHA-256) of the values of the feed's parameters, those it declares
  (`feed files(folderId) ...`), each by its name and its value as text, in order, so that the same feed for another
  folder or another account is another feed. A parameter whose name is secret (it holds `key`, `token`, `secret`,
  `signature` or `password`, or is a secret header's, a header a login gives among them) is left out, so no digest of
  a secret is written to the stream, and a new key or token resumes the feed instead of starting it over. Nothing
  else counts: not the paging value, not a parameter of the specification, not a setting, not a header. A run with other
  values of the specification's parameters writes to another topic when its topic reads them
  (`topic "sirius-person-${event}"`); one whose topic does not read them resumes the feed as the same;
- `page`: the paging value of the page, with its type (a number is a number, a text a text);
- `next`: the paging value of the page after it, or `null` when the feed ended at the page.

A page without items, a failed page and a page the entry limit cut are not kept, so the last page mark is always that
of the last complete page.

A page mark is a position, and is at most as long as a position of the content store may be
(`rawdata.limits.max-position-bytes`, 2,000 bytes in UTF-8 by default). It holds two paging values, so a feed that
pages by a continuation token needs a token of less than about half that: a mark that is longer fails the feed at that
page, with a message that names the feed and the limit, never the token. The page's entries are written; the page and
the pages after it are not, and a later run that meets the same token fails the same way.

### Resuming

Where a run resumes is dc's, and a specification says nothing about it. When a run starts, dc reads the last page mark
of `<topic>-pages` and the last position of the topic. A feed whose id and values are those of the mark starts from
the mark's `next`, or, when the feed ended at that page, from the page itself; any other feed starts from its `start`.
So a feed resumes from the page after the last one it completed, and a feed that ended asks its last page again to
see whether the source has grown.

A position that a run committed is never written again. A resumed run that asks for its last complete page again does
not write its page document again, and writes only the entries after the topic's last position: those the page gained
since, when the source's last page grows. The page topic keeps the document as it was first written. In the first
page that holds the topic's last position, the entries up to and including it are not written again either. The
stream holds each position once.

Only the last page mark of the topic is read: a specification with two feeds resumes the one that wrote the last
page, and starts the other from its start.

## Configuration keys that affect a specification

These keys are read from the worker's configuration (the server's configuration). See
[Administration](administration.md) for all keys.

| Key | Default | Effect |
|---|---|---|
| `data.collector.http.request.timeout.seconds` | `15` | Time an attempt waits for its answer. |
| `data.collector.http.client.timeout.seconds` | `20` | HTTP connect timeout. |
| `data.collector.http.request.retryCount` | `3` | Attempts per request. |
| `data.collector.http.request.napOnRetryInMillis` | `150` | Pause after a failed attempt, in milliseconds. |
| `data.collector.http.version` | `HTTP_2` | `HTTP_1_1` or `HTTP_2`. |
| `data.collector.http.followRedirects` | never | `NEVER`, `ALWAYS` or `NORMAL`. |
| `data.collector.parallel.queueBuffer.threshold` | not set | How many items of a response split by a query start before they are waited for. |
| `data.collector.worker.threads` | number of processors + 2 | The most items a run works on at once. |
| `data.collector.task.limit` | not set | The entry limit of a task that gives none ([Task settings](#task-settings)). |
| `data.collector.task.read-ahead` | `0` | The read-ahead of a task that gives none. |
| `data.collector.task.debug` | `false` | Whether a task that does not say logs each response it fetches. |
| `content.stream.connector` | `discarding` (the server's `application-defaults.properties` sets `rawdata`) | Content store provider. |

## Further examples

Real-world specifications are in [`examples/specs`](../examples/specs). Every one is read, checked and run by the
tests of data-collector-core.

| File | Shows |
|---|---|
| [`enhetsregisteret-test-spec.dc`](../examples/specs/enhetsregisteret-test-spec.dc) | A feed of a JSON API paged with jq, the next page one more than the page (`+ 1`) |
| [`enhetsregisteret-updates-spec.dc`](../examples/specs/enhetsregisteret-updates-spec.dc) | A feed whose start is a request: the first update of a page of one |
| [`enhetsregisteret-download-spec.dc`](../examples/specs/enhetsregisteret-download-spec.dc) | One large JSON array streamed with `json-items` |
| [`altinn3-test-spec.dc`](../examples/specs/altinn3-test-spec.dc) | A login of two requests: a Maskinporten JWT grant (`identity`, `body form sign`) exchanged for an Altinn token (`body`); `each`, the state of a `store` |
| [`moveit-test-spec.dc`](../examples/specs/moveit-test-spec.dc) | A login whose token expires (`auth`, `expires after`), a text body built from parameters that read settings, a `stop when` that compares two numbers, a binding |
| [`ske-freg-konsument-test-spec.dc`](../examples/specs/ske-freg-konsument-test-spec.dc) | An XML feed with a business certificate (`certificate`), several documents for each position |
| [`ske-freg-bulk-uttrekk-spec.dc`](../examples/specs/ske-freg-bulk-uttrekk-spec.dc) | `retry while` |
| [`ske-sirius-person-spec.dc`](../examples/specs/ske-sirius-person-spec.dc) | One text for two events: a parameter (`event`, `utkast` by default, `fastsatt` given by the task) in the topic and the source; `accept ... when` |
| [`ske-freg-konsument-test-spec.dc`](../examples/specs/ske-freg-konsument-test-spec.dc) | A parameter, `base`, for the source's URL |
| [`toll-tvinn-test-spec.dc`](../examples/specs/toll-tvinn-test-spec.dc) | A Maskinporten login and an XML feed |
| [`html-list-spec.dc`](../examples/specs/html-list-spec.dc) | An HTML list read with CSS selectors: each element an item, its text and an attribute, the next page from a link; a made-up source |

[`page-test.dc`](../data-collector-server/src/main/resources/worker.config/page-test.dc) is the example task the
server ships: it pages through an XML feed, stores each entry and the event document it calls under the entry's
position, and keeps the pages. The default of its parameter `base`, the source's URL, holds the placeholder `PORT`,
which `DockerServerTest` replaces before it sends the file to `PUT /tasks`; a task gives another with
`PUT /tasks?base=...`.
