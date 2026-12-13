#!/bin/sh
# Calls the dc that dc-up.sh started, with its token, so that the token never has to be typed or shown.
#
#   dc-api.sh <folder> health [section ...]          the server's report (sections: config, runtime, threads, all)
#   dc-api.sh <folder> ready                         200 when dc is ready
#   dc-api.sh <folder> tasks                         the tasks that run
#   dc-api.sh <folder> validate <file.dc>            check a specification, run nothing
#   dc-api.sh <folder> run <file.dc> [name=value ..] start it as a task (limit=, read-ahead=, debug=, previous=, or a parameter)
#   dc-api.sh <folder> last [n]                      the n latest ended tasks (default 1): status, requests, published, failure
#   dc-api.sh <folder> stop <task-id>                stop a task
#   dc-api.sh <folder> limits [host]                 what the host limiter holds
#   dc-api.sh <folder> get|post|put|delete <path> [curl arguments]   any other endpoint
#
# <folder> is the one given to dc-up.sh. The port is $DC_PORT (default 9990).
set -eu

[ $# -ge 2 ] || { echo "usage: dc-api.sh <folder> <command> [arguments]  (the folder is the one given to dc-up.sh)" >&2; exit 1; }
folder=$1; shift
command=${1:?a command: health, ready, tasks, validate, run, stop, limits, get, post, put, delete}; shift
port=${DC_PORT:-9990}
base="http://localhost:$port"
token_file="$folder/local/secrets/bearer-token"
[ -s "$token_file" ] || { echo "no token in $token_file: start dc with dc-up.sh first" >&2; exit 1; }
header="Authorization: Bearer $(cat "$token_file")"
text="Content-Type: text/plain; charset=utf-8"

call() { curl --silent --show-error --fail-with-body -H "$header" "$@"; echo; }

case "$command" in
  health)
    query=""
    for section in "$@"; do query="${query:+$query&}$section"; done
    call "$base/health${query:+?$query}" ;;
  ready)
    code=$(curl --silent --output /dev/null --write-out '%{http_code}' -H "$header" "$base/health/ready" || true)
    echo "$code"; [ "$code" = 200 ] ;;
  tasks) call "$base/tasks" ;;
  validate) call -X POST -H "$text" --data-binary "@${1:?a specification file}" "$base/specifications/validate" ;;
  run)
    file=${1:?a specification file}; shift
    query=""
    for setting in "$@"; do query="${query:+$query&}$setting"; done
    curl --silent --show-error --fail-with-body --include -X PUT -H "$header" -H "$text" --data-binary "@$file" \
      "$base/tasks${query:+?$query}" | sed -n '1p;/^[Ll]ocation/p;/^$/q'
    echo ;;
  last)
    curl --silent --show-error --fail-with-body -H "$header" "$base/health" | python3 -c '
import json, sys
history = json.load(sys.stdin).get("worker-history", [])[: int(sys.argv[1])]
for task in history:
    stream = task.get("content-stream", {})
    requests = task.get("request-info", {})
    print(json.dumps({"status": task.get("status"), "specification": task.get("specificationId"),
                      "started": task.get("started"), "ended": task.get("ended"),
                      "requests": requests.get("request-count"), "published": stream.get("published-position-count")}))
    cause = task.get("failure-cause")
    if cause:
        lines = [l for l in cause.splitlines() if l.startswith("Caused by")] or cause.splitlines()
        print("  failure: " + lines[-1][:300])
if not history:
    print("no task has ended yet")
' "${1:-1}" ;;
  stop) call --include -X DELETE "$base/tasks/${1:?a task id}" ;;
  limits) call "$base/limits${1:+/$1}" ;;
  get|post|put|delete)
    method=$(printf '%s' "$command" | tr '[:lower:]' '[:upper:]')
    path=${1:?a path, such as /health}; shift
    call -X "$method" "$@" "$base$path" ;;
  *) echo "unknown command '$command'" >&2; exit 1 ;;
esac
