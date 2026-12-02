import { z } from 'zod'

export const PRESENCE_INTERVAL_MS = 50
export const PRESENCE_COLORS = ['#007a8a', '#8951c7', '#c35121', '#2c7a37', '#b13e75', '#5864c9', '#8b6500', '#42718b'] as const
export const presenceNameSchema = z.string().min(1).max(32).refine(value => value === value.trim() && !/[\u0000-\u001f\u007f-\u009f\uD800-\uDFFF]/u.test(value), 'Invalid display name')
export const cursorSchema = z.object({ x: z.number().min(-1e7).max(1e7), y: z.number().min(-1e7).max(1e7) }).strict()
export const presenceSchema = z.object({
  peerId: z.string().min(1).max(80).regex(/^[a-zA-Z0-9-]+$/),
  name: presenceNameSchema.optional(),
  cursor: cursorSchema.nullable().optional(),
})
export type Cursor = z.infer<typeof cursorSchema>
export type PeerPresence = z.infer<typeof presenceSchema>

/** Cosmetic styles, never proof of a participant's personal identity. */
export function presenceColor(peerId: string): string {
  let hash = 0
  for (const character of peerId) hash = (hash * 31 + character.charCodeAt(0)) >>> 0
  return PRESENCE_COLORS[hash % PRESENCE_COLORS.length]
}

/** Per authenticated connection; includes relayed awareness and preview payloads. */
export class AwarenessBudget {
  private started = 0
  private messages = 0
  private bytes = 0
  private now: () => number
  constructor(now: () => number = Date.now) { this.now = now }
  accept(bytes: number) {
    const now = this.now()
    if (now - this.started >= 1000 || now < this.started) { this.started = now; this.messages = 0; this.bytes = 0 }
    if (++this.messages > 240 || (this.bytes += bytes) > 8 * 1024 * 1024) throw new Error('Awareness rate exceeds limits')
  }
}
