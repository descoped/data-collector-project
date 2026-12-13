---
title: "xpath 1"
description: "Queries in XPath 1.0 on XML documents: what a query reads and gives, its bindings and its codes."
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

This document is the reference of `xpath 1`, the [query language](../glossary.md#query-language) of XML. It tells
how dc parses the document a query reads, what a query gives as a split and as a value, how a value of the run
reaches it through a binding, and which mistakes dc reports. It is for people who write specifications that read
XML, such as an Atom feed.

A query in `xpath` is an XPath 1.0 expression, as the JDK reads it, on the XML document at hand. The language is
built into dc. A text that writes an XPath query names it on its `uses` line, as in `uses api 1, xpath 1`. How a
query is used in a pipeline, as a split or as a value, is in [`api 1`](api.md#queries).

## An example

This specification reads the events of the Acme API's orders, an Atom feed. Each entry is an item, keyed by its
sequence number. The kind of the event is an attribute, stored in the item's state. The next page is the sequence
number in the feed's link to the next page, which a [regular expression](regex.md) takes out of the URL:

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

On this page the feed has two items, with the positions `1` and `2` and the kinds `paid` and `shipped`, and its next
`seq` is `3`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<feed xmlns="http://www.w3.org/2005/Atom">
  <link rel="next" href="https://api.example.com/events?seq=3&amp;size=2"/>
  <entry><id>a</id><content><event kind="paid"><sequence>1</sequence></event></content></entry>
  <entry><id>b</id><content><event kind="shipped"><sequence>2</sequence></event></content></entry>
</feed>
```

The [collectors](https://github.com/descoped/data-collector-project/blob/master/collectors/README.md) read XML feeds of real sources with XPath.

## Grammar

A term of a query ([api 1](api.md#grammar)):

```ebnf
term       = "xpath" raw [ "with" "{" binding { "," binding } "}" ] ;
```

The raw literal is the expression. A `'` in it is written `''`, as in every raw literal
([Raw literals](core.md#raw-literals)), so `xpath '/feed/link[@rel=''next'']'` holds the expression
`/feed/link[@rel='next']`. Double quotes need no escape: `xpath '/feed/link[@rel="next"]'`.

## What a query reads and gives

- **It reads** the document at hand: the response, an item, or the element of an `each`. dc parses XML without
  namespaces, so a default namespace (`xmlns="..."`) changes nothing, and `/feed/entry` finds the entries of an Atom
  feed. A document with a `DOCTYPE` is refused and fails the step, so no entity is declared and nothing outside the
  document is read. A document that is not XML fails the step with its size and the line and column of the fault,
  never its content. A binary document, such as a PDF or an image, is never read (`query.binary-document`,
  [api 1](api.md#the-body-of-an-answer)).
- **A prefix is part of the name.** Without namespaces, an element written `<ev:event>` is named `ev:event`, and a
  query that writes the prefix, such as `/feed/entry/ev:event`, fails the step. Such an element is found by its name
  as written, as in `/feed/entry/*[name()='ev:event']`, written `xpath '/feed/entry/*[name()=''ev:event'']'`.
- **As a split** each node found becomes an [item](../glossary.md#item), a document of its own whose root is that
  node. A query on an item therefore starts at the item's root element, as in `/entry/id`. An item is stored as that
  document, written as XML with its XML declaration. It keeps the namespace declarations written on its own elements,
  and not those of the elements above it. A split that finds nothing gives no item.
- **As a value** the query gives text. An element gives its text content, and an attribute or a text node its value.
  A query that finds nothing fails the step. A query must find a node: an expression whose result is a number, a
  string or a boolean, such as `count(/feed/entry)`, fails the step, and so does a node that has no text, such as the
  document itself (`/`) or a comment.
- **A `next` that finds nothing fails.** A feed whose `next` reads the link to the next page, as in the example
  below, fails on a page without that link, unlike one read with jq or CSS. Such a feed ends at a page without items,
  which ends it before its `next` is read ([api 1](api.md#feeds)).
- **Its text is never a template.** A `${` in it refuses the specification (`query.template`). A value of the run
  reaches a query only through a binding.
- **A query that fails** when it runs fails the step. The message names the expression and the class of the
  failure, never a value of the document.

When XPath queries are all that read a response, dc sends `Accept: application/xml, text/xml;q=0.9` with the
request, unless the text sets that header itself ([api 1](api.md#the-headers-dc-adds)).

<!-- generated queries -->
| | |
|---|---|
| Reads | the document at hand: the response, an item or the element of an each |
| Gives | As a split, each node found is an item, a document of its own whose root is that node. As a value, text: the text of an element, or the value of an attribute or a text node; a query that finds nothing fails. |
| Bindings | yes: `with { name }`, read as `$name` |
| Splits | yes: it can be the split of `items` and `each` |
<!-- end generated queries -->

## Bindings

A binding gives a query a value of the run. `with { name }` binds the name `name` to the variable of that name, and
`with { name = other }` binds it to the variable `other`. The query reads it as `$name`, as in
`xpath '/feed/entry[id = $wanted]' with { wanted }`.

A bound value keeps its type. A text is an XPath string, a number an XPath number and a boolean an XPath boolean. Any
other value is given as its text. XPath has no null, so a query whose bound variable holds nothing fails the step.
The message names the binding and the variable, never a value.

A secret is never bound: a binding whose variable
holds one (a `secret '...'`, or a text or a call that reads one) fails the step when it runs, since a secret goes only
into a request. The check before the run does not catch it.

A binding's name is a letter or an underscore, followed by letters, digits and underscores
(`query.binding-name`). Two bindings of a query with the same name are `model.duplicate-binding`. A binding on the
split of an `each`, or on a query under it, is refused (`query.binding-out-of-scope`), since that query runs without
the run's variables.

## A query that does not compile

An expression the JDK cannot compile is `query.syntax`. The JDK does not say where the fault is, so the diagnostic
has no offsets. For `xpath '/a/b/'` the message is:

```
The XPath query "/a/b/" does not compile: A location step was expected following the '/' or '//' token.
```

An XPath query after another query in a pipeline is `lower.input-not-taken`, because XPath reads the document at
hand and takes no input.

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
