---
title: "sharepoint 1"
description: >-
  The connector sharepoint 1, a plug-in: the sites, document libraries, files, lists and pages of SharePoint
  Online through Microsoft Graph, the permissions of a library and its files, and of a site, a list and its items
  through SharePoint's REST API, how to set it up, and its keywords.
---

# sharepoint 1: reading SharePoint

The connector `sharepoint 1` reads SharePoint Online through Microsoft Graph: every site the collector app can read,
each site's document libraries (Graph calls them drives), each file with its content and, optionally, its previous
versions, each site's lists with their items, its pages with their layout and text, and, optionally, the permissions of
each library and of each file and folder in it (through Graph), and of each site, list and list item (through
SharePoint's own REST API, with a second login). It walks each drive and each list by its delta link, so the first run
reads everything and each later run reads what changed since. The connector is a plug-in
(`data-collector-connector-sharepoint`), which the image ships.

This document is the connector's guide and its reference: an example specification and its grammar, what it reads
and stores, Graph's limits, how to set it up, and, at the end, its keywords and codes as its tables define them. What
every connector shares, how a specification names its logins, how a walk is validated and run, its records, its passes
and how it resumes, is in [Collecting with a connector](../user/connectors.md).

<!-- generated about -->
| | |
|---|---|
| Feature | `sharepoint` |
| Version | 1 |
| Kind | connector |
| Uses line | `uses sharepoint 1` |
| Builds on | `api`, `auth` |
| JSON document | [`sharepoint-1.json`](https://github.com/descoped/data-collector-project/blob/master/plugins/connector-sharepoint/docs/sharepoint-1.json) |
<!-- end generated about -->

## An example

This specification reads every site, document library, file, list and page that the collector app can read in a
fictional tenant, `contoso` (Microsoft's own example name). It is `plugins/connector-sharepoint/specs/sharepoint.dc`,
which the module's tests run:

```dc
specification SHAREPOINT "Every site, library, file, list and page the collector app can read in SharePoint Online" {
  uses api 1, auth 1, sharepoint 1
  topic "sharepoint-${tenant}"
  // the tenant's id, a GUID, which the task gives: PUT /tasks?tenant=...
  parameter tenant = "00000000-0000-0000-0000-000000000000"

  source "https://graph.microsoft.com/v1.0" {
    // Microsoft asks a client to name itself: NONISV|company|app/version
    header User-Agent = "NONISV|Contoso|dc-sharepoint/1"
    // Microsoft's resource units of SharePoint, per app per tenant, for a tenant of up to 1,000 licences: 1,250 a
    // minute and 1,200,000 a day, for Graph and SharePoint's REST API together; a download costs 1, a listing and a
    // delta 2 (Microsoft counts a delta with a token as 1; dc counts every page as 2, which stays under the budget),
    // and a permission request 5, as Microsoft counts "all permission resource operations" (this text reads none:
    // permissions none)
    limits {
      at most 4 at once
      budget 1250 per 1m
      budget 1200000 per 24h
      cost 1 for get "/v1.0/drives/*/items/*/content"
      cost 1 for get "/v1.0/drives/*/items/*/versions/*/content"
      cost 5 for get "/v1.0/drives/*/items/*/permissions"
      cost 2
    }

    // To read the role assignments of sites, lists and list items (site-permissions below), the app's budget is shared
    // with SharePoint's REST API at the tenant's host: write Graph's budget above as 1000 a minute and 1000000 a day,
    // and uncomment the block here. Microsoft gives REST calls no cost of their own (an average of 2 units a request),
    // so each counts 2, as a listing of Graph's. The host also serves the downloads Graph redirects to, which Graph's
    // limits count: they cost 0 here. A path cannot say "at any depth below /_api/": a site is at /sites/{name} or
    // /teams/{name} and its subsites below it, which the lines go to three segments of.
    //~ limits for "https://contoso.sharepoint.com" {
    //~   at most 4 at once
    //~   budget 250 per 1m
    //~   budget 200000 per 24h
    //~   cost 2 for get "/_api/**"
    //~   cost 2 for get "/sites/*/_api/**"
    //~   cost 2 for get "/sites/*/*/_api/**"
    //~   cost 2 for get "/sites/*/*/*/_api/**"
    //~   cost 2 for get "/teams/*/_api/**"
    //~   cost 2 for get "/teams/*/*/_api/**"
    //~   cost 2 for get "/teams/*/*/*/_api/**"
    //~   cost 0
    //~ }
  }

  auth entra oauth {
    issuer "https://login.microsoftonline.com/${tenant}/v2.0"
    client id setting 'entra.clientId'
    client secret "sharepoint-client-secret"
    grant client credentials
    scope "https://graph.microsoft.com/.default"
  }

  // A login the text declares needs its credentials bound by the operator (data.collector.credentials.<name>.issuers)
  // before a run, whether a line uses it or not: so SharePoint's REST API's login is declared only where it is used.
  // To read the role assignments of sites, lists and list items, uncomment this login and the limits above, bind the
  // certificate "sharepoint-certificate" (data.collector.ssl-bundle.*) to the issuer, and write site-permissions below.
  // SharePoint's REST API takes an app-only token only for an app that proves itself with a certificate (a client
  // secret gives a token it refuses), and only for the tenant's own host, which the login lists with for: its token
  // goes nowhere else, Graph's origin included.
  //~ auth sharepoint-rest oauth {
  //~   issuer "https://login.microsoftonline.com/${tenant}/v2.0"
  //~   client id setting 'entra.clientId'
  //~   client certificate "sharepoint-certificate"
  //~   audience token endpoint
  //~   grant client credentials
  //~   scope "https://contoso.sharepoint.com/.default"
  //~   for "https://contoso.sharepoint.com"
  //~ }

  sharepoint contoso {
    auth entra
    sites all
    drives all
    lists all
    site-pages all
    files up to 2048 MB
    versions latest
    permissions none
    // site-permissions items with auth sharepoint-rest
    site-permissions none
  }
}
```

`//~` marks a line the example keeps commented out: SharePoint's REST API's login, its host's limits and the share of
the budget Graph yields to it are written only by a specification that reads site role assignments. A login that a
specification declares needs its credentials bound by the operator before a run, whether a line uses it or not, so the
example, which reads none, does not declare the REST API's login. To read role assignments, uncomment the login and the
limits, give Graph the smaller budget, bind the certificate, and write
`site-permissions items with auth sharepoint-rest`. The module's tests run the example that way.

The task passes the tenant's id, a GUID (`PUT /tasks?tenant=...`): Entra's metadata names the GUID form as its issuer,
and dc accepts the issuer only exactly as the specification writes it.

A run reads the sites, then each site's document libraries, lists and pages, each library and list by its delta link,
so the first run reads everything and each later run what changed
([What it reads, and in what order](#what-it-reads-and-in-what-order)). Each line of the block specifies what is read:

| Line | What it specifies |
|---|---|
| `sites all` | Every site the app can read, including personal sites (OneDrive). `sites all except personal` excludes those. |
| `sites "https://contoso.sharepoint.com/sites/hr", ...` | Only the sites listed, each with its subsites. An app granted `Sites.Selected` must list its sites: Graph refuses it `getAllSites` (`sharepoint.sites-all-refused`). A listed site for which Graph returns `404` fails the run (`sharepoint.site-not-found`). A URL may read the specification's parameters (`"https://contoso.sharepoint.com/sites/${site}"`); one that is not a site URL after substitution fails the run (`sharepoint.not-a-site`), and the error omits its value. |
| `drives all` | Every document library of each site (the default). `drives none` reads none; `drives Documents, "Shared Documents"` reads those by name. |
| `lists all` | Every list of each site, with its items (the default). `lists none` reads none; `lists Announcements, "Team Tasks"` reads those by display name or name. |
| `site-pages all` | Each site's pages, with their layout and text (the default). `site-pages none` reads none. |
| `files up to n MB` | Stores the content of a file of at most `n` MB, 1 to 8192; a larger file gets a record `content-skipped`. Without the line, every file's content is stored. `files none` stores none. A download is buffered in a temporary file of at most `data.collector.http.max-stream-bytes` (8 GiB), and a file larger than that and not above `files up to` fails the run (`response.too-large`): keep the two in step. |
| `permissions none` | Stores no permission (the default). `permissions libraries` stores the permissions of each library; `permissions files` also those of each folder and file in it. [Permissions](#permissions) describes what each stores and costs. |
| `links drop-anonymous-urls` | With `permissions` or `site-permissions` (for the share ids in the names of the groups of links): omits the URL and `shareId` of a sharing link that needs no sign-in (the default); `links keep-urls` stores them, as credentials. |
| `site-permissions none` | Stores no role assignment of a site, list or list item (the default). `site-permissions sites\|lists\|items with auth name` stores them, read through SharePoint's REST API with the login `name`, which the specification declares with the tenant's SharePoint host as its scope and in its `for`: [Permissions of sites, lists and list items](#permissions-of-sites-lists-and-list-items) describes what each level stores and costs. |
| `versions latest` | Stores a file's current content (the default). `versions all` also stores the list of its versions and the bytes of each previous version, each once, by the same rule as a file's content; with `files none` the list only. |

## Grammar

In the notation of [the core's grammar](../language/core.md#grammar). `sharepoint 1` adds the block
`sharepoint` to the `function` of [`api`](../language/api.md#grammar), and the connector's tables parse its
lines:

```ebnf
function   = sharepoint ;
sharepoint = "sharepoint" name "{" sharepoint-block "}" ;
sharepoint-block
           = { sharepoint-line } ;
sharepoint-line
           = "auth" name
           | "sites" ( "all" [ "except" "personal" ] | string { "," string } )
           | "drives" ( "all" | "none" | data-name { "," data-name } )
           | "lists" ( "all" | "none" | data-name { "," data-name } )
           | "site-pages" ( "all" | "none" )
           | "files" ( "none" | "up" "to" number "MB" )
           | "versions" ( "latest" | "all" )
           | "permissions" ( "none" | "libraries" | "files" )
           | "links" ( "drop-anonymous-urls" | "keep-urls" )
           | "site-permissions" ( "none" | "sites" | "lists" | "items" ) [ "with" "auth" login ] ;
```

`name`, `string` and `data-name` are the core's, and `number` is a whole number, the core's `integer`. `auth name` is
the keyword of [`auth`](../language/auth.md#grammar) that the block takes, the login its requests use.
`login` is the name of a login the specification declares, a slot of `auth`.

The lines appear in the order of the block's sections: the login, then the sites, then the content. Each line appears
once, and `sites` is required. A connector is the only function of its specification, beside its logins
([Collecting with a connector](../user/connectors.md)).

## What it reads, and in what order

| Step | Graph's requests | What is written |
|---|---|---|
| The sites | `sites all`: `GET /sites/getAllSites`, every page; listed sites: `GET /sites/{hostname}:/{path}` each, or `GET /sites/{hostname}` for the root site of a host; then the subsites of each site except a personal one, recursively, `GET /sites/{id}/sites`. Each site once, sorted by id. | nothing yet |
| Each site, in that order | `GET /sites/{id}/drives` and `GET /sites/{id}/lists`, every page | the site's record and its drives' and lists' records, each when its JSON changed since a run wrote it |
| Each drive of the site, sorted by id | its delta: `GET /drives/{id}/root/delta` the first time, the `@odata.nextLink`s, then the `@odata.deltaLink` of the last page in the next run; with `versions all`, `GET /drives/{d}/items/{i}/versions` and `.../versions/{v}/content` for each file; with `permissions`, `GET /drives/{d}/items/{i}/permissions` ([Permissions](#permissions)) | each item of each page, and each file's content and versions, and each item's permissions |
| Each list of the site, sorted by id | its delta: `GET /sites/{s}/lists/{l}/items/delta?$expand=fields`, the same way | each item of each page, with its fields |
| The site's pages | `GET /sites/{s}/pages/microsoft.graph.sitePage`, every page; then each page new or changed, `GET /sites/{s}/pages/{p}/microsoft.graph.sitePage?$expand=canvasLayout` | each page new or changed, with its layout |
| Each site's role assignments, with `site-permissions` | SharePoint's REST API at the tenant's host, with the second login ([Permissions of sites, lists and list items](#permissions-of-sites-lists-and-list-items)) | the site's, each list's and each list item's role assignments, each when they changed |
| Sites, drives, lists and pages no longer read | `GET /sites/{id}` for a site the pass did not find | a record `gone` for each that a run read and Graph no longer returns; a record `unread` for each that Graph still returns and the specification no longer reads |

A list is what Graph lists as neither a document library (`documentLibrary`, read as a drive) nor the library of the
site's pages (`webPageLibrary`, read as pages). Graph omits the system's hidden lists, and the connector does not
request them. A list item's attachments are not read: Graph v1.0 has no request for them. One drive or list is read at
a time; the files of a page, and the pages of a site, are downloaded concurrently, up to
`data.collector.worker.threads` and the limits of Graph's host. The order of the stream depends on the specification
and on Graph's responses, never on threads or timing.

| Message | Position | Contents |
|---|---|---|
| A site | `site:{siteId}:{hash}` | `site`, as Graph returned it |
| A drive | `drive:{driveId}:{hash}` | `drive` |
| A list | `list:{siteId}/{listId}:{hash}` | `list` |
| A file or a folder | `item:{driveId}/{itemId}:{eTag}` | `item`, as delta returned it, without `@microsoft.graph.downloadUrl`; a file's `content`, as downloaded |
| A deleted file or folder | `item:{driveId}/{itemId}:deleted:{pass}` | `item`, with Graph's `deleted` facet |
| A file larger than one message | the file's position, then `{position}/part/1`, `/part/2`, ... | `content` in parts of at most what one message of the store holds, with `content-parts` and `content-part` records |
| A file above `files up to` | the file's position | `item` and a record `content-skipped` (`size`, `most`); the same, with the bytes one message holds as `most`, for a file that grew past one message between the listing and its download |
| A file gone before its download | the file's position | `item` and a record `content-gone` (`{}`): its download returned `404` |
| A file's versions, with `versions all` | the file's position | `versions`, Graph's list of them, newest first, the current one first, without each version's `@microsoft.graph.downloadUrl` (a credential); `version/{id}`, the bytes of each previous version new to the pass; a record `version-skipped/{id}` (`size`, `most`) for one above `files up to`, and `version-gone/{id}` (`{}`) for one whose download returned `404`; a record `versions-gone` (`{}`) instead of all of them when the list of versions returned `404`, and then neither the file's `content` nor `content-gone` |
| A previous version larger than one message | the file's position, then `{position}/version/{id}/part/1`, `/part/2`, ... | `version/{id}` in parts, with `version-parts/{id}` and `version-part` records |
| An item's permissions, with `permissions` | `{position}/permissions`, the item's position and a suffix | `permissions`, `{"value": [...]}`, Graph's effective permissions of the item, without the URL of a link that needs no sign-in; a record `permissions-gone` (`{}`) at a deleted item's position, and for an item Graph returns no permissions for ([Permissions](#permissions)) |
| A site's role assignments, with `site-permissions` | `site:{siteId}/permissions:{hash}` | `permissions`, `{"value": [...]}`, the role assignments as SharePoint's REST API returned them |
| A list's role assignments | `list:{siteId}/{listId}/permissions:{hash}` | `permissions` |
| A list item's role assignments | `listitem:{siteId}/{listId}/{itemId}/permissions:{hash}` | `permissions` |
| Role assignments gone | `site:{siteId}/permissions:gone:{pass}`, `list:{siteId}/{listId}/permissions:gone:{pass}`, `listitem:{siteId}/{listId}/{itemId}/permissions:gone:{pass}` | a record `permissions-gone` (`{}`) |
| A personal site, with `site-permissions` | `site:{siteId}/permissions:skipped` | a record `permissions-skipped` (`{"reason": "personal-site"}`), once; `{"reason": "no-web-url"}` for a site Graph returns without its `webUrl` |
| A list's item | `listitem:{siteId}/{listId}/{itemId}:{eTag}` | `listitem`, as delta returned it, with its `fields` |
| A deleted list item | `listitem:{siteId}/{listId}/{itemId}:deleted:{pass}` | `listitem`, with Graph's `deleted` facet |
| A page | `page:{siteId}/{pageId}:{eTag}` | `page`, with its `canvasLayout`: its sections, columns and web parts, a text part's `innerHtml`; a record `page-gone` when Graph lists the page and returns `404` for it, and the next pass requests it again |
| A site, drive, list or page gone | `site:{siteId}:gone:{pass}`, `drive:{driveId}:gone:{pass}`, `list:{siteId}/{listId}:gone:{pass}`, `page:{siteId}/{pageId}:gone:{pass}` | a record `gone`, which names the kind and the id: `{"drive": "{driveId}"}` |
| A site, drive or list, or a site's pages, the specification no longer reads | `site:{siteId}:unread:{pass}`, `drive:{driveId}:unread:{pass}`, `list:{siteId}/{listId}:unread:{pass}`, `pages:{siteId}:unread:{pass}` | a record `unread`, which names the kind and the id: `{"pages": "{siteId}"}` |

`{hash}` is 16 hex digits of SHA-256 of the resource's JSON, so a site, drive or list is written again only when it
changed. `{eTag}` is the item's or page's `eTag` without its quotes, or the hash of its JSON when Graph returns none: a
file whose content or name changed gets a new position. A site that is gone, or that the specification no longer reads,
covers its pages too: they get no separate record.

A previous version is new to a pass when the pass lists its drive from the start, or when it was modified after the
pass before began. Graph does not return the current version through `/versions`: it is the file's `content`. Every
document, a file's content or a previous version, follows the same rule: above `files up to` it gets a record,
larger than one message it is stored in parts. With `versions all` a file's list of versions is read before its
documents, one file at a time, since the sizes in it decide whether they are stored in parts: a drive with many files
needs one more request, made sequentially, for each file it lists. With `files none` only the list of versions
is stored.

`gone` means Graph no longer returns what a run read: a site for which Graph returns `404` or `410` when requested by
its id, a drive or list no longer in its site's listing, a page no longer in the site's pages. When the specification
reads less than before (fewer sites, `drives` or `lists` by name, `site-pages none`), what Graph still returns gets a
record `unread` instead, and is removed from the walk's state: a consumer is never told that something is gone when it
is not. An app that may no longer read a site Graph still has (`403`) gets `unread` too.

A site may have any number of drives, lists and pages. Each is its own part of the walk's state, so no part grows with
the site, within the 64 KiB dc allows a part:

| Part | Key | State |
|---|---|---|
| A site | `site:{siteId}` | the hash of its record, and the pass that listed its drives and lists; for a site the pass did not find, whether Graph still returns it, requested once, before its first record, so a resumed run writes `gone` or `unread` consistently for it and its drives and lists |
| A drive | `drive:{driveId}` | the hash of its record, its site, and its delta link; with `permissions`, the level the link was made for, and whether a sweep is pending |
| A list | `list:{siteId}/{listId}` | the same |
| A site's pages | `pages:{siteId}` | the pass that read them last |
| A page | `page:{siteId}/{pageId}` | its eTag |
| The sweep of a drive's permissions | `sweep:{driveId}` | the pass, and the link of the sweep's next page, only while a sweep runs ([Permissions](#permissions)) |
| A site's role assignments | `rest-site:{siteId}` | the hash of the document stored last and the pass that read it |
| A list's role assignments | `rest-list:{siteId}/{listId}` | the same, and the pass that scanned its items |
| The scan of a list's items | `rest-scan:{siteId}/{listId}` | the pass, and the link of the next page of the items |
| The hashes of a list's items | `rest-items:{siteId}/{listId}/{n}` | for the items with ids from `n` thousand, up to a thousand, each with its own role assignments: the hash of its document and the last pass that saw it (some 40 KB at most) |

A pass lists a site's drives and lists, writes the record of each whose hash differs from its part's, and removes the
part of each that the state had and the listing does not return (`gone`, or `unread` when Graph still lists it and the
specification no longer reads it), in commits of at most 64 parts. A run stopped partway through lists the site again
and resumes: each record is written once. Which drives and lists the state has for a site is read from the parts when a
run begins, since each part records which site it belongs to.

A file's download is `GET /drives/{d}/items/{i}/content`, to which Graph responds with a redirect to a
pre-authenticated URL at another host. dc follows it without the login's `Authorization` header, and stores the URL as
its origin only (`https://contoso.sharepoint.com/****`), since the URL is a credential while it lasts. Every download
is written to a dc temporary file, at most `data.collector.http.max-stream-bytes`, and a file larger than what one
message holds is stored in parts from it.

A run stopped among a file's parts resumes them in the next run. When the file changed in between, the next run
writes it at a new position, that of its new eTag, and the old item keeps the parts written before the stop, fewer than
its `content-parts` record declares: a consumer counts the parts it has before it joins them.

## Permissions

With `permissions libraries` or `permissions files` a pass also stores the permissions, as Graph lists the permissions
of a drive item (`GET /drives/{drive-id}/items/{item-id}/permissions`, Microsoft Graph v1.0, *List who has access to a
file*): the item's effective permissions, those set on it and those it inherits, as Graph returns them.

| Level | What is stored | Requests it adds |
|---|---|---|
| (none, the default) | nothing; no permission is requested, and the stream is the stream of a specification without the line | none |
| `libraries` | the permissions of each library, its drive's root, at `{root's position}/permissions` | one request for each drive in a pass that lists the drive from its start; later one only when Graph marks the root's sharing as changed |
| `files` | the permissions of the root, of each folder and of each file, at `{item's position}/permissions`, right after the item | one request for each item a pass returns: every item of a drive listed from its start, and every item a delta returns later, which is each item that changed, plus a sweep of the drive after a pass in which a folder's sharing changed |

A permission list that Graph pages is read to its end and stored as one document. A deleted item gets
`permissions-gone` at its deleted position (`item:{d}/{i}:deleted:{pass}/permissions`), which removes its permissions
along with it; an item Graph lists and returns `404` for when its permissions are requested gets the same record at its
own position. Any response other than `200` or `404` fails the run with `sharepoint.refused`, naming the status and
Graph's error codes, never the response body. A permission is stored once for each slot the pass requests: an item a
delta returns twice has its permissions once.

**What a permission holds.** Graph's permission as it is: `id`, `roles` (`read`, `write`, `owner`), `grantedToV2` (a
`user`, a `siteUser`, a `siteGroup`...), `grantedToIdentitiesV2` for a link to named people, `invitation`,
`expirationDateTime`, `hasPassword`, and `link` with its `type`, `scope`, `preventsDownload` and `application`.
Microsoft documents that SharePoint document libraries do not return `inheritedFrom`, so an item's effective list
does not identify which ancestor a permission comes from: the list of a folder's file is the folder's.

**Sharing links.** Microsoft's reference for the permission resource says a sharing link "contains a unique token that
provides access to the item for anyone with the link", that its `shareId` is "a unique token that can be used to
access this shared item via the shares API", and, in *List who has access to a file*, that the properties that contain
secrets, `shareId` and `webUrl`, are returned only to a caller that may create the permission. The sharing link
reference says `scope` `anonymous` means "anyone with the link has access, without needing to sign in", and
`organization`, `users` and `existingAccess` need a sign-in. So, by default (`links drop-anonymous-urls`):

- a permission whose link is not known to need a sign-in (a `scope` that is not `organization`, `users` or
  `existingAccess`; a link with no `scope` is treated as anonymous) is stored without `link.webUrl`, `link.webHtml` and
  `shareId`, which are bearer credentials, and contains `"@sharepoint.withheld"`, the list of those it omitted, such as
  `["link.webUrl", "shareId"]`; its id, type, scope, expiry, `hasPassword` and identities remain;
- a link that needs a sign-in keeps its URL and `shareId`: the URL alone gives no access to someone who is not signed
  in to the tenant.

`links keep-urls` stores every URL and `shareId` as Graph returns them. They are credentials: the topic's encryption
(`data.collector.content.rawdata.encryption.*`) is what protects them, and a topic that contains them should be
encrypted and read only by those who may open the files. `links` without `permissions libraries|files` or
`site-permissions sites|lists|items` is `sharepoint.links-unused`.

**Later passes.** The drive's delta is requested with Graph's preferences for sharing changes, which Microsoft's delta
reference describes (*Scanning permissions hierarchies*):
`Prefer: hierarchicalsharing, deltashowremovedasdeleted, deltatraversepermissiongaps, deltashowsharingchanges`. An item
that appears because its sharing changed carries `@microsoft.graph.sharedChanged` (it remains in the stored item). With
`files` a delta that reads changes also sends `deltaExcludeParent`, so that the folders above a changed item, which did
not change, are not returned. The walk then does the following:

- a pass that lists a drive from its start (the first, after a `410` that re-lists it, or when the level rose) reads
  the permissions of every item it returns at `files`, and of the root at `libraries`;
- a pass that reads changes reads, at `files`, the permissions of each item the delta returns, since Microsoft does not
  say that a new or a moved item is marked when what it inherits changes (open question P2), and, at `libraries`, those
  of the root when Graph marks it;
- at `files`, when Graph marks a folder (or the root) in such a pass, the permissions of the items below it may have
  changed and Microsoft does not say that they are marked (open question P1): after the delta, the drive is listed from
  its start by its own part, `sweep:{driveId}`, and for each item that is not deleted only `{position}/permissions`
  is written, never the item or its content. A run stopped in the sweep resumes it, and the sweep's part is removed
  when it ends;
- a specification that asks for more than the run that produced a delta link did (`libraries` after nothing, `files`
  after `libraries`) lists the drive from its start (`sharepoint.reread`); one that asks for less resumes from the link.

**What it costs.** Microsoft counts "all permission resource operations" as 5 resource units a request, against 2 for
listing and 1 for a download (*Avoid getting throttled or blocked in SharePoint Online*), so a specification that reads
permissions needs the cost line `cost 5 for get "/v1.0/drives/*/items/*/permissions"` that the example has. A
specification pays:

| Level | The first pass | A later pass |
|---|---|---|
| none | nothing | nothing |
| `libraries` | 5 units for each library, a page more for a root with more permissions than a page | 5 units for each library whose root's sharing changed |
| `files` | 5 units for each folder and file, and a page more for an item with more permissions than a page (Graph's page size, which the connector does not set); 1 million files cost 5 million units, some 4 days of a day's 1,200,000 units of the smallest tenant tier | 5 units for each item the delta returns, and, after a folder's sharing changed, 5 units for each item of the drive and 2 for each page of its listing |

Reading permissions of every file is the most expensive thing the connector does. Choose the level with that in mind:
`libraries` for who may open a library, `files` when each file's access matters.

**What the app needs.** Microsoft lists `Files.Read.All` or `Sites.Read.All` for listing a drive item's permissions with
application permissions, and its delta reference and its guidance on scanning say that, "in order to process
permissions correctly", the app needs `Sites.FullControl.All`. Which of them lists *all* the permissions of an item for
an app is an open question (P5): the reference says an owner sees all of an item's permissions and another caller only
those that apply to it.

## Permissions of sites, lists and list items

Graph v1.0 does not report the permissions of a site, a list or a list item (open question P8). SharePoint's own REST
API does: a web, a list and a list item are securable objects, which "inherit the permissions of [their] parent" until
their inheritance is broken, and have role assignments, each a member (a user or a group), its `PrincipalId` and the
`RoleDefinitionBindings`, the permission levels it has on the object
([Set custom permissions on a list by using the REST interface](https://learn.microsoft.com/en-us/sharepoint/dev/sp-add-ins/set-custom-permissions-on-a-list-by-using-the-rest-interface)).
The line `site-permissions` stores them:

<!-- fragment -->
```dc
sharepoint contoso {
  auth entra
  sites all
  site-permissions items with auth sharepoint-rest
}
```

| Level | What is stored | Requests it adds, in a pass |
|---|---|---|
| (none, the default) | nothing; the second login is not used, and the stream is the stream of a specification without the line | none |
| `sites` | the role assignments of each site that has its own, at `site:{siteId}/permissions:{hash}` | for each site: `GET {site}/_api/web?$select=HasUniqueRoleAssignments`, and, when it has its own, `GET {site}/_api/web/roleassignments?$expand=Member,RoleDefinitionBindings`, every page |
| `lists` | also those of each list the specification reads (`lists`) that has its own, at `list:{siteId}/{listId}/permissions:{hash}` | for each list: the same two requests at `{site}/_api/web/lists(guid'{id}')` |
| `items` | also those of each item of those lists that has its own, at `listitem:{siteId}/{listId}/{itemId}/permissions:{hash}` | for each list, `GET {list}/items?$select=Id,HasUniqueRoleAssignments&$top=500`, every page, and for each item that has its own, `GET {list}/items({id})/roleassignments?$expand=Member,RoleDefinitionBindings`, every page |

A level other than none needs the login (`with auth name`, `sharepoint.site-permissions-login` without it), and `none`
takes none. The login is one the specification declares, and the line names a login other than the one the block's
`auth` line names ([The connector's logins](../user/connectors.md#the-connectors-logins)): its token is for
the tenant's SharePoint host and goes only to the origins the login lists with `for`, never to Graph's. The login has
`scope "https://{tenant}.sharepoint.com/.default"` and `for "https://{tenant}.sharepoint.com"`; the example has it. A
site whose host the login does not list fails the run before the request is sent (`connector.origin`), which is the safe
and clear choice; the one exception is a personal site, below. `{site}` in the requests is the site's `webUrl` as Graph
returns it, and each request requests JSON without OData's metadata (`Accept: application/json;odata=nometadata`).

Not finished: dc does not check that the login of `site-permissions` differs from the block's own. With the block's own
login the requests fail the run (`connector.origin`), or, when that login lists the tenant's host with `for`, carry
Graph's token to the tenant's host.

**What it stores.** The document is one JSON object, `{"value": [...]}`, each role assignment as the service returned it
(`PrincipalId`, `Member` with `Id`, `LoginName`, `Title`, `PrincipalType` and for a user `Email`, and
`RoleDefinitionBindings`, each with `Id`, `Name`, `BasePermissions`, `RoleTypeKind`...), in the service's order, read to
its last page by the link the service returns (`odata.nextLink`, followed as it is). A member's login name and e-mail
address are stored raw, and so is everything else the service returns except the share id in the name of a sharing
link's group (below). Document libraries are lists too, but they are not read here: their files, folders and root are
read through Graph with `permissions`, and the library's items are the files, so no permission is read twice. The pages'
library is not read either.

**Sharing links.** A sharing link has a hidden SharePoint group, whose name is
`SharingLinks.{item's unique id}.{kind}.{share id}` (its `LoginName` and `Title`), as Microsoft's own sample of the
SharePoint groups of a site shows
([the Graph Data Connect dataset of SharePoint groups](https://github.com/microsoftgraph/dataconnect-solutions/blob/main/Datasets/data-connect-dataset-sharepointgroups.md):
`SharingLinks.{guid}.Flexible.{guid}`, with the description "This is a sharing link group."), and the kinds of
`SharingLinkKind`
([Microsoft.SharePoint.Client.SharingLinkKind](https://learn.microsoft.com/en-us/dotnet/api/microsoft.sharepoint.client.sharinglinkkind?view=sharepoint-csom)):
`OrganizationView`, `OrganizationEdit`, `AnonymousView`, `AnonymousEdit`, `Flexible` and `Direct`. Microsoft does not
document the name, nor what access a share id grants to someone who holds it. So the connector takes the safe side, as
it does for the URL of a Graph link (`permissions`): with `links drop-anonymous-urls` (the default) it omits the share
id of the group of every link except the `Organization...` kinds, which need a sign-in. That covers an `Anonymous...`
kind, `Flexible` (whose name does not say whether it is open to anyone), `Direct` and any other kind. The name becomes
`SharingLinks.{item}.{kind}.withheld`, and the role assignment contains
`"@sharepoint.withheld": ["Member.LoginName", "Member.Title"]` to indicate it; its `PrincipalId` remains, which
distinguishes the groups of two links of an item. `links keep-urls` stores the names as they are, with the share ids,
which are credentials: the topic's encryption protects them. `links` is for `permissions` and `site-permissions` alike.

**What inherits.** An object with no role assignments of its own has no document: it has those of its parent (a list
item's, its folder's or its list's; a list's, its site's; a subsite's, its parent site's). `HasUniqueRoleAssignments`
indicates which (the service returns it only when it is selected), so it is requested once for each object and only the
objects that have their own are read for assignments. A site or a list whose response lacks it is treated as an object
with its own, and its role assignments are read; a list item whose response lacks it is treated as one that inherits,
and is not read. A document states the permissions of the object itself, not of what inherits from it: a consumer
finds an item's access in the item's own document, else its folder's, else its list's, else its site's.

**Later passes.** No REST delta covers role assignments, so each pass requests them again: for each site, each list and
the items of each list, all the requests above. A document is written only when its hash differs from the last one the
state has, and the hash is of the document with its assignments sorted by `PrincipalId`, so the order of the service's
response is not a change. A record `permissions-gone` at `{base}/permissions:gone:{pass}` means that an object's role
assignments are gone: the object is gone (a site, a list, a list item deleted, or a site or a list the specification no
longer reads), or it no longer has its own role assignments and inherits again. A level lowered, or a specification
that no longer asks, drops what the state stored with no record; raised again, every document is stored again.

A position is written once in a pass, and a document with its hash is at one position, but not once in the stream: a
document may return to an earlier position when the role assignments return to what they were (A, then B, then A
again), and when a level is lowered and raised. The latest message of a position in the stream is the current one.

**A list that is gone.** A list that Graph still lists and for which the service returns `404`, when its role
assignments or its items are requested, is gone in that pass, also when it is deleted partway through the scan of its
items: a record `permissions-gone` for the list and for each of its items that had their own role assignments, all at
`gone:{pass}` of that pass, and its parts removed. A run stopped in doing so resumes with what is left, in the same
pass.

**Items.** A list's items are enumerated with `Id` and `HasUniqueRoleAssignments` in pages of 500, and the role
assignments of a page's items that have their own are read concurrently, up to `data.collector.worker.threads` at a
time. Microsoft says `$skip` does not work for list items and `$skiptoken` is used instead
([Working with lists and list items with REST](https://learn.microsoft.com/en-us/sharepoint/dev/sp-add-ins/working-with-lists-and-list-items-with-rest)),
so the next page is the link the service returns. The state stores the scan's link and, for the items with their own
role assignments, their hashes in buckets of a thousand ids (`rest-items`), each at most 40 KB, so a list with any
number of such items works within the 64 KiB of a part, and a run stopped in the scan resumes at the page it stopped
in (a link the service refuses restarts the scan from its start). The items the scan did not see are, when it ends,
those that were deleted or inherit again: each has a record `permissions-gone`.

**Personal sites.** A personal site (OneDrive) is at another host, `{tenant}-my.sharepoint.com`, a separate resource
that the login's `for` does not list: the site gets one record `permissions-skipped` and nothing is requested from it
(open question P15). A site is treated as personal when the first label of its host ends with `-my`.

**What it costs.** Microsoft assigns no resource-unit cost to REST and CSOM calls ("CSOM and REST don't have a
predetermined resource unit cost, and they usually consume more resource units than Microsoft Graph APIs"), says an
app's limits count every request it makes "across all API endpoints, including Microsoft Graph, CSOM, and REST", and
that an average of 2 units a request is a fair estimate
([Avoid getting throttled or blocked in SharePoint Online](https://learn.microsoft.com/en-us/sharepoint/dev/general-development/how-to-avoid-getting-throttled-or-blocked-in-sharepoint-online)).
The example counts 2 for each request at `/_api/` and 0 for the rest of the tenant's host (the downloads Graph redirects
to, which Graph's own limits count), and gives the host a budget that is a share of the app's: Graph's and the REST
API's budgets together must stay at or below Microsoft's (1,250 a minute and 1,200,000 a day for up to 1,000 licences).
A path cannot express "at any depth below `/_api/`", so the example has a line for a site at `/sites/{name}` and
`/teams/{name}` and their subsites to three segments; a deeper site, or one at another prefix, needs its own line. With
`n` the number it names, a pass at a level costs, in requests (2 units each in the example):

| Level | The first pass | A later pass |
|---|---|---|
| `sites` | `n` sites, plus one request, and a page more, for each with its own and more assignments than a page | the same: nothing indicates what changed |
| `lists` | that, and, for `n` lists, the same two requests for each | the same |
| `items` | that, and, for each list, a page for each 500 items, and a request, and a page more, for each item with its own | the same |

A specification with items at this level in a large tenant is the most expensive thing the connector does, and every
pass costs as much as the first. Choose the level with that in mind: `sites` for who may open a site, `lists` for each
list's, `items` only for the lists whose items have their own role assignments.

**What the app needs.** The app-only token is for the tenant's SharePoint resource, and Microsoft says app-only access
to SharePoint's CSOM and REST API takes a certificate: "when doing app-only you must use a certificate to request access
to SharePoint CSOM/REST API's", and, asked whether other means are possible: "No, all other options are blocked by
SharePoint Online and will result in an Access Denied message"; its token's scope is
`https://{tenant}.sharepoint.com/.default`
([Granting access via Entra ID App-Only](https://learn.microsoft.com/en-us/sharepoint/dev/solution-guidance/security-apponly-azuread)).
So the REST login authenticates with `client certificate "bundle"` (the example's, with `audience token endpoint`),
never with `client secret`: SharePoint refuses a token obtained with a secret (the simulated tenant this module's
tests run against, `simulators/graph` with `simulators/entra`, does the same). That page's example grants
`Sites.FullControl.All` on the SharePoint resource; which smaller permission is enough is open question P9. The
operator binds the login's certificate to its issuer (`data.collector.credentials.<name>.issuers`), as for every client
credential, and dc checks that for every `oauth` login a specification declares before a run, even when no line names
it: a specification that does not read site role assignments does not declare the login.

## Graph's limits

Microsoft meters SharePoint by resource units, per app per tenant, by the tenant's licences: from 1,250 units a minute
and 1,200,000 a day for up to 1,000 licences, to 6,250 a minute and 6,000,000 a day for the largest tenants (Microsoft's
page *Avoid getting throttled or blocked in SharePoint Online* lists each tier). A download costs 1 unit; a listing, a
delta page and a page with its layout 2 (Microsoft counts a delta with a token as 1, so `cost 2` stays under the
budget); a previous version's download 1. The example declares the budgets of the smallest tier; a specification that
also reads site role assignments splits them between Graph (1,000 a minute, 1,000,000 a day) and SharePoint's REST API
at the tenant's host (250 and 200,000), since the limit is the app's across both; a larger tenant declares its own.
Graph returns `429` or `503` with `Retry-After` when an app exceeds its limits, and dc pauses the host for that long.

Never declare `503` as `blocked when` for Graph: Graph uses it to signal that it is busy.

## A later run, and a resync

A run that ends writes an `end` record; the next run is a new pass. Each drive and list requests the changes since its
delta link, and only what changed is written: a file or list item with a new eTag, a deleted item, a new one. A site's
pages are listed again, and only a page with a new eTag is fetched. A run stopped partway resumes from the last
committed page and writes each position once.

When Graph has expired a delta link it returns `410`. The connector then requests the changes since a time, ten
minutes before the pass that produced the link began, by Graph's clock (the `Date` of the first response of that pass's
delta), which SharePoint accepts; when Graph refuses that too, the drive is re-listed from its start, and its `walk`
record names the part and the code `sharepoint.resync`. A list's delta takes no time (Microsoft documents the time only
for a drive's), so a list whose link Graph refuses is re-listed immediately. dc writes no position again that the pass
wrote. A second resync of a drive or a list in a run, a `410` to it re-listed from its start, fails the run; another
drive or list may resync once in the same run. A drive re-listed for more permissions (`sharepoint.reread`) is named
the same way. Each such restart is a log line at `INFO`
([Part restarts](../user/connectors.md#part-restarts)).

## Setting it up

In Entra, the tenant's administrator registers an app, gives it a client secret (or a certificate, with
`client certificate` and `audience token endpoint`: [Logins](../user/logins.md)), and grants it the
application permission `Sites.Read.All` with admin consent, or `Sites.Selected` and a `read` grant for each site it may
read. To read the role assignments of sites, lists and list items (`site-permissions`) the app also needs a certificate
(a client secret does not work for SharePoint's REST API), and the application permission on the SharePoint resource
that Microsoft's example grants, `Sites.FullControl.All` (open question P9), with admin consent.

| Setting | Value |
|---|---|
| The plug-in | nothing: the server image ships it. In your own server build, add the jar of `data-collector-connector-sharepoint` as a plug-in ([Adding plug-ins](../user/operations.md#adding-plug-ins)) |
| `data.collector.credentials.sharepoint-client-secret.issuers` | `https://login.microsoftonline.com/<tenant GUID>/v2.0` |
| `data.collector.secrets.provider` and `data.collector.secrets.*` | the secret store that contains the secret `sharepoint-client-secret` ([Secret stores](../user/security.md#secret-stores)) |
| `data.collector.ssl-bundle.*` or `data.collector.certs.directory` | with `site-permissions`: the certificate bundle `sharepoint-certificate`, which the REST login signs its assertion with ([Client certificates](../user/security.md#client-certificates)) |
| `data.collector.credentials.sharepoint-certificate.issuers` | with `site-permissions`: `https://login.microsoftonline.com/<tenant GUID>/v2.0` |
| `data.collector.settings.entra.clientId` | the app's client id |
| `data.collector.content.rawdata.encryption.*` | a key and salt: a tenant's documents belong in an encrypted topic |
| `data.collector.http.retry-after.max` | `PT5M`, the default, or more: Graph's waits may grow ([Budgets and costs](../language/api.md#budgets-and-costs)) |


## Reference

The block, the keywords, the keyword it takes from `auth` and the codes of `sharepoint 1`, generated from the
connector's own tables. Its JSON document, for tools, is [`sharepoint-1.json`](https://github.com/descoped/data-collector-project/blob/master/plugins/connector-sharepoint/docs/sharepoint-1.json), and its TextMate
grammar, which highlights its keywords beside [`dc.tmLanguage.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/dc.tmLanguage.json), is
[`sharepoint.tmLanguage.json`](https://github.com/descoped/data-collector-project/blob/master/plugins/connector-sharepoint/docs/sharepoint.tmLanguage.json).

<!-- generated blocks -->
| Block | Description | Lines, in order | Requires at least one |
|---|---|---|---|
| `sharepoint` | What the walk reads from SharePoint Online. | the login, then the sites, then the content | a sites line |
<!-- end generated blocks -->

<!-- generated words -->
| Keyword | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|
| `sharepoint` | `specification`, the functions | `"sharepoint" name "{" sharepoint-block "}"` |  | Reads the sites, document libraries and files of SharePoint Online through Microsoft Graph, following their delta links, and the permissions on its sites, lists and list items through SharePoint's REST API. |
| `sites` | `sharepoint`, the sites | `"sites" ( "all" [ "except" "personal" ] \| string { "," string } )` | required; once | The sites to read: every site the app can read, with or without personal sites (OneDrive), or the sites listed by their URLs; each includes its subsites. |
| `drives` | `sharepoint`, the sites | `"drives" ( "all" \| "none" \| data-name { "," data-name } )` | once; default: `all` | The names of the document libraries to read in each site. |
| `lists` | `sharepoint`, the sites | `"lists" ( "all" \| "none" \| data-name { "," data-name } )` | once; default: `all` | The names of the lists to read in each site, each with its items. These exclude document libraries, which are drives, and the library of the site's pages. |
| `site-pages` | `sharepoint`, the sites | `"site-pages" ( "all" \| "none" )` | once; default: `all` | Whether to read each site's pages, each with its canvas layout: its sections, columns and web parts. |
| `files` | `sharepoint`, the content | `"files" ( "none" \| "up" "to" number "MB" )` | once; default: `every file` | Which files' content is stored: a file larger than the maximum gets a content-skipped record; a file larger than one message of the content store is stored in parts. |
| `versions` | `sharepoint`, the content | `"versions" ( "latest" \| "all" )` | once; default: `latest` | Whether to store each file's previous versions in addition to its content: the list of its versions, and the bytes of each previous version new to the pass. |
| `permissions` | `sharepoint`, the content | `"permissions" ( "none" \| "libraries" \| "files" )` | once; default: `none` | Whether to store permissions: those of each document library, or of each library and each folder and file in it, as Graph lists them. The URL of a sharing link that requires no sign-in is removed, because it is a credential (see links). |
| `links` | `sharepoint`, the content | `"links" ( "drop-anonymous-urls" \| "keep-urls" )` | once; default: `drop-anonymous-urls` | Whether to store, with the permissions, the URL of a sharing link that requires no sign-in (scope anonymous, or none). The URL is a credential, so it is removed unless the specification keeps it; the URL of a link that requires a sign-in is always stored. The same applies to the share id in the name of a link's hidden group, in the role assignments of site-permissions. |
| `site-permissions` | `sharepoint`, the content | `"site-permissions" ( "none" \| "sites" \| "lists" \| "items" ) [ "with" "auth" login ]` | once; default: `none` | Whether to store the permissions on sites, lists and list items: their role assignments, as SharePoint's REST API returns them; Microsoft Graph does not provide them. It requires a login other than the block's, whose token is for the tenant's SharePoint host and which lists that host with for. sites reads each site's role assignments, lists also reads each list's, items also reads those of each list item that has its own. |
<!-- end generated words -->

<!-- generated takes -->
| Keyword | Feature | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|---|
| `auth` | `auth` | `sharepoint`, the login | `"auth" name` | once | The login whose session every request of the connector sends, except a request that the connector's keywords send with another login of the block. The request must target the origin of the source's URL or an origin the login lists. |
<!-- end generated takes -->

<!-- generated codes -->
| Code | Meaning |
|---|---|
| `sharepoint.site-permissions-login` | The line site-permissions reads role assignments (sites, lists or items) and names no login after with auth, which SharePoint's REST API requires (it accepts only a token for the tenant's SharePoint host), or it reads none and names a login. |
| `sharepoint.not-a-site` | A listed site is not an https URL with a host and no query or fragment. |
| `sharepoint.site-twice` | A site is listed twice. |
| `sharepoint.links-unused` | The line links is present, but the specification reads no permissions or role assignments. |
| `sharepoint.out-of-range` | A number of megabytes in the line files that is 0 or above 8192. |
| `sharepoint.resync` | Graph rejected both a drive's delta link and the request for changes since a time, or a list's delta link: the drive or the list is re-listed from its start. |
| `sharepoint.sites-all-refused` | Graph refused to list every site (403): the app may read only the sites it was granted, which the specification must list. |
| `sharepoint.site-not-found` | Graph returned 404 for a listed site. |
| `sharepoint.reread` | A drive's delta link was issued for fewer permissions than the specification now requests: the drive is re-listed from its start. |
| `sharepoint.no-link` | A page of a drive's or a list's delta has neither a next link nor a delta link. |
| `sharepoint.refused` | Graph returned a response the walk cannot continue from. |
| `sharepoint.not-json` | Graph returned a response that is not JSON. |
<!-- end generated codes -->

## Open questions

Microsoft's public documentation leaves these open. Each states what the connector does until a tenant answers it.

| | Question | What the connector does |
|---|---|---|
| P1 | When a folder's sharing changes, are the items below it returned by the delta with `@microsoft.graph.sharedChanged`? The reference marks "all items that appear in the delta query response due to permission changes" and says with `hierarchicalsharing` sharing is given "for the root of the permissions hierarchy, and items that explicitly have sharing changes". | Sweeps the drive's permissions after a pass in which a folder is marked (above). If the answer is that the items are returned, the sweep is removed. |
| P2 | Is an item marked when it is new or moved, and what it inherits is not the same as before? | Reads the permissions of every item a delta returns. With an answer, only the marked ones and the new ones. |
| P3 | Must `Prefer` be sent with each request of a delta, the delta link's too? Does a delta link made without the preferences return the marks? | Sends it with each request; re-lists the drive when the level rose. |
| P4 | Does `deltaExcludeParent` omit a folder that has nothing changed in a delta that lists the drive from its start? | Sends it as its own request header, which the delta reference lists beside `Authorization` ("If this request header is included, the response includes the items that have changed, and not the parent items in the hierarchy"; it is not a value of `Prefer`, whose documented values are `hierarchicalsharing`, `deltashowremovedasdeleted`, `deltatraversepermissiongaps` and `deltashowsharingchanges`), and only with a delta that reads changes. The guide to scanning ([Best practices for discovering files and detecting changes at scale](https://learn.microsoft.com/en-us/onedrive/developer/rest-api/concepts/scan-guidance)) does not mention it. |
| P5 | What does an app-only caller see of an item's permissions with `Sites.Read.All`, `Files.Read.All` or `Sites.FullControl.All`? "For a non-owner caller, only the sharing permissions that apply to the caller are returned"; "properties that contain secrets are only returned for callers that are able to create the sharing permission". | Stores what Graph returns. Test a specification that reads permissions with the permission the operator grants, and compare its documents with the library's own sharing page. |
| P6 | Is a request for an item's permissions one of Microsoft's "Specific Sharing APIs", which a tenant's app may call 300 times in 5 minutes? | Not limited: the budget counts 5 units a request. A specification that reads permissions of many files should expect `429` with `Retry-After`, which dc waits for. |
| P7 | Which `scope` has a link whose `scope` Graph omits? In the reference's examples a view link has none. | Treats it as anonymous: its URL is omitted. |

### Role assignments of sites, lists and list items

Microsoft documents that Graph v1.0 has `GET /sites/{site-id}/permissions`, which lists an app's grants
(`Sites.Selected`), not user permissions, with `Sites.FullControl.All`; and
`GET /sites/{site-id}/lists/{list-id}/permissions` and `.../items/{item-id}/permissions`, whose reference gives only an
application's grant as its example, so what they list for people and groups is unproven (P8). The connector reads
SharePoint's REST API instead, which reports permissions
([Permissions of sites, lists and list items](#permissions-of-sites-lists-and-list-items)), and what Microsoft leaves
open of it is below. P8 stays open: an answer would let a later level read the same through Graph, with Graph's cost of
5 a request and one login.

| | Question | What the connector does |
|---|---|---|
| P8 | What do Graph's list and list item permissions return for people and groups? | Does not read them. |
| P9 | Which application permission on the SharePoint resource lets an app-only caller read role assignments? Microsoft's example for app-only access grants `Sites.FullControl.All` and does not say that a smaller one is enough. | Says to grant `Sites.FullControl.All` and only sends `GET`: the connector changes nothing. A tenant that tries `Sites.Read.All` sees `sharepoint.refused` with `403` if it is not enough. |
| P10 | What do the responses look like with `odata=nometadata`? Microsoft's pages show the header and the verbose form. | The connector reads `value`, the next link as `odata.nextLink` (or `@odata.nextLink`), `Id` and `HasUniqueRoleAssignments`, and an error by the class name that ends its `odata.error.code`, never its message; any response other than `200` fails the run (`sharepoint.refused`), except `404`, which means the object is gone. |
| P11 | What does a REST request cost in resource units? "CSOM and REST don't have a predetermined resource unit cost." | Counts 2, Microsoft's average, and gives the host a share of the app's budget; the walk waits for the budget and honours `Retry-After`. A throttled tenant lowers the host's budget. |
| P12 | Does `roleassignments` of an object that inherits return its parent's? | Does not depend on it: it requests `HasUniqueRoleAssignments` first and reads only the objects that have their own. |
| P13 | Is the `$skiptoken` link of a list's items valid for as long as a scan takes, and across a stop? | Stores the link in the state to resume from it; a link the service refuses restarts the scan, which writes nothing twice. |
| P14 | A role assignment names a group, not its members. Is a group's membership part of the permissions? | Stores the group as it is (`PrincipalType`, `LoginName`, `Title`). It does not read a group's members: a consumer that needs them reads them from the group's source (Entra, or `GET /_api/web/sitegroups/{id}/users`, which this connector does not request). |
| P15 | Does a token for `https://{tenant}.sharepoint.com/.default` work at the personal sites' host, `{tenant}-my.sharepoint.com`? | Does not try: a personal site gets one record `permissions-skipped`. A tenant that wants them declares a login for the host and reads them with another specification. |
| P16 | What does a share id in the name of a sharing link's group (`SharingLinks.{item}.{kind}.{share id}`) grant to someone who holds it, and does the kind say whether the link is open to anyone? Microsoft documents neither the name nor the kinds' meaning beyond their names. | Takes the safe side as it does for Graph's links: omits the share id from the name of every group except those of the `Organization...` kinds, unless `links keep-urls` (above), and indicates this with `@sharepoint.withheld`. A tenant that learns the share id is not a credential stores it with `links keep-urls`. |
| P17 | How does an item in a folder inherit: from the folder, and the folder from its list? Microsoft says an object inherits "the permissions of its parent". | Reads each folder, its own list item, like any item, and stores no parent: a consumer follows an item's folder in its `fields` and the list's `listitem` records. |
