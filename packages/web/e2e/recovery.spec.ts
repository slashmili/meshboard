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
  await expect.poll(() => savedCount(page)).toBe(0)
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

test('serializes saved-board writes across tabs and deletion defeats queued autosaves', async ({page, context}) => {
  await page.goto('/'); await draw(page)
  await page.getByRole('button', {name:'Saved boards',exact:true}).click()
  await page.getByRole('button', {name:'Remember this board on this device',exact:true}).click()
  await expect(page.getByRole('button', {name:'Saved · save again',exact:true})).toBeVisible()
  await page.getByRole('button', {name:'Keep drawing',exact:true}).click()
  const invite = page.url()
  const peer = await context.newPage()
  try {
    await peer.goto(invite); await expect(objects(peer)).toHaveCount(1, {timeout:25000})
    await peer.getByRole('button', {name:'Saved boards',exact:true}).click()
    await peer.getByRole('button', {name:'Remember this board on this device',exact:true}).click()
    await expect(peer.getByRole('button', {name:'Saved · save again',exact:true})).toBeVisible()
    await peer.getByRole('button', {name:'Keep drawing',exact:true}).click()
    const record = await page.evaluate(() => {
      const id = Object.keys(localStorage).find(key => key.startsWith('meshboard.recovery.v1.'))!
      return {id, before:localStorage.getItem(id)}
    })
    // Hold the real origin-scoped lock from one tab, forcing both application saves to queue.
    await page.evaluate(id => {
      const state = window as unknown as {releaseRecoveryLock?: () => void; recoveryLockHeld?: boolean}
      void navigator.locks.request(id, async () => {
        state.recoveryLockHeld = true
        await new Promise<void>(resolve => { state.releaseRecoveryLock = resolve })
      })
    }, record.id)
    await expect.poll(() => page.evaluate(() => (window as unknown as {recoveryLockHeld?:boolean}).recoveryLockHeld)).toBe(true)
    await Promise.all([draw(page, 600), draw(peer, 850)])
    await expect(objects(page)).toHaveCount(3); await expect(objects(peer)).toHaveCount(3)
    expect(await page.evaluate(id => localStorage.getItem(id), record.id)).toBe(record.before)
    await page.evaluate(() => (window as unknown as {releaseRecoveryLock:()=>void}).releaseRecoveryLock())
    await expect.poll(() => page.evaluate(id => localStorage.getItem(id), record.id)).not.toBe(record.before)
    await peer.getByRole('button', {name:'Saved boards',exact:true}).click()
    await page.evaluate(id => {
      const state = window as unknown as {releaseRecoveryLock?: () => void; recoveryLockHeld?: boolean}
      state.recoveryLockHeld = false
      void navigator.locks.request(id, async () => {
        state.recoveryLockHeld = true
        await new Promise<void>(resolve => { state.releaseRecoveryLock = resolve })
      })
    }, record.id)
    await expect.poll(() => page.evaluate(() => (window as unknown as {recoveryLockHeld?:boolean}).recoveryLockHeld)).toBe(true)
    await peer.getByRole('button', {name:'Delete saved copy',exact:true}).click()
    await expect.poll(() => page.evaluate(async () => (await navigator.locks.query()).pending?.length ?? 0)).toBeGreaterThan(0)
    // Queue an autosave behind deletion while it is still waiting for the lock.
    await draw(page, 1050)
    await expect(objects(page)).toHaveCount(4)
    await page.evaluate(() => (window as unknown as {releaseRecoveryLock:()=>void}).releaseRecoveryLock())
    await expect.poll(() => savedCount(page)).toBe(0)
    await draw(page, 1200)
    await expect(objects(page)).toHaveCount(5)
    await expect.poll(() => savedCount(page)).toBe(0)
    await peer.getByRole('button', {name:'Keep drawing',exact:true}).click()
    await expect(objects(peer)).toHaveCount(5)
  } finally { await peer.close() }
})

test('disables recovery when safe cross-tab locking is unavailable', async ({page}) => {
  await page.addInitScript(() => Object.defineProperty(navigator, 'locks', {value:undefined}))
  await page.goto('/'); await draw(page)
  await page.getByRole('button', {name:'Saved boards',exact:true}).click()
  await expect(page.getByRole('alert')).toContainText('Safe local recovery is unavailable')
  await expect(page.getByRole('button', {name:'Remember this board on this device',exact:true})).toBeDisabled()
  await expect.poll(() => savedCount(page)).toBe(0)
  await page.getByRole('button', {name:'Keep drawing',exact:true}).click()
  await expect(objects(page)).toHaveCount(1)
})

test('resume uses the latest checkpoint and refuses a record deleted while waiting', async ({page, context}) => {
  await page.goto('/'); await draw(page)
  await page.getByRole('button', {name:'Saved boards',exact:true}).click()
  await page.getByRole('button', {name:'Remember this board on this device',exact:true}).click()
  await expect(page.getByRole('button', {name:'Saved · save again',exact:true})).toBeVisible()
  await page.getByRole('button', {name:'Keep drawing',exact:true}).click()
  const invite = page.url()
  const peer = await context.newPage()
  try {
    await peer.goto(invite); await expect(objects(peer)).toHaveCount(1, {timeout:25000})
    // The second tab lists a saved row while its live board changes independently.
    await peer.getByRole('button', {name:'Saved boards',exact:true}).click()
    await page.getByRole('button', {name:'Rename board',exact:true}).click()
    await page.getByRole('textbox', {name:'Board name',exact:true}).fill('Latest Saved Checkpoint')
    await page.getByRole('button', {name:'Save name',exact:true}).click()
    await draw(page, 650)
    await expect(peer.locator('.recovery-name')).toHaveText('Latest Saved Checkpoint')
    await peer.getByRole('button', {name:'Resume',exact:true}).click()
    await expect(objects(peer)).toHaveCount(2)
    await expect(peer.getByRole('button', {name:'Rename board',exact:true})).toHaveAttribute('title', 'Latest Saved Checkpoint')
    await peer.getByRole('button', {name:'Saved boards',exact:true}).click()
    await page.getByRole('button', {name:'Saved boards',exact:true}).click()
    const id = await page.evaluate(() => Object.keys(localStorage).find(key => key.startsWith('meshboard.recovery.v1.'))!)
    await page.evaluate(id => {
      const state = window as unknown as {releaseRecoveryLock?:()=>void; recoveryLockHeld?:boolean}
      void navigator.locks.request(id, async () => {
        state.recoveryLockHeld = true
        await new Promise<void>(resolve => { state.releaseRecoveryLock = resolve })
      })
    }, id)
    await expect.poll(() => page.evaluate(() => (window as unknown as {recoveryLockHeld?:boolean}).recoveryLockHeld)).toBe(true)
    await page.getByRole('button', {name:'Delete saved copy',exact:true}).click()
    await expect.poll(() => page.evaluate(async () => (await navigator.locks.query()).pending?.length ?? 0)).toBeGreaterThan(0)
    await peer.getByRole('button', {name:'Resume',exact:true}).click()
    await page.evaluate(() => (window as unknown as {releaseRecoveryLock:()=>void}).releaseRecoveryLock())
    await expect(peer.getByRole('alert')).toContainText('deleted or is damaged')
    await expect(peer.getByRole('button', {name:'Resume',exact:true})).toHaveCount(0)
    await peer.getByRole('button', {name:'Keep drawing',exact:true}).click()
    await expect(objects(peer)).toHaveCount(2)
  } finally { await peer.close() }
})

test('session names survive first sharing and same-room resume but reset across saved rooms', async ({page}) => {
  async function nameParticipant(name: string) {
    await page.getByRole('button', {name:'Participants',exact:true}).click()
    await page.getByLabel('Your name for this session').fill(name)
    await page.getByRole('button', {name:'Use name',exact:true}).click()
    await page.getByRole('button', {name:'Close participants'}).click()
  }
  async function expectParticipant(value: string | RegExp) {
    await page.getByRole('button', {name:'Participants',exact:true}).click()
    await expect(page.getByLabel('Your name for this session')).toHaveValue(value)
    await page.getByRole('button', {name:'Close participants'}).click()
  }
  async function nameBoard(name: string) {
    await page.getByRole('button', {name:'Rename board',exact:true}).click()
    await page.getByRole('textbox', {name:'Board name',exact:true}).fill(name)
    await page.getByRole('button', {name:'Save name',exact:true}).click()
  }
  async function remember() {
    await page.getByRole('button', {name:'Saved boards',exact:true}).click()
    await page.getByRole('button', {name:'Remember this board on this device',exact:true}).click()
    await page.getByRole('button', {name:'Keep drawing',exact:true}).click()
  }
  async function resumeA() {
    await page.getByRole('button', {name:'Saved boards',exact:true}).click()
    await page.locator('.recovery-entry').filter({hasText:'Saved room A'}).getByRole('button', {name:'Resume',exact:true}).click()
  }
  await page.goto('/')
  await nameBoard('Saved room A')
  await nameParticipant('Local sketch artist')
  await remember()
  const inviteA = page.url()
  await expectParticipant('Local sketch artist')
  await resumeA()
  await expectParticipant('Local sketch artist')
  await page.goto('/')
  await nameBoard('Saved room B')
  await remember()
  expect(page.url()).not.toBe(inviteA)
  await nameParticipant('Only room B')
  await resumeA()
  await expect(page).toHaveURL(inviteA)
  await expectParticipant(/^Guest [0-9A-F]{4}$/)
})
