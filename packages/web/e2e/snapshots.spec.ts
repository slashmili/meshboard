import { expect, test } from './server-fixtures'
import { readFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

const fixtureFile = fileURLToPath(new URL('../../shared-protocol/fixtures/snapshots.json', import.meta.url))
async function snapshot() { return JSON.parse(await readFile(fixtureFile, 'utf8')).valid[0] }

test('exports visible content and imports all types into a fresh encrypted session', async ({ page, browser }) => {
  await page.goto('/')
  await page.getByRole('button', { name: 'Share board', exact: true }).click()
  const previous = page.url()
  await page.getByRole('button', { name: 'Close sharing', exact: true }).click()
  const content = await snapshot()
  await page.getByLabel('Board options', { exact: true }).click()
  await page.getByRole('button', { name: 'Import snapshot', exact: true }).click()
  await page.getByLabel('Choose board snapshot', { exact: true }).setInputFiles({ name: 'Portable.meshboard', mimeType: 'application/json', buffer: Buffer.from(JSON.stringify(content)) })
  await expect(page.getByRole('button', { name: 'Open in new session' })).toBeVisible()
  await page.getByRole('button', { name: 'Open in new session' }).click()
  await expect(page.getByRole('button', { name: 'Rename board', exact: true })).toHaveAttribute('title', content.name)
  const invite = page.url()
  expect(new URL(invite).hash).not.toBe(new URL(previous).hash)
  for (const field of ['crdt', 'key']) expect(new URLSearchParams(new URL(invite).hash.slice(1)).get(field)).not.toBe(new URLSearchParams(new URL(previous).hash.slice(1)).get(field))
  await expect(page.getByTestId('drawing-elements').locator(':scope > *')).toHaveCount(content.elements.length)
  const context = await browser.newContext(), peer = await context.newPage()
  try {
    await peer.goto(invite)
    await expect(peer.getByTestId('drawing-elements').locator(':scope > *')).toHaveCount(content.elements.length, { timeout: 25_000 })
    await expect(peer.getByRole('button', { name: 'Rename board', exact: true })).toHaveAttribute('title', content.name)
  } finally { await context.close() }
  await page.getByLabel('Board options', { exact: true }).click()
  const download = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Export snapshot', exact: true }).click()
  const file = await download
  const exported = JSON.parse(await readFile((await file.path())!, 'utf8'))
  expect(exported).toEqual({ ...content, elements: [...content.elements].sort((a: {id:string}, b: {id:string}) => a.id < b.id ? -1 : 1) })
  expect(Object.keys(exported).sort()).toEqual(['elements', 'format', 'name', 'version'])
})

test('cancelled and rejected imports leave the current board and invitation intact', async ({ page }) => {
  await page.goto('/')
  await page.getByRole('button', { name: 'Share board', exact: true }).click()
  const invite = page.url()
  await page.getByRole('button', { name: 'Close sharing', exact: true }).click()
  const name = await page.getByRole('button', { name: 'Rename board', exact: true }).getAttribute('title')
  async function pick(buffer: Buffer) {
    await page.getByLabel('Board options', { exact: true }).click()
    await page.getByRole('button', { name: 'Import snapshot', exact: true }).click()
    await page.getByLabel('Choose board snapshot', { exact: true }).setInputFiles({ name: 'Board.meshboard', mimeType: 'application/json', buffer })
  }
  await pick(Buffer.from(JSON.stringify(await snapshot())))
  await expect(page.getByRole('button', { name: 'Open in new session' })).toBeVisible()
  await page.getByRole('button', { name: 'Cancel', exact: true }).click()
  await expect(page.getByLabel('Board options', { exact: true })).toBeFocused()
  await expect(page.getByRole('button', { name: 'Rename board', exact: true })).toHaveAttribute('title', name!)
  expect(page.url()).toBe(invite)
  const corrupt = await snapshot()
  const image = corrupt.elements.find((element: {type:string}) => element.type === 'image')
  const bytes = Buffer.from(image.image.split(',')[1], 'base64')
  const idat = bytes.indexOf(Buffer.from('IDAT'))
  bytes.fill(0, idat + 4, idat + 4 + bytes.readUInt32BE(idat - 4))
  image.image = `data:image/png;base64,${bytes.toString('base64')}`
  for (const data of [Buffer.from('{'), Buffer.alloc(2 * 1024 * 1024 + 1), Buffer.from(JSON.stringify(corrupt))]) {
    await pick(data)
    await expect(page.getByRole('alert')).toContainText('active board is unchanged')
    await page.getByRole('button', { name: 'Cancel', exact: true }).click()
    expect(page.url()).toBe(invite)
  }
})
