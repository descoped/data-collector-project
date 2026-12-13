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
words a [connector](../glossary.md#connector) reads one product with. It is a [feature](../glossary.md#feature) as the
built-in ones are, with a name and a version, and a text that uses it names it on its
[`uses` line](../glossary.md#uses-line), as in `uses api 1, css 1`. This section is for those who write
specifications with such words.

Each plug-in keeps its own reference in its module, in the folder `docs`, beside its JSON document for tools and its
grammar for editors. All three are written from the plug-in's own tables, as dc's documents are
([The documents of a plug-in's feature](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#the-documents-of-a-plug-ins-feature)). A plug-in
added to [`plugins`](https://github.com/descoped/data-collector-project/tree/master/plugins) with its reference joins this section.

The plug-ins of this repository that add words, each in the server image:

| Reference | Kind | What it is |
|---|---|---|
| [css 1](css.md) | Query language | CSS selectors on the HTML of a page, as a split or as a value, and an attribute read with `::attr(name)`. |
| [browser 1](browser.md) | Fetcher | A page rendered in a headless browser before its steps read it, its options, the page's own requests under dc's guard and host limiter, and the browser session of a journey. |
| [sharepoint 1](sharepoint.md) | Connector | The sites, document libraries, files, lists and pages of SharePoint Online through Microsoft Graph, and who has access to them, how to set it up, and its words. [Collecting with a connector](../user/connectors.md) is the guide to every connector. |

The image's other plug-ins add no words, so they have no reference here: the content stores `rawdata` and
`discarding`, the store of host state `postgres` ([Running dc](../user/operations.md#adding-plug-ins)), and the
OData and OpenAPI readers of API documents (`odata`, `openapi`) ([Drafting from an API document](../user/drafts.md)).

A deployment may load other plug-ins, whose languages are in their own references. A server gives the JSON document of
every feature it has ([The language](../user/rest-api.md#the-language)).
