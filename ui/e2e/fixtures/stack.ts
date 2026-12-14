import { existsSync, readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import type { Page } from '@playwright/test'

const HERE = dirname(fileURLToPath(import.meta.url))
export const REPO_ROOT = join(HERE, '..', '..', '..')
export const UI_BASE_URL = process.env.DC_UI_URL || 'http://127.0.0.1:9995'
export const DC_DIRECT_URL = process.env.DC_DIRECT_URL || 'http://127.0.0.1:9990'

export function readBearerToken(): string {
  const tokenPath = join(REPO_ROOT, 'data-collector-server', 'local', 'secrets', 'bearer-token')
  if (!existsSync(tokenPath)) {
    throw new Error(`Bearer token file not found at ${tokenPath}. Start the stack with "just up acme ui" first.`)
  }
  return readFileSync(tokenPath, 'utf8').trim()
}

export function readAcmeClientSecret(): string {
  const secretPath = join(REPO_ROOT, 'examples', 'compose', 'acme', 'acme-client-secret')
  if (!existsSync(secretPath)) {
    throw new Error(`Acme client secret file not found at ${secretPath}.`)
  }
  return readFileSync(secretPath, 'utf8').trim()
}

export async function connectThroughUi(page: Page, options?: { rememberInTab?: boolean }): Promise<void> {
  const token = readBearerToken()
  await page.goto('/ui/connect')
  await page.getByLabel('Bearer token').fill(token)
  if (options?.rememberInTab) {
    await page.getByLabel('Remember token for this tab').check()
  }
  await page.getByRole('button', { name: 'Connect' }).click()
  await page.getByRole('heading', { name: 'Overview' }).waitFor({ state: 'visible' })
}
