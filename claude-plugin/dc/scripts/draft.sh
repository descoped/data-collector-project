#!/bin/sh
# Drafts a specification from an API document (OpenAPI 3.0/3.1 in JSON or YAML, or OData $metadata), in dc's image.
# The text goes to standard output, the warnings to standard error. List the document's resources by leaving out --resource.
#
#   draft.sh <document> [--resource <path>] [--id <name>] [--service <url>] [--reader openapi|odata]
set -eu
[ $# -gt 0 ] || { echo "usage: draft.sh <document> [--resource <path>] [--id <name>] [--service <url>]" >&2; exit 1; }
image=${DC_IMAGE:-descoped/data-collector:latest}
document=$1; shift
dir=$(cd "$(dirname "$document")" && pwd)
exec docker run --rm --volume "$dir/$(basename "$document"):/document:ro" --entrypoint java "$image" @/opt/dc/draft.args /document "$@"
