---
title: "MOVEit"
description: >-
  The files of a MOVEit Transfer folder, downloaded page by page with a login whose token expires.
order: 3
---

# MOVEit

MOVEit Transfer, a product with a public REST API: the files of a folder, downloaded page by page with a login whose
token expires. It serves any MOVEit Transfer server. It is tested against a server simulated from the product's public
REST API reference; it has not been run against a live server lately.

| Specification | Collects |
|---|---|
| [`moveit-test-spec.dc`](specs/moveit-test-spec.dc) | the files of the folder `/Home/moveitapi`, five to a page by upload time, each file's entry and its download, with a password grant whose token expires (`expires after`) and a `stop when` that compares two numbers of the page |

## Running one against a server

`moveit-test-spec.dc` reads its user name as a setting and its password as a secret, from the files of
`local/secrets/specs`, which the stack mounts on `/secrets`. The file contains exactly the password, without a trailing
newline (`printf '%s' "$password" > data-collector-server/local/secrets/specs/moveIt.server.password`):

```properties
data.collector.settings.moveIt.server.username=
data.collector.secrets.provider=mounted
data.collector.secrets.mounted.directory=/secrets
# The password goes only to the MoveIt server
data.collector.credentials.moveIt.server.password.origins=https://moveitapitest.ssb.no
```

## What its tests verify

The module is a module of tests only, on dc's test kit (`src/test/java/module-info.java`), and depends on nothing else
of dc (`MoveItBoundaryTest`).

- `SpecificationTextsTest`: the specification is in the formatter's layout, prints back to its model and passes dc's
  validation.
- `files.FilesGoldenRunTest`: the specification against the simulated server, once and as a stop and a resume on one
  store, compared with the files in `src/test/resources/golden/moveit-test`; `-Dgolden.update=true` rewrites them; read
  their diff.
- `simulator.MoveItTransfer`: the simulated server, from the product's public REST API reference (the password grant,
  the folders, the files of a folder page by page and their download, with fictional data), and `MoveItTransferTest`,
  its responses the golden runs do not reach.
