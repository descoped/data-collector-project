# The Acme stand-in

The documentation's examples collect from Acme, a made-up company whose API is at `https://api.example.com`. That
host is reserved for examples and answers nothing. This folder is a stand-in that answers as the Acme API would, so
every example can be run on your own machine. [Getting started](../../../docs/user/getting-started.md) runs against
it.

## What it answers

The stand-in is nginx, serving the files of [`api/`](api) as [`nginx.conf`](nginx.conf) says:

| Request | Answer |
|---|---|
| `GET /orders?page=n` | Page `n` of the orders, from `api/orders/<n>.json`: four orders and the number of the next page. Page 3 is the last, and its `nextPage` is `null`. |
| `GET /customers/<id>` | One customer, from `api/customers/<id>.json`. |

Anything else is answered `404`.

## Running it

The setup `acme` of the server's compose file starts the stand-in beside dc, from the root of the repository:

```sh
just up acme
```

The file [`compose.acme.yaml`](../../../data-collector-server/compose.acme.yaml) adds three things to the stack:

- the service `acme`, the stand-in, also published on `http://localhost:9980` (`ACME_PORT` moves it);
- the configuration key `data.collector.http.host-mapping`, which sends dc's requests for `https://api.example.com` to
  the stand-in. The manifest of what dc stores keeps the URL the specification asked for;
- the dump of the topic `acme-orders` to files, one folder for each position, in
  `data-collector-server/local/rawdata/dump/acme-orders`.

`just down acme` stops it with the rest of the stack. `just clean acme` also removes the topics.

## The specifications

| File | What it collects |
|---|---|
| [`acme-orders.dc`](acme-orders.dc) | Every order, page by page, each stored under its id. Getting started runs it. |
| [`acme-orders-customers.dc`](acme-orders-customers.dc) | The same, with each order's customer stored beside it. [Key concepts](../../../docs/user/concepts.md) shows what it stores. |

Both write to the topic `acme-orders`. Run `just clean acme` between the two, or a later run goes on from what the
other wrote.
