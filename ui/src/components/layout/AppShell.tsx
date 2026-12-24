import * as React from 'react'
import { Link, useNavigate, useRouterState } from '@tanstack/react-router'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import {
  FileText,
  Gauge,
  Layers,
  LogOut,
  Menu,
  Moon,
  PenLine,
  PlayCircle,
  Server,
  Sparkles,
  Sun,
} from 'lucide-react'
import { healthQueryOptions, POLL_MS } from '@/api/queries'
import { tokenStore } from '@/auth/token-store'
import { Sheet, SheetContent, SheetDescription, SheetTitle, SheetTrigger } from '@/components/ui/sheet'
import { AiAssistantDrawer, aiStore, uiWorkbenchBridge, useAiHealthProbe } from '@/features/ai-assistant'
import { cn } from '@/lib/cn'
import { themeManager, type ResolvedTheme } from '@/lib/theme'

interface NavItem {
  to: string
  label: string
  hint: string
  icon: typeof PenLine
  exact?: boolean
}

/** What dc is for: write a specification, keep it, read what it collected. */
const WORK: NavItem[] = [
  { to: '/', label: 'Author', hint: 'Write a specification step by step', icon: PenLine, exact: true },
  { to: '/specifications', label: 'Specifications', hint: 'Stored specifications', icon: FileText },
  { to: '/content', label: 'Content', hint: 'What the topics contain', icon: Layers },
]

/** Running it. */
const OPERATE: NavItem[] = [
  { to: '/tasks', label: 'Tasks', hint: 'Running and ended tasks', icon: PlayCircle },
  { to: '/hosts', label: 'Hosts', hint: 'Rate limits per host', icon: Gauge },
  { to: '/server', label: 'Server', hint: 'Health and maintenance', icon: Server },
]

function isActive(item: NavItem, pathname: string): boolean {
  const current = pathname.replace(/^\/ui/, '') || '/'
  if (item.exact) {
    return current === '/' || current.startsWith('/author')
  }
  return current === item.to || current.startsWith(`${item.to}/`)
}

function NavGroup({
  title,
  items,
  pathname,
  onNavigate,
}: {
  title: string
  items: NavItem[]
  pathname: string
  onNavigate?: () => void
}) {
  return (
    <div>
      <div className="eyebrow px-3 pb-1.5">{title}</div>
      <ul className="flex flex-col gap-0.5">
        {items.map((item) => {
          const Icon = item.icon
          const active = isActive(item, pathname)
          return (
            <li key={item.to}>
              <Link
                to={item.to}
                onClick={onNavigate}
                aria-current={active ? 'page' : undefined}
                title={item.hint}
                className={cn(
                  'group flex items-center gap-2.5 rounded-md border-l-2 px-3 py-1.5 text-[0.9375rem] transition-colors',
                  active
                    ? 'border-teal bg-teal-wash font-medium text-accent-foreground'
                    : 'border-transparent text-ink-muted hover:bg-sunken hover:text-ink',
                )}
              >
                <Icon className="h-4 w-4 shrink-0" aria-hidden="true" />
                <span>{item.label}</span>
              </Link>
            </li>
          )
        })}
      </ul>
    </div>
  )
}

function Wordmark() {
  return (
    <div className="flex items-baseline gap-2 px-3">
      <span className="font-mono text-xl font-semibold tracking-tight text-ink">dc</span>
      <span className="text-xs text-ink-faint">Data Collector</span>
    </div>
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

  React.useEffect(() => themeManager.subscribe((_pref, resolved) => setResolvedTheme(resolved)), [])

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

  const up = !healthQuery.isError && healthQuery.data?.status === 'UP'
  const statusLabel = healthQuery.isError
    ? 'Server not reachable'
    : up
      ? 'Server up'
      : healthQuery.isLoading
        ? 'Checking the server'
        : 'Server down'

  const handleDisconnect = () => {
    aiStore.resetAll()
    tokenStore.clear()
    queryClient.clear()
    void navigate({ to: '/connect' })
  }

  const origin = tokenStore.getState().origin
  const rail = (onNavigate?: () => void) => (
    <div className="flex h-full flex-col gap-6">
      <Wordmark />
      <nav aria-label="Main navigation" className="flex flex-1 flex-col gap-6">
        <NavGroup title="Work" items={WORK} pathname={pathname} onNavigate={onNavigate} />
        <NavGroup title="Operate" items={OPERATE} pathname={pathname} onNavigate={onNavigate} />
      </nav>

      <div className="flex flex-col gap-1 border-t border-line pt-3">
        {aiReachable ? (
          <button
            type="button"
            onClick={() => {
              // on a narrow screen the rail is in the navigation sheet, which would stay over the drawer
              onNavigate?.()
              aiStore.toggleOpen()
            }}
            className="flex items-center gap-2.5 rounded-md px-3 py-1.5 text-left text-ink-muted hover:bg-sunken hover:text-ink"
          >
            <Sparkles className="h-4 w-4 text-teal" aria-hidden="true" />
            <span>Assistant</span>
          </button>
        ) : null}
        <button
          type="button"
          onClick={() => themeManager.toggle()}
          className="flex items-center gap-2.5 rounded-md px-3 py-1.5 text-left text-ink-muted hover:bg-sunken hover:text-ink"
        >
          {resolvedTheme === 'dark' ? (
            <Sun className="h-4 w-4" aria-hidden="true" />
          ) : (
            <Moon className="h-4 w-4" aria-hidden="true" />
          )}
          <span>{resolvedTheme === 'dark' ? 'Light theme' : 'Dark theme'}</span>
        </button>
        <button
          type="button"
          onClick={handleDisconnect}
          className="flex items-center gap-2.5 rounded-md px-3 py-1.5 text-left text-ink-muted hover:bg-sunken hover:text-ink"
        >
          <LogOut className="h-4 w-4" aria-hidden="true" />
          <span>Disconnect</span>
        </button>
        <div className="mt-2 flex items-center gap-2 px-3 text-xs text-ink-faint" role="status">
          <span
            aria-hidden="true"
            className={cn('h-2 w-2 shrink-0 rounded-full', up ? 'bg-ok' : healthQuery.isLoading ? 'bg-warn' : 'bg-danger')}
          />
          <span className="min-w-0">
            <span className="block">{statusLabel}</span>
            <span className="block truncate font-mono" title={origin}>
              {origin.replace(/^https?:\/\//, '')}
            </span>
          </span>
        </div>
        {tokenStore.getState().devNoAuth ? (
          <div className="mx-3 mt-1 rounded-sm bg-warn-wash px-2 py-1 text-xs text-warn">Local dev, no sign-in</div>
        ) : null}
      </div>
    </div>
  )

  return (
    <div className="flex h-full w-full bg-background text-foreground">
      <a
        href="#main-content"
        className="sr-only focus:not-sr-only focus:fixed focus:left-3 focus:top-3 focus:z-50 focus:rounded-md focus:bg-primary focus:px-3 focus:py-2 focus:text-primary-foreground"
      >
        Skip to content
      </a>

      <aside className="hidden w-52 shrink-0 border-r border-line bg-surface px-2 py-4 md:block">{rail()}</aside>

      <div className="flex min-w-0 flex-1 flex-col">
        <header className="flex h-12 items-center gap-3 border-b border-line bg-surface px-3 md:hidden">
          <Sheet open={mobileOpen} onOpenChange={setMobileOpen}>
            <SheetTrigger asChild>
              <button
                type="button"
                aria-label="Open navigation menu"
                className="rounded-md border border-line p-1.5 text-ink-muted"
              >
                <Menu className="h-4 w-4" aria-hidden="true" />
              </button>
            </SheetTrigger>
            <SheetContent side="left" className="w-60 px-2">
              <SheetTitle className="sr-only">Navigation</SheetTitle>
              <SheetDescription className="sr-only">The screens of the operator UI</SheetDescription>
              {rail(() => setMobileOpen(false))}
            </SheetContent>
          </Sheet>
          <span className="font-mono text-lg font-semibold">dc</span>
        </header>

        <main id="main-content" className="min-h-0 min-w-0 flex-1 overflow-y-auto">
          {children}
        </main>
      </div>

      {aiReachable && aiHealth ? <AiAssistantDrawer health={aiHealth} /> : null}
    </div>
  )
}
