import { reconciliationInterop } from './reconciliation'
import { connectorsInterop } from './connectors'
import { imagesInterop } from './images'
import { historyInterop } from './history'
import { selectionInterop } from './selection'
import { pressureInterop } from './pressure'
import { arrowsInterop } from './arrows'
import { textElementsInterop } from './text-elements'
import { expect, type Page } from '@playwright/test'
import { test as base } from './server-fixtures'
import { nativePeer } from './peers'
import { networkFault } from './network-fault'
import { nativeReconnect } from './native-reconnect'
import type { UpstreamFixture } from './y-webrtc-peer'

declare global { interface Window { upstream: UpstreamFixture } }

const test = base.extend<{ native: ReturnType<typeof nativePeer>; relay: boolean }>({
  relay: [false, { option: true }],
  native: [async ({ relay }, use) => {
    const peer = nativePeer(relay)
    try { await use(peer) } finally { await peer.close() }
  }, { timeout: 30_000 }],
})
const elements = (page: Page) => page.getByTestId('drawing-elements').locator(':scope > *')
const stroke = (id: string, count = 2) => ({ id, type: 'pen' as const, color: '#387c59', width: 3, points: Array.from({ length: count }, (_, i) => ({ x: 500 + i / count * 100, y: 280 + i / count * 80 })) })
async function draw(page: Page) {
  await page.mouse.move(350, 300); await page.mouse.down()
  await page.mouse.move(450, 360, { steps: 8 }); await page.mouse.up()
}
async function invite(page: Page) {
  await page.goto('/')
  await page.getByRole('button', { name: 'Share board', exact: true }).click()
  const value = await page.getByLabel('Board invite', { exact: true }).inputValue()
  await page.getByRole('button', { name: 'Close sharing' }).click()
  expect(value).toContain('#crdt=')
  return value
}

test('web creates; native exchanges CRDT drawings and previews, erases and rejoins', async ({ page, native }) => {
  const link = await invite(page)
  await draw(page)
  native.send({ type: 'join', invite: link })
  await expect.poll(() => native.state().elements.length, { timeout: 30_000 }).toBe(1)
  native.send({ type: 'preview', element: stroke('native') })
  await expect(page.getByTestId('remote-drafts').locator(':scope > *')).toHaveCount(1)
  native.send({ type: 'put', element: stroke('native') })
  native.send({ type: 'preview', element: null })
  await expect(elements(page)).toHaveCount(2)
  native.send({ type: 'remove', ids: ['native'] })
  await expect(elements(page)).toHaveCount(1)
  native.send({ type: 'leave' })
  await expect.poll(() => native.state().invite).toBe('')
  native.send({ type: 'join', invite: link })
  await expect.poll(() => native.state().elements.length, { timeout: 30_000 }).toBe(1)
  await page.keyboard.press('e'); await page.mouse.click(350, 300)
  await expect.poll(() => native.state().elements.length).toBe(0)
})

test('four mixed peers converge, continue after creator departure, and restore a reloaded peer', async ({ page, browser, native }, testInfo) => {
  // Large snapshots, validation and simultaneous updates share the native
  // executor. The default five-second assertion budget is too short on CI.
  const meshExpect = expect.configure({ timeout: 30_000 })
  const secondNative = nativePeer()
  const context = await browser.newContext()
  let fourth: Page | undefined
  try {
    native.send({ type: 'put', element: stroke('large', 12000) })
    native.send({ type: 'share', origin: 'http://127.0.0.1:5174' })
    await expect.poll(() => native.state().signaling, { timeout: 30_000 }).toBe(true)
    const link = native.state().invite
    await page.goto(link)
    await expect(elements(page)).toHaveCount(1, { timeout: 30_000 })
    secondNative.send({ type: 'join', invite: link })
    fourth = await context.newPage()
    await fourth.goto(link)
    // An open channel is not proof that its initial snapshot has been applied.
    await meshExpect.poll(() => [native, secondNative].map(peer => {
      const state = peer.state()
      return { connected: state.connected, ids: state.elements.map(element => element.id) }
    })).toEqual([{ connected: 3, ids: ['large'] }, { connected: 3, ids: ['large'] }])
    for (const peer of [page, fourth]) {
      await meshExpect(peer.getByTestId('connection-status')).toHaveText('3 peers connected')
      await meshExpect(elements(peer)).toHaveCount(1)
    }
    await Promise.all([draw(page), draw(fourth)])
    native.send({ type: 'put', element: stroke('creator-native') })
    secondNative.send({ type: 'put', element: stroke('second-native') })
    await meshExpect.poll(() => [native.state().elements.length, secondNative.state().elements.length]).toEqual([5, 5])
    await meshExpect.poll(() => secondNative.state().elements).toEqual(native.state().elements)
    await meshExpect(elements(page)).toHaveCount(5)
    await meshExpect(elements(fourth)).toHaveCount(5)
    await meshExpect.poll(() => elements(page).evaluateAll(nodes => nodes.map(node => node.outerHTML))).toEqual(await elements(fourth).evaluateAll(nodes => nodes.map(node => node.outerHTML)))
    native.send({ type: 'leave' })
    await meshExpect.poll(() => secondNative.state().connected).toBe(2)
    secondNative.send({ type: 'remove', ids: ['large'] })
    await meshExpect(elements(fourth)).toHaveCount(4)
    await page.reload()
    await expect(elements(page)).toHaveCount(4, { timeout: 30_000 })
    native.send({ type: 'join', invite: link })
    await expect.poll(() => native.state().elements.length, { timeout: 30_000 }).toBe(4)
    await meshExpect.poll(() => native.state().elements).toEqual(secondNative.state().elements)
    secondNative.send({ type: 'remove', ids: secondNative.state().elements.map(element => element.id) })
    await meshExpect(elements(page)).toHaveCount(0)
    await meshExpect(elements(fourth)).toHaveCount(0)
    await meshExpect.poll(() => native.state().elements.length).toBe(0)
  } catch (error) {
    // Capture before closing peers: cleanup changes connection counts and can
    // otherwise make a slow update look like a dropped peer in the screenshots.
    const nativeStates = [native, secondNative].map(peer => {
      try {
        const { elements, previews, ...state } = peer.state()
        return { ...state, elementIds: elements.map(element => element.id), previewIds: previews.map(element => element.id) }
      } catch (stateError) { return { error: String(stateError) } }
    })
    const browserStates = await Promise.allSettled([page, fourth].filter((peer): peer is Page => !!peer).map(peer => peer.evaluate(() => ({
      url: location.href,
      status: document.querySelector('[data-testid="connection-status"]')?.textContent,
      elements: document.querySelector('[data-testid="drawing-elements"]')?.childElementCount,
      error: document.querySelector('[role="alert"]')?.textContent,
    }))))
    await testInfo.attach('four-peer-state', { body: JSON.stringify({ nativeStates, browserStates }, null, 2), contentType: 'application/json' })
    throw error
  } finally { await secondNative.close(); await context.close() }
})

test('an open board keeps drawing through signaling loss and merges offline edits after reconnect', async ({ page, browser, native }, testInfo) => {
  const meshExpect = expect.configure({ timeout: 30_000 })
  const fault = await networkFault(page)
  const context = await browser.newContext()
  try {
    const link = await invite(page)
    const documentId = await fault.documentId()
    native.send({ type: 'join', invite: link })
    const healthy = await context.newPage()
    await healthy.goto(link)
    await meshExpect.poll(() => native.state().connected).toBe(2)
    await meshExpect.poll(fault.openChannels).toBe(2)
    await meshExpect(healthy.getByTestId('connection-status')).toHaveText('2 peers connected')

    await test.step('existing data channels work without signaling', async () => {
      await fault.pauseSignaling()
      await draw(page)
      await meshExpect.poll(() => native.state().elements.length).toBe(1)
      await meshExpect(elements(healthy)).toHaveCount(1)
      native.send({ type: 'put', element: stroke('seed') })
      await meshExpect(elements(page)).toHaveCount(2)
      await meshExpect(elements(healthy)).toHaveCount(2)
      expect(await fault.openChannels()).toBe(2)
    })

    // Repeat to catch recovery that only works for the first disconnection.
    for (let round = 1; round <= 2; round++) {
      await test.step(`partition and automatically recover the same board (${round})`, async () => {
        await fault.pauseSignaling()
        // Browser offline emulation alone does not reliably cut WebRTC. Close
        // the real channels as well, without leaving or replacing the Y.Doc.
        await fault.closeChannels()
        await meshExpect.poll(fault.openChannels).toBe(0)
        await meshExpect.poll(() => native.state().connected).toBe(1)
        await meshExpect(healthy.getByTestId('connection-status')).toHaveText('1 peer connected')
        const before = native.state().elements.length
        const removed = round === 1 ? 'seed' : 'online-1'
        native.send({ type: 'remove', ids: [removed] })
        native.send({ type: 'put', element: stroke(`online-${round}`) })
        await meshExpect.poll(() => native.state().elements.some(element => element.id === `online-${round}`)).toBe(true)
        await draw(healthy)
        await meshExpect.poll(() => native.state().elements.length).toBe(before + 1)
        // The isolated document retains its old state and accepts a local edit.
        await expect(elements(page)).toHaveCount(before)
        await draw(page)
        await expect(elements(page)).toHaveCount(before + 1)
        expect(native.state().elements.length).toBe(before + 1)

        fault.resumeSignaling()
        // No reload, rejoin, Retry click, or new provider: use normal recovery.
        await meshExpect.poll(fault.openChannels).toBe(2)
        await meshExpect.poll(() => native.state().connected).toBe(2)
        await meshExpect.poll(() => native.state().elements.length).toBe(before + 2)
        expect(native.state().elements.some(element => element.id === removed)).toBe(false)
        for (const peer of [page, healthy]) await meshExpect(elements(peer)).toHaveCount(before + 2)
        await meshExpect.poll(() => elements(page).evaluateAll(nodes => nodes.map(node => node.outerHTML)))
          .toEqual(await elements(healthy).evaluateAll(nodes => nodes.map(node => node.outerHTML)))
        expect(await fault.documentId()).toBe(documentId)
        expect(page.url()).toBe(link)
      })
    }
  } catch (error) {
    await testInfo.attach('reconnect-signaling-events', { body: JSON.stringify(fault.events(), null, 2), contentType: 'application/json' })
    throw error
  } finally { fault.resumeSignaling(); await context.close() }
})

test('native desktop recovers offline edits without leaving the board', async ({ page, native }, testInfo) => {
  const healthy = nativePeer()
  try { await nativeReconnect(page, native, healthy, testInfo) } finally { await healthy.close() }
})

const relayTest = test.extend({ relay: true })
relayTest('CRDT updates use real TURN when direct candidates are disabled', async ({ page, context, native }) => {
  await context.route('**/api/rtc-config', async route => {
    const response = await route.fetch()
    await route.fulfill({ response, json: { ...await response.json(), iceTransportPolicy: 'relay' } })
  })
  const link = await invite(page)
  native.send({ type: 'join', invite: link })
  await expect.poll(() => native.state().connected, { timeout: 30_000 }).toBe(1)
  await expect.poll(() => native.state().relayed).toBe(1)
  await expect(page.getByTestId('connection-route')).toContainText('VIA RELAY')
  await draw(page)
  await expect.poll(() => native.state().elements.length).toBe(1)
  native.send({ type: 'put', element: stroke('relay') })
  await expect(elements(page)).toHaveCount(2)
})

test('legacy links are refused by the default CRDT app', async ({ page }) => {
  const id = '12345678-1234-4234-8234-123456789abc'
  await page.goto(`/#room=${id}`)
  await expect(page.getByRole('alert')).toContainText('another protocol')
  await page.goto(`/#room=${id}`)
  await expect(page.getByRole('alert')).toContainText('another protocol')
})

for (const creator of ['web', 'desktop']) test(`plaintext upstream peers cannot read a board (${creator} creates)`, async ({ page, browser, native }) => {
  let link: string
  if (creator === 'web') { link = await invite(page); await draw(page) }
  else {
    native.send({ type: 'share', origin: 'http://127.0.0.1:5174' })
    await expect.poll(() => native.state(true).invite).not.toBe('')
    native.send({ type: 'put', element: stroke('private-seed') })
    link = native.state(true).invite
  }
  const room = new URLSearchParams(new URL(link).hash.slice(1)).get('crdt')!
  const context = await browser.newContext()
  try {
    const outsider = await context.newPage()
    await outsider.goto(new URL(`/interop/y-webrtc.html?room=${room}`, link).href)
    await outsider.waitForFunction(() => !!window.upstream)
    if (creator === 'web') await expect(page.getByRole('alert')).toContainText('authenticate')
    else await expect.poll(() => native.state(true).error).toMatch(/could not authenticate|could not connect/)
    expect(await outsider.evaluate(() => window.upstream.elements())).toEqual([])
    if (creator === 'web') await expect(elements(page)).toHaveCount(1)
    else {
      expect(native.state(true).elements.map(element => element.id)).toEqual(['private-seed'])
      expect(native.state(true).connected).toBe(0)
    }
  } finally { await context.close() }
})

test('wrong-key browser and native peers cannot read or modify a board', async ({ page, browser, native }) => {
  const link = await invite(page); await draw(page)
  const wrong = new URL(link), params = new URLSearchParams(wrong.hash.slice(1))
  params.set('key', 'A'.repeat(43)); wrong.hash = params.toString()
  const context = await browser.newContext()
  try {
    const outsider = await context.newPage(); await outsider.goto(wrong.href)
    await expect(outsider.getByRole('alert')).toContainText('authenticate')
    await expect(elements(outsider)).toHaveCount(0)
    await draw(outsider)
    await expect(elements(page)).toHaveCount(1)
    await context.close()
    native.send({ type: 'join', invite: wrong.href })
    await expect.poll(() => native.state(true).error).not.toBeNull()
    expect(native.state(true).elements).toHaveLength(0)
    expect(native.state(true).connected).toBe(0)
  } finally { await context.close() }
})

test('text and sticky notes synchronize edits and late joins across web and native', async ({ page, native, browser }) => {
  await textElementsInterop(page, native, browser)
})

test('arrows synchronize native edits, reloads and erasing', async ({ page, native }) => {
  await arrowsInterop(page, native)
})

test('pressure samples synchronize native edits and reloads', async ({ page, native }) => {
  await pressureInterop(page, native)
})

test('selection moves preserve remote edits and skip deleted objects', async ({ page, native }) => {
  await selectionInterop(page, native)
})

test('undo and redo preserve remote objects across encrypted peers', async ({ page, native }) => {
  await historyInterop(page, native)
})

test('embedded images survive encrypted sync, movement, history and reload', async ({ page, native }) => {
  await imagesInterop(page, native)
})

test('periodic reconciliation repairs missed inserts and deletes on an open channel', async ({ page, native }) => {
  await reconciliationInterop(page, native)
})

test('attached connectors follow remote moves, deletion, undo and reload', async ({ page, native }) => {
  await connectorsInterop(page, native)
})


test('encrypted presence crosses native and web without CRDT history and clears on disconnect', async ({page,native}) => {
  const link = await invite(page)
  native.send({type:'join',invite:link})
  await expect.poll(() => native.state().connected, {timeout:30000}).toBe(1)
  await page.getByRole('button', {name:'Participants',exact:true}).click()
  await page.getByLabel('Your name for this session').fill('Web presence 🌈')
  await page.getByRole('button', {name:'Use name',exact:true}).click()
  await page.getByRole('button', {name:'Close participants'}).click()
  const bounds = await page.getByRole('img', {name:'Drawing canvas'}).boundingBox()
  const expected = {x:600 - bounds!.x,y:400 - bounds!.y}
  await page.mouse.move(600,400)
  await expect.poll(() => native.state().participants?.map(p => p.name)).toEqual(['Web presence 🌈'])
  await expect.poll(() => native.state().participants?.[0].cursor).toEqual(expected)
  native.send({type:'set-name',name:'Native presence 🌿'})
  native.send({type:'cursor',point:{x:140,y:160}})
  await expect(page.getByTestId('remote-cursors')).toContainText('Native presence 🌿')
  native.send({type:'cursor',point:null})
  await expect(page.getByTestId('remote-cursors').locator(':scope > *')).toHaveCount(0)
  native.send({type:'preview',element:stroke('native-presence')})
  await expect(page.getByTestId('remote-cursors')).toContainText('Native presence 🌿')
  await expect(elements(page)).toHaveCount(0)
  expect(native.state().elements).toHaveLength(0)
  native.send({type:'preview',element:null})
  await expect(page.getByTestId('remote-cursors').locator(':scope > *')).toHaveCount(0)
  native.send({type:'leave'})
  await expect(page.getByTestId('connection-status')).toContainText('Waiting for a peer')
  await page.getByRole('button', {name:'Participants',exact:true}).click()
  await expect(page.getByRole('list', {name:'Connected participants'}).locator('li')).toHaveCount(0)
})
