---
title: "Data Collector"
description: >-
  Data Collector gathers the data an AI works from: it reads APIs, web sites and products such as SharePoint as a
  short specification describes, and stores every entry once, in order, with where it came from. Open source under
  the Apache License 2.0.
eyebrow: "Open source, Apache License 2.0"
headline: "Gather the data your AI works from, complete and current"
subline: >-
  Data Collector reads APIs, web sites and products such as SharePoint as a short specification describes. It stores
  every entry once, in order, with where it came from, and each run picks up what changed.
primary-label: "Get started"
primary-href: "/docs/user/getting-started/"
secondary-label: "Read the concepts"
secondary-href: "/docs/user/concepts/"
---

## A whole specification

<!-- label: Every unit of Norway's public register of companies -->
```dc
specification Enhetsregisteret "Collect enhetsregiseret" {
  uses api 1, jq 1
  topic "enhetsregister"

  source "https://data.brreg.no/enhetsregisteret/api" {
    header accept = "application/json"
  }

  feed enheter "/enheter/?page=${page}&size=20" {
    start page = 0
    items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
      store enhet
    }
    next page = jq '.page.number' + 1
  }
}
```

## Every source becomes one stream of entries

What an organisation knows is spread over systems that each page, log in and limit in their own way. Data Collector
reads them all into one form, a topic of entries, each stored once and in the order the source gave it.
[Read the concepts](/docs/user/concepts/)

### APIs

Page through JSON or XML by page number, by position or by the link to the next page. Pick the entries with jq,
XPath, regular expressions or CSS selectors, and ask for more about each one when you need it.

### Web sites

Crawl from sitemaps and links within the part of a site you choose, as robots.txt allows. Pages that need a browser
to show their content are rendered in one.

### Products and logins

Walk the sites, files, lists and pages of SharePoint Online through a connector. Log in with OAuth, or in a real
browser when a person must sign in.

## Keep the raw answer, and decide later what it means

Data Collector stores what the source sent and converts nothing. Beside each entry goes its manifest, which tells the
address it came from, its topic and position, its type and length, and the headers of the request and the answer,
with secrets masked. A whole document also gets its size and its SHA-256 hash. When your models or your way of reading
the data change, you work from the same copy again without asking the source twice.

<!-- label: The metadata of one stored entry, from its manifest, trimmed -->
```json
{
  "resource-type": "entry",
  "url": "https://data.brreg.no/enhetsregisteret/api/enheter/?page=0&size=20",
  "topic": "enhetsregister",
  "position": "818365012",
  "content-key": "enhet",
  "content-type": "application/json",
  "content-length": 1544
}
```

## Every entry once, in order, after any stop

A page counts only once all of its entries are stored, and Data Collector then notes where the next page starts. When
a run stops for any reason, the next run of the same specification goes on after the last complete page, so each
entry is stored once, whatever stopped the run.

## Each run brings it up to date

A later run collects what changed since the one before. It follows a source's own record of changes, such as the
delta links of SharePoint. A feed can carry the time its last pass started into the next one, and a recrawl stores
again only the pages that changed since the crawl it names.

## Collect who may see each document

An assistant that answers from your files must answer each person only from what that person may open. From
SharePoint, Data Collector can collect who has access to each site, library, folder, file, list and item beside the
content, and reads the changes again on later runs. What you build on the data can then apply the same rights.
[The SharePoint connector](/docs/extensions/sharepoint/)

## Checked before a single request is sent

A specification is short enough for a person, or an assistant, to write and read. Data Collector checks it before
anything leaves, and a mistake comes back with its line, its column and a code. Every feature of the language is
published as a JSON document that tools can read. From an OpenAPI or OData description of an API, Data Collector
drafts a first specification for you to review.
[Writing a specification](/docs/user/specifications/)

<!-- label: A text with a mistake, checked by POST /specifications/validate, trimmed -->
```json
{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "syntax.expected",
      "line": 16,
      "column": 3,
      "message": "expected a comparison (=, !=, <, <=, >, >=) after the query, found '}'"
    }
  ]
}
```

## Gentle with every host

Each host gets a gate that decides how many requests run at once and how far apart they are. Data Collector slows
down when a host answers 429 or 503, waits as long as its Retry-After asks, and spends a source's quota as the source
counts it. Servers that share one store share a host's budget.

## Secrets go only where you send them

A secret is read from your secret store when a request needs it, and goes only to the addresses you bind it to. Data
Collector refuses private and cloud metadata addresses that a specification does not name, keeps secrets out of its
logs and answers, and can encrypt what it stores.
[Security](/docs/user/security/)

## Run it as a server

Start the image and send a specification to `PUT /tasks`. The server reports its health and Prometheus metrics, ships
every plug-in of this repository, and stores topics in a folder, Google Cloud Storage, Amazon S3 or PostgreSQL.
[Running Data Collector](/docs/user/operations/)

## Build on it in Java

Run specifications inside your own application, or add what a source needs as a plug-in: a query language, a
function, a request signer, a fetcher, a connector for a product, or a place to store topics. A test kit runs a
specification against a source you simulate.
[The SDK](/docs/developer/sdk/)

## Run it on your machine

Build the image, start it with a token of its own, and send it the specification above. You need Docker, Compose,
JDK 27 and [`just`](https://just.systems).
[Getting started](/docs/user/getting-started/) goes further.

<!-- label: Build the image and start it -->
```sh
git clone https://github.com/descoped/data-collector-project.git
cd data-collector-project
just up
```

<!-- label: Run the specification as a task -->
```sh
curl -X PUT 'localhost:9990/tasks?limit=40' \
  -H "Authorization: Bearer $(cat data-collector-server/local/secrets/bearer-token)" \
  -H 'Content-Type: text/plain; charset=utf-8' \
  --data-binary @collectors/brreg/specs/enhetsregisteret-test-spec.dc
```

## When it fits

Data Collector fits when an assistant, a search index or an analysis needs the full contents of APIs, web sites or
SharePoint, kept current from run to run, with where each entry came from.

## When it does not

Data Collector stores what a source gives and converts nothing, so splitting, cleaning and embedding the data is the
next step, and yours. Its first release is still to come, its SharePoint connector has run against a simulated tenant
only, and embedding it or writing a plug-in takes JDK 27.
