---
title: "Graph"
description: >-
  The changes of a Microsoft Graph drive, a SharePoint document library or a OneDrive, by its delta link.
order: 2
---

# Graph

Microsoft Graph: the changes of a drive (a SharePoint document library or a OneDrive) by its delta link. The first
pass lists every item of the drive; its last page returns the delta link, which the pass carries, and the next pass
requests what changed since. A delta link the source has expired returns `410`, and the feed re-lists the drive.

| Specification | Collects |
|---|---|
| [`drive-delta-spec.dc`](specs/drive-delta-spec.dc) | the items of a drive and then their changes, pages linked by a full URL (`next link`), the delta link carried (`carry link`), a `410` that restarts the drive (`restart when status 410`) |

The specification names no login: a deployment provides the source's `Authorization` header, or adds an `oauth` login
to Microsoft Entra ID, as the [SharePoint connector](../../plugins/connector-sharepoint/docs/sharepoint.md)
does for a whole tenant.

## What its tests verify

The module is a module of tests only, on dc's test kit (`src/test/java/module-info.java`), and depends on nothing else
of dc except the simulator of Graph (`simulators/graph`) and, in its tests, the OData reader `odata`
(`GraphBoundaryTest`).

- `SpecificationTextsTest`: the specification is in the formatter's layout, prints back to its model and passes dc's
  validation.
- `delta.DriveDeltaGoldenRunTest`: the specification against a delta simulated from Microsoft's public documentation of
  driveItem delta (`src/test/resources/recorded/drive-delta`, and `drive-delta-resync`, whose delta link has expired),
  compared with the files in `src/test/resources/golden/drive-delta` and `drive-delta-resync`; `-Dgolden.update=true`
  rewrites them.
- `draft.DraftedDriveDeltaTest`: the draft from Graph's metadata (`src/test/resources/documents/graph-v1.0-cut.xml`, a
  cut of Microsoft's `$metadata`, under the MIT license, its notice beside it), made with dc's OData reader (`odata`),
  and the handwritten specification, run against one simulated tenant (`GraphTenant`), return the same positions on each
  pass.
