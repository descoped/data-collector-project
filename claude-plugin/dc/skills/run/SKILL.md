---
name: run
description: >-
  Runs a dc specification as a task on a Data Collector server and reads the result: starts it with PUT /tasks and
  its settings (limit, read-ahead, debug, previous, and the specification's own parameters), watches it, stops it,
  reads how it ended from /health (COMPLETED, FAILED, CANCELED, the failure cause, requests, positions published),
  reads what was stored (the topic, its positions and manifests, the files of a topic), goes on after a stop, runs it
  again to collect only what changed, and recrawls. Use this whenever the user wants to run, start, stop, resume,
  repeat, schedule or test-run a specification or a .dc file, asks what a task did, why a run failed or stopped, how
  many requests or entries it made, where the collected data is or how to read it, or how to collect only the new
  entries, even if they say "job", "collection" or "scrape" instead of "task".
compatibility: dc 4.0 (not yet released); Claude Code; a running dc (dc:start)
metadata:
  docs: https://dc.descoped.io/docs/user/rest-api/
---

# Run a specification and read what it collected

A **task** is one run of a specification on the server. It writes to one **topic** (the specification's `topic`, with
its parameters filled in): each entry is a **position**, named by its key, with the answer's bytes and a manifest of
how dc got them. dc keeps a record of every page it completed in a second topic, `<topic>-pages`, which is how a run
that stops goes on where it stopped and a later run collects only what is new. Needs a running dc: `dc:start`.
The specification comes from `dc:specify`.

`<plugin>` is `${CLAUDE_PLUGIN_ROOT}`. Below, `<folder>` is the folder `dc-up.sh` was given (default `dc`), and
`dc-api.sh` is `sh <plugin>/scripts/dc-api.sh <folder>`: it adds the bearer token itself, so the token is never typed,
shown or put in a file. Raw requests: [REST API](../../docs/user/rest-api.md).

## Workflow

1. **Check first**: `dc-api.sh validate spec.dc` (or `<plugin>/scripts/check.sh spec.dc` with no server). Fix
   diagnostics with `dc:specify`. `PUT /tasks` checks again, so a text that fails is refused with `400` and its
   diagnostics, and no task starts.
2. **Start a small run**: `dc-api.sh run spec.dc limit=20`. The answer is `201 Created` and the new task is running.
   Settings are query parameters ([Task settings](../../docs/user/rest-api.md#task-settings)):

   | Setting | Meaning |
   |---|---|
   | `limit=n` | end the stream early, after about n entries (a page the limit cuts is not kept; the next run writes the rest) |
   | `read-ahead=n` | how many positions a feed may count while it asks for its next page (default 0) |
   | `debug=true` | log every answer fetched, secrets masked |
   | `previous=<topic>` | a crawl only: the topic of an earlier crawl to compare with: a recrawl |
   | `<name>=<value>` | the value of a parameter the specification declares (`parameter name = default`), read as the default's type; an unknown name is refused |

   A task is also refused when another task writes the same topic, so run one specification per topic at a time.
3. **Watch it**: `dc-api.sh tasks` lists the tasks that run (an empty list: none runs); a run of a few pages ends within
   seconds. `dc-api.sh stop <task-id>` stops one (`CANCELED`); a stopped task can be started again and goes on.
4. **Read how it ended**: `dc-api.sh last` prints the latest ended task: `status`, `requests`, `published` (the entries
   written in this run), and the failure's last cause. For everything, `dc-api.sh health all`.

   | Status | Means |
   |---|---|
   | `COMPLETED` | every listing ended, or the task's `limit` ended the stream |
   | `FAILED` | a request failed after its attempts, a step failed, a secret was unbound, a host blocked the run, or the store refused a write: read `failure`, then the server's log (`docker compose ... logs dc`) |
   | `CANCELED` | stopped with `DELETE /tasks/<id>`, or the server stopped |

   Whatever way a run ends, what it wrote stays written, in the source's order, and it writes nothing after a failure
   ([How a run ends](../../docs/user/specifications.md#how-a-run-ends)).
5. **Read what was stored** (below), and check it is what the user meant to collect before running without `limit`.
6. **Run it without `limit`**, or again later: the second run does not start over. A feed asks again from where its
   record of pages says it ended and writes only positions the topic lacks; a crawl compares with `previous`. In
   `acme-orders.dc`, the first run sent three requests and wrote 12 orders; the second sent one request and wrote none
   ([Run it again](../../docs/user/getting-started.md#run-it-again)).

## Reading what was collected

- **The topic as plain files** (one folder per position: the answer as `order.json`, and `manifest.json` with the URL
  asked for, the status, headers, `content-key`, `content-type`, `content-length`, timings): enabled by
  `data.collector.dump.enabled=true`, `data.collector.dump.topic=<topic>` and `data.collector.dump.directory`. The
  Acme setup of `dc:start` dumps `acme-orders` to `<folder>/local/rawdata/dump/acme-orders`; for another topic start dc
  with `ACME_DUMP_TOPIC=<topic>` or add the keys to `<folder>/local/conf/application.properties` and restart
  (`docker compose ... restart dc`). [A topic as files](../../docs/user/operations.md#a-topic-as-files).
- **The topics themselves** are Avro files in `<folder>/local/rawdata/store` (a file closes each minute: what a task
  wrote is there soon after it ends), or in PostgreSQL with the `postgres` setup. They are read with rawdata's tools
  or by dumping, not by hand. [What a position stores](../../docs/user/concepts.md#topic-position-and-the-content-stream).
- **The record of pages**, `<topic>-pages`, is dc's own: do not write to it or delete from it.

## Going on, repeating, recrawling

- **After a stop or a failure**: start the same specification again with the same parameters. It goes on where the
  topic's records say it stopped, and writes each position once ([How a run resumes](../../docs/user/specifications.md#how-a-run-resumes)).
  A change of the text that changes the requests starts a new pass.
- **Collecting only what changed**: with `carry` in the text, a later run starts from the value the pass before kept
  ([Carried values](../../docs/user/specifications.md#carried-values-for-the-next-pass)); without it, every run asks again
  and stores only new positions. A crawl is recrawled with `previous=<topic of the earlier crawl>`, which stores only
  pages whose bytes changed ([Recrawling](../../docs/user/crawling.md#recrawling-storing-only-what-changed)).
- **On a schedule**: dc has no scheduler: it runs a task when asked. Use cron, a CI job or a Kubernetes CronJob that
  calls `PUT /tasks` with the specification (the same request `dc-api.sh run` makes) and checks `/health`; see
  [Running dc](../../docs/user/operations.md).

## When a run fails or surprises

Read `dc-api.sh last` first, then the task's failure (`dc-api.sh health all`, `worker-history[0].failure-cause`), then
`debug=true` on a small `limit`. The usual causes: a source answered an error (`HttpErrorException ... [404]`: the path or a
variable is wrong, check it with a dry run); a secret is not bound to the origin it is sent to; a host blocked the run
(`dc:operate`, limits: `dc-api.sh limits`); the source changed its answer so a query finds nothing (a wrong query is
reported, never silently empty: [Invalid queries](../../docs/language/api.md#invalid-queries)). A run that publishes nothing
because every position exists is not an error. [Specifications, how a run ends](../../docs/user/specifications.md#how-a-run-ends)
lists what ends a run.
