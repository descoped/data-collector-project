---
title: "The language in code"
description: "How the code reads, formats and prints a specification, the tables of the language, and how it changes."
order: 7
section: Inside dc
---

# The language in code

This document tells how the code reads the text of a [specification](../glossary.md#specification) and makes the model
of it: the lexer and the parser of `data-collector-dsl`, the syntax tree that keeps every comment, the formatter, the
tables that declare each word of each [feature](../glossary.md#feature), the check of the [uses
line](../glossary.md#uses-line), the reader and the printer of `data-collector-dsl-model`, the codes of their
[diagnostics](../glossary.md#diagnostic), the connectors whose words are read by their tables, the drafts made from the
outline of an API document, and the documents and the TextMate grammar written from the tables. It ends with the rules
of a change to the language and the steps to add a word or a feature. It is for developers who change the specification
language. The rules of each word, as an author meets them, are in [the specification language](../language/README.md).
How an application calls the parser, the reader and the printer is in [embedding dc](embedding.md).

## What this part is for

The server and an embedding application get a specification as text. Before anything is checked or run, the text
becomes a value: the records of `io.descoped.dc.api.model`, with the root `Specification`. This part does that, and
the way back:

- **reading**: text to syntax tree (`SpecificationParser`), syntax tree to model (`SpecificationReader`), with a
  `TextPlaces` from each part of the model to its place in the text;
- **printing**: model to syntax tree to text (`SpecificationPrinter`), and a text to the same text in the one layout
  of the language (`SpecificationFormatter`);
- **describing**: the tables of `io.descoped.dc.dsl.language` declare every word as data. The parser reads them, the
  server serves them, and the documents of `docs/language` are written from them.

What a model means, and whether its parts fit together, is the compile's question in data-collector-core
([the engine](engine.md)). This part reports only what the text cannot say or the model cannot hold.

## Where the code is

Two modules hold it. `data-collector-dsl` (JPMS `io.descoped.dc.dsl`) requires nothing but `java.base` and knows
nothing of the model or the engine. It is split by feature, as the language is: a package for each of `api`,
`crawl`, `journey` and `auth` (`io.descoped.dc.dsl.api` ...) holds the table of the feature, its grammar, its
printing and the syntax records of its words; `connector` the one grammar, printing and syntax of every connector;
`language` the types the tables are made of and the codes; `syntax` the
nodes of the core and the sealed kinds that span features; `core` (not exported) the lexer, the parser and the
printer that every feature shares; and the root the entry points and `BuiltIn`, the one place that names every
feature. It exports every package but `core`. `data-collector-dsl-model` (JPMS `io.descoped.dc.dsl.model`)
`requires transitive` both `io.descoped.dc.api` and `io.descoped.dc.dsl`, since its API gives out the model, the
`Diagnostic` and the `StepAddress` of data-collector-api and the `Language` of data-collector-dsl. It exports
`io.descoped.dc.dsl.model` and `io.descoped.dc.dsl.model.draft`. Its packages `core`, `api`, `crawl`, `journey`,
`auth` and `connector` are not exported.

| Class | Responsibility |
|---|---|
| `SpecificationParser`, `ParseResult` (`io.descoped.dc.dsl`) | The entry of a parse: `parse(file, text)` gives a `ParseResult`, the tree and the mistakes. Holds `MAX_NESTING` (64) and `MAX_DIAGNOSTICS` (100). |
| `BuiltIn` (`io.descoped.dc.dsl`) | The composition: `BuiltIn.LANGUAGE`, the language of the core and the four domain features, and what the parser and the formatter are given with it, the grammar and the printing of each and the one grammar and printing of every connector. It also checks that the parser can read a language an application gives (`readable`): it has the core, and each of its domains is a built-in one. The one class that names every feature. |
| `Lexer`, `Token` (`io.descoped.dc.dsl.core`) | The modal lexer. It gives one token at a time when the parser asks, with the comments and blank lines before it and the comment after it on its line. |
| `Parser`, `Grammar`, `Grammars` (`core`) | Recursive descent over the tokens. It reads the file, the specification, the `uses` line and the core's words, and gives every other line of a block to the `Grammar` of the feature that owns its word. It holds the conformance to the `uses` line and the recovery after a mistake. A `Grammar` also says where a block ends besides its `}` (`closes`, `continues`) and which words of another feature it reads in its own blocks (`takes`). |
| `ApiGrammar`, `CrawlGrammar`, `JourneyGrammar`, `AuthGrammar` (in the package of the feature) | The grammar of each domain feature: the statement a word of the feature starts, and the blocks it opens, whose lines go back through `Parser`. `ApiGrammar` also reads queries. A grammar takes types of `core`, which is not exported, so it is package-private and the feature installs it through `core.Features` when its table class loads; only `ApiGrammar` is public, with a package-private constructor and only exported types in its signatures, since the grammars of the features that build on `api` read through it. |
| `Features` (`core`) | The seam where each feature installs its grammar and its printing (`Features.install`), and `BuiltIn` asks for them by the names of the features. It names no feature. |
| `Connectors`, with the package-private `ConnectorGrammar` and `ConnectorPrinting` (`io.descoped.dc.dsl.connector`) | The one grammar and printing of every connector ([Connectors](#connectors)), installed through `core.Features` under the name `connector` when `Connectors` loads: they read a connector's words by its tables, the parts of each word, into a `ConnectorFunction` of `WordLine`s whose `Piece`s keep what was written, in order, and print it back. |
| `Reporter` (`core`) | Collects the diagnostics of one parse, at most 100 and then one that says the rest are not reported. Shows a word, a name, a number or a sign in a message, at most 40 characters of it. |
| `SyntaxDiagnostic`, `Tokens` (`io.descoped.dc.dsl.syntax`), `SyntaxCodes` (`language`) | A mistake in the text (code, file, `Span`, message), the `syntax.*` codes, and the writing of a text as a token. |
| `SpecificationFormatter`, `FormatResult` (root), `Printer`, `FeaturePrinting` (`core`), `Line` (`syntax`) | Prints a tree in the one layout of the language. `Printer` prints the core's statements and the layout of lines and blocks; the `FeaturePrinting` of each feature (`ApiPrinting`, `CrawlPrinting`, `JourneyPrinting`, `AuthPrinting`, package-private) prints its own statements, and `ApiLines` (public) writes a query, a signer, a fetcher and a `next` line as a `Line` for the features that build on `api`. |
| `io.descoped.dc.dsl.syntax` | The syntax tree of the core: sealed interfaces and records, one kind for each production that carries meaning, with `Span`, `Trivia`, `Leading`, `Comment` and `InnerComment`. The records of a feature's words are in the feature's package; the sealed kinds that span features (`Statement`, `Function`, `Header`, `RequestLine`, `CrawlLine`, `JourneyLine`, `AuthStep`) stay here and permit them. |
| `ApiFeature`, `CrawlFeature`, `JourneyFeature`, `AuthFeature` (in the package of the feature), `CoreFeature` (`io.descoped.dc.dsl.language`) | The tables of the built-in features: `core 1`, `api 1`, `crawl 1`, `journey 1` and `auth 1`. |
| `Language` | The features the parser reads (`BuiltIn.LANGUAGE` is the built-in ones; an application gives the language of every feature it has), indexed by where a word stands, with the checks that every word has one owner and that no feature is named as a word of another. `taken(name)` is true for a word, a reserved word and the name of a feature. It names no feature. |
| `Feature`, `Word`, `Block`, `Part`, `SlotKind`, `FeatureOption`, `FeatureFunction`, `FeatureSigner`, `DiagnosticCode`, `Version` | The records the tables are made of. `WordBuilder` builds a `Word`. |
| `SpecCodes` | The `spec.*` codes of conformance. |
| `FeatureDocument`, `FeatureTables`, `TextMateGrammar`, `Json` | A feature as its JSON document, and as the tables of its Markdown document; the features as the TextMate grammar that colours a text. |
| `SpecificationReader`, `ReadResult` (`io.descoped.dc.dsl.model`) | Text to model: `read(file, text, language)` gives the model and its `TextPlaces`, or the diagnostics; `read(file, text)` reads in the built-in language. |
| `HeaderReader`, `FunctionReader` (`io.descoped.dc.dsl.model`, package-private) | The dispatch of the header lines and of the functions to the reader of each feature. |
| `Reading` and `ValueReader` (`io.descoped.dc.dsl.model.core`) | The state of one reading: the diagnostics, the places, the functions; and the reading of values, which every feature shares. The package is not exported and names no feature. |
| `RequestReader`, `StepReader`, `RequestLineReader`, `QueryReader`, `SignerReader`, `FetchReader`, `LimitsReader`, `ApiReader` (`io.descoped.dc.dsl.model.api`) | One reading for each production of `api`; `ApiReader` has the small conversions that other features use too. |
| `CrawlReader` (`model.crawl`), `JourneyReader` (`model.journey`), `LoginReader` and `OAuthReader` (`model.auth`) | The readings of the other features. A feature package takes from `core`, the root's value types and the features it builds on (`DslModelBoundTest`). |
| `ConnectorReader`, `ConnectorWriter`, `ConnectorTables` (`model.connector`) | A connector's function read by its tables into a `Connector` of `Line`s and `Field`s and printed back ([Connectors](#connectors)); `ConnectorTables` turns a connector's words, as its provider gives them in the plug-in API (`io.descoped.dc.api.grammar`), into the tables of the language. |
| `ProvidedFeatures` | The feature of the language that a provider of the plug-in API gives: a query language, a provider of functions or of signers, a fetcher or a connector ([the documents](#the-documents-written-from-the-tables)). |
| `ModelCodes` | The `model.*` codes: what the syntax allows and the model cannot hold. |
| `TextPlaces`, `TextPlace` | The place in the text of each part of the model. |
| `SpecificationPrinter`, `PrintResult`, `PrintNotes` | Model to text: `print(model, language)`, or `print(model)` in the built-in language; `print(model, language, notes)` with comments at the places `PrintNotes` names. |
| `SpecificationDrafts`, `Draft`, `DraftChoices`, `DraftCodes` (`model.draft`) | A model, its notes and its warnings from the outline of an API document ([Drafts](#drafts)). |
| `HeaderWriter`, `FunctionWriter` (root), `Printing` and `ValueWriter` (`model.core`), `RequestWriter`, `StepWriter`, `RequestLineWriter`, `QueryWriter`, `ApiWriter` (`model.api`), `CrawlWriter`, `JourneyWriter`, `LoginWriter` (each in the package of its feature) | One writing for each reading of the reader. |
| `PrintCodes` | The `print.*` codes: what the model holds that the text cannot say. |
| `LanguageFeatures` (`io.descoped.dc.core.language`, data-collector-core) | The features a server has: the built-in ones and one for each installed provider, and `language()`, the one `Language` of them all that dc reads a text in (`SpecificationCheck.language()` for an application). |
| `ModelFeatures` (`io.descoped.dc.core.compile`, package-private) | The first check of the compile: the `uses` line of a model against the features the server has. |

## From text to model

The data goes one way to the model and the other way back to text. The tables stand beside both and are read by
the parser, by core and by the tests that write the documents.

```mermaid
flowchart LR
    text[["text of a specification"]]
    subgraph dsl["data-collector-dsl"]
        direction TB
        lexer["Lexer<br/>tokens, comments"]
        parser["Parser<br/>core words, uses line"]
        grammars["ApiGrammar, CrawlGrammar,<br/>JourneyGrammar, AuthGrammar"]
        tree["SpecificationFile<br/>syntax tree, syntax.* and spec.*"]
        tables[("BuiltIn.LANGUAGE<br/>CoreFeature, ApiFeature, ...")]
        printer["Printer<br/>SpecificationFormatter"]
        lexer --> parser
        parser <--> grammars
        tables -.-> parser
        parser --> tree
        tree --> printer
    end
    subgraph model["data-collector-dsl-model"]
        direction TB
        reader["SpecificationReader<br/>model.*, TextPlaces"]
        writer["SpecificationPrinter<br/>print.*"]
    end
    spec[("io.descoped.dc.api.model<br/>Specification")]
    core["data-collector-core<br/>ModelFeatures, the compile"]
    docs[["docs/language<br/>name-version.json, name.md"]]
    text --> lexer
    tree --> reader
    reader --> spec
    spec --> core
    spec --> writer
    writer -->|"a syntax tree"| printer
    printer --> text
    tables -.->|"FeatureDocument, FeatureTables"| docs
    style text fill:#fef9c3,stroke:#ca8a04,color:#0f172a
```

1. `SpecificationParser.parse(file, text)` makes a `Lexer` and a `Parser` and gives a `ParseResult`: the tree, as
   much of it as could be read, and the mistakes in the order of the text.
2. `SpecificationReader.read(file, text)` parses the text. When there is a mistake, it stops there and gives the
   mistakes as `Diagnostic`s. Otherwise it turns the tree into the model, one reading for each production, and
   reports what the model cannot hold.
3. The model goes to core. `CompiledModel` calls `ModelFeatures.check` first, then the other checks of the compile.
   The server places each diagnostic of the compile in the text with the `TextPlaces` (`DiagnosticPlaces` in
   data-collector-server).
4. `SpecificationPrinter.print(model)` builds a syntax tree from the model and gives it to
   `SpecificationFormatter.format(tree)`.

## The lexer

`Lexer` is modal. Its modes are scanning methods: the outer language (`next()`), a string (`string`), a
placeholder inside a string (`placeholder`, a name or a call and its `}`), and a raw literal (`raw`). It reads one
token each time the parser asks for one, so the text is read once, in time linear in its length.

A `Token` has its kind (`WORD`, `NUMBER`, `DURATION`, `STRING`, `RAW`, the signs `{`, `}`, `(`, `)`, `=`, `,`,
`|`, `..`, `.`, `+`, `-`, a comparison, and `END`), its offsets, line and column, its text as written, whether it is
the first on its line, and whether it is broken (the lexer reported a mistake in it or in rubbish right before it).
A number, a duration, a string or a raw literal also carries the leaf of the tree it is (`IntegerLiteral`,
`DurationLiteral`, `StringLiteral`, `RawLiteral`), made by the lexer.

The lexer gives each token the trivia around it: the comments on lines of their own and the blank lines before it
(`Leading`), and the comment after it on its line. A comment is `//` to the end of the line.

No token spans a line end. A string or a raw literal that is not closed on its line is reported at its start
(`syntax.unclosed-string`, `syntax.unclosed-literal`) and ends at the line end, so the next line is read as it is.
A line ends at `\n` or `\r\n`. The lexical rules themselves are in
[the core of the language](../language/core.md#lexical-rules).

## The parser

`Parser` is recursive descent over the tokens, with one token of look-ahead and a second where it needs one
(`peekSecond`). It is given the `Language` it reads and a `Grammars`, which makes the grammars of the features for it.
`BuiltIn.grammars` asks `Features.grammars` for the four domain grammars and the one grammar of the connectors, each
made after those it builds on (the maker of `crawl` gets the `ApiGrammar` it reads through), and gives every connector
of the parser's language that one grammar. The parser puts each in a map by the name of its feature, beside its own
method for the core's words:

```java
grammars.put(CoreFeature.NAME, this::coreStatement);
grammars.putAll(features.of(this));
```

A word is a keyword only where the grammar expects it. Every word of the language can also be a name: `store file`,
`header accept`, a function named `items`.

### Blocks of words and the tables

Every line of a block starts with a word that stands in that block. `Parser.wordLines` reads the lines of such a
block up to its `}`. For each line it:

1. looks the word up where it stands, `language.word(in, text)`; a word that does not stand there is
   `syntax.expected`, and the message lists the words that may stand next, grouped as the table groups them;
2. checks that the `uses` line names the feature that owns the word (`conform`, below);
3. checks the line's place against the lines before it (`BlockLines.see`): a word of an earlier section after a
   later one is `syntax.out-of-order`, a second line of a word that stands once is `syntax.repeated`, and a word
   with one it excludes is `syntax.excluded`;
4. gives the line to the grammar of the word's owner, `grammars.get(language.owner(word).name())`, which reads the
   statement and gives a `Statement` of the tree. A grammar that says it `takes` the word reads it instead: the grammar
   of `auth` reads the method words of a login by requests, which are `api`'s, as the requests of the login.

At the block's `}`, `BlockLines.finish` reports `syntax.missing` for each required word that is not there and for a
group the block must have one of (`Block.atLeastOne`), unless a line of the block failed. So the order of the
sections, what stands once, what excludes what and what is required are never written in a grammar class. They are
fields of `Word` and `Block` in the tables.

A grammar reads the words that follow its word by hand, through the parser's helpers (`p.name`, `p.value`,
`p.expectWord`, `p.number`, `p.openBlock`). `CrawlGrammar` reads `revisit after n days` like this:

```java
private Revisit revisit() {
    return p.statement((sink, first) -> {
        p.expectWord("after", "after 'revisit'");
        IntegerLiteral days = p.number("the days (a whole number) after 'after'");
        p.expectWord("days", "after the number of days");
        return new Revisit(p.span(first), sink.trivia(), days);
    });
}
```

A block a statement opens is read with `p.wordLines` again, so a line inside it goes through the same lookup. A word
that a feature takes into its own block keeps its owner, so its line goes to the owner's grammar: the `fetch with`
line of a crawl is read by `ApiGrammar`. The one exception is a grammar that `takes` the word: a `get` in a login by
requests is read by `AuthGrammar`, which gives the lines inside the request to `ApiGrammar`.

### Conformance to the uses line

The parser reads the `uses` line once, as the first line of the specification, and keeps the names it lists.
`Parser.conform(feature, span, what)` reports `spec.not-in-uses` when a text uses a feature that the line does not
name. It is called for each word of a block, each word of a query (`body`, `json-items`, `xml-items`), the
language of each query (`jq '...'`), the provider of each call, the provider of a signer and a fetcher. The core is
always used. Each feature is reported once, at its first use. Without a `uses` line, `spec.missing-uses` is reported
once and nothing more about conformance.

The parser also reports a feature named twice (`spec.duplicate-feature`) and the core named (`spec.core-named`). It
compares versions for the features whose words it reads by their tables, the domains and the connectors: a domain
or a connector named in a version its language does not read is `spec.unknown-version`, at its entry on the line; a
domain's words are still read, a connector's are not. Each
word has the minor of its feature it came in (`Word.since`); `Parser.conformWord` reports a word of a later minor
than the line names (`spec.later-word`), at the word. Whether the server has a feature of another kind, and in a
version that reads the one asked for, is the compile's question
([the features of a server](#the-features-of-a-server)).

### Connectors

A connector (`Feature.Kind.CONNECTOR`, made with `Feature.connector`) is a feature whose words the parser reads by its
tables: `ConnectorGrammar` follows the parts of each word (`Word.follows`), so a plug-in brings words as data and no
code that parses. `Feature.connector` puts the function word first, the connector's name in the specification's
`function` group, followed by a slot `name` and the connector's first block. Every other word stands in the connector's
own blocks, each line read by `Parser.wordLines` as every block of words is, and a word that opens a block has it as its
last part. A slot is read by its kind (`name`, `data-name`, `string`, `number`, `duration`, `value`, and `login`, the
name of a login of `auth`) and kept as a `Piece.Filled` with the slot's name; a keyword and a sign as themselves, so the
printing gives the line back as written. An option is read when the next token is its first keyword or sign; a choice
takes the alternative whose first keyword is the next word, else the one that starts with a slot; a repeat is read again
after each `,`.

A connector changes nothing in a text that does not name it. Until the `uses` line names it in a version the language
reads, its name is no function word (`Parser.narrow`): a line that starts with it is `spec.not-in-uses`, skipped with
its block. A line of the specification that starts with a feature the line names and the language does not have, and
a second word, is `spec.unknown-feature`, once, and skipped. A connector's other words stand in its blocks alone, so
there they are read before a function word that would end the block and before a word kept for later
(`Parser.scoped`): a connector may have `get` or `if` as a word of its own.

### Recovery and limits

`SpecificationParser.parse` never throws for anything in the text. A text that is empty, holds only comments,
holds binary rubbish or has a very long line gives diagnostics and a tree.

- A statement that fails throws `Parser.Failure` after its one report. The block loop catches it and skips to the next
  word first on its line that starts a line of the block, or to the block's `}` (`synchronize`). Parentheses are not
  counted, so a missing `)` ends at the `}` of the block around it.
- A function word first on its line, not followed by `=`, closes the open blocks, and a missing `}` is reported there
  (`syntax.unclosed-block`).
- A mistake right after a broken token is its consequence and is not reported, and only one mistake is reported at
  one offset.
- Items and each blocks nest at most 64 deep (`syntax.too-deep`). After 100 mistakes, one `syntax.too-many-mistakes`
  is reported and the parse ends.
- A word kept for a later version (`Language.reserved()`: `delay`, `backoff`, `if`, `else`, `poll`, `fragment`,
  `use`) where a statement is expected is `syntax.not-yet-supported`.

A message never shows the text of a string or a raw literal, since a specification may hold a secret there. Such a
token is named by its kind. A word, a name, a number or a sign is shown, at most 40 characters of it, with control
characters written as their code (`U+0007`).

### Mistakes

A `SyntaxDiagnostic` is a code, the file the caller named, a `Span` (offsets, and the line and column of its start,
from 1) and a message. It has no severity, since every one is a mistake. Its `toString()` is
`file:line:column code: message`. The unformatted text of [the next section](#the-formatter-and-tokens), with
`uses api 1` as its `uses` line, gives the first of these. The same text with a second line ` start page = 2` after
`start page = 1` gives the second:

```
events.dc:6:7 spec.not-in-uses: a query in jq is a query of the feature jq, which the uses line does not name: a text names every feature it uses there, such as uses jq 1
events.dc:6:2 syntax.repeated: a second 'start' in the feed 'events', which has one at most; the first is at 5:38
```

The `syntax.*` codes are the constants of `SyntaxCodes`, listed in `SyntaxCodes.ALL`. The `spec.*` codes are in
`SpecCodes`. Each has a meaning in the core's table of codes, and so in
[the core's document](../language/core.md#codes).

## The syntax tree

The tree is in `io.descoped.dc.dsl.syntax` and, for the words of a feature, in the feature's package
(`io.descoped.dc.dsl.api.Request`, `io.descoped.dc.dsl.crawl.Revisit`). It is plain data: sealed interfaces and records,
one kind for each production of the grammar that carries meaning. The root is `SpecificationFile`, with the
`Specification` and the trivia after it. Every node is a `SyntaxNode` and has a `Span`. Every node an author writes on a
line of its own is a `Statement`, a sealed interface whose kinds include `Uses`, `Header`, `SourceLine`, `LimitLine`,
`OAuthLine`, `AuthRequest`, `AuthStep`, `Function`, `RequestLine`, `FeedLine`, `CrawlLine`, `JourneyLine` and `Step`.
Each of those is sealed in turn: `CrawlLine` permits `RequestAuth`, `FetchWith`, `Within`, `Sitemaps`, `FollowLinks`,
`Keep`, `Pages`, `Revisit` and `RobotsAllow`. A switch over a sealed kind has no default, so a new kind of line is a
compile error everywhere the tree is walked until each place handles it.

A value keeps what the author wrote and gives its cooked form too. A `StringLiteral` has its text as written, with its
quotes and escapes, and its parts, `TextPart` and `Placeholder`. A `RawLiteral` has its text as written, with `''`,
and the text it holds. An `IntegerLiteral` has its text as written and its number. A `Name` has its text and whether
it was written as a string (`isString()`), which a `data-name` may be.

### Comments and blank lines

The tree keeps every comment and the blank lines between statements, so a text can be printed again with them. Only
the layout inside a statement is lost.

- Each `Statement` has `Trivia`: `leading` (the comments on lines of their own before it, each with the blank lines
  before it, and the blank lines after the last comment), `inner` (the comments between its own tokens, each an
  `InnerComment` anchored to the index of the token it follows), and `lineEnd` (the comment after its last token on
  the same line).
- Each block has a `close`: the comments and blank lines before its `}`.
- `SpecificationFile.end` holds those after the specification.

The parser gives each statement a `Sink` that takes its own tokens, and so their comments. A statement nested in it
takes its own, so a comment belongs to the innermost statement whose tokens surround it.

## The formatter and Tokens

`SpecificationFormatter.format(file, text)` parses the text and, when it has no mistake, prints the tree with `Printer`,
which asks the printing of each feature for its statements. A text with a mistake is never formatted, since its tree can
lack parts. The `FormatResult` has the mistakes and no text. `format(tree)` prints a tree built to the parser's rules
and throws `IllegalArgumentException` for one that lacks a required part or nests deeper than 64. The formatter has no
options and no line width. The layout depends only on the tokens, the comments and where the author left blank lines.
Its rules, each with a number, are in [the core of the language](../language/core.md#formatting).

With the formatter, this text:

```text
specification events "Collect events" {
uses api 1, jq 1
topic "events" source "https://api.example.com"
// the events, page by page
feed events "/events?page=${page}" { start page = 1
items jq '.entries[]' key jq '.id' { store entry }
    next page = jq '.next' } }
```

prints as:

```dc
specification events "Collect events" {
  uses api 1, jq 1
  topic "events"
  source "https://api.example.com"

  // the events, page by page
  feed events "/events?page=${page}" {
    start page = 1
    items jq '.entries[]' key jq '.id' {
      store entry
    }
    next page = jq '.next'
  }
}
```

`Tokens` is for a tree built to be printed, as the printer of data-collector-dsl-model builds one. `isName(text)`
says whether a text is a name, and `BuiltIn.isNameTerm(text)` whether a query reads it alone as a name. `string(text)`,
`template(text)`, `raw(query)` and `name(text)` give the leaf for a text. Each writes the token, reads it back with
the lexer and gives it only when that gives back exactly the text. A text no token can hold gives nothing: a raw
literal with a line break, a template with a `${` that does not start a placeholder, and a `data-name` that is empty
or holds a control character. `Tokens.raw("a\nb")` is empty. `Tokens.template("/x/${id}")` is the string
`"/x/${id}"`.

## The tables of the language

Every word of the language is declared as data: the types the tables are made of are in `io.descoped.dc.dsl.language`,
and each built-in feature is one class, in the package of the feature (`CoreFeature` stays in `language`), with a
constant `FEATURE`: `CoreFeature`, `ApiFeature`, `CrawlFeature`, `JourneyFeature` and `AuthFeature`. The module depends
on nothing but the JDK, so a table names the codes of core and api as strings (`"crawl.not-a-prefix"`), and a test
checks that each is defined ([the documents](#the-documents-written-from-the-tables)).

### Feature, Word, Block and Part

```mermaid
classDiagram
    class Language {
        +features() List~Feature~
        +word(in, word) Word
        +words(in) List~Word~
        +owner(Word) Feature
        +block(name) Block
        +reserved() Set~String~
    }
    class Feature {
        name
        version : Version
        kind : Kind
        buildsOn : List~String~
        queries : Queries
        reserved : List~String~
        codes : List~DiagnosticCode~
    }
    class Word {
        word
        in
        group
        order
        required
        repeats
        excludes
        byDefault
        meaning
        codes
        since
    }
    class Block {
        name
        noun
        sections
        atLeastOne
        entry : List~Part~
    }
    class Taken {
        owner
        word : Word
    }
    class Part {
        <<sealed>>
        Keyword, Sign, Slot, Option, Choice, Repeat, Opens
    }
    Language "1" --> "*" Feature
    Feature "1" --> "*" Block : blocks
    Feature "1" --> "*" Word : words
    Feature "1" --> "*" Taken : takes
    Feature "1" --> "*" SlotKind : slots
    Feature "1" --> "*" FeatureOption : options
    Feature "1" --> "*" FeatureFunction : functions
    Feature "1" --> "*" FeatureSigner : signers
    Taken --> Word
    Word "1" --> "*" Part : follows
```

- A **`Feature`** has a name, a `Version` and a `Kind`: `CORE`, `DOMAIN` (`api`, `crawl`, `journey`, `auth`),
  `QUERY_LANGUAGE`, `FUNCTIONS`, `SIGNERS`, `FETCHER` or `CONNECTOR`. It has the blocks and the kinds of slot it
  defines, its words, the words it takes from the features it builds on, its reserved words and the codes it can give.
  Only a query language has `Queries` (what a query gives, whether it reads its input, takes bindings and can split).
  The static methods `Feature.queryLanguage`, `functions`, `signers` and `fetcher` build the feature of a provider: one
  word, its name, in the place where it is written (`query`, `value`, the signer after `signed by`, the fetcher after
  `fetch with`). `Feature.connector` builds a connector, its function word first.
- A **`Word`** is a word where it stands. `in` is the block it starts a line of, or `query` for a term of a query,
  or `value` for a word in a value. `group` names its group for people (`header`, `step`, `request line`). `order` is
  the index of its section in its block. `follows` is what comes after it, as `Part`s. `required`, `repeats` and
  `excludes` are the rules `BlockLines` holds. `byDefault` is what holds when the block does not have it, and
  `meaning` is one sentence. `codes` are the codes of the diagnostics about it. `since` is the minor of its feature
  it came in, 0 for the first. The tables build words with `WordBuilder`: by default a word may repeat, is not
  required, excludes nothing, has no default and came in the first version.
- A **`Block`** is the lines between a `{` and its `}`. `sections` names the sections of its lines in order (a feed
  has the request lines, the start, the steps, the next and the stop). `atLeastOne` is the group it must have one of.
  A block whose lines are entries, as the `with` block of a `store`, has an `entry` instead of words.
- A **`Part`** is one part of what follows a word: a `Keyword`, a `Sign`, a `Slot` of a kind a feature defines (a
  `SlotKind`, such as `name`, `string`, `value`, `query`), an `Option`, a `Choice`, a `Repeat` with its separator, or
  the block the statement `Opens`. Together the parts of a word are its grammar as an editor reads it. The parser
  reads them only for a connector: for the other features a grammar class reads what follows a word, and the parts
  describe it. A slot of a connector's word has a `name` too, unique among the slots of the word.

### Building on another feature

A feature may build on others (`Feature.buildsOn`). `crawl` and `journey` build on `api`, and `auth` on `api`,
`crawl` and `journey`. A feature that builds on another may add lines to that feature's blocks: `auth` adds its `auth`
line to `api`'s request and feed, to `crawl`'s block and to `journey`'s request (`journey-request`). The request of a
login, `auth`'s own block `auth-request`, has the line too. Its own blocks may take named words of the feature it
builds on, each as a `Feature.Taken`, the owner's name and the word where it stands in the taking block:

- `crawl` takes `api`'s `fetch` into the block of a crawl (`ApiFeature.fetchWith(CRAWL, "fetcher", 1)`);
- `journey` takes `api`'s `fetch` (required in a journey in a browser, none in a journey by requests), `api`'s
  methods `get`, `post`, `put` and `delete`, `restart` and `api`'s steps into the block of a journey, and the request
  lines (`header`, `signed`, `body`, `part`, `retry`, `accept`) and `next` into `journey-request`;
- `auth` takes `api`'s methods, `header`, the request lines and `next` into the blocks of a login by requests.

A taken word keeps its owner. `Language.owner(word)` gives the owner where the word stands, so its line goes to the
owner's grammar and a text that writes it names the owner on its `uses` line. In `BuiltIn.LANGUAGE`,
`owner(word("crawl", "fetch"))` is `api`. The JSON document of the taking feature lists the word under `takes` with its
`owner`.

### What Language checks

`new Language(features)` indexes every word by the block it stands in and refuses a set of tables that breaks a rule
of the language, with an `IllegalArgumentException`:

- two features with one name, or two features that define one block;
- a word that is a word of another feature, or a word that is reserved;
- a feature named as a word of another feature;
- a word that stands in a block no feature defines (`query`, `value`, `signer` and `fetcher` aside), or in a block of
  a feature its own feature does not build on (the core's blocks are open to every feature);
- a feature that builds on one that is not there;
- a taken word that is not a word of the owner it names, of a feature the taker builds on, or that stands in a block
  that is not the taker's own;
- a word that stands twice in one block;
- a connector that breaks a rule of a connector (`Language.connector`): it builds on `api`, has a name of the language
  and keeps no word for later; its first block is named as it and is its function's, its other blocks `<name>-<block>`,
  none of entries; its one word in the specification is its function word, and its other words stand in its own blocks;
  a slot is of a kind the grammar reads and has a name, unique in its word, and a connector with a slot of the kind
  `login` builds on `auth`; a sign is `=`, `(` or `)`; an option starts with a keyword or a sign, the alternatives of a
  choice with different keywords or one with a slot (or a repeat of one), the keywords and signs that a word's options
  and alternatives start with different, a repeat with a keyword or a slot, separated by `,`, holding only keywords,
  signs and slots, one slot at least; a block a word opens is its last part, its own, not its function's, and no block
  opens itself; it takes nothing but `auth`'s login line into its function's block (`AuthFeature.loginOf`); its codes
  are `<name>.<words>`.

A connector's own words, all but its function word, are scoped to its blocks: they are not words of the language as a
whole (`ownerOf`, `taken` and `starts` do not have them), so they may be another feature's words or reserved words,
and two connectors may share one. Its name is a word of the language, as every feature's name is.

`BuiltIn.LANGUAGE` is made when the class loads, so a broken table fails every test of the module at once.

## The features of a server

The parser knows the built-in features. A server also has a feature for each installed provider of a query language,
of functions, of signers, of a fetcher and of a connector. `LanguageFeatures` (data-collector-core,
`io.descoped.dc.core.language`) puts them together.

- `LanguageFeatures.installed()` gives the features in a fixed order: those of `BuiltIn.LANGUAGE` in their order, then
  the query languages, the providers of functions, the providers of signers, the fetchers and the connectors, each group
  sorted by name. It builds each provider's feature from what the provider says of itself (`QueryLanguage.version()`,
  `title()`, `meaning()`, `gives()`, `readsInput()`, `takesBindings()`, `splits()`, and the like for the others), with
  the codes core gives for that kind (`query.syntax`, `function.unknown`, `signer.arguments`, `fetch.options`, ...). A
  connector's feature is its words, read by `ProvidedFeatures.connector`. Two providers of different kinds with one name
  are refused.
- `LanguageFeatures.check(languages, functions, signers, fetchers, connectors)` makes the same checks for providers
  that are not installed and writes each feature's document. The server runs it, through the `FeatureCheck` it gives
  the API's `PluginLoader`, on a plug-in's providers before it installs the plug-in.
- `LanguageFeatures.installedWith(connectors)` and `SpecificationCheck.language(connectors)` give the language with more
  connectors beside the installed ones, made anew for each call, so a connector's tests and a tool see each conflict
  the server would refuse the connector for before it is installed.
- `reading(name, asked)` gives the feature when the server's version reads the version asked for, by
  `Version.reads`: the same major, and the same or a later minor. `GET /language/<feature>/<version>` answers with it
  ([the REST API](../user/rest-api.md)).
- `whyNot(name, kind)` says, for a message, why a name a text uses is not a feature of that kind it may use.

`BuiltIn.LANGUAGE.taken(name)` is true for every word of the built-in features, every reserved word and the name of
every built-in feature. `QueryLanguages`, `FunctionProviders`, `SignerProviders` and `FetcherProviders` refuse a
provider whose name is taken, and `FetcherProviders` also refuses `http`, dc's own fetcher. `language()` is the one
`Language` of every feature, which refuses a name or a word another feature has; the server, the embedding example
and the test kit read a text in it (`SpecificationCheck.language()`), so a text reads as dc reads it.

`ModelFeatures.check(model, features)` is the first check of the compile, so it also covers a model built in code.
It gives `spec.unknown-feature` for a feature the server does not have, `spec.unknown-version` for a version it does
not read, `spec.core-named`, and `spec.not-in-uses` when the `uses` does not name `api` (which every specification
uses), `crawl` for a crawl, `journey` for a journey, the connector of a connector's function, or `auth` for a login
or a function that names one. A model that
fails here is checked no further. Whether each query language and provider the model uses is named is checked where
the queries and values are compiled.

## Reading a text into the model

`SpecificationReader.read(file, text)` parses the text first. When the parser reports a mistake, the reading stops:
`Reading.diagnostic` turns each `SyntaxDiagnostic` into a `Diagnostic` of data-collector-api with the same code,
message, range and origin, and there is no model. Otherwise one `Reading` is made, and the readers turn the tree into
the records of `io.descoped.dc.api.model`, one reading for each production. The start function of the model is the
first function of the text.

A reader that finds what the model cannot hold reports it with a code of `ModelCodes` and goes on with a value the model
takes, so it finds the later mistakes too. A model built after a diagnostic is never given out. The `model.*` codes are
names written twice (`model.duplicate-function`, `model.duplicate-parameter`, `model.duplicate-auth`, and the others), a
number out of its range (`model.out-of-range`), a range of status codes whose first is above its last
(`model.reversed-range`), two lines of a `limits` block that say the same, a term that takes no input after a `|`
(`model.misplaced-term`), a journey with both a browser and requests (`model.journey-mixed`), and texts the model needs
as plain or not blank (`model.escaped-placeholder`, `model.not-plain-text`, `model.blank-text`). `OAuthReader` also
gives some `auth.*` codes of `AuthCodes` (data-collector-api), such as `auth.missing-line` and `auth.client-proof`. The
formatted example of [the formatter](#the-formatter-and-tokens), with the two lines `var a = jq '.a'` and `var a = jq
'.b'` before the `store` of its items block, gives:

```
ERROR model.duplicate-item-variable (specification) [273-274] at events.dc:11:11: the item variable 'a' is written twice; the first is at 10:11
```

The reader checks each function on its own. Whether the functions fit together, a call of a function the
specification does not have or a `store` outside `items`, is for the compile. A `ReadResult` has a model with its
`TextPlaces` or diagnostics, never both and never neither; its constructor holds that.

### The places in the text

While it reads, each reader calls `Reading.put(key, span)` for what it read. The first place given for a key stays.
`TextPlaces` is the result: plain data that cannot be changed. The parts of the specification are found by kind
(`topic()`, `uses()`, `use(feature)`, `parameter(name)`, `source()`, `header(name, index)`, `login(id)`, ...). A
function is found by `function(id)` and a step by `step(functionId, index, nested...)`. Any other part is found by the
`StepAddress` a diagnostic of the compile names, with `find(address)`: a step is `.step("steps", i)`, a field is
`.part(field)` by the name of the model record's component, an element of a list `.index(i)` and an entry of a map
`.key(name)`. The Javadoc of `TextPlaces` lists the address of every part. A field the model has and the text left
out, such as a request without a body, has no place.

When a reader learns a new field, it puts its place under the address the compile will name, and the Javadoc of
`TextPlaces` and of the reader say it. `ModelChecksTextTest` holds that every finding of the checks on a faulty text has
a place `TextPlaces` finds, at the word of the faulty step.

## Printing a model

`SpecificationPrinter.print(model)` is the other direction of the reader. The writers build a syntax tree, one
writing for each reading, with `Printing.NO_SPAN` and `Printing.NO_TRIVIA`, and the leaves come from `Tokens`. Each
writer tells `Printing.uses(feature, ...)` which features it writes, and the `uses` line is built last
(`Printing.usesLine`). The tree goes to `SpecificationFormatter.format(tree)`, so a printed text is in the one layout,
without comments and with only the blank lines the layout puts.

`print(model, language, notes)` prints comments too: `PrintNotes` holds lines of comment by their place (the
specification, the topic, a parameter, the source, a login, or a `StepAddress`: a function, a step, a feed's `start`,
`next`, `stop`, `carry` or `restart`, a request's `auth` line or header), and each writer asks `Printing.trivia(place)`
for the leading comments of the statement it builds, with a blank line before them where the layout has one. A line
with a line break or a character that does not show is `print.note-line`, and a place the model does not have is
`print.note-place`. The reader reads no comment, so the law holds with notes: the text reads back to the same model
(`PrintNotesTest`, at every place of every example). The drafts from API documents print their comments this way.

### Drafts

`io.descoped.dc.dsl.model.draft` makes a model from the outline a reader of API documents gives
(`io.descoped.dc.api.draft`): `SpecificationDrafts.draft(outline, choices)` gives a `Draft`, the model, its notes and
its warnings, with `draft.*` codes in `DraftCodes`. It is a pure function, with no engine and no I/O: the source is the
service's origin and each path is written whole; a resource paged by a next link is a feed by that link, its delta link
carried with `restart when status 410`; a cursor, an offset or a page number is a feed with a `next` of its own; the key
is the item's key, with its version when the outline has one, so each change of an item is a position of its own; a
client credentials login is an `oauth` login with a setting for its client id and a secret's name for its secret, a key
or a token in a header and a client certificate are written with the names of their credentials, and of another login a
comment says what to write instead. What the document leaves open is a note at its place (`PrintNotes`), and what a
person must act on before the draft runs is a warning too. It takes only from the root and the API's model, and no
package takes from it (`DslModelBoundTest`). The readers of API documents that give the outline are plug-ins
(`plugins/apidoc-odata`, `plugins/apidoc-openapi`, [plug-ins](plugins.md#a-reader-of-api-documents)), and the image's
`draft` command runs a reader, drafts, prints and checks the draft ([drafts](../user/drafts.md)).
`SpecificationDraftsTest` keeps golden drafts, and `GeneratedDraftsTest` drafts 200 made-up outlines (20 in the fast
tier of the build; seed 1; `-Ddraft.seed=… -Ddraft.case=…` runs one again, `-Ddraft.cases=…` more), each of which must
print, read back to its model, pass `ModelChecks` without an error, and give the warnings its outline implies.

What the model holds that the text cannot say is a diagnostic with a code of `PrintCodes`, and there is no text:
`print.not-a-name`, `print.line-break`, `print.not-writable`, `print.inexact-duration`, `print.out-of-range`,
`print.empty-multipart`, `print.no-function`, `print.unknown-start`, `print.duplicate-next`, `print.duplicate-auth`,
`print.too-deep`, `print.not-in-uses` (a feature the model uses that its `uses` does not name, or the core named),
`print.duplicate-limit`, and `print.not-in-grammar` (a connector's line its words cannot write). A diagnostic of the
printer has the address of the model's record that holds the field and the field, and no range or origin, since there is
no text.

The printer keeps one law, which its Javadoc states and `RandomModelsTest` proves. For every model `m` that prints,
`SpecificationReader.read(file, print(m).text())` has no diagnostic and gives a model equal to `m`, also in the order
of every list and map. The one exception is the order of the functions, since the start function is printed first.

## The codes

A code is a short, stable text, a family and a name. Each family has one class that defines its codes and one part of
the code that gives them.

| Family | Defined in | Given by |
|---|---|---|
| `syntax.*` | `SyntaxCodes` (data-collector-dsl) | the lexer and the parser |
| `spec.*` | `SpecCodes` (data-collector-dsl) | the parser (`missing-uses`, `duplicate-feature`, `core-named`, `not-in-uses`, `later-word`, `unknown-feature` for a line that starts with a feature the language does not have, and `unknown-version` for a domain or a connector); `ModelFeatures` in core (`unknown-feature`, `unknown-version`, `core-named`, `not-in-uses`) |
| `model.*` | `ModelCodes` (data-collector-dsl-model) | `SpecificationReader` |
| `print.*` | `PrintCodes` (data-collector-dsl-model) | `SpecificationPrinter` |
| `draft.*` | `DraftCodes` (data-collector-dsl-model) | `SpecificationDrafts`, as warnings of a draft |
| `check.*`, `auth.*`, `limits.*` | `ModelCheckCodes` and `AuthCodes` (data-collector-api, `io.descoped.dc.api.plan`) | the checks of the model (`ModelChecks`), and some `auth.*` by `OAuthReader` |
| `lower.*`, `variable.*`, `query.*`, `crawl.*`, `journey.*`, `connector.*`, `signer.*`, `fetch.*`, `function.*` | data-collector-core | the compile ([the engine](engine.md#the-compile)) |
| `<name>.*` of a connector | the connector's words (`FeatureGrammar.codes`, data-collector-api) | the connector's own check, which the compile asks (`connector.*` in the engine) |

Each code a feature can give is in its table with its meaning (`Feature.codes`, a `DiagnosticCode`), and each word
lists the codes about it (`Word.codes`). The documents of `docs/language` print both.

## The documents written from the tables

The documents a tool and an author read are written from the same tables the parser reads, never by hand.

- **`FeatureDocument.json(feature)`** writes a feature as the JSON document tools read: what an editor needs to
  complete the next word, show what a word means and check a text as it is typed. `FeatureDocument.fileName(feature)`
  is its name and version, `api-1.json`. The members come in a fixed order (`feature`, `version`, `kind`, `title`,
  `meaning`, `buildsOn`, `blocks`, `slots`, `words`, `takes`, `reserved`, `queries`, `functions`, `signers`,
  `options`, `codes`), each only for the kinds that have it. A `Part` is an object of one member that names its kind,
  such as `{"keyword": "jwt"}` or `{"opens": "feed"}`. The form is the JSON Schema 2020-12
  `docs/language/feature.schema.json`. The server serves the same documents at `GET /language` and
  `GET /language/<feature>/<version>`.
- **`FeatureTables.section(section, feature, language)`** writes a table of a feature in Markdown: `about`, `blocks`,
  `slots`, `words`, `takes`, `reserved`, `queries`, `options` (a fetcher's) and `codes` (`FeatureTables.SECTIONS`). In a
  document of `docs/language`, a table stands between the lines `<!-- generated NAME -->` and `<!-- end generated NAME
  -->` (`FeatureTables.start`, `FeatureTables.end`). The prose around the tables is written by hand: the rules, the
  examples, and the grammar under the heading `## Grammar`. `FeatureTables.fill(document, feature, language)` writes
  every table of a document anew and keeps the text around them, and refuses a document that misses a table the feature
  has (`FeatureTables.sections`) or holds one it has nothing for; `FeatureTables.skeleton(feature, language)` is a new
  document with its front matter and every table in its place, for a plug-in whose feature has none yet.
- **`TextMateGrammar.json(features)`** writes the TextMate grammar of the language, `docs/language/dc.tmLanguage.json`,
  which the documentation site's Shiki and an editor colour a text with (a Markdown code block names it `dc` or `dcl`).
  The VS Code extension in `editors/vscode` copies it in when it is built, with every plug-in's grammar ([the
  build](build.md)). It reads the tables: the words that start a statement (any word not of a query or a value), the
  words that declare a function (the group `function`), the words written inside a statement (each `Part.Keyword`), and
  the names of the query languages. It reads lines by patterns, so a word is coloured by where it stands.
- **`TextMateGrammar.injection(feature)`** writes the grammar of one feature a plug-in gives,
  `<name>.tmLanguage.json` (`TextMateGrammar.fileName`): an injection grammar into `source.dc`, which an editor or
  Shiki adds beside the language's own. It colours what the feature adds as the language's grammar colours dc's own
  words: a query language's name before its query, a connector's words, and a fetcher's options before their `=`.
- **`ProvidedFeatures`** (data-collector-dsl-model) makes the feature of a provider of the plug-in API: a query
  language, a provider of functions or of signers, a fetcher or a connector. Core's `LanguageFeatures` makes the
  features of the providers it installs with it, once it has checked them, and a plug-in's tests write the documents
  of its own feature with it, through the test kit.

`LanguageDocumentsTest` (data-collector-core) holds the documents to the tables, for every feature of dc itself:
those of `LanguageFeatures.installed()` that are built in or given by core, `core`, `api`, `crawl`, `journey`, `auth`,
`jq`, `regex` and `xpath`. A plug-in's feature is documented in the plug-in's module: its tests hold its documents
to its tables with the test kit's `FeatureDocuments` ([Plug-ins](plugins.md#the-documents-of-a-plug-ins-feature)),
as `css` and `browser` do. data-collector-query-css is on the path of core's tests, so `dc.tmLanguage.json` is written
from dc's features without it, and `css.tmLanguage.json`, in its module, colours its queries.

- `everyFeatureOfDcHasItsJsonDocument`: each `<name>-<version>.json` is the document `FeatureDocument` writes, and
  has the form of the schema (`FeatureDocuments.assertDocument`, data-collector-testkit-base, with `JsonSchemaCheck`).
- `noJsonDocumentIsLeftOfAFeatureDcDoesNotHave`: the JSON files of `docs/language` are those documents, the
  schema and the TextMate grammar, nothing else.
- `theGrammarOfTheColoursIsWrittenFromTheTables`: `dc.tmLanguage.json` is the grammar `TextMateGrammar` writes.
- `everyFeatureOfDcHasItsTablesInItsMarkdownDocument`: each `<name>.md` has every table its feature has, and no other,
  each as `FeatureTables` writes it.
- `whatAFeatureNamesIsDefined`: every block a word stands in or opens, every section, excluded word, group, kind of
  slot and code a table names is defined. `aMisspeltNameInATableIsFound` proves the check finds each kind of
  misspelling.
- `theDocumentOfAConnectorFitsTheSchema`: the JSON document of a made-up connector has the form of the schema, with
  the kind `connector`, what it builds on and the names of its slots.

The documents are golden files. With `-Dgolden.update=true` the test writes them instead of comparing, and a file that
does not exist is written and fails the test once, so a new document is read before it is committed:

```sh
./mvnw test -pl data-collector-core -am -Dtest=LanguageDocumentsTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dgolden.update=true
```

The property is the one every golden test of the build reads, so a run of the whole build with it rewrites the golden
runs too. Name the test. Then read the difference in `git diff docs/language` before committing it.

`GrammarTest` (data-collector-dsl) reads the hand-written grammar. It takes the first code block after `## Grammar` in
each document of `docs/language`, an `ebnf` block whose first line is its fence, finds each production (a line that
starts with a lower-case name and `=`), and requires a test method named for each one in camel case (`feature-use` is
`featureUse()`). It also asserts the count of the productions, 53, each name counted once over all documents. A new
production needs its test and the new count.

## The tests

| Test | Module | What it holds |
|---|---|---|
| `LexerTest` | dsl | each lexical rule, and the readings of the grammar the lexer settles |
| `GrammarTest` | dsl | every production with its smallest valid form, each optional part and each alternative; one test per production of the documents |
| `LanguageTest` | dsl | no feature takes a word of the core or of another feature; every word stands in a defined block and says what it means; the parser reads each block by its table; the words `auth`, `crawl` and `journey` take |
| `DiagnosticsTest` | dsl | each file of `src/test/resources/diagnostics` gives the diagnostics of its `.txt`, exact message and place; together they cover every `syntax.*` code but the two limits, and the `spec.*` codes `missing-uses`, `duplicate-feature`, `core-named`, `not-in-uses` and `unknown-version`; `VersionsTest` holds `spec.later-word`, and `ConnectorGrammarTest` and core's tests `spec.unknown-feature` |
| `RecoveryTest`, `LimitsTest` | dsl | two and three mistakes are each reported once; nesting, the most mistakes, a large text and rubbish |
| `SecretsTest` | dsl, dsl-model | no message shows any part of a string, a raw literal or an expression |
| `CommentsTest` | dsl | walking the tree (`TokenWalk`) gives back every token and comment of each example, and of `comments/every-place.dc` |
| `FormatterTest` | dsl | each example formats to itself; each numbered rule of the layout has a golden pair, `formatting/input/<rule>.dc` and `formatting/output/<rule>.dc`; a text with mistakes is not formatted |
| `LayoutTest` | dsl | the formatted text does not depend on the layout of the input: each example, damaged by a seeded random, formats back to itself |
| `TokensTest`, `StringNamesTest` | dsl | each token of `Tokens` reads back as its text; the names that may be strings |
| `DocumentsTest` | dsl | each example parses with no mistake, and its tree is the golden `syntax/<name>.txt` (`SyntaxDump`) |
| `FeatureDocumentTest` | dsl | the JSON document and the Markdown tables of a feature, member by member |
| `ConnectorGrammarTest` | dsl | one grammar reads a made-up connector with a word of every kind of part, prints it back as written, keeps its comments and recovers from a mistake; a text that does not name it reads as if the language did not have it |
| `DslBoundTest`, `DslModelBoundTest` | dsl, dsl-model | each feature package takes only from `core`, `language`, `syntax` (or the dsl-model's `core` and the root's value types) and the features it builds on; `draft` takes from the root and the API's model alone |
| `DocumentsTest` | dsl-model | each example reads with no diagnostic, and the dump of its model (`SpecificationDump`, data-collector-api) is the golden `model/<name>.txt` |
| `DiagnosticsTest`, `PrintDiagnosticsTest` | dsl-model | each `model.*` and `print.*` code, with its exact message and place, from a file of its own |
| `TextPlacesTest`, `ModelChecksTextTest` | dsl-model | each kind of lookup of `TextPlaces`; every step of each example has a place; every finding of the checks is placed |
| `PrintedDocumentsTest`, `PrintedGoldenTest`, `RandomModelsTest` | dsl-model | each example's model prints and reads back; one model of every kind prints to `printer/every-kind.dc`; 2,000 seeded random models keep the law of the printer |
| `RobustnessTest` | dsl-model | each example damaged 200 times reads to a model or to diagnostics, never both and never neither |
| `PrintNotesTest` | dsl-model | the comments of a `PrintNotes` at every place of every example, the text reading back to the same model |
| `GeneratedGrammarTest` | dsl-model | 200 made-up connectors (20 in the fast tier; seed 1, `-Dgrammar.seed`, `-Dgrammar.case`, `-Dgrammar.cases`), each text of which reads, prints in the formatter's layout and reads back to the same model |
| `SpecificationDraftsTest`, `GeneratedDraftsTest` | dsl-model | golden drafts, and 200 made-up outlines ([Drafts](#drafts)) |
| `LanguageDocumentsTest` | core | the documents of `docs/language` against the tables |

The examples are the 4 specifications of core's `data-collector-core/src/test/specs`, which core's golden runs run,
and the server's `data-collector-server/src/test/resources/page-test.dc`: the tests call them the 5 documents of the
language's design. Each module's tests find the repository root by the Maven wrapper's
`.mvn/wrapper/maven-wrapper.properties`, which only the root has, and read the examples there, so a change that breaks
an example fails the build in each of the three modules. How to run one test class is in [the build](build.md).

## The rules of change

These rules hold for every change to the language. The owner of the language decides a new feature and a new major
of one.

- **Every word has one owner.** No feature takes a word of the core or of another feature as its own, and one thing
  has one way to be said. `Language` refuses a table that breaks this, and `LanguageTest` holds it. A feature may let
  its blocks take a word of a feature it builds on; the word stays its owner's and a text names the owner.
- **A version is a major and a minor.** A minor only adds: new words, new lines, new codes. A text written for
  `api 1.0` reads on a server with `api 1.3`. A major may change or remove, and what it removes is gone, never kept as
  an alias. A server has one version of each feature (`Feature.version`), and reads a text of the same major and the
  same or an earlier minor (`Version.reads`).
- **The documents and the version change with the words.** A change to a feature's words changes its tables, its JSON
  document, the tables and prose of its Markdown document, and its version, in the same pull request.
- **The built-in features stay at their first version until dc's first release.** Until then nothing is published that
  a text could be written against, so `core 1`, `api 1`, `crawl 1`, `journey 1`, `auth 1`, and the query languages
  `jq 1`, `xpath 1`, `regex 1` and `css 1` change in place. Each change still brings its documents in the same pull
  request. From the release on, the version rule holds without exception.
- **No compatibility code.** What a change replaces is removed in the same pull request: no alias, no second word, no
  reading of an old form.
- **A crawl stays a feature of its own.** `crawl` builds on `api` and is never folded into it.

## Adding a word, step by step

The steps follow the path of a word from the table to the run. The `revisit after n days` line of a crawl is the
example: its pull request touched each of the places below.

1. **The table.** Add the `Word` to its feature's table with `WordBuilder`: the block it stands in, its group, its
   section (`order`), what follows it as `Part`s, whether it is required, stands once or excludes another, its
   default, its meaning in one sentence, and its codes. A code the word gives that its feature does not yet define
   gets a `DiagnosticCode` in the feature's codes. A new section of a block changes the `Block`'s `sections`. A word
   that is reserved is first removed from the reserved words.
2. **The syntax tree.** Add a record for the statement in the package of the feature (`io.descoped.dc.dsl.crawl`
   for a crawl), with its `Span`, its `Trivia` and its parts, and permit it in the sealed interface of its kind of
   line (`CrawlLine` for a crawl, in `syntax`). The compiler then shows every switch that must handle it.
3. **The grammar.** In the grammar of the word's owner, add a case to `statement(Word)` and a method that reads what
   follows the word into the record, through `p.statement((sink, first) -> ...)` so the statement keeps its comments.
   Name every token the method expects in its message, as the others do. A new kind of term of a query goes in
   `ApiGrammar.term`.
4. **The formatter.** Add the record to the printing of the feature (`CrawlPrinting`), which writes it as a `Line` of
   words and values. A new rule of the
   layout gets its number in `docs/language/core.md` and a golden pair in `FormatterTest`'s resources.
5. **The tests of data-collector-dsl.** Add the record to `TokenWalk`, which gives back the tokens of each kind of
   node in order, so `CommentsTest` sees it. `SyntaxDump` reads the records' components and needs no change. A new
   production gets its test in `GrammarTest`, and the count of productions changes. A new mistake gets a file in
   `src/test/resources/diagnostics` with its `.txt`. A golden file of a mistake whose message lists the words that may
   stand next changes too, since that list now has the new word.
6. **The model.** When the word says something the model must hold, add it to the record of
   `io.descoped.dc.api.model` (the `Crawl` record has `revisit`), to `SpecificationDump`, and to the model checks of
   data-collector-api where the check belongs there.
7. **The reader and the printer.** Read the new line in its reader (`CrawlReader`), with its place in the text
   and any `model.*` diagnostic, and write it in its writer (`CrawlWriter`). Add the field to `RandomModels` so
   `RandomModelsTest` proves the law with it, to the golden model of `PrintedGoldenTest`, and to the Javadoc of
   `TextPlaces`.
8. **Core.** Compile and run what the word says, with its checks and codes ([the engine](engine.md)), and the tests
   that hold it.
9. **The documents.** Write the rule in the prose of the feature's document in `docs/language`, add the production to
   its `## Grammar` block when the word has one, and run `LanguageDocumentsTest` with `-Dgolden.update=true` to
   write the tables and the JSON document. Read the difference. Update the guides that teach the word
   (`docs/user/`), and add an entry to `CHANGELOG.md` under the unreleased version.
10. **The examples.** When the word changes how an example is read or printed, the golden trees, models and runs of
    the examples change, and the pull request shows each difference and says why.

## Adding a feature

A connector needs no change to the language either: its tables are its grammar. data-collector-dsl-model reads its
function into a `Connector` and prints it back by the same tables (`ConnectorReader`, `ConnectorWriter` in
`io.descoped.dc.dsl.model.connector`).

A feature of a query language, of functions, of signers or of a fetcher is a plug-in. It needs no change to the
language: its provider says its name, version and meaning, `LanguageFeatures` builds its feature, the parser accepts
its name where such a name stands and checks that the `uses` line names it. How to write one is in
[plug-ins](plugins.md). Its name must not be a word of the language (`Language.taken`).

A new domain, a feature with words of its own as `crawl` or `journey`, needs the owner's decision. Then:

1. Write its table, a class `<Name>Feature` in a package of its own, `io.descoped.dc.dsl.<name>` (exported in
   `module-info`, with its `package-info`), with `NAME`, `VERSION` (`Version.of(1)`) and `FEATURE`: its blocks,
   kinds of slot, words, what it builds on and what it takes, and its codes.
2. Add `FEATURE` to `BuiltIn.LANGUAGE`, after the features it builds on. `DslBoundTest` and `DslModelBoundTest` read
   the packages of the features from `BuiltIn.LANGUAGE`, so this puts the new package under them.
3. Write its grammar, a package-private class `<Name>Grammar` in its package that implements `Grammar` with a method
   `statement(Word)`, and install it from the static block of its table class with `Features.install`, and add the
   feature's name to `BuiltIn`'s list of features. A function word of the new feature
   also joins the `function` group of the specification block, which the parser reads.
4. Add the records of the syntax tree for its lines, with the sealed kinds that permit them, its printing, a class
   `<Name>Printing` (package-private) that implements `FeaturePrinting`, installed with the grammar, and the cases of
   `TokenWalk`.
5. Add the model's records in data-collector-api, their readers and writers in data-collector-dsl-model, and the check
   in `ModelFeatures` that the `uses` names the feature when the model has its function.
6. Write its document `docs/language/<name>.md`, with the generated tables its feature has, a `## Grammar` block whose
   productions each have a test in `GrammarTest`, and its place in `docs/language/README.md`. Then
   `-Dgolden.update=true` writes `<name>-1.json`, and `LanguageDocumentsTest` lists the new feature in its expected
   order.
