---
title: "sharepoint 1"
description: >-
  The connector sharepoint 1, a plug-in: the sites, document libraries, files, lists and pages of SharePoint
  Online through Microsoft Graph, who has access to a library and its files, how to set it up, and its words.
---

# sharepoint 1: reading SharePoint

The connector `sharepoint 1` reads SharePoint Online through Microsoft Graph: every site the collector app can read,
each site's document libraries (Graph calls them drives), each file with its content and, when asked, its previous
versions, each site's lists with their items, its pages with their layout and text, and, when asked, who has access to each
library and to each file and folder in it. It walks each drive and each
list by its delta link, so the first run reads everything and each later run reads what changed since. The connector
is a plug-in (`data-collector-connector-sharepoint`), which the image does not ship.

This document is the connector's guide and its reference: what it reads and stores, the specification, Graph's
limits, how to set it up, and, at the end, its words and codes as its tables give them.

<!-- generated about -->
| | |
|---|---|
| Feature | `sharepoint` |
| Version | 1 |
| Kind | connector |
| Uses line | `uses sharepoint 1` |
| Builds on | `api`, `auth` |
| JSON document | [`sharepoint-1.json`](sharepoint-1.json) |
<!-- end generated about -->

## What it reads, and in what order

| Step | Graph's requests | What is written |
|---|---|---|
| The sites | `sites all`: `GET /sites/getAllSites`, every page; listed sites: `GET /sites/{hostname}:/{path}` each; then each site's subsites, `GET /sites/{id}/sites`. Sorted by id. | nothing yet |
| Each site, in that order | `GET /sites/{id}/drives` and `GET /sites/{id}/lists`, every page | the site's record and its drives' and lists' records, each when its JSON changed since a run wrote it |
| Each drive of the site, sorted by id | its delta: `GET /drives/{id}/root/delta` the first time, the `@odata.nextLink`s, then the `@odata.deltaLink` of the last page in the next run; with `versions all`, `GET /drives/{d}/items/{i}/versions` and `.../versions/{v}/content` for each file; with `permissions`, `GET /drives/{d}/items/{i}/permissions` ([Who has access](#who-has-access)) | each item of each page, and each file's content and versions, and each item's permissions |
| Each list of the site, sorted by id | its delta: `GET /sites/{s}/lists/{l}/items/delta?$expand=fields`, the same way | each item of each page, with its fields |
| The site's pages | `GET /sites/{s}/pages/microsoft.graph.sitePage`, every page; then each page new or changed, `GET /sites/{s}/pages/{p}/microsoft.graph.sitePage?$expand=canvasLayout` | each page new or changed, with its layout |
| Sites, drives, lists and pages no longer read | `GET /sites/{id}` for a site the pass did not find | a record `gone` for each a run read and Graph no longer gives; a record `unread` for each Graph still gives and the text no longer reads |

A list is what Graph lists as neither a document library (`documentLibrary`, read as a drive) nor the library of the
site's pages (`webPageLibrary`, read as pages). One drive or list is read at a time; the files of a page, and the
pages of a site, are downloaded at once, up to `data.collector.worker.threads` and the limits of Graph's host. The
order of the stream depends on the text and on Graph's answers, never on threads or timing.

| Message | Position | Contents |
|---|---|---|
| A site | `site:{siteId}:{hash}` | `site`, as Graph gave it |
| A drive | `drive:{driveId}:{hash}` | `drive` |
| A list | `list:{siteId}/{listId}:{hash}` | `list` |
| A file or a folder | `item:{driveId}/{itemId}:{eTag}` | `item`, as delta gave it, less `@microsoft.graph.downloadUrl`; a file's `content`, as downloaded |
| A deleted file or folder | `item:{driveId}/{itemId}:deleted:{pass}` | `item`, with Graph's `deleted` facet |
| A file larger than one message | the file's position, then `{position}/part/1`, `/part/2`, ... | `content` in parts of at most what one message of the store holds, with `content-parts` and `content-part` records |
| A file above `files up to` | the file's position | `item` and a record `content-skipped` (`size`, `most`) |
| A file's versions, with `versions all` | the file's position | `versions`, Graph's list of them, newest first, the current one first, less each version's `@microsoft.graph.downloadUrl` (a credential); `version/{id}`, the bytes of each previous version new to the pass; a record `version-skipped/{id}` (`size`, `most`) for one above `files up to` |
| A previous version larger than one message | the file's position, then `{position}/version/{id}/part/1`, `/part/2`, ... | `version/{id}` in parts, with `version-parts/{id}` and `version-part` records |
| An item's permissions, with `permissions` | `{position}/permissions`, the item's position and a suffix | `permissions`, `{"value": [...]}`, Graph's effective permissions of the item, less the URL of a link that needs no sign-in; a record `permissions-gone` (`{}`) at a deleted item's position, and for an item Graph does not give when asked ([Who has access](#who-has-access)) |
| A list's item | `listitem:{siteId}/{listId}/{itemId}:{eTag}` | `listitem`, as delta gave it, with its `fields` |
| A deleted list item | `listitem:{siteId}/{listId}/{itemId}:deleted:{pass}` | `listitem`, with Graph's `deleted` facet |
| A page | `page:{siteId}/{pageId}:{eTag}` | `page`, with its `canvasLayout`: its sections, columns and web parts, a text part's `innerHtml`; a record `page-gone` when Graph lists the page and answers `404` for it, and the next pass asks for it again |
| A site, drive, list or page gone | `site:{siteId}:gone:{pass}`, `drive:{driveId}:gone:{pass}`, `list:{siteId}/{listId}:gone:{pass}`, `page:{siteId}/{pageId}:gone:{pass}` | a record `gone` |
| A site, drive or list, or a site's pages, the text no longer reads | `site:{siteId}:unread:{pass}`, `drive:{driveId}:unread:{pass}`, `list:{siteId}/{listId}:unread:{pass}`, `pages:{siteId}:unread:{pass}` | a record `unread` |

`{hash}` is 16 hex digits of SHA-256 of the resource's JSON, so a site, drive or list is written again only when it
changed. `{eTag}` is the item's or page's `eTag` without its quotes: a file whose content or name changed is a new
position.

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
| A drive | `drive:{driveId}` | the hash of its record, its site, and the link of its delta |
| A list | `list:{siteId}/{listId}` | the same |
| A site's pages | `pages:{siteId}` | the pass that read them last |
| A page | `page:{siteId}/{pageId}` | its eTag |

A pass lists a site's drives and lists, writes the record of each whose hash differs from its part's, and removes the
part of each the state had and the listing does not give (`gone`, or `unread` when Graph still lists it and the text
no longer reads it), in commits of at most 64 parts. A run stopped among them lists the site again and goes on: each
record is written once. Which drives and lists the state has for a site is read from the parts when a run begins,
each part saying which site it is of.

A file's download is `GET /drives/{d}/items/{i}/content`, which Graph answers with a redirect to a pre-authenticated
URL at another host. dc follows it without the login's `Authorization`, and keeps the URL by its origin alone
(`https://contoso.sharepoint.com/****`), since the URL is a credential while it lasts. A file larger than what one
message holds is written to a temporary file of dc's, at most `data.collector.http.max-stream-bytes`, and stored in
parts.

A run stopped among a file's parts goes on with them in the next run. When the file changed in between, the next run
writes it at a new position, its new eTag's, and the old item keeps the parts written before the stop, fewer than its
`content-parts` record says: a consumer counts the parts it has before it joins them.

## Who has access

With `permissions libraries` or `permissions files` a pass also stores who has access, as Graph lists the permissions of a
drive item (`GET /drives/{drive-id}/items/{item-id}/permissions`, Microsoft Graph v1.0, *List who has access to a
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
  `shareId`, which are bearer credentials, and carries `"@sharepoint.withheld": ["link.webUrl", "shareId"]` to say what
  was left out; its id, type, scope, expiry, `hasPassword` and identities stay;
- a link that needs a sign-in keeps its URL and `shareId`: the URL alone gives no access to someone who is not signed
  in to the tenant.

`links keep-urls` stores every URL and `shareId` as Graph gives them. They are credentials: the topic's encryption
(`rawdata.encryption.*`) is what protects them, and a topic with them should be encrypted and read only by those who
may open the files. `links` without `permissions libraries|files` is `sharepoint.links-unused`.

**Later passes.** The drive's delta is asked with Graph's preferences for sharing changes, which Microsoft's reference
of the delta describes (*Scanning permissions hierarchies*): `Prefer: hierarchicalsharing,
deltashowremovedasdeleted, deltatraversepermissiongaps, deltashowsharingchanges`. An item that appears because its
sharing changed carries `@microsoft.graph.sharedChanged` (it stays in the stored item). With `files` a delta that
reads changes also asks `deltaExcludeParent`, so that the folders above a changed item, which did not change, are not
given. The walk then does the following:

- a pass that lists a drive from its start (the first, after a `410` that lists it again, or when the level rose)
  reads the permissions of every item it gives;
- a pass that reads changes reads the permissions of each item the delta gives, since Microsoft does not say that a new
  or a moved item is marked when what it inherits changes (open question P2), and, at `libraries`, those of the root
  when Graph marks it;
- when Graph marks a folder (or the root) in such a pass, the permissions of the items below it may have changed and
  Microsoft does not say that they are marked (open question P1): after the delta, the drive is listed from its start
  by a part of its own, `sweep:{driveId}`, and for each item that is not deleted only `{position}/permissions` is
  written, never the item or its content. A run stopped in the sweep goes on in it, and the sweep's part is removed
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

## The specification

The example is `plugins/data-collector-connector-sharepoint/specs/sharepoint.dc`:

```dc
specification SHAREPOINT "Every site, library, file, list and page the collector app can read in SharePoint Online" {
  uses api 1, auth 1, sharepoint 1
  topic "sharepoint-${tenant}"
  parameter tenant = "00000000-0000-0000-0000-000000000000"

  source "https://graph.microsoft.com/v1.0" {
    header User-Agent = "NONISV|Contoso|dc-sharepoint/1"
    limits {
      at most 4 at once
      budget 1250 per 1m
      budget 1200000 per 24h
      cost 1 for get "/v1.0/drives/*/items/*/content"
      cost 1 for get "/v1.0/drives/*/items/*/versions/*/content"
      cost 5 for get "/v1.0/drives/*/items/*/permissions"
      cost 2
    }
  }

  auth entra oauth {
    issuer "https://login.microsoftonline.com/${tenant}/v2.0"
    client id setting 'entra.clientId'
    client secret "sharepoint-client-secret"
    grant client credentials
    scope "https://graph.microsoft.com/.default"
  }

  sharepoint contoso {
    auth entra
    sites all
    drives all
    lists all
    site-pages all
    files up to 2048 MB
    versions latest
    permissions none
  }
}
```

The task gives the tenant's id, a GUID (`PUT /tasks?tenant=...`): Entra's metadata names the GUID form as its issuer,
and dc takes the issuer only as the text writes it.

| Line | What it says |
|---|---|
| `sites all` | Every site the app can read, with personal sites (OneDrive). `sites all except personal` leaves those out. |
| `sites "https://contoso.sharepoint.com/sites/hr", ...` | Only the sites listed, each with its subsites. An app granted `Sites.Selected` must list its sites: Graph refuses it `getAllSites` (`sharepoint.sites-all-refused`). |
| `drives all` | Every document library of each site (the default). `drives none` reads none; `drives Documents, "Shared Documents"` reads those by name. |
| `lists all` | Every list of each site, with its items (the default). `lists none` reads none; `lists Announcements, "Team Tasks"` reads those by display name or name. |
| `site-pages all` | Each site's pages, with their layout and text (the default). `site-pages none` reads none. |
| `files up to n MB` | Stores the content of a file of at most `n` MB, 1 to 8192; a larger file gets a record `content-skipped`. Without the line, every file's content is stored. `files none` stores none. |
| `permissions none` | Stores no permission (the default). `permissions libraries` stores who has access to each library; `permissions files` also to each folder and file in it. [Who has access](#who-has-access) says what each stores and costs. |
| `links drop-anonymous-urls` | With `permissions`: leaves out the URL and `shareId` of a sharing link that needs no sign-in (the default); `links keep-urls` stores them, as credentials. |
| `versions latest` | Stores a file's content as it is now (the default). `versions all` also stores the list of its versions and the bytes of each previous version, each once, by the same rule as a file's content; with `files none` the list only. |

## Graph's limits

Microsoft meters SharePoint by resource units, per app per tenant, by the tenant's licences: from 1,250 units a
minute and 1,200,000 a day for up to 1,000 licences, to 6,250 a minute and 6,000,000 a day for the largest tenants
(Microsoft's page *Avoid getting throttled or blocked in SharePoint Online* lists each tier). A download costs 1 unit;
a listing, a delta page and a page with its layout 2 (Microsoft counts a delta with a token as 1, so `cost 2` keeps
under the budget); a previous version's download 1. The example writes the budgets of the smallest tier; a larger
tenant writes its own. Graph answers `429` or `503` with `Retry-After` when an app goes past its limits, and dc
pauses the host for that long.

Never declare `503` as `blocked when` for Graph: it is how Graph says it is busy.

## A later run, and a resync

A run that ends writes an `end` record; the next run is a new pass. Each drive and list asks for the changes since
its delta link, and only what changed is written: a file or list item with a new eTag, a deleted item, a new one.
A site's pages are listed again, and only a page with a new eTag is fetched. A run stopped in the middle goes on
from the last committed page and writes each position once.

When Graph has forgotten a delta link it answers `410`. The connector then asks for the changes since a time, ten
minutes before the pass that gave the link began, which SharePoint takes; when Graph refuses that too, the drive is
listed again from its start, and its `walk` record names the part and the code `sharepoint.resync`. A list's delta
takes no time (Microsoft documents the time only for a drive's), so a list Graph refuses is listed again at once. dc
writes no position again that the pass wrote. A second resync of a drive or a list in a run, a `410` to it listed
again from its start, fails the run; another drive or list may resync once in the same run.

## Setting it up

In Entra, the tenant's administrator registers an app, gives it a client secret (or a certificate, with `client
certificate` and `audience token endpoint`: [Logins](../../../docs/user/logins.md)), and grants it the application permission
`Sites.Read.All` with admin consent, or `Sites.Selected` and a `read` grant for each site it may read.

| Setting | Value |
|---|---|
| The plug-in | the jar of `data-collector-connector-sharepoint` in a folder of its own under `data.collector.plugins.dir` ([Running dc](../../../docs/user/operations.md#adding-plug-ins)) |
| `data.collector.credentials.sharepoint-client-secret.issuers` | `https://login.microsoftonline.com/<tenant GUID>/v2.0` |
| `data.collector.secrets.*` | the provider that holds the secret `sharepoint-client-secret` |
| `spec.entra.clientId` | the app's client id |
| `rawdata.encryption.*` | a key and salt: a tenant's documents belong in an encrypted topic |
| `data.collector.http.retry-after.max` | `PT5M` or more: Graph's waits may grow |


## Reference

The block, the words, the word it takes of `auth` and the codes of `sharepoint 1`, written from the connector's own
tables. Its JSON document, for tools, is [`sharepoint-1.json`](sharepoint-1.json), and its TextMate grammar, which
colours its words beside [`dc.tmLanguage.json`](../../../docs/language/dc.tmLanguage.json), is
[`sharepoint.tmLanguage.json`](sharepoint.tmLanguage.json).

<!-- generated blocks -->
| Block | What it is | Its lines, in order | Has one at least of |
|---|---|---|---|
| `sharepoint` | What is read of SharePoint Online. | the login, then the sites, then the content | a sites |
<!-- end generated blocks -->

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `sharepoint` | `specification`, the functions | `"sharepoint" name "{" sharepoint-block "}"` |  | Reads the sites, document libraries and files of SharePoint Online through Microsoft Graph, by their delta links. |
| `sites` | `sharepoint`, the sites | `"sites" ( "all" [ "except" "personal" ] \| string { "," string } )` | required; once | The sites read: every site the app can read, with or without personal sites (OneDrive), or the sites listed by their URLs; each with its subsites. |
| `drives` | `sharepoint`, the sites | `"drives" ( "all" \| "none" \| data-name { "," data-name } )` | once; without it: `all` | The document libraries of each site that are read, by name. |
| `lists` | `sharepoint`, the sites | `"lists" ( "all" \| "none" \| data-name { "," data-name } )` | once; without it: `all` | The lists of each site that are read, by name, each with its items: neither a document library, which is a drive, nor the library of the site's pages. |
| `site-pages` | `sharepoint`, the sites | `"site-pages" ( "all" \| "none" )` | once; without it: `all` | Whether each site's pages are read, each with its canvas layout: its sections, columns and web parts. |
| `files` | `sharepoint`, the content | `"files" ( "none" \| "up" "to" number "MB" )` | once; without it: `every file` | Which files' content is stored: a file above the most gets a record content-skipped; a file larger than one message of the store is stored in parts. |
| `versions` | `sharepoint`, the content | `"versions" ( "latest" \| "all" )` | once; without it: `latest` | Whether each file's previous versions are stored beside its content: the list of its versions, and the bytes of each previous version new to the pass. |
| `permissions` | `sharepoint`, the content | `"permissions" ( "none" \| "libraries" \| "files" )` | once; without it: `none` | Whether who has access is stored: the permissions of each document library, or of each library and each folder and file in it, as Graph lists them, less the URL of a sharing link that needs no sign-in, which is a credential (see links). |
| `links` | `sharepoint`, the content | `"links" ( "drop-anonymous-urls" \| "keep-urls" )` | once; without it: `drop-anonymous-urls` | Whether the URL of a sharing link that needs no sign-in (scope anonymous, or none) is stored with the permissions: it is a credential, so it is left out unless the text keeps it; the URL of a link that needs a sign-in is kept. |
<!-- end generated words -->

<!-- generated takes -->
| Word | Of | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|---|
| `auth` | `auth` | `sharepoint`, the login | `"auth" name` | once | The login whose session every request of the connector sends, but one its words send with another login of the block, where it goes to the origin of the source's URL or to one the login lists. |
<!-- end generated takes -->

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `sharepoint.not-a-site` | A listed site is not an https URL with a host and no query or fragment. |
| `sharepoint.site-twice` | A site listed twice. |
| `sharepoint.links-unused` | The line links is given and the text does not read permissions. |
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

### Not yet read: sites, lists and list items

`permissions` reads the libraries and the files and folders in them. It does not read who has access to a site, a list
or a list item, because the connector cannot ask for it with the API a plug-in has.

What Microsoft documents: Graph v1.0 has `GET /sites/{site-id}/permissions`, which lists an app's grants (`Sites.Selected`)
and not who has access, with `Sites.FullControl.All`; and `GET /sites/{site-id}/lists/{list-id}/permissions` and
`.../items/{item-id}/permissions`, whose reference gives as its example only an application's grant, so what they list
for people and groups is unproven (open question P8). SharePoint's own REST API
(`https://{tenant}.sharepoint.com/{site}/_api/web/...`) has the role assignments of a securable object, the web, a list
or a list item (`roleassignments`, with their member and `RoleDefinitionBindings`), and whether it has permissions of
its own (`HasUniqueRoleAssignments`), which would make the connector read the assignments of the objects that differ
from their parent only.

What is missing in dc is a second login for a connector's block. A request to SharePoint's REST API needs a token
whose resource is the tenant's SharePoint host (`https://{tenant}.sharepoint.com/.default`), and Microsoft says app-only
access to it takes a certificate: "all other options are blocked by SharePoint Online" (*Granting access via Entra ID
App-Only*). The token for Graph is for another resource (`https://graph.microsoft.com/.default`), and a token is for one.
A connector's block takes one login (`auth`, once), the model has one (`Connector.login`), dc sends each ask of a walk
with it (`WalkContext.send`: "with the login of the connector's block"), and an ask names no login. The addition that
would make it clean is: a second, named login for the block of a connector; a way for an ask to name the login that
sends it, with the origins that login lists with `for` (`https://contoso.sharepoint.com` and the host of the personal
sites, `https://contoso-my.sharepoint.com`) the origins it may go to. Until then the connector reaches neither.

P8 is the question what the list and list item permissions of Graph give.
