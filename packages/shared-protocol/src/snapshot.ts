import { z } from 'zod'
import { elementSchema, MAX_ELEMENTS, type BoardElement } from './index.ts'
import { boardNameSchema } from './metadata.ts'

export const MAX_SNAPSHOT_BYTES = 2 * 1024 * 1024
export const SNAPSHOT_VERSION = 1
export const MAX_SNAPSHOT_DEPTH = 16

const snapshotSchema = () => z.object({
  format: z.literal('meshboard'),
  version: z.literal(SNAPSHOT_VERSION),
  name: boardNameSchema,
  elements: z.array(elementSchema).max(MAX_ELEMENTS),
}).strict().superRefine((value, context) => {
  if (new Set(value.elements.map(element => element.id)).size !== value.elements.length)
    context.addIssue({ code: 'custom', message: 'Duplicate board element IDs' })
  if (value.elements.filter(element => element.type === 'image').length > 8)
    context.addIssue({ code: 'custom', message: 'A board supports up to eight images' })
})

export type BoardSnapshot = z.infer<ReturnType<typeof snapshotSchema>>

/** Bound parser recursion before parsing untrusted JSON; ignore escaped string content. */
function validateDepth(json: string): void {
  let depth = 0, inString = false, escaped = false
  for (const character of json) {
    if (inString) {
      if (escaped) escaped = false
      else if (character === '\\') escaped = true
      else if (character === '"') inString = false
    } else if (character === '"') inString = true
    else if (character === '{' || character === '[') {
      if (++depth > MAX_SNAPSHOT_DEPTH) throw new Error('Snapshot nesting exceeds 16 containers.')
    } else if (character === '}' || character === ']') depth--
  }
}

/** Validate the entire portable file before preparing a fresh session. */
export function decodeSnapshot(bytes: Uint8Array): BoardSnapshot {
  if (bytes.length === 0 || bytes.length > MAX_SNAPSHOT_BYTES) throw new Error('Snapshot exceeds the 2 MiB file limit.')
  const json = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes)
  validateDepth(json)
  return snapshotSchema().parse(JSON.parse(json))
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
