#!/bin/sh

# data-collector:dev with JMX remote on port 9992 for VisualVM: no authentication and no TLS, so only on this machine.
# Every endpoint requires a bearer token: the secret file examples/.dc-secrets/bearer-token, made the first time as
# the examples' Makefile makes it, and ignored by Git, which the server reads from /dc-secrets.
cd "$(dirname "$0")" || exit 1
SECRETS_DIR=$(cd .. && pwd)/examples/.dc-secrets
[ -s "$SECRETS_DIR/bearer-token" ] || (mkdir -p "$SECRETS_DIR" && openssl rand -hex 32 > "$SECRETS_DIR/bearer-token" \
  && chmod 755 "$SECRETS_DIR" && chmod 644 "$SECRETS_DIR/bearer-token")

docker run -it -p 127.0.0.1:9990:9990 -p 127.0.0.1:9992:9992 -v "$PWD/certs:/certs" \
  -v "$SECRETS_DIR:/dc-secrets:ro" -e 'DC_http.authentication.secrets.provider=mounted' \
  -e 'DC_http.authentication.secrets.mounted.directory=/dc-secrets' -e 'DC_http.authentication.bearer.secret=bearer-token' \
  -e 'DC_data.collector.certs.directory=/certs' \
  -e 'JAVA_TOOL_OPTIONS=-Dcom.sun.management.jmxremote.port=9992 -Dcom.sun.management.jmxremote.rmi.port=9992 -Dcom.sun.management.jmxremote.ssl=false -Dcom.sun.management.jmxremote.authenticate=false -Dcom.sun.management.jmxremote.local.only=false -Djava.rmi.server.hostname=localhost' \
  data-collector:dev
