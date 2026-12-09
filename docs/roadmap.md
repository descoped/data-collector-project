---
title: "Roadmap"
description: "What dc is to do next, and what is being considered: releasing, running the work, scheduling."
order: 2
---

# Roadmap

What Data Collector (dc) is to do next, and what is being considered. Nothing on this page is in dc yet: each item
says what dc does today and links to where the documentation says so. The items have no dates. What each release
gives is in [What's new](whats-new.md).

## Next

- **The first release.** dc is built from this repository and runs, but no release is out: there is no image on
  Docker Hub, and you build it yourself ([Getting started](user/getting-started.md)). A release is the server image
  on Docker Hub, in three variants for amd64 and arm64 ([Releasing](releasing.md)). How released versions of the
  SDK's jars are distributed is not decided yet; until then they are SNAPSHOTs on maven.descoped.io.
- **Work in processes of its own.** Today every step of a run, a `process` step's processor included, runs in the
  server's own process ([The engine](developer/engine.md)). The work on the entries of a page is to be able to run in
  processes or containers that dc starts, with the same stream: the same positions, in the same order, each once.

## Later

- **Runs on a schedule.** The server runs a task only when it is asked to, with `PUT /tasks`
  ([The REST API](user/rest-api.md)). A scheduler would start a specification at the times it is given, one task per
  topic as now.
