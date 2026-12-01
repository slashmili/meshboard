interface PdfFileHandle { createWritable(): Promise<{ write(data: Blob): Promise<void>; close(): Promise<void>; abort(): Promise<void> }> }
type SaveWindow = Window & { showSaveFilePicker?: (options: unknown) => Promise<PdfFileHandle> }

/** Called synchronously from the user click, preserving file-picker activation. */
export function choosePdfFile(filename: string): Promise<PdfFileHandle | null> {
  const picker = (window as SaveWindow).showSaveFilePicker
  return picker ? picker.call(window, { suggestedName: filename, types: [{ description: 'PDF document', accept: { 'application/pdf': ['.pdf'] } }] }) : Promise.resolve(null)
}

export async function savePdf(bytes: Uint8Array, filename: string, handle: PdfFileHandle | null, signal: AbortSignal) {
  if (signal.aborted) throw new DOMException('Export cancelled.', 'AbortError')
  const blob = new Blob([Uint8Array.from(bytes)], { type: 'application/pdf' })
  if (handle) {
    const stream = await handle.createWritable()
    try {
      if (signal.aborted) throw new DOMException('Export cancelled.', 'AbortError')
      await stream.write(blob)
      if (signal.aborted) throw new DOMException('Export cancelled.', 'AbortError')
      await stream.close()
    } catch (error) { await stream.abort().catch(() => {}); throw error }
    return
  }
  const url = URL.createObjectURL(blob), link = document.createElement('a')
  link.href = url; link.download = filename; link.click()
  // Give browsers time to consume the Blob URL before releasing its bytes.
  setTimeout(() => URL.revokeObjectURL(url), 60_000)
}
