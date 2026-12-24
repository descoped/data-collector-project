---
title: "xpath 1"
description: "Queries in XPath 1.0 on XML documents: a query's input and results, its bindings and its codes."
order: 7
---

# xpath 1: queries in XPath

<!-- generated about -->
| | |
|---|---|
| Feature | `xpath` |
| Version | 1 |
| Kind | query-language |
| Uses line | `uses xpath 1` |
| JSON document | [`xpath-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/xpath-1.json) |
<!-- end generated about -->

This document is the reference of `xpath 1`, the [query language](../glossary.md#query-language) for XML. It describes
how dc parses the document a query reads, what a query returns as a split and as a value, how a run value is passed to
it through a binding, and which errors dc reports. It is for people who write specifications that read XML, such as an
Atom feed.

A query in `xpath` is an XPath 1.0 expression, evaluated by the JDK on the current XML document. The language is built
into dc. A specification with an XPath query declares it on its `uses` line, as in `uses api 1, xpath 1`.
[`api 1`](api.md#queries) describes how a query is used in a pipeline, as a split or as a value.

## An example

This specification reads the events of the Acme API's orders, an Atom feed. Each entry is an item, keyed by its
sequence number. The event's kind is an attribute, stored in the item's state. The next page is the sequence number in
the feed's next-page link, which a [regular expression](regex.md) extracts from the URL:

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

For this page the feed has two items, with the positions `1` and `2` and the kinds `paid` and `shipped`, and the next
`seq` is `3`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<feed xmlns="http://www.w3.org/2005/Atom">
  <link rel="next" href="https://api.example.com/events?seq=3&amp;size=2"/>
  <entry><id>a</id><content><event kind="paid"><sequence>1</sequence></event></content></entry>
  <entry><id>b</id><content><event kind="shipped"><sequence>2</sequence></event></content></entry>
</feed>
```

The [collectors](https://github.com/descoped/data-collector-project/blob/master/collectors/README.md) use XPath to read XML feeds of real sources.

## Grammar

A query term ([api 1](api.md#grammar)):

```ebnf
term       = "xpath" raw [ "with" "{" binding { "," binding } "}" ] ;
```

The raw literal is the XPath expression. A `'` in it is written `''`, as in every raw literal
([Raw literals](core.md#raw-literals)), so `xpath '/feed/link[@rel=''next'']'` contains the expression
`/feed/link[@rel='next']`. Double quotes need no escape: `xpath '/feed/link[@rel="next"]'`.

## Input and result

- **Input.** A query reads the current document: the response, an item, or the element of an `each`. dc parses XML
  without namespace processing, so a default namespace (`xmlns="..."`) has no effect, and `/feed/entry` selects the
  entries of an Atom feed. A document with a `DOCTYPE` is refused and fails the step, so no entity is declared and
  nothing outside the document is read. A document that is not XML fails the step with its size and the line and column
  of the parse error, never its content. A binary document, such as a PDF or an image, is never read
  (`query.binary-document`, [api 1](api.md#the-response-body)).
- **A prefix is part of the name.** Without namespace processing, an element written `<ev:event>` is named `ev:event`,
  and a query that uses the prefix, such as `/feed/entry/ev:event`, fails the step. Select such an element by its
  literal name, as in `/feed/entry/*[name()='ev:event']`, written `xpath '/feed/entry/*[name()=''ev:event'']'`.
- **As a split** each node in the resulting node set becomes an [item](../glossary.md#item), a separate document whose
  root is that node. A query on an item therefore starts at the item's root element, as in `/entry/id`. An item is
  stored as that document, serialized as XML with its XML declaration. It keeps the namespace declarations on its own
  elements, but not those of its ancestors. A split that matches nothing yields no item.
- **As a value** the query returns a string. For an element it is the text content, and for an attribute or a text node
  the node's value. A query that matches nothing fails the step. A value query must select a node: an expression whose
  result is a number, a string or a boolean, such as `count(/feed/entry)`, fails the step, and so does a node that has
  no text, such as the document node (`/`) or a comment.
- **A `next` that matches nothing fails.** A feed whose `next` reads the next-page link, as in the example below, fails
  on a page without that link, unlike a feed read with jq or CSS. Such a feed ends at a page without items, which ends
  it before its `next` is read ([api 1](api.md#feeds)).
- **Its expression is never a template.** A `${` in it makes dc refuse the specification (`query.template`). A run
  value is passed to a query only through a binding.
- **A query that fails** at run time fails the step. The message names the expression and the class of the failure,
  never a value from the document.

When only XPath queries read a response, dc sends `Accept: application/xml, text/xml;q=0.9` with the request, unless
the specification sets that header itself ([api 1](api.md#the-headers-dc-adds)).

<!-- generated queries -->
| | |
|---|---|
| Input | the current document: the response, an item or an element of an each |
| Result | As a split, each matched node is an item, a separate document whose root is that node. As a value, a string: the text of an element, or the value of an attribute or a text node; a query that matches nothing fails. |
| Bindings | yes: `with { name }`, read as `$name` |
| Splits | yes: it can be the split of `items` and `each` |
<!-- end generated queries -->

## Bindings

A binding passes a run value to a query. `with { name }` binds the value `name` to the variable of the same name, and
`with { name = other }` binds it to the variable `other`. The query references it as `$name`, as in
`xpath '/feed/entry[id = $wanted]' with { wanted }`.

A bound value keeps its type. A string is an XPath string, a number an XPath number and a boolean an XPath boolean. Any
other value is passed as its string form. XPath has no null, so a query whose bound variable has no value fails the
step. The message names the binding and the variable, never a value.

A secret is never bound: a binding whose variable contains one (a `secret '...'`, or a string or a call that reads one)
fails the step at run time, since a secret is sent only in a request. Validation before the run does not detect this.

A binding's name is a letter or an underscore, followed by letters, digits and underscores (`query.binding-name`). Two
bindings of a query with the same name are `model.duplicate-binding`. A binding on the split of an `each`, or on a
query under it, is refused (`query.binding-out-of-scope`), since that query runs without the run's variables.

## Compile errors

An expression the JDK cannot compile is `query.syntax`. The JDK does not report the error's position, so the
diagnostic has no offsets. For `xpath '/a/b/'` the message is:

```
The XPath query "/a/b/" does not compile: A location step was expected following the '/' or '//' token.
```

An XPath query after another query in a pipeline is `lower.input-not-taken`, because XPath reads the current document
and takes no input.

## Keywords

<!-- generated words -->
| Keyword | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|
| `xpath` | a query | `"xpath" raw [ "with" "{" binding { "," binding } "}" ]` |  | An XPath 1.0 expression evaluated on the current XML document, parsed without namespaces; a document with a DOCTYPE is refused. |
<!-- end generated words -->

## Codes

<!-- generated codes -->
| Code | Meaning |
|---|---|
| `query.syntax` | A query the language cannot parse. |
| `query.not-a-split` | A split of items or each that returns a single value. |
| `query.template` | A ${ in the source of a query: a query is never a template. |
| `lower.input-not-taken` | A query after another in a pipeline, in a language that reads only the current document. |
| `query.binding-name` | A binding whose name the query cannot reference as $name. |
| `query.binding-out-of-scope` | A binding on the split of an each, or on a query under it. |
| `model.duplicate-binding` | Two bindings of a query with the same name. |
<!-- end generated codes -->
