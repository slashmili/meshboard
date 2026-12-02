import { expect, test } from './server-fixtures'
import { PDFDocument, PDFName, PDFRawStream } from 'pdf-lib'
import { readFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'
import { drawPressure } from '../interop/pressure'
import * as Y from 'yjs'

const drawing = (page: import('@playwright/test').Page) => page.getByTestId('drawing-elements').locator(':scope > *')

test('uses the resumed board metadata for the PDF filename', async ({ page }) => {
  const document = new Y.Doc()
  document.getMap('metadata').set('name', 'Neon Kernel Riot')
  document.getMap('elements').set('remembered', { id: 'remembered', type: 'pen', color: '#293b36', width: 3, points: [{ x: 100, y: 100 }, { x: 200, y: 200 }] })
  const record = { version: 1, room: '12345678-1234-4234-8234-123456789abc', key: 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA', state: Buffer.from(Y.encodeStateAsUpdate(document)).toString('base64'), savedAt: 0 }
  document.destroy()
  await page.addInitScript(() => { Object.defineProperty(window, 'showSaveFilePicker', { value: undefined, configurable: true }) })
  await page.goto('/')
  await expect(page.getByRole('img', { name: 'Drawing canvas' })).toBeVisible()
  await page.evaluate(record => localStorage.setItem('meshboard.recovery.v1.' + record.room, JSON.stringify(record)), record)
  await page.getByRole('button', { name: 'Saved boards', exact: true }).click()
  await page.getByRole('button', { name: 'Resume', exact: true }).click()
  await expect(drawing(page)).toHaveCount(1)
  await page.getByRole('button', { name: 'Export PDF', exact: true }).click()
  const downloaded = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Save PDF', exact: true }).click()
  expect((await downloaded).suggestedFilename()).toBe('Neon-Kernel-Riot.pdf')
  await expect(drawing(page)).toHaveCount(1)
  const title = page.getByRole('button', { name: 'Rename board', exact: true })
  await expect(title).toHaveAttribute('title', 'Neon Kernel Riot')
  await title.click()
  await page.getByRole('textbox', { name: 'Board name', exact: true }).fill('Renamed Mesh Studio')
  await page.getByRole('button', { name: 'Save name', exact: true }).click()
  await page.getByRole('button', { name: 'Export PDF', exact: true }).click()
  const renamedDownload = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Save PDF', exact: true }).click()
  expect((await renamedDownload).suggestedFilename()).toBe('Renamed-Mesh-Studio.pdf')
  await page.getByRole('button', { name: 'Undo', exact: true }).click()
  await expect(title).toHaveAttribute('title', 'Neon Kernel Riot')

})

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
  const generated = await page.getByRole('button', { name: 'Rename board', exact: true }).getAttribute('title')
  expect(generated).toMatch(/^[A-Z][a-z]+ [A-Z][a-z]+ [A-Z][a-z]+$/)
  expect(download.suggestedFilename()).toBe(generated!.replaceAll(' ', '-') + '.pdf')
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

for (const dark of [false, true]) test(`exports all element types, embedded image, Unicode, pressure and multiple pages locally (${dark ? 'dark' : 'light'})`, async ({ page }, info) => {
  await page.addInitScript(dark => { Object.defineProperty(window, 'showSaveFilePicker', { value: undefined, configurable: true }); localStorage.setItem('meshboard.theme', dark ? 'dark' : 'light') }, dark)
  await page.goto('/#crdt=12345678-1234-4234-8234-123456789abc&key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA')
  await expect(page.getByRole('img', { name: 'Drawing canvas' })).toBeVisible()
  const drag = async (label: string, from: [number, number], to: [number, number]) => {
    await page.getByRole('button', { name: label, exact: true }).click()
    await page.mouse.move(...from); await page.mouse.down(); await page.mouse.move(...to, { steps: 4 }); await page.mouse.up()
  }
  const text = async (label: string, at: [number, number], value: string) => {
    await page.getByRole('button', { name: label, exact: true }).click()
    await page.mouse.click(...at)
    await page.getByLabel('Text', { exact: true }).fill(value)
    await page.getByRole('button', { name: 'Save text', exact: true }).click()
  }
  // Use only public interactions so this runs against both Vite dev and the
  // production preview used in CI. Source modules do not exist in dist.
  await page.getByLabel('Image file', { exact: true }).setInputFiles(fileURLToPath(new URL('../../shared-protocol/fixtures/image.png', import.meta.url)))
  await expect(drawing(page)).toHaveCount(1)
  const image = page.getByTestId('drawing-elements').locator('[data-element-type="image"]')
  const box = (await image.boundingBox())!
  await drag('Select (V)', [box.x + box.width / 2, box.y + box.height / 2], [950, 600])
  await page.getByRole('button', { name: 'Pen (P)', exact: true }).click()
  await drawPressure(page)
  await text('Text (T)', [300, 180], 'Meshboard PDF\nHello 世界 👋')
  await text('Sticky note (N)', [300, 400], 'Plan → sketch → share\nPrivate and local')
  await drag('Rectangle (R)', [650, 200], [850, 300])
  await drag('Ellipse (O)', [650, 400], [850, 500])
  await drag('Arrow (A)', [750, 300], [750, 400])
  await drag('Line (L)', [300, 550], [850, 550])
  await expect(drawing(page)).toHaveCount(8)
  await text('Text (T)', [1390, 180], 'Second page\nNo drawing is cropped')
  await expect(drawing(page)).toHaveCount(9)
  for (const type of ['text', 'sticky', 'arrow', 'image', 'pressure-pen']) {
    await expect(page.getByTestId('drawing-elements').locator(`[data-element-type="${type}"]`)).toHaveCount(type === 'text' ? 2 : 1)
  }
  for (const textbox of await page.getByTestId('drawing-elements').locator('[data-element-type="text"], [data-element-type="sticky"]').all()) {
    await expect(textbox.locator('tspan')).toHaveCount(2)
  }
  await expect(page.getByTestId('drawing-elements').locator(':scope > rect')).toHaveCount(1)
  await expect(page.getByTestId('drawing-elements').locator(':scope > ellipse')).toHaveCount(1)
  await expect(page.getByTestId('drawing-elements').locator(':scope > line')).toHaveCount(1)
  await page.getByRole('button', { name: 'Export PDF', exact: true }).click()
  const downloaded = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Save PDF', exact: true }).click()
  const download = await downloaded
  expect(download.suggestedFilename()).toBe('Untitled-board.pdf') // Legacy/unnamed joining document.
  const path = info.outputPath('representative.pdf'); await download.saveAs(path)
  const bytes = await readFile(path)
  const pdf = await PDFDocument.load(bytes)
  expect(pdf.getPageCount()).toBe(2)
  expect(pdf.getSubject()).toBeUndefined()
  expect(bytes.includes(Buffer.from('12345678-1234-4234-8234-123456789abc'))).toBe(false)
  expect(bytes.includes(Buffer.from('AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA'))).toBe(false)
  await expect(drawing(page)).toHaveCount(9)
})


async function downloadThemePdf(page: import('@playwright/test').Page, path: string, dark: boolean) {
  await page.getByRole('button', { name: 'Export PDF', exact: true }).click()
  await expect(page.getByRole('dialog', { name: 'Export board as PDF' })).toContainText('current appearance')
  const downloaded = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Save PDF', exact: true }).click()
  await (await downloaded).saveAs(path)
  const pdf = await PDFDocument.load(await readFile(path))
  const images = pdf.context.enumerateIndirectObjects().map(([, object]) => object).filter((object): object is PDFRawStream => object instanceof PDFRawStream && object.dict.get(PDFName.of('Subtype'))?.toString() === '/Image')
  expect(images).toHaveLength(1)
  const pixels = await page.evaluate(async ({ bytes, dark }) => {
    const image = await createImageBitmap(new Blob([new Uint8Array(bytes)], { type: 'image/jpeg' }))
    const canvas = document.createElement('canvas'); canvas.width = image.width; canvas.height = image.height
    const context = canvas.getContext('2d')!
    context.drawImage(image, 0, 0); image.close()
    const paper = Array.from(context.getImageData(canvas.width - 10, canvas.height - 10, 1, 1).data).slice(0, 3)
    const data = context.getImageData(0, 0, 300, 240).data
    let chosen = [data[0], data[1], data[2]]
    for (let i = 0; i < data.length; i += 4) {
      const color = [data[i], data[i + 1], data[i + 2]]
      if ((color.reduce((a, b) => a + b) > chosen.reduce((a, b) => a + b)) === dark) chosen = color
    }
    return { paper, ink: chosen }
  }, { bytes: Array.from(images[0].getContents()), dark })
  const paper = dark ? [22, 27, 23] : [248, 249, 246]
  const ink = dark ? [196, 214, 209] : [41, 59, 54]
  pixels.paper.forEach((value, i) => expect(Math.abs(value - paper[i])).toBeLessThan(5))
  pixels.ink.forEach((value, i) => expect(Math.abs(value - ink[i])).toBeLessThan(14))
  return pdf
}

for (const mode of ['light', 'dark', 'system-light', 'system-dark'] as const) test(`PDF uses the exporting participant's ${mode} appearance`, async ({ page }, info) => {
  await page.addInitScript(mode => {
    Object.defineProperty(window, 'showSaveFilePicker', { value: undefined, configurable: true })
    if (!mode.startsWith('system')) localStorage.setItem('meshboard.theme', mode)
  }, mode)
  const dark = mode.endsWith('dark')
  // Explicit choices override the opposite OS preference; System resolves it.
  await page.emulateMedia({ colorScheme: mode.startsWith('system') ? (dark ? 'dark' : 'light') : (dark ? 'light' : 'dark') })
  await page.goto('/')
  await expect(page.getByRole('img', { name: 'Drawing canvas' })).toBeVisible()
  await page.mouse.move(450, 350); await page.mouse.down(); await page.mouse.move(560, 420, { steps: 6 }); await page.mouse.up()
  const before = await drawing(page).first().getAttribute('points')
  await downloadThemePdf(page, info.outputPath(`${mode}.pdf`), dark)
  await expect(drawing(page)).toHaveCount(1)
  expect(await drawing(page).first().getAttribute('points')).toBe(before)
  await expect(page.getByRole('button', { name: 'Redo', exact: true })).toBeDisabled()
})

test('collaborators export different local appearances without changing their shared board', async ({ page, browser }, info) => {
  await page.addInitScript(() => { Object.defineProperty(window, 'showSaveFilePicker', { value: undefined, configurable: true }) })
  await page.emulateMedia({ colorScheme: 'light' }); await page.goto('/')
  await page.getByRole('button', { name: 'Share board', exact: true }).click()
  const invite = await page.getByLabel('Board invite', { exact: true }).inputValue()
  await page.getByRole('button', { name: 'Close sharing' }).click()
  const context = await browser.newContext({ colorScheme: 'dark' })
  try {
    await context.addInitScript(() => { Object.defineProperty(window, 'showSaveFilePicker', { value: undefined, configurable: true }) })
    const peer = await context.newPage(); await peer.goto(invite)
    await expect(page.getByTestId('connection-status')).toContainText('1 peer', { timeout: 25000 })
    await page.mouse.move(450, 350); await page.mouse.down(); await page.mouse.move(560, 420, { steps: 6 }); await page.mouse.up()
    await expect(drawing(peer)).toHaveCount(1)
    await downloadThemePdf(page, info.outputPath('collaborator-light.pdf'), false)
    await downloadThemePdf(peer, info.outputPath('collaborator-dark.pdf'), true)
    await expect(drawing(page).first()).toHaveAttribute('stroke', '#293b36')
    await expect(drawing(peer).first()).toHaveAttribute('stroke', '#c4d6d1')
    await expect(drawing(page)).toHaveCount(1)
    await expect(drawing(peer)).toHaveCount(1)
  } finally { await context.close() }
})
