#!/usr/bin/env bash
# Checks the bundle that a release uploads to Maven Central, before it is uploaded (.github/workflows/release.yml, and
# by hand: docs/releasing.md). The bundle must hold the SDK's modules at the version and nothing else: each jar module
# its jar, POM, sources and Javadoc, each pom module its POM, each file with its MD5 and SHA-1 and, when the bundle is
# signed, its signature (16 files a jar module, 4 a pom module). Every file is counted against Central's monthly
# budget of the Descoped namespace, and a version on Central can never be removed, so a module or a file more stops the
# release here.
#
#   .github/scripts/check-central-bundle.sh target/central-publishing/central-bundle.zip 4.0.0 [signed]
#
# With `signed`, as the release workflow calls it, a bundle without the signatures is refused too.
set -euo pipefail

bundle="$1"
version="$2"
required="${3:-}"

# The SDK (docs/developer/sdk.md, The artifacts), and the modules the SDK's POMs need: the parent POM, and server-base
# and the content store rawdata, on which testutils and testkit depend. A change here is a change of what a release costs.
jars=(data-collector-api data-collector-dsl data-collector-dsl-model data-collector-core data-collector-testkit
  data-collector-testutils data-collector-server-base data-collector-connector-content-stream-rawdata)
poms=(data-collector-project data-collector-bom)

listing="$(unzip -Z1 "$bundle" | command grep -v '/$' | sort)"
signed=false
command grep -q '\.asc$' <<< "$listing" && signed=true
if [[ "$required" = signed ]] && [[ "$signed" != true ]]; then
  echo "::error::The bundle is not signed"
  exit 1
fi

expected="$(
  for artifact in "${jars[@]}"; do
    for file in "$artifact-$version.jar" "$artifact-$version.pom" "$artifact-$version-sources.jar" \
        "$artifact-$version-javadoc.jar"; do
      echo "io/descoped/dc/$artifact/$version/$file"
    done
  done
  for artifact in "${poms[@]}"; do
    echo "io/descoped/dc/$artifact/$version/$artifact-$version.pom"
  done
)"
expected="$(
  while read -r file; do
    echo "$file"; echo "$file.md5"; echo "$file.sha1"
    if [[ "$signed" = true ]]; then
      echo "$file.asc"
    fi
  done <<< "$expected" | sort
)"

if [[ "$listing" != "$expected" ]]; then
  echo "::error::The bundle does not hold the SDK's modules at $version and nothing else:"
  diff <(echo "$expected") <(echo "$listing") || true
  exit 1
fi

files="$(wc -l <<< "$listing" | tr -d ' ')"
echo "The bundle holds $((${#jars[@]} + ${#poms[@]})) modules (${#jars[@]} jar, ${#poms[@]} pom) in $files files,$([[ "$signed" = true ]] || echo ' not') signed"
