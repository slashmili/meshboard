import { expect, test, type Page } from './server-fixtures'

const objects = (page: Page) => page.getByTestId('drawing-elements').locator(':scope > *')
async function draw(page: Page, x = 350) {
  await expect(page.getByRole('img', {name:'Drawing canvas'})).toBeVisible()
  await page.mouse.move(x, 300); await page.mouse.down()
  await page.mouse.move(x + 80, 350, {steps: 5}); await page.mouse.up()
}
const savedCount = (page: Page) => page.evaluate(() => Object.keys(localStorage).filter(k => k.startsWith('meshboard.recovery.v1.')).length)

test('recovery is opt-in, survives restart, resumes and deletes without changing the active board', async ({page}) => {
  await page.goto('/'); await draw(page)
  await expect(objects(page)).toHaveCount(1)
  expect(await savedCount(page)).toBe(0)
  await page.getByRole('button', {name:'Saved boards',exact:true}).click()
  await page.getByRole('button', {name:'Remember this board on this device',exact:true}).click()
  await expect.poll(() => savedCount(page)).toBe(1)
  const invite = page.url()
  await page.getByRole('button', {name:'Keep drawing',exact:true}).click()
  await draw(page, 650)
  await page.reload()
  // Remembering never silently resumes a record simply by opening an invite.
  await expect(objects(page)).toHaveCount(0)
  await page.getByRole('button', {name:'Saved boards',exact:true}).click()
  await page.getByRole('button', {name:'Resume',exact:true}).click()
  await expect(objects(page)).toHaveCount(2)
  expect(page.url()).toBe(invite)
  await page.getByRole('button', {name:'Saved boards',exact:true}).click()
  await page.getByRole('button', {name:'Delete saved copy',exact:true}).click()
  expect(await savedCount(page)).toBe(0)
  await page.getByRole('button', {name:'Keep drawing',exact:true}).click()
  await expect(objects(page)).toHaveCount(2)
  await draw(page, 850)
  await page.reload()
  expect(await savedCount(page)).toBe(0)
})

test('remembered board reconnects with concurrent peer edits after restart', async ({page,browser}) => {
  await page.goto('/'); await draw(page)
  await expect(objects(page)).toHaveCount(1)
  await page.getByRole('button', {name:'Saved boards',exact:true}).click()
  await page.getByRole('button', {name:'Remember this board on this device',exact:true}).click()
  const invite = page.url()
  await page.getByRole('button', {name:'Keep drawing',exact:true}).click()
  const context = await browser.newContext(), peer = await context.newPage()
  try {
    await peer.goto(invite)
    await expect(objects(peer)).toHaveCount(1, {timeout:25000})
    await expect(page.getByTestId('connection-status')).toContainText('1 peer')
    await page.goto('/')
    await draw(peer, 650)
    await page.getByRole('button', {name:'Saved boards',exact:true}).click()
    await page.getByRole('button', {name:'Resume',exact:true}).click()
    await expect(objects(page)).toHaveCount(2, {timeout:25000})
    await draw(page, 850)
    await expect(objects(peer)).toHaveCount(3)
    expect(await savedCount(peer)).toBe(0)
  } finally { await context.close() }
})

test('storage failures and damaged saved copies leave the active board intact', async ({page}) => {
  await page.goto('/')
  await draw(page)
  await expect(objects(page)).toHaveCount(1)
  await page.evaluate(() => {
    localStorage.setItem('meshboard.recovery.v1.broken', '{')
    Storage.prototype.setItem = () => { throw new DOMException('Quota exceeded', 'QuotaExceededError') }
  })
  await page.getByRole('button', {name:'Saved boards',exact:true}).click()
  await expect(page.getByText('Damaged saved board',{exact:true})).toBeVisible()
  await expect(page.getByRole('button', {name:'Resume',exact:true})).toHaveCount(0)
  await page.getByRole('button', {name:'Remember this board on this device',exact:true}).click()
  await expect(page.getByRole('alert')).toContainText('Could not remember')
  await page.getByRole('button', {name:'Delete saved copy',exact:true}).click()
  await page.getByRole('button', {name:'Keep drawing',exact:true}).click()
  await expect(objects(page)).toHaveCount(1)
  expect(await savedCount(page)).toBe(0)
})
