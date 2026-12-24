#!/bin/sh
# Opt-in LOCAL DEVELOPMENT ONLY entrypoint hook mounted by data-collector-server/compose.dev-local.yaml.
# Reads the local compose bearer token inside nginx (127.0.0.1:9995 only) and attaches it server-side
# to upstream dc and ai-assistant requests so the browser never handles or stores the token.
set -eu

SECRET_FILE="/run/secrets/bearer-token"
if [ ! -r "$SECRET_FILE" ]; then
  echo "dev-local-auth: missing $SECRET_FILE, keeping default nginx.conf" >&2
  exit 0
fi

TOKEN="$(tr -d '\r\n' < "$SECRET_FILE")"
case "$TOKEN" in
  ""|*[!A-Za-z0-9._~+/=-]*)
    echo "dev-local-auth: token contains unexpected characters, refusing to configure dev proxy" >&2
    exit 1
    ;;
esac

cat > /etc/nginx/conf.d/default.conf <<EOF
# The token is attached to every request, so a request must come from this UI: a page of another origin would act with
# the token (cross-site request forgery), and so would a host name that resolves to loopback (DNS rebinding).
map "\$http_origin|\$scheme://\$http_host" \$other_origin {
    "~^\|"               0;
    "~^([^|]+)\|\1\$"    0;
    default             1;
}

# A request without an Origin header, such as an image or a link of another site, says where it is from in
# Sec-Fetch-Site. A browser sends that header, curl does not.
map "\$http_sec_fetch_site" \$other_site {
    ""          0;
    same-origin 0;
    none        0;
    default     1;
}

server {
    listen 80 default_server;
    server_name _;
    server_tokens off;
    return 403;
}

server {
    listen 80;
    server_name 127.0.0.1 localhost;
    server_tokens off;

    if (\$other_origin) {
        return 403;
    }

    client_max_body_size 20m;

    location = / {
        return 302 /ui/;
    }

    location = /ui {
        return 301 /ui/;
    }

    location = /ui/dev-auth.json {
        default_type application/json;
        add_header Cache-Control "no-store" always;
        return 200 '{"enabled":true}';
    }

    location /ui/ {
        alias /usr/share/nginx/html/ui/;
        try_files \$uri \$uri/ /ui/index.html;

        add_header Content-Security-Policy "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; connect-src 'self'; worker-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'" always;
        add_header Referrer-Policy "no-referrer" always;
        add_header X-Content-Type-Options "nosniff" always;
        add_header X-Frame-Options "DENY" always;
    }

    location ~ ^/(tasks|specifications|topics|limits|health|ping|check-integrity|recovery)(/|\$) {
        if (\$other_site) {
            return 403;
        }
        proxy_pass http://dc:9990;
        proxy_http_version 1.1;
        proxy_set_header Host \$http_host;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
        proxy_set_header Authorization "Bearer ${TOKEN}";
        proxy_buffering off;
        proxy_read_timeout 120s;
    }

    location /ai/ {
        if (\$other_site) {
            return 403;
        }
        resolver 127.0.0.11 valid=10s ipv6=off;
        set \$ai_upstream http://ai-assistant:9996;
        proxy_pass \$ai_upstream;
        proxy_http_version 1.1;
        proxy_set_header Host \$http_host;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
        proxy_set_header Connection "";
        proxy_set_header Authorization "Bearer ${TOKEN}";
        proxy_buffering off;
        proxy_cache off;
        proxy_read_timeout 600s;
        add_header X-Accel-Buffering no always;
    }
}
EOF
echo "dev-local-auth: configured local 127.0.0.1 dev proxy auth (token stays server-side in nginx)"
