import * as React from 'react'
import { useQuery } from '@tanstack/react-query'
import { fetchAiHealth, type AiHealthResponse } from '@/api/ai-client'
import { tokenStore } from '@/auth/token-store'
import { aiStore } from './ai-store'

/**
 * Probes `GET /ai/health` once at the AppShell level and publishes availability into `aiStore`.
 */
export function useAiHealthProbe(): {
  readonly reachable: boolean
  readonly available: boolean
  readonly health: AiHealthResponse | undefined
} {
  const query = useQuery({
    queryKey: ['ai', 'health'],
    queryFn: ({ signal }) => fetchAiHealth(signal),
    enabled: tokenStore.isAuthenticated(),
    staleTime: 30_000,
    retry: false,
    refetchOnWindowFocus: false,
  })

  const health = query.data
  React.useEffect(() => {
    if (health) {
      aiStore.setHealth(health)
    }
  }, [health])

  const reachable = Boolean(health && (health.status === 'UP' || health.status === 'UNCONFIGURED'))
  const available = Boolean(health && health.status === 'UP' && health.configured)
  return { reachable, available, health }
}

/**
 * Zero-network subscription to AI availability for leaf pages/components.
 */
export function useAiAvailability(): {
  readonly available: boolean
  readonly health: AiHealthResponse | null
} {
  const [snap, setSnap] = React.useState(() => {
    const s = aiStore.getState()
    return { available: s.available, health: s.health }
  })

  React.useEffect(() => {
    return aiStore.subscribe(() => {
      const s = aiStore.getState()
      setSnap((prev) =>
        prev.available === s.available && prev.health === s.health
          ? prev
          : { available: s.available, health: s.health },
      )
    })
  }, [])

  return snap
}
