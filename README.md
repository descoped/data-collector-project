# Data Collector

[![CI](https://github.com/descoped/data-collector-project/actions/workflows/ci.yml/badge.svg)](https://github.com/descoped/data-collector-project/actions/workflows/ci.yml)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=descoped_data-collector-project&metric=alert_status)](https://sonarcloud.io/summary/overall?id=descoped_data-collector-project)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=descoped_data-collector-project&metric=coverage)](https://sonarcloud.io/summary/overall?id=descoped_data-collector-project)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)

Data Collector (dc) is a specification-driven HTTP crawler. A specification describes how to page through an API:
which requests to make, how to split each response into entries (XPath, jq, regular expressions, CSS selectors), how
to find the next page, and what to publish. A specification can also log in to the source (OAuth 2.0 among other
ways), crawl a web site, or log in through a browser. dc runs the specification and publishes each entry as a position
on a content stream, which the rawdata content store writes to
[rawdata-client](https://github.com/descoped/rawdata-client-project) topics (PostgreSQL, filesystem, Google Cloud
Storage or Amazon S3), optionally encrypted.

You can use dc in two ways:
- **As a server:** an HTTP server runs specifications as tasks (`PUT /tasks`). It also indexes a topic and reports its
  duplicate positions (the integrity check), and copies an indexed topic to a new topic (recovery). It ships as a
  Docker image, `descoped/data-collector` on Docker Hub.
- **As a library:** you read the text of a specification into its model and run it with a `Worker` in your own
  application. The SDK's jars (the plug-in API, the language, the engine and the test kit) are published under
  `io.descoped.dc` to Descoped's Maven repository: releases at <https://maven.descoped.io/releases/>, SNAPSHOTs at
  <https://maven.descoped.io/>.

## Quick start

You need JDK 27, Docker with Compose v2, and [`just`](https://just.systems).

```sh
# Build the server and its image, and start it with a browser for crawls and a stand-in for the made-up Acme API at
# https://api.example.com; the topics are written as Avro files to data-collector-server/local/rawdata. Every
# endpoint requires the bearer token, which just makes once in data-collector-server/local/secrets
just up acme

# Run a specification: every order of the Acme API, page by page, into the topic acme-orders
just run examples/compose/acme/acme-orders.dc
just tasks
just health

just down acme
```

`just` lists every recipe: the build, the tests, the image, the stack and its setups (the Acme stand-in, PostgreSQL,
encryption, metrics, buckets), and the requests to the server.

[Getting started](docs/user/getting-started.md) walks through this step by step.

## Documentation

The documentation is at https://dc.descoped.io and in [`docs/`](docs/README.md). Start with
[What dc can do](docs/user/overview.md), then [Getting started](docs/user/getting-started.md). The
[docs home](docs/README.md) maps every page by task; [`examples/`](examples/README.md) has the compose setups, the
plug-in template and the embedding example, and [the changelog](CHANGELOG.md) what changed.

## Use dc with Claude Code

The repository is also a Claude Code marketplace. Its plug-in `dc` has four skills: run dc in Docker with compose
(`dc:start`), write a specification and check it (`dc:specify`, which knows the grammar of every feature of the
language), run it as a task and read what it collected (`dc:run`), and operate the server (`dc:operate`). It brings dc's
documentation, the Acme stand-in and the compose files with it, so it works without a checkout of this repository.

```sh
claude plugin marketplace add descoped/data-collector-project
claude plugin install dc@dc
```

[`claude-plugin/dc`](claude-plugin/dc/README.md) tells what is in it. Until dc is released its image is not on Docker Hub:
build it with `just image` and point the plug-in's scripts at it with `DC_IMAGE=data-collector:regular`.

## Modules

Every module has one version, under the Maven group `io.descoped.dc`. A release is the jars on
<https://maven.descoped.io/releases/> ([The SDK: the artifacts](docs/developer/sdk.md#the-artifacts)) and the server
image on Docker Hub, which holds the server and its plug-ins. dc is not on Maven Central, so a build adds the
repository of releases:

```xml
<repository>
    <id>descoped-releases-public</id>
    <url>https://maven.descoped.io/releases/</url>
    <snapshots>
        <enabled>false</enabled>
    </snapshots>
</repository>
```

Import `data-collector-bom` to align the versions of dc's modules. 4.0.0, the first release, is not out yet: until it
is, the version is `4.0.0-SNAPSHOT`, from the repository of SNAPSHOTs below.

```xml
<dependency>
    <groupId>io.descoped.dc</groupId>
    <artifactId>data-collector-bom</artifactId>
    <version>4.0.0-SNAPSHOT</version>
    <type>pom</type>
    <scope>import</scope>
</dependency>
```

SNAPSHOTs, `X.Y.Z-SNAPSHOT` from `master`, are at `https://maven.descoped.io/` (see
[SNAPSHOTs](docs/developer/build.md#snapshots); the repository to add is in
[Depending on the SDK](docs/developer/sdk.md#depending-on-the-sdk)). Releases are made as
[Releasing](docs/releasing.md) says.

| Module | JPMS module | Role |
|---|---|---|
| [data-collector-api](data-collector-api) | `io.descoped.dc.api` | The plug-in API: the service interfaces a plug-in implements, the model of a specification, and its checks ([The SDK](docs/developer/sdk.md)) |
| [data-collector-dsl](data-collector-dsl) | `io.descoped.dc.dsl` | The text language of specifications: the parser, its syntax tree and its diagnostics |
| [data-collector-dsl-model](data-collector-dsl-model) | `io.descoped.dc.dsl.model` | The text of a specification read into the model, with its diagnostics and the places in the text, and a model printed as text |
| [data-collector-core](data-collector-core) | `io.descoped.dc.core` | The engine: `Worker`, the check of a specification, the engine, which runs its model, the values of a specification, the functions and the request signers a deployment gives, the query languages jq, XPath and regex, HTTP client, client certificates, Maskinporten JWT, metrics |
| [data-collector-content-store-discarding](plugins/content-store-discarding) | `io.descoped.dc.content.discarding` | Content store `discarding`, the default of a `Worker` built without a content store setting: behaves as `rawdata`, drops the content |
| [data-collector-content-store-rawdata](plugins/content-store-rawdata) | `io.descoped.dc.content.rawdata` | Content store `rawdata`: content to rawdata-client topics, optionally encrypted |
| [data-collector-query-css](plugins/query-css) | `io.descoped.dc.query.css` | Query language `css`: CSS selectors for HTML, with jsoup |
| [data-collector-limits-postgres](plugins/limits-postgres) | `io.descoped.dc.limits.postgres` | Store of host state `postgres`: several instances of dc share each host's limits ([Running dc](docs/user/operations.md#several-instances-postgres)) |
| [data-collector-fetcher-browser](plugins/fetcher-browser) | `io.descoped.dc.fetch.browser` | Fetcher `browser`: pages rendered by Lightpanda, a headless browser in containers of its own |
| [data-collector-connector-sharepoint](plugins/connector-sharepoint) | `io.descoped.dc.connector.sharepoint` | Connector `sharepoint`: the sites, drives, files, lists and pages of SharePoint Online through Microsoft Graph, and who has access, also through SharePoint's REST API ([`sharepoint 1`](plugins/connector-sharepoint/docs/sharepoint.md)) |
| [data-collector-apidoc-odata](plugins/apidoc-odata) | `io.descoped.dc.apidoc.odata` | The OData reader (`odata`): an OData `$metadata` read into the outline that a draft of a specification is made from ([Drafting](docs/user/drafts.md)) |
| [data-collector-apidoc-openapi](plugins/apidoc-openapi) | `io.descoped.dc.apidoc.openapi` | The OpenAPI reader (`openapi`): an OpenAPI 3.0 or 3.1 document, JSON or YAML, read the same way ([Drafting](docs/user/drafts.md)) |
| [data-collector-server-base](data-collector-server-base) | `io.descoped.dc.server.base` | The Undertow application: configuration, authentication, routing, CORS, health, Prometheus metrics |
| [data-collector-server](data-collector-server) | `io.descoped.dc.server` | The server: tasks, integrity check (LMDB) and recovery; the Docker image |
| [data-collector-testutils](data-collector-testutils) | (class path) | JUnit harness of dc's own tests: embedded test server, test client, the event feed of core's and the server's tests, the test connectors and fetchers |
| [data-collector-testkit-base](data-collector-testkit-base) | `io.descoped.dc.testkit.base` | The part of the test kit that runs no specification: the simulated sources (scripted, recorded, a web site, an OAuth issuer), the contracts of the plug-ins, the documents of a plug-in's feature, the captured log, the boundary of a plug-in |
| [data-collector-testkit](data-collector-testkit) | `io.descoped.dc.testkit` | The test kit: run a specification against a scripted or recorded source and assert on what it did ([The test kit](docs/developer/testkit.md)) |
| [simulators](simulators) | `io.descoped.dc.simulator.*` | The simulators of closed sources on the test kit's base: Maskinporten, Microsoft Entra ID, HelseID and Microsoft Graph's tenant, for dc's tests and the collectors'; not published |
| [data-collector-integration-tests](data-collector-integration-tests) | (class path) | dc run as tests with its plug-ins and the test providers installed, and the test of the boundary between the SDK and the plug-ins; not published |
| [collectors](collectors) | `io.descoped.dc.collectors.<name>.tests` | The collectors, each read in its one folder: the specifications of one domain, its recordings or a simulator of its source, its tests and golden runs, a module of tests alone on the test kit; no part of dc, not published |
| [data-collector-bom](data-collector-bom) | | Bill of materials for the published modules |

## Building

```sh
./mvnw verify                    # compile and test
./mvnw verify javadoc:javadoc    # plus Javadoc
./mvnw verify -P coverage        # JaCoCo: per module, and the reactor's in data-collector-coverage
```

The code is Java 27. CI builds and tests on JDK 27. See [the build](docs/developer/build.md).

## History

Until 2.x, each module was a repository of its own. The repositories were merged into this one with their full history,
and the old repository addresses redirect here. Their tags carry the repository name as prefix, for example
`data-collector-api/2.0.4`.

## License

[Apache License 2.0](LICENSE)
