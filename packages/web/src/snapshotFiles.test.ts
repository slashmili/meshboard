import { afterEach, describe, expect, it, vi } from 'vitest'
import { readSnapshot, snapshotDocument } from './snapshotFiles'
import { encodeSnapshot, type BoardSnapshot } from '@meshboard/shared-protocol'
import { CrdtDocument } from './sync/CrdtDocument'
import { readFileSync } from 'node:fs'

const valid = JSON.parse(readFileSync(new URL('../../shared-protocol/fixtures/snapshots.json', import.meta.url), 'utf8')).valid[0] as BoardSnapshot
const signal = () => new AbortController().signal

afterEach(() => vi.unstubAllGlobals())
describe('portable snapshot application preparation', () => {
  it('prepares all element types and metadata without importing undo history or changing the active board', async () => {
    vi.stubGlobal('createImageBitmap', vi.fn(async () => ({ width: 40, height: 30, close: vi.fn() })))
    const active = new CrdtDocument(); active.initializeName('Current board')
    const snapshot = await readSnapshot(new Blob([Uint8Array.from(encodeSnapshot(valid.name, valid.elements))]), signal())
    const next = await snapshotDocument(snapshot, signal())
    expect(next.getMetadata().name).toBe(valid.name)
    expect(next.getElements()).toEqual([...valid.elements].sort((a, b) => a.id < b.id ? -1 : 1))
    expect(next.canUndo).toBe(false)
    expect(active.getMetadata().name).toBe('Current board')
    next.dispose(); active.dispose()
  })
  it('rejects images that pass structural validation but cannot be decoded', async () => {
    vi.stubGlobal('createImageBitmap', vi.fn(async () => { throw new Error('Bad image') }))
    await expect(snapshotDocument(valid, signal())).rejects.toThrow('Bad image')
  })
  it('stops reading providers that misreport size and releases the stream', async () => {
    const cancel = vi.fn()
    const file = { size: 1, stream: () => new ReadableStream({ start(controller) { controller.enqueue(new Uint8Array(2 * 1024 * 1024 + 1)) }, cancel }) } as Blob
    await expect(readSnapshot(file, signal())).rejects.toThrow('up to 2 MiB')
    expect(cancel).toHaveBeenCalledOnce()
  })
  it('cancels a pending read without accepting truncated content', async () => {
    const abort = new AbortController(), cancel = vi.fn()
    const file = { size: 1, stream: () => new ReadableStream({ cancel }) } as Blob
    const pending = readSnapshot(file, abort.signal)
    abort.abort()
    await expect(pending).rejects.toThrow()
    expect(cancel).toHaveBeenCalledOnce()
  })
})
