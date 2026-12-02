import { expect, test, type Page } from './server-fixtures'

const objects = (page: Page) => page.getByTestId('drawing-elements').locator(':scope > *')
async function draw(page: Page, x: number) {
  await expect(page.getByRole('img', {name:'Drawing canvas'})).toBeVisible()
  await page.mouse.move(x,300); await page.mouse.down()
  await page.mouse.move(x+80,350,{steps:5}); await page.mouse.up()
}
async function remember(page: Page) {
  await page.getByRole('button', {name:'Saved boards',exact:true}).click()
  await page.getByRole('button', {name:'Remember this board on this device',exact:true}).click()
  const invite = page.url()
  await page.getByRole('button', {name:'Keep drawing',exact:true}).click()
  return invite
}
async function rename(page: Page, name: string) {
  await page.getByRole('button', {name:'Participants',exact:true}).click()
  await page.getByLabel('Your name for this session').fill(name)
  await page.getByRole('button', {name:'Use name',exact:true}).click()
  await page.getByRole('button', {name:'Close participants'}).click()
}

test('resuming a different remembered board replaces old presence and keeps encrypted sessions separate', async ({page,browser}) => {
  const groveContext = await browser.newContext(), orbitContext = await browser.newContext()
  try {
    await page.goto('/'); await draw(page,350)
    const groveInvite = await remember(page)
    const grove = await groveContext.newPage(); await grove.goto(groveInvite)
    await expect(objects(grove)).toHaveCount(1,{timeout:25000})
    await rename(grove,'Grove Presence Marker')

    await page.goto('/'); await draw(page,650)
    const orbitInvite = await remember(page)
    const orbit = await orbitContext.newPage(); await orbit.goto(orbitInvite)
    await expect(objects(orbit)).toHaveCount(1,{timeout:25000})
    await rename(orbit,'Orbit Presence Marker')
    await orbit.mouse.move(700,400)
    await expect(page.getByTestId('remote-cursors')).toContainText('Orbit Presence Marker')
    await orbit.mouse.down(); await orbit.mouse.move(780,450,{steps:5})
    await expect(page.getByTestId('remote-drafts').locator(':scope > *')).toHaveCount(1)

    await page.getByRole('button', {name:'Saved boards',exact:true}).click()
    // The active Orbit checkpoint is newest; Grove was saved before it.
    await page.getByRole('button', {name:'Resume',exact:true}).nth(1).click()
    await expect(page).toHaveURL(groveInvite)
    await expect(objects(page)).toHaveCount(1,{timeout:25000})
    await expect(page.getByTestId('remote-drafts').locator(':scope > *')).toHaveCount(0)
    await expect(page.getByTestId('remote-cursors')).not.toContainText('Orbit Presence Marker')
    await page.getByRole('button', {name:'Participants',exact:true}).click()
    await expect(page.getByRole('list', {name:'Connected participants'})).toHaveText('Grove Presence Marker',{timeout:25000})
    await page.getByRole('button', {name:'Close participants'}).click()

    await orbit.mouse.move(800,460); await orbit.mouse.up()
    await expect(objects(orbit)).toHaveCount(2)
    await draw(grove,900)
    await expect(objects(page)).toHaveCount(2)
    await expect(page.getByTestId('remote-drafts').locator(':scope > *')).toHaveCount(0)
    await expect(page.getByTestId('remote-cursors')).not.toContainText('Orbit Presence Marker')
    const checkpoints = await page.evaluate(() => Object.keys(localStorage)
      .filter(key => key.startsWith('meshboard.recovery.v1.'))
      .map(key => atob(JSON.parse(localStorage.getItem(key)!).state)).join(''))
    expect(checkpoints).not.toContain('Grove Presence Marker')
    expect(checkpoints).not.toContain('Orbit Presence Marker')
  } finally { await groveContext.close(); await orbitContext.close() }
})
