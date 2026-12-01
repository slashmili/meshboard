import {expect,type Page} from '@playwright/test'
import type {nativePeer} from './peers'
/** Inject a missed application notification before encryption, leaving counters intact. */
export async function reconciliationInterop(page:Page,native:Pick<ReturnType<typeof nativePeer>,'send'|'state'>) {
  await page.route('**/src/sync/YWebrtcSession.ts',async route=>{
    const response=await route.fetch(), body=await response.text()
    // Install after the real public lifecycle method, not at an incidental
    // line in its transpiled body. Only this intercepted test response gets
    // the hook; production code exposes neither the provider nor a fault API.
    const hook=`
    const startBeforeReconciliationTest = YWebrtcSession.prototype.start;
    YWebrtcSession.prototype.start = async function (...args) {
      const result = await startBeforeReconciliationTest.apply(this, args);
      const provider = this.provider;
      const room = provider?.room;
      if (!room || typeof room._docUpdateHandler !== 'function') {
        throw new Error('Reconciliation test requires a started provider update listener');
      }
      window.meshboardMissedUpdate = (remove) => {
        const handler = room._docUpdateHandler;
        let updates = 0;
        const observe = () => { updates++; };
        provider.doc.on('update', observe);
        provider.doc.off('update', handler);
        try {
          const map = provider.doc.getMap('elements');
          if (remove) map.delete('missed');
          else map.set('missed',{id:'missed',type:'pen',color:'#123456',width:3,points:[{x:500,y:300}]});
        } finally {
          provider.doc.on('update', handler);
          provider.doc.off('update', observe);
        }
        return updates;
      };
      return result;
    };`
    await route.fulfill({response,body:body+hook})
  })
  await page.goto('/')
  await page.getByRole('button',{name:'Share board',exact:true}).click()
  const invite=await page.getByLabel('Board invite',{exact:true}).inputValue()
  await page.getByRole('button',{name:'Close sharing'}).click()
  native.send({type:'join',invite})
  await expect.poll(()=>native.state().connected,{timeout:30000}).toBe(1)
  await expect(page.getByTestId('connection-status')).toHaveText('1 peer connected')
  // Wait for the native's initial state-vector request/reply to complete.
  native.send({type:'put',element:{id:'seed',type:'pen',color:'#123456',width:3,points:[{x:100,y:100}]}})
  await expect(page.getByTestId('drawing-elements').locator(':scope > *')).toHaveCount(1)
  expect(await page.evaluate(()=> (window as unknown as {meshboardMissedUpdate(remove:boolean):number}).meshboardMissedUpdate(false))).toBe(1)
  await expect(page.getByTestId('drawing-elements').locator(':scope > *')).toHaveCount(2)
  await expect.poll(()=>native.state().elements.map(e=>e.id),{timeout:25000}).toEqual(['missed','seed'])
  expect(await page.evaluate(()=> (window as unknown as {meshboardMissedUpdate(remove:boolean):number}).meshboardMissedUpdate(true))).toBe(1)
  await expect.poll(()=>native.state().elements.map(e=>e.id),{timeout:25000}).toEqual(['seed'])
  expect(native.state().connected).toBe(1)
  await expect(page.getByTestId('connection-status')).toHaveText('1 peer connected')
}
