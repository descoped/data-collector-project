---
title: "Drafting from an API document"
description: >-
  Draft a first specification from an OpenAPI document or an OData $metadata: the draft command, its two readers, how
  to resolve a draft's comments and warnings, and what each reader extracts from its format.
order: 9
---

# Drafting from an API document

An API that publishes a description of itself, an OpenAPI document or an OData `$metadata`, already declares much of
what a [specification](../glossary.md#specification) needs. Data Collector (dc) reads such a document and prints a
draft: a specification with a comment at each location where a person must decide. This guide describes how to create a
draft, review and run it, and what each reader extracts from its format. It is for people who write specifications.
[Collecting from an API](specifications.md) describes how to write one from scratch.

## What a draft is

A document describes one call at a time. A collection traverses the API over time: every entry once, a key for each,
resume after a stop, changes on a later pass, the cost, and where each credential may be sent. A document declares some
of that and omits the rest.

So a draft is a first version of the specification, never something dc runs in its place. Where the document omits a
fact, the draft states this in a comment at the affected line. Where dc had to choose, the comment states what it chose
and why. You read every comment, act on it and delete it. The result is the specification, and dc never reads the
document again.

dc reads only the file you pass to it. It fetches nothing the document references: no other document, schema,
vocabulary or URL. It sends no request to the service.

Two [API document readers](../glossary.md#api-document-reader) come with the server's image:

| Reader | Format | What it reads |
|---|---|---|
| `openapi` | OpenAPI 3.0 and 3.1, JSON or YAML; not Swagger 2.0 | The paths whose `get` returns a list, their pagination, and the logins each requires. |
| `odata` | OData CSDL XML 4.0 and 4.01 | The entity sets and singletons, their keys, versions and changes, and their logins. |

A reader is a [plug-in](../glossary.md#plug-in). To add a reader for another format, put it in the plug-ins folder as
described in [Adding plug-ins](operations.md#adding-plug-ins), and the command finds it beside these two.

## Draft from an OpenAPI document

Acme publishes an OpenAPI document of its orders API. It is the file `examples/compose/acme/acme-openapi.yaml`, written
for this guide, and it describes the responses of the [Acme stand-in](getting-started.md#how-the-examples-were-run):

```yaml
openapi: 3.1.0
info:
  title: Acme Orders
  version: "1"
servers:
  - url: https://api.example.com
paths:
  /orders:
    get:
      summary: The orders, a page at a time
      security: []
      parameters:
        - name: page
          in: query
          schema: {type: integer, minimum: 1}
      responses:
        "200":
          description: A page of orders
          content:
            application/json:
              schema: {$ref: "#/components/schemas/OrderPage"}
  /v2/orders:
    get:
      summary: The same orders, with a token of login.example.com
      security:
        - acme-login: [orders:read]
      parameters:
        - name: page
          in: query
          schema: {type: integer, minimum: 1}
      responses:
        "200":
          description: A page of orders
          content:
            application/json:
              schema: {$ref: "#/components/schemas/OrderPage"}
  /customers/{id}:
    get:
      summary: One customer
      parameters:
        - name: id
          in: path
          required: true
          schema: {type: string}
      responses:
        "200":
          description: The customer
          content:
            application/json:
              schema: {$ref: "#/components/schemas/Customer"}
components:
  schemas:
    OrderPage:
      type: object
      properties:
        orders:
          type: array
          items: {$ref: "#/components/schemas/Order"}
        nextPage: {type: [integer, "null"]}
    Order:
      type: object
      properties:
        id: {type: string}
        status: {type: string, enum: [placed, paid, shipped, delivered]}
        customer: {type: string}
        updatedAt: {type: string, format: date-time}
    Customer:
      type: object
      properties:
        id: {type: string}
        segment: {type: string}
  securitySchemes:
    acme-login:
      type: oauth2
      flows:
        clientCredentials:
          tokenUrl: https://login.example.com/oauth/token
          scopes:
            orders:read: read the orders
```

### List the resources

The draft command is `java` with the arguments in `/opt/dc/draft.args`, in the server's image. Without `--resource`
it lists the resources it can draft:

```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme/acme-openapi.yaml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
/orders
/v2/orders
```

`/customers/{id}` is not listed, since its response is one customer and not a list.

### Draft one

`--resource` names the path to draft, `--id` the specification's name and `--topic` its topic. The specification is
written to standard output, so you can redirect it to a file. The warnings are written to standard error:

```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme/acme-openapi.yaml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document \
    --resource /v2/orders --id AcmeOrdersDraft --topic acme-orders-draft \
    > acme-orders-draft.dc
/document: WARNING draft.no-issuer auth acme-login (issuer): the document declares no issuer for the login acme-login
/document: WARNING draft.no-version orders#0 (key): order has no version
```

The draft, `acme-orders-draft.dc`:

```dc
// A draft by dc from OpenAPI 3.1.0 document (Acme Orders), for /v2/orders. It is for a person to review before it
// runs. Each comment states what the document does not: act on it, then delete it.
// The document does not specify the token lifetime, nor whether a redirect leads to a host that requires the
// credential.
specification AcmeOrdersDraft "Draft: orders of Acme Orders" {
  uses api 1, auth 1, jq 1
  topic "acme-orders-draft"

  // The document declares no limits or costs: write the source's (api.md, Limits).
  source "https://api.example.com"

  // Security scheme acme-login: OAuth 2.0's client credentials. Its client id is the setting acme-login.clientId and
  // its secret the secret acme-login-client-secret: names, never values. Bind the secret to the issuer
  // (data.collector.credentials.acme-login-client-secret.issuers) before a run.
  // The document declares only the token URL https://login.example.com/oauth/token: dc reads the issuer's metadata
  // (RFC 8414). Write the issuer here; https://issuer.invalid/ never resolves.
  auth acme-login oauth {
    issuer "https://issuer.invalid/"
    client id setting 'acme-login.clientId'
    client secret "acme-login-client-secret"
    grant client credentials
    scope "orders:read"
  }

  // orders: /v2/orders.
  // Paged by the page number page, chosen by its name, from 1; the feed ends at a page with no order.
  // Changes: the document declares no way to request what changed. A later run requests the feed's last page again and
  // writes what it gained: a change on an earlier page is not seen. Carry a value to list every order in each pass
  // (api.md, carry).
  // Its items are of the schema Order.
  // Order: the document does not specify the order of the listing, nor whether its paging stays consistent while
  // orders change.
  // Completeness: the document does not specify whether a listing returns every order.
  // Deletions: the document does not specify how a deleted order appears, if at all.
  feed orders "/v2/orders?page=${page}" {
    auth acme-login
    start page = 1
    // The key is id, chosen by its name.
    // order has no version: with the key alone each order is written once, and a change a later pass lists is never
    // written. Add a value that changes with each change.
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = page + 1
  }
}
```

The draft passed validation, so the command exited with status `0`. Its warnings mark the places that most need your
review.

From a clone of the repository, `just draft examples/compose/acme/acme-openapi.yaml --resource /v2/orders` builds the
image first and then runs the same command. It prints the build output before the draft, so redirect the image's
command, not `just draft`, to a file.

### Read the comments and act on them

Each comment in the draft above requires a decision:

- **The login.** The document declares a token URL and no issuer, so the draft writes `https://issuer.invalid/`, which
  never resolves. Acme's issuer is `https://login.example.com`. The draft names its credentials, a setting for the
  client id and a secret for the client secret. Use the names your operator configured: the Acme setup has the client
  `dc-collector` and the secret `acme-client-secret`, bound to that issuer.
- **The pagination.** The draft guessed pagination by page number, and ends at an empty page. The document's
  `OrderPage` has `nextPage`, which is `null` on the last page. Query it: `next page = jq '.nextPage'`. With only the
  login fixed, the draft requested page 4, for which the stand-in returns `404`, and the run failed after its retries.
- **Versions.** An order has no version in the document, so a change to an order is never written again. Acme's
  orders have `updatedAt`, which could be part of the key. This guide uses the key only.
- **Limits.** The document declares none of Acme's limits. Write them in a `limits` block
  ([Rate limits per host](limits.md)).

The reviewed specification, with the comments deleted:

```dc
specification AcmeOrdersDraft "The Acme orders, from their OpenAPI document" {
  uses api 1, auth 1, jq 1
  topic "acme-orders-draft"

  source "https://api.example.com"

  auth acme-login oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client secret "acme-client-secret"
    grant client credentials
    scope "orders:read"
  }

  feed orders "/v2/orders?page=${page}" {
    auth acme-login
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = jq '.nextPage'
  }
}
```

### Run it

The reviewed draft is an ordinary specification: validate it, then run it as a task
([Collecting from an API](specifications.md)). Run against the stand-in with `PUT /tasks`, as in
[Getting started](getting-started.md#run-it), it acquired its token and collected every order:

```json
{
  "status": "COMPLETED",
  "specificationId": "AcmeOrdersDraft",
  "started": "2026-12-13T13:05:29.857Z",
  "ended": "2026-12-13T13:05:29.975Z",
  "requests": 5,
  "published": 12
}
```

The five requests were the issuer's metadata, the token request and the three pages.

## The command

The command starts no server, opens no port and needs no token. It loads the plug-ins as the server does, so it also
finds a reader in `/opt/dc/plugins`.

```text
<document> [--service <url>] [--resource <path>]... [--id <ID>] [--topic <topic>] [--reader <name>]
```

The options:

| Option | Meaning |
|---|---|
| `<document>` | The document, a file of at most 64 MiB. |
| `--resource` | A path to draft, as listed. Given twice or more, the draft has a function for each. Without it, the command lists the resources. |
| `--service` | The service's base URL, an absolute `http` or `https` URL, which replaces an OpenAPI document's first server. An OData draft needs it. |
| `--id` | The specification's name, `DRAFT` by default: a letter or `_`, then letters, digits, `_` and `-`. |
| `--topic` | The topic, by default the id in lower case. |
| `--reader` | The reader's name, `openapi` or `odata`, when the document's first 4,096 bytes do not identify the format. |

Without `--service` and without a server in the document, the draft has a parameter `service` and the warning
`draft.no-service`. A path with `{name}` takes its value from the task, as a parameter of the draft. A parameter always
has a default, so this one's default is its own name: set the value on `PUT /tasks`.

The command exits with one of these statuses:

| Status | When |
|---|---|
| `0` | The draft has no error, or the command listed the resources. Warnings are printed. |
| `1` | Validation of the draft found an error, or the reader refused the document or a resource. |
| `2` | A usage error: no document, an unreadable file, an unknown option, no reader for the document. |
| `3` | Drafting itself failed: the defect is in dc or the reader. |

A file that no reader recognises is a usage error:

```console
$ docker run --rm -v "$PWD/notes.txt:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
$ echo "exit $?"
/document: no API document reader recognizes the document; name one with --reader, of [openapi, odata]
exit 2
```

A draft of several resources starts with its first function, so validation warns that the others are not reached
(`check.unreachable-function`): call them from the first, or draft each separately. A draft that needs a value only you
know, such as a client id, is valid with warnings. It does not run until you set the value.

Not finished: the command writes in the container's character set, which is ASCII, so a non-ASCII letter in a name or a
title of the document is written as `?`, as `Acme Caf? Orders`. To keep it, set the encoding before the arguments:
`java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 @/opt/dc/draft.args ...`.

Not finished: the draft names a parameter after the document (a path parameter, a server variable, or the secret of an
API key in a header) without avoiding the reserved parameter names: `key`, `limit`, `read-ahead`, `debug` and
`previous`. Validation refuses such a draft with `check.reserved-name`, and the command exits with `1`. Rename that
parameter and its references in the draft.

The server drafts as the command does: `POST /specifications/draft` takes the document as its request body
([Draft from an API document](rest-api.md#draft-from-an-api-document)).

## Draft from an OData document

A `$metadata` describes the entity model, and the OData protocol defines how its collections are paginated and report
changes. So the OData reader takes most of what a draft needs from the document's declarations. This fictional
`$metadata` of the Acme API, the file `examples/compose/acme/acme-metadata.xml`, declares a set of orders with change
tracking, a version by `UpdatedAt`, and a login by OpenID Connect:

```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme/acme-metadata.xml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
/Orders
/Customers
```

A `$metadata` does not declare the service URL, so the command for `/Orders` passes it:

```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme/acme-metadata.xml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document \
    --service https://api.example.com/odata --resource /Orders \
    --id AcmeOrdersOData --topic acme-orders-odata > acme-orders-odata.dc
```

It exited with status `0` and no warning. The draft:

```dc
// A draft by dc from OData 4.01 document (example.acme), for /Orders. It is for a person to review before it runs.
// Each comment states what the document does not: act on it, then delete it.
specification AcmeOrdersOData "Draft: Orders of example.acme" {
  uses api 1, auth 1, jq 1
  topic "acme-orders-odata"

  // The document declares no limits or costs: write the source's (api.md, Limits).
  source "https://api.example.com"

  // Security scheme AcmeLogin: OAuth 2.0's client credentials. Its client id is the setting AcmeLogin.clientId and its
  // secret the secret AcmeLogin-client-secret: names, never values. Bind the secret to the issuer
  // (data.collector.credentials.AcmeLogin-client-secret.issuers) before a run.
  auth AcmeLogin oauth {
    issuer "https://login.example.com"
    client id setting 'AcmeLogin.clientId'
    client secret "AcmeLogin-client-secret"
    grant client credentials
    scope "orders:read"
  }

  // Orders: /Orders.
  // Paged by @nextLink, as the document declares: each page returns the next page's URL, and the last none.
  // Changes: the last page returns @deltaLink, as the document declares, which the pass carries; the next pass
  // requests from it what changed since.
  // Its items are of the type example.acme.Order, of the entity set Orders.
  // Order: a delta has no order.
  // $select is not set: without it a service returns all of Order's structural properties or a default set of them, as
  // it chooses. Name what to store with $select.
  // The service chooses the page size; Prefer: odata.maxpagesize=n requests one.
  // Not expanded: Customer.
  feed Orders "${link}" {
    auth AcmeLogin
    // Requests that the service track the changes: its last page then returns a delta link.
    header Prefer = "odata.track-changes"
    start link = "/odata/Orders"
    // The key is Id, as the document declares.
    // UpdatedAt, as the document declares, makes each version its own position; a removed Order, which has none, is
    // written once.
    // Deletions: a removed Order is returned with @removed.
    items jq '.value[]' key jq '(.Id | tostring) + "@" + (.UpdatedAt // "deleted" | tostring)' {
      store Order
    }
    next link = jq '."@nextLink"'
    carry link = jq '."@deltaLink"'
    // A delta link the service no longer has returns 410 Gone: the feed then lists from its start.
    restart when status 410
  }
}
```

The stand-in does not implement OData, so this draft is shown and not run.

## Draft contents

Both readers write a draft the same way:

- **The source is the service's origin, and each path is written in full**, such as `/odata/Orders`. A service's links
  may be absolute URLs or paths from its origin, and both resolve correctly.
- **A feed follows the declared pagination**: a next link, a cursor, an offset or a page number. A resource with no
  pagination is a `get`, requested once.
- **Changes come from a delta link**, when the document declares one. The pass
  [carries](../language/api.md#carried-values) the last page's delta link, and the next pass starts from it, so it
  lists only the changes. When the service has expired a delta link it returns `410 Gone`, and the feed re-lists from
  its start ([Starting over](../language/api.md#starting-over)).
- **Without a delta link, a later run requests the feed's last page again** and writes the entries that page gained, as
  dc resumes every completed feed ([Resuming](../language/api.md#resuming)). A change on an earlier page is not
  detected, and the comment says so.
- **The key and the version.** A position is the key, plus the version when the document declares one, as
  `key@version`, so each version of an entry is written once. A removed entry, which has no version, is `key@deleted`.
  A composite key joins its fields with `/`.
- **Where the document omits a fact**, a comment says so: the order of the entries, what to select, the page size, the
  limits and costs.

### Logins in a draft

The draft writes the names of credentials, never their values. A [setting](../glossary.md#setting) is read from the
key `data.collector.settings.<name>`, and a [secret](../glossary.md#secret) from the secret store by its name. The
operator binds each before a run ([Secrets in a specification](security.md#secrets-in-a-specification)).

| The document's login | The draft |
|---|---|
| OAuth 2.0 client credentials | An `oauth` login: the client id the setting `<login>.clientId`, the secret `<login>-client-secret`, the scopes the document requires. |
| OpenID Connect | The same login, its issuer the discovery URL without `/.well-known/openid-configuration`. The grant is client credentials, which the issuer must allow for your client. |
| A key in a header | A source header, from a parameter that reads the secret with the scheme's name. |
| HTTP bearer or basic | `Authorization` on the source, from a secret, the same way. |
| A client certificate | The source's `certificate` line, named after the scheme ([Client certificates](security.md#client-certificates)). |
| Other schemes | An interactive login, a key in the query or a cookie: not written. A comment says what to write instead, such as a [journey](logins.md). |

An OAuth 2.0 scheme declares a token URL and no issuer, and dc reads the issuer's metadata (RFC 8414), so the draft
writes `https://issuer.invalid/` and warns `draft.no-issuer`. A function uses the first `oauth` login its operation
names, and a comment lists the others. A key or a token in a header is set on the source, so every request sends it:
when the document offers them as alternatives, keep the one your client has. [Logins](logins.md) describes how each
login works.

### The warnings

Each warning has a code and its location in the draft, as a validation diagnostic does:

| Code | Meaning | What to do |
|---|---|---|
| `draft.no-login` | The document declares no login dc can run. | Write the login ([Logins](logins.md)). |
| `draft.login-not-written` | dc does not write one of the document's logins. | Write it as the comment says. |
| `draft.no-issuer` | A client credentials login declares a token URL and no issuer. | Replace `https://issuer.invalid/` with the issuer. |
| `draft.no-service` | The service URL is in neither the options nor the document. | Draft again with `--service`, or set the parameter `service`. |
| `draft.no-key` | The document declares no key for an entry; the draft guesses `id`. | Write the key. |
| `draft.no-version` | An entry has no version: a change is never written again. | Add to the key a value that changes with each change, or accept this. |
| `draft.no-paging` | The document declares no pagination; the draft requests once. | Write the pagination. |
| `draft.link-header` | The resource paginates by its `Link` header, which api's language does not read yet. | See the comment. |
| `draft.no-page-size` | Offset pagination with no page size; the draft's step is 100. | Write the service's page size. |
| `draft.no-delta` | A delta link that the pages cannot follow; the draft reads no changes. | See the comment. |
| `draft.renamed` | A name in the document is not a valid name in the language, or a path cannot be written. | Check the comment at that location. |

The draft is then validated as `POST /specifications/validate` validates a specification, and the validation warnings
follow the draft's.

## What the OpenAPI reader reads

OpenAPI describes each operation, and has no construct that declares a field to be the next page's link or an entry's
key. So the OpenAPI reader treats what a vendor extension declares as declared by the document, and otherwise infers
from names. Each comment states which ("as the document declares", "chosen by its name"):

| What | How the reader identifies it |
|---|---|
| A resource | A path whose `get` returns `200` or `2XX` with JSON: an array, or an object whose first array contains the items. |
| The pagination | What `x-ms-pageable` or `x-speakeasy-pagination` declares, else inferred from names: a cursor, a next link, an offset, a page number, in this order. |
| A cursor | A query parameter such as `cursor`, `after` or `page_token`, and a string field such as `next_cursor` or `nextPageToken`. |
| A next link | A string field such as `next`, `nextLink` or `next_url`, at the top level or in an object such as `_links` (HAL's `next.href` too). |
| An offset | A numeric parameter `offset`, `skip` or `start`. The feed ends at an empty page. |
| A page number | A numeric parameter `page` or `page_number`, from its `minimum` or `default`, else 1. |
| The page size | A numeric parameter such as `limit`, `size`, `per_page` or `top`: the draft requests its `maximum`, else its `default`. |
| The key | A field `id`, `Id`, `ID`, `uuid`, `_id` or `key`. Without one, the reader warns `draft.no-key`. |
| The version | A field `version`, an object `version` with a number `number`, or a string field `etag`. |
| Changes | None: OpenAPI cannot declare them. |
| The logins | The `securitySchemes` the operation requires, else the document's. For a document that requires none, every scheme it defines. |
| The service | `--service`, else the first server, its variables as parameters of the draft. |

The reader notes a response that declares a `Link` header: api's language does not read one yet, so a resource that
paginates only through it is requested once (`draft.link-header`). A comment on each resource lists what OpenAPI cannot
declare: the order of a listing, which items it returns without filters, how a deleted item appears, and the limits,
also when the operation declares a `429`.

The reader refuses a document that is unsafe to parse, or that it cannot draft from, with a code and the location: a
line and a column, or a JSON pointer built from the document's names. It never shows the document's text.

| Code | What it refuses |
|---|---|
| `openapi.malformed` | A document that is not well-formed JSON or YAML, or contains a number or a string longer than the reader accepts. |
| `openapi.too-deep` | Objects and arrays nested deeper than 64. |
| `openapi.duplicate-key` | A duplicate key in one object. |
| `openapi.alias` | A YAML anchor or alias, which can make a small document expand to a very large one. |
| `openapi.more-documents` | A YAML stream of more than one document, or text after the JSON document. |
| `openapi.version` | A document that is not OpenAPI 3.0 or 3.1, such as Swagger 2.0. |
| `openapi.remote-reference` | A `$ref` to another document or a URL, when the draft needs its target. It is never fetched. |
| `openapi.reference` | A `$ref` within the document that resolves to nothing, or follows more than 32 references in a chain. |
| `openapi.too-complex` | References that make the reader visit far more schemas than the document contains. |
| `openapi.resource` | A resource the document does not have, or whose response contains no list. |

A document with an anchor in its `info` is refused immediately:

```console
$ docker run --rm -v "$PWD/alias.yaml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
$ echo "exit $?"
/document: openapi.alias at line 2, column 7: a YAML anchor or alias is refused: an alias repeats its anchor's value, so a small document can be read as a very large one
exit 1
```

## What the OData reader reads

Each comment of the OData reader states whether the document declares the fact or the reader inferred it from a name:

| What | How the reader identifies it |
|---|---|
| A resource | A path from the root: an entity set or a singleton, then keys (`{name}`), navigation properties or bound functions, ending at a collection. |
| The items | The array `value` of each page. |
| A next link | `@odata.nextLink` in a 4.0 document, `@nextLink` in 4.01. The service chooses the page size. |
| Changes | `Capabilities.ChangeTracking` on the entity set, or a path that ends in a bound function `delta`. The last page's delta link is carried. |
| Deletions | `@removed` in a delta by function and in a 4.01 document. A 4.0 document's deleted entity has no key, which the comment says. |
| The key | The entity type's key, or that of its nearest base type with one. |
| The version | The first path of `Core.OptimisticConcurrency`, else a string property `eTag` or `etag`. |
| Expansion | The navigation properties, except those `Capabilities.ExpandRestrictions` names, listed as not expanded. |
| The logins | Those of `Authorization.Authorizations` that `Authorization.SecuritySchemes` names, with their scopes. |
| The service | `--service`, since a `$metadata` does not declare it. |

The list shows each entity set, and `/<set>/delta` where a function `delta` is bound to the set's collection. Name a
longer path, a key and a navigation property to a collection after the set, with `--resource` the same way.

The reader refuses a document that is unsafe to parse, or a path it cannot draft, with the line and the column, and
never shows the document's text:

- a document that is not well-formed XML;
- a DOCTYPE, so no DTD and no entity is ever read, and an entity reference;
- elements nested deeper than 64;
- a root that is not `edmx:Edmx` of OData, a version other than 4.0 and 4.01, no schema, a second entity container,
  or an element without a required name or type;
- a resource that is not a path from the root, or that ends at a single entity.

```console
$ docker run --rm -v "$PWD/doctype.xml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
$ echo "exit $?"
/document: line 2, column 41: a DOCTYPE is refused: an OData document has none, and a DTD could refer to content outside the document
exit 1
```

"Draft" on this page means dc's first version of a specification. It is unrelated to the draft records of an OData
service that supports drafts (`IsActiveEntity`), which the OData reader treats as any other entity.

## Where to read next

- [Collecting from an API](specifications.md): validate a draft, try one page with a dry run, and run it.
- [Logins](logins.md): each kind of login a draft writes.
- [Rate limits per host](limits.md): the limits a document does not declare.
- [Writing plug-ins](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#an-api-document-reader): a reader for another format.
