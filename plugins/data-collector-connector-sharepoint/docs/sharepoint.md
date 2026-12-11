---
title: "sharepoint 1"
description: >-
  The connector sharepoint 1, a plug-in: the sites, document libraries, files, lists and pages of SharePoint
  Online through Microsoft Graph, how to set it up, and its words.
---

# sharepoint 1: reading SharePoint

The connector `sharepoint 1` reads SharePoint Online through Microsoft Graph: every site the collector app can read,
each site's document libraries (Graph calls them drives), each file with its content and, when asked, its previous
versions, each site's lists with their items, and its pages with their layout and text. It walks each drive and each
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
| Each drive of the site, sorted by id | its delta: `GET /drives/{id}/root/delta` the first time, the `@odata.nextLink`s, then the `@odata.deltaLink` of the last page in the next run; with `versions all`, `GET /drives/{d}/items/{i}/versions` and `.../versions/{v}/content` for each file | each item of each page, and each file's content and versions |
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
| `sharepoint.out-of-range` | A number of megabytes of the line files that is 0 or above 8192. |
| `sharepoint.resync` | Graph refused a drive's delta link and the changes since a time, or a list's delta link: the drive or the list is listed again from its start. |
| `sharepoint.sites-all-refused` | Graph refused the listing of every site (403): the app may read only the sites it was granted, which the text lists. |
| `sharepoint.site-not-found` | Graph answered a listed site with 404. |
| `sharepoint.no-link` | A page of a drive's or a list's delta has neither a next link nor a delta link. |
| `sharepoint.refused` | Graph answered what the walk cannot go on from. |
| `sharepoint.not-json` | Graph answered with what is not JSON. |
<!-- end generated codes -->

## Not yet read

Permissions are not read yet. An item's `shared` facet is in its stored JSON.
