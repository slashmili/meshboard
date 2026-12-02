import { renderToStaticMarkup } from 'react-dom/server'
import { PDFDocument, rgb } from 'pdf-lib'
import { CANVAS } from './appearance'
import { elementSchema, MAX_ELEMENTS, type BoardElement } from '@meshboard/shared-protocol'
import { Element } from './Element'
import { MAX_PDF_BYTES, PDF_PAGE, PDF_TILE, pdfLayout } from './pdfLayout'

function cancelled(signal?: AbortSignal) {
  if (signal?.aborted) throw new DOMException('Export cancelled.', 'AbortError')
}

async function loadImage(src: string, signal?: AbortSignal) {
  cancelled(signal)
  const image = new Image()
  const abort = () => { image.src = '' }
  signal?.addEventListener('abort', abort, { once: true })
  try { image.src = src; await image.decode(); cancelled(signal); return image }
  catch (error) { cancelled(signal); throw error }
  finally { signal?.removeEventListener('abort', abort) }
}

/** Browser-only, local export. No room, invitation, history or presence is accepted. */
export async function exportPdf(source: readonly BoardElement[], signal?: AbortSignal, dark = false): Promise<Uint8Array> {
  cancelled(signal)
  if (source.length > MAX_ELEMENTS) throw new Error('This board exceeds the object limit.')
  // Schema validation also prevents external image URLs before any image load.
  const { elements, pages } = pdfLayout(source.map(element => elementSchema.parse(element)))
  await document.fonts.ready
  cancelled(signal)
  for (const element of elements) if (element.image) await loadImage(element.image, signal)
  const pdf = await PDFDocument.create()
  pdf.setCreator('Meshboard'); pdf.setProducer('Meshboard')
  const canvas = document.createElement('canvas')
  canvas.width = Math.ceil((PDF_PAGE.width - 2 * PDF_PAGE.margin) * PDF_PAGE.pixelsPerPoint)
  canvas.height = Math.ceil((PDF_PAGE.height - 2 * PDF_PAGE.margin) * PDF_PAGE.pixelsPerPoint)
  const context = canvas.getContext('2d')
  if (!context) throw new Error('PDF rendering is unavailable in this browser.')
  const paper = dark ? CANVAS.dark.paper : CANVAS.light.paper
  const paperRgb = [1, 3, 5].map(index => parseInt(paper.slice(index, index + 2), 16) / 255)
  let imageBytes = 0
  try {
    for (const tile of pages) {
      cancelled(signal)
      const svg = renderToStaticMarkup(<svg xmlns="http://www.w3.org/2000/svg" width={canvas.width} height={canvas.height} viewBox={`${tile.x} ${tile.y} ${PDF_TILE.width} ${PDF_TILE.height}`}>
        {elements.map(element => <Element key={element.id} element={element} dark={dark} />)}
      </svg>)
      const url = URL.createObjectURL(new Blob([svg], { type: 'image/svg+xml' }))
      try {
        const image = await loadImage(url, signal)
        context.fillStyle = paper; context.fillRect(0, 0, canvas.width, canvas.height)
        context.drawImage(image, 0, 0)
        const jpeg = await new Promise<Blob>((resolve, reject) => canvas.toBlob(blob => blob ? resolve(blob) : reject(new Error('PDF rendering failed.')), 'image/jpeg', 0.95))
        cancelled(signal)
        imageBytes += jpeg.size
        if (imageBytes > MAX_PDF_BYTES) throw new Error('PDF exceeds the 32 MiB output limit.')
        const embedded = await pdf.embedJpg(await jpeg.arrayBuffer())
        const page = pdf.addPage([PDF_PAGE.width, PDF_PAGE.height])
        page.drawRectangle({ x: 0, y: 0, width: PDF_PAGE.width, height: PDF_PAGE.height, color: rgb(paperRgb[0], paperRgb[1], paperRgb[2]) })
        page.drawImage(embedded, { x: PDF_PAGE.margin, y: PDF_PAGE.margin, width: PDF_PAGE.width - 2 * PDF_PAGE.margin, height: PDF_PAGE.height - 2 * PDF_PAGE.margin })
      } finally { URL.revokeObjectURL(url) }
      // Yield between pages so Cancel stays responsive during long exports.
      await new Promise(resolve => setTimeout(resolve, 0))
    }
    cancelled(signal)
    const bytes = await pdf.save()
    cancelled(signal)
    if (bytes.length > MAX_PDF_BYTES) throw new Error('PDF exceeds the 32 MiB output limit.')
    return bytes
  } finally { canvas.width = canvas.height = 0 }
}
