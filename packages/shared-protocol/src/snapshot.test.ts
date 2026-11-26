import { describe, expect, it } from 'vitest'
import { decodeSnapshot, encodeSnapshot, MAX_SNAPSHOT_BYTES, snapshotFilename } from './index'
import fixtures from '../fixtures/snapshots.json'

const bytes = (value: unknown) => new TextEncoder().encode(JSON.stringify(value))

describe('portable snapshot shared TypeScript/Kotlin fixtures', () => {
  for (const [index, fixture] of fixtures.valid.entries()) it(`round trips shared fixture ${index}`, () => {
    const snapshot = decodeSnapshot(bytes(fixture))
    expect(decodeSnapshot(encodeSnapshot(snapshot.name, snapshot.elements))).toEqual(fixture)
  })
  for (const [index, fixture] of fixtures.invalid.entries()) it(`rejects invalid shared fixture ${index}`, () => {
    expect(() => decodeSnapshot(bytes(fixture))).toThrow()
  })
  it('retains all element types, Unicode, pressure and attachment IDs', () => {
    const snapshot = decodeSnapshot(bytes(fixtures.valid[0]))
    expect(new Set(snapshot.elements.map(element => element.type))).toEqual(new Set(['pen', 'rectangle', 'ellipse', 'line', 'arrow', 'text', 'sticky', 'image']))
    expect(snapshot.elements.some(element => element.points.some(point => point.pressure !== undefined))).toBe(true)
    // Allow dangling references: a deleted target is already valid board content.
    const source = snapshot.elements.find(element => element.type === 'arrow')!
    const attached = { ...source, startAttachment: { id: 'deleted-target', x: 0.5, y: 0.5 } }
    expect(decodeSnapshot(encodeSnapshot(snapshot.name, [attached])).elements).toEqual([attached])
    expect(decodeSnapshot(encodeSnapshot('Neon 🌈', [])).name).toBe('Neon 🌈')
  })
  it('rejects empty, malformed UTF-8/JSON and oversized bytes before parsing', () => {
    for (const data of [new Uint8Array(), new Uint8Array([0xff]), bytes('{'), new Uint8Array(MAX_SNAPSHOT_BYTES + 1)])
      expect(() => decodeSnapshot(data)).toThrow()
    expect(() => decodeSnapshot(bytes({ ...fixtures.valid[0], elements: Array(2001).fill(fixtures.valid[0].elements[0]) }))).toThrow()
  })
  it('exports only allowlisted visible content', () => {
    const live = { name: 'Neon Kernel Riot', elements: [], key: 'SECRET', room: 'ROOM', cipher: 'CIPHER', awareness: 'PRESENCE' }
    const text = new TextDecoder().decode(encodeSnapshot(live.name, live.elements))
    expect(JSON.parse(text)).toEqual({ format: 'meshboard', version: 1, name: live.name, elements: [] })
    expect(text).not.toMatch(/SECRET|ROOM|CIPHER|PRESENCE/)
  })
  it('creates bounded portable filenames without paths', () => {
    expect(snapshotFilename('../../Neon: Kernel/Riot')).toBe('Neon-Kernel-Riot.meshboard')
    expect(snapshotFilename('🌈')).toBe('Meshboard.meshboard')
    expect(snapshotFilename('CON')).toBe('Meshboard-CON.meshboard')
  })
})
