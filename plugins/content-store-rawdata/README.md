# Data Collector Content Store: Rawdata

Content store provider `rawdata`: dc publishes content to [rawdata-client](https://github.com/descoped/rawdata-client-project)
topics, optionally encrypted. The rawdata provider dc ships with (`filesystem`, `postgres`, `gcs`, `s3`, and the built-in `memory` and `discard`) is chosen
with `rawdata.client.provider`.

JPMS module: `io.descoped.dc.content.rawdata`. Part of [Data Collector](../../README.md); built and released with the
whole repository.

## Content encryption

Content is encrypted with random 256-bit keys that a [secrets-client](https://github.com/descoped/secrets-client-project)
provider holds, read into guarded memory, never from dc's configuration. Here the key is a file that the platform
mounts in `/secrets`, 32 bytes or their Base64 (`openssl rand 32 > content-key`):

```properties
data.collector.content.rawdata.encryption.secrets.provider=mounted
data.collector.content.rawdata.encryption.secrets.mounted.directory=/secrets
data.collector.content.rawdata.encryption.keys=content-key
```

`data.collector.content.rawdata.encryption.secrets.provider` names the provider (`mounted`, `google-secret-manager`, `aws-secrets-manager`,
`safe-configuration`), every other `data.collector.content.rawdata.encryption.secrets.*` key is the provider's own `secrets.*` key,
`data.collector.content.rawdata.encryption.safe.*` configures the guarded memory (safe-buffers) of the secrets and the keys, and
`data.collector.content.rawdata.encryption.keys` names the keys' secrets, newest first: the first encrypts, each decrypts what names it. Once
any `data.collector.content.rawdata.encryption.*` key is set, the store is created with encryption or not at all. The JVM needs
`--enable-native-access=io.descoped.safe`.

Each content and each manifest is encrypted through [encryption-util](https://github.com/descoped/encryption-util)
4, in its format 3 (XAES-256-GCM, through OpenSSL), whose header names the key by its id, the name of its secret. Its
associated data binds it to its place; a consumer outside dc decrypts with encryption-util 4, the key the ciphertext
names (`EncryptionClient.keyId`), and these bytes as the associated data, each part as a 4-byte big-endian length and
its UTF-8:

1. the label `dc content place 1`;
2. the topic (`<topic>-pages` for a page);
3. the position;
4. the content's name in the message (`manifest.json` for the manifest).

See [Security](../../docs/user/security.md#encryption-of-content) for every provider and for changing keys.

- [Configuration](../../docs/user/configuration.md)
- [Architecture](../../docs/developer/architecture.md)
