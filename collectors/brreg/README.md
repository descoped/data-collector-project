---
title: "Brreg"
description: >-
  Norway's public register of legal units, Enhetsregisteret: its units page by page, their updates since a date, and
  the whole download.
order: 1
---

# Brreg

Brønnøysundregistrene's Enhetsregisteret, the public register of Norway's legal units: its units page by page, the
updates of its units since a date, and its whole download as one large JSON array. The register is open: no login, no
agreement, no setting. Its specifications run as the Acme example of
[Getting started](../../docs/user/getting-started.md) does.

| Specification | Collects |
|---|---|
| [`enhetsregisteret-test-spec.dc`](specs/enhetsregisteret-test-spec.dc) | the units, a feed of 20 a page read with jq, the next page one more than the page; the register stops paging after 10 000 units, so a task gives it a limit (`limit=499`) |
| [`enhetsregisteret-updates-spec.dc`](specs/enhetsregisteret-updates-spec.dc) | the updates since a date: a feed whose start is a request for the first update, and a call for each unit's document |
| [`enhetsregisteret-download-spec.dc`](specs/enhetsregisteret-download-spec.dc) | the whole register as one gzip JSON array, split as it is read (`json-items`) |

## Running one against the register

A specification is the body of `PUT /tasks`, from the repository's root:

```sh
just run collectors/brreg/specs/enhetsregisteret-test-spec.dc limit=499 read-ahead=30
```

## What its tests verify

The module is a module of tests only, on dc's test kit (`src/test/java/module-info.java`), and depends on nothing else
of dc (`BrregBoundaryTest`).

- `SpecificationTextsTest`: each specification is in the formatter's layout, prints back to its model and passes dc's
  validation.
- The golden runs, a package for each specification (`enheter`, `updates`, `download`): each runs its specification
  against responses recorded from the register (`src/test/resources/recorded`), once and as a stop and a resume on one
  store, and compares what it published with the files in `src/test/resources/golden`. `-Dgolden.update=true` rewrites
  them; read their diff. The dry runs of a page (`EnheterDryRunTest`, `DownloadDryRunTest`) return what the golden runs
  published for it. `UpdatesQueryPinsTest` pins the jq queries of the updates feed on a scripted feed with the same
  structure.
- The live tests, tagged `live`, run each specification against the register itself
  (`./mvnw verify -P live -pl collectors/brreg -am`, and weekly in `live.yml`), the download into a store that discards
  what it receives. `HostLimiterSoakTest` runs the host limiter against the register for a bounded time
  (`-Dsoak.duration`, `PT20M` by default, at most `PT30M`) and writes each of its decisions to
  `target/limits-soak/<host>.jsonl` (`LimitsRecord`, through the engine observer the module provides, `LimitsObserver`),
  which `live.yml` retains for 30 days.

The recordings are made by [`src/test/recording/record-brreg.py`](src/test/recording/record-brreg.py), from the
repository's root; it keeps only what identifies no private person (a sole proprietorship's name is redacted).
