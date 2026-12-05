# Specification language

dc has a text language for specifications. This document describes it: the lexical rules, the grammar, the syntax
tree, the mistakes the parser reports, the layout the formatter prints, how a text is read into dc's model, and what
each part of a specification does when it runs: requests, feeds, steps, queries, expressions and positions.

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
- [Expressions](#expressions)
- [Positions and the content stream](#positions-and-the-content-stream)
- [Configuration keys that affect a specification](#configuration-keys-that-affect-a-specification)
- [Further examples](#further-examples)

## An example

```
specification Enhetsregisteret "Collect enhetsregiseret" {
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
    next page = jq '.page.number' as currentPageNumber | ${currentPageNumber + 1}
  }
}
```

## Lexical rules

- **Comments:** `//` to the end of the line. `//` inside a string, a raw literal or an expression is not a comment.
- **Names:** an ASCII letter or `_`, then ASCII letters, digits, `_` and `-` (`loop-pages-until-done`,
  `SKE-FREG-PLAYGROUND`, `Content-Type`). A name may end with `-`.
- **Strings** `"..."` are templates: text with `${...}` expressions in it. The escapes are `\"`, `\\`, `\$`, `\n`
  (a line feed), `\r` (a carriage return) and `\t` (a tab); any other backslash is a mistake. A `$` that is not
  before `{` is text. A string holds a line break only as an escape, so a body of several lines is written
  `"line one\nline two"`.
- **Expressions** `${...}` are one token, with balanced braces, counted. Inside an expression, a quoted string (`'`,
  `"` or a backtick) hides the braces in it, and a backslash in it escapes the next character. Inside a string, a `"`
  within `${...}` belongs to the expression.
- **Raw literals** `'...'` hold a query. Nothing in them is an escape or a template; a `'` is written `''`. A raw
  literal and an expression have no escape for a line break: a query or an expression says one in its own language.
- **Numbers** are whole, from the smallest to the largest `long`, and may start with `-`: `20`, `-1`. A `-` is a
  number's only when a digit follows it: in a name it is part of the name (`a-1` is a name), and alone it starts no
  token. A **duration** is a number and a unit, `ms`, `s`, `m` or `h`: `15s`, `2m`, `500ms`. `200..206` is a number,
  `..` and a number.
- **Booleans:** where a value is expected, the words `true` and `false` are the booleans, also after `store`.
- White space and line ends mean nothing between tokens. A line ends at `\n` or `\r\n`.
- **No token spans a line end:** a string, raw literal or expression that is not closed on its line is reported at
  its start and ends at the line end, so it does not swallow the rest of the file.
- **Words are contextual:** every word of the grammar can also be a name (`store file`, `header accept`, a function
  named `items`). A word is a keyword only where the grammar expects it. `body`, `json-items` and `xml-items` as a
  term of a query are always those terms, never the name of a query language.

## Grammar

```
file       = "specification" name string "{" { header } function { function } "}" ;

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
next       = "next" name "=" query ;
process    = "process" string [ "yields" name { "," name } ] ;

query      = term { "|" term } ;
term       = ( name raw [ "with" "{" binding { "," binding } "}" ]
             | "body" | "json-items" | "xml-items" | expression | name ) [ "as" name ] ;
binding    = name [ "=" name ] ;

value      = string | expression | integer | "true" | "false" ;
data-name  = name | string ;
```

Every statement but an entry of a store's `with` block starts with its own word, so the grammar needs no line ends.
The order the grammar gives is a rule: headers before functions, a source's `header` lines before its `certificate`,
a request's lines before its steps, the `var` lines
of an items block before its steps, in a feed its request lines, then `start`, its steps, `next` and last `stop`, the
requests of a login before its headers, and a login request's lines before its `next` and `expires` lines. A line out of order is reported and read all the same. A
file holds one specification. A request of a login has no `auth` line: the parser takes the other request lines
there.
The grammar does not make a block unique: two `items` in one request parse. In a `store`, `true` and `false` are
values, not names: `store true` has the boolean `true` as its key, which is the key `true`.

**Names that another system reads.** A `data-name` is the name of a header, of a claim, of a part or of an entry of a
store's state: dc sends it to another system or that system reads it, so it need not be a name of the language. It is
a name or a string: `header "X-Api.Version" = "1"`, `claim "https://example.org/role" = "reader"`,
`part "file[]" file "a.txt" = ...`, `with { "a b" = ... }`. Such a string is plain text: it holds no expression (a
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
| query, term, binding | `Query`, `Term`: `LanguageTerm`, `BodyTerm`, `JsonItemsTerm`, `XmlItemsTerm`, `ExpressionTerm`, `NameTerm`; `Binding` |
| value | `Value`: `StringLiteral` (its `StringPart`s: `TextPart` and `Expression`), `Expression`, `IntegerLiteral`, `BooleanLiteral` |
| leaves | `Name`, `DurationLiteral`, `RawLiteral` |

A value keeps what the author wrote and gives its cooked form too: a `StringLiteral` has its text as written, with
its quotes and escapes, and its parts; a `TextPart` has its text as written and unescaped; an `Expression` has its
text as written and its source, without `${` and `}`; a `RawLiteral` has its text as written, with `''`, and the
query; an `IntegerLiteral` has its text as written and its number, which is also the number of a status code and a
`retry`; a `BooleanLiteral` has its boolean. A `Name` has its text and how it is
written: the word, or, for a `data-name` written as a string, the string with its quotes and escapes (`isString()`),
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

Each mistake is a `SyntaxDiagnostic` (`io.descoped.dc.dsl`): a code that starts with `syntax.`, the file, the span
(the offsets in the text, and the line and the column of its start, from 1) and a message for people. Every syntax
diagnostic is a mistake, so it has no severity. Its `toString()` is `file:line:column code: message`. The diagnostics
come in the order of the text. A caller that needs dc's `io.descoped.dc.api.plan.Diagnostic` maps each
`SyntaxDiagnostic` to it.

| Code | What is wrong |
|---|---|
| `syntax.unexpected-character` | A character that starts no token, such as `#`, or a `$` that is not before `{` outside a string. A run of such characters is reported once. |
| `syntax.unclosed-string` | A string whose closing `"` is missing before the end of its line. |
| `syntax.unclosed-expression` | An expression whose closing `}` is missing before the end of its line. |
| `syntax.unclosed-literal` | A raw literal whose closing `'` is missing before the end of its line. |
| `syntax.unknown-escape` | A backslash in a string that is not `\"`, `\\`, `\$`, `\n`, `\r` or `\t`. |
| `syntax.unknown-unit` | A duration whose unit is not `ms`, `s`, `m` or `h`. |
| `syntax.number-too-large` | A whole number larger or smaller than a `long` holds. |
| `syntax.expected` | Something else stands where the grammar expects a word, a name, a value or a sign. A value is a string, an expression, a whole number, `true` or `false`. |
| `syntax.expression-in-name` | A name written as a string (a `data-name`) that holds an expression. |
| `syntax.invalid-name` | A name written as a string that is empty or holds a control character, also one written as an escape. |
| `syntax.unclosed-block` | A block whose closing `}` is missing. It is reported where the next function (a function word first on its line, not followed by `=`) or the end of the file starts, since nothing else ends a statement. |
| `syntax.out-of-order` | A line in the wrong order (see [Grammar](#grammar)). |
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

**A message never shows the text of a string, a raw literal or an expression**, since a specification may hold a
secret there, and diagnostics are sent back to callers and may be logged. Such a token is named by its kind ("a
string"). A word, a name, a number or a sign is shown, at most 40 characters of it, with a control character written
as its code (`U+0007`).

After a mistake the parser goes on: it skips the statement to the next one of its block and reports the later
mistakes too, without the ones the first causes.

## Limits

The text is input from outside, so the parser holds these limits:

- It reads the text once, in time linear in its length, and uses no regular expressions.
- Blocks nest through `items` and `each`: at most 64 of them in one another (`syntax.too-deep`). No other recursion
  depends on the text; the braces of an expression are counted in a loop.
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
`string(text)`, `template(text)`, `expression(source)` and `raw(query)` give a text written as a string without
expressions (with `"`, `\` and a `$` before `{` escaped), as a string with expressions (each `${` of the text starts
one), as `${...}` and as `'...'`; in a string a line feed, a carriage return and a tab are written `\n`, `\r` and
`\t`. `name(text)` gives a `data-name`: a name when the text is one, else a string. Each writes the token, reads it
back with the lexer, and gives it only when that gives back exactly the text; a text that no token can hold gives
nothing: a raw literal or an expression with a line break, an expression whose braces do not balance, and a
`data-name` that is empty or holds a control character. A string without expressions holds every text.

The rules:

1. **Indentation.** Two spaces for each level of block: the content of a block is two spaces deeper than the line
   that opens it. The specification, and the comments before and after it, start in the first column.
2. **One statement per line.** A block's `{` ends the line that opens it, and its `}` stands on a line of its own at
   the level of that line, also when the block is empty. A statement is on one line however long it is, but for the
   two in rules 4 and 5.
3. **Spaces.** One space between two tokens, but none before `,` and `)`, none after `(`, none between the function
   of a call and its `(`, none between the name of a function and the `(` of its parameters, and none around the `..`
   of a range of codes. The bindings of a query are written `with { a, b = c }`.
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
13. **As written.** Words, names, strings, raw literals, expressions, numbers and durations are printed as the
    author wrote them: nothing is escaped again or changed. A comment is printed as written, but for the white
    space at its end.
14. **Line ends.** Every line ends with `\n`, whatever the text used, no line ends with white space, and the file ends
    with exactly one `\n`.

Before and after (rules 1, 2, 3, 4, 6, 9, 11 and 12):

```
specification EXAMPLE "Example" { topic "example"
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
a string, a raw literal or an expression.

The reader checks one function at a time and only what the model holds. It keeps each header name as written, also
two names that differ only in upper and lower case (`Accept` and `accept`). Whether the records of the model fit
together is checked on the model, after the reading: see [Checks on the model](#checks-on-the-model).

### What the text means in the model

Most lines map to one record each, as their names say. Where the text alone does not say it:

- **The start function is the first function in the file.** The text has no word for it.
- **Parameters.** `parameter name = value` is an entry of the specification's `parameters`, in the written order,
  its value the default. `source "url" { ... }` is the `Source`: its URL, a template, its `header` lines and its
  `certificate`. The names in `(...)` after a function's id are its `parameters`, in order. A call's argument written
  as a name alone, `call f(id)`, is the argument `id` with the query `Reference(id)`; so is a term that is a name
  alone in a query (`id = key`), which reads the value of that name. A name alone cannot be a word that starts a
  statement (`store`, `call`, `items`, `next`, ...): write `${name}` for such a value.
- **A string is a `Template`**: its text, with each expression in it written `${...}`. A value that is one
  expression alone, `${...}` outside a string, is an `Expression`. A string that would hold a `${` the author escaped
  (`\${`) is refused, since a template cannot hold it yet.
- **A whole number and `true` or `false`** are a `Literal`: a `Long` or a `Boolean`. `store true` stores under the
  key `true`, a `Literal` too.
- **A pipeline nests.** In `a | b | c` each later term takes the one before as its input: the model holds `c`, whose
  input is `b`, whose input is `a`. `t as n | ${e}` is `Eval` with the input `t`, the name `n` and the expression `e`;
  a lone `${e}` is an `Eval` without input. An expression after `|` reads the result before it by the name after
  `as`, so that name must be there. `body` is `ResponseBody`; `json-items` and `xml-items` are `StreamItems`. A
  binding `with { a }` binds the variable of the same name; `with { a = b }` binds the variable `b` to the name `a`.
- **`store name`** stores under the key `name`, a template of that text. `store "..."` and `store ${...}` have that
  value as the key.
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
  holds no expression, and all but the values must not be empty. The topic is a template, which the parameters of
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
| `model.repeated-line` | A second `topic` or `source` in the specification, a second `certificate` in a source; a second `auth`, `body` or `retry` in a request or a feed; a second `expires` in a request of a login; a second `start`, `next` or `stop` in a feed; a second line of a kind but `claim` in an identity. |
| `model.body-with-parts` | A request with both a `body` and `part` lines. |
| `model.missing-topic` | A specification without a `topic`. |
| `model.missing-line` | A feed without `start` or `next`; an identity without one of `bundle`, `issuer`, `audience`, `scope` and `ttl`; a login without a `header` line. |
| `model.out-of-range` | A status code that is not from 100 to 599, or a duration of zero, below zero or too long to hold. |
| `model.reversed-range` | A range of status codes whose first code is above its last, such as `404..400`. |
| `model.as-without-expression` | `as` on a term that no expression term follows after `\|`. |
| `model.expression-without-as` | An expression term after `\|` whose term before has no `as`. |
| `model.misplaced-term` | `body`, `json-items` or `xml-items` after a `\|`: each reads the response and takes no input. |
| `model.escaped-expression` | A string that holds an escaped `${`. |
| `model.not-plain-text` | An expression in a string where the model holds plain text (see above). |
| `model.blank-text` | An empty or blank string where the model needs a name (see above), or a name of a header, a claim, a part or a state entry written as a blank string. |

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
  start's `value`, or its `url` and `query`, the next's `query` and the stop's `left` and `right` are under them. The
  input of a query is under its `input`, the raw literal of a language query under `text`, and the expression of an
  `Eval` and its name under `expression` and `bind`.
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
- A `Template` is a string: in the text between its expressions a `"` and a `\` are escaped, a line feed, a
  carriage return and a tab are `\n`, `\r` and `\t`, and each `${...}` of the template is written as it is. An
  `Expression` is `${...}`. Plain text (the name of the specification, the topic, the certificate, a bundle, a
  charset, a processor, a value of `accept ... when`) is a string escaped the same way, and with a `$` before `{`
  escaped too, so that it holds no expression. A `Literal` is its number, or `true` or `false`.
- The name of a header, a claim, a part or a state entry is a name when it is a name of the language, the function
  words too, and else a string escaped as plain text is.
- A query with inputs is a pipeline, the innermost input first: `Eval(input, bind, e)` is `input as bind | ${e}`, and
  a binding of a variable to its own name is `with { a }`.
- A store whose key is a template that is a name, but `true` and `false`, is `store name`; any other key is a string,
  `${...}`, a number, `true` or `false`, and a template `true` is the string `"true"`. An empty state is no `with`.
- A multipart body is its `part` lines; one `Accept` is one `accept` line, and a range of one code is the code
  alone; a duration is written in the largest of `h`, `m`, `s` and `ms` that gives it in a whole number.

### What the text cannot say

Each is a `Diagnostic` with a code of `PrintCodes`, and then there is no text: the printer never gives a text that
reads back as another model, and never throws for anything in a model. A diagnostic has the address of the record
that holds the field, as the [source map](#the-source-map) names it (none for a field of the specification or of an
identity), and the field, the record's component; it has no origin and no range, since there is no text. A message
never shows the text of a template, an expression or a query: it names the field. A name or an id is shown, at most
40 characters of it, with a control character written as its code (`U+0009`).

| Code | What the model holds |
|---|---|
| `print.not-a-name` | An id or a name that the text writes as a name (of a function, a parameter, a variable, an identity, a paging value, a binding, an argument, a query language) that is not a name of the language; a `Reference` to a word that starts a statement, which a name alone in a query cannot be; a query language named `body`, `json-items` or `xml-items`, which are terms of a query; a name of a header, a claim, a part or a state entry with a control character, which a name written as a string cannot hold. |
| `print.line-break` | A line break (`\n`) in the text of a query or in an expression, also an expression of a template: a raw literal and an expression have no escape for it. A string holds one as `\n`. |
| `print.unbalanced-expression` | An expression whose braces do not balance or that leaves a quote open, so the lexer would end it elsewhere; in a template, a `${` whose expression does not close. |
| `print.not-writable` | A text that the lexer would not read back as itself from a string, or from a raw literal for a reason other than a line break. No text has one today; the code keeps the printer from printing a wrong text should the lexer change. |
| `print.inexact-duration` | A duration with a part of a millisecond, which no unit gives in a whole number. |
| `print.out-of-range` | A duration in milliseconds, its only exact unit, past the largest `long`. |
| `print.empty-multipart` | A multipart body without a part: the text writes a multipart body as its `part` lines. |
| `print.no-function` | A specification without a function. |
| `print.unknown-start` | A start that is not a function of the specification. |
| `print.duplicate-identity` | Two identities with the same id. |
| `print.duplicate-auth` | Two logins with the same id. |
| `print.duplicate-next` | Two `next` values of one login with the same name. |
| `print.too-deep` | `Items` and `Each` steps nested deeper than 64. |

The printer takes time linear in the size of the model: it walks the inputs of a query in a loop, and its recursion
is no deeper than the items and each blocks of the model nest.

## Checks on the model

`ModelChecks.check(model)` (`io.descoped.dc.api.plan`, data-collector-api) checks whether the records of a model fit
together, as far as the structure of the model decides it: it parses no expression and compiles no query. It gives a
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
component at fault, or none for the whole step. A message names ids and names only, never the text of a template,
an expression or a query. A login is checked as a request function is, at its own address (`auth moveit`, then
`:requests[0]` and its fields): the names of its headers and of its requests' headers, the identity of a signed body,
the `when` queries of its `accept` lines, and a `json-items` or `xml-items` in a `next` or an `expires`
(`check.misplaced-stream-items`).

The checks never throw for a model the records allow, and they are bounded: a cycle is not followed, the checks walk
the model without recursion, and past their limits they stop with `check.too-large` and do not report which functions
are reached. The 15 example documents give no diagnostic.

What the checks do not look at: an expression, a template or a query (a name that a function does not see, which the
check of a specification finds ([A variable that is not set](#a-variable-that-is-not-set)), a feed whose URL
does not read its paging value, which it finds too), and what dc cannot run although the records fit together, which the check of a specification
reports with its `lower.` codes ([Architecture](architecture.md#the-check-of-a-specification)).

A diagnostic of a text or a query (`expression.*`, `query.*`) has the address of the part of the model that holds
the text, which the source map finds: the server places it at the text itself. A value of a record is its record's
address with the component as the field (a request's `url`, a body's `value`, a store's `key`, a language query's
`text`, an `Eval`'s `expression`, a feed start's `value`); a
value in a list or a map has an address of its own and no field (a header's value `:headers[name][i]`, a state entry
`:state[name]`); the issuer and the time to live of the identity of a signed body are at the body's `sign`. The topic, the
source's URL and headers and a parameter's default have no address; the field is `topic`, `source.url`,
`source.headers[name]` or `parameters[name]`, and the server places them through the source map.

## How a specification runs

A `Worker` (data-collector-core) runs the model of a specification: it evaluates the specification's parameters and
fills in its topic, then runs the start function, the first function of the text. How the engine is built is in
[Architecture](architecture.md#execution-model); this section says what each part of a specification does.

### The specification

- **`parameter name = value`** lines are evaluated once, when the worker is built, before the run, in the written
  order. A default that holds an expression becomes the value of its first `${...}`, with its type (a number stays a
  number); a whole number is a `Long` and `true` or `false` a `Boolean` (`parameter pageSize = 20`); any other value
  is kept as it is. A default reads the parameters written before it, `ENV` and the functions; a name that is none of
  these refuses the specification (`variable.unset`). A task gives a parameter a value: `PUT /tasks?event=fastsatt`
  on the server, `WorkerBuilder.parameter(name, text)` in Java. A given value is text, read as the type of the
  parameter's default (a whole number, `true` or `false`, or any text), never evaluated, and its parameter's default
  is then not evaluated at all; a name the specification has no parameter of is refused
  (`variable.unknown-parameter`), and so is a value its type does not take (`variable.parameter-type`). An evaluation
  that fails fails the build, with an `IllegalArgumentException` that names the parameter and shows no value. Every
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
  **`part`** lines make one multipart body (`multipart/form-data`, a random boundary), sent as written: a value and a
  file name are not filled in, a text part is sent in UTF-8 whatever charset it names, and a file part has no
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
  next page = jq '.page.number' as currentPageNumber | ${currentPageNumber + 1}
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
- **`next name = query`** reads the paging value of the next page from the page, with its type. The name is the
  start's: a feed has one paging value, and a `next` of another name refuses the specification (`check.next-name`).
- **`stop when value op value`** compares two values of the page, `=`, `!=`, `<`, `<=`, `>` or `>=`, by one rule
  whatever query gave them. A number is a number of any type (`2` equals `2.0`), and so is a text that reads as one:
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

A query in a **query language** is the language's name and its text in a raw literal: `jq '.id'`. The name is looked
up among the query languages dc has, `jq`, `xpath`, `regex` and `css`, and among those a deployment adds
([developer guide](developer-guide.md#adding-a-query-language)); a specification never names a class. A name dc does
not have refuses the specification at the query (`query.unknown-language`), and so does a text the language does not
read (`query.syntax`). A language reads the document at hand (the response, the item, or the element of an `each`),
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
- **An expression** after `as`: `jq '.page.number' as n | ${n + 1}` evaluates the expression with the result
  before it as `n`, with its type, and gives its value with its type: the next page's number. A lone `${...}` is
  evaluated without input.
- **`body`** gives the body of the function's response as text, for example a token that a request of a login is
  answered with: `next altinnToken = body`.
- **`json-items`** and **`xml-items`** split a large body without holding it in memory, only as the split of `items`
  directly in a `get`. `json-items` gives each object of a JSON array at the top; query the items with jq.
  `xml-items` gives each child element of the root as a document of its own, read without namespaces as XPath reads
  a body, with the namespace declarations of the root: `<hendelser><hendelse>...</hendelse></hendelser>` gives each
  `hendelse`, queried as `/hendelse/sekvensnummer`.

**A value keeps its type.** jq gives a whole number as a `Long` (also one written `2.0`) and any other number as a
`BigDecimal`, a boolean as a `Boolean`, a string as a `String` and JSON's `null` as `null`; an object or an array
gives `null`. XPath, regex, CSS and `body` give text, and an expression its value with its type. A paging value, a
call's argument, an item's `var` line and a binding hold a value with its type, so `cast.toLong` is needed only for a
number read as text (XPath, regex, CSS). An item's key, its position, is the text of its
value, and so are the input of a regex and the value an `accept ... when` compares. A value is written into a text as
[How a value is evaluated](#how-a-value-is-evaluated) says.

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
bundle's certificates, each checked for validity. `iss` is the `issuer` filled in, `aud` the `audience` as written;
then every `claim` and every line of the identity is sent under its own name, as written; then `iat` (now), `exp` (now
plus the `ttl` filled in) and `jti` (a random id). The issuer and the time to live are templates over the names the
signing request sees, as they are: nothing is evaluated for the grant.

### Logins

A login says how a source lets a run in, apart from the requests that collect: the requests that get a token, and
the headers the token gives. A request that needs it names it with one line, `auth name`, and carries no token
header or parameter of its own.

```
auth moveit {
  post "/api/v1/token" {
    body text "grant_type=password&username=${ENV.'moveIt.server.username'}&password=${ENV.'moveIt.server.password'}"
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
- **What it sees.** The parameters of the specification and `ENV` only, never a name of the request that uses it. A request of a login sees the `next` values of the requests
  before it, a `next` and an `expires` those of its own request before it too, and the headers all of them. A `next`
  of a login is set only inside it: no function sees it. The [variable check](#a-variable-that-is-not-set) checks a
  login's reads in that scope.
- **Its values are secret.** The `next` values of a login and the headers it gives never reach a log, an exception
  message, the health output, a manifest or a dry run's answer: every header a login gives, and every header its own
  requests fill from a value (`${...}`), is masked wherever a run masks a secret header, whatever its name ([Masking](administration.md#secrets-in-logs-messages-and-health)). A login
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
2. The specification's parameters are evaluated, as when a worker is built; the dry run gives values for them as a
   task does (`parameters`), and the check reads each as the type of its default.
3. The function is given its parameters as the arguments of the dry run (`arguments`), as a call gives them: one that
   is not given, and an argument the function does not take, is refused. A feed runs one page: its paging value is the
   argument of its name when the dry run gives one, or else its start's value. Give it to try a later page: with
   `start page = 0`, the argument `page = 3` tries page 3. A feed whose start is a request needs its paging value
   given: a dry run has one answer, the page's.
4. The function's request is made, as a run makes it, and answered with the saved response. `accept` checks the
   answer; an answer it refuses fails the page at once, without a second attempt.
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
- On the server, **`ENV`** holds nothing, so that no configuration value reaches the answer: a variable that reads
  `ENV` is given as a parameter of the dry run.
- **No login runs.** A request that uses one is made with each header of its login as `****`, and the request names
  its login (`auth`), in the answer and for a call. A `401` in the saved response does not renew it: it is refused as
  any answer `accept` does not take. A signed body of a login is not refused, since the login does not run.

## Expressions

### Syntax

An expression is written `${...}`. The text inside is an [Apache Commons JEXL](https://commons.apache.org/proper/commons-jexl/)
3.7 expression, parsed and evaluated in data-collector-core (`io.descoped.dc.core.el`).

An expression starts at `${` and ends at the `}` that closes it:

- braces inside it nest, so `${ {'a': 1}.a }` is one expression (a JEXL map, then its key `a`);
- a brace inside a quoted string of the expression, `'...'`, `"..."` or a string in backticks, does not count, so
  `${x == '}' ? 1 : 2}` is one expression; a backslash in a string escapes the next character, as in JEXL (`'it\'s'`);
- the text after the closing brace is kept as it is written, so `"${id}}"` gives the value of `id` followed by `}`.

A `${` that nothing closes, and an expression with nothing but blanks between its braces (`${}`, `${ }`), are wrong,
as is an expression JEXL does not parse: see [A wrong expression](#a-wrong-expression).

Examples from the shipped specifications:

```
"/api/events?position=${position}&pageSize=10"
${ENV.'maskinporten.clientId'}
${cast.toLong(lastSequence) + 1}
${currentPageNumber + 1}
```

### How a value is evaluated

Each value is evaluated in one of these ways:

- **template**: every `${...}` is replaced by the text of its value, and the text around it is kept: a text as it
  is, a number in decimal, without an exponent and, when it is whole, without a fraction (`5`, never `5.0`), and a
  boolean `true` or `false`. A string without an expression is used as written, and a number or a boolean written as
  the value (`header X-Size = 20`) is its text. An expression whose value is `null` fails the step with an
  `EvaluationException` that names the field and shows the expression, never a value
  (`The expression ${nextPage} in url is null: a null cannot be written into a text`): a request with a `null` in its
  URL, a header or its body is never sent, and a content key or a state value with a `null` is never published.
- **value**: the first `${...}` is evaluated and its value is kept with its type; the text around it is dropped.

| Part | Evaluation | When |
|---|---|---|
| `parameter` of the specification | value, for a value that holds an expression; a number or a boolean is itself; any other value is kept as it is; not for a parameter a task gives | once, when the worker is built, in the written order |
| `topic`, the URL of the `source` | template, over the parameters | once, when the worker is built |
| `header` of the source | template, over the parameters | each request, once before its attempts |
| URL and `header` of a request | template | each request, once before its attempts |
| `body text`, `body form` | template | each request, once before its attempts |
| `issuer`, `ttl` of an identity | template, over the names the signing request sees, as they are | each grant |
| other lines of an identity, `part` lines | not evaluated | |
| `start` of a feed | value, for a value that holds an expression; a number or a boolean is itself | once, when the feed starts and resumes from no page mark |
| `next` and `stop when` of a feed | queries: an expression in them is a value, with its type | each page, when its steps are done |
| `store` key, values of its `with` block | template | each `store` |
| an expression in a query (`as n \| ${...}`) | value, with its type | each evaluation of the query |

Each text is compiled once per run: `WorkerBuilder.build()` compiles every expression of every text the run
evaluates, in the functions the start function reaches, in the topic, the source and the parameters' defaults, into a
table that the threads of the run share. No value a run reads, and no parameter value or header given to the worker,
is ever compiled.

### A wrong expression

A specification with a wrong expression does not run: `WorkerBuilder.build()` refuses it with a `PlanException`; the
server answers `PUT /tasks` with the diagnostics, and `POST /specifications/validate` gives them without running
anything ([REST API](rest-api.md#post-specificationsvalidate)). Every `${...}` of every text a run evaluates is
checked, also those after the first in a value that uses only the first; a parameter value or a header given to the
worker is a value, and its text is not looked at. Each wrong expression is one `Diagnostic`, with

- the code: `expression.unterminated` for a `${` that nothing closes, `expression.syntax` for an empty expression and
  for one JEXL does not parse;
- the address of the part of the model that holds the text, and the field: the record's component (`url`, `value` of
  a body, `key` of a store, `expression` of an `Eval`, `value` of a feed's start), or, for a value in a list or a map, an
  address of its own and no field (a header's value `:headers[name][i]`, a state entry `:state[name]`); the issuer
  and the time to live of the identity of a signed body are at the body's `sign`. The topic, the source and a
  parameter of the specification have no address, and the field `topic`, `source.url`, `source.headers[name]` or
  `parameters[name]`;
- the offsets in the text of the character where JEXL found the problem, of the whole expression when the expression
  is empty, or from the `${` to the end of the text when nothing closes it;
- a message that shows the expression and says what is wrong. An expression that nothing closes is named by its
  offset and not shown: what follows its `${` is the rest of the text, which may be a credential.

The server gives each diagnostic its place in the text through the source map, so it points at the text itself. A
wrong text is reported once. For example, the start function

```
get start "https://api.example.test/${cast.toLong(page) +}" { ... }
```

is refused with

```text
ERROR expression.syntax start (url) [45-46]: The expression ${cast.toLong(page) +} does not parse: parsing error in '+', at line 1, column 19 of the expression
```

The message shows the expression, which is the specification's text, and never a value a run gives or any part of
a parameter value given to the worker.

### A wrong query

`WorkerBuilder.build()` refuses a specification with a wrong query in the same way, with a `Diagnostic` for each, at
the query's address and the field `text` (or `bindings`, or `language`):

- `query.unknown-language`: a query whose language dc does not have, at the field `language`. The message names the
  language and the languages dc has; it is found with the limits of dc, so it hides the other `query.*` diagnostics.
- `query.syntax`: a query its language does not read: a jq query, an XPath expression, a regular expression or a CSS
  selector that does not compile. The message names the language and shows the query's text, which is the
  specification's, and the language's problem. The offsets are those of the character the language names (the end of
  the text when the text ended too soon); XPath and CSS do not say where, and their diagnostics have none, except for
  the name in `::attr( )` of a CSS query.
- `query.not-a-split`: the split of an `items` or an `each` step that gives one value, not a list: a regular
  expression, a CSS query that ends in `::attr(name)`, `body` or an expression, at the step and the field `split`.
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

- every expression of a template (a URL, a header, a body, the key and the state of a `store`, the issuer and the time
  to live of an identity), the expression of a query (`as n | ${...}`), a name alone in a query (`call f(id)`), the
  topic, the source's URL and headers, and the default of a parameter of the specification;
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

What an expression reads is what JEXL in strict mode fails on when the name is not set. The bound names (`ENV`,
`cast`, `convert` and the names of the `ExpressionFunctions` providers) are never findings. A read
JEXL protects is not one either: `${x ?? 'a'}`, the condition of `${x ? a : b}` and `${x ?: b}`, and a name a property
or a method follows (`${x.y}`, `${x.length()}`), which gives `null`. `${empty(x)}`, `${x == null}`, `${size(x)}` and
`${x[0]}` fail on an `x` that is not set, and are refused. A branch of `? :` and the right side of `&&` and `||` are read
whether a run takes them or not.

The diagnostic has the address of the part that holds what reads the variable, and its field, as for a wrong
expression (`url`, `value` of a body or of a feed's start, `key` of a store, `expression` of an `Eval`, `bindings`),
in its function. The topic, the source and a parameter of the specification have no address, and the field `topic`,
`source.url`, `source.headers[name]` or `parameters[name]`. The message names the name and where it is read, and
says what a function sees, never a value or a text. For example, a feed whose start reads a variable nothing sets, and whose
URL does not read its paging value

```
feed loop "https://source.test/items" {
  start from = ${never}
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

### Variables

An expression sees the names of the step it is in: the parameters of the specification and of its function, a
feed's paging value, an item's `key` and `var` lines, and what a `process` step in its function set. A read of a
name that is not seen is refused before the run ([A variable that is not set](#a-variable-that-is-not-set)). The
JEXL engine runs in strict mode: after a `process` step, a variable that is not set fails the evaluation, and the error
is logged with the text of the expression and the names it could see, never their values. The text is
always one of the specification, never a parameter value given to the worker or a value the run read.

### Functions

Every evaluation binds three objects, and the functions of every `io.descoped.dc.api.el.ExpressionFunctions` provider
under its name:

| Name | Class | Members |
|---|---|---|
| `ENV` | `Map` | The keys of the worker's configuration that start with `spec.`, without that prefix: `spec.maskinporten.clientId` is read as `ENV.'maskinporten.clientId'` (keys with dots are quoted). No other configuration value is visible. In the server the configuration is the server's: configuration files, environment variables with the prefix `DC_` (keyed without it) and system properties. |
| `cast` | `ELCast` | `toInteger(value)`, `toLong(value)`, `toFloat(value)`, `toDouble(value)`: the text of the value, a text or a number written as a template writes it, read as a number of that type (`toLong("5")` and `toLong(5)` are `5`). A `null` argument gives `null`. |
| `convert` | `ELConvert` | `utcDateToEpoc(String)`: the epoch second of an ISO date-time. A date with an offset or zone is read with it; one without is read as UTC. |

An expression does not read the stream: where a run resumes is dc's, from its page marks ([Resuming](#resuming)).

A deployment adds functions of its own, for example to sign requests for a service with a security scheme of its own,
as a provider of `ExpressionFunctions` (`provides` in its `module-info.java` and `META-INF/services`): `name()` is the
name expressions use, and the public methods of the object `functions()` returns can be called, as
`${sign.hmac(body)}`. The providers are loaded once, when the first expression is compiled, and the object is shared by
every expression of every worker, so it must be thread-safe. A name that is not an identifier, is taken, or is one of
the three above makes every evaluation of an expression fail with an error that names it. See the
[developer guide](developer-guide.md#expression-functions).

### Security of expressions

Expressions run in a sandbox. The engine (`io.descoped.dc.core.el`) builds the JEXL engine (Apache Commons JEXL 3.7)
with `cache(512)`, `strict(true)`, `silent(false)` and closed-world permissions (`JexlPermissions.create`): an
expression can call only

- the methods of `String`, `CharSequence`, the number classes, `Boolean` and `Character` (`java.lang`), `BigInteger`
  and `BigDecimal`, and `java.util` (the collections that variables hold);
- `cast`, `convert` and the registered `ExpressionFunctions`.

`new(...)`, imports, pragmas, annotations, loops and scripts are turned off, so an expression cannot create an object
or reach a class. A call of anything else is not made: like navigation through `null` (JEXL's default), it gives
`null`. `ENV` holds only the `spec.` keys, so secrets and dc's own settings are out of reach.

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
  else counts: not the paging value, not a parameter of the specification, not `ENV`, not a header. A run with other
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
| [`enhetsregisteret-test-spec.dc`](../examples/specs/enhetsregisteret-test-spec.dc) | A feed of a JSON API paged with jq, an expression for the next page |
| [`enhetsregisteret-updates-spec.dc`](../examples/specs/enhetsregisteret-updates-spec.dc) | A feed whose start is a request: the first update of a page of one |
| [`enhetsregisteret-download-spec.dc`](../examples/specs/enhetsregisteret-download-spec.dc) | One large JSON array streamed with `json-items` |
| [`altinn3-test-spec.dc`](../examples/specs/altinn3-test-spec.dc) | A login of two requests: a Maskinporten JWT grant (`identity`, `body form sign`) exchanged for an Altinn token (`body`); `each`, the state of a `store` |
| [`moveit-test-spec.dc`](../examples/specs/moveit-test-spec.dc) | A login whose token expires (`auth`, `expires after`), a text body built from `ENV` values, a `stop when` that compares two numbers, a binding |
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
