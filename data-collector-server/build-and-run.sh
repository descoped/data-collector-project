#!/usr/bin/env bash

(cd .. && ./mvnw -pl data-collector-server -am clean verify dependency:copy-dependencies -DskipTests) || exit 1

cp target/data-collector-server-*.jar target/dependency

# Split the jars into a module path and a class path, as Maven Surefire runs the tests
java docker/SplitModulePath.java target/dependency target/classpath io.descoped.dc.server

# JMX remote (VisualVM on port 9992, no authentication) only on request, as in the image
if [ "$ENABLE_JMX_REMOTE_DEBUGGING" = true ]; then
  JMX_REMOTE_OPTS="-Dcom.sun.management.jmxremote.rmi.port=9992 -Dcom.sun.management.jmxremote=true -Dcom.sun.management.jmxremote.port=9992 -Dcom.sun.management.jmxremote.ssl=false -Dcom.sun.management.jmxremote.authenticate=false -Dcom.sun.management.jmxremote.local.only=false -Djava.rmi.server.hostname=localhost"
fi

# Every endpoint requires a bearer token, a secret the server reads with the secrets client. Unless the environment
# names one, the server reads the token the examples use: examples/.dc-secrets/bearer-token, made the first time as
# their Makefile makes it (readable by all, as the examples' containers must read it), and ignored by Git. env passes the settings on, since a shell variable cannot have dots in
# its name.
with_token=()
if ! printenv 'DC_http.authentication.bearer.secret' > /dev/null; then
  SECRETS_DIR=$(cd .. && pwd)/examples/.dc-secrets
  [ -s "$SECRETS_DIR/bearer-token" ] || (mkdir -p "$SECRETS_DIR" && openssl rand -hex 32 > "$SECRETS_DIR/bearer-token" \
    && chmod 755 "$SECRETS_DIR" && chmod 644 "$SECRETS_DIR/bearer-token")
  with_token=(env 'DC_http.authentication.secrets.provider=mounted'
    "DC_http.authentication.secrets.mounted.directory=$SECRETS_DIR"
    'DC_http.authentication.bearer.secret=bearer-token')
fi

# java as the image runs it: the arguments of docker/java.args with this build's paths. -XX:+UseContainerSupport is left
# out, since only a JVM on Linux knows it.
sed -e '/UseContainerSupport/d' \
    -e "s|^--module-path .*|--module-path \"$PWD/target/dependency\"|" \
    -e "s|^--class-path .*|--class-path \"$PWD/target/classpath/*\"|" \
    docker/java.args > target/java.args

"${with_token[@]}" java $JMX_REMOTE_OPTS @target/java.args
