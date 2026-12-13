---
title: "The language in code"
description: "How the code reads, formats and prints a specification, the tables of the language, and how a word or a feature is added."
order: 8
---

# The language in code

This page explains how the code turns the text of a [specification](../glossary.md#specification) into a model and
back: the parser and formatter of `data-collector-dsl`, the tables that declare every word, and the reader and
printer of `data-collector-dsl-model`. It ends with the steps to add a word or a feature. It is for developers who
change the specification language; what each word means is in [the specification language](../language/README.md),
and how an application calls the reader and printer is in [Embedding dc](embedding.md).

## What this part is for

The server and an embedding application get a specification as text. Before anything is checked or run, the text
becomes a value: the records of `io.descoped.dc.api.model`, with the root `Specification`. This part does that, and
the way back:

- **reading**: text to syntax tree (`SpecificationParser`), and syntax tree to model (`SpecificationReader`), with a
  `TextPlaces` from each part of the model to its place in the text;
- **printing**: model to text (`SpecificationPrinter`), and a text to the same text in the language's one layout
  (`SpecificationFormatter`);
- **describing**: the tables declare every word as data. The parser reads them, the server serves them, and the
  documents of `docs/language` are written from them.

Whether the parts of a model fit together is the compile's question, in core ([The engine](engine.md#the-compile)).
This part reports only what the text cannot say or the model cannot hold.

## Where the code is

Two modules hold it. `data-collector-dsl` (`io.descoped.dc.dsl`) requires nothing but `java.base`, and knows nothing
of the model or the engine. `data-collector-dsl-model` (`io.descoped.dc.dsl.model`) `requires transitive` the API and
the DSL, since it gives out the model, `Diagnostic` and `StepAddress` of the API and the `Language` of the DSL. Both
are split by feature, as the language is, and `DslBoundTest` and `DslModelBoundTest` hold the split.

### data-collector-dsl

It exports every package but `core`:

| Package | What it holds |
|---|---|
| root | `SpecificationParser`, `SpecificationFormatter` and their results, and `BuiltIn`, the one class that names every feature. |
| `core` | `Lexer`, `Parser`, `Grammar`, `Grammars`, `Printer`, `Reporter`, and `Features`, where each feature installs its grammar and printing. |
| `language` | The types the tables are made of (`Feature`, `Word`, `Block`, `Part`, ...), `Language`, `CoreFeature`, the codes, and the writers of the documents. |
| `syntax` | The nodes of the core, the sealed kinds that span features, `SyntaxDiagnostic`, `Tokens` and `Line`. |
| `api`, `crawl`, `journey`, `auth` | Each feature's table (`ApiFeature` ...), its grammar, its printing and the records of its words. |
| `connector` | `Connectors`: the one grammar and printing of every connector. |

The classes a change most often touches:

| Class | What it does |
|---|---|
| `BuiltIn` | `BuiltIn.LANGUAGE`, the core and the four domains, with the grammar and printing of each. |
| `Parser` | Recursive descent; reads the core's words and gives every other line to the grammar of its word's owner. |
| `ApiGrammar` ... | The grammar of a domain: what follows each of its words. Package-private but `ApiGrammar`. |
| `Reporter` | Collects a parse's diagnostics: at most 100, each showing at most 40 characters of the text. |
| `Language` | The features the parser reads, indexed by where each word stands; checks one owner per word. |
| `FeatureDocument` | A feature as its JSON document. |
| `FeatureTables` | A feature as the tables of its Markdown document. |
| `TextMateGrammar` | The features as the TextMate grammar that colours a text. |

### data-collector-dsl-model

It exports `io.descoped.dc.dsl.model` and `io.descoped.dc.dsl.model.draft`:

| Package | What it holds |
|---|---|
| root | `SpecificationReader`, `SpecificationPrinter`, `TextPlaces`, `PrintNotes`, `ProvidedFeatures`, the codes `ModelCodes` and `PrintCodes`, and the dispatch to each feature. |
| `core` | `Reading`, `Printing`, and the reading and writing of values, which every feature shares. |
| `api`, `crawl`, `journey`, `auth` | One reader and one writer for each production of the feature. |
| `connector` | `ConnectorReader`, `ConnectorWriter`, and `ConnectorTables`, a connector's words as tables of the language. |
| `draft` | `SpecificationDrafts`: a model from the outline of an API document ([Drafts](#drafts)). |

Two classes of core belong to the language too: `LanguageFeatures` (`io.descoped.dc.core.language`), the features a
server has ([The features of a server](#the-features-of-a-server)), and `ModelFeatures`
(`io.descoped.dc.core.compile`), the compile's check of a model's `uses` line.

## From text to model

The data goes one way to the model and the other way back to text. The tables stand beside both.

```mermaid
flowchart LR
    accTitle: From text to model and back
    accDescr: The lexer and parser of data-collector-dsl read the text into a syntax tree by the tables; the reader of data-collector-dsl-model makes the model, which core compiles; the printer builds a tree from a model, and the formatter prints it as text. The documents are written from the tables.
    text[["text of a specification"]]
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

1. `SpecificationParser.parse(file, text)` gives a `ParseResult`: the tree, as much of it as could be read, and the
   mistakes in the order of the text.
2. `SpecificationReader.read(file, text)` parses the text. On a mistake it stops and gives the mistakes as
   `Diagnostic`s. Otherwise it turns the tree into the model and reports what the model cannot hold.
3. The model goes to core. The compile calls `ModelFeatures.check` first, then its other checks. The server places
   each diagnostic in the text with the `TextPlaces`.
4. `SpecificationPrinter.print(model)` builds a syntax tree from the model and gives it to the formatter.

## The lexer

`Lexer` is modal: the outer language, a string, a placeholder inside a string, and a raw literal each have a scanning
method. It reads one token each time the parser asks, so the text is read once, in time linear in its length. A
`Token` has its kind, its offsets, line and column, its text as written, and whether the lexer reported a mistake in
it. A number, a duration, a string or a raw literal carries the leaf of the tree it is.

The lexer gives each token the trivia around it: the comments on lines of their own and the blank lines before it,
and the comment after it on its line. No token spans a line end: a string not closed on its line is reported at its
start and ends at the line end, so the next line reads as it is. The lexical rules are in
[the core of the language](../language/core.md#lexical-rules).

## The parser

`Parser` is recursive descent over the tokens, with one token of look-ahead and a second where it needs one. It is
given the `Language` it reads, and puts the grammar of each feature in a map by the feature's name, beside its own
method for the core's words:

```java
grammars.put(CoreFeature.NAME, this::coreStatement);
grammars.putAll(features.of(this));
```

A word is a keyword only where the grammar expects it. Every word can also be a name: `store file`, `header accept`, a
function named `items`.

### Blocks of words and the tables

Every line of a block starts with a word that stands in that block. `Parser.wordLines` reads the lines of a block up
to its `}`. For each line it:

1. looks the word up where it stands; a word that does not stand there is `syntax.expected`, and the message lists the
   words that may stand next;
2. checks that the `uses` line names the feature that owns the word ([Conformance](#conformance-to-the-uses-line));
3. checks the line against the lines before it: a word of an earlier section is `syntax.out-of-order`, a second line
   of a word that stands once is `syntax.repeated`, and a word with one it excludes is `syntax.excluded`;
4. gives the line to the grammar of the word's owner, which reads the statement. A grammar that `takes` the word reads
   it instead: `auth`'s grammar reads the method words of a login by requests, which are `api`'s.

At the block's `}`, `syntax.missing` is reported for each required word that is not there. So the order of sections,
what stands once, what excludes what and what is required are never written in a grammar class. They are fields of
`Word` and `Block` in the tables.

A grammar reads what follows its word through the parser's helpers. `CrawlGrammar` reads `revisit after n days`:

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

A block a statement opens is read with `p.wordLines` again. A word that a feature takes into its own block keeps its
owner, so its line goes to the owner's grammar: the `fetch with` line of a crawl is read by `ApiGrammar`.

### Conformance to the uses line

The parser reads the `uses` line once, as the first line of the specification. `Parser.conform` reports
`spec.not-in-uses` when a text uses a feature the line does not name: a word of a block, a word or language of a
query, the provider of a call, a signer or a fetcher. Each feature is reported once, at its first use. Without a
`uses` line, `spec.missing-uses` is reported once.

The parser also reports a feature named twice (`spec.duplicate-feature`), the core named (`spec.core-named`), a domain
or connector in a version the language does not read (`spec.unknown-version`), and a word of a later minor than the
line names (`spec.later-word`). Whether the server has a feature of another kind is the compile's question
([The features of a server](#the-features-of-a-server)).

### Connectors

A connector (`Feature.Kind.CONNECTOR`) is a feature whose words the parser reads by its tables: `ConnectorGrammar`
follows the parts of each word, so a plug-in brings words as data and no code that parses. Its function word comes
first, then a `name` slot and the connector's first block. A slot is read by its kind (`name`, `data-name`, `string`,
`number`, `duration`, `value`, and `login`, the name of a login of `auth`) and kept as written, so the printing gives
the line back. An option is read when the next token is its first keyword or sign; a choice takes the alternative
whose first keyword is the next word.

A connector changes nothing in a text that does not name it: until the `uses` line names it, its name is no function
word. A connector's other words stand in its blocks alone, so a connector may have `get` or `if` as a word of its own.
How a connector is written is in [Writing a plug-in](plugins.md#a-connector).

### Recovery and limits

`SpecificationParser.parse` never throws for anything in the text. A text that is empty, holds only comments, holds
binary rubbish or has a very long line gives diagnostics and a tree.

- A statement that fails is reported once, and the block skips to the next word that starts a line of the block, or
  to its `}`.
- A function word first on its line closes the open blocks, and a missing `}` is reported there.
- A mistake right after a broken token is not reported, and only one mistake is reported at one offset.
- Items and each blocks nest at most 64 deep (`syntax.too-deep`). After 100 mistakes, `syntax.too-many-mistakes` ends
  the parse.
- A word kept for a later version (`delay`, `backoff`, `if`, `else`, `poll`, `fragment`, `use`) where a statement is
  expected is `syntax.not-yet-supported`.

A message never shows the text of a string or a raw literal, since a specification may hold a secret there. A word, a
name, a number or a sign is shown, at most 40 characters of it, with control characters as their code.

### Mistakes

A `SyntaxDiagnostic` is a code, the file the caller named, a `Span` and a message. Every one is a mistake. Its
`toString()` is `file:line:column code: message`. The unformatted Acme text of
[the next section](#the-formatter-and-tokens), with `uses api 1` as its `uses` line, gives the first of these. The
same text with a second line ` start page = 2` after `start page = 1` gives the second:

```text
acme-orders.dc:6:7 spec.not-in-uses: a query in jq is a query of the feature jq, which the uses line does not name: a text names every feature it uses there, such as uses jq 1
acme-orders.dc:6:2 syntax.repeated: a second 'start' in the feed 'orders', which has one at most; the first is at 5:38
```

The `syntax.*` codes are the constants of `SyntaxCodes`, and the `spec.*` codes are in `SpecCodes`. Each has its
meaning in [the core's document](../language/core.md#codes).

## The syntax tree

The tree is plain data: sealed interfaces and records, one kind for each production that carries meaning. The core's
nodes are in `io.descoped.dc.dsl.syntax`, and the records of a feature's words in the feature's package
(`io.descoped.dc.dsl.crawl.Revisit`). The root is `SpecificationFile`. Every node an author writes on a line of its
own is a `Statement`, and each of its kinds is sealed in turn: `CrawlLine` permits `FetchWith`, `Within`, `Revisit`
and the other lines of a crawl. A switch over a sealed kind has no default, so a new kind of line is a compile error
everywhere the tree is walked, until each place handles it.

A value keeps what the author wrote and gives its cooked form too. A `StringLiteral` has its text as written, with
quotes and escapes, and its parts, `TextPart` and `Placeholder`. A `Name` knows whether it was written as a string.

### Comments and blank lines

The tree keeps every comment and the blank lines between statements, so a text prints again with them. Only the
layout inside a statement is lost.

- Each `Statement` has `Trivia`: `leading` (the comments and blank lines before it), `inner` (the comments between
  its own tokens) and `lineEnd` (the comment after its last token).
- Each block has a `close`: the comments and blank lines before its `}`.
- `SpecificationFile.end` holds those after the specification.

A comment belongs to the innermost statement whose tokens surround it.

## The formatter and Tokens

`SpecificationFormatter.format(file, text)` parses the text and, when it has no mistake, prints the tree with
`Printer`, which asks each feature's printing for its statements. A text with a mistake is never formatted. The
formatter has no options and no line width: the layout depends only on the tokens, the comments and where the author
left blank lines. Its numbered rules are in [the core of the language](../language/core.md#formatting).

With the formatter, this text:

```text
specification AcmeOrders "Collect the orders of the Acme API" {
uses api 1, jq 1
topic "acme-orders" source "https://api.example.com" { header accept = "application/json" }
// the orders, page by page
feed orders "/orders?page=${page}" { start page = 1
items jq '.orders[]' key jq '.id' { store order }
    next page = jq '.nextPage' } }
```

prints as:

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
`template(text)`, `raw(query)` and `name(text)` give the leaf for a text. Each writes the token, reads it back with
the lexer, and gives it only when that gives back exactly the text. A text no token can hold gives nothing:
`Tokens.raw("a\nb")` is empty, and `Tokens.template("/x/${id}")` is the string `"/x/${id}"`.

## The tables of the language

Every word of the language is declared as data. The types of the tables are in `io.descoped.dc.dsl.language`, and
each built-in feature is one class with a constant `FEATURE`: `CoreFeature`, `ApiFeature`, `CrawlFeature`,
`JourneyFeature` and `AuthFeature`. The module depends on nothing but the JDK, so a table names the codes of core as
strings (`"crawl.not-a-prefix"`), and a test checks that each is defined.

### Feature, Word, Block and Part

The tables are made of these records:

```mermaid
classDiagram
    accTitle: The records of the tables
    accDescr: A Language has Features. A Feature has Blocks, Words, the Taken words of features it builds on, and kinds of slot, options, functions and signers. A Word follows a list of Parts.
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
  `QUERY_LANGUAGE`, `FUNCTIONS`, `SIGNERS`, `FETCHER` or `CONNECTOR`. It has its blocks, kinds of slot, words, the
  words it takes, its reserved words and its codes. `Feature.queryLanguage`, `functions`, `signers`, `fetcher` and
  `connector` build the feature of a provider.
- A **`Word`** is a word where it stands. `in` is the block it starts a line of, or `query` or `value`. `order` is its
  section in its block, `follows` its `Part`s, and `required`, `repeats` and `excludes` the rules the parser holds.
  `since` is the minor of its feature it came in. The tables build words with `WordBuilder`.
- A **`Block`** is the lines between a `{` and its `}`. `sections` names the sections of its lines in order, and
  `atLeastOne` the group it must have one of.
- A **`Part`** is one part of what follows a word: a `Keyword`, a `Sign`, a `Slot`, an `Option`, a `Choice`, a
  `Repeat`, or the block the statement `Opens`. The parser reads the parts only for a connector. For the other
  features a grammar class reads what follows a word, and the parts describe it for an editor.

### Building on another feature

A feature may build on others (`Feature.buildsOn`): `crawl` and `journey` build on `api`, and `auth` on all three. A
feature may add lines to the blocks of a feature it builds on, as `auth` adds its `auth` line to `api`'s request.
Its own blocks may take named words of that feature, each a `Feature.Taken`:

- `crawl` takes `api`'s `fetch` into the block of a crawl;
- `journey` takes `api`'s `fetch`, the methods, `restart` and the steps into a journey, and the request lines and
  `next` into a journey's request;
- `auth` takes `api`'s methods, `header`, the request lines and `next` into a login by requests.

A taken word keeps its owner. `Language.owner(word)` gives the owner where the word stands, so its line goes to the
owner's grammar and a text that writes it names the owner on its `uses` line. The JSON document of the taking
feature lists the word under `takes`.

### What Language checks

`new Language(features)` indexes every word by the block it stands in, and refuses tables that break a rule of the
language with an `IllegalArgumentException`:

- two features with one name, or two that define one block;
- a word that is a word of another feature, or a reserved word, or a feature's name used as another's word;
- a word that stands in a block no feature defines, or in a block of a feature its own does not build on;
- a feature that builds on one that is not there, or takes a word its owner does not have;
- a word that stands twice in one block;
- a connector that breaks a rule of a connector (`Language.connector`): among them, it builds on `api`, its first
  block is its function's, its other words stand in its own blocks, each slot has a name unique in its word, a
  `login` slot needs `auth`, and its codes are `<name>.<words>`.

A connector's own words are scoped to its blocks, so they may be another feature's words, and two connectors may
share one. `BuiltIn.LANGUAGE` is made when the class loads, so a broken table fails every test of the module at once.

## The features of a server

The parser knows the built-in features. A server also has a feature for each installed provider of a query language,
functions, signers, a fetcher or a connector. `LanguageFeatures` (core) puts them together:

- `installed()` gives the features in a fixed order: the built-in ones, then each kind of provider sorted by name. It
  builds each provider's feature from what the provider says of itself, with the codes core gives for that kind.
- `check(...)` makes the same checks for providers that are not installed. The server runs it on a plug-in's
  providers before it installs the plug-in.
- `installedWith(connectors)` gives the language with more connectors, so a connector's tests see each conflict the
  server would refuse.
- `reading(name, asked)` gives the feature when the server's version reads the one asked for: the same major, and the
  same or a later minor.
- `language()` is the one `Language` of every feature, which the server, the embedding example and the test kit read
  a text in (`SpecificationCheck.language()`).

`ModelFeatures.check(model, features)` is the first check of the compile, so it also covers a model built in code. It
gives `spec.unknown-feature`, `spec.unknown-version`, `spec.core-named`, and `spec.not-in-uses` when the `uses` does
not name a domain or connector the model uses. A model that fails here is checked no further. The documents the
server serves at `GET /language` are in [The REST API](../user/rest-api.md).

## Reading a text into the model

`SpecificationReader.read(file, text)` parses the text first. When the parser reports a mistake, the reading stops,
and each `SyntaxDiagnostic` becomes a `Diagnostic` of the API with the same code, message and place. Otherwise one
`Reading` is made, and the readers turn the tree into the records of the model, one reading for each production. The
start function is the first function of the text.

A reader that finds what the model cannot hold reports it with a code of `ModelCodes`, and goes on with a value the
model takes, so it finds later mistakes too. The model is then not given out. The formatted Acme text, with the two
lines `var a = jq '.a'` and `var a = jq '.b'` before its `store`, gives:

```text
ERROR model.duplicate-item-variable (specification) [346-347] at acme-orders.dc:13:11: the item variable 'a' is written twice; the first is at 12:11
```

The reader checks each function on its own. Whether the functions fit together, such as a `store` outside `items`,
is for the compile. A `ReadResult` has a model with its `TextPlaces`, or diagnostics, never both and never neither.

### The places in the text

While it reads, each reader calls `Reading.put(key, span)` for what it read, and `TextPlaces` is the result. The parts
of the specification are found by kind (`topic()`, `parameter(name)`, `login(id)`, ...), a function by `function(id)`,
and any other part by the `StepAddress` a diagnostic of the compile names, with `find(address)`. The Javadoc of
`TextPlaces` lists the address of every part.

When a reader learns a new field, it puts its place under the address the compile will name.
`ModelChecksTextTest` holds that every finding of the checks on a faulty text has a place, at the word of the faulty
step.

## Printing a model

`SpecificationPrinter.print(model)` is the other direction of the reader. The writers build a syntax tree, one
writing for each reading, with leaves from `Tokens`. Each writer tells `Printing.uses` which features it writes, and
the `uses` line is built last. The tree goes to the formatter, so a printed text is in the one layout.

`print(model, language, notes)` prints comments too: `PrintNotes` holds lines of comment by their place (the topic, a
parameter, a login, a `StepAddress`), and each writer asks `Printing.trivia(place)` for those of its statement. A line
with a line break is `print.note-line`, and a place the model does not have is `print.note-place`.

What the model holds that the text cannot say is a diagnostic with a code of `PrintCodes`, and there is no text. The
printer keeps one law, which `RandomModelsTest` proves: for every model `m` that prints,
`SpecificationReader.read(file, print(m).text())` has no diagnostic and gives a model equal to `m`. The one exception
is the order of the functions, since the start function is printed first.

### Drafts

`io.descoped.dc.dsl.model.draft` makes a model from the outline a reader of API documents gives:
`SpecificationDrafts.draft(outline, choices)` gives a `Draft`, the model, its notes and its warnings, with `draft.*`
codes. It is a pure function, with no engine and no I/O. What the document leaves open is a note at its place, and
what a person must act on before the draft runs is a warning too. It takes only from the root and the API's model
(`DslModelBoundTest`).

The readers that give the outline are plug-ins ([Writing a plug-in](plugins.md#a-reader-of-api-documents)), and the
image's `draft` command runs one, drafts, prints and checks the draft ([Drafting](../user/drafts.md)).
`SpecificationDraftsTest` keeps golden drafts, and `GeneratedDraftsTest` drafts made-up outlines, each of which must
print, read back to its model, pass the checks and give the warnings its outline implies.

## The codes

A code is a short, stable text, a family and a name. Each family has one class that defines its codes:

| Family | Defined in | Given by |
|---|---|---|
| `syntax.*` | `SyntaxCodes` (dsl) | the lexer and the parser |
| `spec.*` | `SpecCodes` (dsl) | the parser, and `ModelFeatures` in core |
| `model.*` | `ModelCodes` (dsl-model) | `SpecificationReader` |
| `print.*` | `PrintCodes` (dsl-model) | `SpecificationPrinter` |
| `draft.*` | `DraftCodes` (dsl-model) | `SpecificationDrafts`, as warnings |
| `check.*`, `auth.*`, `limits.*` | `ModelCheckCodes`, `AuthCodes` (api) | `ModelChecks`, and some `auth.*` by the reader |
| core's families | data-collector-core | the compile ([The engine](engine.md#the-compile)) |
| `<name>.*` | a connector's words | the connector's own check, which the compile asks |

Each code a feature can give is in its table with its meaning, and each word lists the codes about it. The documents
of `docs/language` print both.

## The documents written from the tables

The documents a tool and an author read are written from the same tables the parser reads, never by hand.

- **`FeatureDocument.json(feature)`** writes a feature as the JSON document tools read, such as `api-1.json`: what an
  editor needs to complete the next word, show what a word means and check a text as it is typed. Its form is the
  JSON Schema `docs/language/feature.schema.json`. The server serves the same documents.
- **`FeatureTables.section(section, feature, language)`** writes a table of a feature in Markdown. In a document, a
  table stands between `<!-- generated NAME -->` and `<!-- end generated NAME -->`, and the prose around it is written
  by hand. `FeatureTables.fill` writes every table of a document anew and keeps the text around them;
  `FeatureTables.skeleton` is a new document with every table in place, for a plug-in's new feature.
- **`TextMateGrammar.json(features)`** writes `docs/language/dc.tmLanguage.json`, which the site and the VS Code
  extension colour a text with (a Markdown code block named `dc` or `dcl`). It reads lines by patterns, so a word is
  coloured by where it stands.
- **`TextMateGrammar.injection(feature)`** writes the grammar of a plug-in's feature, `<name>.tmLanguage.json`,
  injected into `source.dc`.
- **`ProvidedFeatures`** (dsl-model) makes the feature of a provider of the plug-in API. Core makes the features of
  the providers it installs with it, and a plug-in's tests write the documents of its feature with it, through the
  test kit.

`LanguageDocumentsTest` (core) holds the documents of every feature of dc itself to the tables: `core`, `api`,
`crawl`, `journey`, `auth`, `jq`, `regex` and `xpath`. It checks that each JSON document is what `FeatureDocument`
writes and fits the schema, that no other JSON file is left in `docs/language`, that the TextMate grammar is what
`TextMateGrammar` writes, that each Markdown document has every table its feature has and no other, and that every
name a table uses is defined. A plug-in's feature is documented in its own module, held by the test kit's
`FeatureDocuments` ([Writing a plug-in](plugins.md#the-documents-of-a-plug-ins-feature)).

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

The test kit's `FeatureDocuments.assertPage` holds the shape of every document of a feature: after its opening,
`## An example`, with a whole `dc` text, and then `## Grammar`. The grammar of a query language, a fetcher or a
connector is one production for each word: each word, and each word of another feature it takes, is one alternative
of it, token for token as the "Written" column of its generated table writes it, and no alternative that starts with a
word is missing from the table. A word the tables change therefore changes the grammar in the same pull request.
`LanguageDocumentsTest` (core) checks dc's own documents with it, and every plug-in's `FeatureDocuments.assertWritten`
checks the plug-in's, in its own build.

## The tests

The language is tested from its examples: core's four made-up specifications in `data-collector-core/src/test/specs`
and the server's `page-test.dc`. Each module finds the repository's root by `.mvn/wrapper/maven-wrapper.properties`
and reads them there, so a change that breaks an example fails the build in each module.

The tests of data-collector-dsl:

| Test | What it holds |
|---|---|
| `LexerTest`, `GrammarTest` | Each lexical rule; every production with its smallest valid form and each alternative. |
| `LanguageTest` | One owner per word; every word stands in a defined block; the parser reads each block by its table. |
| `DiagnosticsTest` | Each file of `src/test/resources/diagnostics` gives the diagnostics of its `.txt`, message and place. |
| `RecoveryTest`, `LimitsTest` | Two and three mistakes reported once each; nesting, the most mistakes, a large text. |
| `SecretsTest` | No message shows a part of a string or a raw literal. |
| `CommentsTest` | Walking the tree gives back every token and comment of each example. |
| `FormatterTest` | Each example formats to itself, and each numbered rule of the layout has a golden pair. |
| `LayoutTest` | Each example, damaged by a seeded random, formats back to itself. |
| `DocumentsTest` | Each example's syntax tree is its golden `syntax/<name>.txt`. |
| `ConnectorGrammarTest` | A made-up connector with every kind of part reads, prints back and recovers. |
| `DslBoundTest` | Each feature package takes only from what it may. |

The tests of data-collector-dsl-model:

| Test | What it holds |
|---|---|
| `DocumentsTest` | Each example reads, and its model is its golden `model/<name>.txt`. |
| `DiagnosticsTest` | Each `model.*` code, with its message and place. |
| `PrintDiagnosticsTest` | Each `print.*` code, with its message. |
| `TextPlacesTest` | Every step of each example has a place. |
| `ModelChecksTextTest` | Every finding of the checks on a faulty text is placed. |
| `RandomModelsTest` | Seeded random models keep the law of the printer. |
| `RobustnessTest` | A damaged example reads to a model or to diagnostics, never both and never neither. |
| `PrintNotesTest` | Comments at every place of every example, the text reading back to the same model. |
| `GeneratedGrammarTest` | Made-up connectors whose texts read, print and read back to the same model. |
| `SpecificationDraftsTest` | Golden drafts; `GeneratedDraftsTest` made-up outlines. |
| `DslModelBoundTest` | Each feature package takes only from what it may. |

The counts of the made-up suites, and how to run one case again, are in [The build](build.md#test-tiers).

## The rules of change

The rules every change keeps are in [the architecture](architecture.md#the-rules-a-change-keeps). These are the
language's own. The owner decides a new feature and a new major of one.

- **Every word has one owner.** No feature takes a word of the core or of another feature as its own, and one thing
  has one way to be said. A feature may let its blocks take a word of a feature it builds on; the word stays its
  owner's. `Language` refuses tables that break this.
- **A version is a major and a minor.** A minor only adds words, lines and codes, so a text written for `api 1.0`
  reads on a server with `api 1.3`. A major may change or remove, and what it removes is gone, never kept as an alias.
- **The documents and the version change with the words,** in the same pull request.
- **The built-in features stay at their first version until dc's first release,** and change in place. Each change
  still brings its documents in the same pull request.
- **A crawl stays a feature of its own.** `crawl` builds on `api` and is never folded into it.

## Adding a word, step by step

The steps follow a word from the table to the run. The `revisit after n days` line of a crawl is the example: its
pull request touched each of these places.

1. **The table.** Add the `Word` to its feature's table with `WordBuilder`: the block it stands in, its section, its
   `Part`s, whether it is required, stands once or excludes another, its meaning in one sentence, and its codes. A
   new code gets a `DiagnosticCode` in the feature's codes.
2. **The syntax tree.** Add a record for the statement in the feature's package, with its `Span`, `Trivia` and parts,
   and permit it in the sealed interface of its kind of line (`CrawlLine`). The compiler then shows every switch that
   must handle it.
3. **The grammar.** In the grammar of the word's owner, add a case to `statement(Word)` and a method that reads what
   follows the word through `p.statement((sink, first) -> ...)`, so the statement keeps its comments.
4. **The formatter.** Add the record to the feature's printing (`CrawlPrinting`). A new rule of the layout gets its
   number in `docs/language/core.md` and a golden pair in `FormatterTest`'s resources.
5. **The tests of data-collector-dsl.** Add the record to `TokenWalk`, so `CommentsTest` sees it. A new production
   gets its test in `GrammarTest` and a new count. A new mistake gets a file in `src/test/resources/diagnostics`.
6. **The model.** When the word says something the model must hold, add it to the record of
   `io.descoped.dc.api.model` (the `Crawl` record has `revisit`), to `SpecificationDump`, and to the model checks
   where the check belongs there.
7. **The reader and the printer.** Read the line in its reader (`CrawlReader`), with its place in the text, and write
   it in its writer (`CrawlWriter`). Add the field to `RandomModels`, to the golden model of `PrintedGoldenTest`, and
   to the Javadoc of `TextPlaces`.
8. **Core.** Compile and run what the word says, with its checks and codes ([The engine](engine.md)).
9. **The documents.** Write the rule in the prose of the feature's document, add the production to its
   `## Grammar` block, and run `LanguageDocumentsTest` with `-Dgolden.update=true`. Update the guides that teach the
   word, and add an entry to `CHANGELOG.md`.
10. **The examples.** When the word changes how an example reads or prints, the pull request shows each changed
    golden tree, model and run, and says why.

## Adding a feature

A connector and a feature of a query language, functions, signers or a fetcher are plug-ins, and need no change to
the language: a connector's tables are its grammar, and the other providers say their name, version and meaning, from
which `LanguageFeatures` builds the feature. Their names must not be words of the language (`Language.taken`). How to
write one is in [Writing a plug-in](plugins.md).

A new domain, with words of its own as `crawl` or `journey`, needs the owner's decision. Then:

1. Write its table, a class `<Name>Feature` in a package of its own, `io.descoped.dc.dsl.<name>`, exported with its
   `package-info`, with `NAME`, `VERSION` (`Version.of(1)`) and `FEATURE`.
2. Add `FEATURE` to `BuiltIn.LANGUAGE`, after the features it builds on. The bound tests read the packages of the
   features from there.
3. Write its grammar, a package-private `<Name>Grammar` that implements `Grammar`, install it from its table class
   with `Features.install`, and add the feature's name to `BuiltIn`'s list.
4. Add the records of its lines, its printing (`<Name>Printing`, installed with the grammar), and the cases of
   `TokenWalk`.
5. Add the model's records in data-collector-api, their readers and writers in data-collector-dsl-model, and the check
   in `ModelFeatures` that the `uses` names the feature.
6. Write its document `docs/language/<name>.md` with its generated tables and its `## Grammar` block, and its place in
   `docs/language/README.md`. Then `-Dgolden.update=true` writes `<name>-1.json`.
