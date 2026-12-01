import { expect, test } from './server-fixtures'

// Both scenarios must keep the production cap, without spending each other's
// loopback-client budget when the complete parallel browser suite runs quickly.
for (const scenario of ['first', 'second']) {
  test(`${scenario} browser scenario has an independent configuration budget`, async ({ request }) => {
    for (let i = 0; i < 30; i++) {
      expect((await request.get('/api/rtc-config')).status(), `configuration request ${i + 1}`).toBe(200)
    }
    const limited = await request.get('/api/rtc-config')
    expect(limited.status()).toBe(429)
    expect(limited.headers()['retry-after']).toBe('60')
    expect((await request.get('/health')).status()).toBe(200)
  })
}
