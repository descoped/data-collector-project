---
title: "Extension languages"
description: >-
  The languages that plug-ins add to the specification language, each a versioned feature with its own reference,
  kept in the plug-in's module.
order: 0
---

# Extension languages

An extension language is the words a [plug-in](../glossary.md#plug-in) adds to the
[specification language](../language/README.md): the queries of a query language, the options of a fetcher, or the
words a connector reads one product with. It is a [feature](../glossary.md#feature) as the built-in ones are, with a
name and a version, and a text that uses it names it on its [`uses` line](../glossary.md#uses-line), as in
`uses api 1, css 1`. Each plug-in keeps its own reference in its module, in the folder `docs`, written from its own
tables as dc's documents are, beside its JSON document for tools and its grammar for editors
([The documents of a plug-in's feature](../developer/plugins.md#the-documents-of-a-plug-ins-feature)). The references
of this section are those of the plug-ins this repository ships, each a module of [`plugins`](../../plugins), and a
plug-in added there with its reference joins the section; each says whether the server image has it. A deployment
may load other plug-ins, whose languages are in their own references, and a server gives the JSON document of every
feature it has ([The language](../user/rest-api.md#the-language)).
