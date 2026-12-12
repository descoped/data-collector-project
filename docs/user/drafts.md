---
title: "Drafting from an API document"
description: >-
  Make a first specification from an API's own document (an OData $metadata): what a draft is and is not, the
  command, and how to read its comments before it runs.
order: 4
section: Write
---

# Drafting from an API document

An API that publishes a document of itself, such as an OData service's `$metadata`, says a good deal of what a
[specification](../glossary.md#specification) needs: the paths of its collections, the key of each entry, how its
pages follow each other, how to ask what changed, and which logins it takes. Data Collector (dc) can read such a
document and write a first specification from it: a draft, for a person to read, change and run.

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

A reader is a [plug-in](../glossary.md#plug-in), and the image ships none: add the reader `odata` to the plug-ins'
folder as [Running dc](operations.md#adding-plug-ins) says, built from this repository:

```sh
./mvnw package -pl plugins/data-collector-draft-odata -am -DskipTests
mkdir -p dc-plugins/draft-odata
cp plugins/data-collector-draft-odata/target/data-collector-draft-odata-*.jar dc-plugins/draft-odata/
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
| `--service` | Where the service is, such as `https://graph.microsoft.com/v1.0`. A `$metadata` does not say. Without it, the draft has a parameter `service` with a name that never resolves, and a comment. |
| `--id` | The specification's id, `DRAFT` when not given. |
| `--topic` | The topic; the id in lower case when not given. |
| `--reader` | The reader by its name, when the document's first bytes do not tell which reader knows it. |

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
| `draft.link-header` | The resource pages by its `Link` header, which dc does not read; the draft asks the first page alone. | See the comment. |
| `draft.no-page-size` | Paged by an offset, with no page size; the draft's step is 100, a guess. | Write the service's page size. |
| `draft.no-delta` | Changes come by a delta link, but the pages do not follow by a link; each pass lists everything. | See the comment. |
| `draft.next-drops-path` | Paged by a cursor, with parameters in the path: the next page's link is the path with the cursor, without the parameters' values. | Write the path's parameters into the next link. |
| `draft.renamed` | A name of the document is not a name of the language, or a parameter of a path has the name of one the draft has already, so the draft names it otherwise; or a path it cannot write, which it leaves out. | Check the comment at the place. |

The draft is then checked as `PUT /tasks` would check it ([Checking a specification
file](operations.md#checking-a-specification-file)), and the check's own warnings follow the draft's. A draft that
needs a value only you know, such as a client id, is valid with its warnings: it will not run until you give it.

## Running it

Once the comments are dealt with, the draft is a specification like any other: check it, then run it as a task
([Writing a specification](specifications.md)). Its parameters (a path's `{name}`, or `service`) are given on
`PUT /tasks`.
