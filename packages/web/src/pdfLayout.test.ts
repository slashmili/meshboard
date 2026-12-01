import { expect, it } from 'vitest'
import { MAX_PDF_PAGES, PDF_TILE, pdfFilename, pdfLayout } from './pdfLayout'
import type { BoardElement } from './board'

const pen = (points: BoardElement['points']): BoardElement => ({ id: 'pen', type: 'pen', color: '#293b36', width: 6, points })
it('keeps a negative-coordinate pressure stroke and rounded caps inside the first tile', () => {
  const stroke = pen([{ x: -30, y: -20, pressure: 0 }, { x: 200, y: 100, pressure: 1 }])
  const layout = pdfLayout([stroke])
  expect(layout.elements).toEqual([stroke])
  expect(layout.pages).toEqual([{ x: -34, y: -24 }])
})
it('tiles at a readable fixed scale in row-major order and bounds huge boards', () => {
  const pages = pdfLayout([pen([{ x: 0, y: 0 }, { x: PDF_TILE.width * 1.5, y: PDF_TILE.height * 1.5 }])]).pages
  expect(pages).toEqual([{ x: -4, y: -4 }, { x: PDF_TILE.width - 4, y: -4 }, { x: -4, y: PDF_TILE.height - 4 }, { x: PDF_TILE.width - 4, y: PDF_TILE.height - 4 }])
  expect(() => pdfLayout([pen([{ x: 0, y: 0 }, { x: PDF_TILE.width * MAX_PDF_PAGES, y: 0 }])])).toThrow('more than 32')
  expect(pdfLayout([]).pages).toEqual([{ x: 0, y: 0 }])
})
it('uses resolved connector geometry and omits connectors whose target was deleted', () => {
  const target: BoardElement = { id: 'target', type: 'rectangle', color: '#293b36', width: 2, points: [{ x: 100, y: 100 }, { x: 300, y: 300 }] }
  const arrow: BoardElement = { id: 'arrow', type: 'arrow', color: '#293b36', width: 2, points: [{ x: 0, y: 0 }, { x: 400, y: 200 }], startAttachment: { id: 'target', x: 1, y: 0.5 } }
  expect(pdfLayout([target, arrow]).elements[1].points[0]).toEqual({ x: 300, y: 200 })
  expect(pdfLayout([arrow]).elements).toEqual([])
})
it('uses a bounded portable filename without paths or reserved device names', () => {
  expect(pdfFilename('../../Neon: Kernel/Riot')).toBe('Neon-Kernel-Riot.pdf')
  expect(pdfFilename('CON')).toBe('Meshboard-CON.pdf')
  expect(pdfFilename('🌈')).toBe('Meshboard.pdf')
})
