---
title: "regex 1"
description: "Java regular expressions on the output of the preceding query in a pipeline."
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
| JSON document | [`regex-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/regex-1.json) |
<!-- end generated about -->

This document is the reference of `regex 1`, the [query language](../glossary.md#query-language) of regular
expressions. It describes a regular expression's input and result, where it is allowed and which errors dc reports. It
is for people who write specifications that extract part of a string that another query returns, such as a number in a
URL.

A query in `regex` is a Java regular expression, with the syntax of `java.util.regex.Pattern`. Its input is the string
from the preceding query in a pipeline. The language is built into dc. A specification with a regular expression
declares it on its `uses` line, as in `uses api 1, regex 1`. [`api 1`](api.md#queries) describes how a query is used in
a pipeline or as a value.

## An example

This specification reads the events of the Acme API's orders, an Atom feed whose next-page link has the sequence number
in its URL. The regular expression extracts the value of `seq` from the link:

```dc
specification AcmeEvents "The events of the Acme orders, an Atom feed" {
  uses api 1, xpath 1, regex 1
  topic "acme-events"

  source "https://api.example.com" {
    header accept = "application/atom+xml"
  }

  feed events "/events?seq=${seq}" {
    start seq = 1
    items xpath '/feed/entry' key xpath '/entry/content/event/sequence' {
      var kind = xpath '/entry/content/event/@kind'
      store event with {
        kind = "${kind}"
      }
    }
    next seq = xpath '//link[@rel="next"]/@href' | regex '(?<=[?&]seq=)[^&]*'
  }
}
```

For the link `https://api.example.com/events?seq=3&size=2` the next `seq` is `3`. The example of
[`css 1`](../extensions/css.md#an-example) extracts a year from the text content of an HTML element the
same way, with `css 'span.since' | regex '[0-9]{4}'`.

## Grammar

A query term ([api 1](api.md#grammar)), always after a `|`:

```ebnf
term       = "regex" raw ;
```

The raw literal is the regular expression, unchanged. A backslash in it belongs to the pattern, so `regex '\d{4}'`
matches four digits. A `'` in it is written `''`, as in every raw literal ([Raw literals](core.md#raw-literals)).

## Input and result

- **Input.** A regular expression reads the output of the preceding query in a pipeline, as in
  `css 'span.year' | regex '[0-9]{4}'`. A number or a boolean from that query is converted to a string
  ([String conversion](core.md#string-conversion)). A regular expression without a
  preceding query is `lower.input-missing`.
- **Result.** It returns a string: the whole of the first match in the input. Capture groups do not change the result,
  so use lookarounds to extract part of the input, as in `(?<=[?&]seq=)[^&]*`. When nothing matches, it returns no
  value.
- **No split.** As the split of `items` or `each` it makes dc refuse the specification (`query.not-a-split`).
- **No bindings.** It takes no binding (`lower.bindings-not-taken`), and run values are never interpolated into its
  pattern.

When the value is interpolated into a string and the expression matched nothing, the step fails, as for any value that
is empty ([String conversion](core.md#string-conversion)).

A regular expression does not parse the response, so it does not change the `Accept` header dc sends with a request.
The preceding query determines it ([api 1](api.md#the-headers-dc-adds)).

Not finished: when the query before a regular expression returns nothing, the step fails with an error that does not
state the reason, instead of the regular expression returning no value.

<!-- generated queries -->
| | |
|---|---|
| Input | the output of the preceding query in a pipeline, which is required |
| Result | A string: the whole first match, or no value when nothing matches. It cannot split. |
| Bindings | no |
| Splits | no: it returns one value |
<!-- end generated queries -->

## Compile errors

An expression that Java cannot compile is `query.syntax`. The diagnostic points at the character Java reports. For
`regex '([0-9]+'` the message is:

```
The regular expression "([0-9]+" does not compile: Unclosed group near index 7
```

## Keywords

<!-- generated words -->
| Keyword | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|
| `regex` | a query | `"regex" raw` |  | A Java regular expression applied to the output string of the preceding query in a pipeline, which is required. |
<!-- end generated words -->

## Codes

<!-- generated codes -->
| Code | Meaning |
|---|---|
| `query.syntax` | A query the language cannot parse. |
| `query.not-a-split` | A split of items or each that returns a single value. |
| `lower.input-missing` | A query that reads the output of a preceding query in a pipeline and has none. |
| `lower.bindings-not-taken` | A binding on a query of a language that does not support bindings. |
<!-- end generated codes -->
