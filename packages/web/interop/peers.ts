import { spawn, execFile, execFileSync } from 'node:child_process'
import { promisify } from 'node:util'
import { readFileSync } from 'node:fs'
import { createInterface } from 'node:readline'
import { createConnection, type Socket } from 'node:net'
import { fileURLToPath } from 'node:url'
import { join } from 'node:path'
import type { BoardElement, PeerPresence } from '@meshboard/shared-protocol'

type NativeState = { boardName?: string; recovery?: {enabled:boolean; entries: {id:string; name:string}[]}; participants?: PeerPresence[]; connected: number; relayed: number; invite: string; signaling: boolean; error: string | null; elements: BoardElement[]; previews: BoardElement[] }
const execFileAsync = promisify(execFile)
export function nativePeer(relay = false, recoveryDirectory?: string) {
  const classpath = readFileSync(new URL('../../native/build/interop/classpath.txt', import.meta.url), 'utf8')
  const child = spawn('java', ['-cp', classpath, 'meshboard.InteropPeerKt', ...(relay ? ['--relay'] : []), ...(recoveryDirectory ? ['--recovery-directory=' + recoveryDirectory] : [])])
  let state: NativeState = { connected: 0, relayed: 0, invite: '', signaling: false, error: null, elements: [], previews: [] }
  let diagnostics = ''
  child.stderr.on('data', data => { diagnostics = (diagnostics + data).slice(-8000) })
  child.on('error', error => { diagnostics += error.message })
  const lines = createInterface({ input: child.stdout })
  lines.on('line', line => { if (line.startsWith('MESHBOARD ')) state = JSON.parse(line.slice(10)) })
  const send = (message: unknown) => { if (child.exitCode !== null) throw new Error(`Native peer exited: ${diagnostics}`); child.stdin.write(JSON.stringify(message) + '\n') }
  return {
    send,
    state: (allowError = false) => { if (child.exitCode !== null) throw new Error(`Native peer exited: ${diagnostics}`); if (state.error && !allowError) throw new Error(`Native peer: ${state.error}\n${diagnostics}`); return state },
    async close() {
      if (child.exitCode !== null) { lines.close(); return }
      send({ type: 'close' })
      await new Promise<void>(resolve => {
        const timer = setTimeout(() => { child.kill('SIGKILL'); resolve() }, 12_000)
        child.once('exit', () => { clearTimeout(timer); resolve() })
      })
      lines.close()
    },
  }
}

export async function androidPeer(relay = false) {
  const root = fileURLToPath(new URL('../../../', import.meta.url))
  const adb = join(process.env.ANDROID_HOME || join(root, '.android-sdk'), 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb')
  const serial = process.env.ANDROID_SERIAL || 'emulator-5554'
  const run = (args: string[]) => execFileSync(adb, ['-s', serial, ...args], { encoding: 'utf8', timeout: 15_000 })
  const port = Number(run(['forward', 'tcp:0', 'tcp:18765']).trim())
  const child = spawn(adb, ['-s', serial, 'shell', 'am', 'instrument', '-w', '-e', 'class', 'dev.meshboard.android.InteropTest', '-e', 'meshboard.interop', 'true', '-e', 'meshboard.relay', String(relay), 'dev.meshboard.android.test/androidx.test.runner.AndroidJUnitRunner'])
  let diagnostics = ''
  let spawnError: Error | undefined
  child.stdout.on('data', data => { diagnostics += data })
  child.stderr.on('data', data => { diagnostics += data })
  child.on('error', error => { spawnError = error })
  let socket: Socket | undefined
  let state: NativeState | undefined
  let socketError = ''
  async function close() {
    // Let Android consume the final command before closing the adb-forwarded socket.
    if (socket && !socket.destroyed) socket.write('{"type":"close"}\n')
    if (child.exitCode === null && !spawnError) await new Promise<void>(resolve => {
      const timer = setTimeout(() => { child.kill(); resolve() }, 10_000)
      child.once('exit', () => { clearTimeout(timer); resolve() })
    })
    socket?.destroy()
    run(['forward', '--remove', `tcp:${port}`])
  }
  try {
    const deadline = Date.now() + 25_000
    while (Date.now() < deadline && !state) {
      if (spawnError || child.exitCode !== null) throw new Error(`Android instrumentation exited: ${spawnError ?? ''}\n${diagnostics}`)
      // adb accepts a forwarded socket before the device listener is ready, then closes it.
      socket = createConnection({ host: '127.0.0.1', port })
      socket.on('error', error => { socketError = error.message })
      const lines = createInterface({ input: socket })
      lines.on('line', line => { if (line.startsWith('MESHBOARD ')) state = JSON.parse(line.slice(10)) })
      await new Promise(resolve => setTimeout(resolve, 500))
      if (!state) { lines.close(); socket.destroy() }
    }
    if (!state) throw new Error(`Android harness did not start: ${socketError}\n${diagnostics}`)
    return {
      send(message: unknown) { if (!socket || socket.destroyed) throw new Error(`Android disconnected: ${diagnostics}`); socket.write(JSON.stringify(message) + '\n') },
      state(allowError = false) { if (!state || socket?.destroyed || child.exitCode !== null) throw new Error(`Android disconnected: ${diagnostics}`); if (state.error && !allowError) throw new Error(`Android peer: ${state.error}`); return state },
      async close() { await close(); if (!/OK \(1 test\)/.test(diagnostics)) throw new Error(`Android instrumentation failed: ${diagnostics}`) },
    }
  } catch (error) { await close(); throw error }
}

/** The debug-only iOS adapter listens on simulator loopback; no device/Release listener exists. */
export async function iosPeer(relay = false) {
  const serial = process.env.MESHBOARD_IOS_SIMULATOR
  if (!serial) throw new Error('Set MESHBOARD_IOS_SIMULATOR to the running iPad simulator UUID.')
  const root = fileURLToPath(new URL('../../../', import.meta.url))
  async function runIos(args: string[], required = true) {
    try { return await execFileAsync('xcrun', args, { cwd: root, encoding: 'utf8', timeout: 30_000, killSignal: 'SIGKILL' }) }
    catch (error) { if (required) throw error }
  }
  let state: NativeState | undefined
  const diagnostics: unknown[] = []
  let socket: Socket | undefined
  let lines: ReturnType<typeof createInterface> | undefined
  function disconnect() { lines?.close(); socket?.destroy() }
  try {
    // A previous test may have exited before it could stop the app.
    await runIos(['simctl', 'terminate', serial, 'dev.meshboard.ios'], false)
    await runIos(['simctl', 'launch', serial, 'dev.meshboard.ios', '--meshboard-interop', ...(relay ? ['--relay'] : [])])
    const deadline = Date.now() + 20_000
    while (!state && Date.now() < deadline) {
      if (socket && !socket.destroyed) { await new Promise(resolve => setTimeout(resolve, 100)); continue }
      lines?.close()
      socket = createConnection({ host: '127.0.0.1', port: 18766 })
      socket.on('error', () => {})
      lines = createInterface({ input: socket })
      lines.on('error', () => {})
      lines.on('line', line => {
        if (line.startsWith('MESHBOARD ')) {
          state = JSON.parse(line.slice(10))
          // Admit one full snapshot at a time, coalescing changes on the simulator
          // until this consumer has parsed the previous board.
          socket?.write(JSON.stringify({ type: 'snapshot-received' }) + '\n')
        }
        else if (line.startsWith('MESHBOARD_DIAGNOSTIC ')) {
          diagnostics.push(JSON.parse(line.slice(21)))
          if (diagnostics.length > 200) diagnostics.shift()
        }
      })
      await new Promise(resolve => setTimeout(resolve, 250))
    }
    if (!state || !socket) throw new Error('iOS debug adapter did not start. Build and install the Debug simulator app first.')
    const connection = socket
    return {
      send(message: unknown) { if (connection.destroyed) throw new Error('iOS adapter disconnected'); connection.write(JSON.stringify(message) + '\n') },
      state(allowError = false) { if (!state || connection.destroyed) throw new Error('iOS adapter disconnected'); if (state.error && !allowError) throw new Error(`iOS peer: ${state.error}`); return state },
      diagnostics: () => [...diagnostics],
      async close() {
        try { connection.end(); await runIos(['simctl', 'terminate', serial, 'dev.meshboard.ios']) }
        finally { disconnect() }
      },
    }
  } catch (error) {
    disconnect()
    await runIos(['simctl', 'terminate', serial, 'dev.meshboard.ios'], false)
    throw error
  }
}
