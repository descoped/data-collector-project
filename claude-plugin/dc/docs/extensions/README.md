---
title: "Extension languages"
description: >-
  The languages that plug-ins add to the specification language, each a versioned feature with its own reference,
  kept in the plug-in's module.
order: 0
---

# Extension languages

An extension language is the set of keywords a [plug-in](../glossary.md#plug-in) adds to the
[specification language](../language/README.md): the queries of a query language, the options of a fetcher, or the
keywords a [connector](../glossary.md#connector) uses to read one product. It is a [feature](../glossary.md#feature)
like the built-in ones, with a name and a version, and a specification that uses it declares it on its
[`uses` line](../glossary.md#uses-line), as in `uses api 1, css 1`. This section is for authors of specifications that
use such keywords.

Each plug-in has its own reference in its module, in the folder `docs`, beside its JSON document for tools and its
grammar for editors. All three are generated from the plug-in's own tables, as dc's documents are
([A plug-in feature's documents](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#a-plug-in-features-documents)). A plug-in
added to [`plugins`](https://github.com/descoped/data-collector-project/tree/master/plugins) with its reference joins this section.

The plug-ins of this repository that add keywords, each in the server image:

| Reference | Kind | What it is |
|---|---|---|
| [css 1](css.md) | Query language | CSS selectors on the HTML of a page, as a split or as a value, and an attribute read with `::attr(name)`. |
| [browser 1](browser.md) | Fetcher | A page rendered in a headless browser before its steps read it, its options, the page's own requests under dc's guard and host limiter, and the browser session of a journey. |
| [sharepoint 1](sharepoint.md) | Connector | The sites, document libraries, files, lists and pages of SharePoint Online through Microsoft Graph, their permissions, how to set it up, and its keywords. [Collecting with a connector](../user/connectors.md) is the guide to every connector. |

The image's other plug-ins add no keywords, so they have no reference here: the content stores `rawdata` and
`discarding`, the host state store `postgres` ([Running dc](../user/operations.md#adding-plug-ins)), and the
OData and OpenAPI API document readers (`odata`, `openapi`) ([Drafting from an API document](../user/drafts.md)).

A deployment may load other plug-ins, whose languages are in their own references. A server returns the JSON document
of every feature it has ([The language](../user/rest-api.md#the-language)).
