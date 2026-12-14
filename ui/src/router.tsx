import * as React from 'react'
import {
  createRootRoute,
  createRoute,
  createRouter,
  Outlet,
  redirect,
} from '@tanstack/react-router'
import { tokenStore } from '@/auth/token-store'
import { AppShell } from '@/components/layout/AppShell'
import { ConnectPage } from '@/features/connect'
import { DemoPage } from '@/features/demo'
import { DraftPage } from '@/features/draft'
import { EditorPage } from '@/features/editor'
import { HostsPage } from '@/features/hosts'
import { LanguageReferencePage, type LanguageSearchParams } from '@/features/language'
import { MetricsPage } from '@/features/metrics'
import { OverviewPage } from '@/features/overview'
import { ServerPage } from '@/features/server'
import { TaskDetailPage, TasksPage } from '@/features/tasks'
import { TopicsPage } from '@/features/topics'

// Kept strictly in memory so unauthenticated redirects preserve destination without touching URLs or storage.
let pendingRedirectPath = '/'
let pendingRedirectSearch: Record<string, unknown> | undefined

function consumePendingRedirect(): { pathname: string; search?: Record<string, unknown> } {
  const target = {
    pathname: pendingRedirectPath || '/',
    search: pendingRedirectSearch,
  }
  pendingRedirectPath = '/'
  pendingRedirectSearch = undefined
  return target
}

function requireAuth(pathname: string, search?: Record<string, unknown>) {
  if (!tokenStore.isAuthenticated()) {
    const relative = pathname.replace(/^\/ui/, '') || '/'
    if (relative !== '/connect') {
      pendingRedirectPath = relative
      pendingRedirectSearch =
        search && Object.keys(search).length > 0 ? { ...search } : undefined
    }
    throw redirect({ to: '/connect' })
  }
}

const rootRoute = createRootRoute({
  component: () => <Outlet />,
})

const connectRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/connect',
  beforeLoad: () => {
    if (tokenStore.isAuthenticated()) {
      throw redirect({ to: '/' })
    }
  },
  component: function ConnectRouteComponent() {
    const [target] = React.useState(() => consumePendingRedirect())
    return <ConnectPage redirectTo={target.pathname} redirectSearch={target.search} />
  },
})

const appLayoutRoute = createRoute({
  getParentRoute: () => rootRoute,
  id: 'app-shell',
  beforeLoad: ({ location }) => {
    requireAuth(location.pathname, location.search as Record<string, unknown> | undefined)
  },
  component: function AppLayoutComponent() {
    return (
      <AppShell>
        <Outlet />
      </AppShell>
    )
  },
})

const overviewRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/',
  component: OverviewPage,
})

const tasksRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/tasks',
  component: TasksPage,
})

const taskDetailRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/tasks/$taskId',
  component: function TaskDetailRouteComponent() {
    const { taskId } = taskDetailRoute.useParams()
    return <TaskDetailPage taskId={taskId} />
  },
})

const editorRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/editor',
  component: EditorPage,
})

const draftRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/draft',
  component: DraftPage,
})

const languageRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/language',
  validateSearch: (search: Record<string, unknown>): LanguageSearchParams => ({
    feature: typeof search.feature === 'string' ? search.feature : undefined,
    version:
      typeof search.version === 'string' || typeof search.version === 'number'
        ? String(search.version)
        : undefined,
    code: typeof search.code === 'string' ? search.code : undefined,
  }),
  component: function LanguageRouteComponent() {
    const search = languageRoute.useSearch()
    return <LanguageReferencePage search={search} />
  },
})

const hostsRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/hosts',
  component: HostsPage,
})

const metricsRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/metrics',
  component: MetricsPage,
})

const topicsRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/topics',
  component: TopicsPage,
})

const serverRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/server',
  component: ServerPage,
})

const demoRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/demo',
  component: DemoPage,
})

export const routeTree = rootRoute.addChildren([
  connectRoute,
  appLayoutRoute.addChildren([
    overviewRoute,
    tasksRoute,
    taskDetailRoute,
    editorRoute,
    draftRoute,
    languageRoute,
    hostsRoute,
    metricsRoute,
    topicsRoute,
    serverRoute,
    demoRoute,
  ]),
])

export function createAppRouter() {
  return createRouter({
    routeTree,
    basepath: '/ui',
    defaultPreload: 'intent',
  })
}

export const router = createAppRouter()

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router
  }
}
