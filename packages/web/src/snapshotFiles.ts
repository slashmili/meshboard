import * as Y from 'yjs'
import { decodeSnapshot, encodeSnapshot, imageDataInfo, MAX_SNAPSHOT_BYTES, snapshotFilename, type BoardSnapshot } from '@meshboard/shared-protocol'
import { CrdtDocument } from './sync/CrdtDocument'

export { encodeSnapshot, snapshotFilename }

/** Read at most the file limit plus one byte, even if a provider misreports size. */
export async function readSnapshot(file: Blob, signal: AbortSignal): Promise<BoardSnapshot> {
  if (file.size > MAX_SNAPSHOT_BYTES) throw new Error('Choose a .meshboard file up to 2 MiB.')
  const reader = file.stream().getReader()
  const chunks: Uint8Array[] = []
  let length = 0
  const cancel = () => { void reader.cancel() }
  signal.addEventListener('abort', cancel, { once: true })
  try {
    signal.throwIfAborted()
    while (true) {
      const { value, done } = await reader.read()
      signal.throwIfAborted()
      if (done) break
      length += value.length
      if (length > MAX_SNAPSHOT_BYTES) throw new Error('Choose a .meshboard file up to 2 MiB.')
      chunks.push(value)
    }
    const bytes = new Uint8Array(length)
    let offset = 0
    for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length }
    return decodeSnapshot(bytes)
  } finally { signal.removeEventListener('abort', cancel); await reader.cancel().catch(() => {}); reader.releaseLock() }
}

/** Full image decode and CRDT limits are checked before the caller replaces a board. */
export async function snapshotDocument(snapshot: BoardSnapshot, signal: AbortSignal): Promise<CrdtDocument> {
  const source = new Y.Doc(), next = new CrdtDocument()
  try {
    // Revalidate values passed directly by another caller, not only file bytes.
    const valid = decodeSnapshot(encodeSnapshot(snapshot.name, snapshot.elements))
    for (const element of valid.elements) {
      signal.throwIfAborted()
      if (element.type === 'image') {
        const info = imageDataInfo(element.image!)
        const bytes = Uint8Array.from(atob(element.image!.split(',')[1]), value => value.charCodeAt(0))
        const bitmap = await createImageBitmap(new Blob([bytes], { type: info.mime }))
        try {
          if (bitmap.width !== info.width || bitmap.height !== info.height) throw new Error('Invalid image dimensions.')
          signal.throwIfAborted()
        } finally { bitmap.close() }
      }
    }
    source.transact(() => {
      source.getMap('metadata').set('name', valid.name)
      for (const element of valid.elements) source.getMap('elements').set(element.id, element)
    })
    next.applyUpdate(Y.encodeStateAsUpdate(source))
    signal.throwIfAborted()
    return next
  } catch (error) { next.dispose(); throw error }
  finally { source.destroy() }
}

export function downloadSnapshot(bytes: Uint8Array, filename: string) {
  const url = URL.createObjectURL(new Blob([Uint8Array.from(bytes)], { type: 'application/json' }))
  const link = document.createElement('a')
  link.href = url; link.download = filename; link.click()
  setTimeout(() => URL.revokeObjectURL(url), 60_000)
}
