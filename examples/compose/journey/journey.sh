#!/bin/sh
# Shows, from the browser's network, what the egress proxy lets through and what it refuses, then runs
# /journey/journey.dc as a task of dc, waits until it has ended, and says how it ended.
set -eu

# the bearer token dc requires: the secret file it reads too, mounted from secrets/bearer-token
token=$(cat /dc-secrets/bearer-token)

api() {
    curl --silent --show-error --fail-with-body --header "Authorization: Bearer $token" "$@"
}

# the status the proxy gives a URL, as the browser would get it; 000 when nothing answers
through_proxy() {
    curl --silent --output /dev/null --max-time 5 --proxy http://egress:3128 --write-out '%{http_code}' "$1" || true
}

echo "What the browser reaches through the proxy:"
for url in http://site/login.html http://example.com/ http://169.254.169.254/latest/meta-data/ \
    http://dc:9990/health http://127.0.0.1:9222/json/version; do
    printf '  %-45s %s\n' "$url" "$(through_proxy "$url")"
done
printf '  %-45s %s\n' "http://site/ without the proxy" \
    "$(curl --silent --output /dev/null --max-time 5 --write-out '%{http_code}' http://site/ || true)"
echo "(200: let through; 403: refused by the proxy; 000: no way there)"

api --retry 60 --retry-delay 1 --retry-all-errors --output /dev/null http://dc:9990/health/ready 2>/dev/null
echo
api --output /dev/null --request PUT --header 'content-type: text/plain; charset=utf-8' \
    --data-binary @/journey/journey.dc http://dc:9990/tasks
echo "The journey has started."
# an assignment of its own, so a dc that has gone away stops the script instead of being polled forever
while tasks=$(api http://dc:9990/tasks) && [ "$(echo "$tasks" | tr -d ' \n')" != "[]" ]; do
    sleep 1
done
# the history of the health report has the newest task first, and each task's status first in it
status=$(api http://dc:9990/health | tr -d ' \n' | sed -n 's/.*"worker-history":\[{"status":"\([A-Z]*\)".*/\1/p')
echo "The task has ended: $status."
if [ "$status" != COMPLETED ]; then
    echo "The log of dc says why: docker compose logs dc"
    exit 1
fi
echo "What the site was asked, the transactions with the session's cookie: docker compose logs site"
