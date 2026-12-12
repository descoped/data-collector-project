---
title: "Drafting from an API document"
description: >-
  Make a first specification from an API's own document (an OData $metadata or an OpenAPI document): what a draft
  is and is not, the command, and how to read its comments before it runs.
order: 4
section: Write
---

# Drafting from an API document

An API that publishes a document of itself, such as an OData service's `$metadata` or an OpenAPI document, says a
good deal of what a [specification](../glossary.md#specification) needs: the paths of its collections, the key of
each entry, how its pages follow each other, how to ask what changed, and which logins it takes. Data Collector (dc)
can read such a document and write a first specification from it: a draft, for a person to read, change and run.

## What a draft is, and what it is not

A document is the provider's view of one call. A collection is your walk over the API, over time: every entry once,
in an order that holds, a key for each, a resume after a stop, the changes and the deletions on a later pass, the cost,
how long a token or a link lives, and where each credential may go. A document says some of that and is silent on the
rest.

So a draft is dc's text, never something dc runs in place of the text. Where the document is silent on what a
collection needs, the draft says so in a comment at the place it concerns, and where dc had to choose, the comment says
what it chose. Read every comment, act on it, and delete it. The text you end with is the specification; the document
is not read again.

dc reads only the file you give it. It fetches nothing the document names (no other document, schema or vocabulary),
and runs nothing.

## The formats

| Format | Reader | What it reads |
|---|---|---|
| OData CSDL XML 4.0 and 4.01 (`$metadata`) | `odata` | Entity sets, singletons, their keys and navigation properties; a bound function `delta` that returns a collection of its type; the annotations of the Core, Capabilities and Authorization vocabularies (`ChangeTracking`, `OptimisticConcurrency`, `ExpandRestrictions`, `SecuritySchemes`, `Authorizations`) |
| OpenAPI 3.0 and 3.1, JSON or YAML | `openapi` | The paths whose `get` answers a list (an array, or an object that holds one); their query parameters; the paging a vendor extension declares (`x-ms-pageable`, `x-speakeasy-pagination`) or the names suggest; the `securitySchemes` each requires; the first server and its variables. Swagger 2.0 is not read. |

A reader is a [plug-in](../glossary.md#plug-in), and the image ships none: add a reader to the plug-ins' folder as
[Running dc](operations.md#adding-plug-ins) says, built from this repository. The reader `odata` is its jar alone; the
reader `openapi` brings Jackson's YAML module and SnakeYAML, which dc does not have, beside its jar (its build copies
them to `target/plugin-libraries`):

```sh
./mvnw package -pl plugins/data-collector-draft-odata,plugins/data-collector-draft-openapi -am -DskipTests
mkdir -p dc-plugins/draft-odata dc-plugins/draft-openapi
cp plugins/data-collector-draft-odata/target/data-collector-draft-odata-*.jar dc-plugins/draft-odata/
cp plugins/data-collector-draft-openapi/target/data-collector-draft-openapi-*.jar \
   plugins/data-collector-draft-openapi/target/plugin-libraries/*.jar dc-plugins/draft-openapi/
```

## The command

The image has a command that drafts, beside the server and the [check of specification
files](operations.md#checking-a-specification-file). It is `java` with the arguments in `/opt/dc/draft.args`, so it
works in the distroless image too. It starts no server and opens no port.

```text
<document> [--service <url>] [--resource <path>]... [--id <ID>] [--topic <topic>] [--reader <name>]
```

| Option | What it gives |
|---|---|
| `<document>` | The document, a file of at most 64 MiB. |
| `--resource` | A path of the document to draft, as the document's resources are listed (see below); given more than once, the draft has a function for each. Without it, the command lists the resources and drafts nothing. |
| `--service` | Where the service is, such as `https://graph.microsoft.com/v1.0`. A `$metadata` does not say; an OpenAPI document's first server does, and `--service` takes its place. Without either, the draft has a parameter `service` with a name that never resolves, and a comment. |
| `--id` | The specification's id, `DRAFT` when not given. |
| `--topic` | The topic; the id in lower case when not given. |
| `--reader` | The reader by its name (`odata`, `openapi`), when the document's first bytes do not tell which reader knows it: an OpenAPI document whose `openapi` field is not in its first 4,096 bytes, for one. |

First list what the document has:

```console
$ docker run --rm -v "$PWD/graph.xml:/document:ro" -v "$PWD/dc-plugins:/opt/dc/plugins:ro" \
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
$ docker run --rm -v "$PWD/graph.xml:/document:ro" -v "$PWD/dc-plugins:/opt/dc/plugins:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document \
    --service https://graph.microsoft.com/v1.0 --resource /users/delta --id GRAPH-USERS > graph-users.dc
/document: WARNING draft.no-login (specification) (logins): the document declares no login
/document: WARNING draft.no-version users#0 (key): user has no version
```

The text alone goes to standard output, so it can go straight to a file. The warnings of the draft and the
[diagnostics](../glossary.md#diagnostic) of its check go to standard error, one a line, the document first. From a
checkout, `just draft graph.xml --service https://graph.microsoft.com/v1.0 --resource /users/delta --id GRAPH-USERS`
builds the image and the reader and does the same.

| Exit status | When |
|---|---|
| `0` | The draft has no error. Its warnings are printed. |
| `1` | The draft's check found an error, or the reader refused the document or a resource (one line says why, never what the document holds). |
| `2` | A wrong call: no document, a file that is not there, cannot be read or is too large, an unknown option, no reader or more than one for the document, or a plug-in that cannot be loaded. |
| `3` | The draft itself failed. The fault is in dc or the reader; the line names the kind of failure alone. |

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
- **A feed by its next link.** Each page's link is the next request, and the feed ends at a page without one.
- **Without a delta link, a later run asks the feed's last page again** and writes what that page gained, as
  dc resumes every feed that ended ([api.md, Resuming](../language/api.md#resuming)): a change on an earlier page
  is not seen. The comment says so, and that a `carry` makes each run a new pass that lists everything again. A
  `get`, a list of one answer, is listed again in full and writes what it has not written.
- **Changes by a delta link**, when the document declares change tracking (OData's `Capabilities.ChangeTracking` on
  the entity set) or the collection has a `delta` function. The pass carries the last page's delta link, and the next
  pass starts from it, so it lists only what changed. `Prefer: odata.track-changes` is sent when the document's
  annotation asks for it. A delta link the service has forgotten is answered `410 Gone` (OData 4.01, Part 1,
  11.3.2), and the feed then lists everything again from its start.
- **The key and the version.** A position is the key, and a version when the document gives one
  (`Core.OptimisticConcurrency`, or a property `eTag`, chosen by its name), written as `key@version`, so that each
  version of an entry is written once; a removed entry, which has no version, is `key@deleted`. Without a version, a
  change is never written again: the comment says so, and you add a value that changes.
- **Logins.** A client credentials login of the document is an `oauth` login whose client id is a
  [setting](configuration.md) and whose secret is a secret's name, never a value: `<login>.clientId` and
  `<login>-client-secret`. Bind the secret to its issuer before a run ([Logins](logins.md)). A sign-in of a person, a
  key in the query or a cookie is not written; a comment says what to write instead. A document that declares none
  gives a draft without a login.
- **Where the document is silent**, the comment says so: the order of the entries, what to `$select`, the page size,
  the limits and costs of the source.

### The warnings

Each warning has a code and the place in the draft, as a diagnostic of the check has.

| Code | What it says | What to do |
|---|---|---|
| `draft.no-login` | The document declares no login dc can run; the requests go without one. | Write the login ([Logins](logins.md)). |
| `draft.login-not-written` | A login of the document is one dc does not write: a person's sign-in, a key in the query or a cookie. | Write it as the comment says, a journey for a person's sign-in. |
| `draft.no-issuer` | A client credentials login gives a token URL and no issuer; dc reads an issuer's metadata (RFC 8414). | Replace `https://issuer.invalid/` with the issuer. |
| `draft.no-service` | Where the service is was neither given nor in the document. | Draft again with `--service`, or give the parameter `service`. |
| `draft.no-key` | The document gives no key of an entry; the draft keys it by `id`, a guess. | Write the key. |
| `draft.no-version` | An entry has no version: a change a later pass lists is never written. | Add a value that changes with each change to the key, or accept that a pass writes only new entries. |
| `draft.no-paging` | The document gives no paging of a resource; the draft asks it once. | Write its paging. |
| `draft.link-header` | The resource pages by its `Link` header (RFC 8288), which is not in api's language yet; the draft asks the first page alone. | See the comment. |
| `draft.no-page-size` | Paged by an offset, with no page size; the draft's step is 100, a guess. | Write the service's page size. |
| `draft.no-delta` | Changes come by a delta link, but the pages do not follow by a link it could replace; the draft does not use it, and reads no changes. | See the comment. |
| `draft.renamed` | A name of the document is not a name of the language, or a parameter of a path has the name of one the draft has already, so the draft names it otherwise; or a path it cannot write, which it leaves out. | Check the comment at the place. |

The draft is then checked as `PUT /tasks` would check it ([Checking a specification
file](operations.md#checking-a-specification-file)), and the check's own warnings follow the draft's. A draft of more
than one resource starts with its first function, so the check warns that the others are not reached
(`check.unreachable-function`): call them from the first, or draft each alone. A draft that
needs a value only you know, such as a client id, is valid with its warnings: it will not run until you give it.

## Drafting from an OpenAPI document

OpenAPI describes each operation, and says nothing of paging, identity or change: no word of it says that a field is
the next page's link or an entry's key. So the reader `openapi` takes what a vendor extension declares, as the
document declaring it, and otherwise what names suggest, and the draft says which in each comment ("chosen by its
name"). It reads the bytes it is given and nothing else.

| What | How the reader knows it |
|---|---|
| A resource | A path whose `get` answers, with `200` (or `2XX`) and JSON, an array, or an object that holds one: the items are that array, or the object's first array, and a comment names the others. |
| A next link | A field of text of the answer named `next`, `nextLink`, `next_url` or alike, at its top or in an object such as `_links` or `links` (HAL's `next.href` too), chosen by its name. The page size is the size parameter's `maximum`, as the document declares it. |
| A cursor | A query parameter named `cursor`, `after`, `page_token` or alike, and a field of text of the answer named `next_cursor`, `nextPageToken` or alike: the next page is the path with the cursor sent back. The path's parameters reach the query as bindings (`with { name }`). |
| An offset and a limit | A query parameter of a number named `offset`, `skip` or `start`, and a size parameter (`limit`, `size`, `per_page`, ...): `next offset = offset + <size>`; the feed ends at a page with no items. A comment says that a service that gives fewer than asked makes the offset skip some. |
| A page and a size | A query parameter of a number named `page` or `page_number`, from its `minimum` or its `default`, else 1 with a comment. |
| What an extension declares | Microsoft's `x-ms-pageable` (`nextLinkName`, `itemName`) and Speakeasy's `x-speakeasy-pagination` (`url`, `cursor`, `offsetLimit`, its outputs as JSONPaths of names), as the document declares. |
| A `Link` header | A response that declares a `Link` header: api's language does not read one yet, so a resource that pages by it alone is asked once (`draft.link-header`), and one with a body to page by notes the header. |
| The key | A field named `id`, `uuid`, `_id` or `key`, chosen by its name; none gives `draft.no-key`. |
| The version | A field `version` of a number or text, or an object `version` with a number `number`, else a field `etag`, chosen by its name. |
| The logins | The `securitySchemes` the operation requires (its `security`, else the document's; a document that requires none takes every scheme it defines): `oauth2` with `clientCredentials` (its token URL in a comment, since dc reads an issuer's metadata), `openIdConnect` (its issuer from the discovery URL; the document does not say which grant a machine may use, and the draft writes client credentials), `apiKey` in a header (one in the query or a cookie is not written), `http` bearer and basic, and 3.1's `mutualTLS`. A person's grant is a comment. |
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
| `openapi.remote-reference` | A `$ref` to another document or a URL, when the draft needs what it names. It is never fetched; a path whose answer needs one is not among the resources. |
| `openapi.reference` | A `$ref` within the document that is no JSON pointer, points at nothing, or goes round. |
| `openapi.too-complex` | References that make the reader look at more schemas than ten times the values of the document, and at least 100,000: schemas whose `allOf` or properties refer to one another over and over make a small document a very large one, as YAML's aliases can. A listing of the resources is refused too, never given in part. |
| `openapi.resource` | A resource the document does not have, or whose answer holds no list. |

The document is at most 64 MiB, which SnakeYAML is told too (its own bound is 3 MB). A name with a character that does
not show (a control character, a direction mark) is left out of a draft and of the list of resources.

### A draft against what dc already knows

The Confluence collector (`collectors/confluence`) was written by hand from Atlassian's OpenAPI document of the REST API
v2. Atlassian's terms grant no licence to keep a cut of that document, so the reader's tests keep a document made up in
its shape, `confluence-shaped.json`, with a notice beside it. `ConfluenceDraftTest` runs its draft of `GET /pages`
against the collector's simulator beside the collector's text. The draft gets the feed's shape right: the source and
the whole paths, the start with `limit=250`, the items in `results`, the paging by `_links.next` to the last page, and a
key of the id and the version. Given the status, the sort and the body the collector asks for, and a key with the
status, it gives the collector's positions of pages, the same in the same order. What it cannot know, its comments name:

- the login: the document declares HTTP Basic and OAuth 2.0 by authorization code, and the collector's client
  credentials login comes from Atlassian's issuer metadata, which the document does not name;
- the source: the document names the site; the collector reads Atlassian's gateway;
- the statuses: without `status` the listing gives the default ones, current and archived;
- the order: without `sort` it is the service's; the collector sorts by `-modified-date`;
- the key: a change of status alone is a position of the collector's own;
- the body and the detail of each page, which the collector asks for;
- later runs: the collector carries the time each run started (`carry since`) and reads what changed since; the draft
  asks its last page again.

## Running it

Once the comments are dealt with, the draft is a specification like any other: check it, then run it as a task
([Writing a specification](specifications.md)). Its parameters (a path's `{name}`, or `service`) are given on
`PUT /tasks`.
