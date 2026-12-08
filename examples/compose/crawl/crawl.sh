#!/bin/sh
# Submits /crawl/crawl.dc to dc, waits until the task has ended, and shows what was collected.
# With the argument "show", only shows what was collected.
set -eu

# The topic of crawl.dc, as files: data.collector.rawdata.dump.* in conf/application.properties.
files=/rawdata/files/demo-site

# the bearer token dc requires: the secret file it reads too, mounted from secrets/bearer-token
token=$(cat /dc-secrets/bearer-token)

api() {
    curl --silent --show-error --fail-with-body --header "Authorization: Bearer $token" "$@"
}

records() {
    find "$files" -name crawl.json 2>/dev/null | wc -l
}

# a value of a field of a record, which is one line of JSON
field() {
    sed -n "s/.*\"$1\":\"\([^\"]*\)\".*/\1/p" "$2"
}

show() {
    echo "outcome  kind  found    url"
    for record in "$files"/*/crawl.json; do
        # the record's own url comes first in it, before the URLs of its links
        url=$(sed -n 's/^{"rule":[0-9]*,"url":"\([^"]*\)".*/\1/p' "$record")
        kind=$(field kind "$record")
        printf '%-8s %-5s %-8s %s\n' "$(field outcome "$record")" "${kind:--}" "$(field found "$record")" "$url"
    done | sort -b -k4
}

if [ "${1:-}" = show ]; then
    show
    exit
fi

api --retry 60 --retry-delay 1 --retry-all-errors --output /dev/null http://dc:9990/health/ready 2>/dev/null
api --request PUT --header 'content-type: text/plain; charset=utf-8' --data-binary @/crawl/crawl.dc \
    http://dc:9990/tasks
echo "The crawl has started."
# an assignment of its own, so a dc that has gone away stops the script instead of being polled forever
while tasks=$(api http://dc:9990/tasks) && [ "$(echo "$tasks" | tr -d ' \n')" != "[]" ]; do
    sleep 1
done
api --output /dev/null http://dc:9990/tasks
# the history of the health report has the newest task first, and each task's status first in it
status=$(api http://dc:9990/health | tr -d ' \n' | sed -n 's/.*"worker-history":\[{"status":"\([A-Z]*\)".*/\1/p')
echo "The task has ended: $status."
if [ "$status" != COMPLETED ]; then
    echo "The log of dc says why: docker compose logs dc"
    exit 1
fi

# dc writes the files just after the messages: wait until no more come
count=0
for _ in $(seq 30); do
    sleep 2
    now=$(records)
    if [ "$now" -gt 0 ] && [ "$now" -eq "$count" ]; then
        show
        exit
    fi
    count=$now
done
echo "No files in $files: is data.collector.rawdata.dump.topic the topic of crawl.dc?"
exit 1
