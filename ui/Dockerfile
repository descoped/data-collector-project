# Multi-stage build for the dc operator UI.
# Build context must be the repository root (so sync-assets.mjs can read
# examples/compose/acme, docs/language/dc.tmLanguage.json, and plugins/*/docs/*.tmLanguage.json).

FROM node:26-alpine AS build

WORKDIR /repo

RUN npm install -g pnpm@12.28.0

# Install dependencies first for layer caching
COPY ui/package.json ui/pnpm-lock.yaml ui/pnpm-workspace.yaml ./ui/
RUN cd ui && pnpm install --frozen-lockfile

# Copy only the non-secret source assets needed by sync-assets.mjs (never acme-client-secret)
COPY examples/compose/acme/*.dc examples/compose/acme/acme-openapi.yaml examples/compose/acme/acme-metadata.xml ./examples/compose/acme/
COPY examples/compose/acme/api ./examples/compose/acme/api
COPY examples/compose/acme/www ./examples/compose/acme/www
COPY docs/language/dc.tmLanguage.json ./docs/language/dc.tmLanguage.json
COPY plugins/connector-sharepoint/docs/sharepoint.tmLanguage.json ./plugins/connector-sharepoint/docs/sharepoint.tmLanguage.json
COPY plugins/fetcher-browser/docs/browser.tmLanguage.json ./plugins/fetcher-browser/docs/browser.tmLanguage.json
COPY plugins/query-css/docs/css.tmLanguage.json ./plugins/query-css/docs/css.tmLanguage.json

# Copy UI source and build
COPY ui ./ui
RUN cd ui && pnpm build

FROM nginx:1.30.8-alpine@sha256:8eb04fe3b385090e9aa02961f77398ad09b6bf33ab07f6669a5bb7acce22c0d3 AS runtime

COPY ui/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /repo/ui/dist /usr/share/nginx/html/ui

EXPOSE 80
