import { createStructuredObserver } from './agent/observer.js'
import { UiToolBroker } from './agent/ui-bridge.js'
import { loadEnvConfig } from './config/env.js'
import { createProviderRegistry } from './config/providers.js'
import { createDcClient } from './dc/client.js'
import { createAssistantHttpServer } from './http/routes.js'
import { EphemeralDocStore } from './knowledge/doc-inspector.js'
import { loadKnowledgeBase } from './knowledge/index.js'
import { LiveLanguageCache } from './knowledge/language-cache.js'

const config = loadEnvConfig()
const observer = createStructuredObserver()
const dc = createDcClient(config.dcUpstreamUrl)
const registry = createProviderRegistry(config, observer, dc)
const kb = loadKnowledgeBase()
const languageCache = new LiveLanguageCache(dc)
const docStore = new EphemeralDocStore()
const uiBroker = new UiToolBroker()

const server = createAssistantHttpServer({
  registry,
  dc,
  kb,
  languageCache,
  docStore,
  uiBroker,
  maxToolRounds: config.maxToolRounds,
  maxOutputTokens: config.maxOutputTokens,
})

server.listen(config.port, config.host, () => {
  const providers = registry.listPublicProviders().map((p) => `${p.id}(${p.kind})`).join(', ') || 'none'
  console.log(
    JSON.stringify({
      event: 'ai_assistant_started',
      host: config.host,
      port: config.port,
      dc_upstream: config.dcUpstreamUrl,
      providers,
      default_model: registry.defaultModel,
    }),
  )
})

function shutdown(signalName: string): void {
  console.log(JSON.stringify({ event: 'ai_assistant_stopping', signal: signalName }))
  uiBroker.clearAll()
  server.close(() => {
    docStore.clear()
    registry.closeAll()
    process.exit(0)
  })
  setTimeout(() => {
    docStore.clear()
    registry.closeAll()
    process.exit(0)
  }, 5_000).unref()
}

process.on('SIGTERM', () => shutdown('SIGTERM'))
process.on('SIGINT', () => shutdown('SIGINT'))
