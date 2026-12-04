# Roadmap

Data Collector is being modernised. 2.x is retired: it gets no further releases, and its repositories redirect here.
What has changed is in the [changelog](CHANGELOG.md); this page is what comes next.

## 3.0.0: the migration (done, not released)

3.0.0 made dc fully operational again on the Descoped 3.x libraries, current dependencies and JDK 27, with the
behaviour of 2.x: one repository and one Maven reactor, the server image in three variants for amd64 and arm64, the
security rules of [`CLAUDE.md`](.claude/CLAUDE.md), the documentation in `docs/`, and the defects found in the 2.x
code fixed one by one. Every example specification runs offline in the build and is compared with a recorded
stream. Its last commit on master is the tag `base-4.0.0`. A release is the owner's decision.

## 4.0.0: the modernisation (in progress)

dc keeps what it can do. How it is built, and how a specification is written, change; nothing is kept for
compatibility. In this order:

1. **A specification is a value, checked before it runs.** The model of a specification stands on its own, apart
   from the Java builders and the engine. A wrong specification is refused with a list of what is wrong and where,
   and can be checked without running it.
2. **A text language for specifications.** Authors write a text file; the server takes nothing else, and the JSON
   and YAML form is gone.
3. **One owner of the stream.** One component per run owns the order, the resume and every write to the content
   store, and a stalled run can be cancelled. Structured concurrency (a preview feature of JDK 27) is used here.
4. **Sources as plug-ins.** A way to fetch and a query language are providers; HTML can be queried; tokens are
   renewed during a run.
5. **Runners.** The work on the entries of a page can run in spawned processes or containers; the stream is the
   same.
6. **Crawl.** A crawl of a site gives a deterministic stream that can be resumed.

Each step is proven the same way: every example specification still publishes the stream it published before.

## Open

- A task scheduler, to run a specification on a schedule. The server only runs tasks on request (`PUT /tasks`).

Known issues listed in 2.x, not yet confirmed:
- Correlation ids are not generated correctly.
- The last event list is not captured when an `HttpErrorException` is raised.
