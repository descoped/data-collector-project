#!/bin/sh
# Starts dc in Docker, from the plug-in's compose files, in a folder of the user's own, and waits until it is ready.
#
#   dc-up.sh [folder] [setup ...]        folder: where dc keeps its files, default ./dc; setups: acme, postgres
#
# The image is $DC_IMAGE (default descoped/data-collector:latest). The port is $DC_PORT (default 9990).
set -eu

here=$(cd "$(dirname "$0")/.." && pwd)
folder=${1:-dc}
[ $# -gt 0 ] && shift
port=${DC_PORT:-9990}

command -v docker >/dev/null 2>&1 || { echo "docker is not installed or not on the PATH" >&2; exit 1; }
docker compose version >/dev/null 2>&1 || { echo "docker compose is not available" >&2; exit 1; }
command -v openssl >/dev/null 2>&1 || { echo "openssl is needed to make the server's token" >&2; exit 1; }

mkdir -p "$folder"
folder=$(cd "$folder" && pwd)
cp "$here/assets/compose.yaml" "$folder/compose.yaml"
files="-f compose.yaml"
for setup in "$@"; do
  case "$setup" in
    acme)
      cp "$here/assets/compose.acme.yaml" "$folder/compose.acme.yaml"
      rm -rf "$folder/acme" && cp -R "$here/assets/acme" "$folder/acme" ;;
    postgres) cp "$here/assets/compose.postgres.yaml" "$folder/compose.postgres.yaml" ;;
    *) echo "unknown setup '$setup': acme or postgres" >&2; exit 1 ;;
  esac
  files="$files -f compose.$setup.yaml"
done

# the folders the compose file mounts, and the token every endpoint of dc requires
mkdir -p "$folder/local/secrets/specs" "$folder/local/conf" "$folder/local/certs" "$folder/local/rawdata"
chmod 700 "$folder/local/secrets" "$folder/local/secrets/specs"
[ -s "$folder/local/secrets/bearer-token" ] || (umask 077 && openssl rand -hex 32 > "$folder/local/secrets/bearer-token")
[ -s "$folder/local/secrets/content-key" ] || (umask 077 && openssl rand 32 > "$folder/local/secrets/content-key")
printf '%s\n' "$files" > "$folder/.dc-files"

cd "$folder"
# the server runs as this user, in group 0, which the image lets write its folders
DC_USER="$(id -u):0" DC_PORT="$port" docker compose $files up --detach --wait
echo "dc answers on http://localhost:$port; its token is in $folder/local/secrets/bearer-token"
echo "next: sh \"$here/scripts/dc-api.sh\" $folder health"
