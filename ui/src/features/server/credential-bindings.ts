/**
 * Parses bound credential names from GET /health?config keys (FR-35).
 *
 * Security invariant (FR-35, FR-45):
 * Reads ONLY key names matching /^data\.collector\.credentials\.([^.]+)\.(origins|issuers)$/.
 * Never reads, stores, or returns any configuration value.
 */

const CREDENTIAL_BINDING_KEY_PATTERN = /^data\.collector\.credentials\.([^.]+)\.(origins|issuers)$/

export interface BoundCredentialSummary {
  name: string
  hasOriginsKey: boolean
  hasIssuersKey: boolean
}

export function extractBoundCredentials(
  configuration: Record<string, unknown> | null | undefined,
): BoundCredentialSummary[] {
  if (!configuration) return []

  const byName = new Map<string, BoundCredentialSummary>()
  for (const key of Object.keys(configuration)) {
    const match = CREDENTIAL_BINDING_KEY_PATTERN.exec(key)
    if (!match) continue
    const name = match[1]
    const kind = match[2]
    if (!name) continue
    const existing = byName.get(name) ?? {
      name,
      hasOriginsKey: false,
      hasIssuersKey: false,
    }
    if (kind === 'origins') existing.hasOriginsKey = true
    if (kind === 'issuers') existing.hasIssuersKey = true
    byName.set(name, existing)
  }

  return Array.from(byName.values()).sort((a, b) => a.name.localeCompare(b.name))
}
