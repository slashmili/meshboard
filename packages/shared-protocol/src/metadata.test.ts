import { expect, it } from 'vitest'
import { boardMetadataSchema, boardNameSchema, generateBoardName } from './metadata'
import fixtures from '../fixtures/board-metadata.json'
import words from '../fixtures/board-names.json'

it('shares strict metadata limits including Unicode and text-only markup', () => {
  for (const item of fixtures.valid) expect(boardMetadataSchema.safeParse(item).success).toBe(true)
  for (const item of fixtures.invalid) expect(boardMetadataSchema.safeParse(item).success, JSON.stringify(item)).toBe(false)
})
it('generates safe three-word cosmetic names from curated unique lists', () => {
  for (const list of Object.values(words)) {
    expect(list.length).toBeGreaterThanOrEqual(16)
    expect(new Set(list).size).toBe(list.length)
    for (const word of list) expect(word).toMatch(/^[A-Z][a-z]+$/)
  }
  const names = new Set(Array.from({ length: 200 }, generateBoardName))
  expect(names.size).toBeGreaterThan(150)
  for (const name of names) {
    expect(boardNameSchema.safeParse(name).success).toBe(true)
    const parts = name.split(' ')
    expect(words.adjectives).toContain(parts[0]); expect(words.techNouns).toContain(parts[1]); expect(words.collectives).toContain(parts[2])
  }
})
