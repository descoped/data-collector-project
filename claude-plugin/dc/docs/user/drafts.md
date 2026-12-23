---
title: "Drafting from an API document"
description: >-
  Make a first specification from an API's own document, an OpenAPI document or an OData $metadata: the draft
  command, its two readers, how to read and act on a draft's comments and warnings, and what each reader takes from
  its format.
order: 9
---

# Drafting from an API document

An API that publishes a document of itself, an OpenAPI document or an OData `$metadata`, says much of what a
[specification](../glossary.md#specification) needs. Data Collector (dc) reads such a document and prints a draft: a
specification with a comment at each place where a person must decide. This guide tells how to make a draft, read it
and run it, and what each reader takes from its format. It is for people who write specifications.
[Collecting from an API](specifications.md) tells how to write one from nothing.

## What a draft is

A document describes one call at a time. A collection is a walk over the API over time: every entry once, a key for
each, a resume after a stop, the changes on a later pass, the cost, and where each credential may go. A document says
some of that and is silent on the rest.

So a draft is a first text, never something dc runs in place of the text. Where the document is silent, the draft says
so in a comment at the place it concerns. Where dc had to choose, the comment says what it chose and why. You read
every comment, act on it and delete it. The text you end with is the specification, and dc never reads the document
again.

dc reads only the file you give it. It fetches nothing the document names: no other document, schema, vocabulary or
URL. It sends no request to the service.

Two [readers of API documents](../glossary.md#reader-of-api-documents) come with the server's image:

| Reader | Format | What it reads |
|---|---|---|
| `openapi` | OpenAPI 3.0 and 3.1, JSON or YAML; not Swagger 2.0 | The paths whose `get` answers a list, their paging, and the logins each requires. |
| `odata` | OData CSDL XML 4.0 and 4.01 | The entity sets and singletons, their keys, versions and changes, and their logins. |

A reader is a [plug-in](../glossary.md#plug-in). A reader of another format is added to the plug-ins' folder as
[Adding plug-ins](operations.md#adding-plug-ins) says, and the command finds it beside these two.

## Draft from an OpenAPI document

Acme publishes an OpenAPI document of its orders API. It is the file `examples/compose/acme/acme-openapi.yaml`, made
for this guide, and it describes what the [Acme stand-in](getting-started.md#how-the-examples-were-run) answers:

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
it lists what it can draft:

```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme/acme-openapi.yaml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
/orders
/v2/orders
```

`/customers/{id}` is not listed, since its answer is one customer and not a list.

### Draft one

`--resource` names the path to draft, `--id` the specification's name and `--topic` its topic. The text goes to
standard output, so it can go to a file. The warnings go to standard error:

```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme/acme-openapi.yaml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document \
    --resource /v2/orders --id AcmeOrdersDraft --topic acme-orders-draft \
    > acme-orders-draft.dc
/document: WARNING draft.no-issuer auth acme-login (issuer): the document gives no issuer of the login acme-login
/document: WARNING draft.no-version orders#0 (key): order has no version
```

The draft, `acme-orders-draft.dc`:

```dc
// A draft by dc from OpenAPI 3.1.0 document (Acme Orders), for /v2/orders. It is for a person to review before it
// runs. Each comment says what the document does not: act on it, then delete it.
// The document does not say how long a token lives, nor whether a redirect leads to a host that wants the credential.
specification AcmeOrdersDraft "Draft: orders of Acme Orders" {
  uses api 1, auth 1, jq 1
  topic "acme-orders-draft"

  // The document says nothing of limits or costs: write the source's (api.md, Limits).
  source "https://api.example.com"

  // Security scheme acme-login: OAuth 2.0's client credentials. Its client id is the setting acme-login.clientId and
  // its secret the secret acme-login-client-secret: names, never values. Bind the secret to the issuer
  // (data.collector.credentials.acme-login-client-secret.issuers) before a run.
  // The document gives only the token URL https://login.example.com/oauth/token: dc reads the issuer's metadata (RFC
  // 8414). Write the issuer here; https://issuer.invalid/ never resolves.
  auth acme-login oauth {
    issuer "https://issuer.invalid/"
    client id setting 'acme-login.clientId'
    client secret "acme-login-client-secret"
    grant client credentials
    scope "orders:read"
  }

  // orders: /v2/orders.
  // Paged by the page number page, chosen by its name, from 1; the feed ends at a page with no order.
  // Changes: the document declares no way to ask what changed. A later run asks the feed's last page again and writes
  // what it gained: a change on an earlier page is not seen. Carry a value to list every order in each pass (api.md,
  // carry).
  // Its items are of the schema Order.
  // Order: the document does not say the order of the listing, nor whether its paging holds while orders change.
  // Completeness: the document does not say whether a listing gives every order.
  // Deletions: the document does not say how a deleted order shows, if at all.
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

The draft passed the check, so the command ended with status `0`. Its warnings are the places where it needs you most.

From a copy of the repository, `just draft examples/compose/acme/acme-openapi.yaml --resource /v2/orders` builds the
image first and then runs the same command. It prints the build's output before the draft, so send the image's
command, not `just draft`, to a file.

### Read the comments and act on them

Each comment of the draft above asks for a decision:

- **The login.** The document gives a token URL and no issuer, so the draft writes `https://issuer.invalid/`, which
  never resolves. Acme's issuer is `https://login.example.com`. The draft names its credentials, a setting for the
  client id and a secret for the client secret. Use the names your operator set up: the Acme setup has the client
  `dc-collector` and the secret `acme-client-secret`, bound to that issuer.
- **The paging.** The draft guessed paging by page number, and ends at a page with no order. The document's
  `OrderPage` has `nextPage`, which is `null` on the last page. Read it: `next page = jq '.nextPage'`. With only its
  login mended, the draft asked for page 4, which the stand-in answers `404`, and the run failed after its attempts.
- **Versions.** An order has no version in the document, so a change to an order is never written again. Acme's
  orders have `updatedAt`, which could be part of the key. This guide keeps the key alone.
- **Limits.** The document says nothing of Acme's limits. Write them in a `limits` block
  ([Being gentle with hosts](limits.md)).

The reviewed text, with the comments deleted:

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

The reviewed text is a specification like any other: check it, then run it as a task
([Collecting from an API](specifications.md)). Run against the stand-in with `PUT /tasks`, as in
[Getting started](getting-started.md#run-it), it got its token and collected every order:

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

The five requests were the issuer's metadata, the token, and the three pages.

## The command

The command starts no server, opens no port and needs no token. It loads the plug-ins as the server does, so a reader
in `/opt/dc/plugins` is found too.

```text
<document> [--service <url>] [--resource <path>]... [--id <ID>] [--topic <topic>] [--reader <name>]
```

The options:

| Option | What it gives |
|---|---|
| `<document>` | The document, a file of at most 64 MiB. |
| `--resource` | A path to draft, as listed. Given twice or more, the draft has a function for each. Without it, the command lists the resources. |
| `--service` | Where the service is, an absolute `http` or `https` URL, in place of an OpenAPI document's first server. An OData draft needs it. |
| `--id` | The specification's name, `DRAFT` when not given: a letter or `_`, then letters, digits, `_` and `-`. |
| `--topic` | The topic, the id in lower case when not given. |
| `--reader` | The reader by its name, `openapi` or `odata`, when the document's first 4,096 bytes do not tell. |

Without `--service` and without a server in the document, the draft has a parameter `service` and the warning
`draft.no-service`. A path with `{name}` takes a value from the task, as a parameter of the draft. Its default is its
own name, since a parameter always has one: give the value on `PUT /tasks`.

The command ends with one of these statuses:

| Status | When |
|---|---|
| `0` | The draft has no error, or the command listed the resources. Warnings are printed. |
| `1` | The draft's check found an error, or the reader refused the document or a resource. |
| `2` | A wrong call: no document, a file it cannot read, an unknown option, no reader for the document. |
| `3` | The draft itself failed: the fault is in dc or the reader. |

A file that no reader knows is a wrong call:

```console
$ docker run --rm -v "$PWD/notes.txt:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
$ echo "exit $?"
/document: no reader knows the document; name one with --reader, of [openapi, odata]
exit 2
```

A draft of more than one resource starts with its first function, so the check warns that the others are not reached
(`check.unreachable-function`): call them from the first, or draft each alone. A draft that needs a value only you
know, such as a client id, is valid with its warnings. It does not run until you give the value.

Not finished: the command writes in the container's character set, which is ASCII, so a letter outside ASCII in a
name or a title of the document is written as `?`, as `Acme Caf? Orders`. Give the encoding before the arguments to
keep it: `java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 @/opt/dc/draft.args ...`.

Not finished: the draft names a parameter after the document (a parameter of a path, a variable of the server, or the
secret of a key in a header) without keeping clear of the names a parameter cannot have: `key`, `limit`,
`read-ahead`, `debug` and `previous`. Such a draft is refused by its check with `check.reserved-name`, and the command
ends with `1`. Rename that parameter, and the places that read it, in the draft.

The server drafts as the command does: `POST /specifications/draft` takes the document as its body
([Draft from an API document](rest-api.md#draft-from-an-api-document)).

## Draft from an OData document

A `$metadata` describes the entity model, and OData's own rules say how its collections page and change. So the OData
reader takes most of what a draft needs as the document declares it. This made-up `$metadata` of the Acme API, the
file `examples/compose/acme/acme-metadata.xml`, declares a set of orders with change tracking, a version by
`UpdatedAt`, and a login by OpenID Connect:

```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme/acme-metadata.xml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
/Orders
/Customers
```

A `$metadata` does not say where the service is, so the draft of `/Orders` names it:

```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme/acme-metadata.xml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document \
    --service https://api.example.com/odata --resource /Orders \
    --id AcmeOrdersOData --topic acme-orders-odata > acme-orders-odata.dc
```

It ended with status `0` and no warning. The draft:

```dc
// A draft by dc from OData 4.01 document (example.acme), for /Orders. It is for a person to review before it runs.
// Each comment says what the document does not: act on it, then delete it.
specification AcmeOrdersOData "Draft: Orders of example.acme" {
  uses api 1, auth 1, jq 1
  topic "acme-orders-odata"

  // The document says nothing of limits or costs: write the source's (api.md, Limits).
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
  // Paged by @nextLink, as the document declares: each page gives the next page's URL, and the last none.
  // Changes: the last page gives @deltaLink, as the document declares, which the pass carries; the next pass asks it
  // for what changed since.
  // Its items are of the type example.acme.Order, of the entity set Orders.
  // Order: a delta has no order.
  // $select is not set: without it a service gives all of Order's structural properties or a default set of them, as
  // it chooses. Name what to store with $select.
  // The service chooses the size of a page; Prefer: odata.maxpagesize=n asks for one.
  // Not expanded: Customer.
  feed Orders "${link}" {
    auth AcmeLogin
    // Asks the service to track the changes: its last page then gives a delta link.
    header Prefer = "odata.track-changes"
    start link = "/odata/Orders"
    // The key is Id, as the document declares.
    // UpdatedAt, as the document declares, makes each version a position of its own; a removed Order, which has none,
    // is written once.
    // Deletions: a removed Order comes with @removed.
    items jq '.value[]' key jq '(.Id | tostring) + "@" + (.UpdatedAt // "deleted" | tostring)' {
      store Order
    }
    next link = jq '."@nextLink"'
    carry link = jq '."@deltaLink"'
    // A delta link the service no longer has is answered 410 Gone: the feed then lists from its start.
    restart when status 410
  }
}
```

The stand-in does not answer OData, so this draft is shown and not run.

## What a draft holds

Both readers write a draft the same way:

- **The source is the service's origin, and each path is written whole**, such as `/odata/Orders`. The links a
  service gives may be whole URLs or paths from its origin, and either way they go to the right place.
- **A feed by what the document declares**: a next link, a cursor, an offset or a page number. A resource with no
  paging is a `get`, asked once.
- **Changes by a delta link**, when the document declares one. The pass [carries](../language/api.md#carried-values)
  the last page's delta link, and the next pass starts from it, so it lists only what changed. A delta link the
  service has forgotten is answered `410 Gone`, and the feed lists from its start again
  ([Starting over](../language/api.md#starting-over)).
- **Without a delta link, a later run asks the feed's last page again** and writes what that page gained, as dc
  resumes every feed that ended ([Resuming](../language/api.md#resuming)). A change on an earlier page is not seen,
  and the comment says so.
- **The key and the version.** A position is the key, and the version when the document gives one, as `key@version`,
  so each version of an entry is written once. A removed entry, which has no version, is `key@deleted`. A key of more
  than one field joins them with `/`.
- **Where the document is silent**, a comment says so: the order of the entries, what to select, the page size, the
  limits and costs.

### How a login of the document is written

The draft writes the names of credentials, never their values. A [setting](../glossary.md#setting) is read from the
key `data.collector.settings.<name>`, and a [secret](../glossary.md#secret) from the secret store by its name. The
operator binds each before a run ([Secrets in a specification](security.md#secrets-in-a-specification)).

| The document's login | The draft |
|---|---|
| OAuth 2.0 client credentials | An `oauth` login: the client id the setting `<login>.clientId`, the secret `<login>-client-secret`, the scopes the document requires. |
| OpenID Connect | The same login, its issuer the discovery URL without `/.well-known/openid-configuration`. The grant is client credentials, which the issuer must allow your client. |
| A key in a header | A header of the source, from a parameter that reads the secret of the scheme's name. |
| HTTP bearer or basic | `Authorization` on the source, from a secret, the same way. |
| A client certificate | The source's `certificate` line, named after the scheme ([Client certificates](security.md#client-certificates)). |
| Other schemes | A person's sign-in, a key in the query or a cookie: not written. A comment says what to write instead, such as a [journey](logins.md). |

An OAuth 2.0 scheme gives a token URL and no issuer, and dc reads an issuer's metadata (RFC 8414), so the draft writes
`https://issuer.invalid/` and warns `draft.no-issuer`. A function uses the first `oauth` login its operation names,
and a comment lists the others. A key or a token in a header goes on the source, so every request sends it: when the
document gives them as alternatives, keep the one your client has. [Logins](logins.md) tells how each login runs.

### The warnings

Each warning has a code and the place in the draft, as a diagnostic of the check has:

| Code | What it says | What to do |
|---|---|---|
| `draft.no-login` | The document declares no login dc can run. | Write the login ([Logins](logins.md)). |
| `draft.login-not-written` | A login of the document is one dc does not write. | Write it as the comment says. |
| `draft.no-issuer` | A client credentials login gives a token URL and no issuer. | Replace `https://issuer.invalid/` with the issuer. |
| `draft.no-service` | Where the service is was not given, nor in the document. | Draft again with `--service`, or give the parameter `service`. |
| `draft.no-key` | The document gives no key of an entry; the draft guesses `id`. | Write the key. |
| `draft.no-version` | An entry has no version: a change is never written again. | Add a value that changes with each change to the key, or accept it. |
| `draft.no-paging` | The document gives no paging; the draft asks once. | Write its paging. |
| `draft.link-header` | The resource pages by its `Link` header, which api's language does not read yet. | See the comment. |
| `draft.no-page-size` | Paged by an offset with no page size; the draft's step is 100. | Write the service's page size. |
| `draft.no-delta` | A delta link that the pages cannot follow; the draft reads no changes. | See the comment. |
| `draft.renamed` | A name of the document is not a name of the language, or a path cannot be written. | Check the comment at the place. |

The draft is then checked as `POST /specifications/validate` checks a specification, and the check's own warnings
follow the draft's.

## What the OpenAPI reader reads

OpenAPI describes each operation, and has no word that says a field is the next page's link or an entry's key. So
the OpenAPI reader takes what a vendor extension declares as the document declaring it, and otherwise what names
suggest. Each comment says which ("as the document declares", "chosen by its name"):

| What | How the reader knows it |
|---|---|
| A resource | A path whose `get` answers `200` or `2XX` with JSON: an array, or an object whose first array holds the items. |
| The paging | What `x-ms-pageable` or `x-speakeasy-pagination` declares, else what names suggest: a cursor, a next link, an offset, a page number, in this order. |
| A cursor | A query parameter such as `cursor`, `after` or `page_token`, and a text field such as `next_cursor` or `nextPageToken`. |
| A next link | A text field such as `next`, `nextLink` or `next_url`, at the top or in an object such as `_links` (HAL's `next.href` too). |
| An offset | A number parameter `offset`, `skip` or `start`. The feed ends at a page with no items. |
| A page number | A number parameter `page` or `page_number`, from its `minimum` or `default`, else 1. |
| The page size | A number parameter such as `limit`, `size`, `per_page` or `top`: the draft asks for its `maximum`, else its `default`. |
| The key | A field `id`, `Id`, `ID`, `uuid`, `_id` or `key`. None gives `draft.no-key`. |
| The version | A field `version`, an object `version` with a number `number`, or a text field `etag`. |
| Changes | None: OpenAPI has no word for them. |
| The logins | The `securitySchemes` the operation requires, else the document's. A document that requires none takes every scheme it defines. |
| The service | `--service`, else the first server, its variables parameters of the draft. |

A response that declares a `Link` header is noted: api's language does not read one yet, so a resource that pages by
it alone is asked once (`draft.link-header`). A comment of each resource lists what OpenAPI cannot say: the order of a
listing, which items it gives without its filters, how a deleted item shows, and the limits, also when the operation
declares a `429`.

The reader refuses a document that is not safe to read, or that it cannot draft from, with a code and the place: a
line and a column, or a JSON pointer of the document's names. It never shows the document's text.

| Code | What it refuses |
|---|---|
| `openapi.malformed` | A document that is not well-formed JSON or YAML, or holds a number or a text longer than the reader reads. |
| `openapi.too-deep` | Objects and arrays nested deeper than 64. |
| `openapi.duplicate-key` | A key twice in one object. |
| `openapi.alias` | A YAML anchor or alias, which can make a small document read as a very large one. |
| `openapi.more-documents` | A YAML stream of more than one document, or text after the JSON document. |
| `openapi.version` | A document that is not OpenAPI 3.0 or 3.1, such as Swagger 2.0. |
| `openapi.remote-reference` | A `$ref` to another document or a URL, when the draft needs what it names. It is never fetched. |
| `openapi.reference` | A `$ref` within the document that points at nothing, or goes round more than 32 times. |
| `openapi.too-complex` | References that make the reader look at far more schemas than the document holds. |
| `openapi.resource` | A resource the document does not have, or whose answer holds no list. |

A document with an anchor in its `info` is refused at once:

```console
$ docker run --rm -v "$PWD/alias.yaml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
$ echo "exit $?"
/document: openapi.alias at line 2, column 7: a YAML anchor or alias is refused: an alias repeats its anchor's value, so a small document can be read as a very large one
exit 1
```

## What the OData reader reads

The OData reader names in each comment whether it took a thing as the document declares it or chose it by a name:

| What | How the reader knows it |
|---|---|
| A resource | A path from the root: an entity set or a singleton, then keys (`{name}`), navigation properties or bound functions, ending at a collection. |
| The items | The array `value` of each page. |
| A next link | `@odata.nextLink` in a 4.0 document, `@nextLink` in 4.01. The service chooses the page size. |
| Changes | `Capabilities.ChangeTracking` on the entity set, or a path that ends in a bound function `delta`. The last page's delta link is carried. |
| Deletions | `@removed` in a delta by function and in a 4.01 document. A 4.0 document's deleted entity has no key, which the comment says. |
| The key | The entity type's key, or that of its nearest base type with one. |
| The version | The first path of `Core.OptimisticConcurrency`, else a text property `eTag` or `etag`. |
| Expansion | The navigation properties, less those `Capabilities.ExpandRestrictions` names, listed as not expanded. |
| The logins | Those of `Authorization.Authorizations` that `Authorization.SecuritySchemes` names, with their scopes. |
| The service | `--service`, since a `$metadata` does not say. |

The list shows each entity set, and `/<set>/delta` where a function `delta` is bound to the set's collection. A longer
path, a key and a navigation property to a collection after the set, is named with `--resource` the same way.

The reader refuses a document that is not safe to read, or a path it cannot draft, with the line and the column, and
never shows the document's text:

- a document that is not well-formed XML;
- a DOCTYPE, so no DTD and no entity is ever read, and an entity reference;
- elements nested deeper than 64;
- a root that is not `edmx:Edmx` of OData, a version other than 4.0 and 4.01, no schema, a second entity container,
  or an element without the name or type it needs;
- a resource that is not a path from the root, or that ends at one entity.

```console
$ docker run --rm -v "$PWD/doctype.xml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
$ echo "exit $?"
/document: line 2, column 41: a DOCTYPE is refused: an OData document has none, and a DTD could name what is outside the document
exit 1
```

A draft here is dc's first version of a specification. It has nothing to do with the draft records of an OData
service that supports drafts (`IsActiveEntity`), which the OData reader treats as any other entity.

## Where to read next

- [Collecting from an API](specifications.md): check a draft, try one page with a dry run, and run it.
- [Logins](logins.md): each kind of login a draft writes.
- [Being gentle with hosts](limits.md): the limits a document does not give.
- [Writing plug-ins](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md#a-reader-of-api-documents): a reader of another format.
