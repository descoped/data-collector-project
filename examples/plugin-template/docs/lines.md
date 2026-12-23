---
title: "lines 1"
description: >-
  The query language lines 1, the template of a plug-in: a text document read as its lines.
---

# lines 1: the lines of a text

<!-- generated about -->
| | |
|---|---|
| Feature | `lines` |
| Version | 1 |
| Kind | query-language |
| Uses line | `uses lines 1` |
| JSON document | [`lines-1.json`](lines-1.json) |
<!-- end generated about -->

`lines` is a query language for text documents: a query is the start of a line. It is the query language of dc's
plug-in template, and this page shows what a plug-in's reference contains: the prose its author writes, around the
tables that its tests generate from the language's own tables.

A specification declares it on its `uses` line and writes a query as `lines '...'`.

## An example

This specification reads a list of books, a text document with one entry on each line, and stores each book:

```dc
specification BOOKS "Every book of the list" {
  uses api 1, lines 1
  topic "books"

  get list "https://books.example.test/list" {
    items lines 'book ' key lines 'book ' {
      store book
    }
  }
}
```

For the response `book 1 Dune`, `magazine 7 Byte`, `book 2 Emma`, one line each, the run stores two books, at the
positions `1 Dune` and `2 Emma`.

## Grammar

A term of a query, in the grammar notation of dc's specification language (its `docs/language/core.md`):

```ebnf
term       = "lines" raw ;
```

The raw literal is the start of a line. A `'` in it is written `''`, as in every raw literal of the language.

## Input and result

| Used as | Result |
|---|---|
| a split, `items lines 'book '` | each line that starts with `book `, in order, each as one item |
| a value, `key lines 'book '` | the rest of the first line that starts with `book `, or `null` when none does |

A query is one line: validation refuses an empty query, and one that contains a line break, with the location of
the break.

<!-- generated words -->
| Keyword | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|
| `lines` | a query | `"lines" raw` |  | Reads a text document as its lines: a query is the start of a line. |
<!-- end generated words -->

<!-- generated queries -->
| | |
|---|---|
| Input | the current document: the response, an item or an element of an each |
| Result | As a split, each line that starts with the query is an item; as a value, the rest of the first such line, as a string. |
| Bindings | no |
| Splits | yes: it can be the split of `items` and `each` |
<!-- end generated queries -->

## Codes

<!-- generated codes -->
| Code | Meaning |
|---|---|
| `query.syntax` | A query the language cannot parse. |
| `query.not-a-split` | A split of items or each that returns a single value. |
| `query.template` | A ${ in the source of a query: a query is never a template. |
| `lower.input-not-taken` | A query after another in a pipeline, in a language that reads only the current document. |
| `lower.bindings-not-taken` | A binding on a query of a language that does not support bindings. |
<!-- end generated codes -->
