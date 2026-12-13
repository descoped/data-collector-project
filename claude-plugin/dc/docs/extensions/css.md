---
title: "css 1"
description: >-
  The query language css 1, a plug-in: CSS selectors on the HTML of a page, as a split or as a value, and an
  attribute read with ::attr(name).
---

# css 1: CSS selectors on HTML

<!-- generated about -->
| | |
|---|---|
| Feature | `css` |
| Version | 1 |
| Kind | query-language |
| Uses line | `uses css 1` |
| JSON document | [`css-1.json`](https://github.com/descoped/data-collector-project/blob/master/plugins/query-css/docs/css-1.json) |
<!-- end generated about -->

This document is the reference of `css 1`, the [query language](../glossary.md#query-language) of HTML.
It tells how dc parses the page a query reads, what a selector gives as a split and as a value, how an attribute is
read, and which mistakes dc reports. It is for people who write specifications that read web pages, and for crawls
whose links are found with a selector.

A query in `css` is a CSS selector, as [jsoup](https://jsoup.org/cookbook/extracting-data/selector-syntax) reads it,
on the HTML document at hand. The language is a [plug-in](../glossary.md#plug-in) that the server image
ships. A text that writes a CSS query names it on its `uses` line, as in `uses api 1, css 1`. How a query is used in
a pipeline, as a split or as a value, is in [`api 1`](../language/api.md#queries). A crawl's
`follow links in css '...'` takes a selector of this language too ([crawl 1](../language/crawl.md)).

## An example

This specification reads the products of the Acme web site, page by page. Each `li.product` is an item, keyed by its
`data-id`. The name is the text of its `h2`, and a [regular expression](../language/regex.md) takes the
year out of the text of `span.since`. The next page is the `href` of the link marked `rel=next`:

```dc
specification AcmeProducts "The products of the Acme web site" {
  uses api 1, regex 1, css 1
  topic "acme-products"

  source "https://www.example.com" {
    header accept = "text/html"

    limits {
      at most 2 at once
      at most 10 per second
    }
  }

  feed products "${page}" {
    start page = "/catalogue?page=1"
    items css 'ul.products > li.product' key css 'li::attr(data-id)' {
      var name = css 'h2'
      var since = css 'span.since' | regex '[0-9]{4}'
      store product with {
        name = "${name}"
        since = "${since}"
      }
    }
    next page = css 'a[rel=next]::attr(href)'
  }
}
```

On this part of a page the first item has the position `p1`, the name `Anvil, 50 kg` and the year `1998`, and the
next page is `/catalogue?page=2`:

```html
<ul class="products">
  <li class="product" data-id="p1"><h2>  Anvil,   50
  kg </h2><span class="since">Sold since 1998</span></li>
</ul>
<a rel="next" href="/catalogue?page=2">Next</a>
```

[`html-list-spec.dc`](https://github.com/descoped/data-collector-project/blob/master/data-collector-core/src/test/specs/html-list-spec.dc) reads a list of books the same
way. It is one of the made-up specifications whose golden runs hold what dc collects.

## Grammar

A term of a query ([api 1](../language/api.md#grammar)):

```ebnf
term       = "css" raw ;
```

The raw literal is the selector, which may end with `::attr(name)`. A `'` in it is written `''`, as in every raw
literal ([Raw literals](../language/core.md#raw-literals)), so `css 'a[title=''next'']'` holds the selector
`a[title='next']`. Double quotes need no escape: `css 'a[title="next"]'`.

## What a query reads and gives

- **It reads** the document at hand as HTML: the response, an item, or the element of an `each`. jsoup parses it as
  a browser parses it, in the charset that a byte order mark, a `<meta>` element or an XML declaration of the page
  names, or UTF-8 when none does. The charset of the answer's `Content-Type` header is not read. A page in
  ISO-8859-1 that says so only in its header is read as UTF-8, and its letters outside ASCII are lost. Nothing in
  the page is run or fetched: no script runs, no linked resource is read, and no relative link is made absolute. A
  binary document, such as a PDF or an image, is never read (`query.binary-document`,
  [api 1](../language/api.md#the-body-of-an-answer)).
- **As a split** each element the selector finds becomes an [item](../glossary.md#item) of its own, in the
  order of the page. A query on an item reads the element itself and what is in it, so `css 'li::attr(data-id)'` on
  the item `<li data-id="b1">` gives `b1`. The item is stored as the element's HTML, as it was in the page, in UTF-8.
  Its manifest has the content type of the answer it was split from.

  Not finished: that content type keeps a charset the answer's `Content-Type` named, such as ISO-8859-1, though the
  item is written in UTF-8.
- **As a value** the query gives text. `css 'h2'` gives the text of the first element found, with its white space
  joined as a browser shows it. A selector that ends in `::attr(name)` gives that attribute of the first element
  found, so `css 'a[rel=next]::attr(href)'` is the link to the next page, as the page writes it. An element or an
  attribute that is not there gives nothing. A feed whose last page has no next link therefore ends there, because
  its `next` gives nothing.
- **A query that gives an attribute splits nothing.** As the split of `items` or `each` it refuses the
  specification (`query.not-a-split`).
- **Its text is never a template.** A `${` in it refuses the specification (`query.template`). It takes no binding
  (`lower.bindings-not-taken`).
- **A page that cannot be parsed** fails the step. The message gives the size of the page and the class of the
  failure, never its content.

When CSS queries are all that read a response, dc sends `Accept: text/html, application/xhtml+xml;q=0.9` with the
request, unless the text sets that header itself ([api 1](../language/api.md#the-headers-dc-adds)).

<!-- generated queries -->
| | |
|---|---|
| Reads | the document at hand: the response, an item or the element of an each |
| Gives | As a split, each element found is an item, stored as its HTML. As a value, text: the text of the first element found, its white space joined as a browser shows it, or with ::attr(name) the attribute; an element or an attribute that is not there gives nothing. A query that gives an attribute splits nothing. |
| Bindings | no |
| Splits | yes: it can be the split of `items` and `each` |
<!-- end generated queries -->

## A query that does not compile

A selector jsoup cannot read is `query.syntax`. jsoup does not say where the fault is, so the diagnostic has no
offsets, except when `::attr( )` names no attribute, where it points at the parentheses. An empty selector is
`query.syntax` too. For `css 'a[href'` the message is:

```
The CSS query "a[href" does not compile: Did not find balanced marker at 'href'
```

A CSS query after another query in a pipeline is `lower.input-not-taken`, because it reads the document at hand and
takes no input.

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
