# Data Collector Server

The server runs specifications as tasks over HTTP (`PUT /tasks`). It also checks topics with an integrity check (LMDB),
and copies a checked topic to a new one (recovery). This module also builds the Docker image.

JPMS module: `io.descoped.dc.server`. Part of [Data Collector](../README.md); built and released with the whole
repository.

## Files

| File | Purpose |
|---|---|
| `Dockerfile` | The image in three variants (regular, distroless, debug): Temurin 27 linked with `jlink` on distroless Debian 13, `linux/amd64` and `linux/arm64`, JMX off |
| `docker/java.args` | The arguments of `java`, the image's entrypoint |
| `docker/check.args` | The arguments of `java` for the image's check of specification files (`CheckSpecifications`) |
| `docker/SplitModulePath.java` | Splits the jars into module path and class path at image build |
| `docker/application-defaults.properties` | The image's own defaults: the folder of the plug-ins, `/opt/dc/plugins` ([Adding plug-ins](../docs/user/operations.md#adding-plug-ins)) |
| `build-dev.sh` | Builds the server and the debug image as `data-collector:dev` |
| `build-and-run.sh` | Builds the server and runs it locally, without Docker |
| `run-dev.sh` | Runs `data-collector:dev` with JMX remote on port 9992, on this machine only, for VisualVM |
| `docker-compose.yml`, `init-db-and-user.sql`, `docker-postgres-init-db.bash` | A PostgreSQL 18 database for running the server locally |

## Documentation

- [Getting started](../docs/user/getting-started.md): build the image, start it, run a specification
- [REST API](../docs/user/rest-api.md): every endpoint
- [Running dc](../docs/user/operations.md): configuration, the image, logging, metrics, Visual VM, client certificates,
  encryption, integrity check and recovery
