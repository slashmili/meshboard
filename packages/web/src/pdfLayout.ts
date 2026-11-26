import { outline, type BoardElement } from './board'
import { resolveConnector } from './connectors'

export const PDF_PAGE = { width: 841.89, height: 595.28, margin: 24, scale: 0.75, pixelsPerPoint: 3 } as const
export const MAX_PDF_PAGES = 32
export const MAX_PDF_BYTES = 32 * 1024 * 1024
export const PDF_TILE = { width: (PDF_PAGE.width - 2 * PDF_PAGE.margin) / PDF_PAGE.scale, height: (PDF_PAGE.height - 2 * PDF_PAGE.margin) / PDF_PAGE.scale }

/** Resolve against one committed snapshot, never the DOM or transient previews. */
export function pdfLayout(source: readonly BoardElement[]) {
  const snapshot = [...source]
  const elements = snapshot.map(element => resolveConnector(element, snapshot)).filter((element): element is BoardElement => element !== null)
  let left = Infinity, top = Infinity, right = -Infinity, bottom = -Infinity
  for (const element of elements) {
    const padding = element.width / 2 + 1
    for (const point of outline(element)) {
      left = Math.min(left, point.x - padding); top = Math.min(top, point.y - padding)
      right = Math.max(right, point.x + padding); bottom = Math.max(bottom, point.y + padding)
    }
  }
  if (!elements.length) { left = top = right = bottom = 0 }
  const columns = Math.max(1, Math.ceil((right - left) / PDF_TILE.width))
  const rows = Math.max(1, Math.ceil((bottom - top) / PDF_TILE.height))
  if (!Number.isFinite(columns * rows) || columns * rows > MAX_PDF_PAGES) throw new Error(`This board needs more than ${MAX_PDF_PAGES} PDF pages. Move distant objects closer together and try again.`)
  return { elements, pages: Array.from({ length: columns * rows }, (_, index) => ({ x: left + (index % columns) * PDF_TILE.width, y: top + Math.floor(index / columns) * PDF_TILE.height })) }
}

export function pdfFilename(name: string) {
  const safe = name.replace(/[^a-zA-Z0-9_-]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 60) || 'Meshboard'
  return `${/^(con|prn|aux|nul|com[1-9]|lpt[1-9])$/i.test(safe) ? 'Meshboard-' : ''}${safe}.pdf`
}
