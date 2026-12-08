#!/bin/sh
# Shows, from the browser's network, what the egress proxy lets through and what it refuses, and what dc says of
# /journey/journey.dc.
set -eu

api() {
    curl --silent --show-error --header "Authorization: Bearer $DC_TOKEN" "$@"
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
echo "What dc says of journey.dc:"
api --request POST --header 'content-type: text/plain; charset=utf-8' --data-binary @/journey/journey.dc \
    http://dc:9990/specifications/validate
echo
