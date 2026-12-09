---
title: "Data Collector"
description: >-
  Data Collector runs specifications, short texts that say how to page through an API or crawl a web site, and stores
  each entry it collects in a topic, once and in the order of the source. Open source under the Apache License 2.0.
eyebrow: "Open source, Apache License 2.0"
headline: "Collect every page of an API or a web site, once and in order"
subline: >-
  Describe the source in a short specification. Data Collector checks it, runs it, and stores each entry in a topic,
  and the next run starts where the last one stopped.
primary-label: "Get started"
primary-href: "/docs/user/getting-started/"
secondary-label: "Read the concepts"
secondary-href: "/docs/user/concepts/"
---

## A whole specification

<!-- label: Every unit of Norway's public register of companies -->
```text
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

## The problem

Every source pages, fails and limits in its own way. A script that harvests one has to follow the next page, retry
what failed, slow down when the host asks, log in, and start again without storing anything twice. Each new source
means writing all of that again.

## How Data Collector solves it

You write only what is particular to the source: where it starts, where the entries are, and how to find the next
page. Data Collector makes the requests, retries them, keeps to the host's limits and logs in. What it stores keeps
the source's order and holds each entry once, also when a run is stopped and started again.
[Read the concepts](/docs/user/concepts/)

## Checked before anything is sent

Data Collector reads a specification and checks it before a single request leaves. A mistake comes back with its
line, its column and a code, so you, or your editor, can go straight to it. A dry run then tries one page against an
answer you saved, and sends and stores nothing.
[Writing a specification](/docs/user/specifications/)

<!-- label: A text with a mistake, checked by POST /specifications/validate -->
```json
{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "syntax.expected",
      "line": 12,
      "column": 3,
      "message": "expected a comparison (=, !=, <, <=, >, >=) after the query, found '}'"
    }
  ]
}
```

## Every entry once, in order, after any stop

Data Collector stores each entry as a position in a topic, in the order the source gave it. A page counts only once
all of its entries are stored, and then Data Collector notes where the next page starts. When a run stops, for any
reason, the next run of the same feed begins after the last complete page.

## Gentle with every host

Each host gets a gate that decides how many requests run at once and how far apart they are. Data Collector slows
down when a host answers 429 or 503, waits as long as its Retry-After asks, and pauses when the host blocks it.
Servers that share one store divide a host's budget between them.

## APIs, web sites and logins

One language covers the sources you meet. A specification names the parts it uses on its first line, and Data
Collector refuses a word that the parts it names do not have.
[The specification language](/docs/language/)

### An API

Page through JSON or XML by number, by position or by the link to the next page. Pick the entries with jq, XPath,
regular expressions or CSS selectors, and fetch more for each entry when you need it.

### A web site

Crawl from sitemaps and links, within the part of the site you choose, as robots.txt allows. Pages that need a
browser are rendered in Lightpanda, and a second crawl stores only what changed.

### A source behind a login

Log in with OAuth: a client secret, a signed JWT as Maskinporten asks, a refresh token, DPoP or mutual TLS. When a
person must sign in, the login runs in a real browser instead.

## Secrets go only where you send them

A secret is read from your secret store when a request needs it, and goes only to the addresses you bind it to.
Data Collector refuses private and cloud metadata addresses that a specification does not name, and keeps secrets
out of its logs and its answers. Topics can be encrypted with keys from the same store.
[Security](/docs/user/security/)

## Run it as a server

Start the image and send a specification to `PUT /tasks`; follow it with `GET /tasks`. The server reports its health
and Prometheus metrics, and comes as three images (regular, distroless and debug) for amd64 and arm64.
[Running Data Collector](/docs/user/operations/)

## Build on it in Java

Run specifications inside your own application, or give Data Collector what your sources need as a plug-in: a query
language, a function, a request signer, a fetcher or a place to store topics. A test kit runs a specification
against a source you script.
[The SDK](/docs/developer/sdk/)

## Run it on your machine

Build the image, start it with a token of its own, and send it the specification above. You need Docker, Compose
and JDK 27.
[Getting started](/docs/user/getting-started/) goes further.

<!-- label: Build the image and start it -->
```sh
git clone https://github.com/descoped/data-collector-project.git
cd data-collector-project/data-collector-server && ./build-dev.sh
cd ../examples && make start-filesystem-dev
```

<!-- label: Run the specification as a task -->
```sh
curl -X PUT 'localhost:9990/tasks?limit=40' \
  -H "Authorization: Bearer $(cat .dc-secrets/bearer-token)" \
  -H 'Content-Type: text/plain; charset=utf-8' \
  --data-binary @specs/enhetsregisteret-test-spec.dc
```

## When it fits

Data Collector fits when you harvest an API or a web site again and again, need every entry kept once and in order,
and want the raw answers stored as the source gave them, to work on later.

## When it does not

Data Collector stores what a source gives and converts nothing, so it is no tool for cleaning data. Its first
release is still to come, and embedding it or writing a plug-in takes JDK 27.
