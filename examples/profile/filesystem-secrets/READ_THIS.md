# configuration

The content encryption key is the file `secrets/content-key` in this directory, 32 random bytes, which
`make start-filesystem-using-secrets-with-console` creates the first time (`openssl rand 32 > secrets/content-key`);
write your own there to use another, as 32 bytes or their Base64.

For a business certificate bundle from Google Secret Manager, copy `conf/application-override.properties.sample` to
`conf/application-override.properties` and fill it in, and copy the file `gcloud auth application-default login`
writes to `certs/application_default_credentials.json`.
