# Data Collector Connector: Rawdata Content Stream

Content store provider `rawdata`: dc publishes content to [rawdata-client](https://github.com/descoped/rawdata-client-project)
topics, optionally encrypted. The rawdata provider dc ships with (`filesystem`, `postgres`, `gcs`, `s3`, and the built-in `memory` and `discard`) is chosen
with `rawdata.client.provider`.

JPMS module: `io.descoped.dc.content.rawdata`. Part of [Data Collector](../README.md); built and released with the
whole repository.

## Content encryption

Content is encrypted with a password and a salt that a [secrets-client](https://github.com/descoped/secrets-client-project)
provider holds, read into guarded memory, never from dc's configuration. Here they are two files that the platform
mounts in `/secrets`:

```properties
rawdata.encryption.secrets.provider=mounted
rawdata.encryption.secrets.mounted.directory=/secrets
rawdata.encryption.key=key
rawdata.encryption.salt=salt
```

`rawdata.encryption.secrets.provider` names the provider (`mounted`, `google-secret-manager`, `aws-secrets-manager`,
`safe-configuration`), every other `rawdata.encryption.secrets.*` key is the provider's own `secrets.*` key, and
`rawdata.encryption.key` and `rawdata.encryption.salt` name the two secrets. Once any `rawdata.encryption.*` key is
set, the store is created with encryption or not at all. The JVM needs
`--enable-native-access=io.descoped.secrets.api`.

The key is derived with PBKDF2-HMAC-SHA256 (65 536 iterations) and content is encrypted with AES-256 through
[encryption-util](https://github.com/descoped/encryption-util) 3. A consumer reads it with encryption-util 3 and a key
derived the same way from the same password and salt (encryption-util 3's own derivation refuses salts shorter than
16 bytes). See [Administration](../docs/administration.md#encryption-of-rawdata-content) for every provider.

- [Administration](../docs/administration.md)
- [Architecture](../docs/architecture.md)
