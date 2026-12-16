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

/**
 * Validates the caller's dc bearer token by calling dc's own authenticated `GET /ping`.
 * Guarantees unauthenticated callers cannot inspect AI config or trigger LLM calls.
 */
export async function verifyDcBearerToken(
  req: IncomingMessage,
  dc: DcClient,
  signal?: AbortSignal,
): Promise<string | null> {
  const token = extractBearerToken(req)
  if (!token) return null
  const ok = await dc.ping(token, signal)
  return ok ? token : null
}
