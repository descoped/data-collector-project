import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { syncAssets } from './sync-assets.mjs'

const HERE = dirname(fileURLToPath(import.meta.url))
const UI_DIR = join(HERE, '..')
const ROOT_DIR = join(UI_DIR, '..')

describe('sync-assets', () => {
  it('generates all 11 Acme specs, 2 draft docs, and 4 grammars while excluding acme-client-secret', () => {
    const result = syncAssets()
    expect(result.specCount).toBe(11)
    expect(result.draftDocumentCount).toBe(2)
    expect(result.grammarCount).toBe(4)

    const gallerySource = readFileSync(join(UI_DIR, 'src', 'generated', 'acme-gallery.ts'), 'utf8')
    const grammarsSource = readFileSync(join(UI_DIR, 'src', 'generated', 'grammars.ts'), 'utf8')
    const secretValue = readFileSync(join(ROOT_DIR, 'examples', 'compose', 'acme', 'acme-client-secret'), 'utf8').trim()

    expect(gallerySource).toContain('acme-orders.dc')
    expect(gallerySource).toContain('acme-slow.dc')
    expect(gallerySource).toContain('acme-openapi.yaml')
    expect(gallerySource).toContain('acme-metadata.xml')
    expect(gallerySource).not.toContain(secretValue)
    expect(grammarsSource).not.toContain(secretValue)
    expect(grammarsSource).toContain('"scopeName": "source.dc"')
    expect(grammarsSource).toContain('css')
    expect(grammarsSource).toContain('browser')
    expect(grammarsSource).toContain('sharepoint')
  })
})
