---
title: "Drafting from an API document"
description: >-
  Make a first specification from an API's own document (an OData $metadata or an OpenAPI document): what a draft
  is and is not, the command, and how to read its comments before it runs.
order: 6
section: Write
---

# Drafting from an API document

An API that publishes a document of itself, such as an OData service's `$metadata` or an OpenAPI document, says a
good deal of what a [specification](../glossary.md#specification) needs: the paths of its collections, the key of
each entry, how its pages follow each other, how to ask what changed, and which logins it takes. Data Collector (dc)
can read such a document and write a first specification from it: a draft, for a person to read, change and run. This
document tells how to make a draft, how to read its comments and warnings, and what each reader takes from its
format. It is for people who write specifications.

## What a draft is, and what it is not

A document is the provider's view of one call. A collection is your walk over the API, over time: every entry once,
in an order that holds, a key for each, a resume after a stop, the changes and the deletions on a later pass, the cost,
how long a token or a link lives, and where each credential may go. A document says some of that and is silent on the
rest.

So a draft is dc's text, never something dc runs in place of the text. Where the document is silent on what a
collection needs, the draft says so in a comment at the place it concerns, and where dc had to choose, the comment says
what it chose. Read every comment, act on it, and delete it. The text you end with is the specification; the document
is not read again. [Concepts](concepts.md#drafts-from-an-api-document) tells where a draft stands among the ideas of
dc.

A draft here is dc's first version of a specification. It has nothing to do with the draft records of SAP's
draft-enabled OData services (`IsActiveEntity`), which the OData reader does not treat apart from other entities.

dc reads only the file you give it. It fetches nothing the document names: no other document, schema, vocabulary,
`$ref` to another file or URL, DTD or `edmx:Reference`. It sends no request to the service and runs nothing.

## The formats

| Format | Reader | What it reads |
|---|---|---|
| OData CSDL XML 4.0 and 4.01 (`$metadata`) | `odata` | Entity sets, singletons, their keys and navigation properties; a bound function `delta` that returns a collection of its type; the annotations of the Core, Capabilities and Authorization vocabularies (`OptimisticConcurrency`, `ChangeTracking`, `ExpandRestrictions`, `SecuritySchemes`, `Authorizations`) |
| OpenAPI 3.0 and 3.1, JSON or YAML | `openapi` | The paths whose `get` answers a list (an array, or an object that holds one); their query parameters; the paging a vendor extension declares (`x-ms-pageable`, `x-speakeasy-pagination`) or the names suggest; the `securitySchemes` each requires; the first server and its variables. Swagger 2.0 is not read. |

A reader is a [plug-in](../glossary.md#plug-in), and the image ships both, so nothing is mounted or added. A reader of
another format is a plug-in of its own, added to the plug-ins' folder as [Running dc](operations.md#adding-plug-ins)
says; the command finds it beside these two. How to write one is in
[Writing plug-ins](../developer/plugins.md#a-reader-of-api-documents).

## The command

The image has a command that drafts, beside the server and the [check of specification
files](operations.md#checking-a-specification-file). It is `java` with the arguments in `/opt/dc/draft.args`, so it
works in the distroless image too. It starts no server, opens no port and needs no token. It loads the plug-ins as the
server does, so a reader in `/opt/dc/plugins` is found too.

```text
<document> [--service <url>] [--resource <path>]... [--id <ID>] [--topic <topic>] [--reader <name>]
```

| Option | What it gives |
|---|---|
| `<document>` | The document, a file of at most 64 MiB. |
| `--resource` | A path of the document to draft, as the document's resources are listed (see below); given more than once, the draft has a function for each. Without it, the command lists the resources and drafts nothing. |
| `--service` | Where the service is, an absolute `http` or `https` URL such as `https://graph.microsoft.com/v1.0`. A `$metadata` does not say; an OpenAPI document's first server does, and `--service` takes its place. Without either, or with a value that is not such a URL, the draft has a parameter `service` with a name that never resolves, a comment and the warning `draft.no-service`. A blank value, one longer than 1,000 characters or one with a character that does not show is a wrong call. |
| `--id` | The specification's id, `DRAFT` when not given. It is a name: an ASCII letter or `_`, then ASCII letters, digits, `_` and `-`. |
| `--topic` | The topic; the id in lower case when not given. It cannot be blank. |
| `--reader` | The reader by its name (`odata`, `openapi`), when the document's first bytes do not tell which reader knows it: an OpenAPI document whose `openapi` field is not in its first 4,096 bytes, for one. |

First list what the document has:

```console
$ docker run --rm -v "$PWD/graph.xml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document
/users
/users/delta
/drives
```

A path with `{name}` takes a value from a task, as a parameter of the draft. Its default is its own name as text,
since a parameter of dc always has one: give the value on `PUT /tasks`. A parameter of a path never shares a
parameter the draft made for something else, such as the secret of a login: when its name is taken, the draft names
it otherwise and warns. A collection of a type that has a bound
function `delta` is listed with it, as `/users/delta`. Then draft one:

```console
$ docker run --rm -v "$PWD/graph.xml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document \
    --service https://graph.microsoft.com/v1.0 --resource /users/delta --id GRAPH-USERS > graph-users.dc
/document: WARNING draft.no-login (specification) (logins): the document declares no login
/document: WARNING draft.no-version users#0 (key): user has no version
```

The text alone goes to standard output, so it can go straight to a file. The warnings of the draft and the
[diagnostics](../glossary.md#diagnostic) of its check go to standard error, one a line, the document first. From a
checkout, `just draft graph.xml --service https://graph.microsoft.com/v1.0 --resource /users/delta --id GRAPH-USERS`
builds the image and does the same.

| Exit status | When |
|---|---|
| `0` | The draft has no error. Its warnings are printed. A list of the resources ends with `0` too. |
| `1` | The draft's check found an error, or the reader refused the document or a resource (one line says why, never what the document holds). |
| `2` | A wrong call: no document, a file that is not there, cannot be read or is too large, an unknown option, an option without a value, an `--id` that is not a name, a blank `--topic`, a `--service` that is blank, longer than 1,000 characters or holds a character that does not show, no reader or more than one for the document, a `--reader` no reader has, a configuration that cannot be read, or a plug-in that cannot be loaded. |
| `3` | The draft itself failed. The fault is in dc or the reader. Either the line names the kind of failure alone, or dc cannot print the draft as text and each line is a `print.*` diagnostic with its message. |

```console
$ docker run --rm -v "$PWD/notes.txt:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document; echo "exit $?"
/document: no reader knows the document; name one with --reader, of [openapi, odata]
exit 2
```

Not finished: the command writes its output in the container's character set, which is ASCII, so a letter outside
ASCII in a name or a title of the document is written as `?`, in the draft and in its warnings. Give the encoding
before the arguments, `java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 @/opt/dc/draft.args ...`, to keep
them.

## Reading a draft

This is the draft of Microsoft Graph's users above, from Graph's `$metadata`:

```dc
// A draft by dc from OData 4.0 document (microsoft.graph), for /users/delta. It is for a person to review before it
// runs. Each comment says what the document does not: act on it, then delete it.
specification GRAPH-USERS "Draft: users of microsoft.graph" {
  uses api 1, jq 1
  // The topic is the id in lower case; name another when you draft (--topic).
  topic "graph-users"

  // The document declares no security scheme: this draft has no login, and its requests go without one. Write one
  // (auth.md) and bind its credentials.
  // The document says nothing of limits or costs: write the source's (api.md, Limits).
  source "https://graph.microsoft.com"

  // users: /users/delta.
  // Paged by @odata.nextLink, as the document declares: each page gives the next page's URL, and the last none.
  // Changes: the last page gives @odata.deltaLink, chosen by its name, which the pass carries; the next pass asks it
  // for what changed since.
  // Its items are of the type microsoft.graph.user.
  // The function delta, bound to what is before it and returning a collection of microsoft.graph.user, is read as
  // change tracking: the service's convention, not an annotation of OData.
  // Order: a delta has no order.
  // $select is not set: without it a service gives all of user's structural properties or a default set of them, as it
  // chooses. Name what to store with $select.
  // The service chooses the size of a page; Prefer: odata.maxpagesize=n asks for one.
  // Not expanded: activities, adhocCalls, agreementAcceptances, appRoleAssignments, authentication, calendar,
  // calendarGroups, calendars, calendarView, chats, cloudClipboard, cloudPCs, contactFolders, contacts,
  // createdObjects, dataSecurityAndGovernance, deviceManagementTroubleshootingEvents, directReports,
  // distributionLists, drive and 39 more.
  feed users "${link}" {
    start link = "/v1.0/users/delta"
    // The key is id, as the document declares.
    // user has no version: with the key alone each user is written once, and a change a later pass lists is never
    // written. Add a value that changes with each change.
    // Deletions: a removed user comes with @removed.
    items jq '.value[]' key jq '.id' {
      store user
    }
    next link = jq '."@odata.nextLink"'
    carry link = jq '."@odata.deltaLink"'
    // A delta link the service no longer has is answered 410 Gone: the feed then lists from its start.
    restart when status 410
  }
}
```

What the draft holds, and why:

- **The source is the service's origin, and each path is written whole** (`/v1.0/users/delta`). The links a service
  gives may be whole URLs or paths from its origin; either way they then go to the right place.
- **A feed by its next link.** Each page's link is the next request, and the feed ends at a page without one. A feed
  by a cursor, an offset or a page number is drafted the same way from an OpenAPI document
  ([below](#drafting-from-an-openapi-document)), and a resource with no paging is a `get`, asked once.
- **Without a delta link, a later run asks the feed's last page again** and writes what that page gained, as
  dc resumes every feed that ended ([api.md, Resuming](../language/api.md#resuming)): a change on an earlier page
  is not seen. The comment says so, and that a `carry` ([Carried values](../language/api.md#carried-values)) makes
  each run a new [pass](../glossary.md#pass) that lists everything again. A `get`, a list of one answer, is listed
  again in full and writes what it has not written.
- **Changes by a delta link**, when the document declares change tracking (OData's `Capabilities.ChangeTracking` on
  the entity set) or the collection has a `delta` function. The pass carries the last page's delta link, and the next
  pass starts from it, so it lists only what changed. `Prefer: odata.track-changes` is sent when the document's
  annotation asks for it. A delta link the service has forgotten is answered `410 Gone` (OData 4.01, Part 1,
  11.3.2), and the feed then lists everything again from its start
  ([Starting over](../language/api.md#starting-over)).
- **The key and the version.** A position is the key, and a version when the document gives one, written as
  `key@version`, so that each version of an entry is written once; a removed entry, which has no version, is
  `key@deleted`. A key of more than one field joins them with `/`. Without a version, a change is never written
  again: the comment says so, and you add a value that changes.
- **Logins**, as the next section says. A document that declares none gives a draft without a login.
- **Where the document is silent**, the comment says so: the order of the entries, what to `$select`, the page size,
  the limits and costs of the source ([Limits](../language/api.md#limits)).

### How a login of the document is written

The draft writes the names of credentials, never their values. A [setting](../glossary.md#setting) is read from the
key `data.collector.settings.<name>` ([Configuration](configuration.md#values-a-specification-reads)), and a
[secret](../glossary.md#secret) from the secret store by its name. Each must be bound before a run
([Security](security.md#secrets-in-a-specification)).

| The document's login | The draft |
|---|---|
| OAuth 2.0's client credentials (OpenAPI's `oauth2` with `clientCredentials`, OData's `OAuth2ClientCredentials`) | An `oauth` login whose client id is the setting `<login>.clientId` and whose secret is the secret `<login>-client-secret`, with the scopes the document requires. The document gives a token URL, which the comment names, and dc reads an issuer's metadata, so the issuer is `https://issuer.invalid/` and the draft warns `draft.no-issuer`. Bind the secret to the issuer ([Security](security.md#a-logins-credentials-and-their-issuers)). |
| OpenID Connect (OpenAPI's `openIdConnect`, OData's `OpenIDConnect`) | The same `oauth` login, its issuer the discovery URL without `/.well-known/openid-configuration` (OData's `IssuerUrl`). The document does not say which grant a machine may use; the draft writes client credentials, which the issuer must allow your client. |
| A key in a header (`apiKey`, OData's `ApiKey`) | A header of the source, from a parameter that reads the secret of the scheme's name. Bind the secret to the source's origin. |
| HTTP bearer or basic | `Authorization: Bearer ${name}` or `Basic ${name}` on the source, the same way. The secret of basic holds the user and password as Basic encodes them. |
| A client certificate (OpenAPI 3.1's `mutualTLS`) | The source's `certificate` line, with the scheme's name as the name of the certificate bundle ([Client certificates](security.md#client-certificates)). |
| A person's sign-in (authorization code, implicit, password), a key in the query or a cookie, another HTTP scheme | Not written. A comment says what to write instead, a [journey](logins.md#a-persons-login-through-a-journey) for a person's sign-in, and the draft warns `draft.login-not-written`. |

A function uses the first `oauth` login its operation names, and a comment lists the others. A key or a token in a
header goes on the source, so every request sends it, also one with an `oauth` login: when the document gives them as
alternatives, keep the one your client has. How each login runs is in [Logins](logins.md).

### The warnings

Each warning has a code and the place in the draft, as a diagnostic of the check has.

| Code | What it says | What to do |
|---|---|---|
| `draft.no-login` | The document declares no login dc can run; the requests go without one. | Write the login ([Logins](logins.md)). |
| `draft.login-not-written` | A login of the document is one dc does not write: a person's sign-in, a key in the query or a cookie, or an HTTP scheme other than bearer and basic. | Write it as the comment says, a journey for a person's sign-in. |
| `draft.no-issuer` | A client credentials login gives a token URL and no issuer, or an OpenID Connect URL that is not an `https` discovery URL; dc reads an issuer's metadata (RFC 8414). | Replace `https://issuer.invalid/` with the issuer. |
| `draft.no-service` | Where the service is was neither given nor in the document as an absolute `http` or `https` URL; a `--service` that is not one gives this warning too. | Draft again with `--service` and such a URL, or give the parameter `service`. |
| `draft.no-key` | The document gives no key of an entry; the draft keys it by `id`, a guess. | Write the key. |
| `draft.no-version` | An entry has no version: a change a later pass lists is never written. | Add a value that changes with each change to the key, or accept that a pass writes only new entries. |
| `draft.no-paging` | The document gives no paging of a resource; the draft asks it once. | Write its paging. |
| `draft.link-header` | The resource pages by its `Link` header (RFC 8288), which is not in api's language yet; the draft asks the first page alone. | See the comment. |
| `draft.no-page-size` | Paged by an offset, with no page size; the draft's step is 100, a guess. | Write the service's page size. |
| `draft.no-delta` | Changes come by a delta link, but the pages do not follow by a link it could replace; the draft does not use it, and reads no changes. | See the comment. |
| `draft.renamed` | A name of the document is not a name of the language, or a parameter of a path has the name of one the draft has already, so the draft names it otherwise; or a path it cannot write, which it leaves out. | Check the comment at the place. |

The draft is then checked as `POST /specifications/validate` checks a specification
([Checking a specification file](operations.md#checking-a-specification-file)), and the check's own warnings follow the
draft's. A draft of more than one resource starts with its first function, so the check warns that the others are not
reached (`check.unreachable-function`): call them from the first, or draft each alone. A draft that needs a value only
you know, such as a client id, is valid with its warnings: it will not run until you give it.

Not finished: the draft names a parameter after the document (a parameter of a path, a variable of the server, or the
secret of a key or a token in a header) without keeping clear of the names a parameter cannot have: `key`, `limit`,
`read-ahead`, `debug` and `previous`. A security scheme named `key`, for one, gives a draft that the check refuses with
`check.reserved-name`, and the command ends with `1`. Rename that parameter, and the places that read it, in the
draft.

## Drafting from an OData document

A `$metadata` describes the entity model, and OData's own rules say how its collections page. So the OData reader
(`odata`) takes most of what a draft needs as the document declares it, and names in its comments what it chose by a
name.

| What | How the reader knows it |
|---|---|
| A resource | A path from the service's root, read one segment at a time: an entity set or a singleton, then a key (`{name}`, a parameter of the draft, or a key as written), a navigation property of one entity, or a function bound to what is before it that takes no other parameter. It must end at a collection. The list shows each entity set, and `/<set>/delta` where a function `delta` is bound to the set's collection; a longer path, such as `/drives/{drive}/root/delta`, is named with `--resource` the same way. |
| The items | The array `value` of each page, of the entity type the path ends at. |
| A next link | `@odata.nextLink` in a 4.0 document, `@nextLink` in 4.01, as OData declares it. The service chooses the size of a page. |
| Changes | `Capabilities.ChangeTracking` on the entity set, unless its `Supported` is `false`: the draft sends `Prefer: odata.track-changes`. Or a path that ends in a function `delta` that returns a collection of its own type, chosen by its name. Either way the last page's `@odata.deltaLink` (4.0) or `@deltaLink` (4.01) is carried. A set without either, whose type has a `delta` function, gets a comment that names the path to draft for its changes. |
| Deletions | A removed entry comes with `@removed` in a delta by function, and in a 4.01 document. In a 4.0 document with `ChangeTracking`, a removed entity is an object whose `@odata.context` ends in `$deletedEntity`, with its entity id and not its key: the comment says so, and you write how the key reads it. |
| The key | The entity type's key, or that of its nearest base type that has one. |
| The version | The first path of the entity set's `Core.OptimisticConcurrency`, else a property `eTag` or `etag` of `Edm.String`, chosen by its name. |
| Expansion | The navigation properties, without those the set's `Capabilities.ExpandRestrictions` names, listed in a comment as not expanded. |
| The order | OData orders no set of pages without `$orderby`, which the draft does not set; a delta has no order. A comment says so. |
| The logins | Those of the entity container's `Authorization.Authorizations` that its `Authorization.SecuritySchemes` names, written as [above](#how-a-login-of-the-document-is-written), with the scopes the scheme requires. |
| The service | `--service`, since a `$metadata` does not say. |

The reader refuses a document that is not safe to read, or a path it cannot draft, with the line and the column where
it has them, and never shows the document's text:

- a document that is not well-formed XML, or holds an entity that is not declared;
- a DOCTYPE, so no DTD and no entity is ever read, and an entity reference;
- elements nested deeper than 64;
- a root that is not `edmx:Edmx` of OData's namespace, a version other than 4.0 and 4.01, no schema, a schema without
  a namespace, a second entity container, or an element without a name or a type it needs;
- a resource that is not a path from the root, does not start with an entity set or a singleton, has a segment that
  is neither a navigation property nor a bound function of what is before it, or ends at one entity;
- a name of the document that cannot be in a draft.

```console
$ docker run --rm -v "$PWD/doctype.xml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document; echo "exit $?"
/document: line 2, column 40: a DOCTYPE is refused: an OData document has none, and a DTD could name what is outside the document
exit 1
```

## Drafting from an OpenAPI document

OpenAPI describes each operation, and says nothing of paging, identity or change: no word of it says that a field is
the next page's link or an entry's key. So the OpenAPI reader (`openapi`) takes what a vendor extension declares, as the
document declaring it, and otherwise what names suggest, and the draft says which in each comment ("chosen by its
name"). It reads the bytes it is given and nothing else.

This made-up document has one listing, paged by a cursor, and two security schemes that an operation may use either of:

```yaml
openapi: 3.1.0
info:
  title: Example Orders
  version: "1"
servers:
  - url: https://api.orders.example.test/v1
security:
  - machine: [orders.read]
  - api-key: []
paths:
  /orders:
    get:
      parameters:
        - name: cursor
          in: query
          schema: {type: string}
        - name: limit
          in: query
          schema: {type: integer, maximum: 200}
      responses:
        "200":
          description: A page of orders
          content:
            application/json:
              schema:
                type: object
                properties:
                  orders:
                    type: array
                    items: {$ref: "#/components/schemas/Order"}
                  next_cursor: {type: string}
components:
  schemas:
    Order:
      type: object
      properties:
        id: {type: string}
        etag: {type: string}
  securitySchemes:
    machine:
      type: oauth2
      flows:
        clientCredentials:
          tokenUrl: https://login.orders.example.test/oauth2/token
          scopes: {orders.read: read orders}
    api-key:
      type: apiKey
      in: header
      name: X-Api-Key
```

```console
$ docker run --rm -v "$PWD/orders.yaml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document --resource /orders --id ORDERS > orders.dc
/document: WARNING draft.no-issuer auth machine (issuer): the document gives no issuer of the login machine
```

```dc
// A draft by dc from OpenAPI 3.1.0 document (Example Orders), for /orders. It is for a person to review before it
// runs. Each comment says what the document does not: act on it, then delete it.
// The document does not say how long a token lives, nor whether a redirect leads to a host that wants the credential.
specification ORDERS "Draft: orders of Example Orders" {
  uses api 1, auth 1, jq 1
  // The topic is the id in lower case; name another when you draft (--topic).
  topic "orders"
  parameter api-key = secret 'api-key'

  // Security scheme api-key: the key in the header X-Api-Key, from the secret api-key. Bind it to the source's origin
  // (data.collector.credentials.api-key.origins).
  // The document says nothing of limits or costs: write the source's (api.md, Limits).
  source "https://api.orders.example.test" {
    header X-Api-Key = "${api-key}"
  }

  // Security scheme machine: OAuth 2.0's client credentials. Its client id is the setting machine.clientId and its
  // secret the secret machine-client-secret: names, never values. Bind the secret to the issuer
  // (data.collector.credentials.machine-client-secret.issuers) before a run.
  // The document gives only the token URL https://login.orders.example.test/oauth2/token: dc reads the issuer's
  // metadata (RFC 8414). Write the issuer here; https://issuer.invalid/ never resolves.
  auth machine oauth {
    issuer "https://issuer.invalid/"
    client id setting 'machine.clientId'
    client secret "machine-client-secret"
    grant client credentials
    scope "orders.read"
  }

  // orders: /orders.
  // Paged by the cursor next_cursor, chosen by its name, which the parameter cursor asks the next page with.
  // Changes: the document declares no way to ask what changed. A later run asks the feed's last page again and writes
  // what it gained: a change on an earlier page is not seen. Carry a value to list every order in each pass (api.md,
  // carry).
  // Its items are of the schema Order.
  // Order: the document does not say the order of the listing, nor whether its paging holds while orders change.
  // Completeness: the document does not say whether a listing gives every order.
  // Deletions: the document does not say how a deleted order shows, if at all.
  feed orders "${link}" {
    auth machine
    start link = "/v1/orders?limit=200"
    // The key is id, chosen by its name.
    // etag, chosen by its name, makes each version a position of its own; a removed order, which has none, is written
    // once.
    items jq '.orders[]' key jq '(.id | tostring) + "@" + (.etag // "deleted" | tostring)' {
      store order
    }
    next link = jq 'if .next_cursor then "/v1/orders?limit=200&cursor=" + (.next_cursor | @uri) else null end'
  }
}
```

The document lets the operation use either scheme, and the draft writes both: each request would send the key and the
token. Keep the one your client has, write the issuer, and bind the secret.

| What | How the reader knows it |
|---|---|
| A resource | A path whose `get` answers, with `200` (or `2XX`) and JSON, an array, or an object that holds one: the items are that array, or the object's first array, and a comment names the others. A path whose answer needs a `$ref` to another document is not among the resources. |
| The paging | What `x-ms-pageable` declares, else what `x-speakeasy-pagination` declares, else what names suggest, in this order: a cursor, a next link, an offset, a page number, a `Link` header. |
| A cursor | A query parameter named `cursor`, `after`, `page_token` or alike, and a field of text of the answer named `next_cursor`, `nextPageToken` or alike: the next page is the path with the cursor sent back. The path's parameters reach the query as bindings (`with { name }`). |
| A next link | A field of text of the answer named `next`, `nextLink`, `next_url` or alike, at its top or in an object at most three deep, such as `_links` or `links` (HAL's `next.href` too). |
| An offset | A query parameter of a number named `offset`, `skip` or `start`: `next offset = offset + <size>`; the feed ends at a page with no items. A comment says that a service that gives fewer than asked makes the offset skip some. |
| A page number | A query parameter of a number named `page` or `page_number`, from its `minimum` or its `default`, else 1 with a comment. |
| The page size | A query parameter of a number named `limit`, `size`, `page_size`, `per_page`, `count`, `top` or alike: the draft asks for its `maximum`, else its `default`, as the document declares it. |
| What an extension declares | Microsoft's `x-ms-pageable` (`nextLinkName`, `itemName`) and Speakeasy's `x-speakeasy-pagination` (`url`, `cursor`, `offsetLimit`, its outputs as JSONPaths of names), as the document declares. |
| A `Link` header | A response that declares a `Link` header: api's language does not read one yet, so a resource that pages by it alone is asked once (`draft.link-header`), and one with a body to page by notes the header. |
| The key | A field named `id`, `Id`, `ID`, `uuid`, `_id` or `key`, chosen by its name; none gives `draft.no-key`. |
| The version | A field `version` of a number or text, or an object `version` with a number `number`, else a field `etag` of text, chosen by its name. |
| Changes | None. OpenAPI has no word for them, so a later run of every draft from it lists again, as the comment says. |
| The logins | The `securitySchemes` the operation requires (its `security`, else the document's; a document that requires none takes every scheme it defines), written as [above](#how-a-login-of-the-document-is-written). |
| The service | `--service`, else the first server, its variables parameters of the draft with their defaults. A server that is a path from where the document is served needs `--service`. |

What OpenAPI cannot say is a comment of each resource: the order of a listing without a sort, and whether its paging
holds while items change; which items a listing gives without its filters (the parameters with an enum); how a deleted
item shows; and the limits, also when the operation declares a `429`. Every query parameter the draft does not set is
listed with its values.

### The reader's refusals

The reader refuses a document that is not safe to read, or that it cannot draft from, with a code, the place (a line
and a column, or a JSON pointer of the document's names, `*` for a name that is not a plain one) and why. It never
shows the document's text.

| Code | What it refuses |
|---|---|
| `openapi.malformed` | A document that is not well-formed JSON or YAML (JSON when its first character is `{` or `[`, and YAML in flow style when it begins so and is not JSON), or that holds a number or a text longer than the reader reads. |
| `openapi.too-deep` | Objects and arrays nested deeper than 64. |
| `openapi.duplicate-key` | A key twice in one object, where a parser would choose which value holds. |
| `openapi.alias` | A YAML anchor or alias: an alias repeats what its anchor holds, so a small document can be read as a very large one (the billion laughs). |
| `openapi.more-documents` | A YAML stream of more than one document, or text after the JSON document. |
| `openapi.version` | A document that is not OpenAPI 3.0 or 3.1: Swagger 2.0, another version, or no object. |
| `openapi.remote-reference` | A `$ref` to another document or a URL, when the draft needs what it names. It is never fetched. |
| `openapi.reference` | A `$ref` within the document that is no JSON pointer, points at nothing, or goes round (more than 32 in a row). |
| `openapi.too-complex` | References that make the reader look at more schemas than ten times the values of the document, and at least 100,000: schemas whose `allOf` or properties refer to one another over and over make a small document a very large one, as YAML's aliases can. A listing of the resources is refused too, never given in part. |
| `openapi.resource` | A resource the document does not have, or whose answer holds no list. |

```console
$ docker run --rm -v "$PWD/alias.yaml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document; echo "exit $?"
/document: openapi.alias at line 5, column 9: a YAML anchor or alias is refused: an alias repeats its anchor's value, so a small document can be read as a very large one
exit 1
```

The document is at most 64 MiB, also for a YAML document. A name with a character that does not show (a control
character, a direction mark) is left out of a draft and of the list of resources.

### A draft against what dc already knows

The Confluence collector (`collectors/confluence`) was written by hand from Atlassian's OpenAPI document of the REST
API v2. Atlassian's terms grant no licence to keep a cut of that document, so dc's tests keep a document made up in its
shape, with a notice beside it. A test runs its draft of `GET /pages` against the collector's simulator, beside the
collector's text. The draft gets the feed's shape right: the source and the whole paths, the start with `limit=250`,
the items in `results`, the paging by `_links.next` to the last page, and a key of the id and the version. Given the
status, the sort and the body the collector asks for, and a key with the status, it gives the collector's positions of
pages, the same in the same order. What it cannot know, its comments name:

- the login: the document declares HTTP Basic and OAuth 2.0 by authorization code, so the draft writes Basic from a
  secret and leaves the authorization code to a journey; the collector's client credentials login comes from
  Atlassian's issuer metadata, which the document does not name;
- the source: the document names the site; the collector reads Atlassian's gateway;
- the statuses: without `status` the listing gives the default ones, current and archived;
- the order: without `sort` it is the service's; the collector sorts by `-modified-date`;
- the key: a change of status alone is a position of the collector's own;
- the body and the detail of each page, which the collector asks for;
- later runs: the collector carries the time each run started (`carry since`) and reads what changed since; the draft
  asks its last page again.

## Running it

Once the comments are dealt with, the draft is a specification like any other: check it, then run it as a task
([Writing a specification](specifications.md)). Its parameters (a path's `{name}`, a variable of the server, or
`service`) are given on `PUT /tasks`. Its settings and secrets are set and bound by the operator before the first run
([Security](security.md)).
