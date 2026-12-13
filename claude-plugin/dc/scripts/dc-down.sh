#!/bin/sh
# Stops dc, as dc-up.sh started it. What dc wrote to <folder>/local stays. With --clean, the volumes and the topics go too.
#
#   dc-down.sh [folder] [--clean]
set -eu
folder=${1:-dc}
clean=""
for argument in "$@"; do [ "$argument" = "--clean" ] && clean=yes; done
[ "$folder" = "--clean" ] && folder=dc
[ -f "$folder/.dc-files" ] || { echo "$folder holds no dc started by dc-up.sh" >&2; exit 1; }
cd "$folder"
files=$(cat .dc-files)
if [ -n "$clean" ]; then
  DC_USER="$(id -u):0" docker compose $files down --volumes
  rm -rf local/rawdata
  echo "stopped, with its volumes and local/rawdata removed"
else
  DC_USER="$(id -u):0" docker compose $files down
  echo "stopped; the topics stay in $folder/local/rawdata"
fi
