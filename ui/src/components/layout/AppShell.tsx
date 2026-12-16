import * as React from 'react'
import { Link, useNavigate, useRouterState } from '@tanstack/react-router'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Activity,
  BookOpen,
  Code2,
  Database,
  FilePlus2,
  Gauge,
  LayoutDashboard,
  ListChecks,
  LogOut,
  Menu,
  Moon,
  PlayCircle,
  Server,
  ShieldAlert,
  Sparkles,
  Sun,
} from 'lucide-react'
import { healthQueryOptions, POLL_MS } from '@/api/queries'
import { tokenStore } from '@/auth/token-store'
import { Button } from '@/components/ui/button'
import { Sheet, SheetContent, SheetDescription, SheetTitle, SheetTrigger } from '@/components/ui/sheet'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { AiAssistantDrawer, aiStore, uiWorkbenchBridge, useAiHealthProbe } from '@/features/ai-assistant'
import { cn } from '@/lib/cn'
import { themeManager, type ResolvedTheme } from '@/lib/theme'

interface NavItem {
  to: string
  label: string
  icon: typeof LayoutDashboard
  exact?: boolean
}

const NAV_ITEMS: NavItem[] = [
  { to: '/', label: 'Overview', icon: LayoutDashboard, exact: true },
  { to: '/tasks', label: 'Tasks', icon: ListChecks },
  { to: '/editor', label: 'Editor', icon: Code2 },
  { to: '/draft', label: 'Draft', icon: FilePlus2 },
  { to: '/language', label: 'Language', icon: BookOpen },
  { to: '/hosts', label: 'Hosts', icon: ShieldAlert },
  { to: '/metrics', label: 'Metrics', icon: Gauge },
  { to: '/topics', label: 'Topics', icon: Database },
  { to: '/server', label: 'Server', icon: Server },
  { to: '/demo', label: 'Acme demo', icon: PlayCircle },
]

function NavList({ currentPath, onNavigate }: { currentPath: string; onNavigate?: () => void }) {
  return (
    <nav aria-label="Main navigation" className="flex flex-col gap-1">
      {NAV_ITEMS.map((item) => {
        const Icon = item.icon
        const normalizedCurrent = currentPath.replace(/^\/ui/, '') || '/'
        const active = item.exact
          ? normalizedCurrent === '/' || normalizedCurrent === ''
          : normalizedCurrent === item.to || normalizedCurrent.startsWith(`${item.to}/`)
        return (
          <Link
            key={item.to}
            to={item.to}
            onClick={onNavigate}
            aria-current={active ? 'page' : undefined}
            className={cn(
              'flex items-center gap-2.5 rounded-md px-3 py-2 text-sm font-medium transition-colors',
              active
                ? 'bg-primary text-primary-foreground'
                : 'text-foreground hover:bg-muted',
            )}
          >
            <Icon className="h-4 w-4 shrink-0" aria-hidden="true" />
            <span>{item.label}</span>
          </Link>
        )
      })}
    </nav>
  )
}

export function AppShell({ children }: { children: React.ReactNode }) {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const location = useRouterState({ select: (s) => s.location })
  const pathname = location.pathname
  const locationRef = React.useRef(location)

  React.useEffect(() => {
    locationRef.current = location
  }, [location])

  React.useEffect(() => {
    return uiWorkbenchBridge.registerRouter(
      (opts) =>
        navigate({
          to: opts.to as never,
          ...(opts.params ? { params: opts.params as never } : {}),
          ...(opts.search ? { search: opts.search as never } : {}),
        }),
      () => ({
        pathname: locationRef.current.pathname,
        search: (locationRef.current.search ?? {}) as Record<string, unknown>,
      }),
    )
  }, [navigate])
  const [mobileOpen, setMobileOpen] = React.useState(false)
  const [resolvedTheme, setResolvedTheme] = React.useState<ResolvedTheme>(() => themeManager.getResolved())

  React.useEffect(() => {
    return themeManager.subscribe((_pref, resolved) => {
      setResolvedTheme(resolved)
    })
  }, [])

  const healthQuery = useQuery({
    ...healthQueryOptions(undefined, POLL_MS.healthIdle),
    enabled: tokenStore.isAuthenticated(),
  })

  const { reachable: aiReachable, health: aiHealth } = useAiHealthProbe()

  React.useEffect(() => {
    if (!aiReachable) return
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.shiftKey && event.key.toLowerCase() === 'i') {
        event.preventDefault()
        aiStore.toggleOpen()
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [aiReachable])

  const statusTone = healthQuery.isError
    ? 'danger'
    : healthQuery.data?.status === 'UP'
      ? 'success'
      : healthQuery.isLoading
        ? 'running'
        : 'danger'

  const statusLabel = healthQuery.isError
    ? 'Unreachable'
    : healthQuery.data?.status === 'UP'
      ? 'Server UP'
      : healthQuery.isLoading
        ? 'Checking'
        : 'Server DOWN'

  const handleDisconnect = () => {
    aiStore.resetAll()
    tokenStore.clear()
    queryClient.clear()
    void navigate({ to: '/connect' })
  }

  return (
    <div className="flex min-h-screen w-full max-w-full bg-background text-foreground">
      <a
        href="#main-content"
        className="sr-only focus:not-sr-only focus:fixed focus:left-3 focus:top-3 focus:z-50 focus:rounded-md focus:bg-primary focus:px-3 focus:py-2 focus:text-sm focus:font-medium focus:text-primary-foreground"
      >
        Skip to content
      </a>

      {/* Desktop sidebar */}
      <aside className="hidden w-56 shrink-0 flex-col border-r border-border bg-card p-4 md:flex">
        <div className="mb-5 flex items-center gap-2 px-1">
          <Activity className="h-5 w-5 text-primary shrink-0" aria-hidden="true" />
          <span className="text-base font-bold tracking-tight">dc operator</span>
        </div>
        <div className="flex-1">
          <NavList currentPath={pathname} />
        </div>
        <div className="mt-4 border-t border-border pt-3 text-xs text-muted-foreground">
          <div className="truncate font-mono" title={tokenStore.getState().origin}>
            {tokenStore.getState().origin}
          </div>
        </div>
      </aside>

      {/* Main column */}
      <div className="flex min-w-0 flex-1 flex-col">
        <header className="sticky top-0 z-30 flex h-14 items-center justify-between gap-2 border-b border-border bg-card px-3 sm:px-5">
          <div className="flex min-w-0 items-center gap-2">
            <Sheet open={mobileOpen} onOpenChange={setMobileOpen}>
              <SheetTrigger asChild>
                <Button variant="outline" size="icon" className="md:hidden" aria-label="Open navigation menu">
                  <Menu className="h-4 w-4" aria-hidden="true" />
                </Button>
              </SheetTrigger>
              <SheetContent side="left">
                <SheetTitle className="mb-1 flex items-center gap-2 text-base font-bold">
                  <Activity className="h-5 w-5 text-primary" aria-hidden="true" />
                  <span>dc operator</span>
                </SheetTitle>
                <SheetDescription className="mb-4 text-xs text-muted-foreground">
                  Navigation across Data Collector views
                </SheetDescription>
                <NavList currentPath={pathname} onNavigate={() => setMobileOpen(false)} />
              </SheetContent>
            </Sheet>
            <StatusBadge tone={statusTone} label={statusLabel} />
            {tokenStore.getState().devNoAuth ? (
              <StatusBadge tone="warning" label="Dev · No auth" />
            ) : null}
          </div>

          <div className="flex items-center gap-2">
            {aiReachable ? (
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={() => aiStore.toggleOpen()}
                aria-label="Open dc AI Assistant"
              >
                <Sparkles className="h-4 w-4 text-primary" aria-hidden="true" />
                <span className="hidden sm:inline">AI Assistant</span>
              </Button>
            ) : null}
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
              <span className="hidden sm:inline">{resolvedTheme === 'dark' ? 'Light' : 'Dark'}</span>
            </Button>
            <Button type="button" variant="outline" size="sm" onClick={handleDisconnect}>
              <LogOut className="h-4 w-4" aria-hidden="true" />
              <span className="hidden sm:inline">Disconnect</span>
            </Button>
          </div>
        </header>

        <main id="main-content" className="min-w-0 flex-1 p-4 sm:p-6">
          <div className="mx-auto w-full max-w-6xl min-w-0">{children}</div>
        </main>
      </div>

      {aiReachable && aiHealth ? <AiAssistantDrawer health={aiHealth} /> : null}
    </div>
  )
}
