import { z } from 'zod'
import { elementSchema, MAX_ELEMENTS, type BoardElement } from './index.ts'

export const MAX_SNAPSHOT_BYTES = 2 * 1024 * 1024
export const SNAPSHOT_VERSION = 1

// Matches the board metadata name contract; filenames are derived separately.
const name = z.string().min(1).max(60).refine(value => value === value.trim() && !/[\u0000-\u001f\u007f-\u009f]/u.test(value) && !/[\uD800-\uDFFF]/u.test(value), 'Invalid board name')
const snapshotSchema = () => z.object({
  format: z.literal('meshboard'),
  version: z.literal(SNAPSHOT_VERSION),
  name,
  elements: z.array(elementSchema).max(MAX_ELEMENTS),
}).strict().superRefine((value, context) => {
  if (new Set(value.elements.map(element => element.id)).size !== value.elements.length)
    context.addIssue({ code: 'custom', message: 'Duplicate board element IDs' })
  if (value.elements.filter(element => element.type === 'image').length > 8)
    context.addIssue({ code: 'custom', message: 'A board supports up to eight images' })
})

export type BoardSnapshot = z.infer<ReturnType<typeof snapshotSchema>>

/** Validate the entire portable file before preparing a fresh session. */
export function decodeSnapshot(bytes: Uint8Array): BoardSnapshot {
  if (bytes.length === 0 || bytes.length > MAX_SNAPSHOT_BYTES) throw new Error('Snapshot exceeds the 2 MiB file limit.')
  return snapshotSchema().parse(JSON.parse(new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes)))
}

/** Allowlist visible board data: transport state and CRDT history cannot leak. */
export function encodeSnapshot(name: string, elements: readonly BoardElement[]): Uint8Array {
  const snapshot = snapshotSchema().parse({ format: 'meshboard', version: SNAPSHOT_VERSION, name, elements })
  const bytes = new TextEncoder().encode(JSON.stringify(snapshot))
  if (bytes.length > MAX_SNAPSHOT_BYTES) throw new Error('Snapshot exceeds the 2 MiB file limit.')
  return bytes
}

export function snapshotFilename(name: string): string {
  const safe = name.replace(/[^a-zA-Z0-9_-]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 60)
  const portable = /^(con|prn|aux|nul|com[1-9]|lpt[1-9])$/i.test(safe) ? `Meshboard-${safe}` : safe
  return `${portable || 'Meshboard'}.meshboard`
}
