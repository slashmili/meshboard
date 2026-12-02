import { expect, test } from '../e2e/server-fixtures'
import { nativePeer } from './peers'
import { readFile } from 'node:fs/promises'

test('portable snapshot crosses web/native formats and starts independent encrypted sessions', async ({ page }) => {
  const native = nativePeer()
  try {
    const fixture = JSON.parse(await readFile(new URL('../../shared-protocol/fixtures/snapshots.json', import.meta.url), 'utf8')).valid[0]
    await page.goto('/')
    const origin = new URL(page.url()).origin
    await page.getByLabel('Board options', { exact: true }).click()
    await page.getByRole('button', { name: 'Import snapshot', exact: true }).click()
    await page.getByLabel('Choose board snapshot', { exact: true }).setInputFiles({ name: 'Shared.meshboard', mimeType: 'application/json', buffer: Buffer.from(JSON.stringify(fixture)) })
    await page.getByRole('button', { name: 'Open in new session' }).click()
    const webInvite = page.url()
    await expect(page.getByRole('button', { name: 'Rename board', exact: true })).toHaveAttribute('title', fixture.name)
    await page.getByLabel('Board options', { exact: true }).click()
    const download = page.waitForEvent('download')
    await page.getByRole('button', { name: 'Export snapshot', exact: true }).click()
    const file = await download
    const json = await readFile((await file.path())!, 'utf8')
    native.send({ type: 'import-snapshot', json, origin })
    await expect.poll(() => native.state().signaling, { timeout: 30_000 }).toBe(true)
    await expect.poll(() => native.state().elements.length).toBe(fixture.elements.length)
    expect(native.state().boardName).toBe(fixture.name)
    const nativeInvite = native.state().invite
    const previous = new URLSearchParams(new URL(webInvite).hash.slice(1)), imported = new URLSearchParams(new URL(nativeInvite).hash.slice(1))
    expect(imported.get('crdt')).not.toBe(previous.get('crdt'))
    expect(imported.get('key')).not.toBe(previous.get('key'))
    await page.goto(nativeInvite)
    await expect(page.getByTestId('drawing-elements').locator(':scope > *')).toHaveCount(fixture.elements.length, { timeout: 30_000 })
    await expect(page.getByRole('button', { name: 'Rename board', exact: true })).toHaveAttribute('title', fixture.name)
    await expect.poll(() => native.state().connected).toBe(1)
    await page.getByRole('button', { name: 'Rename board', exact: true }).click()
    await page.getByRole('textbox', { name: 'Board name', exact: true }).fill('Imported Live Session')
    await page.getByRole('button', { name: 'Save name', exact: true }).click()
    await expect.poll(() => native.state().boardName).toBe('Imported Live Session')
  } finally { await native.close() }
})
