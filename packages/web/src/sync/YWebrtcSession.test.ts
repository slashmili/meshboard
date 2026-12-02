import { EventEmitter } from 'node:events'
import { afterEach, expect, it, vi } from 'vitest'
import { CrdtDocument } from './CrdtDocument'
import { MAX_Y_MESSAGE, YMessageReceiver } from './YTransport'
import { YWebrtcSession } from './YWebrtcSession'
import { SECURE_CHANNEL, SecureChannel } from './SecureChannel'
import { newSessionKey } from './FrameCipher'
import * as encoding from 'lib0/encoding'

const room = '12345678-1234-4234-8234-123456789abc', alice = '12345678-1234-4234-8234-123456789abd', bob = '12345678-1234-4234-8234-123456789abe'
const sdp = (byte: string) => `a=fingerprint:sha-256 ${Array(32).fill(byte).join(':')}\r\nm=application 9 UDP/DTLS/SCTP webrtc-datachannel\r\n`
class Peer extends EventEmitter {
  connected = false; destroyed = false
  _channel = { label: SECURE_CHANNEL, bufferedAmount: 0 }
  _pc = { localDescription: { sdp: sdp('11') }, remoteDescription: { sdp: sdp('22') } }
  send = vi.fn((_bytes: Uint8Array) => {})
  destroy = vi.fn(() => { this.destroyed = true; this.emit('close') })
}
const cleanups: (() => void)[] = []
afterEach(() => { for (const cleanup of cleanups.splice(0)) cleanup() })
function setup() {
  const document = new CrdtDocument(), key = newSessionKey(), peer = new Peer(), send = peer.send
  const remote = new SecureChannel(key, room, bob, alice, sdp('22'), sdp('11'))
  const received = vi.fn(), presence = vi.fn(), status = vi.fn()
  peer.on('data', received)
  const states = new Map<number, unknown>()
  const local = vi.fn()
  const conn = { peer, remotePeerId: bob, connected: false, closed: false }
  const session = new YWebrtcSession(room, key, document, status, () => {}, presence)
  const internal = session as unknown as { provider: unknown; attachPeers(): void; flush(): void; showAwareness(): void }
  internal.provider = { room: { peerId: alice, webrtcConns: new Map([[bob, conn]]) }, signalingConns: [], disconnect() {}, destroy() {}, awareness: { meta: new Map(), destroy() {}, getStates: () => states, setLocalState: local } }
  internal.attachPeers()
  cleanups.push(() => { session.dispose(); document.ydoc.destroy(); remote.close() })
  async function connect() {
    peer.connected = true; conn.connected = true; peer.emit('connect')
    const proof = await remote.receive(send.mock.calls[0][0])
    peer.emit('data', remote.hello)
    await vi.waitFor(() => expect(send).toHaveBeenCalledTimes(2))
    await remote.receive(send.mock.calls[1][0])
    peer.emit('data', proof.response!)
    await vi.waitFor(() => expect(status).toHaveBeenLastCalledWith(expect.objectContaining({ connected: 1 })))
  }
  return { peer, send, remote, connect, internal, states, presence, session, local, received, document }
}
it('queues drawing until authentication, then encrypts every fragment in order', async () => {
  const { peer, send, remote, connect } = setup()
  const large = new Uint8Array(50000).fill(42); large[0] = 0
  peer.send(large); peer.send(new Uint8Array([3]))
  expect(send).not.toHaveBeenCalled()
  await connect()
  await vi.waitFor(() => expect(send).toHaveBeenCalledTimes(7))
  const receiver = new YMessageReceiver(), messages: Uint8Array[] = []
  for (const [frame] of send.mock.calls.slice(2)) {
    const clear = (await remote.receive(frame)).data!
    const message = receiver.accept(clear); if (message) messages.push(message)
  }
  expect(messages).toEqual([large, new Uint8Array([3])])
})
it('bounds pending traffic before authentication', () => {
  const { peer, send } = setup()
  for (let i = 0; i < 5; i++) peer.send(new Uint8Array(MAX_Y_MESSAGE))
  expect(peer.destroy).toHaveBeenCalledTimes(1); expect(send).not.toHaveBeenCalled()
})
it('rejects plaintext without passing it to upstream Yjs listeners', async () => {
  const { peer, connect } = setup()
  await connect(); peer.emit('data', new Uint8Array([0, 0, 1, 0]))
  await vi.waitFor(() => expect(peer.destroy).toHaveBeenCalled())
})
it('bounds incoming records while connection readiness is pending', () => {
  const { peer } = setup()
  for (let i = 0; i < 513; i++) peer.emit('data', new Uint8Array(36))
  expect(peer.destroy).toHaveBeenCalledTimes(1)
})

function presenceMessage(value: unknown) {
  const update = encoding.createEncoder()
  encoding.writeVarUint(update, 1); encoding.writeVarUint(update, 42); encoding.writeVarUint(update, 1)
  encoding.writeVarString(update, JSON.stringify({meshboard:value}))
  const message = encoding.createEncoder(); encoding.writeVarUint(message, 1)
  encoding.writeVarUint8Array(message, encoding.toUint8Array(update))
  return encoding.toUint8Array(message)
}
it('validates encrypted presence before upstream listeners and rejects invalid coordinates atomically', async () => {
  const {peer, remote, connect, received, document} = setup()
  await connect()
  const message = presenceMessage({peerId:bob,name:'Neon 🌈',cursor:{x:10,y:20}})
  peer.emit('data', await remote.encrypt(message))
  await vi.waitFor(() => expect(received).toHaveBeenCalledWith(message))
  peer.emit('data', await remote.encrypt(presenceMessage({peerId:bob,cursor:{x:1e8,y:0}})))
  await vi.waitFor(() => expect(peer.destroy).toHaveBeenCalled())
  expect(received).toHaveBeenCalledTimes(1); expect(document.getElements()).toEqual([])
})
it('does not admit plaintext presence or show unauthenticated and disconnected peers', async () => {
  const {peer, states, presence, internal, received, connect} = setup()
  states.set(42, {meshboard:{peerId:bob,name:'Unverified',cursor:{x:1,y:2}}})
  internal.showAwareness(); expect(presence).toHaveBeenLastCalledWith([])
  await connect()
  peer.emit('data', presenceMessage({peerId:bob,name:'Unverified',cursor:{x:1,y:2}}))
  await vi.waitFor(() => expect(peer.destroy).toHaveBeenCalled())
  expect(received).not.toHaveBeenCalled(); expect(presence).toHaveBeenLastCalledWith([])
})
it('shows authenticated labels and clears cursors immediately when the creator leaves', async () => {
  const {peer, connect, states, presence, internal} = setup()
  await connect()
  states.set(42, {meshboard:{peerId:bob,name:'Neon',cursor:{x:1,y:2}}})
  internal.showAwareness()
  expect(presence).toHaveBeenLastCalledWith([{peerId:bob,name:'Neon',cursor:{x:1,y:2}}])
  peer.destroy(); expect(presence).toHaveBeenLastCalledWith([])
})
it('coalesces cursor samples with previews and clears hidden-tab state', async () => {
  const {session, local} = setup()
  vi.useFakeTimers()
  const document = new EventTarget() as EventTarget & {hidden:boolean}
  document.hidden = false
  vi.stubGlobal('document', document)
  try {
    for (let i=0;i<100;i++) session.cursor({x:i,y:2})
    expect(local).not.toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(50)
    expect(local).toHaveBeenCalledTimes(1)
    expect(local.mock.calls[0][0].meshboard.cursor).toEqual({x:99,y:2})
    session.cursor(null); await vi.advanceTimersByTimeAsync(50)
    expect(local.mock.calls[1][0].meshboard.cursor).toBeNull()
    session.cursor({x:5,y:6}); document.hidden = true
    await vi.advanceTimersByTimeAsync(50)
    expect(local.mock.calls[2][0].meshboard.cursor).toBeNull()
  } finally { vi.useRealTimers(); vi.unstubAllGlobals() }
})
