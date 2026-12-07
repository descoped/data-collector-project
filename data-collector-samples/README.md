# Data Collector Samples

Example specifications for real APIs, run as tests. Each test runs the text of a specification: the example in [`examples/specs`](../examples/specs), the same file the golden runs replay, or a text of its own where no example shows what it does. The ones that need real sources (Maskinporten, business certificates, Skatteetaten, Altinn, Toll, MoveIt) are disabled. This module is not published.

Not JPMS modules, except [`embedding`](embedding), an application that embeds dc on the module path
([Embedding dc](../docs/sdk.md#embedding-dc)); it reads a text of its own and runs it against a scripted source.

Part of [Data Collector](../README.md); built with the whole repository.

- [Developer guide](../docs/developer-guide.md)
- [Examples](../examples/README.md)
