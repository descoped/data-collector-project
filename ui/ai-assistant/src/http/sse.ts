import type { IncomingMessage, ServerResponse } from 'node:http'
import type { ChatStreamEvent } from '../agent/loop.js'

export interface SseWriter {
  readonly signal: AbortSignal
  send(event: ChatStreamEvent): void
  close(): void
}

export function openSseStream(req: IncomingMessage, res: ServerResponse): SseWriter {
  const controller = new AbortController()
  let closed = false

  res.writeHead(200, {
    'Content-Type': 'text/event-stream; charset=utf-8',
    'Cache-Control': 'no-cache, no-store, must-revalidate',
    Connection: 'keep-alive',
    'X-Accel-Buffering': 'no',
  })
  res.flushHeaders()

  const heartbeat = setInterval(() => {
    if (!closed && !res.writableEnded) {
      res.write(': keep-alive\n\n')
    }
  }, 15_000)

  const cleanup = (): void => {
    if (closed) return
    closed = true
    clearInterval(heartbeat)
    if (!controller.signal.aborted) {
      controller.abort()
    }
  }

  req.on('close', cleanup)
  res.on('close', cleanup)

  return {
    signal: controller.signal,
    send(ev: ChatStreamEvent): void {
      if (closed || res.writableEnded) return
      res.write(`event: ${ev.event}\ndata: ${JSON.stringify(ev.data)}\n\n`)
    },
    close(): void {
      if (closed) return
      closed = true
      clearInterval(heartbeat)
      if (!res.writableEnded) {
        res.end()
      }
    },
  }
}
