# Data Collector API

The model of a specification as an author writes it (`io.descoped.dc.api.model`, with a package for each feature: `.api`, `.crawl`, `.journey` and `.auth`), the checks on the model and their diagnostics (`io.descoped.dc.api.plan`), the interfaces of a processor, and the service interfaces for HTTP, content stores, health, engine observers and functions (`io.descoped.dc.api.function`) that the other modules implement.

JPMS module: `io.descoped.dc.api`. Part of [Data Collector](../README.md); built and released with the whole repository.

- [Specification language](../docs/language/README.md)
- [Architecture](../docs/developer/architecture.md)
