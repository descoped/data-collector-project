# configuration

The content encryption key and salt are the files `secrets/key` and `secrets/salt` in this directory, which
`make start-filesystem-using-secrets-with-console` creates with random values the first time; write your own there to
use others. Each file holds its value exactly, without a final line break (`printf '%s' "$value" > secrets/key`).

For a business certificate bundle from Google Secret Manager, copy `conf/application-override.properties.sample` to
`conf/application-override.properties` and fill it in, and copy the file `gcloud auth application-default login`
writes to `certs/application_default_credentials.json`.
