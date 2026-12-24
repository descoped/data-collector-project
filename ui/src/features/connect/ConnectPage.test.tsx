import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { tokenStore } from '@/auth/token-store'
import { ConnectPage } from './ConnectPage'

const mockNavigate = vi.fn()

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => mockNavigate,
}))

describe('ConnectPage (FR-01, FR-46)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    mockNavigate.mockReset()
    window.localStorage.clear()
    window.sessionStorage.clear()
    tokenStore.resetForTests('http://127.0.0.1:9995')
  })

  it('pre-fills server address with page origin and refuses non-loopback http:// without calling fetch', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch')
    const user = userEvent.setup()

    render(<ConnectPage />)

    const originInput = screen.getByLabelText(/server address/i)
    expect(originInput).toHaveValue('http://127.0.0.1:9995')

    await user.clear(originInput)
    await user.type(originInput, 'http://dc.example.com:9990')
    await user.type(screen.getByLabelText(/bearer token/i), 'secret-token')
    await user.click(screen.getByRole('button', { name: /connect/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent(/Plain http:\/\/ is refused/i)
    expect(fetchSpy).not.toHaveBeenCalled()
    expect(tokenStore.isAuthenticated()).toBe(false)
  })

  it('shows "The token was refused", clears the token input, and stays unauthenticated on 401', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      new Response('', { status: 401, headers: { 'WWW-Authenticate': 'Bearer realm="data-collector"' } }),
    )
    const user = userEvent.setup()

    render(<ConnectPage />)

    const tokenInput = screen.getByLabelText(/bearer token/i)
    await user.type(tokenInput, 'wrong-token')
    await user.click(screen.getByRole('button', { name: /connect/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent('The token was refused')
    expect(tokenInput).toHaveValue('')
    expect(tokenStore.isAuthenticated()).toBe(false)
    expect(mockNavigate).not.toHaveBeenCalled()
  })

  it('shows CORS message when browser refuses a cross-origin request', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValueOnce(new TypeError('Failed to fetch'))
    const user = userEvent.setup()

    render(<ConnectPage />)

    const originInput = screen.getByLabelText(/server address/i)
    await user.clear(originInput)
    await user.type(originInput, 'https://other.example.com')
    await user.type(screen.getByLabelText(/bearer token/i), 'some-token')
    await user.click(screen.getByRole('button', { name: /connect/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent('This server does not allow the UI to call it from here.')
  })

  it('stores token in memory only on valid connect and navigates to Overview', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      new Response(JSON.stringify({ status: 'UP', application: {}, 'worker-history': [] }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    )
    const user = userEvent.setup()

    render(<ConnectPage />)

    await user.type(screen.getByLabelText(/bearer token/i), 'valid-token')
    await user.click(screen.getByRole('button', { name: /connect/i }))

    await waitFor(() => {
      expect(tokenStore.isAuthenticated()).toBe(true)
    })
    expect(window.localStorage.length).toBe(0)
    expect(window.sessionStorage.length).toBe(0)
    expect(mockNavigate).toHaveBeenCalledWith({ to: '/' })
  })

  it('connects without a token on loopback only when dc itself answers 200', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      new Response(JSON.stringify({ status: 'UP', application: {}, 'worker-history': [] }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    )
    const user = userEvent.setup()

    render(<ConnectPage />)

    await user.click(screen.getByRole('button', { name: /use local dev server without token/i }))

    await waitFor(() => {
      expect(tokenStore.isAuthenticated()).toBe(true)
    })
    expect(tokenStore.getState().devNoAuth).toBe(true)
    expect(tokenStore.getState().token).toBeNull()
    const callInit = fetchSpy.mock.calls[0]?.[1]
    expect(new Headers(callInit?.headers).has('Authorization')).toBe(false)
    expect(mockNavigate).toHaveBeenCalledWith({ to: '/' })
  })

  it('refuses unauthenticated dev connect when server answers 401', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      new Response('', { status: 401, headers: { 'WWW-Authenticate': 'Bearer realm="data-collector"' } }),
    )
    const user = userEvent.setup()

    render(<ConnectPage />)

    await user.click(screen.getByRole('button', { name: /use local dev server without token/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent(/requires a bearer token/i)
    expect(tokenStore.isAuthenticated()).toBe(false)
  })
})
