# Multi-stage build for the optional dc AI Assistant sidecar.
#
# Context: data-collector-project repository root.

FROM node:26-alpine AS build

WORKDIR /workspace

RUN npm install -g pnpm@12.28.0

# Install sidecar dependencies
WORKDIR /workspace/repo
COPY ui/ai-assistant/package.json ui/ai-assistant/pnpm-lock.yaml ui/ai-assistant/pnpm-workspace.yaml ./ui/ai-assistant/
RUN cd ui/ai-assistant && pnpm install --frozen-lockfile

# Copy non-secret knowledge sources (never acme-client-secret)
COPY claude-plugin/dc/skills ./claude-plugin/dc/skills
COPY docs/glossary.md ./docs/glossary.md
COPY docs/language ./docs/language
COPY docs/extensions ./docs/extensions
COPY docs/user ./docs/user
COPY plugins/query-css/docs/css.md ./plugins/query-css/docs/css.md
COPY plugins/fetcher-browser/docs/browser.md ./plugins/fetcher-browser/docs/browser.md
COPY plugins/connector-sharepoint/docs/sharepoint.md ./plugins/connector-sharepoint/docs/sharepoint.md
COPY examples/compose/acme/*.dc ./examples/compose/acme/
COPY examples/compose/crawl/crawl.dc ./examples/compose/crawl/crawl.dc
COPY examples/compose/journey/journey.dc ./examples/compose/journey/journey.dc

# Copy sidecar source and build
COPY ui/ai-assistant/scripts ./ui/ai-assistant/scripts
COPY ui/ai-assistant/tsconfig.json ui/ai-assistant/tsconfig.build.json ./ui/ai-assistant/
COPY ui/ai-assistant/src ./ui/ai-assistant/src
RUN cd ui/ai-assistant && pnpm build

FROM node:26-alpine AS runtime

WORKDIR /app
ENV NODE_ENV=production
ENV AI_HOST=0.0.0.0
ENV AI_PORT=9996

COPY --from=build /workspace/repo/ui/ai-assistant/package.json ./
COPY --from=build /workspace/repo/ui/ai-assistant/node_modules ./node_modules
COPY --from=build /workspace/repo/ui/ai-assistant/dist ./dist

USER node
EXPOSE 9996

CMD ["node", "dist/main.js"]
