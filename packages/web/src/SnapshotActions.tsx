import { createPortal } from 'react-dom'
import { useEffect, useRef, useState } from 'react'
import type { CrdtDocument } from './sync/CrdtDocument'
import { downloadSnapshot, encodeSnapshot, readSnapshot, snapshotDocument, snapshotFilename } from './snapshotFiles'
import { DEFAULT_BOARD_NAME } from '@meshboard/shared-protocol'

export function SnapshotActions({ document, onOpen, onClose, onImport }: {
  document: CrdtDocument; onOpen: () => void; onClose: () => void; onImport: (next: CrdtDocument) => void
}) {
  const input = useRef<HTMLInputElement>(null)
  const abort = useRef<AbortController | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [pending, setPending] = useState<CrdtDocument | null>(null)
  const pendingRef = useRef(pending); pendingRef.current = pending
  const dialog = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    // A replacement session cancels the previous board's pending import dialog.
    setPending(null); setBusy(false); setError(''); dialog.current?.close()
    return () => {
      abort.current?.abort(); abort.current = null
      pendingRef.current?.dispose(); pendingRef.current = null
    }
  }, [document])
  function cancel() {
    abort.current?.abort(); pendingRef.current?.dispose(); pendingRef.current = null; setPending(null); setBusy(false); dialog.current?.close(); onClose()
  }
  return <>
    <button disabled={busy} onClick={() => {
      onOpen(); setError('')
      try { const name = document.getMetadata().name ?? DEFAULT_BOARD_NAME; downloadSnapshot(encodeSnapshot(name, document.getElements()), snapshotFilename(name)) }
      catch { setError('This board could not be exported. Your active board is unchanged.'); dialog.current?.showModal() }
    }}>Export snapshot</button>
    <button disabled={busy} onClick={() => { onOpen(); input.current?.click() }}>Import snapshot</button>
    <input ref={input} hidden type="file" accept=".meshboard,application/json" aria-label="Choose board snapshot" onChange={event => {
      const file = event.target.files?.[0]; event.target.value = ''; if (!file) return
      const request = new AbortController(); abort.current?.abort(); abort.current = request
      setError(''); setBusy(true); dialog.current?.showModal()
      void (async () => {
        const snapshot = await readSnapshot(file, request.signal)
        const next = await snapshotDocument(snapshot, request.signal)
        if (request.signal.aborted) { next.dispose(); return }
        pendingRef.current = next; setPending(next)
      })().catch(() => {
        if (!request.signal.aborted) setError('Could not import this snapshot. Choose a valid .meshboard file up to 2 MiB with supported PNG/JPEG images. Your active board is unchanged.')
      }).finally(() => { if (abort.current === request) { abort.current = null; setBusy(false) } })
    }} />
    {createPortal(<dialog ref={dialog} className="dialog" aria-labelledby="snapshot-title" onCancel={cancel}>
      <h2 id="snapshot-title">Board snapshots</h2>
      {busy && <p role="status">Checking snapshot…</p>}
      {error && <p role="alert">{error}</p>}
      {pending && <p>Open “{pending.getMetadata().name}” in a new session? This replaces your current local board. Other participants can keep drawing. Saved copies stay on this device.</p>}
      <div className="dialog-actions">
        <button className="quiet-button" onClick={cancel}>Cancel</button>
        {pending && <button className="primary-button" onClick={() => {
          const next = pendingRef.current
          if (!next) return
          try { onImport(next); pendingRef.current = null; setPending(null); dialog.current?.close(); onClose() }
          catch { setError('Could not open this snapshot. Your active board is unchanged.') }
        }}>Open in new session</button>}
      </div>
    </dialog>, window.document.body)}
  </>
}
