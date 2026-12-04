# Specification language

dc has a text language for specifications. This document describes it: the lexical rules, the grammar, the syntax
tree, the mistakes the parser reports, and the layout the formatter prints.

What exists today: the module `data-collector-dsl` (JPMS `io.descoped.dc.dsl`) reads a text into a syntax tree and
reports the mistakes in it, and prints a text in one fixed layout. It stands alone: it depends on nothing but the JDK, and knows nothing of dc's model, plan
or engine. Nothing else uses it yet: the server still takes a specification as JSON (see
[Specification DSL](specification-dsl.md)).

- [An example](#an-example)
- [Lexical rules](#lexical-rules)
- [Grammar](#grammar)
- [Reading a text](#reading-a-text)
- [The syntax tree](#the-syntax-tree)
- [Comments and blank lines](#comments-and-blank-lines)
- [Mistakes](#mistakes)
- [Limits](#limits)
- [Formatting](#formatting)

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
- **Strings** `"..."` are templates: text with `${...}` expressions in it. `\"`, `\\` and `\$` are the escapes; any
  other backslash is a mistake. A `$` that is not before `{` is text.
- **Expressions** `${...}` are one token, with balanced braces, counted. Inside an expression, a quoted string (`'`,
  `"` or a backtick) hides the braces in it, and a backslash in it escapes the next character. Inside a string, a `"`
  within `${...}` belongs to the expression.
- **Raw literals** `'...'` hold a query. Nothing in them is an escape or a template; a `'` is written `''`.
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
           | "header" name "=" value
           | "var" name [ "=" value ]
           | identity ;
identity   = "identity" name "jwt" "{" { jwt-line } "}" ;
jwt-line   = "bundle" string | "issuer" value | "audience" value | "scope" value | "ttl" value
           | "claim" name "=" value ;

function   = request | paginate ;
request    = method name value "{" { request-line } { step } "}" ;
method     = "get" | "post" | "put" | "delete" ;
request-line
           = "header" name "=" value
           | "body" ( "form" | "text" ) [ "sign" name "as" name ] value
           | "part" name [ "file" value ] "=" value [ "charset" string ]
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
store      = "store" ( name | value ) [ "with" "{" { name "=" value } "}" ] ;
next       = "next" name "=" query ;
process    = "process" string [ "yields" name { "," name } ] ;

query      = term { "|" term } ;
term       = ( name raw [ "with" "{" binding { "," binding } "}" ]
             | "body" | "json-items" | "xml-items" | expression ) [ "as" name ] ;
binding    = name [ "=" name ] ;

value      = string | expression ;
```

Every statement starts with its own word, so the grammar needs no line ends. The order the grammar gives is a rule:
headers before functions, a request's lines before its steps, the `var` lines of an items block before its steps,
the call last in a paginate. A line out of order is reported and read all the same. A file holds one specification.
The grammar does not make a block unique: two `items` in one request parse.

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
query.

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
| `syntax.unknown-escape` | A backslash in a string that is not `\"`, `\\` or `\$`. |
| `syntax.unknown-unit` | A duration whose unit is not `ms`, `s`, `m` or `h`. |
| `syntax.number-too-large` | A whole number larger than a `long` holds. |
| `syntax.expected` | Something else stands where the grammar expects a word, a name, a value or a sign. |
| `syntax.unclosed-block` | A block whose closing `}` is missing. It is reported where the next function or the end of the file starts, since nothing else ends a statement. |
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
