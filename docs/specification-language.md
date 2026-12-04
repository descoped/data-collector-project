# Specification language

dc has a text language for specifications. This document describes it: the lexical rules, the grammar, the syntax
tree, and the mistakes the parser reports.

What exists today: the module `data-collector-dsl` (JPMS `io.descoped.dc.dsl`) reads a text into a syntax tree and
reports the mistakes in it. It stands alone: it depends on nothing but the JDK, and knows nothing of dc's model, plan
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
