# Examples

The stand-in for the Acme API that the documentation's examples run against, two setups that show what runs beside
dc, a crawl through a browser and a journey through a browser, two builds that use dc as someone outside this
repository does, and where the specifications are. The server itself, with its setups for the Acme stand-in,
PostgreSQL, encryption, metrics and buckets, is started from the root of the repository with
[`just up`](../docs/user/operations.md#the-stack).

- [The Acme stand-in](#the-acme-stand-in)
- [A crawl through a browser](#a-crawl-through-a-browser)
- [A journey through a browser](#a-journey-through-a-browser)
- [Builds outside the repository](#builds-outside-the-repository)
- [Specifications](#specifications)

For how the server is configured, see [Configuration](../docs/user/configuration.md). For the text of a specification, see
[Specification language](../docs/language/README.md).

## The Acme stand-in

[`compose/acme`](compose/acme/README.md) answers as the made-up Acme API at `https://api.example.com` would: its
orders, page by page, and its customers, served by nginx from files. The setup `acme` of the server's compose file
starts it beside dc and sends dc's requests for `https://api.example.com` to it, so the documentation's examples run on
your machine. From the root of the repository:

```sh
just up acme
just run examples/compose/acme/acme-orders.dc
just down acme
```

[Getting started](../docs/user/getting-started.md) goes through a run step by step.

## A crawl through a browser

[`compose/crawl`](compose/crawl/compose.yaml) crawls a small site of its own through a headless browser: dc built from
this repository, two [Lightpanda](https://lightpanda.io) browsers of 5 pages each, the site in
[`compose/crawl/site`](compose/crawl/site), and a one-time container that submits [`crawl.dc`](compose/crawl/crawl.dc)
and shows what was collected. It needs JDK 27 and Docker with Compose v2; [the crawl guide](../docs/user/crawling.md)
says how to write a crawl.

```sh
# from the root of the repository: the jars of the server, which the image is made of
./mvnw -pl data-collector-server -am clean package -DskipTests

cd examples/compose/crawl
(mkdir -p secrets && openssl rand -hex 32 > secrets/bearer-token && chmod 755 secrets && chmod 644 secrets/bearer-token)   # once: the token dc requires, readable by its container
docker compose up --build
```

The crawl takes a few seconds. The container `crawl` then prints one line for each URL, and ends; the others run until
Ctrl-C:

```
outcome  kind  found    url
stored   html  start    http://site/
stored   html  link     http://site/about.html
stored   html  sitemap  http://site/archive.html
stored   pdf   link     http://site/files/guide.pdf
gone     -     link     http://site/gone.html
stored   html  link     http://site/news/first.html
stored   html  link     http://site/news/second.html
```

The two news pages are there only because the browser ran the front page's script, which makes their links. The site
also links to a folder that its `robots.txt` closes and to another site, and neither is fetched.

```sh
docker compose run --rm --no-deps crawl show     # the list again
docker compose exec dc ls -R /rawdata/files      # each message of the topic as files: record, document, manifest
docker compose logs site                         # what the site was asked
docker compose down -v                           # stop, and delete what was collected
```

The topics are kept in the volume `rawdata`, so `docker compose up` again collects nothing new: the crawl of the topic
`demo-site` has ended. To crawl again, `docker compose down -v` first. A crawl of your own is submitted to
`127.0.0.1:9990` with the token in `secrets/bearer-token` ([Run it](../docs/user/crawling.md#running-stopping-and-resuming)); `DC_PORT` sets
another port, and `CRAWL_NET` another prefix than `10.231.77` for the network when that one is taken. To crawl a site
on the internet, take `--block-cidrs` out of [`compose.yaml`](compose/crawl/compose.yaml)
([why](../docs/user/crawling.md#a-site-on-a-private-network)).

Each browser is a service of its own, not a replica of one: dc counts the pages of each by its URL, and Lightpanda
takes a connection only under the name it was started with.

## A journey through a browser

[`compose/journey`](compose/journey/compose.yaml) is the setup of a [journey](../docs/language/journey.md), a login
through a browser: dc built from this repository, a Chromium (`chromedp/headless-shell`) on a network of its own that
reaches nothing but the egress proxy, the proxy (Squid), which lets the browser reach the site alone and refuses
loopback, private, link-local, shared and metadata addresses, and a site to log in to, with
[`journey.dc`](compose/journey/journey.dc), which chooses an account, types the password from the secret
`demo.password`, logs in, stores the accounts on the page the browser ends on, and reads the transactions with the
session's cookie. The one-time container `journey` shows what the proxy lets the browser reach, then runs `journey.dc`
as a task of dc. The topic is encrypted, as a journey that types a secret or gives a login its session requires: the
one-time container `secrets` makes its key once, and the password the journey types, in
the volume `secrets`, which dc reads with the secrets provider `mounted`. The typed password is bound to the origin
`http://site` (`data.collector.credentials.demo.password.origins`), and dc allows the browser that origin alone
(`data.collector.journey.allowed-origins`, both in
[`conf/application.properties`](compose/journey/conf/application.properties)). The login page's password field is
required, so the browser sends the form only once the password is typed.

```sh
# from the root of the repository: the jars of the server, which the image is made of
./mvnw -pl data-collector-server -am clean package -DskipTests

cd examples/compose/journey
(mkdir -p secrets && openssl rand -hex 32 > secrets/bearer-token && chmod 755 secrets && chmod 644 secrets/bearer-token)   # once: the token dc requires, readable by its container
docker compose up --build
```

The container `journey` prints, and ends; the others run until Ctrl-C:

```
What the browser reaches through the proxy:
  http://site/login.html                        200
  http://example.com/                           403
  http://169.254.169.254/latest/meta-data/      403
  http://dc:9990/health                         403
  http://127.0.0.1:9222/json/version            403
  http://site/ without the proxy                000
(200: let through; 403: refused by the proxy; 000: no way there)

The journey has started.
The task has ended: COMPLETED.
What the site was asked, the transactions with the session's cookie: docker compose logs site
```

The browser is used once: dc closes it when a session ends, and Docker starts a fresh one (`restart: always`). To let
the browser reach a site of your own, add its host to [`egress/allowed-hosts`](compose/journey/egress/allowed-hosts),
with its identity provider's, its origin to the journey's text, and both origins to
`data.collector.journey.allowed-origins`; for sites on the internet alone, take the
`acl site_address` line and `!site_address` out of [`egress/squid.conf`](compose/journey/egress/squid.conf), so no
private address is let through. `docker compose down -v` stops it and deletes what was collected.

## Builds outside the repository

Two folders are built against dc's published coordinates, with a POM of their own that has no parent, and are no
modules of the reactor; CI builds each against the branch's build. Copy one to start your own.

- [`plugin-template`](plugin-template): a plug-in, the query language `lines`, on the plug-in API and the test kit
  ([Plug-ins](../docs/developer/plugins.md)).
- [`embedding`](embedding): an application that embeds dc on the module path: it reads, checks, dry-runs and runs a
  specification, and its test runs it against a scripted source ([Embedding dc](../docs/developer/embedding.md)).

## Specifications

The specifications of real sources are [the collectors](../collectors/README.md), one source each, with its
specifications in its `specs/`, its tests and the recordings or simulator of its source. The first run of
[Getting started](../docs/user/getting-started.md) is the Acme stand-in's
[`acme-orders.dc`](compose/acme/acme-orders.dc). The other specifications that show what dc can do against made-up
sources are core's examples, in
[`data-collector-core/src/test/specs`](../data-collector-core/src/test/specs), which core's golden runs run.

Each collector's README says what its source needs: the agreement with its owner, the client certificate or login,
and the settings. Their configuration goes in `data-collector-server/local/conf/application.properties`, which the
stack mounts on `/conf` (`just restart` reads it again), their client certificates in
`data-collector-server/local/certs`, one folder for each bundle, mounted on `/certs`, and their secrets in
`local/secrets/specs`, mounted on `/secrets`.

The content written to rawdata topics can be read with
[rawdata-client](https://github.com/descoped/rawdata-client-project) and the provider settings of the stack.
