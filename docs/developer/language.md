---
title: "The language in code"
description: >-
  How the code parses, formats and prints a specification, the language's tables, and how to add a keyword or a
  feature.
order: 8
---

# The language in code

This page describes how the code turns the source text of a [specification](../glossary.md#specification) into a model
and back: the parser and formatter of `data-collector-dsl`, the tables that declare every keyword, and the reader and
printer of `data-collector-dsl-model`. It ends with the steps to add a keyword or a feature. It is for developers who
change the specification language; [the specification language](../language/README.md) defines what each keyword means,
and [Embedding dc](embedding.md) describes how an application calls the reader and printer.

## Purpose

The server and an embedding application receive a specification as source text. Before anything is validated or run, the
source becomes a value: the records of `io.descoped.dc.api.model`, with the root `Specification`. This part does that,
and the reverse:

- **reading**: source text to syntax tree (`SpecificationParser`), and syntax tree to model (`SpecificationReader`),
  with a `TextPlaces` from each part of the model to its location in the source;
- **printing**: model to source text (`SpecificationPrinter`), and source text to source text in the language's one
  layout (`SpecificationFormatter`);
- **describing**: the tables declare every keyword as data. The parser reads them, the server serves them, and the
  documents of `docs/language` are generated from them.

The compile in core checks whether the parts of a model fit together ([The engine](engine.md#the-compile)).
This part reports only what source text cannot express or the model cannot represent.

## Where the code is

Two modules contain it. `data-collector-dsl` (`io.descoped.dc.dsl`) requires only `java.base`, and has no dependency
on the model or the engine. `data-collector-dsl-model` (`io.descoped.dc.dsl.model`) `requires transitive` the API and
the DSL, since its exported API returns the model, the API's `Diagnostic` and `StepAddress`, and the DSL's `Language`.
Both are split by feature, as the language is, and `DslBoundTest` and `DslModelBoundTest` enforce the split.

### data-collector-dsl

It exports every package but `core`:

| Package | Contents |
|---|---|
| root | `SpecificationParser`, `SpecificationFormatter` and their results, and `BuiltIn`, the one class that names every feature. |
| `core` | `Lexer`, `Parser`, `Grammar`, `Grammars`, `Printer`, `Reporter`, and `Features`, where each feature installs its grammar and printing. |
| `language` | The types of the tables (`Feature`, `Word`, `Block`, `Part`, ...), `Language`, `CoreFeature`, the codes, and the writers of the documents. |
| `syntax` | The core's nodes, the sealed kinds that span features, `SyntaxDiagnostic`, `Tokens` and `Line`. |
| `api`, `crawl`, `journey`, `auth` | Each feature's table (`ApiFeature` ...), its grammar, its printing and the syntax records of its keywords. |
| `connector` | `Connectors`: the one grammar and printing of every connector. |

The classes a change most often modifies:

| Class | What it does |
|---|---|
| `BuiltIn` | `BuiltIn.LANGUAGE`, the core and the four domains, with the grammar and printing of each. |
| `Parser` | Recursive descent; parses the core's keywords and passes every other line to the grammar of its keyword's owner. |
| `ApiGrammar` ... | The grammar of a domain: what follows each of its keywords. Package-private but `ApiGrammar`. |
| `Reporter` | Collects the diagnostics of a parse: at most 100, each showing at most 40 characters of the text. |
| `Language` | The features the parser reads, indexed by where each keyword is allowed; enforces one owner per keyword. |
| `FeatureDocument` | A feature as its JSON document. |
| `FeatureTables` | A feature as the tables of its Markdown document. |
| `TextMateGrammar` | The features as the TextMate grammar that highlights a specification. |

### data-collector-dsl-model

It exports `io.descoped.dc.dsl.model` and `io.descoped.dc.dsl.model.draft`:

| Package | Contents |
|---|---|
| root | `SpecificationReader`, `SpecificationPrinter`, `TextPlaces`, `PrintNotes`, `ProvidedFeatures`, the codes `ModelCodes` and `PrintCodes`, and the dispatch to each feature. |
| `core` | `Reading`, `Printing`, and the reading and writing of values, which every feature shares. |
| `api`, `crawl`, `journey`, `auth` | One reader and one writer for each production of the feature. |
| `connector` | `ConnectorReader`, `ConnectorWriter`, and `ConnectorTables`, a connector's keywords as language tables. |
| `draft` | `SpecificationDrafts`: a model from the outline of an API document ([Drafts](#drafts)). |

Two core classes belong to the language too: `LanguageFeatures` (`io.descoped.dc.core.language`), the features a
server has ([The features of a server](#the-features-of-a-server)), and `ModelFeatures`
(`io.descoped.dc.core.compile`), the compile's validation of a model's `uses` line.

## From source text to model

Data flows one way to the model and the other way back to text. Both directions use the tables.

```mermaid
flowchart LR
    accTitle: From source text to model and back
    accDescr: The lexer and parser of data-collector-dsl parse the source text into a syntax tree using the tables; the reader of data-collector-dsl-model builds the model, which core compiles; the printer builds a tree from a model, and the formatter prints it as text. The documents are written from the tables.
    text[["specification source text"]]
    subgraph dsl["data-collector-dsl"]
        direction TB
        lexer["Lexer"]
        parser["Parser<br/>and the grammars"]
        tree["syntax tree"]
        tables[("the tables<br/>BuiltIn.LANGUAGE")]
        printer["SpecificationFormatter"]
        lexer --> parser
        tables -.-> parser
        parser --> tree
        tree --> printer
    end
    subgraph model["data-collector-dsl-model"]
        direction TB
        reader["SpecificationReader"]
        writer["SpecificationPrinter"]
    end
    spec[("the model<br/>Specification")]
    core["core<br/>the compile"]
    docs[["docs/language"]]
    text --> lexer
    tree --> reader
    reader --> spec
    spec --> core
    spec --> writer
    writer -->|"a syntax tree"| printer
    printer --> text
    tables -.-> docs
```

1. `SpecificationParser.parse(file, text)` returns a `ParseResult`: the tree, as much of it as could be parsed, and the
   errors in source order.
2. `SpecificationReader.read(file, text)` parses the source. On an error it stops and returns the errors as
   `Diagnostic`s. Otherwise it turns the tree into the model and reports what the model cannot represent.
3. The model goes to core. The compile calls `ModelFeatures.check` first, then its other checks. The server maps each
   diagnostic to its source location with the `TextPlaces`.
4. `SpecificationPrinter.print(model)` builds a syntax tree from the model and passes it to the formatter.

## The lexer

`Lexer` is modal: the outer language, a string, a placeholder inside a string, and a raw literal each have a scanning
method. It reads one token each time the parser requests one, so the input is scanned once, in time linear in its
length. A `Token` has its kind, its offsets, line and column, its text as written, and whether the lexer reported an
error in it. A number, a duration, a string or a raw literal token contains its leaf node of the tree.

The lexer attaches to each token the trivia around it: the comments on their own lines and the blank lines before it,
and the trailing comment on its line. No token spans a line end: a string not closed on its line is reported at its
start and ends at the line end, so the next line is lexed normally. The lexical rules are in
[the core of the language](../language/core.md#lexical-rules).

## The parser

`Parser` is recursive descent over the tokens, with one token of look-ahead and a second where it needs one. It receives
the `Language` it parses, and puts the grammar of each feature in a map keyed by the feature's name, beside its own
method for the core's keywords:

```java
grammars.put(CoreFeature.NAME, this::coreStatement);
grammars.putAll(features.of(this));
```

Keywords are contextual: a word is a keyword only where the grammar expects it. Every keyword can also be a name:
`store file`, `header accept`, a function named `items`.

### Keyword lines in blocks and the tables

Every line of a block starts with a keyword that is allowed in that block. `Parser.wordLines` parses the lines of a
block up to its `}`. For each line it:

1. looks up the keyword in that block; a keyword that is not allowed there is `syntax.expected`, and the message lists
   the keywords expected next;
2. checks that the `uses` line names the feature that owns the keyword
   ([Conformance](#conformance-to-the-uses-line));
3. checks the line against the lines before it: a keyword of an earlier section is `syntax.out-of-order`, a second line
   of a keyword that may appear once is `syntax.repeated`, and a keyword together with one it excludes is
   `syntax.excluded`;
4. passes the line to the grammar of the keyword's owner, which parses the statement. A grammar that `takes` the keyword
   parses it instead: `auth`'s grammar parses the method keywords of a login by requests, which are `api`'s.

At the block's `}`, `syntax.missing` is reported for each required keyword that is absent. So no grammar class encodes
the order of sections, which keywords appear once, which exclude each other or which are required. These are fields of
`Word` and `Block` in the tables.

A grammar parses what follows its keyword with the parser's helpers. `CrawlGrammar` parses `revisit after n days`:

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

A block that a statement opens is parsed with `p.wordLines` again. A keyword that a feature takes into its own block
keeps its owner, so its line goes to the owner's grammar: `ApiGrammar` parses the `fetch with` line of a crawl.

### Conformance to the uses line

The parser reads the `uses` line once, as the first line of the specification. `Parser.conform` reports
`spec.not-in-uses` when a specification uses a feature the line does not name: a keyword of a block, a keyword or
language of a query, the provider of a call, a signer or a fetcher. Each feature is reported once, at its first use.
Without a `uses` line, `spec.missing-uses` is reported once.

The parser also reports a feature named twice (`spec.duplicate-feature`), the core named (`spec.core-named`), a domain
or connector in a version the language does not support (`spec.unknown-version`), and a keyword of a later minor version
than the line names (`spec.later-word`). The compile checks whether the server has a feature of another kind
([The features of a server](#the-features-of-a-server)).

### Connectors

A connector (`Feature.Kind.CONNECTOR`) is a feature whose keywords the parser reads from its tables: `ConnectorGrammar`
follows the parts of each keyword, so a plug-in provides keywords as data and no parsing code. Its function keyword
comes first, then a `name` slot and the connector's first block. A slot is parsed by its kind (`name`, `data-name`,
`string`, `number`, `duration`, `value`, and `login`, the name of a login of `auth`) and kept as written, so the
printing reproduces the line. An option is parsed when the next token is its first keyword or sign; a choice takes the
alternative whose first keyword is the next word.

A connector changes nothing in a specification that does not name it: until the `uses` line names it, its name is not a
function keyword. A connector's other keywords are allowed only in its blocks, so a connector may define `get` or `if`
as its own keyword. [Writing a plug-in](plugins.md#a-connector) describes how to write a connector.

### Error recovery and limits

`SpecificationParser.parse` never throws for any input. Empty input, input of only comments, binary garbage or a
very long line yields diagnostics and a tree.

- A statement that fails is reported once, and the parser skips to the next word that starts a line of the block, or
  to its `}`.
- A function keyword first on its line closes the open blocks, and a missing `}` is reported there.
- An error directly after a broken token is not reported, and only one error is reported at one offset.
- Items and each blocks nest at most 64 deep (`syntax.too-deep`). After 100 errors, `syntax.too-many-mistakes` ends
  the parse.
- A word reserved for a later version (`delay`, `backoff`, `if`, `else`, `poll`, `fragment`, `use`) where a statement
  is expected is `syntax.not-yet-supported`.

A message never shows the content of a string or a raw literal, since a specification may contain a secret there. It
shows a word, a name, a number or a sign, at most 40 characters of it, with control characters as their code.

### Errors

A `SyntaxDiagnostic` is a code, the file the caller named, a `Span` and a message. Every one is an error. Its
`toString()` is `file:line:column code: message`. The unformatted Acme specification of
[the next section](#the-formatter-and-tokens), with `uses api 1` as its `uses` line, yields the first of these. The
same specification with a second line ` start page = 2` after `start page = 1` yields the second:

```text
acme-orders.dc:6:7 spec.not-in-uses: a query in jq is a query of the feature jq, which the uses line does not name: a specification names every feature it uses there, such as uses jq 1
acme-orders.dc:6:2 syntax.repeated: a second 'start' in the feed 'orders', which has one at most; the first is at 5:38
```

`SyntaxCodes` defines the `syntax.*` codes as constants, and `SpecCodes` the `spec.*` codes.
[The core's document](../language/core.md#codes) gives the meaning of each.

## The syntax tree

The tree is plain data: sealed interfaces and records, one kind for each production that carries meaning. The core's
nodes are in `io.descoped.dc.dsl.syntax`, and the records of a feature's keywords in the feature's package
(`io.descoped.dc.dsl.crawl.Revisit`). The root is `SpecificationFile`. Every node an author writes on its own line is a
`Statement`, and each of its kinds is sealed in turn: `CrawlLine` permits `FetchWith`, `Within`, `Revisit` and the
other lines of a crawl. A switch over a sealed kind has no default, so a new kind of line is a compile error everywhere
the tree is walked, until each switch handles it.

A value keeps what the author wrote and provides its cooked form too. A `StringLiteral` has its text as written, with
quotes and escapes, and its parts, `TextPart` and `Placeholder`. A `Name` records whether it was written as a string.

### Comments and blank lines

The tree keeps every comment and the blank lines between statements, so formatting preserves them. Only the layout
inside a statement is lost.

- Each `Statement` has `Trivia`: `leading` (the comments and blank lines before it), `inner` (the comments between
  its own tokens) and `lineEnd` (the comment after its last token).
- Each block has a `close`: the comments and blank lines before its `}`.
- `SpecificationFile.end` contains those after the specification.

A comment belongs to the innermost statement whose tokens surround it.

## The formatter and Tokens

`SpecificationFormatter.format(file, text)` parses the source and, when there is no error, pretty-prints the tree with
`Printer`, which asks each feature's printing to print its statements. Source with an error is never formatted. The
formatter has no options and no line width: the layout depends only on the tokens, the comments and where the author
left blank lines. [The core of the language](../language/core.md#formatting) lists its numbered rules.

The formatter turns this text:

```text
specification AcmeOrders "Collect the orders of the Acme API" {
uses api 1, jq 1
topic "acme-orders" source "https://api.example.com" { header accept = "application/json" }
// the orders, page by page
feed orders "/orders?page=${page}" { start page = 1
items jq '.orders[]' key jq '.id' { store order }
    next page = jq '.nextPage' } }
```

into:

```dc
specification AcmeOrders "Collect the orders of the Acme API" {
  uses api 1, jq 1
  topic "acme-orders"
  source "https://api.example.com" {
    header accept = "application/json"
  }

  // the orders, page by page
  feed orders "/orders?page=${page}" {
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = jq '.nextPage'
  }
}
```

`Tokens` is for a tree built to be printed, as the printer of data-collector-dsl-model builds one. `string(text)`,
`template(text)`, `raw(query)` and `name(text)` return the leaf node for a string. Each writes the token, lexes it
again, and returns it only when the round trip gives exactly the same string. For a string no token can represent they
return nothing: `Tokens.raw("a\nb")` is empty, and `Tokens.template("/x/${id}")` is the string `"/x/${id}"`.

## The tables of the language

Every keyword of the language is declared as data. The types of the tables are in `io.descoped.dc.dsl.language`, and
each built-in feature is one class with a constant `FEATURE`: `CoreFeature`, `ApiFeature`, `CrawlFeature`,
`JourneyFeature` and `AuthFeature`. The module depends only on the JDK, so a table names core's codes as strings
(`"crawl.not-a-prefix"`), and a test checks that each is defined.

### Feature, Word, Block and Part

The tables consist of these records:

```mermaid
classDiagram
    accTitle: The records of the tables
    accDescr: A Language has Features. A Feature has Blocks, Words (keywords), the Taken keywords of features it builds on, and kinds of slot, options, functions and signers. A Word follows a list of Parts.
    class Language {
        +features() List~Feature~
        +word(in, word) Word
        +owner(Word) Feature
        +block(name) Block
        +reserved() Set~String~
    }
    class Feature {
        name
        version : Version
        kind : Kind
        buildsOn : List~String~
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
        meaning
        since
    }
    class Block {
        name
        sections
        atLeastOne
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
    Taken --> Word
    Word "1" --> "*" Part : follows
```

- A **`Feature`** has a name, a `Version` and a `Kind`: `CORE`, `DOMAIN` (`api`, `crawl`, `journey`, `auth`),
  `QUERY_LANGUAGE`, `FUNCTIONS`, `SIGNERS`, `FETCHER` or `CONNECTOR`. It has its blocks, kinds of slot, keywords, the
  keywords it takes, its reserved words and its codes. `Feature.queryLanguage`, `functions`, `signers`, `fetcher` and
  `connector` build a provider's feature.
- A **`Word`** is a keyword at the location where it is allowed. `in` is the block it starts a line of, or `query` or
  `value`. `order` is its section in its block, `follows` its `Part`s, and `required`, `repeats` and `excludes` the
  rules the parser enforces. `since` is the minor version of its feature that introduced it. The tables build instances
  with `WordBuilder`.
- A **`Block`** is the lines between a `{` and its `}`. `sections` names the sections of its lines in order, and
  `atLeastOne` the group of which it requires one.
- A **`Part`** is one part of what follows a keyword: a `Keyword`, a `Sign`, a `Slot`, an `Option`, a `Choice`, a
  `Repeat`, or the block the statement `Opens`. The parser reads the parts only for a connector. For the other
  features a grammar class parses what follows a keyword, and the parts describe it for an editor.

### Building on another feature

A feature may build on others (`Feature.buildsOn`): `crawl` and `journey` build on `api`, and `auth` on all three. A
feature may add lines to the blocks of a feature it builds on, as `auth` adds its `auth` line to `api`'s request.
Its own blocks may take named keywords of that feature, each a `Feature.Taken`:

- `crawl` takes `api`'s `fetch` into the block of a crawl;
- `journey` takes `api`'s `fetch`, the methods, `restart` and the steps into a journey, and the request lines and
  `next` into a journey's request;
- `auth` takes `api`'s methods, `header`, the request lines and `next` into a login by requests.

A taken keyword keeps its owner. `Language.owner(word)` returns the owner at the location where the keyword appears, so
its line goes to the owner's grammar, and a specification that writes it names the owner on its `uses` line. The JSON
document of the taking feature lists the keyword under `takes`.

### What Language checks

`new Language(features)` indexes every keyword by its block, and rejects tables that break a rule of the language with
an `IllegalArgumentException`:

- two features with one name, or two that define one block;
- a keyword that is another feature's keyword, or a reserved word, or a feature's name used as another feature's
  keyword;
- a keyword in a block no feature defines, or in a block of a feature that its own feature does not build on;
- a feature that builds on a missing one, or takes a keyword its owner does not have;
- a keyword that appears twice in one block;
- a connector that breaks a connector rule (`Language.connector`), including these: it builds on `api`, its first
  block is its function's, its other keywords are in its own blocks, each slot has a name unique in its keyword, a
  `login` slot needs `auth`, and its codes are `<name>.<words>`.

A connector's own keywords are scoped to its blocks, so they may be another feature's keywords, and two connectors may
share one. `BuiltIn.LANGUAGE` is created when the class loads, so a broken table fails every test of the module at once.

## The features of a server

The parser knows the built-in features. A server also has a feature for each installed provider of a query language,
functions, signers, a fetcher or a connector. `LanguageFeatures` (core) combines them:

- `installed()` returns the features in a fixed order: the built-in ones, then each kind of provider sorted by name. It
  builds each provider's feature from the provider's own metadata, with the codes core assigns for that kind.
- `check(...)` runs the same checks for providers that are not installed. The server runs it on a plug-in's
  providers before it installs the plug-in.
- `installedWith(connectors)` returns the language with more connectors, so a connector's tests see each conflict the
  server would refuse.
- `reading(name, asked)` returns the feature when the server's version supports the requested one: the same major, and
  the same or a later minor.
- `language()` is the one `Language` of every feature, which the server, the embedding example and the test kit parse
  a specification in (`SpecificationCheck.language()`).

`ModelFeatures.check(model, features)` is the first check of the compile, so it also covers a model built in code. It
reports `spec.unknown-feature`, `spec.unknown-version`, `spec.core-named`, and `spec.not-in-uses` when the `uses` does
not name a domain or connector the model uses. A model that fails here is not checked further.
[The REST API](../user/rest-api.md) describes the documents the server serves at `GET /language`.

## Parsing source text into the model

`SpecificationReader.read(file, text)` parses the source first. When the parser reports an error, the reading stops,
and each `SyntaxDiagnostic` becomes an API `Diagnostic` with the same code, message and location. Otherwise one
`Reading` is created, and the readers turn the tree into the records of the model, one reading for each production. The
start function is the first function in the source text.

A reader that finds what the model cannot represent reports it with a code of `ModelCodes`, and continues with a value
the model accepts, so it finds later errors too. The model is then not returned. The formatted Acme specification, with
the two lines `var a = jq '.a'` and `var a = jq '.b'` before its `store`, yields:

```text
ERROR model.duplicate-item-variable (specification) [346-347] at acme-orders.dc:13:11: the item variable 'a' is written twice; the first is at 12:11
```

The reader checks each function on its own. The compile checks whether the functions fit together, such as a `store`
outside `items`. A `ReadResult` has a model with its `TextPlaces`, or diagnostics, never both and never neither.

### Source locations

While it reads, each reader calls `Reading.put(key, span)` for what it read, and `TextPlaces` is the result. The parts
of the specification are found by kind (`topic()`, `parameter(name)`, `login(id)`, ...), a function by `function(id)`,
and any other part by the `StepAddress` that a diagnostic of the compile names, with `find(address)`. The Javadoc of
`TextPlaces` lists the address of every part.

When a reader handles a new field, it records its location under the address the compile will name.
`ModelChecksTextTest` verifies that every finding of the checks on a faulty specification has a location, at the keyword
of the faulty step.

## Printing a model

`SpecificationPrinter.print(model)` is the inverse of the reader. The writers build a syntax tree, one writing for each
reading, with leaf nodes from `Tokens`. Each writer reports to `Printing.uses` which features it writes, and the `uses`
line is built last. The tree goes to the formatter, so a printed specification is in the one layout.

`print(model, language, notes)` prints comments too: `PrintNotes` contains comment lines by their location (the topic, a
parameter, a login, a `StepAddress`), and each writer requests the lines for its statement from
`Printing.trivia(place)`. A line with a line break is `print.note-line`, and a location the model does not have is
`print.note-place`.

What the model contains that source text cannot express is a diagnostic with a code of `PrintCodes`, and no output is
produced. The printer preserves one round-trip property, which `RandomModelsTest` verifies: for every model `m` that
prints, `SpecificationReader.read(file, print(m).text())` has no diagnostic and returns a model equal to `m`. The one
exception is the order of the functions, since the start function is printed first.

### Drafts

`io.descoped.dc.dsl.model.draft` creates a model from the outline an API document reader returns:
`SpecificationDrafts.draft(outline, choices)` returns a `Draft`, the model, its notes and its warnings, with `draft.*`
codes. It is a pure function, with no engine and no I/O. What the document leaves open is a note at its location, and
what a person must act on before the draft runs is also a warning. It depends only on the root package and the API's
model (`DslModelBoundTest`).

The readers that produce the outline are plug-ins ([Writing a plug-in](plugins.md#an-api-document-reader)), and the
image's `draft` command runs one, drafts, prints and checks the draft ([Drafting](../user/drafts.md)).
`SpecificationDraftsTest` has golden drafts, and `GeneratedDraftsTest` drafts generated outlines, each of which must
print, read back to its model, pass validation and yield the warnings its outline implies.

## The codes

A code is a short, stable string, a family and a name. Each family has one class that defines its codes:

| Family | Defined in | Reported by |
|---|---|---|
| `syntax.*` | `SyntaxCodes` (dsl) | the lexer and the parser |
| `spec.*` | `SpecCodes` (dsl) | the parser, and `ModelFeatures` in core |
| `model.*` | `ModelCodes` (dsl-model) | `SpecificationReader` |
| `print.*` | `PrintCodes` (dsl-model) | `SpecificationPrinter` |
| `draft.*` | `DraftCodes` (dsl-model) | `SpecificationDrafts`, as warnings |
| `check.*`, `auth.*`, `limits.*` | `ModelCheckCodes`, `AuthCodes` (api) | `ModelChecks`, and some `auth.*` by the reader |
| core's families | data-collector-core | the compile ([The engine](engine.md#the-compile)) |
| `<name>.*` | a connector's words | the connector's own check, which the compile calls |

Each code a feature can report is in its table with its meaning, and each keyword lists its related codes. The
documents of `docs/language` print both.

## The documents written from the tables

The documents that tools and authors read are generated from the same tables the parser reads, never written manually.

- **`FeatureDocument.json(feature)`** writes a feature as the JSON document tools read, such as `api-1.json`: what an
  editor needs to complete the next keyword, show what a keyword means and validate a specification as it is typed. Its
  format is the JSON Schema `docs/language/feature.schema.json`. The server serves the same documents.
- **`FeatureTables.section(section, feature, language)`** writes a feature's table in Markdown. In a document, a
  table is between `<!-- generated NAME -->` and `<!-- end generated NAME -->`, and the prose around it is written
  manually. `FeatureTables.fill` regenerates every table of a document and keeps the prose around them;
  `FeatureTables.skeleton` is a new document with every table in place, for a plug-in's new feature.
- **`TextMateGrammar.json(features)`** writes `docs/language/dc.tmLanguage.json`, with which the site and the VS Code
  extension highlight a specification (a Markdown code block named `dc` or `dcl`). It matches lines by patterns, so a
  keyword is highlighted by where it appears.
- **`TextMateGrammar.injection(feature)`** writes the grammar of a plug-in's feature, `<name>.tmLanguage.json`,
  injected into `source.dc`.
- **`ProvidedFeatures`** (dsl-model) creates the feature of a provider of the plug-in API. Core uses it to create the
  features of the providers it installs, and a plug-in's tests use it, through the test kit, to write the documents of
  its feature.

`LanguageDocumentsTest` (core) checks the documents of every feature of dc itself against the tables: `core`, `api`,
`crawl`, `journey`, `auth`, `jq`, `regex` and `xpath`. It checks that each JSON document is what `FeatureDocument`
writes and conforms to the schema, that no other JSON file is left in `docs/language`, that the TextMate grammar is what
`TextMateGrammar` writes, that each Markdown document has every table its feature has and no other, and that every
name a table uses is defined. A plug-in's feature is documented in its own module, verified by the test kit's
`FeatureDocuments` ([Writing a plug-in](plugins.md#a-plug-in-features-documents)).

The documents are golden files. With `-Dgolden.update=true` the test writes them instead of comparing, and a file
that does not exist is written and fails the test once, so a new document is read before it is committed:

```sh
./mvnw test -pl data-collector-core -am -Dtest=LanguageDocumentsTest \
    -Dsurefire.failIfNoSpecifiedTests=false -Dgolden.update=true
```

Every golden test reads that property, so name the test. Then read the difference in `git diff docs/language`.

`GrammarTest` (dsl) reads the hand-written grammar: the first `ebnf` block after `## Grammar` in each document of
`docs/language`. It requires a test method named for each production in camel case (`feature-use` is
`featureUse()`), and asserts the count of productions, 53. A new production needs its test and the new count.

The test kit's `FeatureDocuments.assertPage` enforces the structure of every feature document: after its opening,
`## An example`, with a whole `dc` specification, and then `## Grammar`. The grammar of a query language, a fetcher or a
connector is one production for each keyword: each keyword, and each keyword of another feature it takes, is one
alternative of it, token for token as the "Written" column of its generated table writes it, and no alternative that
starts with a keyword is missing from the table. A change to a keyword in the tables therefore changes the grammar in
the same pull request. `LanguageDocumentsTest` (core) checks dc's own documents with it, and every plug-in's
`FeatureDocuments.assertWritten` checks the plug-in's documents, in its own build.

## The tests

The language is tested from its examples: core's four generated specifications in `data-collector-core/src/test/specs`
and the server's `page-test.dc`. Each module finds the repository root by `.mvn/wrapper/maven-wrapper.properties`
and reads them there, so a change that breaks an example fails the build in each module.

The tests of data-collector-dsl:

| Test | What it verifies |
|---|---|
| `LexerTest`, `GrammarTest` | Each lexical rule; every production with its smallest valid form and each alternative. |
| `LanguageTest` | One owner per keyword; every keyword is in a defined block; the parser reads each block by its table. |
| `DiagnosticsTest` | Each file of `src/test/resources/diagnostics` yields the diagnostics of its `.txt`, message and location. |
| `RecoveryTest`, `LimitsTest` | Two and three errors reported once each; nesting, the maximum number of errors, a large text. |
| `SecretsTest` | No message shows a part of a string or a raw literal. |
| `CommentsTest` | A walk of the tree returns every token and comment of each example. |
| `FormatterTest` | Each example formats to itself, and each numbered rule of the layout has a golden pair. |
| `LayoutTest` | Each example, damaged with a seeded random generator, formats back to itself. |
| `DocumentsTest` | Each example's syntax tree is its golden `syntax/<name>.txt`. |
| `ConnectorGrammarTest` | A fictional connector with every kind of part parses, prints back and recovers. |
| `DslBoundTest` | Each feature package depends only on what it may. |

The tests of data-collector-dsl-model:

| Test | What it verifies |
|---|---|
| `DocumentsTest` | Each example reads, and its model is its golden `model/<name>.txt`. |
| `DiagnosticsTest` | Each `model.*` code, with its message and location. |
| `PrintDiagnosticsTest` | Each `print.*` code, with its message. |
| `TextPlacesTest` | Every step of each example has a location. |
| `ModelChecksTextTest` | Every finding of the checks on a faulty specification has a location. |
| `RandomModelsTest` | Seeded random models preserve the printer's round-trip property. |
| `RobustnessTest` | A damaged example yields a model or diagnostics, never both and never neither. |
| `PrintNotesTest` | With comments at every location of every example, the source reads back to the same model. |
| `GeneratedGrammarTest` | Generated connectors whose texts parse, print and read back to the same model. |
| `SpecificationDraftsTest` | Golden drafts; `GeneratedDraftsTest` generated outlines. |
| `DslModelBoundTest` | Each feature package depends only on what it may. |

[The build](build.md#test-tiers) lists the counts of the generated suites, and describes how to run one case again.

## Rules for changing the language

[Invariants](architecture.md#invariants) lists the rules every change keeps. These are specific to the language. The
owner decides a new feature and a new major version of one.

- **Every keyword has one owner.** No feature takes a keyword of the core or of another feature as its own, and one
  thing has one way to be expressed. A feature may let its blocks take a keyword of a feature it builds on; the keyword
  stays its owner's. `Language` rejects tables that break this.
- **A version is a major and a minor.** A minor only adds keywords, lines and codes, so a specification written for
  `api 1.0` parses on a server with `api 1.3`. A major may change or remove, and what it removes is gone, never kept as
  an alias.
- **The documents and the version change with the keywords,** in the same pull request.
- **The built-in features stay at their first version until dc's first release,** and change in place. Each change
  still includes its documents in the same pull request.
- **A crawl stays its own feature.** `crawl` builds on `api` and is never folded into it.

## Adding a keyword, step by step

The steps follow a keyword from the table to the run. The `revisit after n days` line of a crawl is the example: its
pull request changed each of these places.

1. **The table.** Add the `Word` to its feature's table with `WordBuilder`: its block, its section, its `Part`s, whether
   it is required, appears once or excludes another, its meaning in one sentence, and its codes. A new code gets a
   `DiagnosticCode` in the feature's codes.
2. **The syntax tree.** Add a record for the statement in the feature's package, with its `Span`, `Trivia` and parts,
   and permit it in the sealed interface of its kind of line (`CrawlLine`). The compiler then shows every switch that
   must handle it.
3. **The grammar.** In the grammar of the keyword's owner, add a case to `statement(Word)` and a method that parses what
   follows the keyword through `p.statement((sink, first) -> ...)`, so the statement keeps its comments.
4. **The formatter.** Add the record to the feature's printing (`CrawlPrinting`). A new rule of the layout gets its
   number in `docs/language/core.md` and a golden pair in `FormatterTest`'s resources.
5. **The tests of data-collector-dsl.** Add the record to `TokenWalk`, so `CommentsTest` sees it. A new production
   gets its test in `GrammarTest` and a new count. A new error gets a file in `src/test/resources/diagnostics`.
6. **The model.** When the keyword declares something the model must represent, add it to the record of
   `io.descoped.dc.api.model` (the `Crawl` record has `revisit`), to `SpecificationDump`, and to the model checks
   where the check belongs there.
7. **The reader and the printer.** Read the line in its reader (`CrawlReader`), with its source location, and write
   it in its writer (`CrawlWriter`). Add the field to `RandomModels`, to the golden model of `PrintedGoldenTest`, and
   to the Javadoc of `TextPlaces`.
8. **Core.** Compile and run what the keyword declares, with its checks and codes ([The engine](engine.md)).
9. **The documents.** Write the rule in the prose of the feature's document, add the production to its
   `## Grammar` block, and run `LanguageDocumentsTest` with `-Dgolden.update=true`. Update the guides that teach the
   keyword, and add an entry to `CHANGELOG.md`.
10. **The examples.** When the keyword changes how an example reads or prints, the pull request shows each changed
    golden tree, model and run, and says why.

## Adding a feature

A connector and a feature of a query language, functions, signers or a fetcher are plug-ins, and need no change to
the language: a connector's tables are its grammar, and the other providers declare their name, version and meaning,
from which `LanguageFeatures` builds the feature. Their names must not be keywords of the language (`Language.taken`).
[Writing a plug-in](plugins.md) describes how to write one.

A new domain, with its own keywords as `crawl` or `journey`, needs the owner's decision. Then:

1. Write its table, a class `<Name>Feature` in its own package, `io.descoped.dc.dsl.<name>`, exported with its
   `package-info`, with `NAME`, `VERSION` (`Version.of(1)`) and `FEATURE`.
2. Add `FEATURE` to `BuiltIn.LANGUAGE`, after the features it builds on. The bound tests read the packages of the
   features from there.
3. Write its grammar, a package-private `<Name>Grammar` that implements `Grammar`, install it from its table class
   with `Features.install`, and add the feature's name to `BuiltIn`'s list.
4. Add the records of its lines, its printing (`<Name>Printing`, installed with the grammar), and the cases of
   `TokenWalk`.
5. Add the model's records in data-collector-api, their readers and writers in data-collector-dsl-model, and the check
   in `ModelFeatures` that the `uses` names the feature.
6. Write its document `docs/language/<name>.md` with its generated tables and its `## Grammar` block, and add it to
   `docs/language/README.md`. Then `-Dgolden.update=true` writes `<name>-1.json`.
