export interface OperatorRequirement {
  readonly kind: 'secret-origins' | 'secret-issuers' | 'setting'
  readonly name: string
  readonly propertyKey: string
  readonly suggestedValue: string
  readonly configured: boolean | null
}

/**
 * Extracts secret references (`secret 'name'`), settings (`setting 'name'`),
 * source origins (`source "https://..."`), and OAuth issuer URLs from a `.dc` spec,
 * then cross-checks key presence against `/health?config` key names (never reading values).
 */
export function analyzeOperatorRequirements(
  specText: string,
  configuredKeys?: ReadonlySet<string>,
): readonly OperatorRequirement[] {
  // Strip line comments only outside quoted strings so `https://...` URLs stay intact.
  const withoutComments = specText
    .split('\n')
    .map((line) => {
      let inDouble = false
      let inSingle = false
      for (let i = 0; i < line.length; i++) {
        const ch = line[i]
        if (ch === '\\' && (inDouble || inSingle)) {
          i += 1
          continue
        }
        if (ch === '"' && !inSingle) inDouble = !inDouble
        else if (ch === "'" && !inDouble) inSingle = !inSingle
        else if (!inDouble && !inSingle && ch === '/' && line[i + 1] === '/') {
          return line.slice(0, i)
        }
      }
      return line
    })
    .join('\n')

  const origins = new Set<string>()
  for (const match of withoutComments.matchAll(/\bsource\s+"(https?:\/\/[^"\s]+)"/g)) {
    const raw = match[1]
    if (!raw) continue
    try {
      origins.add(new URL(raw).origin)
    } catch {
      // Ignore templated URLs
    }
  }

  const issuers = new Set<string>()
  for (const match of withoutComments.matchAll(/\b(?:issuer|token\s+url)\s+"(https?:\/\/[^"\s]+)"/g)) {
    const raw = match[1]
    if (!raw) continue
    try {
      issuers.add(new URL(raw).origin)
    } catch {
      // Ignore templated URLs
    }
  }

  const hasOauth = /\bauth\s+[A-Za-z0-9_-]+\s+oauth\b/.test(withoutComments)

  const secrets = new Set<string>()
  for (const match of withoutComments.matchAll(/\bsecret\s+'([^']+)'/g)) {
    if (match[1]) secrets.add(match[1])
  }

  const settings = new Set<string>()
  for (const match of withoutComments.matchAll(/\bsetting\s+'([^']+)'/g)) {
    if (match[1]) settings.add(match[1])
  }

  const requirements: OperatorRequirement[] = []
  const originList = [...origins].join(',') || 'https://<source-host>'
  const issuerList = [...issuers].join(',') || 'https://<oauth-issuer>'

  for (const secretName of [...secrets].sort()) {
    const originsKey = `data.collector.credentials.${secretName}.origins`
    requirements.push({
      kind: 'secret-origins',
      name: secretName,
      propertyKey: originsKey,
      suggestedValue: originList,
      configured: configuredKeys ? configuredKeys.has(originsKey) : null,
    })

    if (hasOauth) {
      const issuersKey = `data.collector.credentials.${secretName}.issuers`
      requirements.push({
        kind: 'secret-issuers',
        name: secretName,
        propertyKey: issuersKey,
        suggestedValue: issuerList,
        configured: configuredKeys ? configuredKeys.has(issuersKey) : null,
      })
    }
  }

  for (const settingName of [...settings].sort()) {
    const key = `data.collector.settings.${settingName}`
    requirements.push({
      kind: 'setting',
      name: settingName,
      propertyKey: key,
      suggestedValue: '<value>',
      configured: configuredKeys ? configuredKeys.has(key) : null,
    })
  }

  return requirements
}

/**
 * Extracts ONLY property key names from `GET /health?config` (never values).
 */
export function extractConfigKeyNames(health: Record<string, unknown>): ReadonlySet<string> {
  const keys = new Set<string>()
  const config = health['configuration']
  if (config && typeof config === 'object' && !Array.isArray(config)) {
    for (const key of Object.keys(config as Record<string, unknown>)) {
      keys.add(key)
    }
  }
  return keys
}
