import * as React from 'react'
import { createRootRoute, createRoute, createRouter, Outlet, redirect, useParams } from '@tanstack/react-router'
import { tokenStore } from '@/auth/token-store'
import { AppShell } from '@/components/layout/AppShell'
import { Padded } from '@/components/layout/Padded'
import { AuthorHome, DraftFromDocument, Workbench } from '@/features/author'
import { ConnectPage } from '@/features/connect'
import { ContentPage } from '@/features/content'
import { HostsPage } from '@/features/hosts'
import { MaintenancePage } from '@/features/maintenance'
import { ServerPage } from '@/features/server'
import { SpecificationsPage } from '@/features/specifications'
import { TaskDetailPage, TasksPage } from '@/features/tasks'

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
      pendingRedirectSearch = search && Object.keys(search).length > 0 ? { ...search } : undefined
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

const authorHomeRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/',
  component: AuthorHome,
})

export interface WorkbenchSearch {
  show?: 'problems' | 'sample' | 'page' | 'run'
}

const workbenchRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/author',
  validateSearch: (search: Record<string, unknown>): WorkbenchSearch => ({
    show:
      search.show === 'problems' || search.show === 'sample' || search.show === 'page' || search.show === 'run'
        ? search.show
        : undefined,
  }),
  component: function WorkbenchRouteComponent() {
    const { show } = workbenchRoute.useSearch()
    return <Workbench show={show} />
  },
})

const draftRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/author/draft',
  component: DraftFromDocument,
})

const specificationsRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/specifications',
  component: function SpecificationsRouteComponent() {
    return <SpecificationsPage />
  },
})

const specificationRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/specifications/$name',
  component: function SpecificationRouteComponent() {
    const { name } = specificationRoute.useParams()
    return <SpecificationsPage name={name} />
  },
})

// the page is the parent's, so the topic list keeps its filter and its scroll position when a topic is selected
const contentRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/content',
  component: function ContentRouteComponent() {
    const { topic } = useParams({ strict: false })
    return <ContentPage topic={topic} />
  },
})

const topicRoute = createRoute({
  getParentRoute: () => contentRoute,
  path: '$topic',
})

const tasksRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/tasks',
  component: function TasksRouteComponent() {
    return (
      <Padded>
        <TasksPage />
      </Padded>
    )
  },
})

const taskDetailRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/tasks/$taskId',
  component: function TaskDetailRouteComponent() {
    const { taskId } = taskDetailRoute.useParams()
    return (
      <Padded>
        <TaskDetailPage taskId={taskId} />
      </Padded>
    )
  },
})

const hostsRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/hosts',
  component: function HostsRouteComponent() {
    return (
      <Padded>
        <HostsPage />
      </Padded>
    )
  },
})

const serverRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/server',
  component: function ServerRouteComponent() {
    return (
      <Padded>
        <ServerPage />
      </Padded>
    )
  },
})

const maintenanceRoute = createRoute({
  getParentRoute: () => appLayoutRoute,
  path: '/server/topics',
  component: function MaintenanceRouteComponent() {
    return (
      <Padded>
        <MaintenancePage />
      </Padded>
    )
  },
})

export const routeTree = rootRoute.addChildren([
  connectRoute,
  appLayoutRoute.addChildren([
    authorHomeRoute,
    workbenchRoute,
    draftRoute,
    specificationsRoute,
    specificationRoute,
    contentRoute.addChildren([topicRoute]),
    tasksRoute,
    taskDetailRoute,
    hostsRoute,
    serverRoute,
    maintenanceRoute,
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
