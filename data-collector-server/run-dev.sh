#!/bin/sh

# data-collector:dev with JMX remote on port 9992 for VisualVM: no authentication and no TLS, so only on this machine.
# Every endpoint requires a bearer token: the one in examples/.dc-token, made the first time as the examples' Makefile
# makes it, and ignored by Git.
cd "$(dirname "$0")" || exit 1
TOKEN_FILE=../examples/.dc-token
[ -s "$TOKEN_FILE" ] || (umask 077 && openssl rand -hex 32 > "$TOKEN_FILE")

docker run -it -p 127.0.0.1:9990:9990 -p 127.0.0.1:9992:9992 -v "$PWD/certs:/certs" \
  -e "DC_http.authentication.bearer.token=$(cat "$TOKEN_FILE")" \
  -e 'DC_data.collector.certs.directory=/certs' \
  -e 'JAVA_TOOL_OPTIONS=-Dcom.sun.management.jmxremote.port=9992 -Dcom.sun.management.jmxremote.rmi.port=9992 -Dcom.sun.management.jmxremote.ssl=false -Dcom.sun.management.jmxremote.authenticate=false -Dcom.sun.management.jmxremote.local.only=false -Djava.rmi.server.hostname=localhost' \
  data-collector:dev
