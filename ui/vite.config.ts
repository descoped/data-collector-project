import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { fileURLToPath, URL } from 'node:url'

const DC_TARGET = process.env.DC_PROXY_TARGET || 'http://127.0.0.1:9990'
const AI_TARGET = process.env.DC_AI_PROXY_TARGET || 'http://127.0.0.1:9996'

const API_PREFIXES = [
  '/tasks',
  '/specifications',
  '/language',
  '/limits',
  '/health',
  '/ping',
  '/metrics',
  '/check-integrity',
  '/recovery',
]

const proxy = {
  ...Object.fromEntries(
    API_PREFIXES.map((prefix) => [
      prefix,
      {
        target: DC_TARGET,
        changeOrigin: false,
      },
    ]),
  ),
  '/ai': {
    target: AI_TARGET,
    changeOrigin: false,
  },
}

export default defineConfig({
  base: '/ui/',
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    host: '127.0.0.1',
    port: 5173,
    proxy,
  },
  preview: {
    host: '127.0.0.1',
    port: 4173,
    proxy,
  },
  build: {
    target: 'es2022',
    sourcemap: false,
    // Keep every bundled font/asset as a real 'self' file so strict CSP font-src 'self' never blocks data: URIs.
    assetsInlineLimit: 0,
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./src/test/setup.ts'],
    include: ['src/**/*.test.{ts,tsx}', 'scripts/**/*.test.{ts,mjs}'],
    exclude: ['e2e/**', 'node_modules/**', 'dist/**'],
  },
})
