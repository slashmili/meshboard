import { expect, it } from 'vitest'
import * as Y from 'yjs'
import type { BoardElement } from '@meshboard/shared-protocol'
import { StrokePressure } from '../StrokePressure'
import { CrdtDocument } from './CrdtDocument'

const shape = (id: string): BoardElement => ({ id, type: 'pen', color: '#123456', width: 3, points: [{ x: 12, y: 34 }] })
function sync(from: CrdtDocument, to: CrdtDocument) { to.applyUpdate(Y.encodeStateAsUpdate(from.ydoc, Y.encodeStateVector(to.ydoc))) }
function malicious(change: (doc: Y.Doc) => void): Uint8Array {
  const doc = new Y.Doc(); change(doc)
  const update = Y.encodeStateAsUpdate(doc); doc.destroy()
  return update
}
it('synchronizes current state, concurrent edits and delete-only differences', () => {
  const a = new CrdtDocument(), b = new CrdtDocument()
  a.put(shape('a')); sync(a, b)
  a.clear(); b.put(shape('b'))
  sync(a, b); sync(b, a)
  expect(a.getElements()).toEqual([shape('b')])
  expect(b.getElements()).toEqual(a.getElements())
})
it('does not revive deletes from old updates', () => {
  const a = new CrdtDocument(), b = new CrdtDocument()
  a.put(shape('a')); const stale = Y.encodeStateAsUpdate(a.ydoc); a.remove(['a'])
  b.applyUpdate(Y.encodeStateAsUpdate(a.ydoc)); b.applyUpdate(stale)
  expect(b.getElements()).toEqual([])
})
it('rejects invalid shapes, foreign roots and shared nested values without changing the board', () => {
  const doc = new CrdtDocument(); doc.put(shape('safe'))
  for (const update of [
    malicious(d => d.getMap('elements').set('bad', { ...shape('bad'), width: -1 })),
    malicious(d => d.getMap('elements').set('wrong-id', shape('other'))),
    malicious(d => d.getMap('foreign').set('secret', 'unexpected')),
    malicious(d => d.getMap('elements').set('nested', new Y.Map())),
    new Uint8Array([255]),
  ]) {
    expect(() => doc.applyUpdate(update)).toThrow()
    expect(doc.getElements()).toEqual([shape('safe')])
  }
  expect(doc.put(shape('after-rejection'))).toBe(true)
})
it('rejects over-limit updates and keeps local validation failures out of the document', () => {
  const doc = new CrdtDocument(); doc.put(shape('safe'))
  expect(doc.put({ ...shape('bad'), points: [] })).toBe(false)
  expect(() => doc.applyUpdate(new Uint8Array(2 * 1024 * 1024 + 1))).toThrow()
  expect(doc.getElements()).toEqual([shape('safe')])
})
it('moves a group in one update, preserves fields and skips remotely deleted objects', () => {
  const a = new CrdtDocument(), b = new CrdtDocument()
  a.put({ ...shape('a'), points: [{ x: 12, y: 34, pressure: 0.5 }] }); a.put(shape('b'))
  sync(a, b); b.remove(['b']); sync(b, a)
  let updates = 0
  a.ydoc.on('update', () => updates++)
  a.move(['a', 'b', 'a'], { x: 10, y: -3 })
  expect(updates).toBe(1)
  expect(a.getElements()).toHaveLength(1)
  expect(a.getElements()[0].points).toEqual([{ x: 22, y: 31, pressure: 0.5 }])
  sync(a, b); expect(b.getElements()).toEqual(a.getElements())
  const before = a.getElements()
  a.move(['a'], { x: 1e8, y: 0 })
  expect(a.getElements()).toEqual(before)
})

it('rolls back the whole move when only one member exceeds the coordinate limit', () => {
  const doc = new CrdtDocument()
  doc.put(shape('a')); doc.put({ ...shape('b'), points: [{ x: 1e7, y: 0 }] })
  const before = doc.getElements()
  let updates = 0; doc.ydoc.on('update', () => updates++)
  doc.move(['a', 'b'], { x: 1, y: 0 })
  expect(doc.getElements()).toEqual(before)
  expect(updates).toBe(0)
})

it('undo and redo only local changes while retaining remote objects', () => {
  const a = new CrdtDocument(), b = new CrdtDocument()
  a.put(shape('a')); sync(a,b)
  expect(b.canUndo).toBe(false)
  b.put(shape('b')); sync(b,a)
  a.undo(); sync(a,b)
  expect(a.getElements().map(e=>e.id)).toEqual(['b'])
  expect(b.getElements()).toEqual(a.getElements())
  expect(a.canRedo).toBe(true)
  a.redo(); sync(a,b)
  expect(a.getElements().map(e=>e.id)).toEqual(['a','b'])
  expect(b.getElements()).toEqual(a.getElements())
})
it('remote writes invalidate history for that object even when its visible value is identical', () => {
  const a = new CrdtDocument(), b = new CrdtDocument()
  a.put(shape('same')); a.put(shape('other')); sync(a,b)
  b.put(shape('same')); sync(b,a)
  a.undo()
  expect(a.getElements()).toEqual([shape('same')])
  expect(a.canUndo).toBe(false)
  b.remove(['other']); sync(b,a)
  // A remote deletion of an already locally absent object may have no visible effect.
  a.redo()
  expect(a.getElements().some(e=>e.id === 'same')).toBe(true)
})
it('a group move and a clear each undo in one action; a new action discards redo', () => {
  const doc = new CrdtDocument()
  doc.put(shape('a')); doc.put(shape('b')); const before = doc.getElements()
  doc.move(['a','b'],{x:20,y:30}); doc.undo(); expect(doc.getElements()).toEqual(before)
  doc.redo(); expect(doc.getElements().every(e=>e.points[0].x === 32)).toBe(true)
  doc.clear(); doc.undo(); expect(doc.getElements()).toHaveLength(2)
  doc.put(shape('c')); expect(doc.canRedo).toBe(false)
})
it('undo rejects a restore that exceeds document limits without losing history', () => {
  const a = new CrdtDocument(), b = new CrdtDocument()
  a.applyUpdate(malicious(doc => { for(let i=0;i<2000;i++) doc.getMap('elements').set(`e-${i}`,shape(`e-${i}`)) }))
  a.remove(['e-0']); sync(a,b); b.put(shape('new')); sync(b,a)
  const before = a.getElements(); a.undo()
  expect(a.getElements()).toEqual(before); expect(a.canUndo).toBe(true); expect(a.canRedo).toBe(false)
})
it('bounds history to the newest 100 local actions', () => {
  const doc = new CrdtDocument()
  for(let i=0;i<101;i++) doc.put({...shape('a'), points:[{x:i,y:0}]})
  for(let i=0;i<100;i++) doc.undo()
  expect(doc.getElements()[0].points[0].x).toBe(0)
  expect(doc.canUndo).toBe(false)
})
it('invalid remote input preserves history and remote edits prune only one group member', () => {
  const a = new CrdtDocument(), b = new CrdtDocument()
  a.put(shape('a')); a.put(shape('b')); a.move(['a','b'],{x:20,y:0}); sync(a,b)
  expect(() => a.applyUpdate(malicious(d => d.getMap('elements').set('bad',{})))).toThrow()
  expect(a.canUndo).toBe(true)
  b.put({...shape('a'),color:'#abcdef'}); sync(b,a)
  a.undo()
  expect(a.getElements()).toEqual([{...shape('a'),color:'#abcdef'},shape('b')])
  b.put({...shape('b'),color:'#abcdef'}); sync(b,a)
  expect(a.canRedo).toBe(false)
})

import images from '../../../shared-protocol/fixtures/image-elements.json'
it('images synchronize, move, undo and enforce the eight-image limit atomically', () => {
  const a = new CrdtDocument(), b = new CrdtDocument()
  const image = images.valid[0] as BoardElement
  a.put(image); sync(a,b); expect(b.getElements()).toEqual([image])
  a.move([image.id],{x:20,y:10}); const moved = a.getElements()
  a.undo(); expect(a.getElements()).toEqual([image]); a.redo(); expect(a.getElements()).toEqual(moved)
  for(let i=0;i<7;i++) expect(a.put({...image,id:`extra-${i}`})).toBe(true)
  expect(a.put({...image,id:'too-many'})).toBe(false)
  expect(a.getElements()).toHaveLength(8)
  a.remove([image.id]); a.undo(); expect(a.getElements()).toHaveLength(8)
})

it('preserves measured finger pressure and missing samples through a CRDT snapshot', () => {
  const input = new StrokePressure('touch')
  input.add({ x: 0, y: 0 }, 0.25)
  input.add({ x: 1, y: 0 }, Number.NaN)
  input.add({ x: 2, y: 0 }, 0.75)
  const points = input.add({ x: 3, y: 0 }, 0, false)
  const a = new CrdtDocument(), restored = new CrdtDocument()
  try {
    expect(a.put({ ...shape('finger'), points })).toBe(true)
    restored.applyUpdate(Y.encodeStateAsUpdate(a.ydoc))
    expect(restored.getElements()[0].points).toEqual([
      { x: 0, y: 0, pressure: 0.25 }, { x: 1, y: 0 },
      { x: 2, y: 0, pressure: 0.75 }, { x: 3, y: 0, pressure: 0.75 },
    ])
  } finally { a.ydoc.destroy(); restored.ydoc.destroy() }
})

it('syncs initialized names and interleaved undoable renames, preserving remote edits', () => {
  const a = new CrdtDocument(), b = new CrdtDocument()
  expect(a.getMetadata()).toEqual({})
  expect(a.initializeName('Neon Kernel Riot')).toBe(true)
  expect(a.canUndo).toBe(false)
  sync(a, b); expect(b.getMetadata()).toEqual(a.getMetadata())
  expect(b.canUndo).toBe(false)
  a.rename('  New name  '); a.put(shape('a')); a.undo()
  expect(a.getMetadata().name).toBe('New name')
  a.undo(); expect(a.getMetadata().name).toBe('Neon Kernel Riot')
  a.redo(); sync(a, b); expect(b.getMetadata().name).toBe('New name')
  a.rename('Concurrent A'); b.rename('Concurrent B')
  sync(a, b); sync(b, a)
  expect(a.getMetadata()).toEqual(b.getMetadata())
  const name = a.getMetadata().name
  a.undo(); b.undo(); sync(a, b); sync(b, a)
  expect(a.getMetadata()).toEqual(b.getMetadata())
  expect(a.getMetadata().name).toBe(name)
})
it('rejects malformed metadata atomically, retaining existing names and elements', () => {
  const doc = new CrdtDocument(); doc.initializeName('Safe name'); doc.put(shape('safe'))
  for (const value of ['', 'x'.repeat(61), 'bad\nname', null, 12, new Y.Map()]) {
    const remote = new Y.Doc(); Y.applyUpdate(remote, Y.encodeStateAsUpdate(doc.ydoc))
    remote.getMap('metadata').set('name', value)
    expect(() => doc.applyUpdate(Y.encodeStateAsUpdate(remote))).toThrow()
    remote.destroy()
    expect(doc.getMetadata().name).toBe('Safe name'); expect(doc.getElements()).toEqual([shape('safe')])
  }
  expect(() => doc.applyUpdate(malicious(d => d.getMap('metadata').set('unknown', 'no')))).toThrow()
  expect(doc.rename('   ')).toBe(false)
  expect(doc.initializeName('Replacement')).toBe(true)
  expect(doc.getMetadata().name).toBe('Safe name')
})
