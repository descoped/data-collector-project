---
title: "Rate limits per host"
description: >-
  How dc's host limiter keeps the load on each host within the host's limits: request admission, caps, budgets and
  costs, busy and blocked responses, the retry budget, persisted host state, several servers on one store, and a host's
  state in /limits.
order: 8
---

# Rate limits per host

This guide describes how Data Collector (dc) rate limits its requests to each host, and how you inspect and change the
limiter's behaviour. It is for people who write specifications and run the server. The keywords of a `limits` block are
in [Limits](../language/api.md#limits) of `api 1`, the fields of `/limits` in [the REST
API](rest-api.md#limits-per-host), and setting up a shared store in [Running
dc](operations.md#several-instances-postgres).

## Request admission

dc's [host limiter](../glossary.md#host-limiter) has one [gate](../glossary.md#gate) for each host name. Every attempt
of every request to the host is queued at that gate before it is sent: a page of a feed, an item's request, a login's
request, a retry, a redirect hop, and a request that a fetcher such as the browser sends itself for a page. The gate is
a FIFO queue, shared by the tasks of a server.

![An attempt is queued at its host's gate, which adapts to each response](https://github.com/descoped/data-collector-project/blob/master/docs/user/images/host-gate.svg)

At the gate an attempt goes through these steps, as the figure shows:

1. **A block.** While the host has blocked dc, the attempt fails immediately.
2. **A permit.** The attempt waits until it is at the head of the queue and the number of in-flight attempts is below
   the host's concurrency limit.
3. **Units.** When the host has a budget, the attempt waits until the budget has units for its cost.
4. **Its start time.** The attempt waits out a pause the host requested, and the minimum interval between two request
   starts. Then it is sent.

The gate reads every response and adapts the concurrency limit: it raises the limit while the host responds normally,
and lowers it when the host is slow or busy. It pauses the host when the host requests it, and stops sending when the
host has blocked dc. A specification needs no keyword for any of this.

A different scheme or port is not a different host: `https://api.example.com` and `http://api.example.com:8080` share
one gate. Stopping a task ends its waits immediately.

## The limits in a specification

A specification declares only facts about its source: what the owner of the API allows, and how the source signals "slow
down" or "blocked". The limiter never exceeds what the specification declares, and adapts the rest to the host's
responses.

Acme allows 4 concurrent requests, 10 a second, 60 units a minute and 10,000 a day, and a customer costs 2 units. It
returns `451` when it has blocked a client. This specification collects every order with its customer within those
limits. It is the file `examples/compose/acme/acme-orders-limits.dc`, which extends the specification of [Key
concepts](concepts.md#a-specification) with a `limits` block:

```dc
specification AcmeOrdersLimits "The Acme orders, within its limits" {
  uses api 1, jq 1
  topic "acme-orders-limits"

  source "https://api.example.com" {
    header accept = "application/json"

    limits {
      at most 4 at once
      at most 10 per second
      blocked when status 451
      budget 60 per 1m
      budget 10000 per 24h fixed
      cost 2 for get "/customers/*"
    }
  }

  feed orders "/orders?page=${page}" {
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
      call customer(id = jq '.customer')
    }
    next page = jq '.nextPage'
  }

  get customer(id) "/customers/${id}" {
    store customer
  }
}
```

Started with `PUT /tasks` against the Acme stand-in, as in [Getting started](getting-started.md#run-it), the task sent
15 requests and published 12 orders in 25 seconds. The stand-in's log shows why it took that long. dc spends the units
of the minute at an even rate, one a second, so each customer, at 2 units, waits 2 seconds:

```text
[13/Dec/2026:13:01:24 +0000] "GET /orders?page=1 HTTP/1.1" 200
[13/Dec/2026:13:01:25 +0000] "GET /customers/C-101 HTTP/1.1" 200
[13/Dec/2026:13:01:27 +0000] "GET /customers/C-104 HTTP/1.1" 200
[13/Dec/2026:13:01:29 +0000] "GET /customers/C-102 HTTP/1.1" 200
[13/Dec/2026:13:01:31 +0000] "GET /customers/C-103 HTTP/1.1" 200
[13/Dec/2026:13:01:33 +0000] "GET /orders?page=2 HTTP/1.1" 200
[13/Dec/2026:13:01:34 +0000] "GET /customers/C-102 HTTP/1.1" 200
```

`GET /limits/api.example.com`, sent 9 seconds into the run, shows the host's state at that moment:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/limits/api.example.com"
{
  "host" : "api.example.com",
  "limit" : 4,
  "inFlight" : 0,
  "waiting" : 1,
  "spacingMillis" : 100,
  "pauseMillis" : 0,
  "block" : null,
  "tasks" : 1,
  "tasksEnded" : 0,
  "ceiling" : null,
  "stored" : false,
  "share" : null,
  "instances" : 1,
  "fallback" : false,
  "shared" : false,
  "egress" : null,
  "storeRead" : null,
  "budgets" : [ {
    "window" : "1m",
    "fixed" : false,
    "units" : 60,
    "spent" : 9,
    "left" : 51,
    "renewsInMillis" : 51242,
    "sourceLeft" : null,
    "heldForMillis" : null,
    "allotment" : null,
    "store" : null
  }, {
    "window" : "24h",
    "fixed" : true,
    "units" : 10000,
    "spent" : 9,
    "left" : 9991,
    "renewsInMillis" : 39506242,
    "sourceLeft" : null,
    "heldForMillis" : null,
    "allotment" : null,
    "store" : null
  } ]
}
```

The concurrency limit is the specification's 4 at once, and request starts are at least 100 milliseconds apart, from 10
a second. One request is waiting for units. Both budgets have spent 9 units: 1 for the page and 2 for each of 4
customers. The sections below explain each part.

## Caps

A cap is a maximum that the limiter never exceeds, however it adapts:

| Keywords | What they cap |
|---|---|
| `at most n at once` | The requests to the host in flight concurrently, from when each is sent until its response is received. |
| `at most n per second` | The requests started in a second, evenly spaced: 10 a second is one every 100 milliseconds. |
| `at most n per minute` | The same, in a minute. |
| `start with n at once` | Not a cap: the initial concurrency limit of a host the limiter has no state for. |

Without a cap the limiter still limits. A host whose specification declares `at most n at once` starts at `n`, is cut
when it is busy or slow, and grows back to `n`. With `start with n at once` it starts at `n` and doubles after each
window of normal responses, up to the cap. A host with neither starts at the run's `data.collector.worker.threads`.
Request starts are never sent in a burst: the minimum interval between them is the host's response time divided by the
concurrency limit, and never shorter than the specification's rate allows.

When several tasks send to one host, each brings its own specification's caps. The host gets the lowest
`at most n at once` and the slowest rate of the tasks that currently run on it. A task's caps end with the task.

## Budgets and costs

Many APIs give a client a quota: a number of requests or units per hour or day. A per-minute cap cannot express a quota,
because it does not count what was spent an hour ago, by another task or before a restart. A budget does:

- `budget n per <window>` is at most `n` units in any window of that length, such as `1m` or `24h`.
- With `fixed`, the windows start at whole multiples of their length from midnight UTC, as a quota that renews each day
  does.
- A request costs 1 unit unless a `cost` line specifies otherwise. Every attempt spends units: a retry, a redirect hop
  to the host and a login's request too.
- `cost n for get "/path"` applies to the requests whose method and path match, `*` for one segment and `**` for the
  rest of the path. The first line that matches sets the cost.

dc spends a budget at an even rate: a burst of at most a sixtieth of it, then as fast as the window allows. So
`budget 60 per 1m` sends one unit a second, and the customers of the example, at 2 units each, were requested 2 seconds
apart. When the budget has no units left for a request, the request stays queued for them, at most
`data.collector.limits.budget-wait` (1 hour). A longer wait ends the run's work on the host, and the run fails with a
message that names the budget.

A cost can also come from the response. This fragment charges a GraphQL request the cost that the response reports, and
a search 1 unit and 1 more for each result:

<!-- fragment -->
```dc
limits {
  budget 5000 per 1h
  cost 0 or jq '.data.rateLimit.cost' for post "/graphql"
  cost 1 plus 1 per item jq '.results[]' for get "/search"
}
```

Units spent are counted per host, not per task: every task on the host spends from the same count. The count is
persisted in the [host state store](../glossary.md#host-state-store), so it survives a restart of the server. [Budgets
and costs](../language/api.md#budgets-and-costs) has every form of the keywords.

## The source's remaining quota

Many sources report in each response the remaining quota and when it renews. A budget can read that:

<!-- fragment -->
```dc
limits {
  budget 5000 per 1h {
    left from header "x-ratelimit-remaining"
    renews from header "x-ratelimit-reset" as epoch seconds
  }
}
```

The remaining quota that the source reports lowers what dc may spend until the budget renews, and never raises it. At
the renewal, every unit spent before it is available again. The renewal time is read in seconds from now (`as seconds`),
as a time since the epoch (`as epoch seconds`), or as a date (`as date`). A header in the structured form of RFC 9651,
such as `RateLimit`, is read by its item and key. `sourceLeft` in `/limits` shows the remaining quota the source last
reported, less what was spent since.

## Busy and blocked responses

The limiter reads every response. Most responses are normal, and count toward a window of normal responses after which
the concurrency limit may be raised. Some signal "slow down", and some show that the source has blocked dc.

### A busy response

A `429` or a `503` is a busy response, and so is a status that the specification declares with `busy when status n`:

- **With `Retry-After`**, the host is paused until that time, for every task, and its concurrency limit is halved. The
  request is retried when the pause ends.
- **Without it**, the limit is cut by 0.7, and the request backs off with full jitter: at most
  `data.collector.http.backoff.first` (1 second) after the first busy response, doubled after each, up to
  `data.collector.http.backoff.max` (1 minute), each wait a random time below that.
- A `500`, `502` or `504`, a timeout or a lost connection cuts the limit by 0.7 too. A window of responses much slower
  than the host's usual response time cuts it by 0.9.

A `Retry-After` longer than `data.collector.http.retry-after.max` (5 minutes) fails the request. At a host with a
budget, it means that the source's quota is spent: it holds the budget until that time, at most the longest window of
the host's budgets and never more than a day, and the requests wait for it within `budget-wait`.

The Acme stand-in responds to the first `GET /reports` request with `429` and `Retry-After: 3`. The specification
`examples/compose/acme/acme-reports.dc` reads the reports and the partner of each:

```dc
specification AcmeReports "The daily reports of the Acme API, with the partner of each" {
  uses api 1, jq 1
  topic "acme-reports"

  source "https://api.example.com" {
    header accept = "application/json"

    limits {
      at most 4 at once
      blocked when status 451
    }
  }

  get reports "/reports" {
    items jq '.reports[]' key jq '.id' {
      store report
      call partner(id = jq '.partner')
    }
  }

  get partner(id) "/partners/${id}" {
    store partner
  }
}
```

The server's log of its run shows the pause:

```text
13:01:50.241 [] INFO  RunLimits - The host api.example.com is paused for 3000 ms: status 429 with Retry-After
13:01:50.242 [] INFO  RequestSender - The source returned 429 with Retry-After; attempt 2 is sent when the host's pause ends: https://api.example.com/reports
```

One second into the pause, `/limits` shows the concurrency limit halved from 4 to 2, the pause's time left, and the
request that is waiting for it (the other fields left out):

```json
{
  "host" : "api.example.com",
  "limit" : 2,
  "inFlight" : 0,
  "waiting" : 1,
  "pauseMillis" : 1981,
  "block" : null
}
```

### A block

A [block](../glossary.md#block) is a response that shows the source has blocked dc:

- a response with a status that the specification declares with `blocked when status n`;
- a `2xx` response smaller than `blocked when body under n KB`, a stub page in place of content;
- a response with a `cf-mitigated` header, a challenge;
- an HTML page in response to a request whose `Accept`, as the specification declares it, accepts only JSON or XML;
- the third `401` or `403` within a window from a host that responded normally before.

A block fails the request, and every request to the host fails immediately until the block's cool-down ends
(`data.collector.limits.block-cool-down`, 15 minutes). Requests to other hosts continue. The ceiling of the host becomes
half the concurrency limit it had, and rises again a week after the host's last block (`data.collector.limits.forget`).
A run that met 2 blocks of a host (`data.collector.limits.blocks-per-run`) has ended its work there.

The stand-in returns `451` for `GET /partners/<id>`, which the specification above declares as a block. Once the pause
ended, the run read the reports, requested the first partner, and failed:

```text
13:01:53.258 [] INFO  RunLimits - The host api.example.com blocked dc: status 451, which the specification declares a block
```

The first line of the run's `failure-cause` in `GET /health`:

```text
io.descoped.dc.core.limits.HostBlockedException: The host api.example.com blocked dc (status 451, which the specification declares a block): its requests are not sent while the block is active, until 2026-12-13T13:16:53Z
```

`/limits` then shows the block, its remaining time, and the ceiling it set (the other fields left out):

```json
{
  "host" : "api.example.com",
  "limit" : 1,
  "block" : {
    "why" : "BLOCKED",
    "endsInMillis" : 899916,
    "count" : 1
  },
  "tasks" : 0,
  "ceiling" : 1
}
```

A task of `acme-orders-limits.dc` started while the block was active failed before it sent anything, with the same
message: the block applies to every task on the host until its cool-down ends.

Some statuses cannot be declared: `429` and `503` are busy already, a `2xx` or a `3xx` is content or a redirect, one
status cannot be both busy and blocked, and dc handles `401`, `404` and `410` itself
([Limits](../language/api.md#limits) has the codes).

## The retry budget

dc retries a failed attempt only while the host's [retry budget](../glossary.md#retry-budget) allows it: at most a tenth
of the host's responses of the last 2 minutes may be retries, plus 3, or plus the combined threads of the tasks on the
host when that is more. So a host that fails many requests does not receive many more retries. A retry that the budget
refuses fails the request immediately with `No response received`, and the message states why. A request has at most
`data.collector.http.attempts` attempts (3) in any case.

## Inspect and clear a host's state

`GET /limits` lists every host the limiter has a gate for, and every host in the store. `GET /limits/<host>` returns one
host, as above. A host stays in the list after its tasks end, until its gate has been idle for
`data.collector.limits.idle` (10 minutes). [Read the limits](rest-api.md#read-the-limits) has every field.

`DELETE /limits/<host>` ends an active block immediately, as the end of its cool-down would. It also ends a hold of the
host's budgets, which a long `Retry-After` set. The next request then probes the host with one request at a time. After
the block of `api.example.com` above:

```console
$ curl -si -X DELETE -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/limits/api.example.com"
HTTP/1.1 200 OK
Content-Type: application/json
Content-Length: 355

{
  "host" : "api.example.com",
  "limit" : 1,
  "inFlight" : 0,
  "waiting" : 0,
  "spacingMillis" : 3,
  "pauseMillis" : 0,
  "block" : null,
  "tasks" : 0,
  "tasksEnded" : 0,
  "ceiling" : 1,
  "stored" : false,
  "share" : null,
  "instances" : 1,
  "fallback" : false,
  "shared" : false,
  "egress" : null,
  "storeRead" : null,
  "budgets" : [ ]
}
```

The server logs `The block or hold of the host api.example.com is cleared: its next attempt probes it`. The ceiling
stays: clearing a block does not show dc that the host accepts more. A second `DELETE` returns `409`, since no block or
hold is left. Clear a block only when you know its cause, such as a source that blocked dc in error and has said so. If
the host blocks dc again, that block lasts its full cool-down.

## Limits for clients outside dc

A program that is not a specification can share the limiter with the tasks, such as the operator UI's [AI
assistant](ui.md), which calls a model vendor. It requests a permit from the server before each of its requests, and
reports the response's status, rate limit headers and cost afterwards
([Admit a client's request](rest-api.md#admit-a-clients-request)). A block, a pause or a spent budget then applies to
the tasks and the clients of the host alike.

The operator declares each host in the server's configuration, with a name of the operator's choice. The value of
`limits` is the lines of a `limits` block, with the same keywords as in a specification:

```properties
data.collector.limits.admission.llm.origin=https://llm.example.com
data.collector.limits.admission.llm.limits=\
  at most 2 at once\n\
  budget 400000 per 1m { left from header "x-ratelimit-remaining-tokens" }\n\
  cost 2000 or jq '.usage.input_tokens + .usage.output_tokens'
```

Here one unit is one token. Each request is charged 2,000 units at its start, which its reported usage then corrects.
Without `limits`, the host has no declared caps or budgets, and the limiter adapts to its responses only.

The server validates the declarations when it starts. An error stops the start with a message that names the key, the
diagnostic code and the line, never the value:

```text
data.collector.limits.admission.llm.limits is not the lines of a limits block: syntax.expected in line 1
```

The declared limits apply from the first admitted request until the server stops, to tasks that use the host too: of
two caps or budgets, the lower applies. A client cannot be admitted to a host that is not declared.

## Persisted host state

The host state store persists across restarts what the limiter learned of a host: the concurrency limit, the ceiling a
block set, the host's usual response time, an active block, and what was spent of each budget. A new gate for a stored
host starts from that state. A stored block stays active after a restart until it expires.

After the runs above the server was restarted. `GET /limits` then showed the host from the store only, with the limit
and the ceiling the block had left (the other fields left out):

```json
{
  "hosts" : [ {
    "host" : "api.example.com",
    "limit" : 1,
    "block" : null,
    "tasks" : 0,
    "ceiling" : 1,
    "stored" : true,
    "instances" : 0
  } ]
}
```

The store is written immediately on a block and on its clearing, and otherwise at most once a minute for a host whose
state changed. A host that has not been written for twice `data.collector.limits.forget`, with no block, no hold of its
budgets and no units spent in a budget's window that has not ended, is removed from the store. The store contains at
most `data.collector.limits.hosts-kept` hosts (10,000). The server's default store is `local`, a database beside its
indexes: [The host state store](operations.md#the-host-state-store) describes where it is and what to do when it is
damaged.

## Several servers on one store

Several servers that send to the same hosts must together put no more load on each host than one server would. They do
when they share one host state store, `postgres`, in PostgreSQL 18. [Several
instances](operations.md#several-instances-postgres) describes how to set it up.

### How the servers divide a host's limits

Each server holds a lease on each host it sends to, and renews it every `data.collector.limits.lease` (10 seconds):

- **Concurrency.** A host's concurrency limit is the strictest of a block's ceiling and the `at most n at once` of the
  tasks of every server on it, and its minimum interval is the longest that any of them requires. The servers divide the
  limit by what each used, and the shares never add up to more. An idle server's share goes to the busy ones. While no
  cap is set, nothing is divided, and each server adapts to the host from its own responses.
- **Units.** A host's budgets have one count for each host, since a quota belongs to the account. Each server spends
  only from its [allotment](../glossary.md#allotment) of each budget, which it renews with its lease. The allotments and
  what was spent never add up to more than the budget. A budget that the tasks of one server declare applies to the
  tasks of every server that holds a lease on the host's units: when two specifications declare the same window, the
  lower budget applies to both, and a window that only one of them declares applies to both. A server whose tasks
  declare no budget on a host holds no lease on its units, and the other servers' budgets do not apply to it.
- **A block** that one server receives is written to the store immediately, and the others apply it within one lease
  period. `DELETE /limits/<host>` on any server clears it for all. A hold of a budget is shared the same way.
- **A server that stops** releases its leases. The leases of a server that crashes expire three lease periods after
  their last renewal, and its allotments then count as spent, since it may have spent them.
- **The remaining quota the source reports** raises the count once, for every server, at the renewal of the server that
  read it.
- **Addresses.** Servers that send from different addresses each set `data.collector.limits.egress` to the name of
  theirs, so each address has its own concurrency limit. The units stay one count.
- **Clocks.** A server writes the end of its lease by its own clock, and the others read it by theirs. Keep the clocks
  synchronized with NTP, well within the lease period.

Two servers on one store were given `acme-orders-limits.dc` at the same time. The first held the host's whole
concurrency limit, so the second server's first request waited 11 seconds, until a renewal granted it a share. The
stand-in's log, with the address of each server first, then shows their requests side by side:

```text
172.22.0.6 [13/Dec/2026:13:02:34 /customers/C-102 200
172.22.0.5 [13/Dec/2026:13:02:35 /orders?page=1 200
172.22.0.6 [13/Dec/2026:13:02:36 /customers/C-102 200
172.22.0.5 [13/Dec/2026:13:02:36 /customers/C-104 200
172.22.0.6 [13/Dec/2026:13:02:38 /customers/C-101 200
172.22.0.5 [13/Dec/2026:13:02:38 /customers/C-103 200
```

Each task published its 12 orders. Together they sent 30 requests that cost 54 units in 37 seconds, within the budget of
60 a minute.

### Unit allotment per instance

Each server that holds a lease is guaranteed a small minimum, its floor, of every budget: a sixtieth of it, or, if that
is less, what is left divided equally among the servers and one more. The servers that renew leave those units free, so
a server that starts, or has been idle, can send its first requests immediately, without waiting for a busy server to
release units.

The allotments of all the servers together are at most what the budget allows on average in two lease periods, plus a
sixtieth of it, or more when one request costs more. What is left of that is divided according to each server's demand.
An idle server keeps its floor until its gate is dropped after `data.collector.limits.idle`, so with k idle servers a
busy one holds about that total minus k + 1 floors. With 600 units a minute and 20 servers, 19 of them idle, the servers
hold 210 units together and each floor is 10, so the busy server has 10 of the 600, and renews as often as it spends
them. A budget too small for a floor for each server goes to the servers that renew first.

What a server spent reaches the store at its renewal. A request whose allotment is spent waits for a renewal, which
comes about a second after the previous one, and waits for the units within `data.collector.limits.budget-wait`.

### When the store cannot be reached

Each host of a server then falls back to a safe share, one request at a time. The share is none when the server's share
was already zero, because there are more servers than the cap has parts. The server spends only what is left of its
allotments until its lease would have expired, and then nothing. An outage never makes dc increase the load on a host.
After the store fails to reach its database, it refuses calls immediately for one lease period, so no request waits for
a timeout.

The database of the two servers above was stopped for 20 seconds. The first server's log:

```text
13:03:04.512 [dc-host-leases] WARN  HostLimiters - The shared host state store postgres cannot be reached: each host of this instance keeps the safe share, one request at a time, and spends what is left of its allotments of units, until its lease is renewed (IllegalStateException)
13:03:14.699 [XNIO-1 task-2] WARN  HostLimiters - The hosts of the store postgres cannot be listed: IllegalStateException
13:03:14.699 [XNIO-1 task-2] WARN  HostLimiters - The hosts of the store postgres cannot be counted: IllegalStateException
13:03:24.556 [dc-host-leases] INFO  HostLimiters - The shared host state store postgres is reachable again: the leases are renewed
```

The two lines in between came from a request to `/health` while the database was unavailable.
`GET /limits/api.example.com` then showed `"fallback" : true` and `"share" : 1`. [Health](operations.md#health)
describes how `/health` shows the store.

### Why an instance waits for units

`GET /limits/<host>` on the waiting server shows how the store shares the host's budgets. The response has
`"shared" : true`. For each budget, `allotment` is what this server may spend now, and `store` is what the store has
recorded for the budget, read once for the whole host without changing it. `storeRead` reports whether that read
succeeded.

This is the minute's budget on the first server of the two above, 14 seconds into its run:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/limits/api.example.com" \
    | jq '.budgets[0]'
{
  "window": "1m",
  "fixed": false,
  "units": 60,
  "spent": 16,
  "left": 44,
  "renewsInMillis": 56420,
  "sourceLeft": null,
  "heldForMillis": null,
  "allotment": {
    "granted": 19,
    "spent": 4,
    "left": 15,
    "renewedAgoMillis": 4117,
    "expiresInMillis": 25878
  },
  "store": {
    "counted": 15,
    "ended": 0,
    "others": 1,
    "othersGranted": 2,
    "unallotted": 24
  }
}
```

The last renewal granted this server 19 units, and it has spent 4 of them. The store has counted 15 units spent by both
servers, and the other server holds 2. The 24 left are not counted and not held, but a renewal grants only up to 21
units to all the servers together (two lease periods of the budget's rate, and a burst). The two allotments already
contain them, so no renewal can raise the units the servers hold together. Read the fields in this order:

1. **`allotment.left` is above 0.** The server is not waiting for units. Look at `waiting`, `limit` and `share` for the
   concurrency, and at `block` and `pauseMillis`.
2. **`allotment.left` is 0, and `expiresInMillis` is 0 or `null`.** The lease expired or was never granted. `storeRead`
   `false` with `fallback` `true` means a server that cannot renew its lease, and spends only what is left of its
   allotment. `storeRead` `false` with `fallback` `false` means one read failed while renewals work. Look at the store,
   the section `host-state-store` of `/health`, and the warnings in the log.
3. **`allotment.left` is 0, and the lease is live.** The server spent what it was granted, or was granted none. A server
   granted less than its floor is on a budget with no unit left to grant: spent, held, or all in the allotments.
   `store.unallotted` is what the count and the allotments leave of the budget. A renewal grants from it only up to the
   cap of two lease periods for all servers together, so a server with `allotment.left` 0 can wait although
   `store.unallotted` is above 0, and at 0 the units are held.

   `store.counted` is what every server spent in the window, and `store.othersGranted` what the other servers hold now.
   A budget that `counted` has used up renews as `renewsInMillis` shows. A budget whose units the others hold is divided
   again at their next renewals, so a server that spends nothing releases its share, down to its floor, within a few
   lease periods.
4. **`store.ended` is above 0.** A server's lease expired. Its allotment counts as spent at the next renewal of any
   server, so those units are gone from the window.

`store.counted`, `store.ended` and the live allotments (this server's `allotment.granted` and `store.othersGranted`)
never add up to more than `units`. The response does not name the servers. [A budget on a shared
store](rest-api.md#a-budget-on-a-shared-store) has every field.

## Where to read next

- [Limits](../language/api.md#limits) in `api 1`: every keyword of a `limits` block, and its codes.
- [Limits per host](rest-api.md#limits-per-host): `GET /limits` and `DELETE /limits/<host>`, field by field.
- [Several instances](operations.md#several-instances-postgres): the store `postgres`, its keys and its tables.
- [Blocks and budgets](configuration.md#blocks-and-budgets-datacollectorlimits): the operator's configuration keys of
  the limiter.
- [Crawling a site](crawling.md): how a crawl adds a site's `crawl-delay` to its limits.
