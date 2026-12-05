# Data Collector Core

The engine: `Worker`, the check of a specification (the compile of its model), the engine, which runs the model on virtual threads with structured concurrency, the expression language (JEXL in a sandbox, each text compiled once per run), the `java.net.http` client, client certificates (business SSL), Maskinporten JWT and metrics.

JPMS module: `io.descoped.dc.core`. Part of [Data Collector](../README.md); built and released with the whole repository.

- [Architecture](../docs/architecture.md)
- [Developer guide](../docs/developer-guide.md)
