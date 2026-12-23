# The tasks of this repository: build and test it, run the server, alone or in the stack of
# data-collector-server/compose.yaml, and send it specifications. `just` lists them; https://just.systems.

set shell := ["bash", "-euo", "pipefail", "-c"]

server := "data-collector-server"
local := server / "local"
token-file := local / "secrets/bearer-token"
port := env("DC_PORT", "9990")

# The stack runs as the user of this machine, in group 0, so the files dc writes to local/ are this user's.
export DC_USER := `id -u` + ":0"

# List the recipes
default:
    @just --list --unsorted

# Compile, test and check the Javadoc of every module, as CI does
verify *args:
    ./mvnw verify javadoc:javadoc {{ args }}

# The tests of one module, and of what it needs: just test data-collector-core -Dtest=GrammarTest
test module *args:
    ./mvnw test -pl {{ module }} -am -Dsurefire.failIfNoSpecifiedTests=false {{ args }}

# The jars of the server and what it needs, which its image is made of. target/dependency is made anew, since
# copy-dependencies only adds: an old jar left beside a new one would put two versions of a module in the image
build:
    rm -rf {{ server }}/target/dependency {{ server }}/target/classpath
    ./mvnw -pl {{ server }} -am package -DskipTests

# The image of the server: regular (with a shell), distroless or debug (the JDK's tools), as data-collector:<target>
image target="regular": build
    docker build --tag data-collector:{{ target }} --target {{ target }} {{ server }}

# The bearer token the server requires, made once in local/secrets (and the content key of the setup encrypted)
token:
    #!/usr/bin/env bash
    set -euo pipefail
    mkdir -p {{ local }}/secrets/specs {{ local }}/conf {{ local }}/certs {{ local }}/rawdata {{ local }}/specifications
    chmod 700 {{ local }}/secrets {{ local }}/secrets/specs
    [ -s {{ token-file }} ] || (umask 077 && openssl rand -hex 32 > {{ token-file }})
    [ -s {{ local }}/secrets/content-key ] || (umask 077 && openssl rand 32 > {{ local }}/secrets/content-key)

# Start the stack, built from this checkout, and wait until it is ready: just up [acme] [postgres] [encrypted] [metrics] [gcs] [s3]
up *setups: build token
    {{ compose }} {{ replace_regex(setups, '(\S+)', '-f ' + server + '/compose.$1.yaml') }} up --build --detach --wait
    @echo "dc answers on http://localhost:{{ port }}; its token is in {{ token-file }}"

# Stop the stack; what it wrote to local/ and its volumes stay
down *setups:
    {{ compose }} {{ replace_regex(setups, '(\S+)', '-f ' + server + '/compose.$1.yaml') }} down

# Stop the stack and remove its volumes and what dc wrote to local/rawdata
clean *setups:
    {{ compose }} {{ replace_regex(setups, '(\S+)', '-f ' + server + '/compose.$1.yaml') }} down --volumes
    rm -rf {{ local }}/rawdata

# Restart a service of the stack, as after a change of local/conf
restart service="dc":
    {{ compose }} restart {{ service }}

# Follow the log of a service of the stack (dc, browser, postgres, prometheus, ...)
logs service="dc":
    {{ compose }} logs --follow {{ service }}

# Restart the server of the stack with JMX on port 9992 for VisualVM: no authentication and no TLS, this machine only
jmx *setups:
    DC_JAVA_TOOL_OPTIONS="-Dcom.sun.management.jmxremote.port=9992 -Dcom.sun.management.jmxremote.rmi.port=9992 -Dcom.sun.management.jmxremote.ssl=false -Dcom.sun.management.jmxremote.authenticate=false -Dcom.sun.management.jmxremote.local.only=false -Djava.rmi.server.hostname=localhost" \
      {{ compose }} {{ replace_regex(setups, '(\S+)', '-f ' + server + '/compose.$1.yaml') }} up --detach --wait dc

# Run the server from this build, without Docker, as the image runs it, with the token of local/secrets
dev: build token
    #!/usr/bin/env bash
    set -euo pipefail
    cd {{ server }}
    cp target/data-collector-server-*[0-9T].jar target/dependency/
    # the jars split into a module path and a class path, as Maven Surefire runs the tests
    java docker/SplitModulePath.java target/dependency target/classpath io.descoped.dc.server
    # java as the image runs it: the arguments of docker/java.args with this build's paths; -XX:+UseContainerSupport
    # is left out, since only a JVM on Linux knows it
    sed -e '/UseContainerSupport/d' \
        -e "s|^--module-path .*|--module-path \"$PWD/target/dependency\"|" \
        -e "s|^--class-path .*|--class-path \"$PWD/target/classpath/*\"|" \
        docker/java.args > target/java.args
    exec env 'DC_data.collector.server.authentication.secrets.provider=mounted' "DC_data.collector.server.authentication.secrets.mounted.directory=$PWD/local/secrets" \
      'DC_data.collector.server.authentication.bearer.secret=bearer-token' \
      "DC_data.collector.specifications.directory=$PWD/local/specifications" java @target/java.args

# Check specification files as PUT /tasks would, in the stack's image, without a server: just check examples/compose/acme/*.dc
check +files: build
    #!/usr/bin/env bash
    set -euo pipefail
    {{ compose }} build dc
    status=0
    for file in {{ files }}; do
      docker run --rm --volume "$PWD/$file:/spec.dc:ro" --entrypoint java "${DC_IMAGE:-data-collector:dev}" @/opt/dc/check.args /spec.dc \
        | sed "s|/spec.dc|$file|g" || status=$?
    done
    exit $status

# Draft a specification from an API document, in the stack's image, with its readers odata and openapi:
# just draft graph.xml --service https://graph.microsoft.com/v1.0 --resource /users/delta --id GRAPH-USERS
draft file *args: build
    #!/usr/bin/env bash
    set -euo pipefail
    {{ compose }} build dc
    docker run --rm --volume "$PWD/{{ file }}:/document:ro" \
      --entrypoint java "${DC_IMAGE:-data-collector:dev}" @/opt/dc/draft.args /document {{ args }}

# Run a specification as a task: just run examples/compose/acme/acme-orders.dc read-ahead=4
run file *settings:
    curl --silent --show-error --fail-with-body --include --request PUT \
      --header "Authorization: Bearer $(cat {{ token-file }})" --header 'Content-Type: text/plain; charset=utf-8' \
      --data-binary @{{ quote(file) }} 'http://localhost:{{ port }}/tasks{{ if settings == "" { "" } else { "?" + replace(settings, " ", "&") } }}'

# The tasks that run and those that ended
tasks:
    @{{ api }} http://localhost:{{ port }}/tasks; echo

# Stop a task by its id
stop id:
    {{ api }} --include --request DELETE http://localhost:{{ port }}/tasks/{{ id }}

# The state of the server (/health; just health all for every section)
health *sections:
    @{{ api }} 'http://localhost:{{ port }}/health{{ if sections == "" { "" } else { "?" + replace(sections, " ", "&") } }}'; echo

# The documentation site on http://localhost:3000, from site/ and docs/
site:
    cd site && pnpm install --frozen-lockfile && pnpm dev

# Build the VS Code extension of the language from this checkout and install it, over the build installed before
vscode-install:
    cd {{ vscode }} && pnpm install --frozen-lockfile && pnpm build
    code --install-extension "{{ vscode }}/$(node -p "{{ vscode-manifest }}; p.name + '-' + p.version + '.vsix'")" --force

# Remove the VS Code extension of the language from VS Code
vscode-uninstall:
    code --uninstall-extension "$(node -p "{{ vscode-manifest }}; p.publisher + '.' + p.name")"

vscode := "editors/vscode"
vscode-manifest := "const p = require('./" + vscode + "/package.json')"
compose := "docker compose --project-directory " + server + " -f " + server / "compose.yaml"
api := "curl --silent --show-error --fail-with-body --header \"Authorization: Bearer $(cat " + token-file + ")\""
