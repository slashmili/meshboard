import { test as base } from '@playwright/test'
import { fileURLToPath } from 'node:url'
import type { Socket } from 'node:net'
import { createServer, preview, type HttpServer } from 'vite'

export { expect } from '@playwright/test'
export type { Browser, BrowserContext, Page } from '@playwright/test'

/** Each scenario owns its signaling rooms and unchanged credential budget. */
export const test = base.extend<{ appOrigin: string }>({
  appOrigin: [async ({}, use) => {
    const root = fileURLToPath(new URL('../', import.meta.url))
    let httpServer: HttpServer
    let close: () => Promise<void>
    if (process.env.MESHBOARD_TEST_BUILD === '1') {
      const server = await preview({ root, preview: { host: '127.0.0.1', port: 0, strictPort: true }, clearScreen: false })
      httpServer = server.httpServer
      close = () => new Promise((resolve, reject) => httpServer.close(error => error ? reject(error) : resolve()))
    } else {
      const server = await createServer({
        root,
        server: {
          host: '127.0.0.1', port: 0, strictPort: true,
          watch: { ignored: ['**/build/**', '**/test-results/**', '**/playwright-report/**'] },
        },
        clearScreen: false,
      })
      await server.listen()
      httpServer = server.httpServer!
      close = () => server.close()
    }
    const sockets = new Set<Socket>()
    const track = (socket: Socket) => { sockets.add(socket); socket.once('close', () => sockets.delete(socket)) }
    httpServer.on('connection', track)
    try {
      const address = httpServer.address()
      if (!address || typeof address === 'string') throw new Error('Browser fixture did not bind a TCP port.')
      await use(`http://127.0.0.1:${address.port}`)
    } finally {
      // Include upgraded WebSockets and manually created browser contexts when
      // an assertion fails; neither may hold the owned preview server open.
      for (const socket of sockets) socket.destroy()
      httpServer.off('connection', track)
      await close()
    }
  }, { auto: true, timeout: 30_000 }],
  baseURL: async ({ appOrigin }, use) => { await use(appOrigin) },
})
