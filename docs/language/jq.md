# jq 1: queries in jq

<!-- generated about -->
| | |
|---|---|
| Feature | `jq` |
| Version | 1 |
| Kind | query-language |
| Uses line | `uses jq 1` |
| JSON document | [`jq-1.json`](jq-1.json) |
<!-- end generated about -->

`jq` is the query language of JSON: a jq program, as [jackson-jq](https://github.com/eiiches/jackson-jq) reads it with
the function set of jq 1.6, that reads the JSON document at hand. It is built into dc (data-collector-core). A text
that writes a jq query names it: `uses api 1, jq 1`. How a query is used, in a pipeline, as a split or as a value, is
[`api`'s](api.md#queries).

## Grammar

A term of a query ([api 1](api.md#grammar)):

```
term       = "jq" raw [ "with" "{" binding { "," binding } "}" ] ;
```

## What a query reads and gives

- **It reads** the document at hand: the response, an item, or the element of an `each`. The document must be a JSON
  object at the top: an array at the top fails; `json-items` splits one.
- **As a split** every result is an item.
- **As a value** the first result is used, with its type: a whole number as a `Long` (also one written `2.0`), any
  other number as a `BigDecimal`, a boolean as a `Boolean`, a string as a `String` and JSON's `null` as `null`; an
  object or an array gives `null`.
- **Its text is never a template**: a `${` in it refuses the specification (`query.template`), also inside a string of
  the query. A value of the run reaches a query through a binding.
- **Bindings**, `with { name }` or `with { name = other }`, are read as `$name`. A bound value keeps its type: a text
  is a string, a number a number, a boolean a boolean, a JSON node itself and `null` is `null`; any other value is its
  text. A binding's name is a letter or an underscore, then letters, digits and underscores
  (`query.binding-name`: jq reads `$a-b` as a subtraction).
- **A query that does not compile** is `query.syntax`, its offsets those of the character jq names (the end of the
  text when the text ended too soon).

<!-- generated queries -->
| | |
|---|---|
| Reads | the document at hand: the response, an item or the element of an each |
| Gives | As a split, each result is an item. As a value, the first result: a whole number as a whole number (also one written 2.0), any other number as a decimal, a boolean as a boolean, a string as text, and null, an object or an array as nothing. |
| Bindings | yes: `with { name }`, read as `$name` |
| Splits | yes: it can be the split of `items` and `each` |
<!-- end generated queries -->

## Examples

From [`enhetsregisteret-test-spec.dc`](../../examples/specs/enhetsregisteret-test-spec.dc), the units of a page and
the number of the next, and from [`moveit-test-spec.dc`](../../examples/specs/moveit-test-spec.dc), the id of a
folder found by a binding:

```
items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
  store enhet
}
next page = jq '.page.number' + 1
call files(folderId = jq '.items[] | select(.path == $rootFolder) | .id' with { rootFolder })
```

## Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `jq` | a query | `"jq" raw [ "with" "{" binding { "," binding } "}" ]` |  | A jq program, as jackson-jq reads it with the function set of jq 1.6, that reads the JSON document at hand; the document is a JSON object at the top, and json-items splits an array. |
<!-- end generated words -->

## Codes

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `query.syntax` | A query the language does not read. |
| `query.not-a-split` | The split of items or each that gives one value. |
| `query.template` | A ${ in the text of a query, which is never a template. |
| `lower.input-not-taken` | A query after another in a pipeline: it reads the document at hand. |
| `query.binding-name` | A binding whose name the query cannot read as $name. |
| `query.binding-out-of-scope` | A binding on the split of an each, or on a query under it. |
| `model.duplicate-binding` | Two bindings of a query with the same name. |
<!-- end generated codes -->
