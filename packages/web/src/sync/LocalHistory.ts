import type { BoardElement } from '@meshboard/shared-protocol'
export type Change = { id: string; before?: BoardElement; after?: BoardElement; metadata?: false } | { id: 'metadata:name'; before?: string; after?: string; metadata: true }
export type Direction = 'undo' | 'redo'
const equal = (a?: BoardElement, b?: BoardElement) => JSON.stringify(a) === JSON.stringify(b)

/** Local inverse changes, not board snapshots. Remote writes remove affected IDs. */
export class LocalHistory {
  undo: Change[][] = []
  redo: Change[][] = []
  // Actions are replaced, never edited in place, including during invalidation.
  private sizes = new WeakMap<Change[], number>()
  private actionBytes(action: Change[]) {
    let size = this.sizes.get(action)
    if (size === undefined) {
      size = new TextEncoder().encode(JSON.stringify(action)).length
      this.sizes.set(action, size)
    }
    return size
  }
  private undoBytes() {
    // Include the outer JSON array brackets and separators exactly.
    return 2 + Math.max(0, this.undo.length - 1) + this.undo.reduce((size, action) => size + this.actionBytes(action), 0)
  }
  record(before: BoardElement[], after: BoardElement[]) {
    const a = new Map(before.map(e => [e.id,e])), b = new Map(after.map(e => [e.id,e]))
    const action = [...new Set([...a.keys(),...b.keys()])].filter(id => !equal(a.get(id),b.get(id))).map(id => ({ id, before:a.get(id), after:b.get(id) }))
    if (!action.length) return
    this.push(action)
  }
  recordName(before?: string, after?: string) {
    if (before !== after) this.push([{ id: 'metadata:name', metadata: true, before, after }])
  }
  private push(action: Change[]) {
    this.redo = []; this.undo.push(action)
    while (this.undo.length > 100 || this.undoBytes() > 8 * 1024 * 1024) this.undo.shift()
  }
  invalidate(ids: Set<string>) {
    for (const direction of ['undo','redo'] as const) this[direction] = this[direction].map(action => {
      const remaining = action.filter(c => !ids.has(c.id))
      return remaining.length === action.length ? action : remaining
    }).filter(action => action.length)
  }
  applicable(direction: Direction, elements: BoardElement[], name?: string) {
    const current = new Map(elements.map(e => [e.id,e]))
    return (this[direction].at(-1) ?? []).filter(c => c.metadata ? name === (direction === 'undo' ? c.after : c.before) : equal(current.get(c.id), direction === 'undo' ? c.after : c.before))
  }
}
