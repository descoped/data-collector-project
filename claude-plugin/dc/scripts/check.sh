#!/bin/sh
# Checks specification files as PUT /tasks would, in dc's image, with no server running and nothing sent to a source.
# The diagnostics have the code, the line and the column of each mistake; the exit status is 0 when every file is valid.
#
#   check.sh <file.dc> [file.dc ...]         the image is $DC_IMAGE (default descoped/data-collector:latest)
set -eu
[ $# -gt 0 ] || { echo "usage: check.sh <file.dc> [file.dc ...]" >&2; exit 1; }
image=${DC_IMAGE:-descoped/data-collector:latest}
status=0
for file in "$@"; do
  [ -f "$file" ] || { echo "$file: no such file" >&2; status=1; continue; }
  dir=$(cd "$(dirname "$file")" && pwd)
  # the output is kept in a file so that docker's exit status is not lost to the pipe (sh has no pipefail)
  out=$(mktemp)
  code=0
  docker run --rm --volume "$dir/$(basename "$file"):/spec.dc:ro" --entrypoint java "$image" @/opt/dc/check.args /spec.dc \
    > "$out" 2>&1 || code=$?
  shown=$(printf '%s' "$file" | sed 's/[&|\\]/\\&/g')
  sed "s|/spec\\.dc|$shown|g" "$out"
  rm -f "$out"
  [ "$code" -eq 0 ] || status=1
done
exit $status
