import { expect, test } from './server-fixtures'

test('creates a cosmetic name and supports rename, cancel and undo', async ({ page }) => {
  await page.goto('/')
  const title = page.getByRole('button', { name: 'Rename board', exact: true })
  const generated = await title.getAttribute('title')
  expect(generated).toMatch(/^[A-Z][a-z]+ [A-Z][a-z]+ [A-Z][a-z]+$/)
  await title.click()
  const name = page.getByRole('textbox', { name: 'Board name', exact: true })
  await name.fill('<Literal board name>')
  await name.press('Enter')
  await expect(title).toContainText('<Literal board name>')
  await title.click(); await name.fill('Cancelled'); await name.press('Escape')
  await expect(title).toContainText('<Literal board name>')
  await page.getByRole('button', { name: 'Undo', exact: true }).click()
  await expect(title).toContainText(generated!)
  await page.getByRole('button', { name: 'Redo', exact: true }).click()
  await expect(title).toContainText('<Literal board name>')
})

test('keeps rename reachable in the compact phone header', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/')
  await page.getByLabel('Board options', { exact: true }).click()
  await page.getByRole('button', { name: 'Rename board', exact: true }).click()
  await page.getByRole('textbox', { name: 'Board name', exact: true }).fill('Phone name')
  await page.getByRole('button', { name: 'Save name' }).click()
  await page.getByLabel('Board options', { exact: true }).click()
  await expect(page.locator('.board-options strong')).toHaveText('Phone name')
})

test('remembers the name and edits the recovered document after resume', async ({ page }) => {
  await page.goto('/')
  const title = page.getByRole('button', { name: 'Rename board', exact: true })
  async function rename(value: string) {
    await title.click()
    await page.getByRole('textbox', { name: 'Board name', exact: true }).fill(value)
    await page.getByRole('button', { name: 'Save name', exact: true }).click()
    await expect(title).toHaveAttribute('title', value)
  }
  await rename('Remembered Neon Workshop')
  await page.getByRole('button', { name: 'Saved boards', exact: true }).click()
  await page.getByRole('button', { name: 'Remember this board on this device', exact: true }).click()
  await expect(page.locator('.recovery-name')).toHaveText('Remembered Neon Workshop')
  await page.getByRole('button', { name: 'Keep drawing', exact: true }).click()
  await rename('Remembered Circuit Garden')
  await expect.poll(() => page.evaluate(() => {
    const key = Object.keys(localStorage).find(key => key.startsWith('meshboard.recovery.v1.'))
    return key !== undefined
  })).toBe(true)
  await page.getByRole('button', { name: 'Saved boards', exact: true }).click()
  await expect(page.locator('.recovery-name')).toHaveText('Remembered Circuit Garden')
  // pagehide flushes the explicit opt-in checkpoint before the reload.
  await page.reload()
  await expect(title).toHaveAttribute('title', 'Untitled board')
  await page.getByRole('button', { name: 'Saved boards', exact: true }).click()
  await expect(page.locator('.recovery-name')).toHaveText('Remembered Circuit Garden')
  await page.getByRole('button', { name: 'Resume', exact: true }).click()
  await expect(title).toHaveAttribute('title', 'Remembered Circuit Garden')
  await rename('Resumed Mesh Studio')
  await page.getByRole('button', { name: 'Undo', exact: true }).click()
  await expect(title).toHaveAttribute('title', 'Remembered Circuit Garden')
  await page.getByRole('button', { name: 'Redo', exact: true }).click()
  await expect(title).toHaveAttribute('title', 'Resumed Mesh Studio')
})


for (const font of ['default', 'monospace'] as const) test(`keeps board actions within a 320 pixel phone header (${font} font)`, async ({ page }, testInfo) => {
  await page.setViewportSize({ width: 320, height: 720 })
  await page.goto('/')
  await expect(page.getByTestId('brand-logo')).toBeVisible()
  // System fonts differ across desktop/CI/browser hosts. Exercise wider metrics
  // as well as the actual platform stack after any pending font work settles.
  if (font === 'monospace') await page.addStyleTag({ content: ':root { font-family: monospace; }' })
  await page.evaluate(() => window.document.fonts.ready)
  await expect(page.getByTestId('connection-status')).toBeVisible()
  expect(await page.evaluate(() => window.document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
  for (const control of [page.getByLabel('Board options', { exact: true }), page.getByRole('button', { name: 'Share board', exact: true })]) {
    await expect(control).toBeVisible()
    const bounds = await control.boundingBox()
    expect(bounds).not.toBeNull()
    expect(bounds!.x).toBeGreaterThanOrEqual(0)
    expect(bounds!.x + bounds!.width).toBeLessThanOrEqual(320)
  }
  await page.screenshot({ path: testInfo.outputPath('phone-header-320.png') })
  await page.getByLabel('Board options', { exact: true }).click()
  await expect(page.getByRole('button', { name: 'Rename board', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Clear board', exact: true })).toBeDisabled()
  const menu = await page.locator('.board-options > div').boundingBox()
  expect(menu!.x).toBeGreaterThanOrEqual(0)
  expect(menu!.x + menu!.width).toBeLessThanOrEqual(320)
  await page.getByRole('button', { name: 'Saved boards', exact: true }).click()
  await expect(page.getByRole('dialog', { name: 'Saved boards on this device' })).toBeVisible()
})
