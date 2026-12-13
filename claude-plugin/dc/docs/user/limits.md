---
title: "Being gentle with hosts"
description: >-
  How dc's host limiter keeps each host's load within what the host allows: what every request waits for, caps,
  budgets and costs, busy and blocked answers, the retry budget, what it keeps over a restart, several servers on one
  store, and the state of a host in /limits.
order: 8
---

# Being gentle with hosts

This guide tells how Data Collector (dc) keeps the load on each host within what the host allows, and how you see and
change what it does. It is for people who write specifications and run the server. The words of a `limits` block are
in [Limits](../language/api.md#limits) of `api 1`, the fields of `/limits` in
[the REST API](rest-api.md#limits-per-host), and setting up a shared store in
[Running dc](operations.md#several-instances-postgres).

## What every request waits for

dc's [host limiter](../glossary.md#host-limiter) keeps one [gate](../glossary.md#gate) for each host name. Every
attempt of every request to the host waits at that gate before it is sent: a page of a feed, an item's request, a
login's request, a retry, a redirect hop, and a request a fetcher such as the browser makes of its own for a page. The
gate serves the attempts in the order they come, and the tasks of a server share it.

![An attempt waits at its host's gate, which learns from each answer](https://github.com/descoped/data-collector-project/blob/master/docs/user/images/host-gate.svg)

At the gate an attempt goes through these steps, as the figure shows:

1. **A block.** While the host has blocked dc, the attempt fails at once.
2. **Its turn and a free place.** The attempt waits until it is first in line and fewer attempts are in flight than
   the host's limit.
3. **Units.** When the host has a budget, the attempt waits until the budget has units for its cost.
4. **Its start time.** The attempt waits out a pause the host asked for, and the spacing between two starts. Then it
   is sent.

The gate reads each answer. It learns how many attempts at once the host takes: it sends more while the host answers
well, and fewer when the host is slow or busy. It pauses the host when the host asks, and stops sending when the host
has blocked dc. A text needs no word for any of this.

A scheme or a port does not make another host: `https://api.example.com` and `http://api.example.com:8080` share one
gate. A wait ends at once when its task is stopped.

## A text's limits

A text says only what is true of its source: what the owner of the API allows, and how the source says "slow down" or
"blocked". The limiter never passes what the text says, and learns the rest.

Acme allows 4 requests at once, 10 a second, 60 units a minute and 10,000 a day, and a customer costs 2 units. It
answers `451` when it has blocked a client. This specification collects every order with its customer within those
limits. It is the file `examples/compose/acme/acme-orders-limits.dc`, which grows the text of
[Key concepts](concepts.md#a-specification) by its `limits` block:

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

Started with `PUT /tasks` against the Acme stand-in, as in [Getting started](getting-started.md#run-it), the task
sent 15 requests and published 12 orders in 25 seconds. The stand-in's log shows why it took that long. dc spends the
units of the minute evenly, one a second, so each customer, at 2 units, waits 2 seconds:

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

The limit is the 4 at once of the text, and starts are at least 100 milliseconds apart, from 10 a second. One request
waits, for units. Both budgets have spent 9 units: 1 for the page and 2 for each of 4 customers. The sections below
explain each part.

## Caps

A cap is a number the limiter never passes, whatever it learns:

| Words | What they cap |
|---|---|
| `at most n at once` | The requests to the host in flight at one time, from when each is sent until its answer is in. |
| `at most n per second` | The requests started in a second, spaced evenly: 10 a second is one each 100 milliseconds. |
| `at most n per minute` | The same, in a minute. |
| `start with n at once` | Not a cap: where the limiter starts a host it knows nothing of yet. |

Without a cap the limiter still limits. A host whose text says `at most n at once` starts at `n`, is cut when it is
busy or slow, and grows back to `n`. With `start with n at once` it starts at `n` and doubles after each window of good
answers, up to the cap. A host with neither starts at the run's `data.collector.worker.threads`. Starts are never sent
in a burst: they are spaced by the host's own answer time divided by the limit, and never closer than the text's rate.

When several tasks reach one host, each brings its own text's caps. The host gets the lowest `at most n at once` and
the slowest rate of the tasks that run on it now. A task that ends takes its caps with it.

## Budgets and costs

Many APIs give a client a quota: so many requests or units in an hour or a day. A cap of so many a minute cannot say
that, since it knows nothing of what was spent an hour ago, by another task or before a restart. A budget does:

- `budget n per <window>` is at most `n` units in any window of that length, such as `1m` or `24h`.
- With `fixed`, the windows start at whole multiples of their length from midnight UTC, as a quota that renews each
  day does.
- A request costs 1 unit unless a `cost` line says otherwise. Every attempt spends: a retry, a redirect hop to the
  host and a login's request too.
- `cost n for get "/path"` holds for the requests whose method and path match, `*` for one segment and `**` for the
  rest of the path. The first line that matches gives the cost.

dc spends a budget evenly: at most a sixtieth of it at once, then as the window allows. So `budget 60 per 1m` sends
one unit a second, and the customers of the example, at 2 units each, went out 2 seconds apart. A request whose units
are spent waits for them in its turn, at most `data.collector.limits.budget-wait` (1 hour). A longer wait ends the
run's work on the host, and the run fails with a message that names the budget.

A cost can also come from the answer. This fragment charges a GraphQL request what the answer says it cost, and a
search 1 unit and 1 more for each result:

<!-- fragment -->
```dc
limits {
  budget 5000 per 1h
  cost 0 or jq '.data.rateLimit.cost' for post "/graphql"
  cost 1 plus 1 per item jq '.results[]' for get "/search"
}
```

What tasks spend is the host's, not the task's: every task on the host spends from the same count. The count is kept
in the [store of host state](../glossary.md#store-of-host-state), so it outlives a restart of the server.
[Budgets and costs](../language/api.md#budgets-and-costs) has every form of the words.

## The source's own count

Many sources say in each answer how much is left of the quota and when it renews. A budget can read that:

<!-- fragment -->
```dc
limits {
  budget 5000 per 1h {
    left from header "x-ratelimit-remaining"
    renews from header "x-ratelimit-reset" as epoch seconds
  }
}
```

What the source says is left lowers what dc may spend until the budget renews, and never raises it. When the renewal
comes, every unit spent before it is free. The renewal time is read in seconds from now (`as seconds`), as a time
since the epoch (`as epoch seconds`), or as a date (`as date`). A header in the structured form of RFC 9651, such as
`RateLimit`, is read by its item and key. `sourceLeft` in `/limits` shows what the source last said is left, less what
was spent since.

## Busy and blocked answers

The limiter reads every answer. Most answers are good, and count toward a window of good answers after which the limit
may grow. Some say "slow down", and some say that the source has blocked dc.

### A busy answer

A `429` or a `503` is a busy answer, and so is a status the text names with `busy when status n`:

- **With `Retry-After`**, the host is paused until that time, for every task, and its limit is halved. The request
  is sent again when the pause ends.
- **Without it**, the limit is cut by 0.7, and the request backs off: at most `data.collector.http.backoff.first`
  (1 second) after the first busy answer, doubled after each, up to `data.collector.http.backoff.max` (1 minute), each
  wait a random time below that.
- A `500`, `502` or `504`, a timeout or a lost connection cuts the limit by 0.7 too. A window of answers much slower
  than the host's usual answer time cuts it by 0.9.

A `Retry-After` longer than `data.collector.http.retry-after.max` (5 minutes) fails the request. At a host with a
budget, it is the source's word that the quota is spent: it holds the budget until that time, at most the longest
window of the host's budgets and never more than a day, and the requests wait for it within `budget-wait`.

The Acme stand-in answers the first ask of `GET /reports` with `429` and `Retry-After: 3`. The specification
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
13:01:50.242 [] INFO  RequestSender - The source answered 429 with Retry-After; attempt 2 is sent when the host's pause ends: https://api.example.com/reports
```

One second into the pause, `/limits` shows the limit halved from 4 to 2, the pause's time left, and the request that
waits for it (the other fields left out):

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

A [block](../glossary.md#block) is an answer that says the source has blocked dc:

- an answer with a status the text names with `blocked when status n`;
- a `2xx` answer smaller than `blocked when body under n KB`, a stub page in place of content;
- an answer with a `cf-mitigated` header, a challenge;
- an HTML page to a request whose `Accept`, as the text writes it, takes only JSON or XML;
- the third `401` or `403` within a window from a host that answered well before.

A block fails the request, and every request to the host fails at once until the block's cool-down ends
(`data.collector.limits.block-cool-down`, 15 minutes). Requests to other hosts go on. The ceiling of the host becomes
half the limit it had, and rises again a week after the host's last block (`data.collector.limits.forget`). A run that
met 2 blocks of a host (`data.collector.limits.blocks-per-run`) has ended its work there.

The stand-in answers `GET /partners/<id>` with `451`, which the text above names as a block. Once the pause ended,
the run read the reports, asked for the first partner, and failed:

```text
13:01:53.258 [] INFO  RunLimits - The host api.example.com blocked dc: status 451, which the text says is a block
```

The first line of the run's `failure-cause` in `GET /health`:

```text
io.descoped.dc.core.limits.HostBlockedException: The host api.example.com blocked dc (status 451, which the text says is a block): its requests are not sent while the block holds, until 2026-12-13T13:16:53Z
```

`/limits` then shows the block, how long it holds, and the ceiling it left (the other fields left out):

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

A task of `acme-orders-limits.dc` started while the block held failed before it sent anything, with the same message:
the block holds for every task on the host until its cool-down ends.

A status the text cannot name: `429` and `503` are busy already, a `2xx` or a `3xx` is content or a redirect, one
status is not both busy and blocked, and `401`, `404` and `410` are dc's to read
([Limits](../language/api.md#limits) has the codes).

## The retry budget

A failed attempt is tried again only while the host's [retry budget](../glossary.md#retry-budget) allows: at most a
tenth of the host's answers of the last 2 minutes may be retries, plus 3, or plus the threads of the tasks on the host
together when that is more. So a host that fails many requests does not get many more retries. A retry the budget
refuses fails the request at once with `No response received`, and the message says why. A request has at most
`data.collector.http.attempts` attempts (3) in any case.

## See and clear a host's state

`GET /limits` lists every host the limiter holds a gate for, and every host the store keeps. `GET /limits/<host>`
gives one host, as above. A host stays in the list after its tasks end, until its gate has been idle for
`data.collector.limits.idle` (10 minutes). [Read the limits](rest-api.md#read-the-limits) has every field.

`DELETE /limits/<host>` ends a block in force now, as its cool-down would. It also ends a hold of the host's
budgets, which a long `Retry-After` set. The next request then tries the host at one at once. After the block of
`api.example.com` above:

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
stays: clearing a block does not tell dc that the host takes more. A second `DELETE` answers `409`, since no block or
hold is left. Clear a block only when you know why it came, such as a source that blocked dc by mistake and has said
so. A host that blocks again blocks for its full cool-down.

## What the limiter keeps

What the limiter learned of a host outlives a restart in the store of host state: the limit, the ceiling a block
left, the host's usual answer time, a block in force, and what was spent of each budget. A gate made for a host the
store keeps starts where the last one stopped. A block written there holds after a restart until its time.

After the runs above the server was restarted. `GET /limits` then showed the host from the store alone, with the
limit and the ceiling the block had left (the other fields left out):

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

The store is written at once on a block and on its clear, and otherwise at most once a minute for a host whose state
changed. A host not written for twice `data.collector.limits.forget`, with no block, no hold of its budgets and no units
spent in a budget's window that has not ended, is forgotten. The store
keeps at most `data.collector.limits.hosts-kept` hosts (10,000). The server's own store is `local`, a database beside
its indexes: [The store of host state](limits.md#what-the-limiter-keeps) tells where it is and what to do when it
is damaged.

## Several servers on one store

Several servers that send to the same hosts must press each host no harder together than one server would. They do
when they share one store of host state, `postgres`, in PostgreSQL 18.
[Several instances](operations.md#several-instances-postgres) tells how to set it up.

### How the servers share

Each server holds a lease on each host it sends to, and renews it every `data.collector.limits.lease` (10 seconds):

- **Requests at once.** A host's requests at once are the strictest of a block's ceiling and the `at most n at once`
  of the tasks of every server on it, and its spacing the longest any of them asks. The servers divide them by what
  each used, and the shares never add up to more. An idle server gives its part to the busy ones. While no cap is set,
  nothing is divided, and each server learns the host from its own answers.
- **Units.** A host's budgets are one count for each host, since a quota belongs to the account. Each server spends
  only from its [allotment](../glossary.md#allotment) of each budget, which it renews with its lease. The allotments
  and what was spent never add up to more than the budget. A budget that the tasks of one server declare holds for
  the tasks of every server that holds a lease on the host's units: of two texts that declare the same window, the
  lower budget holds for both, and a window only one of them declares holds for both. A server whose tasks declare no
  budget on a host holds no lease on its units, and the budgets of the others do not hold it.
- **A block** one server meets is written to the store at once, and the others take it within one lease period.
  `DELETE /limits/<host>` on any server clears it for all. A hold of a budget is shared the same way.
- **A server that stops** gives its leases back. The leases of one that crashes end three lease periods after their
  last renewal, and its allotments then count as spent, since it may have spent them.
- **What the source says** is left raises the count once, for every server, at the renewal of the server that read
  it.
- **Addresses.** Servers that send from different addresses each set `data.collector.limits.egress` to the name of
  theirs, so each address has its own requests at once. The units stay one count.
- **Clocks.** A server writes the end of its lease by its own clock, and the others read it by theirs. Keep the
  clocks in step with NTP, well within the lease period.

Two servers on one store were given `acme-orders-limits.dc` at the same time. The first held the host's whole share
of requests at once, so the second server's first request waited 11 seconds, until a renewal gave it a part. The
stand-in's log, with the address of each server first, then shows their requests side by side:

```text
172.22.0.6 [13/Dec/2026:13:02:34 /customers/C-102 200
172.22.0.5 [13/Dec/2026:13:02:35 /orders?page=1 200
172.22.0.6 [13/Dec/2026:13:02:36 /customers/C-102 200
172.22.0.5 [13/Dec/2026:13:02:36 /customers/C-104 200
172.22.0.6 [13/Dec/2026:13:02:38 /customers/C-101 200
172.22.0.5 [13/Dec/2026:13:02:38 /customers/C-103 200
```

Each task published its 12 orders. Together they sent 30 requests worth 54 units in 37 seconds, within the budget of
60 a minute.

### Units an instance gets

Each server that holds a lease is owed a small floor of every budget: a sixtieth of it, or an equal part of what is
left among the servers and one more, if that is less. The servers that renew leave those units free, so a server that
starts, or has been idle, can send its first requests at once, without waiting for a busy server to give units back.

The allotments of all the servers together are at most what the budget allows on average in two lease periods, plus a
sixtieth of it, or more when one request costs more. What is left of that is divided by what each server wants. An
idle server keeps its floor until its gate is dropped after `data.collector.limits.idle`, so with k idle servers a
busy one holds about the units left of that less k + 1 floors. With 600 units a minute and 20 servers, 19 of them
idle, the servers hold 210 units together and each floor is 10, so the busy server has 10 of the 600, and renews as
often as it spends them. A budget too small for a floor for each server goes to the servers that renew first.

What a server spent reaches the store at its renewal. A request whose allotment is spent waits for a renewal, which
comes about a second after the last, and for the units within `data.collector.limits.budget-wait`.

### When the store cannot be reached

Each host of a server then falls to a safe share, one request at once (none, when its share was nothing: more servers
than the cap's parts), and spends only what is left of its allotments, until its lease would have ended, and then
nothing. An outage never makes dc press harder. The store refuses its calls at once for one lease period after it
could not reach its database, so no request waits for a timeout.

The database of the two servers above was stopped for 20 seconds. The first server's log:

```text
13:03:04.512 [dc-host-leases] WARN  HostLimiters - The shared store of host state postgres cannot be reached: each host of this instance holds the safe share, one at once, and spends what is left of its allotments of units, until its lease is renewed (IllegalStateException)
13:03:14.699 [XNIO-1 task-2] WARN  HostLimiters - The hosts of the store postgres cannot be listed: IllegalStateException
13:03:14.699 [XNIO-1 task-2] WARN  HostLimiters - The hosts of the store postgres cannot be counted: IllegalStateException
13:03:24.556 [dc-host-leases] INFO  HostLimiters - The shared store of host state postgres is reached again: the leases are renewed
```

The two lines in between came from a request to `/health` while the database was away. `GET /limits/api.example.com`
then showed `"fallback" : true` and `"share" : 1`. [Health](operations.md#health) tells how `/health` shows the store.

### Why an instance waits for units

`GET /limits/<host>` on the server that waits tells how the store shares the host's budgets. The host says
`"shared" : true`. For each budget, `allotment` is what this server may spend now, and `store` is what the store keeps
of the budget, read once for the whole host without changing it. `storeRead` says whether that read worked.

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

The last renewal granted this server 19 units, and it has spent 4 of them. The store has counted 15 units spent by
both servers, and the other server holds 2. The 24 left are not counted and not held, but a renewal grants only up to
21 units to all the servers together (two lease periods of the budget's rate, and a burst), which the two allotments
already hold, so no renewal can raise the units the servers hold together. Read it in this order:

1. **`allotment.left` is above 0.** The server does not wait for units. Look at `waiting`, `limit` and `share` for
   the requests at once, and at `block` and `pauseMillis`.
2. **`allotment.left` is 0, and `expiresInMillis` is 0 or `null`.** The lease ended or was never granted.
   `storeRead` `false` with `fallback` `true` is a server that cannot renew its lease, and spends only what is left
   of its allotment. `storeRead` `false` with `fallback` `false` is one read that failed while renewals work. Look at
   the store, the section `host-state-store` of `/health`, and the warnings in the log.
3. **`allotment.left` is 0, and the lease is live.** The server spent what it was granted, or was granted none. A
   server granted less than its floor is on a budget with no unit left to give: spent, held, or all in the
   allotments. `store.unallotted` is what the count and the allotments leave of the budget; a renewal grants from it
   only up to the cap of two lease periods for all servers together, so a server with `allotment.left` 0 can wait
   although `store.unallotted` is above 0, and at 0 the units are held. `store.counted` is what every
   server spent in the window, and `store.othersGranted` what the other servers hold now. A budget that `counted` has
   used up renews as `renewsInMillis` says. One the others hold is divided again at their next renewals, so a server
   that spends nothing gives its part up, down to its floor, within a few lease periods.
4. **`store.ended` is above 0.** A server's lease ended. Its allotment counts as spent at the next renewal of any
   server, so those units are gone from the window.

`store.counted`, `store.ended` and the live allotments (this server's `allotment.granted` and `store.othersGranted`)
never add up to more than `units`. The servers are not named.
[A budget on a shared store](rest-api.md#a-budget-on-a-shared-store) has every field.

## Where to read next

- [Limits](../language/api.md#limits) in `api 1`: every word of a `limits` block, and its codes.
- [Limits per host](rest-api.md#limits-per-host): `GET /limits` and `DELETE /limits/<host>`, field by field.
- [Several instances](operations.md#several-instances-postgres): the store `postgres`, its keys and its tables.
- [Blocks and budgets](configuration.md#blocks-and-budgets-datacollectorlimits): the operator's keys of the limiter.
- [Crawling a site](crawling.md): how a crawl adds a site's `crawl-delay` to its limits.
