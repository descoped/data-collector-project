import type { IncomingMessage } from 'node:http'
import type { DcClient } from '../dc/client.js'

/**
 * Extracts `Authorization: Bearer <token>` from the incoming HTTP request.
 * Never logs or persists the token.
 */
export function extractBearerToken(req: IncomingMessage): string | null {
  const raw = req.headers['authorization']
  if (typeof raw !== 'string') return null
  const match = /^Bearer\s+(\S+)$/i.exec(raw.trim())
  return match?.[1] ?? null
}

export interface VerifiedDcAuth {
  readonly authorized: boolean
  readonly bearerToken: string | null
}

/**
 * Validates access by forwarding the caller's credentials to dc's own `GET /ping`.
 * - When dc requires Bearer auth (default): tokenless or wrong-token requests get 401.
 * - When dc itself runs a dev-only unauthenticated authenticator: `dc.ping(null)` answers 200.
 */
export async function verifyDcAuth(
  req: IncomingMessage,
  dc: DcClient,
  signal?: AbortSignal,
): Promise<VerifiedDcAuth> {
  const token = extractBearerToken(req)
  const ok = await dc.ping(token, signal)
  return { authorized: ok, bearerToken: ok ? token : null }
}
