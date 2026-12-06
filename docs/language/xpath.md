# xpath 1: queries in XPath

<!-- generated about -->
| | |
|---|---|
| Feature | `xpath` |
| Version | 1 |
| Kind | query-language |
| Uses line | `uses xpath 1` |
| JSON document | [`xpath-1.json`](xpath-1.json) |
<!-- end generated about -->

`xpath` is the query language of XML: an XPath 1.0 expression, as the JDK reads it, that reads the XML document at
hand. It is built into dc (data-collector-core). A text that writes an XPath query names it:
`uses api 1, xpath 1`. How a query is used, in a pipeline, as a split or as a value, is [`api`'s](api.md#queries).

## Grammar

A term of a query ([api 1](api.md#grammar)):

```
term       = "xpath" raw [ "with" "{" binding { "," binding } "}" ] ;
```

## What a query reads and gives

- **It reads** the document at hand, XML parsed without namespaces; a document with a DOCTYPE fails.
- **As a split** each node found becomes a document of its own, so a query on an item starts at the item's root
  element (`/entry/id`).
- **As a value** text: an element gives its text, an attribute or a text node its value, and a query that finds
  nothing fails.
- **Its text is never a template**: a `${` in it refuses the specification (`query.template`). A value of the run
  reaches a query through a binding.
- **Bindings**, `with { name }` or `with { name = other }`, are read as `$name`. A bound value keeps its type: a text
  is a string, a number a number and a boolean a boolean, and there is no `null`; any other value is its text. A query
  whose bound name is `null` fails the step, with a message that names the binding and the name, never a value. A
  binding's name is a letter or an underscore, then letters, digits and underscores (`query.binding-name`).
- **A query that does not compile** is `query.syntax`. XPath does not say where, so the diagnostic has no offsets.

<!-- generated queries -->
| | |
|---|---|
| Reads | the document at hand: the response, an item or the element of an each |
| Gives | As a split, each node found is an item, a document of its own whose root is that node. As a value, text: the text of an element, or the value of an attribute or a text node; a query that finds nothing fails. |
| Bindings | yes: `with { name }`, read as `$name` |
| Splits | yes: it can be the split of `items` and `each` |
<!-- end generated queries -->

## Examples

From [`ske-freg-konsument-test-spec.dc`](../../examples/specs/ske-freg-konsument-test-spec.dc), the entries of an
Atom feed, each keyed by its sequence number, and the link to the next page:

```
items xpath '/feed/entry' key xpath '/entry/content/lagretHendelse/sekvensnummer' {
  ...
}
next sequence = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]seq=)[^&]*'
```

## Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `xpath` | a query | `"xpath" raw [ "with" "{" binding { "," binding } "}" ]` |  | An XPath 1.0 expression that reads the XML document at hand, parsed without namespaces; a document with a DOCTYPE is refused. |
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
