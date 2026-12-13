---
title: "Collecting with a connector"
description: >-
  Collect one product through a connector, a plug-in's feature: how a text names it and its logins, how to check and
  run it, what a walk stores, and how it stops, resumes and reads what changed.
order: 5
section: Write
---

# Collecting with a connector

This guide tells how to collect one product, such as SharePoint Online, through a connector of Data Collector (dc):
what a connector is, how a specification names one and the logins it uses, how to check it and run it, what its walk
stores in the topic and in the page topic, how a run that stops goes on, how a later run reads what changed, and what
a failure says. It is for people who write such specifications and run them on a dc server. The examples use the
connector `sharepoint 1`, which the server image ships.

## About what is shown

- The commands were run against the server image built from the repository, on a port of its own, with the bearer
  token in a mounted file ([Operations](operations.md#starting)). The addresses are written with the default port,
  9990, and the commands send the token from `DC_TOKEN`, as in [Getting started](getting-started.md).
- An answer is shown as the server sent it, without the headers `Connection`, `Content-Length` and `Date`.
- No answer of SharePoint Online is shown. A run against a tenant needs the tenant's app and credentials. The
  connector's own tests run it against a simulated tenant, which is where the behaviour below is held.

## What a connector is

A [connector](../glossary.md#connector) is a [feature](../glossary.md#feature) a [plug-in](../glossary.md#plug-in)
brings to read one product's API in that product's words. The text says what to read (`sites all`,
`lists Announcements`), and the connector knows how the product pages, which requests give what changed, and what each
record is. dc sends every request the connector asks for, through the host limiter, the address guard and the login the
text names. dc also writes every entry to the stream, and keeps the connector's state in the page topic, so a run that
stops goes on where it was.

The run of a connector is a [walk](../glossary.md#walk). A walk reads the product in passes. The first pass reads
everything the text asks for. Each later pass starts from what the passes before left, such as the delta link of each
SharePoint library, and writes what changed since.

The server image ships the connector `sharepoint 1` ([its reference](#the-connector-sharepoint-1)). Other connectors
are plug-ins a deployment adds ([Adding plug-ins](operations.md#adding-plug-ins)). `GET /language` lists every feature
the server has, and a connector has the kind `connector`:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" 'http://localhost:9990/language/sharepoint/1'
```

```http
{
  "feature": "sharepoint",
  "version": "1",
  "kind": "connector",
  "title": "SharePoint",
  "meaning": "Reads the sites, document libraries and files of SharePoint Online through Microsoft Graph, by their delta links, and who has access to its sites, lists and list items through SharePoint's REST API.",
  "buildsOn": ["api", "auth"],
  ...
```

[The language](rest-api.md#the-language) tells the rest of the answer.

## A specification with a connector

A connector's function is written with the connector's name as its word and an id of the text's choosing, and its
block holds the connector's own words. This text reads the HR site's libraries, two of its lists with their items,
and who has access to the site and to those lists:

```dc
specification SHAREPOINT_HR "The HR site's libraries and lists, and who has access to its lists" {
  uses api 1, auth 1, sharepoint 1
  topic "sharepoint-hr"
  parameter tenant = "00000000-0000-0000-0000-000000000000"

  source "https://graph.microsoft.com/v1.0" {
    limits {
      at most 4 at once
      budget 1000 per 1m
      budget 1000000 per 24h
      cost 1 for get "/v1.0/drives/*/items/*/content"
      cost 2
    }

    limits for "https://contoso.sharepoint.com" {
      at most 4 at once
      budget 250 per 1m
      budget 200000 per 24h
      cost 2 for get "/sites/*/_api/**"
      cost 2 for get "/sites/*/*/_api/**"
      cost 2 for get "/sites/*/*/*/_api/**"
      cost 0
    }
  }

  auth entra oauth {
    issuer "https://login.microsoftonline.com/${tenant}/v2.0"
    client id setting 'entra.clientId'
    client secret "sharepoint-client-secret"
    grant client credentials
    scope "https://graph.microsoft.com/.default"
  }

  auth sharepoint-rest oauth {
    issuer "https://login.microsoftonline.com/${tenant}/v2.0"
    client id setting 'entra.clientId'
    client certificate "sharepoint-certificate"
    audience token endpoint
    grant client credentials
    scope "https://contoso.sharepoint.com/.default"
    for "https://contoso.sharepoint.com"
  }

  sharepoint hr {
    auth entra
    sites "https://contoso.sharepoint.com/sites/hr"
    lists Announcements, "Team Tasks"
    site-pages none
    files up to 200 MB
    site-permissions lists with auth sharepoint-rest
  }
}
```

The `limits for` block counts 2 units for each request to SharePoint's REST API, at `/_api/` of the site, of a
subsite and of a subsite's subsite, and nothing for the rest of the tenant's host. The connector reads each site with
its subsites, and a path cannot say "at any depth", so a site deeper than the lines name needs a line of its own
([What it costs](../../plugins/connector-sharepoint/docs/sharepoint.md#who-has-access-to-sites-lists-and-list-items)).

A text with a connector keeps these rules, which dc checks before anything runs:

- The [uses line](../glossary.md#uses-line) names the connector and its version (`sharepoint 1`), `api 1`, whose word
  `source` every connector needs, and `auth 1` when the text declares a login. A text that does not name the
  connector cannot write its word (`spec.not-in-uses`), and one that names a connector the server does not have is
  refused at the uses line (`spec.unknown-feature`).
- The connector is the one function of its specification, beside its logins (`connector.not-alone`). It cannot be
  mixed with request functions, feeds, a crawl or a journey.
- The specification has a [source](../glossary.md#source) (`connector.no-source`). The connector's requests go to the
  source's origin, or to an origin a login of the block lists with `for`. The source's `limits` block, and a
  `limits for` block for each other host, say what the hosts allow, as in any text
  ([Limits per host](concepts.md#limits-per-host)).
- No value of the block reads a `secret '...'`, directly or through a parameter (`connector.secret`). A connector's
  credentials are its logins'. A value reads a `setting '...'` or calls a function only in a slot the connector keeps
  hidden (`connector.hidden-value`), and `sharepoint 1` keeps none hidden.
- A value may read the specification's parameters, as `sites "https://contoso.sharepoint.com/sites/${site}"` does.
- The block's lines are the connector's words, in the order its reference gives. Its reference gives each word's
  rules and default, and the codes of its own checks (`sharepoint.*`).

[Connectors](../language/README.md#connectors) in the language's reference has the rules in full.

## The connector's logins

The block's `auth` line names the login its requests send, here `entra`. That login's session goes to the origin of the
source's URL, and to the origins it lists with `for`.

A word of the connector may name a second login, for what the word says it is for. In the example
`site-permissions lists with auth sharepoint-rest` reads role assignments through SharePoint's own REST API, which takes
a token for the tenant's SharePoint host and no other. dc keeps the two apart:

- A login named in such a slot is one the specification declares (`connector.unknown-login`).
- Such a login lists the origins it goes to with `for` (`connector.login-origins`), and its session goes there and
  nowhere else. It never goes to the source's origin, whose credential is the block's login.
- The block's login never goes to the second login's origins unless it lists them itself.
- A request the connector sends to an origin its login may not go to fails the run before it is sent
  (`connector.origin`).

A text whose slot names a login it does not declare is refused. Here the example is checked without its login
`sharepoint-rest`:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" -X POST 'http://localhost:9990/specifications/validate' \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @sharepoint-hr-no-login.dc
```

```http
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "connector.unknown-login",
    "address" : "hr#4:login[0]",
    "field" : null,
    "range" : null,
    "line" : 39,
    "column" : 38,
    "message" : "The login of the line site-permissions of the connector hr names the login sharepoint-rest, which the specification does not have"
  } ]
}
```

Each `oauth` login a text declares needs its credential bound by the operator to its issuer before a run, whether a
line uses the login or not
([A login's credentials and their issuers](security.md#a-logins-credentials-and-their-issuers)). A run of the example
on a server where `sharepoint-client-secret` is bound to nothing fails before it sends anything, and the log's `ERROR`
line of the failed task says what to set:

```
The login 'entra' is refused: its client secret 'sharepoint-client-secret' is not bound to its issuer. The operator binds a credential to the issuers it may go to with data.collector.credentials.sharepoint-client-secret.issuers
```

So declare a login only when a line uses it. [Logins](logins.md#an-oauth-login) tells how an `oauth` login proves
itself and gets its token, and
[the SharePoint reference](../../plugins/connector-sharepoint/docs/sharepoint.md#setting-it-up) what that connector's
app needs.

What dc does with an answer is the same for every connector:

- The connector gets the `2xx` and `304` answers, and the `4xx` but `429`. It decides what each means, such as a `404`
  for an item that is gone.
- A `401` to a request with a login renews that login alone, and the request is sent again.
- A `429`, a `503` or a status of `busy when` makes dc wait and try again, as for any request
  ([When a host is busy](concepts.md#when-a-host-is-busy)). Any other answer fails the attempt, which dc tries again
  up to `data.collector.http.attempts` times before the run fails.
- dc follows a redirect itself, one hop at a time, and a credential goes only to an origin it is bound to
  ([Redirects and credentials](security.md#redirects-and-credentials)).
- The cookies a source sets are not kept and not given to the connector. A connector's session is its login's.

## Check it

`POST /specifications/validate` checks a text with a connector as it checks any other
([Check a specification](rest-api.md#check-a-specification)). The connector checks its own block too, and each
problem it finds has its line and one of the connector's own codes. Here the example's line is
`site-permissions lists`, which names no login:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" -X POST 'http://localhost:9990/specifications/validate' \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @sharepoint-hr-no-with.dc
```

```http
{
  "valid" : false,
  "diagnostics" : [ {
    "severity" : "ERROR",
    "code" : "sharepoint.site-permissions-login",
    "address" : "hr#4",
    "field" : "login",
    "range" : null,
    "line" : 48,
    "column" : 5,
    "message" : "The line site-permissions reads role assignments and names no login after with auth"
  } ]
}
```

The example above is valid:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" -X POST 'http://localhost:9990/specifications/validate' \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @sharepoint-hr.dc
```

```http
{
  "valid" : true,
  "diagnostics" : [ ]
}
```

The image's check of a file reads connectors the same way
([Checking a specification file](operations.md#checking-a-specification-file)):

```console
$ docker run --rm --volume "$PWD/sharepoint-hr.dc:/spec.dc:ro" --entrypoint java data-collector:dev \
    @/opt/dc/check.args /spec.dc
/spec.dc: valid
```

A [dry run](../glossary.md#dry-run) tries one page against a saved response, and a walk has no one page. The dry run
refuses a connector with `400`. Here `dry-run.json` holds the example and a saved response
([Try one page](rest-api.md#try-one-page)):

```console
$ curl -s -i -H "Authorization: Bearer $DC_TOKEN" -X POST 'http://localhost:9990/specifications/dry-run?function=hr' \
       -H 'Content-Type: application/json' --data-binary @dry-run.json
HTTP/1.1 400 Bad Request
Content-Type: application/json
```

```http
{
  "message" : "The function 'hr' is of a connector, which dc does not run yet: a dry run tries no connector"
}
```

A task runs a connector. Only a dry run tries none.

## Run it

`PUT /tasks` starts a walk as it starts any task ([Start a task](rest-api.md#start-a-task)). The query gives the
values of the specification's parameters, here the tenant's id:

```sh
curl -i -H "Authorization: Bearer $DC_TOKEN" -X PUT \
  'http://localhost:9990/tasks?tenant=aaaabbbb-0000-cccc-1111-dddd2222eeee' \
  -H 'Content-Type: text/plain; charset=utf-8' --data-binary @sharepoint-hr.dc
```

One task runs on a topic at a time, as for any text. The [task settings](../glossary.md#task-settings) work on a walk
this way:

| Setting | In a walk |
|---|---|
| `limit` | The most entries the run writes. At the limit the walk stops where it is, without the end of its pass, and the next run goes on with the same pass. A position the walk asks for again in the pass is no entry. |
| `read-ahead` | Changes nothing: it is a feed's. |
| `debug` | Changes nothing: it logs the answers of request functions and feeds. |
| `previous` | Refused with `400`: it is a crawl's. |

```console
$ curl -s -i -H "Authorization: Bearer $DC_TOKEN" -X PUT \
       'http://localhost:9990/tasks?previous=other&tenant=aaaabbbb-0000-cccc-1111-dddd2222eeee' \
       -H 'Content-Type: text/plain; charset=utf-8' --data-binary @sharepoint-hr.dc
HTTP/1.1 400 Bad Request
Content-Type: application/json
```

```http
{
  "message" : "The setting previous is a crawl's: the specification crawls nothing"
}
```

The walk runs on the run's thread. Work the connector does at once, such as the downloads of one page of a library,
takes the run's places, at most `data.collector.worker.threads` at a time, and each request waits at its host's
gate as any request does. The order of the stream depends on the text and the source's answers. The number of
threads and the timing do not change it.

## What a walk stores

A walk writes one message for each [position](../glossary.md#position) the connector names, with the contents the
connector gives under its own [content keys](../glossary.md#content-key) and dc's
[manifest](../glossary.md#manifest) beside them. Which positions and keys a connector writes is in its reference:
`sharepoint 1` writes a file at `item:{driveId}/{itemId}:{eTag}` with the item under `item` and the file under
`content`, for example.

dc holds a walk to the stream's guarantees ([What the stream guarantees](concepts.md#what-the-stream-guarantees)):

- Each position is written once in a [pass](../glossary.md#pass). A position the connector asks for again in the same
  pass, because the source gave an item twice or listed a part again from its start, stores nothing. This holds also
  when the run stopped between the two.
- A later pass may write a position again. Whether it does is the connector's choice. `sharepoint 1` puts the item's
  `eTag` or a hash of the record in each position, so a later pass writes a new position only for what changed.
- The entries are written in the order the connector asked for their places.
- Nothing is written after a refused publish or a failure.

A file larger than one message of the store is written in parts, each at a position of its own after the file's, when
the connector stores it so. A download is held in a temporary file of dc's, at most
`data.collector.http.max-stream-bytes`, until its parts are written.

### The walk's records in the page topic

Beside the topic, a walk writes its records to `<topic>-pages`, in layout 1, all under one key: a hash of `walk` and
the function's id ([Pages, page marks and resume](concepts.md#pages-page-marks-and-resume) tells the form of a
record).

| Kind | When | What its mark and content hold |
|---|---|---|
| `pass` | Before the first entry of a new pass. | The connector's id, the feature, the pass's number, and where it is from: `start` for the first pass, `end` for a pass after one that ended. |
| `walk` | At each commit of the connector, after the entries of the batch. | The pass, the number of entries in the batch, the parts the commit changed, a hash of each position of the batch, and the parts the source started over in the batch (`restarts`). |
| `checkpoint` | Every so many `walk` records, and at the end of each pass. | The pass, and every part of the state, over as many records as it needs (`record` and `records` count them). |
| `end` | After the last entry of a pass. | The pass. |

A part is a piece of the connector's state that it names itself, such as one SharePoint library with its delta link.
The connector commits the parts it changed with each batch of entries. Every record falls between two batches, so the
entries after the last record are the batch that was not committed when a run stopped.

## Passes, stops and later runs

A run reads the page topic when it starts, before it sends anything:

| What the page topic holds | What the run does |
|---|---|
| Nothing | It starts pass 1. |
| A pass that did not end | It goes on with that pass, from the parts of its last commit. It writes no position the pass wrote before, also none of the batch that was not committed. |
| A pass that ended | It starts the next pass from the parts the last pass left. |
| Records of another walk, or of a function that is not a connector | It fails before it sends anything: give the run a new topic. |

The key of a walk is made from the function's id, so a text that renames its connector's function (`sharepoint hr`
to `sharepoint people`) needs a new topic. A text may change the lines of the block between runs. What the
connector does with that is in its reference: `sharepoint 1` writes a record `unread` for a library or list the text no
longer reads, and lists a library again from its start when the text asks for more permissions than before.

A run that stops for any reason, a failure, a stop by `DELETE /tasks/<id>` or the task's limit, keeps every commit
before the stop. The next run asks the source again for the entries of the batch that was not committed, and writes
only those the pass had not written.

### Checkpoints

A run reads back the latest checkpoint and the `walk` records after it, and no record before it. So a run that starts
a new pass starts quickly however many passes the topic holds. A run that goes on with a pass that did not end also
reads every `walk` record of that pass, to find the positions the pass wrote. A checkpoint is written:

- after `data.collector.walk.checkpoint-records` `walk` records (256);
- when the commits since the last checkpoint wrote as many bytes of state as the whole state, and 1 MiB at least;
- at the end of each pass.

One record of a checkpoint holds at most `data.collector.walk.checkpoint-bytes` of state (1 MiB). A larger state takes
more records. Both keys take a whole number of 1 or more, and a run with another value fails when it starts.
[Configuration](configuration.md#connectors) has them, and `data.collector.connector.<name>.<key>`, the keys a
connector reads of its own. `sharepoint 1` reads none.

### A part started over

A source may refuse to go on from where a part was, such as a SharePoint delta link that Graph has forgotten. The
connector then lists the part again from its start, with a code its words declare. The log says so at `INFO`, as
`The source of <function> started the part <part> over (<code>)`, and the next `walk` record names the part and the
code in `restarts`. dc writes no position again that the pass wrote, so a part listed again costs requests and writes
only what is new.

## When a walk fails

A walk fails for one of three reasons, and the run fails with it. The log has a `WARN` or `ERROR` line with the code
and the reason. dc writes a connector's reason as the connector gave it, and `sharepoint 1` gives no URL, no body and
no message of the source in one. The next run goes on from the last commit.

- **The source answered what the connector cannot go on from.** The connector names its own code and reason, such as
  `sharepoint.refused: Graph answered the permissions of an item with 403 accessDenied`. Its reference lists its
  codes.
- **dc failed the request.** The host blocked dc, a request waited for the host's budget longer than
  `data.collector.limits.budget-wait`, an answer was too large (`response.too-large`), or the attempts ran out
  ([Limits per host](concepts.md#limits-per-host)).
- **The connector broke a rule of dc's.** dc holds every connector to these rules, and a connector that breaks one is
  at fault, not the text:

| Code | What the connector did |
|---|---|
| `connector.origin` | Asked for a URL its login may not go to. A text whose second login does not list a host the connector needs gives this too. |
| `connector.login` | Asked with a login its block does not name. |
| `connector.header` | Asked with a header that carries a credential (`Authorization`, `Proxy-Authorization`, `Cookie`, one the configuration masks) or one the HTTP client sets. |
| `connector.position` | Named a position that is blank or longer than the store allows. |
| `connector.batch` | Asked for more than 10,000 places before it committed. |
| `connector.part` | Named a part that is not 1 to 200 printable ASCII characters without a space or `@`. |
| `connector.state` | Committed a part's state that is not JSON or is larger than 64 KiB, or a commit larger than 1 MiB. |
| `connector.open-slot` | Ended its walk with places of the stream not done. |
| `connector.open-group` | Left work it started at once running when it ended. |
| `connector.thread` | Asked for a place, committed or started a part over on another thread than its walk's. |
| `connector.unknown-code` | Started a part over with a code its words do not declare. |

[How a run ends](specifications.md#how-a-run-ends) tells how a task's end shows in the log and in `GET /tasks`.

## The connector sharepoint 1

`sharepoint 1` reads SharePoint Online through Microsoft Graph: every site the app may read or the sites the text
lists, with their subsites; each site's document libraries and each file's content, and on request each file's
previous versions; each site's lists with their items; its pages with their layout; and, on request, who has access to
each library, folder and file through Graph, and to each site, list and list item through SharePoint's REST API with a
second login. It reads each library and each list by its delta link, so a later pass reads only what changed.

[sharepoint 1](../../plugins/connector-sharepoint/docs/sharepoint.md) is its guide and reference: what it reads and
stores, its example specification, Graph's limits and costs, how to set up the app and dc, and its words and codes.

## Where to read next

- [sharepoint 1](../../plugins/connector-sharepoint/docs/sharepoint.md): the shipped connector, in full.
- [Connectors](../language/README.md#connectors): the language's rules for a connector's words.
- [Logins](logins.md): `oauth` logins, their proofs and tokens.
- [Security](security.md): where credentials go, how the operator binds them, and
  [the rules dc holds a connector's asks to](security.md#a-connectors-logins-and-asks).
- [Configuration](configuration.md#connectors): the keys of a walk.
- [Concepts](concepts.md): the [collection modes](concepts.md#collection-modes) and
  [a connector](concepts.md#connector) among them, the stream's guarantees, pages and resume, limits per host.
- [The engine](../developer/engine.md#a-connectors-walk): how the code runs a walk, for those who change dc.
