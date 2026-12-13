---
title: "jq 1"
description: "Queries in jq on JSON documents: what a query reads and gives, its bindings and its codes."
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
| JSON document | [`jq-1.json`](jq-1.json) |
<!-- end generated about -->

This document is the reference of `jq 1`, the [query language](../glossary.md#query-language) of JSON. It tells
what a jq query reads, what it gives as a split and as a value, how a value of the run reaches it through a binding,
and which mistakes dc reports. It is for people who write specifications that read JSON.

A query in `jq` is a jq program, as [jackson-jq](https://github.com/eiiches/jackson-jq) reads it with the function
set of jq 1.6. It reads the JSON document at hand. The language is built into dc. A text that writes a jq query names
it on its `uses` line, as in `uses api 1, jq 1`. How a query is used in a pipeline, as a split or as a value, is in
[`api 1`](api.md#queries).

## Grammar

A term of a query ([api 1](api.md#grammar)):

```ebnf
term       = "jq" raw [ "with" "{" binding { "," binding } "}" ] ;
```

The raw literal is the jq program. A `'` in it is written `''`, as in every raw literal
([Raw literals](core.md#raw-literals)).

## What a query reads and gives

- **It reads** the document at hand: the response, an item, or the element of an `each`. A response or a file read
  from its bytes must be a JSON object at the top. An array at the top fails the step, with the size and the kind of
  the document in the message. The term `json-items` of `api` splits such an array ([api 1](api.md#queries)). A
  document that is not JSON fails the step with its size and the line and column of the fault, never its content.
  A binary document, such as a PDF or an image, is never read (`query.binary-document`,
  [api 1](api.md#the-body-of-an-answer)).
- **As a split** every result of the program is an [item](../glossary.md#item), in the order jq gives them. An empty
  object gives no item. A split reads a JSON object only. An item or an element of an `each` that is an array, a
  string or a number cannot be split again, and the step fails.
- **As a value** the first result is used, with its type. A whole number is a whole number, also one written `2.0`.
  Any other number is a decimal. A boolean is a boolean, a string is text, and JSON's `null` is nothing. An object or
  an array gives nothing, and dc logs an error that names the query and the kind of the result. A program that gives
  no result gives nothing.
- **Its text is never a template.** A `${` in it refuses the specification (`query.template`), also inside a string
  of the program. A value of the run reaches a query only through a binding.
- **A query that fails** when it runs fails the step. The message names the query, the class of jq's failure, the
  kind of the document and its number of elements, and never shows a value of the document.

Where a value is written into a text, as in `"${size}"`, a whole number is written without a fraction. A size of
`2.0` in the document is written `2`, and `1.5` stays `1.5`
([How a value is written into a text](core.md#how-a-value-is-written-into-a-text)).

When jq queries are all that read a response, dc sends `Accept: application/json` with the request, unless the text
sets that header itself ([api 1](api.md#the-headers-dc-adds)).

<!-- generated queries -->
| | |
|---|---|
| Reads | the document at hand: the response, an item or the element of an each |
| Gives | As a split, each result is an item. As a value, the first result: a whole number as a whole number (also one written 2.0), any other number as a decimal, a boolean as a boolean, a string as text, and null, an object or an array as nothing. |
| Bindings | yes: `with { name }`, read as `$name` |
| Splits | yes: it can be the split of `items` and `each` |
<!-- end generated queries -->

## Bindings

A binding gives a query a value of the run. `with { name }` binds the name `name` to the variable of that name, and
`with { name = other }` binds it to the variable `other`. The query reads it as `$name`.

A bound value keeps its type. A text is a JSON string, a number a JSON number, a boolean a JSON boolean, a JSON value
itself, and nothing is JSON's `null`. Any other value is given as its text. A secret is never bound: a binding whose
variable holds one (a `secret '...'`, or a text or a call that reads one) fails the step when it runs, since a secret
goes only into a request. The check before the run does not catch it.

A binding's name is a letter or an underscore, followed by letters, digits and underscores
(`query.binding-name`), because jq reads `$a-b` as a subtraction. Two bindings of a query with the same name are
`model.duplicate-binding`. A binding on the split of an `each`, or on a query under it, is refused
(`query.binding-out-of-scope`), since that query runs without the run's variables.

## A query that does not compile

A query that jq cannot compile is `query.syntax`. The diagnostic points at the character jq names, or at the end of
the text when the program ends too soon. For `jq '.a |'` the message is:

```
The jq query ".a |" does not compile: Encountered "<EOF>" at line 1, column 4.
```

A jq query after another query in a pipeline is `lower.input-not-taken`, because jq reads the document at hand and
takes no input.

## Examples

This specification pages through the units of Enhetsregisteret. The split gives each unit of a page, the key is its
organisation number, and the next page is the number of this one plus one:

```dc
specification Enhetsregisteret "Collect enhetsregiseret" {
  uses api 1, jq 1
  topic "enhetsregister"

  source "https://data.brreg.no/enhetsregisteret/api" {
    header accept = "application/json"
  }

  feed enheter "/enheter/?page=${page}&size=20" {
    start page = 0
    items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
      store enhet
    }
    next page = jq '.page.number' + 1
  }
}
```

This one finds the id of a folder by its path, which a parameter gives through a binding, and stores the files of
that folder with their names:

```dc
specification FOLDERS "The files of one folder" {
  uses api 1, jq 1
  topic "folders"
  parameter rootFolder = "/Home/reports"

  source "https://files.example.org/api"

  get folders "/folders" {
    call files(folderId = jq '.items[] | select(.path == $rootFolder) | .id' with { rootFolder })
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

The first is [`enhetsregisteret-test-spec.dc`](../../collectors/brreg/specs/enhetsregisteret-test-spec.dc), the
Brreg collector's, and the binding is the one of
[`moveit-test-spec.dc`](../../collectors/moveit/specs/moveit-test-spec.dc), the MOVEit collector's.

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
