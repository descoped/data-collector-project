import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider } from '@tanstack/react-router'
import { detectLoopbackDevProxy, setUnauthorizedHandler } from '@/api/client'
import { createQueryClient } from '@/api/queries'
import { TooltipProvider } from '@/components/ui/tooltip'
import { themeManager } from '@/lib/theme'
import { router } from './router'
import './index.css'

themeManager.init()

const queryClient = createQueryClient()

setUnauthorizedHandler(() => {
  queryClient.clear()
  void router.navigate({ to: '/connect' })
})

const rootEl = document.getElementById('root')
if (rootEl) {
  void detectLoopbackDevProxy().finally(() => {
    createRoot(rootEl).render(
      <StrictMode>
        <QueryClientProvider client={queryClient}>
          <TooltipProvider delayDuration={300}>
            <RouterProvider router={router} />
          </TooltipProvider>
        </QueryClientProvider>
      </StrictMode>,
    )
  })
}
