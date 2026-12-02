import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { expect, test } from '../e2e/server-fixtures'
import { nativePeer } from './peers'

const stroke = (id: string, x: number) => ({id,type:'pen',color:'#387c59',width:3,points:[{x,y:300},{x:x+80,y:350}]})

test('native recovery restarts into the original encrypted session and merges edits made while absent', async ({page, appOrigin}) => {
  const directory = await mkdtemp(join(tmpdir(), 'meshboard-native-recovery-'))
  let native = nativePeer(false, directory)
  const objects = page.getByTestId('drawing-elements').locator(':scope > *')
  try {
    native.send({type:'put',element:stroke('native-before-restart',350)})
    native.send({type:'remember',origin:appOrigin})
    await expect.poll(() => native.state().recovery?.enabled, {timeout:30000}).toBe(true)
    const invite = native.state().invite
    const id = native.state().recovery!.entries[0].id
    await page.goto(invite)
    await expect(objects).toHaveCount(1, {timeout:30000})
    await expect.poll(() => native.state().connected).toBe(1)
    await native.close()
    await page.getByRole('img', {name:'Drawing canvas'}).waitFor()
    await page.mouse.move(650,300); await page.mouse.down(); await page.mouse.move(730,350,{steps:5}); await page.mouse.up()
    await expect(objects).toHaveCount(2)
    const canvas = await page.getByRole('img', {name:'Drawing canvas'}).boundingBox()
    await page.keyboard.press('e'); await page.mouse.click(canvas!.x + 350, canvas!.y + 300)
    await expect(objects).toHaveCount(1)
    native = nativePeer(false, directory)
    expect(native.state().elements).toHaveLength(0)
    native.send({type:'refresh-recovery'})
    await expect.poll(() => native.state().recovery?.entries.length).toBe(1)
    expect(native.state().recovery?.enabled).toBe(false)
    native.send({type:'resume-recovery',id})
    await expect.poll(() => native.state().connected, {timeout:30000}).toBe(1)
    await expect.poll(() => native.state().elements.length, {timeout:30000}).toBe(1)
    expect(native.state().invite).toBe(invite)
    expect(native.state().elements.some(element => element.id === 'native-before-restart')).toBe(false)
    native.send({type:'put',element:stroke('native-after-restart',900)})
    await expect(objects).toHaveCount(2)
    native.send({type:'delete-recovery',id})
    await expect.poll(() => native.state().recovery?.enabled).toBe(false)
    await expect.poll(() => native.state().recovery?.entries.length).toBe(0)
    native.send({type:'put',element:stroke('still-drawing',1050)})
    await expect(objects).toHaveCount(3)
    expect(native.state().recovery?.entries).toHaveLength(0)
  } finally { await native.close(); await rm(directory,{recursive:true,force:true}) }
})
