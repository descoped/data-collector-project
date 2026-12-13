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

`lines` is a query language for text documents: a query is the start of a line. It is the query language of the
plug-in template of dc, and its reference shows what a plug-in's reference holds: the text its author writes, around
the tables its tests write from the language's own tables.

A text names it on its `uses` line and writes a query as `lines '...'`.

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

For the answer `book 1 Dune`, `magazine 7 Byte`, `book 2 Emma`, one line each, the run stores two books, at the
positions `1 Dune` and `2 Emma`.

## Grammar

A term of a query, in the notation of the grammar of dc's specification language (its `docs/language/core.md`):

```ebnf
term       = "lines" raw ;
```

The raw literal is the start of a line. A `'` in it is written `''`, as in every raw literal of the language.

## What a query reads and gives

| Used as | Gives |
|---|---|
| a split, `items lines 'book '` | each line that starts with `book `, in order, an item of its own |
| a value, `key lines 'book '` | the rest of the first line that starts with `book `, or `null` when none does |

A query is a text of one line: an empty query, or one that holds a line break, is refused when the specification is
checked, with the place of the break.

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `lines` | a query | `"lines" raw` |  | Reads a text document as its lines: a query is the start of a line. |
<!-- end generated words -->

<!-- generated queries -->
| | |
|---|---|
| Reads | the document at hand: the response, an item or the element of an each |
| Gives | As a split, each line that starts with the query is an item; as a value, the rest of the first such line, as text. |
| Bindings | no |
| Splits | yes: it can be the split of `items` and `each` |
<!-- end generated queries -->

## Codes

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `query.syntax` | A query the language does not read. |
| `query.not-a-split` | The split of items or each that gives one value. |
| `query.template` | A ${ in the text of a query, which is never a template. |
| `lower.input-not-taken` | A query after another in a pipeline: it reads the document at hand. |
| `lower.bindings-not-taken` | A binding on a query of the language, which takes none. |
<!-- end generated codes -->
