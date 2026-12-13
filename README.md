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
# Build the server and its image, and start it with a browser for crawls; the topics are written as Avro files to
# data-collector-server/local/rawdata. Every endpoint requires the bearer token, which just makes once in
# data-collector-server/local/secrets
just up

# Run a specification: the public Enhetsregisteret API (data.brreg.no). The task's setting limit ends the run early;
# without it, the task fails after 10 000 organisations, where the API stops paging
just run collectors/brreg/specs/enhetsregisteret-test-spec.dc limit=499
just tasks
just health

just down
```

`just` lists every recipe: the build, the tests, the image, the stack and its setups (PostgreSQL, encryption,
metrics, buckets), and the requests to the server.

[Getting started](docs/user/getting-started.md) walks through this step by step, including the integrity check.

## Documentation

| Guide | Contents |
|---|---|
| [Getting started](docs/user/getting-started.md) | A first run, end to end |
| [Specification language](docs/language/README.md) | The text language of specifications, a core and versioned features, each a spec of its own (`core 1`, `api 1`, `crawl 1`, `journey 1`, `auth 1`, `jq 1`, `xpath 1`, `regex 1`, `css 1`): its rules, grammar, codes and examples, what each part does when it runs, and a JSON document of each feature for tools |
| [VS Code extension](editors/vscode/README.md) | Colours specifications in VS Code; built by CI as a `.vsix` to install, not published until 4.0.0 |
| [Crawling a site](docs/user/crawling.md) | Write and run a crawl, through a browser when a site needs one |
| [Drafting from an API document](docs/user/drafts.md) | A first specification from an API's own document, to review before it runs |
| [Architecture](docs/developer/architecture.md) | Modules, the path of a specification, the server, the rules a change keeps |
| [REST API](docs/user/rest-api.md) | Every endpoint of the server |
| [Configuration](docs/user/configuration.md) | Every configuration key |
| [Running dc](docs/user/operations.md) | The image, plug-ins, the browsers, health, metrics, operations |
| [Security](docs/user/security.md) | The server's token, secrets and where they may go, the address guard, encryption |
| [The build](docs/developer/build.md) | Building and testing dc, CI and releases |
| [Embedding dc](docs/developer/embedding.md) | Running specifications in your own Java application |
| [The SDK](docs/developer/sdk.md) | The plug-in API and its stable packages |
| [Writing a plug-in](docs/developer/plugins.md) | Each kind of plug-in and the contract its tests extend |
| [Examples](examples/README.md) | Compose setups, configuration profiles and real-world specifications |
| [Changelog](CHANGELOG.md) | What changed in each release |
| [Roadmap](docs/roadmap.md) | What comes next |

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
