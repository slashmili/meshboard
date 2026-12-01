import { afterEach, expect, it, vi } from 'vitest'
import { exportPdf } from './PdfExport'

afterEach(() => vi.unstubAllGlobals())

it('rejects a cancelled export before touching browser rendering resources', async () => {
  const controller = new AbortController(); controller.abort()
  await expect(exportPdf([], controller.signal)).rejects.toMatchObject({ name: 'AbortError' })
})

it('stops cancellation during font readiness before allocating a canvas or PDF', async () => {
  let ready!: () => void
  vi.stubGlobal('document', { fonts: { ready: new Promise<void>(resolve => { ready = resolve }) } })
  const controller = new AbortController()
  const pending = exportPdf([], controller.signal)
  controller.abort(); ready()
  await expect(pending).rejects.toMatchObject({ name: 'AbortError' })
})

it('rejects external image URLs before loading browser images', async () => {
  await expect(exportPdf([{ id: 'external', type: 'image', color: '#293b36', width: 1, points: [{ x: 0, y: 0 }, { x: 40, y: 30 }], image: 'https://example.invalid/private-image.png' }])).rejects.toThrow('Invalid image')
})
