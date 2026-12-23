---
title: "jq 1"
description: "Queries in jq on JSON documents: their input and results, bindings and diagnostic codes."
order: 6
---

# jq 1: queries in jq

<!-- generated about -->
| | |
|---|---|
| Feature | `jq` |
| Version | 1 |
| Kind | query-language |
| Uses line | `uses jq 1` |
| JSON document | [`jq-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/jq-1.json) |
<!-- end generated about -->

This document is the reference of `jq 1`, the [query language](../glossary.md#query-language) of JSON. It describes
what a jq query reads, what it returns as a split and as a value, how a run value reaches it through a binding,
and which errors dc reports. It is for people who write specifications that read JSON.

A query in `jq` is a jq program, as [jackson-jq](https://github.com/eiiches/jackson-jq) evaluates it with the function
set of jq 1.6. It reads the current JSON document. The language is built into dc. A specification that writes a jq
query names it on its `uses` line, as in `uses api 1, jq 1`. How a query is used in a pipeline, as a split or as a
value, is in [`api 1`](api.md#queries).

## An example

This specification pages through the orders of the Acme API. The split returns each order of a page, the key is its
`id`, and the next page is the page's `nextPage`:

```dc
specification AcmeOrders "Collect the orders of the Acme API" {
  uses api 1, jq 1
  topic "acme-orders"

  source "https://api.example.com" {
    header accept = "application/json"
  }

  feed orders "/orders?page=${page}" {
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = jq '.nextPage'
  }
}
```

It is `examples/compose/acme/acme-orders.dc`, which [Getting started](../user/getting-started.md) runs against the
Acme stand-in. The [collectors](https://github.com/descoped/data-collector-project/blob/master/collectors/README.md) read real sources with jq.

## Grammar

A term of a query ([api 1](api.md#grammar)):

```ebnf
term       = "jq" raw [ "with" "{" binding { "," binding } "}" ] ;
```

The raw literal is the jq program. A `'` in it is written `''`, as in every raw literal
([Raw literals](core.md#raw-literals)).

## Input and result

- **It reads** the current document: the response, an item, or the element of an `each`. A response or a file parsed
  from its bytes must be a JSON object at the top level. A top-level array fails the step, with the size and the kind of
  the document in the message. The term `json-items` of `api` splits such an array ([api 1](api.md#queries)). A
  document that is not JSON fails the step with its size and the line and column of the parse error, never its content.
  A binary document, such as a PDF or an image, is never read (`query.binary-document`,
  [api 1](api.md#the-response-body)).
- **As a split** every result of the program is an [item](../glossary.md#item), in jq's output order. An empty
  object produces no item. A split reads a JSON object only. An item or an element of an `each` that is an array, a
  string or a number cannot be split again, and the step fails.
- **As a value** the first result is used, with its type. A whole number is a whole number, also one written `2.0`.
  Any other number is a decimal. A boolean is a boolean, a string is text, and JSON's `null` is nothing. An object or
  an array yields nothing, and dc logs an error that names the query and the result's type. A program with no
  result yields nothing.
- **Its text is never a template.** A `${` in it rejects the specification (`query.template`), also inside a string
  of the program. A run value reaches a query only through a binding.
- **A query that fails** at run time fails the step. The message names the query, the class of jq's failure, the
  document kind and its number of elements, and never shows a value from the document.

Where a value is written into a text, as in `"${size}"`, a whole number is written without a fraction. A size of
`2.0` in the document is written `2`, and `1.5` stays `1.5`
([String conversion](core.md#string-conversion)).

When only jq queries read a response, dc sends `Accept: application/json` with the request, unless the specification
sets that header itself ([api 1](api.md#the-headers-dc-adds)).

<!-- generated queries -->
| | |
|---|---|
| Input | the current document: the response, an item or an element of an each |
| Result | As a split, each result is an item. As a value, the first result: a whole number as a whole number (also one written 2.0), any other number as a decimal, a boolean as a boolean, a string as a string, and null, an object or an array as no value. |
| Bindings | yes: `with { name }`, read as `$name` |
| Splits | yes: it can be the split of `items` and `each` |
<!-- end generated queries -->

## Bindings

A binding passes a run value to a query. `with { name }` binds the name `name` to the variable of that name, and
`with { name = other }` binds it to the variable `other`. The query reads it as `$name`.

A bound value keeps its type. A text is a JSON string, a number a JSON number, a boolean a JSON boolean, a JSON value
itself, and nothing is JSON's `null`. Any other value is passed as its text. A secret is never bound: a binding whose
variable holds one (a `secret '...'`, or a text or a call that reads one) fails the step at run time, since a secret
goes only into a request. Validation before the run does not catch it.

A binding's name is a letter or an underscore, followed by letters, digits and underscores
(`query.binding-name`), because jq reads `$a-b` as a subtraction. Two bindings of a query with the same name are
`model.duplicate-binding`. A binding on the split of an `each`, or on a query under it, is rejected
(`query.binding-out-of-scope`), since that query runs without the run's variables.

This specification looks up a folder's id by its path, which a parameter supplies through a binding, and stores the
files of that folder with their names:

```dc
specification FOLDERS "The files of one folder" {
  uses api 1, jq 1
  topic "folders"
  parameter root = "/Home/reports"

  source "https://files.example.com/api"

  get folders "/folders" {
    call files(folderId = jq '.[] | select(.path == $root).id' with { root })
  }

  get files(folderId) "/folders/${folderId}/files" {
    items jq '.items[]' key jq '.id' {
      var name = jq '.name'
      store file with {
        name = "${name}"
      }
    }
  }
}
```

## Compile errors

A query that jq cannot compile is `query.syntax`. The diagnostic points at the character jq reports, or at the end of
the text when the program ends prematurely. For `jq '.a |'` the message is:

```
The jq query ".a |" does not compile: Encountered "<EOF>" at line 1, column 4.
```

A jq query after another query in a pipeline is `lower.input-not-taken`, because jq reads the current document and
takes no input.

## Keywords

<!-- generated words -->
| Keyword | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|
| `jq` | a query | `"jq" raw [ "with" "{" binding { "," binding } "}" ]` |  | A jq program, run by jackson-jq with the jq 1.6 function set, on the current JSON document. The document must be a JSON object at the top level; json-items splits an array. |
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
