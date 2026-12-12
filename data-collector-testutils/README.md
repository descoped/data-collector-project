# Data Collector Testutils

The JUnit harness for dc's tests: an embedded test server, a test client, configuration profiles, the event feed that
core's and the server's tests read (`EventFeed`, a source of the test kit's kind on a host of the kit's), a site of the
kit on a host of a test (`Sites`), and the test connectors and fetchers. The sources a test runs against are the test
kit's.

Not a JPMS module (class path). Part of [Data Collector](../README.md); built and released with the whole repository.

- [The build](../docs/developer/build.md)
