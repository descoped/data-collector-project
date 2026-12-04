# Specification language

dc has a text language for specifications. This document describes it: the lexical rules, the grammar, the syntax
tree, the mistakes the parser reports, the layout the formatter prints, and how a text is read into dc's model.

What exists today: the module `data-collector-dsl` (JPMS `io.descoped.dc.dsl`) reads a text into a syntax tree and
reports the mistakes in it, and prints a text in one fixed layout. It stands alone: it depends on nothing but the JDK,
and knows nothing of dc's model, plan or engine. The module `data-collector-dsl-model` (JPMS
`io.descoped.dc.dsl.model`) reads a text into the model of `io.descoped.dc.api.model`, with the mistakes and a source
map, and prints a model as text. Core lowers that model to the nodes the engine runs (`Lowering`, see
[Architecture](architecture.md#specifications-and-nodes)), and its tests run every example from its text; the server
takes a specification as text ([REST API](rest-api.md#put-tasks)).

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

## An example

```
specification Enhetsregisteret "Collect enhetsregiseret" {
  topic "enhetsregister"
  limit 499 entries
  header accept = "application/json"

  var baseURL  = "https://data.brreg.no/enhetsregisteret/api"
  var nextPage = ${cast.toLong(contentStream.lastOrInitialPagePosition(-1)) + 1}
  var pageSize = "20"

  paginate loop-pages-until-done {
    cursor fromPage = nextPage
    until nextPage is null
    read-ahead 30
    keep-pages
    call enheter-page()
  }

  get enheter-page "${baseURL}/enheter/?page=${fromPage}&size=${pageSize}" {
    items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
      store enhet
    }
    next nextPage = jq '.page.number' as currentPageNumber | ${cast.toLong(currentPageNumber) + 1}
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
- **Numbers** are whole. A **duration** is a number and a unit, `ms`, `s`, `m` or `h`: `15s`, `2m`, `500ms`.
  `200..206` is a number, `..` and a number.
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
           | "limit" integer "entries"
           | "certificate" string
           | "header" data-name "=" value
           | "var" name [ "=" value ]
           | identity ;
identity   = "identity" name "jwt" "{" { jwt-line } "}" ;
jwt-line   = "bundle" string | "issuer" value | "audience" value | "scope" value | "ttl" value
           | "claim" data-name "=" value ;

function   = request | paginate ;
request    = method name value "{" { request-line } { step } "}" ;
method     = "get" | "post" | "put" | "delete" ;
request-line
           = "header" data-name "=" value
           | "body" ( "form" | "text" ) [ "sign" name "as" name ] value
           | "part" data-name [ "file" value ] "=" value [ "charset" string ]
           | "retry" "while" integer "every" duration
           | "accept" codes [ "when" query "is" string { "," string } ] ;
codes      = code { "," code } ;
code       = integer [ ".." integer ] ;

paginate   = "paginate" name "{" { paginate-line } call "}" ;
paginate-line
           = "cursor" name "=" name
           | "until" ( name "is" "null" | expression )
           | "read-ahead" integer
           | "keep-pages" ;

step       = call | items | each | store | next | "console" | process ;
call       = "call" name "(" [ argument { "," argument } ] ")" [ "require" name { "," name } ] ;
argument   = name "=" query ;
items      = "items" query "key" query "{" { "var" name "=" query } { step } "}" ;
each       = "each" query "{" { step } "}" ;
store      = "store" ( name | value ) [ "with" "{" { data-name "=" value } "}" ] ;
next       = "next" name "=" query ;
process    = "process" string [ "yields" name { "," name } ] ;

query      = term { "|" term } ;
term       = ( name raw [ "with" "{" binding { "," binding } "}" ]
             | "body" | "json-items" | "xml-items" | expression ) [ "as" name ] ;
binding    = name [ "=" name ] ;

value      = string | expression ;
data-name  = name | string ;
```

Every statement but an entry of a store's `with` block starts with its own word, so the grammar needs no line ends.
The order the grammar gives is a rule: headers before functions, a request's lines before its steps, the `var` lines
of an items block before its steps, the call last in a paginate. A line out of order is reported and read all the same. A file holds one specification.
The grammar does not make a block unique: two `items` in one request parse.

**Names that another system reads.** A `data-name` is the name of a header, of a claim, of a part or of an entry of a
store's state: dc sends it to another system or that system reads it, so it need not be a name of the language. It is
a name or a string: `header "X-Api.Version" = "1"`, `claim "https://example.org/role" = "reader"`,
`part "file[]" file "a.txt" = ...`, `with { "a b" = ... }`. Such a string is plain text: it holds no expression (a
`$` before `{` is written `\$`), it is not empty, and it holds no control character, also none written as an
escape. Every other name (of a function, a variable, an identity, a cursor, a binding, an argument, a query language)
is a name as the lexical rules say, and a string there is a mistake.

**The function words in a `with` block.** An entry of a `with` block starts its line with its name, and that name can
be `get`, `post`, `put`, `delete` or `paginate`. A function word first on its line starts a function, and closes the
blocks before it that miss their `}`, only when `=` does not follow it: `get = "1"` in a `with` block is an entry. No
other block has a line that starts with a name.

The words `fetch`, `auth`, `delay`, `backoff`, `if`, `else`, `poll`, `param`, `fragment`, `use` and `crawl` are kept
for later versions of the language. Where a statement is expected, each is refused with "not yet supported".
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
| header | `Header`: `Topic`, `Limit`, `Certificate`, `HeaderLine`, `Var`, `Identity` |
| jwt-line | `JwtLine`: `Bundle`, `Issuer`, `Audience`, `Scope`, `TimeToLive`, `Claim` |
| function | `Function`: `Request` (with its `Method`), `Paginate` |
| request-line | `RequestLine`: `HeaderLine`, `Body` (with its `BodyEncoding` and an optional `Sign`), `Part`, `Retry`, `Accept` |
| codes, code | `Code` |
| paginate-line | `PaginateLine`: `Cursor`, `UntilNull`, `UntilExpression`, `ReadAhead`, `KeepPages` |
| step | `Step`: `Call`, `Items`, `Each`, `Store`, `Next`, `Console`, `Process` |
| argument | `Argument` |
| `var` in items | `ItemVariable` |
| `with` of store | `State`, `StateEntry` |
| query, term, binding | `Query`, `Term`: `LanguageTerm`, `BodyTerm`, `JsonItemsTerm`, `XmlItemsTerm`, `ExpressionTerm`; `Binding` |
| value | `Value`: `StringLiteral` (its `StringPart`s: `TextPart` and `Expression`), `Expression` |
| leaves | `Name`, `IntegerLiteral`, `DurationLiteral`, `RawLiteral` |

A value keeps what the author wrote and gives its cooked form too: a `StringLiteral` has its text as written, with
its quotes and escapes, and its parts; a `TextPart` has its text as written and unescaped; an `Expression` has its
text as written and its source, without `${` and `}`; a `RawLiteral` has its text as written, with `''`, and the
query. A `Name` has its text and how it is written: the word, or, for a `data-name` written as a string, the string
with its quotes and escapes (`isString()`), its text the string's text unescaped.

## Comments and blank lines

The tree keeps every comment and the blank lines between statements, so that a text can be printed again with them.
Nothing the author wrote is lost but the layout inside a statement (white space, and where a statement breaks its
lines).

- A **statement** is a node an author writes on a line of its own: the specification, a header, a line of an
  identity, a function, a request line, a paginate line, a step, a `var` of an items block and an entry of a store's
  `with` block. Each has `Trivia`:
  - `leading`: the comments on lines of their own before it, each with the blank lines before it, and the blank lines
    after the last comment;
  - `inner`: the comments between its own tokens, each anchored to the token it follows (its index, from 0, among
    the statement's tokens; the tokens of the statements nested in it are not counted);
  - `lineEnd`: the comment after its last token on the same line.
- A **block** (the specification, an identity, a request, a paginate, an items or each block, a store's `with`
  block) has `close`: the comments and blank lines before its closing `}`.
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
| `syntax.number-too-large` | A whole number larger than a `long` holds. |
| `syntax.expected` | Something else stands where the grammar expects a word, a name, a value or a sign. |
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
15:7: expected var, a step (call, items, each, store, next, console, process) or '}', found 'sotre'
19:3: expected '}' to close the request 'page' opened at 12:48, found 'get'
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

`SpecificationFormatter` prints a specification in one fixed layout, the layout of the 15 documents the language was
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
   of a call and its `(`, and none around the `..` of a range of codes. The bindings of a query are written
   `with { a, b = c }`.
4. **Calls.** A call with two or more arguments has each argument on a line of its own, one level deeper, each but
   the last followed by `,`, and its `)` on a line of its own at the level of the call, followed by its `require`. A
   call with no argument or one argument is on one line.
5. **Signed bodies.** A `body` with `sign` has its value on the next line, one level deeper.
6. **Aligned variables.** The `var` lines of a specification that follow one another make a run: their names are
   padded to the longest name of the run, so that their `=` line up. A blank line, a comment on a line of its own or
   a line of another kind ends a run. A `var` without a value has no padding, but its name counts.
7. **Aligned identities.** In an identity, the words `bundle`, `issuer`, `audience`, `scope` and `ttl` are padded to
   the width of `audience`, so that their values line up. Nothing else is aligned: not a `header`, a `claim`, the
   `var` lines of an items block, the entries of a `with` block, nor the arguments of a call.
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
var baseURL="https://example.org/api"
var pageSize = "20" // per page
    get page "${baseURL}/items?size=${pageSize}" { items jq '.items[]' key jq '.id' {
  call item(id=jq '.id', name = jq '.name') }
next nextPage = // the next page
  jq '.next' } }
```

```
specification EXAMPLE "Example" {
  topic "example"
  var baseURL  = "https://example.org/api"
  var pageSize = "20" // per page

  get page "${baseURL}/items?size=${pageSize}" {
    items jq '.items[]' key jq '.id' {
      call item(
        id = jq '.id',
        name = jq '.name'
      )
    }
    // the next page
    next nextPage = jq '.next'
  }
}
```

Each rule has a pair of golden files in `data-collector-dsl/src/test/resources/formatting`: `input/<rule>.dc` and
its formatted text `output/<rule>.dc`, named for the rule's number and name here (`06-aligned-variables.dc`).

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
- **A string is a `Template`**: its text, with each expression in it written `${...}`. A value that is one
  expression alone, `${...}` outside a string, is an `Expression`. A string that would hold a `${` the author escaped
  (`\${`) is refused, since a template cannot hold it yet.
- **A pipeline nests.** In `a | b | c` each later term takes the one before as its input: the model holds `c`, whose
  input is `b`, whose input is `a`. `t as n | ${e}` is `Eval` with the input `t`, the name `n` and the expression `e`;
  a lone `${e}` is an `Eval` without input. An expression after `|` reads the result before it by the name after
  `as`, so that name must be there. `body` is `ResponseBody`; `json-items` and `xml-items` are `StreamItems`. A
  binding `with { a }` binds the variable of the same name; `with { a = b }` binds the variable `b` to the name `a`.
- **`store name`** stores under the key `name`, a template of that text. `store "..."` and `store ${...}` have that
  value as the key.
- **The lines of a request.** The `header` lines of the same name collect into that name's list, in order, both in
  the specification and in a request. All `part` lines of a request make one multipart body. One `accept` line is one
  `Accept`: its codes, and its `when` when it has one; a single code is a range of one code. Without an `accept`
  line, only 200 is accepted.
- **Numbers.** A `paginate` without `read-ahead` has `readAhead` 0, and without `keep-pages` keeps no pages. A
  duration (`15s`, `500ms`, `2m`, `1h`) is a `java.time.Duration`.
- **Plain text.** The name of the specification, the topic, the certificate, the bundle of an identity, the charset
  of a part, the processor of a `process` and the values of an `accept ... when` are plain text in the model: a
  string there holds no expression, and all but the values must not be empty.
- **A name written as a string** is its text, each escape replaced by its character: `header "X-Api.Version"` is the
  header `X-Api.Version`. The model holds no blank name, so a name of only white space is refused.

### What the model cannot hold

Each is a `Diagnostic` with a code of `ModelCodes`, at the part of the text it is about: for a name or a line written
twice, the second one.

| Code | What is wrong |
|---|---|
| `model.duplicate-function` | Two functions with the same id. |
| `model.duplicate-variable` | Two `var` lines of the specification with the same name. |
| `model.duplicate-identity` | Two identities with the same id. |
| `model.duplicate-claim` | Two `claim` lines of an identity with the same name. |
| `model.duplicate-argument` | Two arguments of a `call` with the same name. |
| `model.duplicate-state` | Two entries of the `with` block of a `store` with the same name. |
| `model.duplicate-item-variable` | Two `var` lines of an `items` block with the same name. |
| `model.duplicate-binding` | Two bindings in the `with` of a query with the same name. |
| `model.duplicate-next` | Two `next` steps of one function with the same name. |
| `model.repeated-line` | A second `topic`, `limit` or `certificate` in the specification; a second `body` or `retry` in a request; a second `cursor`, `until`, `read-ahead` or `keep-pages` in a paginate; a second line of a kind but `claim` in an identity. |
| `model.body-with-parts` | A request with both a `body` and `part` lines. |
| `model.missing-topic` | A specification without a `topic`. |
| `model.missing-line` | A paginate without `cursor` or `until`; an identity without one of `bundle`, `issuer`, `audience`, `scope` and `ttl`. |
| `model.out-of-range` | A status code that is not from 100 to 599, a `limit` below 1, a `read-ahead` above 2147483647, or a duration of zero or one too long to hold. |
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

- The parts of the specification are found by kind: `specification()`, `topic()`, `limit()`, `certificate()`,
  `header(name, index)`, `variable(name)`, `identity(id)`, `identityField(id, field)` and `claim(id, name)`, each the
  line the author wrote.
- A function is found by its id (`function(id)`, `functionName(id)`), and a step by the function's id and the step's
  index path (`step(id, index, nested...)`): its index in the function's steps, then its index in the steps of the
  `items` or `each` block it is in. The step of a paginate is its call, index 0.
- A function, a step and their fields are found by a `StepAddress`, as a diagnostic of the compile names them
  (`find(address)`): `StepAddress.of("page").step("steps", 0).part("split")` is the split of the first step of the
  function `page`. A field is named as the model record's component; an element of a list field by its index and an
  entry of a map field by its key, as `StepAddress` writes them. A field that holds a value, a query or a name is the
  text of it; a field that holds a line of its own (`body`, `retry`, an `accept` line, a part, `cursor`, `until`) is
  that line. The input of a query is under its `input`, the raw literal of a language query under `text`, and the
  expression of an `Eval` and its name under `expression` and `bind`.
- An address with a call path, which a check on the model gives (`list#1/document#0`), is found in the last function
  on the path: `find` gives the place of the step in that function.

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

- The lines of the specification are in the order `topic`, `limit`, `header`, `certificate`, `var`, `identity`, and
  those of a request in the order `header`, `body` or `part`, `retry`, `accept`. A specification without an entry
  limit has no `limit` line, a variable without a value is `var name`, and a header is one line for each of its
  values.
- A `Template` is a string: in the text between its expressions a `"` and a `\` are escaped, a line feed, a
  carriage return and a tab are `\n`, `\r` and `\t`, and each `${...}` of the template is written as it is. An
  `Expression` is `${...}`. Plain text (the name of the specification, the topic, the certificate, a bundle, a
  charset, a processor, a value of `accept ... when`) is a string escaped the same way, and with a `$` before `{`
  escaped too, so that it holds no expression.
- The name of a header, a claim, a part or a state entry is a name when it is a name of the language, the function
  words too, and else a string escaped as plain text is.
- A query with inputs is a pipeline, the innermost input first: `Eval(input, bind, e)` is `input as bind | ${e}`, and
  a binding of a variable to its own name is `with { a }`.
- A store whose key is a template that is a name is `store name`; any other key is a string or `${...}`. An empty
  state is no `with`.
- A multipart body is its `part` lines; one `Accept` is one `accept` line, and a range of one code is the code
  alone; a duration is written in the largest of `h`, `m`, `s` and `ms` that gives it in a whole number.
- A paginate with `readAhead` 0 has no `read-ahead` line, and one that keeps no pages no `keep-pages` line.

### What the text cannot say

Each is a `Diagnostic` with a code of `PrintCodes`, and then there is no text: the printer never gives a text that
reads back as another model, and never throws for anything in a model. A diagnostic has the address of the record
that holds the field, as the [source map](#the-source-map) names it (none for a field of the specification or of an
identity), and the field, the record's component; it has no origin and no range, since there is no text. A message
never shows the text of a template, an expression or a query: it names the field. A name or an id is shown, at most
40 characters of it, with a control character written as its code (`U+0009`).

| Code | What the model holds |
|---|---|
| `print.not-a-name` | An id or a name that the text writes as a name (of a function, a variable, an identity, a cursor, a binding, an argument, a query language) that is not a name of the language; a query language named `body`, `json-items` or `xml-items`, which are terms of a query; a name of a header, a claim, a part or a state entry with a control character, which a name written as a string cannot hold. |
| `print.line-break` | A line break (`\n`) in the text of a query or in an expression, also an expression of a template: a raw literal and an expression have no escape for it. A string holds one as `\n`. |
| `print.unbalanced-expression` | An expression whose braces do not balance or that leaves a quote open, so the lexer would end it elsewhere; in a template, a `${` whose expression does not close. |
| `print.not-writable` | A text that the lexer would not read back as itself from a string, or from a raw literal for a reason other than a line break. No text has one today; the code keeps the printer from printing a wrong text should the lexer change. |
| `print.inexact-duration` | A duration with a part of a millisecond, which no unit gives in a whole number. |
| `print.out-of-range` | A duration in milliseconds, its only exact unit, past the largest `long`. |
| `print.empty-multipart` | A multipart body without a part: the text writes a multipart body as its `part` lines. |
| `print.no-function` | A specification without a function. |
| `print.unknown-start` | A start that is not a function of the specification. |
| `print.duplicate-identity` | Two identities with the same id. |
| `print.duplicate-next` | Two `Next` steps of one function with the same name. |
| `print.too-deep` | `Items` and `Each` steps nested deeper than 64. |

The printer takes time linear in the size of the model: it walks the inputs of a query in a loop, and its recursion
is no deeper than the items and each blocks of the model nest.

## Checks on the model

`ModelChecks.check(model)` (`io.descoped.dc.api.plan`, data-collector-api) checks whether the records of a model fit
together, as far as the structure of the model decides it: it parses no expression and compiles no query. It gives a
list of `Diagnostic`s with the codes of `ModelCheckCodes`, ordered by address, the findings about the whole
specification first; an empty list when the records fit together. `Lowering.lower` in core runs it first (see
[Architecture](architecture.md#specifications-and-nodes)).

A finding is an error when a specification that has it cannot do what it says, and a warning when it is legal and
probably a mistake.

| Code | Severity | What is wrong |
|---|---|---|
| `check.no-start-function` | error | The start of the specification is not one of its functions. No address; the field is `start`. |
| `check.unknown-function` | error | A call, a step or the page of a paginate, names a function the specification does not have. The field is `target`. |
| `check.cycle` | error | Functions that the start function reaches call each other in a cycle. Reported once for each cycle, at the call that closes it, with the functions on it (`a -> b -> a`); the cycle is not followed. |
| `check.unknown-identity` | error | A `body ... sign` names an identity the specification does not have. The address is the request's `body`, the field `sign`. |
| `check.more-than-one-items` | error | A request has more than one `items` step directly in it; each one after the first is reported. |
| `check.nested-items` | error | An `items` step is inside another `items` or an `each`, in its function or through the calls that reach it. |
| `check.nested-next` | error | A `next` step is inside `items` or `each`, and not directly in its function. |
| `check.store-outside-items` | error | A call path from the start function reaches a `store` outside any `items`: directly in a function, or in an `each`, with no `items` around it on that path. A function called both from inside `items` and from outside is reported for the path from outside. A function the start function does not reach is not followed: it is reported as unreachable only. |
| `check.misplaced-stream-items` | error | `json-items` or `xml-items` is somewhere else than as the split of an `items` step directly in a request: a key, a variable, an argument, an `each`, a `next`, an `accept ... when`, or the input of another query. The field is the step's field that holds the query. |
| `check.header-name` | error | A header of a request, or of the specification, has a name that is not a token of HTTP: ASCII letters, digits and the characters ``!#$%&'*+-.^_`\|~``, with no space. No request can be sent with it. The field is `headers`. |
| `check.unreachable-function` | warning | No call path from the start function reaches a function, so it never runs. |
| `check.header-case` | warning | Two headers of one request, or of the specification, have names that differ only in upper and lower case. HTTP reads them as one header. The field is `headers`. |
| `check.too-large` | error | The model is larger than the checks follow: more than 100 000 steps along its call paths, or an address more than 1 000 segments deep. |

The address of a finding is in the model's terms, as the source map reads it: the function's id, then the index path
of the step through the `steps` of the function and of the `items` and `each` steps it is in; the call of a paginate
is its `page`, index 0. A finding that depends on the call path (a cycle, a `store` outside `items`, an `items` inside
`items` through a call) has the address from the start function, through each call on the path
(`list#1/document#0`), and is reported once, at the first path that reaches it so. Every other finding has its
address in its function alone and is found in every function, reached or not. The field is the model record's
component at fault, or none for the whole step. A message names ids and names only, never the text of a template,
an expression or a query.

The checks never throw for a model the records allow, and they are bounded: a cycle is not followed, the checks walk
the model without recursion, and past their limits they stop with `check.too-large` and do not report which functions
are reached. The 15 example documents give no diagnostic.

What the checks do not look at: an expression, a template or a query (a variable nothing writes, `require`, an `until`
that is not a boolean), and what today's engine nodes cannot hold, which the lowering reports with its `lower.`
codes.

A diagnostic of a text or a query (`expression.*`, `query.*`) has, on today's engine, the address of the node it was
lowered to, and the server places it at the function it is in. On the engine that runs the model (the development
switch `dc.engine` at `model`, [The engine that runs the model](new-engine.md#the-path-of-a-model)) it has the
address of the part of the model that holds the text, which the source map finds: the server places it at the text
itself. A value of a record is its record's address with the component as the field (a request's `url`, a body's
`value`, a store's `key`, a language query's `text`, an `Eval`'s `expression`, the `variable` of a `cursor` or of an
`until`, the `expression` of an `until`); a value in a list or a map has an address of its own and no field (a
header's value `:headers[name][i]`, a state entry `:state[name]`); the issuer and the time to live of the identity
of a signed body are at the body's `sign`. A header or a variable of the specification has no address on both
engines, and no place.
