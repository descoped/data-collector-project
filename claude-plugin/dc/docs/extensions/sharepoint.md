---
title: "sharepoint 1"
description: >-
  The connector sharepoint 1, a plug-in: the sites, document libraries, files, lists and pages of SharePoint
  Online through Microsoft Graph, who has access to a library and its files, and to a site, a list and its items
  through SharePoint's REST API, how to set it up, and its words.
---

# sharepoint 1: reading SharePoint

The connector `sharepoint 1` reads SharePoint Online through Microsoft Graph: every site the collector app can read,
each site's document libraries (Graph calls them drives), each file with its content and, when asked, its previous
versions, each site's lists with their items, its pages with their layout and text, and, when asked, who has access to
each library and to each file and folder in it (through Graph), and to each site, list and list item (through
SharePoint's own REST API, with a second login). It walks each drive and each list by its delta link, so the first run
reads everything and each later run reads what changed since. The connector is a plug-in
(`data-collector-connector-sharepoint`), which the image ships.

This document is the connector's guide and its reference: an example specification and its grammar, what it reads
and stores, Graph's limits, how to set it up, and, at the end, its words and codes as its tables give them. What every
connector shares, how a text names its logins, how a walk is checked and run, its records, its passes and how it
resumes, is in [Collecting with a connector](../user/connectors.md).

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
made-up tenant, `contoso` (Microsoft's own example name). It is `plugins/connector-sharepoint/specs/sharepoint.dc`,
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

`//~` marks a line the example keeps commented out: SharePoint's REST API's login, its host's limits and the budget
Graph gives up for it are written only by a text that reads site role assignments. A login that a text declares needs
its credentials bound by the operator before a run, whether a line uses it or not, so the example, which reads none,
does not declare the login of the REST API. To read role assignments, uncomment the login and the limits, give Graph
the smaller budget, bind the certificate, and write `site-permissions items with auth sharepoint-rest`. The module's
tests run the example's text so.

The task gives the tenant's id, a GUID (`PUT /tasks?tenant=...`): Entra's metadata names the GUID form as its issuer,
and dc takes the issuer only as the text writes it.

A run reads the sites, then each site's document libraries, lists and pages, each library and list by its delta link,
so the first run reads everything and each later run what changed
([What it reads, and in what order](#what-it-reads-and-in-what-order)). Each line of the block says what is read:

| Line | What it says |
|---|---|
| `sites all` | Every site the app can read, with personal sites (OneDrive). `sites all except personal` leaves those out. |
| `sites "https://contoso.sharepoint.com/sites/hr", ...` | Only the sites listed, each with its subsites. An app granted `Sites.Selected` must list its sites: Graph refuses it `getAllSites` (`sharepoint.sites-all-refused`). A listed site Graph answers `404` fails the run (`sharepoint.site-not-found`). A URL may read the specification's parameters (`"https://contoso.sharepoint.com/sites/${site}"`); one that is no site once filled in fails the run (`sharepoint.not-a-site`), without its value. |
| `drives all` | Every document library of each site (the default). `drives none` reads none; `drives Documents, "Shared Documents"` reads those by name. |
| `lists all` | Every list of each site, with its items (the default). `lists none` reads none; `lists Announcements, "Team Tasks"` reads those by display name or name. |
| `site-pages all` | Each site's pages, with their layout and text (the default). `site-pages none` reads none. |
| `files up to n MB` | Stores the content of a file of at most `n` MB, 1 to 8192; a larger file gets a record `content-skipped`. Without the line, every file's content is stored. `files none` stores none. A download is held in a temporary file of at most `data.collector.http.max-stream-bytes` (8 GiB), and a file larger than that and not above `files up to` fails the run (`response.too-large`): keep the two in step. |
| `permissions none` | Stores no permission (the default). `permissions libraries` stores who has access to each library; `permissions files` also to each folder and file in it. [Who has access](#who-has-access) says what each stores and costs. |
| `links drop-anonymous-urls` | With `permissions` or `site-permissions` (for the share ids in the names of the groups of links): leaves out the URL and `shareId` of a sharing link that needs no sign-in (the default); `links keep-urls` stores them, as credentials. |
| `site-permissions none` | Stores no role assignment of a site, list or list item (the default). `site-permissions sites\|lists\|items with auth name` stores them, read through SharePoint's REST API with the login `name`, which the text declares with the tenant's SharePoint host as its scope and in its `for`: [Who has access to sites, lists and list items](#who-has-access-to-sites-lists-and-list-items) says what each level stores and costs. |
| `versions latest` | Stores a file's content as it is now (the default). `versions all` also stores the list of its versions and the bytes of each previous version, each once, by the same rule as a file's content; with `files none` the list only. |

## Grammar

In the notation of [the core's grammar](../language/core.md#grammar). `sharepoint 1` adds the block
`sharepoint` to the `function` of [`api`](../language/api.md#grammar), and its lines are read by the
connector's tables:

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
the word of [`auth`](../language/auth.md#grammar) that the block takes, the login its requests send. `login`
is the name of a login the specification declares, a slot of `auth`.

The lines stand in the order of the block's sections: the login, then the sites, then the content. Each line stands
once, and `sites` is required. A connector is the one function of its specification, beside its logins
([Collecting with a connector](../user/connectors.md)).

## What it reads, and in what order

| Step | Graph's requests | What is written |
|---|---|---|
| The sites | `sites all`: `GET /sites/getAllSites`, every page; listed sites: `GET /sites/{hostname}:/{path}` each, or `GET /sites/{hostname}` for the root site of a host; then the subsites of each site but a personal one, and theirs, `GET /sites/{id}/sites`. Each site once, sorted by id. | nothing yet |
| Each site, in that order | `GET /sites/{id}/drives` and `GET /sites/{id}/lists`, every page | the site's record and its drives' and lists' records, each when its JSON changed since a run wrote it |
| Each drive of the site, sorted by id | its delta: `GET /drives/{id}/root/delta` the first time, the `@odata.nextLink`s, then the `@odata.deltaLink` of the last page in the next run; with `versions all`, `GET /drives/{d}/items/{i}/versions` and `.../versions/{v}/content` for each file; with `permissions`, `GET /drives/{d}/items/{i}/permissions` ([Who has access](#who-has-access)) | each item of each page, and each file's content and versions, and each item's permissions |
| Each list of the site, sorted by id | its delta: `GET /sites/{s}/lists/{l}/items/delta?$expand=fields`, the same way | each item of each page, with its fields |
| The site's pages | `GET /sites/{s}/pages/microsoft.graph.sitePage`, every page; then each page new or changed, `GET /sites/{s}/pages/{p}/microsoft.graph.sitePage?$expand=canvasLayout` | each page new or changed, with its layout |
| Each site's role assignments, with `site-permissions` | SharePoint's REST API at the tenant's host, with the second login ([Who has access to sites, lists and list items](#who-has-access-to-sites-lists-and-list-items)) | the site's, each list's and each list item's role assignments, each when they changed |
| Sites, drives, lists and pages no longer read | `GET /sites/{id}` for a site the pass did not find | a record `gone` for each a run read and Graph no longer gives; a record `unread` for each Graph still gives and the text no longer reads |

A list is what Graph lists as neither a document library (`documentLibrary`, read as a drive) nor the library of the
site's pages (`webPageLibrary`, read as pages). Graph leaves out the hidden lists of the system, and the connector does
not ask for them. A list item's attachments are not read: Graph v1.0 has no request for them. One drive or list is
read at a time; the files of a page, and the pages of a site, are downloaded at once, up to
`data.collector.worker.threads` and the limits of Graph's host. The order of the stream depends on the text and on
Graph's answers, never on threads or timing.

| Message | Position | Contents |
|---|---|---|
| A site | `site:{siteId}:{hash}` | `site`, as Graph gave it |
| A drive | `drive:{driveId}:{hash}` | `drive` |
| A list | `list:{siteId}/{listId}:{hash}` | `list` |
| A file or a folder | `item:{driveId}/{itemId}:{eTag}` | `item`, as delta gave it, less `@microsoft.graph.downloadUrl`; a file's `content`, as downloaded |
| A deleted file or folder | `item:{driveId}/{itemId}:deleted:{pass}` | `item`, with Graph's `deleted` facet |
| A file larger than one message | the file's position, then `{position}/part/1`, `/part/2`, ... | `content` in parts of at most what one message of the store holds, with `content-parts` and `content-part` records |
| A file above `files up to` | the file's position | `item` and a record `content-skipped` (`size`, `most`); the same, with the bytes one message holds as `most`, for a file that grew past one message between the listing and its download |
| A file gone before its download | the file's position | `item` and a record `content-gone` (`{}`): its download answered `404` |
| A file's versions, with `versions all` | the file's position | `versions`, Graph's list of them, newest first, the current one first, less each version's `@microsoft.graph.downloadUrl` (a credential); `version/{id}`, the bytes of each previous version new to the pass; a record `version-skipped/{id}` (`size`, `most`) for one above `files up to`, and `version-gone/{id}` (`{}`) for one whose download answered `404`; a record `versions-gone` (`{}`) instead of all of them when the list of versions answered `404`, and then neither the file's `content` nor `content-gone` |
| A previous version larger than one message | the file's position, then `{position}/version/{id}/part/1`, `/part/2`, ... | `version/{id}` in parts, with `version-parts/{id}` and `version-part` records |
| An item's permissions, with `permissions` | `{position}/permissions`, the item's position and a suffix | `permissions`, `{"value": [...]}`, Graph's effective permissions of the item, less the URL of a link that needs no sign-in; a record `permissions-gone` (`{}`) at a deleted item's position, and for an item Graph does not give when asked ([Who has access](#who-has-access)) |
| A site's role assignments, with `site-permissions` | `site:{siteId}/permissions:{hash}` | `permissions`, `{"value": [...]}`, the role assignments as SharePoint's REST API gave them |
| A list's role assignments | `list:{siteId}/{listId}/permissions:{hash}` | `permissions` |
| A list item's role assignments | `listitem:{siteId}/{listId}/{itemId}/permissions:{hash}` | `permissions` |
| Role assignments gone | `site:{siteId}/permissions:gone:{pass}`, `list:{siteId}/{listId}/permissions:gone:{pass}`, `listitem:{siteId}/{listId}/{itemId}/permissions:gone:{pass}` | a record `permissions-gone` (`{}`) |
| A personal site, with `site-permissions` | `site:{siteId}/permissions:skipped` | a record `permissions-skipped` (`{"reason": "personal-site"}`), once; `{"reason": "no-web-url"}` for a site Graph gives without its `webUrl` |
| A list's item | `listitem:{siteId}/{listId}/{itemId}:{eTag}` | `listitem`, as delta gave it, with its `fields` |
| A deleted list item | `listitem:{siteId}/{listId}/{itemId}:deleted:{pass}` | `listitem`, with Graph's `deleted` facet |
| A page | `page:{siteId}/{pageId}:{eTag}` | `page`, with its `canvasLayout`: its sections, columns and web parts, a text part's `innerHtml`; a record `page-gone` when Graph lists the page and answers `404` for it, and the next pass asks for it again |
| A site, drive, list or page gone | `site:{siteId}:gone:{pass}`, `drive:{driveId}:gone:{pass}`, `list:{siteId}/{listId}:gone:{pass}`, `page:{siteId}/{pageId}:gone:{pass}` | a record `gone`, which names the kind and the id: `{"drive": "{driveId}"}` |
| A site, drive or list, or a site's pages, the text no longer reads | `site:{siteId}:unread:{pass}`, `drive:{driveId}:unread:{pass}`, `list:{siteId}/{listId}:unread:{pass}`, `pages:{siteId}:unread:{pass}` | a record `unread`, which names the kind and the id: `{"pages": "{siteId}"}` |

`{hash}` is 16 hex digits of SHA-256 of the resource's JSON, so a site, drive or list is written again only when it
changed. `{eTag}` is the item's or page's `eTag` without its quotes, or the hash of its JSON when Graph gives none: a
file whose content or name changed is a new position. A site that is gone, or that the text no longer reads, takes
its pages with it: they get no record of their own.

A previous version is new to a pass when the pass lists its drive from the start, or when it was modified after the
pass before began. Graph does not give the current version through `/versions`: it is the file's `content`. Every
document, a file's content or a previous version, is held to the same rule: above `files up to` it gets a record,
larger than one message it is stored in parts. With `versions all` a file's list of versions is read before its
documents, one file at a time, since the sizes in it decide whether they are stored in parts: a drive of many files
takes one more request, made one after another, for each file it lists. With `files none` only the list of versions
is stored.

`gone` says Graph no longer gives what a run read: a site Graph answers `404` or `410` for when asked by its id, a
drive or list no longer in its site's listing, a page no longer in the site's pages. When the text reads less than
before (fewer sites, `drives` or `lists` by name, `site-pages none`), what Graph still gives gets a record `unread`
instead, and leaves the walk's state: a consumer is never told that something is gone that is not. An app that may
no longer read a site Graph still has (`403`) gets `unread` too.

A site may have any number of drives, lists and pages. Each is a part of the walk's state of its own, so no part
grows with the site, within the 64 KiB dc allows a part:

| Part | Key | State |
|---|---|---|
| A site | `site:{siteId}` | the hash of its record, and the pass that listed its drives and lists; for a site the pass did not find, whether Graph still gives it, asked once, before its first record, so a run that goes on writes `gone` or `unread` for it and its drives and lists alike |
| A drive | `drive:{driveId}` | the hash of its record, its site, and the link of its delta; with `permissions`, the level the link was made for, and whether a sweep is owed |
| A list | `list:{siteId}/{listId}` | the same |
| A site's pages | `pages:{siteId}` | the pass that read them last |
| A page | `page:{siteId}/{pageId}` | its eTag |
| The sweep of a drive's permissions | `sweep:{driveId}` | the pass, and the link of the sweep's next page, only while a sweep runs ([Who has access](#who-has-access)) |
| A site's role assignments | `rest-site:{siteId}` | the hash of the document stored last and the pass that read it |
| A list's role assignments | `rest-list:{siteId}/{listId}` | the same, and the pass that scanned its items |
| The scan of a list's items | `rest-scan:{siteId}/{listId}` | the pass, and the link of the next page of the items |
| The hashes of a list's items | `rest-items:{siteId}/{listId}/{n}` | for the items with ids from `n` thousand, up to a thousand, each with role assignments of its own: the hash of its document and the last pass that saw it (some 40 KB at most) |

A pass lists a site's drives and lists, writes the record of each whose hash differs from its part's, and removes the
part of each the state had and the listing does not give (`gone`, or `unread` when Graph still lists it and the text
no longer reads it), in commits of at most 64 parts. A run stopped among them lists the site again and goes on: each
record is written once. Which drives and lists the state has for a site is read from the parts when a run begins,
each part saying which site it is of.

A file's download is `GET /drives/{d}/items/{i}/content`, which Graph answers with a redirect to a pre-authenticated
URL at another host. dc follows it without the login's `Authorization`, and keeps the URL by its origin alone
(`https://contoso.sharepoint.com/****`), since the URL is a credential while it lasts. Every download is written to a
temporary file of dc's, at most `data.collector.http.max-stream-bytes`, and a file larger than what one message holds
is stored in parts from it.

A run stopped among a file's parts goes on with them in the next run. When the file changed in between, the next run
writes it at a new position, its new eTag's, and the old item keeps the parts written before the stop, fewer than its
`content-parts` record says: a consumer counts the parts it has before it joins them.

## Who has access

With `permissions libraries` or `permissions files` a pass also stores who has access, as Graph lists the permissions of
a drive item (`GET /drives/{drive-id}/items/{item-id}/permissions`, Microsoft Graph v1.0, *List who has access to a
file*): the item's effective permissions, those set on it and those it inherits, as Graph gives them.

| Level | What is stored | Requests it adds |
|---|---|---|
| (none, the default) | nothing; no permission is asked for, and the stream is the stream of a text without the line | none |
| `libraries` | the permissions of each library, its drive's root, at `{root's position}/permissions` | one request for each drive in a pass that lists the drive from its start; later one only when Graph marks the root's sharing as changed |
| `files` | the permissions of the root, of each folder and of each file, at `{item's position}/permissions`, right after the item | one request for each item a pass gives: every item of a drive listed from its start, and every item a delta gives later, which is each item that changed, plus a sweep of the drive after a pass in which a folder's sharing changed |

A permission list that Graph pages is read to its end and stored as one document. An item that is deleted gets
`permissions-gone` at its deleted position (`item:{d}/{i}:deleted:{pass}/permissions`), which is how its permissions go
with it; an item Graph lists and answers `404` for when its permissions are asked gets the same record at its own
position. Any other answer than `200` or `404` fails the run with `sharepoint.refused`, naming the status and Graph's
error codes, never the body. A permission is stored once for each place the pass asks for: an item a delta gives twice
has its permissions once.

**What a permission holds.** Graph's permission as it is: `id`, `roles` (`read`, `write`, `owner`), `grantedToV2` (a
`user`, a `siteUser`, a `siteGroup`...), `grantedToIdentitiesV2` for a link to named people, `invitation`,
`expirationDateTime`, `hasPassword`, and `link` with its `type`, `scope`, `preventsDownload` and `application`.
Microsoft documents that SharePoint document libraries do not return `inheritedFrom`, so the effective list of an item
does not say which ancestor a permission comes from: the list of a folder's file is the folder's.

**Sharing links.** Microsoft's reference of the permission resource says a sharing link "contains a unique token that
provides access to the item for anyone with the link", that its `shareId` is "a unique token that can be used to
access this shared item via the shares API", and, in *List who has access to a file*, that the properties that contain
secrets, `shareId` and `webUrl`, are returned only to a caller that may create the permission. The reference of the
sharing link says `scope` `anonymous` means "anyone with the link has access, without needing to sign in", and
`organization`, `users` and `existingAccess` need a sign-in. So, by default (`links drop-anonymous-urls`):

- a permission whose link is not known to need a sign-in (a `scope` that is not `organization`, `users` or
  `existingAccess`; a link with no `scope` is taken as anonymous) is stored without `link.webUrl`, `link.webHtml` and
  `shareId`, which are bearer credentials, and carries `"@sharepoint.withheld"`, the list of those it left out, such as
  `["link.webUrl", "shareId"]`; its id, type, scope, expiry, `hasPassword` and identities stay;
- a link that needs a sign-in keeps its URL and `shareId`: the URL alone gives no access to someone who is not signed
  in to the tenant.

`links keep-urls` stores every URL and `shareId` as Graph gives them. They are credentials: the topic's encryption
(`data.collector.content.rawdata.encryption.*`) is what protects them, and a topic with them should be encrypted and
read only by those who may open the files. `links` without `permissions libraries|files` or
`site-permissions sites|lists|items` is `sharepoint.links-unused`.

**Later passes.** The drive's delta is asked with Graph's preferences for sharing changes, which Microsoft's reference
of the delta describes (*Scanning permissions hierarchies*): `Prefer: hierarchicalsharing,
deltashowremovedasdeleted, deltatraversepermissiongaps, deltashowsharingchanges`. An item that appears because its
sharing changed carries `@microsoft.graph.sharedChanged` (it stays in the stored item). With `files` a delta that
reads changes also asks `deltaExcludeParent`, so that the folders above a changed item, which did not change, are not
given. The walk then does the following:

- a pass that lists a drive from its start (the first, after a `410` that lists it again, or when the level rose) reads
  the permissions of every item it gives at `files`, and of the root at `libraries`;
- a pass that reads changes reads, at `files`, the permissions of each item the delta gives, since Microsoft does not
  say that a new or a moved item is marked when what it inherits changes (open question P2), and, at `libraries`, those
  of the root when Graph marks it;
- at `files`, when Graph marks a folder (or the root) in such a pass, the permissions of the items below it may have
  changed and Microsoft does not say that they are marked (open question P1): after the delta, the drive is listed from
  its start by a part of its own, `sweep:{driveId}`, and for each item that is not deleted only `{position}/permissions`
  is written, never the item or its content. A run stopped in the sweep goes on in it, and the sweep's part is removed
  when it ends;
- a text that asks for more than the run that gave a delta link did (`libraries` after nothing, `files` after
  `libraries`) lists the drive from its start (`sharepoint.reread`); one that asks for less goes on from the link.

**What it costs.** Microsoft counts "all permission resource operations" as 5 resource units a request, against 2 for
listing and 1 for a download (*Avoid getting throttled or blocked in SharePoint Online*), so a text that reads
permissions needs the cost line `cost 5 for get "/v1.0/drives/*/items/*/permissions"` that the example has. A text
pays:

| Level | The first pass | A later pass |
|---|---|---|
| none | nothing | nothing |
| `libraries` | 5 units for each library, a page more for a root with more permissions than a page | 5 units for each library whose root's sharing changed |
| `files` | 5 units for each folder and file, and a page more for an item with more permissions than a page (Graph's page size, which the connector does not set); 1 million files cost 5 million units, some 4 days of a day's 1,200,000 units of the smallest tenant tier | 5 units for each item the delta gives, and, after a folder's sharing changed, 5 units for each item of the drive and 2 for each page of its listing |

Reading permissions of every file is the most expensive thing the connector does. The levels are chosen with that:
`libraries` for who may open a library, `files` when each file's access matters.

**What the app needs.** Microsoft lists `Files.Read.All` or `Sites.Read.All` for listing a drive item's permissions with
application permissions, and its delta reference and its guidance on scanning say that, "in order to process
permissions correctly", the app needs `Sites.FullControl.All`. Which of them lists *all* the permissions of an item for
an app is an open question (P5): the reference says an owner sees all of an item's permissions and another caller only
those that apply to it.

## Who has access to sites, lists and list items

Graph v1.0 does not say who has access to a site, a list or a list item (open question P8). SharePoint's own REST API
does: a web, a list and a list item are securable objects, which "inherit the permissions of [their] parent" until their
inheritance is broken, and have role assignments, each a member (a user or a group), its `PrincipalId` and the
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
| (none, the default) | nothing; the second login is not used, and the stream is the stream of a text without the line | none |
| `sites` | the role assignments of each site that has some of its own, at `site:{siteId}/permissions:{hash}` | for each site: `GET {site}/_api/web?$select=HasUniqueRoleAssignments`, and, when it has its own, `GET {site}/_api/web/roleassignments?$expand=Member,RoleDefinitionBindings`, every page |
| `lists` | also those of each list the text reads (`lists`) that has some of its own, at `list:{siteId}/{listId}/permissions:{hash}` | for each list: the same two requests at `{site}/_api/web/lists(guid'{id}')` |
| `items` | also those of each item of those lists that has some of its own, at `listitem:{siteId}/{listId}/{itemId}/permissions:{hash}` | for each list, `GET {list}/items?$select=Id,HasUniqueRoleAssignments&$top=500`, every page, and for each item that has its own, `GET {list}/items({id})/roleassignments?$expand=Member,RoleDefinitionBindings`, every page |

A level other than none needs the login (`with auth name`, `sharepoint.site-permissions-login` without it), and `none`
takes none. The login is one the specification declares, and the text names another than the one the block's `auth` line
names ([The connector's logins](../user/connectors.md#the-connectors-logins)): its token is for the tenant's
SharePoint host and goes only to the origins the login lists with `for`, never to Graph's. The login has
`scope "https://{tenant}.sharepoint.com/.default"` and `for "https://{tenant}.sharepoint.com"`; the example has it. A
site whose host the login does not list fails the run before the request is sent (`connector.origin`), which is the safe
and clear choice; the one exception is a personal site, below. `{site}` in the requests is the site's `webUrl` as Graph
gives it, and each request asks for JSON without OData's metadata (`Accept: application/json;odata=nometadata`).

Not finished: dc does not check that the login of `site-permissions` is another than the block's own. With the block's
own login the requests fail the run (`connector.origin`), or, when that login lists the tenant's host with `for`, carry
Graph's token to the tenant's host.

**What it stores.** The document is one JSON object, `{"value": [...]}`, each role assignment as the service gave it
(`PrincipalId`, `Member` with `Id`, `LoginName`, `Title`, `PrincipalType` and for a user `Email`, and
`RoleDefinitionBindings`, each with `Id`, `Name`, `BasePermissions`, `RoleTypeKind`...), in the service's order, read to
its last page by the link the service gives (`odata.nextLink`, followed as it is). A member's login name and e-mail
address are stored raw, and so is everything else the service gives but the share id in the name of a sharing link's
group (below). Document libraries are lists too, but they are not read
here: their files, folders and root are read through Graph with `permissions`, and the library's items are the files,
so no permission is read twice. The pages' library is not read either.

**Sharing links.** A sharing link has a hidden SharePoint group, whose name is
`SharingLinks.{item's unique id}.{kind}.{share id}` (its `LoginName` and `Title`), as Microsoft's own sample of the
SharePoint groups of a site shows
([the Graph Data Connect dataset of SharePoint groups](https://github.com/microsoftgraph/dataconnect-solutions/blob/main/Datasets/data-connect-dataset-sharepointgroups.md):
`SharingLinks.{guid}.Flexible.{guid}`, with the description "This is a sharing link group."), and the kinds of
`SharingLinkKind`
([Microsoft.SharePoint.Client.SharingLinkKind](https://learn.microsoft.com/en-us/dotnet/api/microsoft.sharepoint.client.sharinglinkkind?view=sharepoint-csom)):
`OrganizationView`, `OrganizationEdit`, `AnonymousView`, `AnonymousEdit`, `Flexible` and `Direct`. Microsoft does not
document the name, nor what a share id is worth to someone who holds it. So the connector takes the safe side, as it
does for the URL of a link of Graph (`permissions`): with `links drop-anonymous-urls` (the default) the share id of the
group of every link but the `Organization...` kinds, which need a sign-in, is left out, an `Anonymous...` kind,
`Flexible` (whose name does not say whether it is open to anyone), `Direct` and what is none of them; the name becomes
`SharingLinks.{item}.{kind}.withheld`, and the role assignment carries
`"@sharepoint.withheld": ["Member.LoginName", "Member.Title"]` to say so; its `PrincipalId` stays, which tells the
groups of two links of an item apart. `links keep-urls` stores the names as they are, with the share ids, which are
credentials: the topic's encryption protects them. `links` is for `permissions` and `site-permissions` alike.

**What inherits.** An object that has no role assignments of its own has no document: it has those of its parent (a list
item's, its folder's or its list's; a list's, its site's; a subsite's, its parent site's). `HasUniqueRoleAssignments`
says which (the service gives it only when it is selected), so each object is asked once for it and only the objects
that have their own are read for assignments. A site or a list whose answer lacks it is taken as an object with its
own, and its role assignments are read; a list item whose answer lacks it is taken as one that inherits, and is not
read. A document says who has access to the object itself, not to what inherits from it: a consumer
finds an item's access by the item's own document, else its folder's, else its list's, else its site's.

**Later passes.** No REST delta covers role assignments, so each pass asks again: for each site, each list and the items
of each list, all the requests above. A document is written only when its hash differs from the last one the state has,
and the hash is of the document with its assignments sorted by `PrincipalId`, so the order the service answers in is no
change. A record `permissions-gone` at `{base}/permissions:gone:{pass}` says that an object's role assignments are gone:
the object is gone (a site, a list, a list item deleted, or a site or a list the text no longer reads), or it has no
role assignments of its own any more and inherits again. A level lowered, or a text that no longer asks, drops what the
state kept with no record; raised again, every document is stored anew.

A position is written once in a pass, and a document with its hash is at one position, but not once in the stream: a
document may come back to an earlier position when the role assignments return to what they were (A, then B, then A
again), and when a level is lowered and raised. The latest message of a position in the stream is the current one.

**A list that is gone.** A list Graph still lists and the service answers `404` for, when its role assignments or its
items are asked, is gone in that pass, also when it is deleted partway through the scan of its items: a record
`permissions-gone` for the list and for each of its items that had role assignments of their own, all at
`gone:{pass}` of that pass, and its parts removed. A run stopped in doing so goes on with what is left, in the same
pass.

**Items.** A list's items are enumerated with `Id` and `HasUniqueRoleAssignments` in pages of 500, and the role
assignments of the items that have their own on a page are read at once, up to `data.collector.worker.threads` at a
time. Microsoft says `$skip` does not work for list items and `$skiptoken` is used instead
([Working with lists and list items with REST](https://learn.microsoft.com/en-us/sharepoint/dev/sp-add-ins/working-with-lists-and-list-items-with-rest)),
so the next page is the link the service gives. The state keeps the link of the scan and, for the items with their own
role assignments, their hashes in buckets of a thousand ids (`rest-items`), each at most 40 KB, so a list of any number
of items with their own works within the 64 KiB of a part, and a run stopped in the scan goes on at the page it stopped
in (a link the service refuses starts the scan again from its start). The items the scan did not see are, when it ends,
those that were deleted or inherit again: each has a record `permissions-gone`.

**Personal sites.** A personal site (OneDrive) is at another host, `{tenant}-my.sharepoint.com`, whose resource is its
own, which the login's `for` does not list: the site gets one record `permissions-skipped` and nothing is asked of it
(open question P15). A site is taken as personal when the first label of its host ends with `-my`.

**What it costs.** Microsoft gives no resource-unit cost to REST and CSOM calls ("CSOM and REST don't have a
predetermined resource unit cost, and they usually consume more resource units than Microsoft Graph APIs"), says an
app's limits count every request it makes "across all API endpoints, including Microsoft Graph, CSOM, and REST", and
that an average of 2 units a request is a fair estimate
([Avoid getting throttled or blocked in SharePoint Online](https://learn.microsoft.com/en-us/sharepoint/dev/general-development/how-to-avoid-getting-throttled-or-blocked-in-sharepoint-online)).
The example counts 2 for each request at `/_api/` and 0 for the rest of the tenant's host (the downloads Graph redirects
to, which Graph's own limits count), and gives the host a budget that is a share of the app's: Graph's and the REST
API's budgets together must stay at or below Microsoft's (1,250 a minute and 1,200,000 a day for up to 1,000 licences).
A path has no way to say "at any depth below `/_api/`", so the example has a line for a site at `/sites/{name}` and
`/teams/{name}` and their subsites to three segments; a site deeper, or at another prefix, needs a line of its own. With
`n` the number it names, a pass at a level costs, in requests (2 units each in the example):

| Level | The first pass | A later pass |
|---|---|---|
| `sites` | `n` sites, plus one request, and a page more, for each with its own and more assignments than a page | the same: nothing tells what changed |
| `lists` | that, and, for `n` lists, the same two requests for each | the same |
| `items` | that, and, for each list, a page for each 500 items, and a request, and a page more, for each item with its own | the same |

A text with items at this level in a large tenant is the most expensive thing the connector does, and every pass costs
as much as the first. The level is chosen with that: `sites` for who may open a site, `lists` for each list's, `items`
only for the lists whose items have their own role assignments.

**What the app needs.** The app-only token is for the tenant's SharePoint resource, and Microsoft says app-only access
to SharePoint's CSOM and REST API takes a certificate: "when doing app-only you must use a certificate to request access
to SharePoint CSOM/REST API's", and, asked whether other means are possible: "No, all other options are blocked by
SharePoint Online and will result in an Access Denied message"; its token's scope is
`https://{tenant}.sharepoint.com/.default`
([Granting access via Entra ID App-Only](https://learn.microsoft.com/en-us/sharepoint/dev/solution-guidance/security-apponly-azuread)).
So the REST login proves itself with `client certificate "bundle"` (the example's, with `audience token endpoint`),
never with `client secret`: a token won with a secret is a token SharePoint refuses (the simulated tenant this module's
tests run against, `simulators/graph` with `simulators/entra`, does the same). That page's example grants
`Sites.FullControl.All` on the SharePoint resource; which smaller permission is enough is open question P9. The login's
certificate is bound by the operator to its issuer (`data.collector.credentials.<name>.issuers`), as every client
credential is, and dc checks that of every `oauth` login a text declares before a run, even when no line names it: a
text that does not read site role assignments does not declare the login.

## Graph's limits

Microsoft meters SharePoint by resource units, per app per tenant, by the tenant's licences: from 1,250 units a minute
and 1,200,000 a day for up to 1,000 licences, to 6,250 a minute and 6,000,000 a day for the largest tenants (Microsoft's
page *Avoid getting throttled or blocked in SharePoint Online* lists each tier). A download costs 1 unit; a listing, a
delta page and a page with its layout 2 (Microsoft counts a delta with a token as 1, so `cost 2` keeps under the
budget); a previous version's download 1. The example writes the budgets of the smallest tier; a text that also reads
site role assignments splits them between Graph (1,000 a minute, 1,000,000 a day) and SharePoint's REST API at the
tenant's host (250 and 200,000), since the limit is the app's across both; a larger tenant writes its own. Graph answers
`429` or `503` with `Retry-After` when an app goes past its limits, and dc pauses the host for that long.

Never declare `503` as `blocked when` for Graph: it is how Graph says it is busy.

## A later run, and a resync

A run that ends writes an `end` record; the next run is a new pass. Each drive and list asks for the changes since
its delta link, and only what changed is written: a file or list item with a new eTag, a deleted item, a new one.
A site's pages are listed again, and only a page with a new eTag is fetched. A run stopped in the middle goes on
from the last committed page and writes each position once.

When Graph has forgotten a delta link it answers `410`. The connector then asks for the changes since a time, ten
minutes before the pass that gave the link began, by Graph's clock (the `Date` of the first answer of that pass's
delta), which SharePoint takes; when Graph refuses that too, the drive is listed again from its start, and its `walk`
record names the part and the code `sharepoint.resync`. A list's delta takes no time (Microsoft documents the time only
for a drive's), so a list Graph refuses is listed again at once. dc writes no position again that the pass wrote. A
second resync of a drive or a list in a run, a `410` to it listed again from its start, fails the run; another drive or
list may resync once in the same run. A drive listed again for more permissions (`sharepoint.reread`) is named the same
way. Each such start over is a line of the log at `INFO`
([A part started over](../user/connectors.md#a-part-started-over)).

## Setting it up

In Entra, the tenant's administrator registers an app, gives it a client secret (or a certificate, with
`client certificate` and `audience token endpoint`: [Logins](../user/logins.md)), and grants it the
application permission `Sites.Read.All` with admin consent, or `Sites.Selected` and a `read` grant for each site it may
read. To read the role assignments of sites, lists and list items (`site-permissions`) the app also has a certificate (a
client secret does not work for SharePoint's REST API), and the application permission on the SharePoint resource that
Microsoft's example grants, `Sites.FullControl.All` (open question P9), with admin consent.

| Setting | Value |
|---|---|
| The plug-in | nothing: the server image ships it. A server of your own build adds the jar of `data-collector-connector-sharepoint` as a plug-in ([Adding plug-ins](../user/operations.md#adding-plug-ins)) |
| `data.collector.credentials.sharepoint-client-secret.issuers` | `https://login.microsoftonline.com/<tenant GUID>/v2.0` |
| `data.collector.secrets.provider` and `data.collector.secrets.*` | the secret store that holds the secret `sharepoint-client-secret` ([Secret stores](../user/security.md#secret-stores)) |
| `data.collector.ssl-bundle.*` or `data.collector.certs.directory` | with `site-permissions`: the certificate bundle `sharepoint-certificate`, which the REST login signs its assertion with ([Client certificates](../user/security.md#client-certificates)) |
| `data.collector.credentials.sharepoint-certificate.issuers` | with `site-permissions`: `https://login.microsoftonline.com/<tenant GUID>/v2.0` |
| `data.collector.settings.entra.clientId` | the app's client id |
| `data.collector.content.rawdata.encryption.*` | a key and salt: a tenant's documents belong in an encrypted topic |
| `data.collector.http.retry-after.max` | `PT5M`, the default, or more: Graph's waits may grow ([Budgets and costs](../language/api.md#budgets-and-costs)) |


## Reference

The block, the words, the word it takes of `auth` and the codes of `sharepoint 1`, written from the connector's own
tables. Its JSON document, for tools, is [`sharepoint-1.json`](https://github.com/descoped/data-collector-project/blob/master/plugins/connector-sharepoint/docs/sharepoint-1.json), and its TextMate grammar, which
colours its words beside [`dc.tmLanguage.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/dc.tmLanguage.json), is
[`sharepoint.tmLanguage.json`](https://github.com/descoped/data-collector-project/blob/master/plugins/connector-sharepoint/docs/sharepoint.tmLanguage.json).

<!-- generated blocks -->
| Block | What it is | Its lines, in order | Has one at least of |
|---|---|---|---|
| `sharepoint` | What is read of SharePoint Online. | the login, then the sites, then the content | a sites |
<!-- end generated blocks -->

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `sharepoint` | `specification`, the functions | `"sharepoint" name "{" sharepoint-block "}"` |  | Reads the sites, document libraries and files of SharePoint Online through Microsoft Graph, by their delta links, and who has access to its sites, lists and list items through SharePoint's REST API. |
| `sites` | `sharepoint`, the sites | `"sites" ( "all" [ "except" "personal" ] \| string { "," string } )` | required; once | The sites read: every site the app can read, with or without personal sites (OneDrive), or the sites listed by their URLs; each with its subsites. |
| `drives` | `sharepoint`, the sites | `"drives" ( "all" \| "none" \| data-name { "," data-name } )` | once; without it: `all` | The document libraries of each site that are read, by name. |
| `lists` | `sharepoint`, the sites | `"lists" ( "all" \| "none" \| data-name { "," data-name } )` | once; without it: `all` | The lists of each site that are read, by name, each with its items: neither a document library, which is a drive, nor the library of the site's pages. |
| `site-pages` | `sharepoint`, the sites | `"site-pages" ( "all" \| "none" )` | once; without it: `all` | Whether each site's pages are read, each with its canvas layout: its sections, columns and web parts. |
| `files` | `sharepoint`, the content | `"files" ( "none" \| "up" "to" number "MB" )` | once; without it: `every file` | Which files' content is stored: a file above the most gets a record content-skipped; a file larger than one message of the store is stored in parts. |
| `versions` | `sharepoint`, the content | `"versions" ( "latest" \| "all" )` | once; without it: `latest` | Whether each file's previous versions are stored beside its content: the list of its versions, and the bytes of each previous version new to the pass. |
| `permissions` | `sharepoint`, the content | `"permissions" ( "none" \| "libraries" \| "files" )` | once; without it: `none` | Whether who has access is stored: the permissions of each document library, or of each library and each folder and file in it, as Graph lists them, less the URL of a sharing link that needs no sign-in, which is a credential (see links). |
| `links` | `sharepoint`, the content | `"links" ( "drop-anonymous-urls" \| "keep-urls" )` | once; without it: `drop-anonymous-urls` | Whether the URL of a sharing link that needs no sign-in (scope anonymous, or none) is stored with the permissions: it is a credential, so it is left out unless the text keeps it; the URL of a link that needs a sign-in is kept. The same holds for the share id in the name of the hidden group of a link, in the role assignments of site-permissions. |
| `site-permissions` | `sharepoint`, the content | `"site-permissions" ( "none" \| "sites" \| "lists" \| "items" ) [ "with" "auth" login ]` | once; without it: `none` | Whether who has access to the sites, lists and list items is stored: their role assignments, as SharePoint's own REST API gives them, which Microsoft Graph does not. It takes another login than the block's, whose token is for the tenant's SharePoint host and which lists that host with for: sites reads each site's, lists adds each list's, items adds each list item that has role assignments of its own. |
<!-- end generated words -->

<!-- generated takes -->
| Word | Of | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|---|
| `auth` | `auth` | `sharepoint`, the login | `"auth" name` | once | The login whose session every request of the connector sends, but one its words send with another login of the block, where it goes to the origin of the source's URL or to one the login lists. |
<!-- end generated takes -->

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `sharepoint.site-permissions-login` | The line site-permissions reads role assignments (sites, lists or items) and names no login after with auth, which SharePoint's REST API needs (it takes only a token for the tenant's SharePoint host), or it reads none and names one. |
| `sharepoint.not-a-site` | A listed site is not an https URL with a host and no query or fragment. |
| `sharepoint.site-twice` | A site listed twice. |
| `sharepoint.links-unused` | The line links is given and the text reads no permissions or role assignments. |
| `sharepoint.out-of-range` | A number of megabytes of the line files that is 0 or above 8192. |
| `sharepoint.resync` | Graph refused a drive's delta link and the changes since a time, or a list's delta link: the drive or the list is listed again from its start. |
| `sharepoint.sites-all-refused` | Graph refused the listing of every site (403): the app may read only the sites it was granted, which the text lists. |
| `sharepoint.site-not-found` | Graph answered a listed site with 404. |
| `sharepoint.reread` | A drive's delta link was made for fewer permissions than the text asks for now: the drive is listed again from its start. |
| `sharepoint.no-link` | A page of a drive's or a list's delta has neither a next link nor a delta link. |
| `sharepoint.refused` | Graph answered what the walk cannot go on from. |
| `sharepoint.not-json` | Graph answered with what is not JSON. |
<!-- end generated codes -->

## Open questions

Microsoft's public documentation leaves these open. Each says what the connector does until a tenant answers it.

| | Question | What the connector does |
|---|---|---|
| P1 | When a folder's sharing changes, are the items below it given by the delta with `@microsoft.graph.sharedChanged`? The reference marks "all items that appear in the delta query response due to permission changes" and says with `hierarchicalsharing` sharing is given "for the root of the permissions hierarchy, and items that explicitly have sharing changes". | Sweeps the drive's permissions after a pass in which a folder is marked (above). With an answer that the items are given, the sweep goes. |
| P2 | Is an item marked when it is new or moved, and what it inherits is not the same as before? | Reads the permissions of every item a delta gives. With an answer, only the marked ones and the new ones. |
| P3 | Must `Prefer` be sent with each request of a delta, the delta link's too? Does a delta link made without the preferences give the marks? | Sends it with each request; lists the drive again when the level rose. |
| P4 | Does `deltaExcludeParent` leave out a folder that has nothing changed in a delta that lists the drive from its start? | Sends it as the request header of its own that the reference of the delta lists beside `Authorization` ("If this request header is included, the response includes the items that have changed, and not the parent items in the hierarchy"; it is not a value of `Prefer`, whose documented values are `hierarchicalsharing`, `deltashowremovedasdeleted`, `deltatraversepermissiongaps` and `deltashowsharingchanges`), and only with a delta that reads changes. The guide to scanning ([Best practices for discovering files and detecting changes at scale](https://learn.microsoft.com/en-us/onedrive/developer/rest-api/concepts/scan-guidance)) does not mention it. |
| P5 | What does an app-only caller see of an item's permissions with `Sites.Read.All`, `Files.Read.All` or `Sites.FullControl.All`? "For a non-owner caller, only the sharing permissions that apply to the caller are returned"; "properties that contain secrets are only returned for callers that are able to create the sharing permission". | Stores what Graph gives. A text that reads permissions should be tried with the permission the operator grants, and its documents compared with the library's own sharing page. |
| P6 | Is a request for an item's permissions one of Microsoft's "Specific Sharing APIs", which a tenant's app may call 300 times in 5 minutes? | Not limited: the budget counts 5 units a request. A text that reads permissions of many files should expect `429` with `Retry-After`, which dc waits for. |
| P7 | Which `scope` has a link whose `scope` Graph leaves out? In the reference's examples a view link has none. | Takes it as anonymous: its URL is left out. |

### Role assignments of sites, lists and list items

Microsoft documents that Graph v1.0 has `GET /sites/{site-id}/permissions`, which lists an app's grants
(`Sites.Selected`) and not who has access, with `Sites.FullControl.All`; and
`GET /sites/{site-id}/lists/{list-id}/permissions` and `.../items/{item-id}/permissions`, whose reference gives as its
example only an application's grant, so what they list for people and groups is unproven (P8). The connector reads
SharePoint's REST API instead, which says who has access
([Who has access to sites, lists and list items](#who-has-access-to-sites-lists-and-list-items)), and what Microsoft
leaves open of it is below. P8 stays open: an answer would let a later level read the same through Graph, with Graph's
cost of 5 a request and one login.

| | Question | What the connector does |
|---|---|---|
| P8 | What do the list and list item permissions of Graph give for people and groups? | Does not read them. |
| P9 | Which application permission on the SharePoint resource lets an app-only caller read role assignments? Microsoft's example for app-only access grants `Sites.FullControl.All` and does not say that a smaller one is enough. | Says to grant `Sites.FullControl.All` and only sends `GET`: the connector changes nothing. A tenant that tries `Sites.Read.All` sees `sharepoint.refused` with `403` if it is not enough. |
| P10 | What do the answers look like with `odata=nometadata`? Microsoft's pages show the header and the verbose form. | The connector reads `value`, the next link as `odata.nextLink` (or `@odata.nextLink`), `Id` and `HasUniqueRoleAssignments`, and an error by the class name that ends its `odata.error.code`, never its message; any other answer than `200` fails the run (`sharepoint.refused`), except `404`, which says the object is gone. |
| P11 | What does a REST request cost in resource units? "CSOM and REST don't have a predetermined resource unit cost." | Counts 2, Microsoft's average, and gives the host a share of the app's budget; the walk waits for the budget and honours `Retry-After`. A tenant that is throttled lowers the budget of the host. |
| P12 | Does `roleassignments` of an object that inherits give its parent's? | Does not depend on it: it asks `HasUniqueRoleAssignments` first and reads only the objects that have their own. |
| P13 | Is the `$skiptoken` link of a list's items valid for as long as a scan takes, and across a stop? | Keeps the link in the state to go on from it; a link the service refuses starts the scan again, which writes nothing twice. |
| P14 | A role assignment names a group, not its members. Is a group's membership part of who has access? | Stores the group as it is (`PrincipalType`, `LoginName`, `Title`). It does not read a group's members: a consumer that needs them reads them from the group's source (Entra, or `GET /_api/web/sitegroups/{id}/users`, which this connector does not ask). |
| P15 | Does a token for `https://{tenant}.sharepoint.com/.default` work at the personal sites' host, `{tenant}-my.sharepoint.com`? | Does not try: a personal site gets one record `permissions-skipped`. A tenant that wants them declares a login for the host and reads them with another text. |
| P16 | What does a share id in the name of a sharing link's group (`SharingLinks.{item}.{kind}.{share id}`) give to someone who holds it, and does the kind say whether the link is open to anyone? Microsoft documents neither the name nor the kinds' meaning beyond their names. | Takes the safe side as it does for Graph's links: leaves the share id out of the name of every group but those of the `Organization...` kinds, unless `links keep-urls` (above), and says so with `@sharepoint.withheld`. A tenant that learns the share id is no credential keeps it with `links keep-urls`. |
| P17 | How does an item in a folder inherit: from the folder, and the folder from its list? Microsoft says an object inherits "the permissions of its parent". | Reads each folder, a list item of its own, as any item, and stores no parent: a consumer follows an item's folder in its `fields` and the list's `listitem` records. |
