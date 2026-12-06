# css 1: CSS selectors on HTML

<!-- generated about -->
| | |
|---|---|
| Feature | `css` |
| Version | 1 |
| Kind | query-language |
| Uses line | `uses css 1` |
| JSON document | [`css-1.json`](css-1.json) |
<!-- end generated about -->

`css` is the query language of HTML: a CSS selector, as [jsoup](https://jsoup.org/cookbook/extracting-data/selector-syntax)
reads it, that reads the HTML document at hand. It is a provider of its own, data-collector-query-css, which the
server image ships. A text that writes a CSS query names it: `uses api 1, css 1`. How a query is used, in a pipeline,
as a split or as a value, is [`api`'s](api.md#queries).

## Grammar

A term of a query ([api 1](api.md#grammar)):

```
term       = "css" raw ;
```

## What a query reads and gives

- **It reads** the document at hand as HTML, parsed as a browser parses it, in the charset its bytes or its `<meta>`
  name (UTF-8 if none); nothing in it is run or fetched.
- **As a split** each element found becomes an item of its own, so a query on an item reads the element itself and
  what is in it (`css 'li::attr(data-id)'` on an item `<li data-id="b1">`), and the item is stored as the element's
  HTML, as it was in the page.
- **As a value** text: `css 'h2'` gives the text of the first element found, its white space joined as a browser
  shows it, and a selector that ends in `::attr(name)` gives that element's attribute: `css 'a[rel=next]::attr(href)'`
  is the link of the next page. An element or an attribute that is not there gives `null`, so a feed whose last page
  has no next link ends there: its `next` gives `null`.
- **A query that gives an attribute splits nothing**, and as the split of `items` or `each` refuses the specification
  (`query.not-a-split`).
- **Its text is never a template**: a `${` in it refuses the specification (`query.template`). It takes no binding
  (`lower.bindings-not-taken`).
- **A query that does not compile** is `query.syntax`. jsoup does not say where, so the diagnostic has no offsets,
  except for the name in `::attr( )`.

<!-- generated queries -->
| | |
|---|---|
| Reads | the document at hand: the response, an item or the element of an each |
| Gives | As a split, each element found is an item, stored as its HTML. As a value, text: the text of the first element found, its white space joined as a browser shows it, or with ::attr(name) the attribute; an element or an attribute that is not there gives nothing. A query that gives an attribute splits nothing. |
| Bindings | no |
| Splits | yes: it can be the split of `items` and `each` |
<!-- end generated queries -->

## Examples

From [`html-list-spec.dc`](../../examples/specs/html-list-spec.dc):

```
items css 'ul.books > li.book' key css 'li::attr(data-id)' {
  var title = css 'h2'
  var year = css 'span.year' | regex '[0-9]{4}'
  store book with {
    title = "${title}"
    year = "${year}"
  }
}
next page = css 'a[rel=next]::attr(href)'
```

## Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `css` | a query | `"css" raw` |  | A CSS selector, as jsoup reads it, that reads the HTML document at hand, parsed as a browser parses it; nothing in it is run or fetched. A selector that ends in ::attr(name) reads an attribute. |
<!-- end generated words -->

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
