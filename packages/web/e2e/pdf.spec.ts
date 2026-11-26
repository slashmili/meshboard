import { expect, test } from '@playwright/test'
import { PDFDocument } from 'pdf-lib'
import { readFile, writeFile } from 'node:fs/promises'
import type { BoardElement } from '@meshboard/shared-protocol'

const drawing = (page: import('@playwright/test').Page) => page.getByTestId('drawing-elements').locator(':scope > *')

test('downloads a board-only PDF; cancellation and write failures preserve drawings', async ({ page }, info) => {
  await page.addInitScript(() => { Object.defineProperty(window, 'showSaveFilePicker', { value: undefined, configurable: true }) })
  await page.goto('/')
  await expect(page.getByRole('img', { name: 'Drawing canvas' })).toBeVisible()
  await page.mouse.move(360, 300); await page.mouse.down(); await page.mouse.move(520, 380); await page.mouse.up()
  await expect(drawing(page)).toHaveCount(1)
  await page.getByRole('button', { name: 'Export PDF', exact: true }).click()
  await page.getByRole('button', { name: 'Cancel', exact: true }).click()
  await expect(drawing(page)).toHaveCount(1)
  await page.getByRole('button', { name: 'Export PDF', exact: true }).click()
  const downloaded = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Save PDF', exact: true }).click()
  const download = await downloaded
  expect(download.suggestedFilename()).toBe('Untitled-board.pdf')
  const path = info.outputPath('download.pdf'); await download.saveAs(path)
  const pdf = await PDFDocument.load(await readFile(path))
  expect(pdf.getPageCount()).toBe(1)
  expect(pdf.getPages()[0].getWidth()).toBe(841.89)
  expect(pdf.getCreator()).toBe('Meshboard')
  expect(pdf.getTitle()).toBeUndefined()
  await expect(drawing(page)).toHaveCount(1)
  await page.evaluate(() => { Object.defineProperty(window, 'showSaveFilePicker', { configurable: true, value: async () => ({ createWritable: async () => ({ write: async () => { throw new Error('Disk full') }, close: async () => {}, abort: async () => {} }) }) }) })
  await page.getByRole('button', { name: 'Export PDF', exact: true }).click()
  await page.getByRole('button', { name: 'Save PDF', exact: true }).click()
  await expect(page.getByRole('alert')).toHaveText('Disk full')
  await expect(drawing(page)).toHaveCount(1)
  await page.getByRole('button', { name: 'Cancel', exact: true }).click()
  await page.evaluate(() => { Object.defineProperty(window, 'showSaveFilePicker', { configurable: true, value: async () => { throw new DOMException('Cancelled', 'AbortError') } }) })
  await page.getByRole('button', { name: 'Export PDF', exact: true }).click()
  await page.getByRole('button', { name: 'Save PDF', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Save PDF', exact: true })).toBeEnabled()
  await expect(page.getByRole('alert')).toHaveCount(0)
  await expect(drawing(page)).toHaveCount(1)
})

test('exports all element types, embedded image, Unicode, pressure and multiple pages locally', async ({ page }, info) => {
  const image = (await readFile(new URL('../../shared-protocol/fixtures/image.png', import.meta.url))).toString('base64')
  const style = { color: '#293b36', width: 3 }
  const elements: BoardElement[] = [
    { ...style, id: 'heading', type: 'text', points: [{ x: 0, y: 0 }, { x: 500, y: 100 }], text: 'Meshboard PDF\nHello 世界 👋' },
    { ...style, id: 'note', type: 'sticky', points: [{ x: 0, y: 140 }, { x: 288, y: 260 }], text: 'Plan → sketch → share\nPrivate and local' },
    { ...style, id: 'rectangle', type: 'rectangle', points: [{ x: 350, y: 150 }, { x: 600, y: 270 }] },
    { ...style, id: 'ellipse', type: 'ellipse', color: '#4878c8', points: [{ x: 700, y: 150 }, { x: 940, y: 270 }] },
    { ...style, id: 'arrow', type: 'arrow', points: [{ x: 0, y: 0 }, { x: 0, y: 0 }], startAttachment: { id: 'rectangle', x: 1, y: 0.5 }, endAttachment: { id: 'ellipse', x: 0, y: 0.5 } },
    { ...style, id: 'line', type: 'line', color: '#387c59', points: [{ x: 0, y: 340 }, { x: 940, y: 340 }] },
    { ...style, id: 'pressure', type: 'pen', color: '#9563be', width: 16, points: [{ x: 20, y: 420, pressure: 0 }, { x: 150, y: 390, pressure: 0.3 }, { x: 300, y: 440, pressure: 1 }, { x: 500, y: 390, pressure: 0.7 }] },
    { ...style, id: 'image', type: 'image', points: [{ x: 650, y: 390 }, { x: 900, y: 600 }], image: `data:image/png;base64,${image}` },
    { ...style, id: 'page2', type: 'text', points: [{ x: 1120, y: 20 }, { x: 1408, y: 116 }], text: 'Second page\nNo drawing is cropped' },
  ]
  await page.goto('/#crdt=12345678-1234-4234-8234-123456789abc&key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA')
  const result = await page.evaluate(async source => {
    const modulePath = '/src/PdfExport.tsx'
    const { exportPdf } = await import(modulePath)
    const bytes = await exportPdf(source)
    const controller = new AbortController(); controller.abort()
    let cancelled = false
    try { await exportPdf(source, controller.signal) } catch (error) { cancelled = error instanceof DOMException && error.name === 'AbortError' }
    const during = new AbortController()
    setTimeout(() => during.abort(), 0)
    let cancelledDuring = false
    try { await exportPdf(source, during.signal) } catch (error) { cancelledDuring = error instanceof DOMException && error.name === 'AbortError' }
    let externalRejected = false
    try { await exportPdf([{ ...source.find(element => element.type === 'image'), image: 'https://example.invalid/private-image.png' }]) } catch { externalRejected = true }
    return { bytes: Array.from(bytes as Uint8Array), cancelled, cancelledDuring, externalRejected }
  }, elements)
  expect(result.cancelled).toBe(true)
  expect(result.cancelledDuring).toBe(true)
  expect(result.externalRejected).toBe(true)
  const bytes = Uint8Array.from(result.bytes)
  const pdf = await PDFDocument.load(bytes)
  expect(pdf.getPageCount()).toBe(2)
  expect(pdf.getSubject()).toBeUndefined()
  expect(Buffer.from(bytes).includes(Buffer.from('12345678-1234-4234-8234-123456789abc'))).toBe(false)
  expect(Buffer.from(bytes).includes(Buffer.from('AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA'))).toBe(false)
  await writeFile(info.outputPath('representative.pdf'), bytes)
})
