import * as React from 'react'
import { useNavigate } from '@tanstack/react-router'
import { Activity, AlertCircle, Lock, Moon, ShieldCheck, Sun } from 'lucide-react'
import { probeConnection } from '@/api/endpoints/health'
import { DcApiError } from '@/api/types'
import { isLoopbackHostname, validateServerOrigin } from '@/auth/origin-guard'
import { tokenStore } from '@/auth/token-store'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader } from '@/components/ui/card'
import { Checkbox } from '@/components/ui/checkbox'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { themeManager, type ResolvedTheme } from '@/lib/theme'

export interface ConnectPageProps {
  onConnected?: () => void
  redirectTo?: string
  redirectSearch?: Record<string, unknown>
}

export function ConnectPage({ onConnected, redirectTo, redirectSearch }: ConnectPageProps) {
  const navigate = useNavigate()
  const initialAuth = tokenStore.getState()

  const [serverOrigin, setServerOrigin] = React.useState(initialAuth.origin)
  const [token, setToken] = React.useState('')
  const [rememberInTab, setRememberInTab] = React.useState(false)
  const [errorMessage, setErrorMessage] = React.useState<string | null>(initialAuth.notice)
  const [submitting, setSubmitting] = React.useState(false)
  const [resolvedTheme, setResolvedTheme] = React.useState<ResolvedTheme>(() => themeManager.getResolved())

  React.useEffect(() => {
    const unsubTheme = themeManager.subscribe((_pref, resolved) => setResolvedTheme(resolved))
    const unsubToken = tokenStore.subscribe((state) => {
      if (state.notice) {
        setErrorMessage(state.notice)
      }
    })
    return () => {
      unsubTheme()
      unsubToken()
    }
  }, [])

  const handleSubmit = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    setErrorMessage(null)
    tokenStore.clearNotice()

    const originCheck = validateServerOrigin(serverOrigin)
    if (!originCheck.ok) {
      setErrorMessage(originCheck.reason)
      return
    }

    const cleanToken = token.trim()
    if (!cleanToken) {
      setErrorMessage('Enter the server bearer token.')
      return
    }

    setSubmitting(true)
    try {
      await probeConnection(originCheck.origin, cleanToken)
      tokenStore.setCredentials(originCheck.origin, cleanToken, rememberInTab)
      setToken('')
      if (onConnected) {
        onConnected()
      } else if (redirectSearch && Object.keys(redirectSearch).length > 0) {
        await navigate({ to: (redirectTo || '/') as '/', search: redirectSearch as never })
      } else {
        await navigate({ to: (redirectTo || '/') as '/' })
      }
    } catch (error) {
      if (error instanceof DcApiError) {
        if (error.kind === 'unauthorized') {
          setToken('')
          setErrorMessage('The token was refused')
        } else {
          setErrorMessage(error.message)
        }
      } else {
        setErrorMessage('Could not connect to the dc server.')
      }
    } finally {
      setSubmitting(false)
    }
  }

  const parsedOriginCheck = validateServerOrigin(serverOrigin)
  const isLoopbackOrigin = Boolean(
    parsedOriginCheck.ok && isLoopbackHostname(new URL(parsedOriginCheck.origin).hostname),
  )

  const handleDevNoAuthConnect = async () => {
    setErrorMessage(null)
    tokenStore.clearNotice()
    const originCheck = validateServerOrigin(serverOrigin)
    if (!originCheck.ok) {
      setErrorMessage(originCheck.reason)
      return
    }
    if (!isLoopbackHostname(new URL(originCheck.origin).hostname)) {
      setErrorMessage('Unauthenticated dev mode is allowed on loopback origins only.')
      return
    }
    setSubmitting(true)
    try {
      await probeConnection(originCheck.origin, null, undefined, true)
      tokenStore.setDevNoAuth(originCheck.origin)
      setToken('')
      if (onConnected) {
        onConnected()
      } else if (redirectSearch && Object.keys(redirectSearch).length > 0) {
        await navigate({ to: (redirectTo || '/') as '/', search: redirectSearch as never })
      } else {
        await navigate({ to: (redirectTo || '/') as '/' })
      }
    } catch (error) {
      if (error instanceof DcApiError && error.kind === 'unauthorized') {
        setErrorMessage('This server requires a bearer token. Enter the token above or enable a dev-only authenticator.')
      } else if (error instanceof DcApiError) {
        setErrorMessage(error.message)
      } else {
        setErrorMessage('Could not connect to the dc server.')
      }
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div className="flex min-h-screen w-full flex-col bg-background text-foreground">
      <header className="flex h-14 items-center justify-between border-b border-border bg-card px-4 sm:px-6">
        <div className="flex items-center gap-2">
          <Activity className="h-5 w-5 text-primary" aria-hidden="true" />
          <span className="text-base font-semibold tracking-tight">dc operator</span>
        </div>
        <Button
          type="button"
          variant="outline"
          size="sm"
          onClick={() => themeManager.toggle()}
          aria-label={resolvedTheme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
        >
          {resolvedTheme === 'dark' ? (
            <Sun className="h-4 w-4" aria-hidden="true" />
          ) : (
            <Moon className="h-4 w-4" aria-hidden="true" />
          )}
          <span>{resolvedTheme === 'dark' ? 'Light' : 'Dark'}</span>
        </Button>
      </header>

      <main className="flex flex-1 items-center justify-center p-4 sm:p-6">
        <Card className="w-full max-w-md">
          <CardHeader>
            <h1 className="text-xl font-semibold leading-tight tracking-tight">Connect to dc</h1>
            <CardDescription>
              Sign in with the server bearer token. dc uses one shared token with no separate user roles.
            </CardDescription>
          </CardHeader>

          <CardContent>
            <form onSubmit={handleSubmit} className="space-y-4" noValidate>
              {errorMessage ? (
                <div
                  role="alert"
                  className="flex items-start gap-2 rounded-md border border-red-700/40 bg-red-50 p-3 text-sm text-red-900 dark:border-red-400/40 dark:bg-red-950/50 dark:text-red-100"
                >
                  <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
                  <span>{errorMessage}</span>
                </div>
              ) : null}

              <div className="space-y-1.5">
                <Label htmlFor="dc-server-origin">Server address</Label>
                <Input
                  id="dc-server-origin"
                  name="serverOrigin"
                  type="url"
                  value={serverOrigin}
                  onChange={(e) => setServerOrigin(e.target.value)}
                  placeholder="https://dc.example.com"
                  autoComplete="url"
                  disabled={submitting}
                  aria-describedby="dc-server-origin-help"
                />
                <p id="dc-server-origin-help" className="text-xs text-muted-foreground">
                  Defaults to this proxy origin. Another origin works only when the server enables CORS
                  (<code className="font-mono">data.collector.server.cors.allow.origin</code>).
                </p>
              </div>

              <div className="space-y-1.5">
                <Label htmlFor="dc-bearer-token">Bearer token</Label>
                <Input
                  id="dc-bearer-token"
                  name="bearerToken"
                  type="password"
                  value={token}
                  onChange={(e) => setToken(e.target.value)}
                  placeholder="Paste server bearer token"
                  autoComplete="off"
                  spellCheck={false}
                  disabled={submitting}
                />
              </div>

              <div className="flex items-start gap-2.5 pt-1">
                <Checkbox
                  id="dc-remember-tab"
                  checked={rememberInTab}
                  onCheckedChange={(checked) => setRememberInTab(checked === true)}
                  disabled={submitting}
                />
                <div className="space-y-0.5">
                  <Label htmlFor="dc-remember-tab" className="cursor-pointer font-normal">
                    Remember token for this tab
                  </Label>
                  <p className="text-xs text-muted-foreground">
                    Stored in memory by default. When checked, stored in session storage for this tab only and cleared on
                    sign-out or 401.
                  </p>
                </div>
              </div>

              <Button type="submit" className="w-full" disabled={submitting}>
                <Lock className="h-4 w-4" aria-hidden="true" />
                <span>{submitting ? 'Connecting…' : 'Connect'}</span>
              </Button>

              {isLoopbackOrigin ? (
                <Button
                  type="button"
                  variant="outline"
                  className="w-full"
                  disabled={submitting}
                  onClick={() => void handleDevNoAuthConnect()}
                >
                  <span>Use local dev server without token</span>
                </Button>
              ) : null}
            </form>

            <div className="mt-5 flex items-start gap-2 rounded-md border border-border bg-muted/50 p-3 text-xs text-muted-foreground">
              <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-primary" aria-hidden="true" />
              <p>
                The bearer token is sent only to the server address above. Plain <code className="font-mono">http://</code>{' '}
                is refused for non-local hosts.
              </p>
            </div>
          </CardContent>
        </Card>
      </main>
    </div>
  )
}
