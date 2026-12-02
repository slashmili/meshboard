import { describe, expect, it } from 'vitest'
import * as Y from 'yjs'
import { CrdtDocument } from './CrdtDocument'
import { LocalRecovery, parseRecovery, recoveryDocument } from './LocalRecovery'
import { newSessionKey } from './FrameCipher'

const room = '12345678-1234-4234-8234-123456789abc'
const element = (id: string) => ({ id, type: 'pen' as const, color: '#123456', width: 2, points: [{x:1,y:2}] })
class MemoryStorage implements Storage {
  values = new Map<string, string>()
  fail = false
  get length() { return this.values.size }
  clear() { this.values.clear() }
  key(index: number) { return [...this.values.keys()][index] ?? null }
  getItem(key: string) { return this.values.get(key) ?? null }
  removeItem(key: string) { if (this.fail) throw new Error('Unavailable'); this.values.delete(key) }
  setItem(key: string, value: string) { if (this.fail) throw new Error('Quota'); this.values.set(key, value) }
}
describe('opt-in local recovery', () => {
  it('does not persist or resume merely by reading saved boards', () => {
    const storage = new MemoryStorage(), recovery = new LocalRecovery(storage)
    expect(recovery.entries()).toEqual([])
    expect(storage.length).toBe(0)
  })
  it('lists the saved board name and updates it after a rename', () => {
    const storage = new MemoryStorage(), recovery = new LocalRecovery(storage), key = newSessionKey()
    const document = new CrdtDocument()
    document.initializeName('Neon Workshop'); recovery.save(room, key, document)
    expect(recovery.entries()[0].name).toBe('Neon Workshop')
    document.rename('Circuit Garden'); recovery.save(room, key, document)
    expect(recovery.entries()[0].name).toBe('Circuit Garden')
    expect(recoveryDocument(recovery.entries()[0].record!).getMetadata().name).toBe('Circuit Garden')
  })
  it('resumes full CRDT history with the original invite, without persisting cipher state', () => {
    const storage = new MemoryStorage(), recovery = new LocalRecovery(storage), key = newSessionKey()
    const original = new CrdtDocument(); original.put(element('deleted')); original.remove(['deleted']); original.put(element('kept'))
    original.initializeName('Neon Recovery Grove')
    const record = recovery.save(room, key, original)
    const resumed = recoveryDocument(parseRecovery([...storage.values.values()][0]))
    expect(resumed.getElements()).toEqual(original.getElements())
    expect(resumed.getMetadata()).toEqual({name:'Neon Recovery Grove'})
    expect(resumed.ydoc.clientID).not.toBe(original.ydoc.clientID)
    expect(record.key).toBe(key)
    expect(Object.keys(record).sort()).toEqual(['key','room','savedAt','state','version'])
    const remote = new CrdtDocument(); remote.applyUpdate(Y.encodeStateAsUpdate(original.ydoc)); remote.put(element('peer'))
    resumed.applyUpdate(Y.encodeStateAsUpdate(remote.ydoc)); remote.applyUpdate(Y.encodeStateAsUpdate(resumed.ydoc))
    expect(resumed.getElements()).toEqual(remote.getElements())
    expect(resumed.getElements().map(e => e.id)).toEqual(['kept', 'peer'])
  })
  it('retains concurrent edits and deletion tombstones across opted-in tabs', () => {
    const storage = new MemoryStorage(), recovery = new LocalRecovery(storage), key = newSessionKey()
    const a = new CrdtDocument(); a.put(element('removed')); a.put(element('base'))
    const b = recoveryDocument(recovery.save(room, key, a))
    a.remove(['removed']); a.put(element('a')); b.put(element('b'))
    recovery.save(room, key, a); const record = recovery.save(room, key, b)
    expect(recoveryDocument(record).getElements().map(e => e.id)).toEqual(['a','b','base'])
  })
  it('failed writes and deletion preserve the active board and the last complete checkpoint', () => {
    const storage = new MemoryStorage(), recovery = new LocalRecovery(storage), key = newSessionKey(), document = new CrdtDocument()
    document.put(element('a')); recovery.save(room, key, document)
    const before = [...storage.values.values()][0]
    document.put(element('b')); storage.fail = true
    expect(() => recovery.save(room, key, document)).toThrow()
    expect([...storage.values.values()][0]).toBe(before)
    expect(document.getElements()).toHaveLength(2)
    expect(() => recovery.delete(recovery.entries()[0].id)).toThrow()
    storage.fail = false; recovery.delete(recovery.entries()[0].id)
    expect(recovery.entries()).toEqual([]); expect(document.getElements()).toHaveLength(2)
  })
  it('lists corrupt records for explicit deletion and refuses malformed or extra fields', () => {
    const storage = new MemoryStorage(), recovery = new LocalRecovery(storage)
    storage.setItem('meshboard.recovery.v1.broken', '{')
    expect(recovery.entries()).toEqual([{ id: 'meshboard.recovery.v1.broken', record: null, name: null }])
    recovery.delete(recovery.entries()[0].id)
    expect(() => parseRecovery('{}')).toThrow()
    expect(() => parseRecovery(JSON.stringify({version:1,room,key:newSessionKey(),state:'',savedAt:0,counter:1}))).toThrow()
  })
})
