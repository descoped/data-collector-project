---
title: "regex 1"
description: "Java regular expressions on the text of the query before them in a pipeline."
order: 8
---

# regex 1: regular expressions

<!-- generated about -->
| | |
|---|---|
| Feature | `regex` |
| Version | 1 |
| Kind | query-language |
| Uses line | `uses regex 1` |
| JSON document | [`regex-1.json`](regex-1.json) |
<!-- end generated about -->

This document is the reference of `regex 1`, the [query language](../glossary.md#query-language) of regular
expressions. It tells what a regular expression reads, what it gives, where it may stand and which mistakes dc
reports. It is for people who write specifications that take a part out of a text another query gives, such as a
number in a URL.

A query in `regex` is a Java regular expression, as `java.util.regex.Pattern` reads it. It reads the text of the
query before it in a pipeline. The language is built into dc. A text that writes a regular expression names it on
its `uses` line, as in `uses api 1, regex 1`. How a query is used in a pipeline or as a value is in
[`api 1`](api.md#queries).

## Grammar

A term of a query ([api 1](api.md#grammar)), always after a `|`:

```ebnf
term       = "regex" raw ;
```

The raw literal is the expression, as it is. A backslash in it is the expression's own, so `regex '\d{4}'` finds
four digits. A `'` in it is written `''`, as in every raw literal ([Raw literals](core.md#raw-literals)).

## What a query reads and gives

- **It reads** the text of its input, the query before it in a pipeline, as in `css 'span.year' | regex '[0-9]{4}'`.
  A number or a boolean that the query before it gives is read as its text
  ([How a value is written into a text](core.md#how-a-value-is-written-into-a-text)). A regular expression without a
  query before it is `lower.input-missing`.
- **It gives** text: the whole of the first match in the input. Groups do not change what it gives, so a part is
  taken out with lookarounds, as in `(?<=[?&]seq=)[^&]*`. When nothing matches, it gives nothing.
- **It splits nothing.** As the split of `items` or `each` it refuses the specification (`query.not-a-split`).
- **It takes no binding** (`lower.bindings-not-taken`), and its text is never filled in with values of the run.

When the value is written into a text and the expression matched nothing, the step fails, as for any value that
holds nothing ([How a value is written into a text](core.md#how-a-value-is-written-into-a-text)).

A regular expression reads no answer, so it does not change the `Accept` dc sends with a request. The query before
it decides ([api 1](api.md#the-headers-dc-adds)).

Not finished: when the query before a regular expression gives nothing, the step fails with an error that does not
say why, instead of the regular expression giving nothing.

<!-- generated queries -->
| | |
|---|---|
| Reads | the text of the query before it in a pipeline, which it must have |
| Gives | Text: the whole first match, or nothing when nothing matches. It splits nothing. |
| Bindings | no |
| Splits | no: it gives one value |
<!-- end generated queries -->

## A query that does not compile

An expression that Java cannot compile is `query.syntax`. The diagnostic points at the character Java names. For
`regex '([0-9]+'` the message is:

```
The regular expression "([0-9]+" does not compile: Unclosed group near index 7
```

## Examples

This specification reads an Atom feed whose link to the next page carries the sequence number in its URL. The
regular expression takes the value of `seq` out of the link:

```dc
specification EVENTS "The events of an Atom feed" {
  uses api 1, xpath 1, regex 1
  topic "events"

  source "https://events.example.org" {
    header accept = "application/atom+xml"
  }

  feed events "/feed?seq=${sequence}" {
    start sequence = 1
    items xpath '/feed/entry' key xpath '/entry/content/event/sequence' {
      var kind = xpath '/entry/content/event/@kind'
      store event with {
        kind = "${kind}"
      }
    }
    next sequence = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]seq=)[^&]*'
  }
}
```

For the link `https://events.example.org/feed?seq=3&size=2` the next sequence is `3`. This one takes the year out of
the text of an element of an HTML page:

```dc
specification HTML-LIST "Collect the books of an HTML list" {
  uses api 1, regex 1, css 1
  topic "books"

  source "https://books.example.test" {
    header accept = "text/html"

    limits {
      at most 2 at once
      at most 10 per second
    }
  }

  feed books "${page}" {
    start page = "/books?page=1"
    items css 'ul.books > li.book' key css 'li::attr(data-id)' {
      var title = css 'h2'
      var year = css 'span.year' | regex '[0-9]{4}'
      store book with {
        title = "${title}"
        year = "${year}"
      }
    }
    next page = css 'a[rel=next]::attr(href)'
  }
}
```

For `<span class="year">Published 1998</span>` the year is `1998`. The second specification is
[`html-list-spec.dc`](../../data-collector-core/src/test/specs/html-list-spec.dc), one of the made-up specifications
whose golden runs hold what dc collects, and
[`ske-freg-konsument-test-spec.dc`](../../collectors/freg/specs/ske-freg-konsument-test-spec.dc), of the FREG
collector, which is deprecated and kept for reference, takes a sequence number out of a link as the first does.

## Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `regex` | a query | `"regex" raw` |  | A Java regular expression that reads the text of the query before it in a pipeline, which it must have. |
<!-- end generated words -->

## Codes

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `query.syntax` | A query the language does not read. |
| `query.not-a-split` | The split of items or each that gives one value. |
| `lower.input-missing` | A query with no query before it in a pipeline, which it reads. |
| `lower.bindings-not-taken` | A binding on a query of the language, which takes none. |
<!-- end generated codes -->
