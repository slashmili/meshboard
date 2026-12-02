import { expect, it } from 'vitest'
import { AwarenessBudget, presenceColor, presenceSchema } from './index'
import fixtures from '../fixtures/presence.json'

it('matches shared native presence acceptance and Unicode boundaries', () => {
  for (const value of fixtures.valid) expect(presenceSchema.safeParse(value).success).toBe(true)
  for (const value of fixtures.invalid) expect(presenceSchema.safeParse(value).success, JSON.stringify(value)).toBe(false)
  expect(presenceSchema.safeParse({ peerId: 'peer', name: '\ud800' }).success).toBe(false)
  for (const n of [NaN, Infinity, -Infinity]) expect(presenceSchema.safeParse({ peerId: 'peer', cursor: { x: n, y: 0 } }).success).toBe(false)
})
it('bounds incoming awareness frequency and bytes, including repeated states', () => {
  let now = 0
  const budget = new AwarenessBudget(() => now)
  for (let i = 0; i < 240; i++) budget.accept(10)
  expect(() => budget.accept(1)).toThrow()
  now = 1000; expect(() => budget.accept(1)).not.toThrow()
  expect(() => budget.accept(8 * 1024 * 1024)).toThrow()
})
it('assigns deterministic cosmetic colors without personal identity claims', () => {
  expect(presenceColor('peer-a')).toBe(presenceColor('peer-a'))
  expect(presenceColor('peer-a')).not.toBe(presenceColor('peer-b'))
})
