import { z } from 'zod'
import words from '../fixtures/board-names.json' with { type: 'json' }

export const MAX_BOARD_NAME = 60
/** Frozen cross-platform whitespace set (Unicode White_Space plus BOM). */
export const trimBoardName = (name: string): string => name.replace(/^[\u0009-\u000d\u0020\u0085\u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000\ufeff]+|[\u0009-\u000d\u0020\u0085\u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000\ufeff]+$/gu, '')
// Count UTF-16 code units on every platform. Render names only as text.
export const boardNameSchema = z.string().min(1).max(MAX_BOARD_NAME).refine(name =>
  name.length <= MAX_BOARD_NAME && !/[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/u.test(name) && name === trimBoardName(name) && !/[\u0000-\u001f\u007f-\u009f]/u.test(name), 'Use a trimmed name without control characters.')
export const boardMetadataSchema = z.object({ name: boardNameSchema.optional() }).strict()
export type BoardMetadata = z.infer<typeof boardMetadataSchema>
export const DEFAULT_BOARD_NAME = 'Untitled board'

/** Cosmetic randomness only; independent of session identifiers and secrets. */
export function generateBoardName(): string {
  return [words.adjectives, words.techNouns, words.collectives].map(list => {
    const random = new Uint32Array(1)
    crypto.getRandomValues(random)
    return list[Math.floor(random[0] / 0x100000000 * list.length)]
  }).join(' ')
}
