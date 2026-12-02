import * as Y from 'yjs'
import { DEFAULT_BOARD_NAME } from '@meshboard/shared-protocol'
import { CrdtDocument } from './CrdtDocument'
import { decodeSessionKey } from './FrameCipher'

const PREFIX = 'meshboard.recovery.v1.'
const MAX_STATE = 2 * 1024 * 1024
const MAX_RECORD = 3 * 1024 * 1024
const ROOM = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
export interface RecoveryRecord { version: 1; room: string; key: string; state: string; savedAt: number }
export interface RecoveryEntry { id: string; record: RecoveryRecord | null; name: string | null }

function encode(bytes: Uint8Array) {
  let raw = ''
  for (let i = 0; i < bytes.length; i += 8192) raw += String.fromCharCode(...bytes.subarray(i, i + 8192))
  return btoa(raw)
}
function decode(value: string) {
  if (value.length > Math.ceil(MAX_STATE / 3) * 4) throw new Error('Recovery state is too large.')
  const raw = atob(value)
  const bytes = Uint8Array.from(raw, c => c.charCodeAt(0))
  if (bytes.length > MAX_STATE || encode(bytes) !== value) throw new Error('Invalid recovery state.')
  return bytes
}
export function recoveryDocument(record: RecoveryRecord): CrdtDocument {
  const document = new CrdtDocument()
  try { document.applyUpdate(decode(record.state)); return document }
  catch (error) { document.ydoc.destroy(); throw error }
}
function readRecovery(raw: string): { record: RecoveryRecord; name: string } {
  if (raw.length > MAX_RECORD) throw new Error('Recovery record is too large.')
  const record = JSON.parse(raw) as RecoveryRecord
  if (!record || Object.keys(record).sort().join(',') !== 'key,room,savedAt,state,version' || record.version !== 1 || typeof record.room !== 'string' || !ROOM.test(record.room) || typeof record.key !== 'string' || typeof record.state !== 'string' || !Number.isSafeInteger(record.savedAt) || record.savedAt < 0) throw new Error('Invalid recovery record.')
  decodeSessionKey(record.key)
  const document = recoveryDocument(record)
  try { return { record, name: document.getMetadata().name ?? DEFAULT_BOARD_NAME } }
  finally { document.ydoc.destroy() }
}
export function parseRecovery(raw: string): RecoveryRecord {
  return readRecovery(raw).record
}

/** Single-key replacement is atomic: failed writes retain the previous record. */
export class LocalRecovery {
  constructor(private readonly storage: Storage) {}
  load(id: string): RecoveryRecord {
    if (!id.startsWith(PREFIX) || !ROOM.test(id.slice(PREFIX.length))) throw new Error('Invalid recovery ID.')
    const raw = this.storage.getItem(id)
    if (raw === null) throw new Error('Saved board was deleted.')
    const record = parseRecovery(raw)
    if (id !== PREFIX + record.room) throw new Error('Recovery ID mismatch.')
    return record
  }
  entries(): RecoveryEntry[] {
    const entries: RecoveryEntry[] = []
    for (let i = 0; i < this.storage.length; i++) {
      const id = this.storage.key(i)
      if (!id?.startsWith(PREFIX)) continue
      try {
        const { record, name } = readRecovery(this.storage.getItem(id) ?? '')
        if (id !== PREFIX + record.room) throw new Error('Recovery ID mismatch.')
        entries.push({ id, record, name })
      } catch { entries.push({ id, record: null, name: null }) }
    }
    return entries.sort((a, b) => (b.record?.savedAt ?? 0) - (a.record?.savedAt ?? 0))
  }
  save(room: string, key: string, document: CrdtDocument): RecoveryRecord
  save(room: string, key: string, document: CrdtDocument, create: false): RecoveryRecord | null
  save(room: string, key: string, document: CrdtDocument, create = true): RecoveryRecord | null {
    if (!ROOM.test(room)) throw new Error('Invalid recovery room.')
    decodeSessionKey(key)
    const candidate = new CrdtDocument()
    try {
      // Include the most recent complete checkpoint and its deletion tombstones.
      // Callers serialize read/merge/write and deletion with recoveryTransaction.
      const previous = this.storage.getItem(PREFIX + room)
      if (!create && previous === null) return null
      if (previous) {
        const record = parseRecovery(previous)
        if (record.room !== room || record.key !== key) throw new Error('Recovery invitation mismatch.')
        candidate.applyUpdate(decode(record.state))
      }
      candidate.applyUpdate(Y.encodeStateAsUpdate(document.ydoc))
      const record: RecoveryRecord = { version: 1, room, key, state: encode(Y.encodeStateAsUpdate(candidate.ydoc)), savedAt: Date.now() }
      this.storage.setItem(PREFIX + room, JSON.stringify(record))
      return record
    } finally { candidate.ydoc.destroy() }
  }
  delete(id: string) {
    if (!id.startsWith(PREFIX)) throw new Error('Invalid recovery ID.')
    this.storage.removeItem(id)
  }
}

/** Web Locks coordinate this origin across tabs; never silently use an unsafe fallback. */
export function recoveryAvailable(): boolean {
  return typeof navigator !== 'undefined' && !!navigator.locks?.request
}
export function recoveryTransaction<T>(room: string, action: () => T | Promise<T>): Promise<T> {
  if (!ROOM.test(room)) return Promise.reject(new Error('Invalid recovery room.'))
  if (!recoveryAvailable()) return Promise.reject(new Error('Safe local recovery is unavailable in this browser.'))
  return navigator.locks.request(PREFIX + room, action)
}
