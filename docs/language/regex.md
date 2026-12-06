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

`regex` is a Java regular expression that reads the text of the query before it in a pipeline. It is built into dc
(data-collector-core). A text that writes a regular expression names it: `uses api 1, regex 1`. How a query is used,
in a pipeline or as a value, is [`api`'s](api.md#queries).

## Grammar

A term of a query ([api 1](api.md#grammar)), always after a `|`:

```
term       = "regex" raw ;
```

## What a query reads and gives

- **It reads** the text of its input, the query before it in a pipeline, which it must have
  (`lower.input-missing`).
- **It gives** the whole first match as text, or `null` when nothing matches.
- **It splits nothing**: as the split of `items` or `each` it refuses the specification (`query.not-a-split`).
- **It takes no binding** (`lower.bindings-not-taken`). Its text is the expression as it is.
- **A query that does not compile** is `query.syntax`, its offsets those of the character the JDK names.

<!-- generated queries -->
| | |
|---|---|
| Reads | the text of the query before it in a pipeline, which it must have |
| Gives | Text: the whole first match, or nothing when nothing matches. It splits nothing. |
| Bindings | no |
| Splits | no: it gives one value |
<!-- end generated queries -->

## Examples

From [`ske-freg-konsument-test-spec.dc`](../../examples/specs/ske-freg-konsument-test-spec.dc), the sequence number
of the next page in the link the feed gives, and from [`html-list-spec.dc`](../../examples/specs/html-list-spec.dc),
the year in a text:

```
next sequence = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]seq=)[^&]*'
var year = css 'span.year' | regex '[0-9]{4}'
```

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
