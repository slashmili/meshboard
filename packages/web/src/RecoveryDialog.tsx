import { useEffect, useRef, useState } from 'react'
import type { CrdtDocument } from './sync/CrdtDocument'
import { LocalRecovery, recoveryDocument, recoveryAvailable, recoveryTransaction, type RecoveryEntry } from './sync/LocalRecovery'
import type { useSession } from './sync/useSession'

type Invite = {room: string; key: string}
export function RecoveryDialog({ open, onClose, document, session, onResume }: {
  open: boolean; onClose: () => void; document: CrdtDocument; session: ReturnType<typeof useSession>;
  onResume: (document: CrdtDocument, invite: Invite) => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const openRef = useRef(open)
  openRef.current = open
  const documentRef = useRef(document)
  documentRef.current = document
  const roomRef = useRef(session.room)
  roomRef.current = session.room
  const [store] = useState(() => { try { return recoveryAvailable() ? new LocalRecovery(localStorage) : null } catch { return null } })
  const [entries, setEntries] = useState<RecoveryEntry[]>([])
  const [enabled, setEnabled] = useState<Invite | null>(null)
  const enabledRef = useRef<Invite | null>(null)
  enabledRef.current = enabled
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [saved, setSaved] = useState(false)
  function refresh() {
    try { setEntries(store?.entries() ?? []); if (!store) setError('Safe local recovery is unavailable in this browser or storage is unavailable on this device.') }
    catch { setError('Saved boards could not be read. Your active board is unchanged.') }
  }
  useEffect(() => {
    if (open) { refresh(); dialog.current?.showModal() } else dialog.current?.close()
  }, [open])
  useEffect(() => {
    if (!enabled || !store) return
    const save = async () => {
      if (enabledRef.current?.room !== enabled.room || documentRef.current !== document) return
      try {
        await recoveryTransaction(enabled.room, () => {
          if (enabledRef.current?.room !== enabled.room || documentRef.current !== document) return
          if (!store.save(enabled.room, enabled.key, document, false)) {
            enabledRef.current = null; setEnabled(null); setSaved(false); return
          }
          setSaved(true); setError(''); if (openRef.current) refresh()
        })
      } catch { setSaved(false); setError('This board could not be saved. Your active board and previous saved copy are unchanged. Check available storage, then retry.') }
    }
    const unsubscribe = document.subscribe(() => { void save() })
    window.addEventListener('pagehide', save)
    save()
    return () => { unsubscribe(); window.removeEventListener('pagehide', save); save() }
  }, [enabled, document, store])
  // Switching sessions never transfers one board's opt-in to another board.
  useEffect(() => { if (enabled && session.room !== enabled.room) { setEnabled(null); setSaved(false) } }, [session.room, enabled])
  useEffect(() => {
    const deleted = (event: StorageEvent) => {
      if (openRef.current && (event.key === null || event.key.startsWith('meshboard.recovery.v1.'))) refresh()
      if (event.key === null || (enabledRef.current && event.key === 'meshboard.recovery.v1.' + enabledRef.current.room && event.newValue === null)) {
        enabledRef.current = null; setEnabled(null); setSaved(false)
      }
    }
    window.addEventListener('storage', deleted)
    return () => window.removeEventListener('storage', deleted)
  }, [])
  async function remember() {
    if (!store || busy) return
    setBusy(true)
    try {
      const info = session.share()
      await recoveryTransaction(info.room, () => store.save(info.room, info.key, document))
      enabledRef.current = info; setEnabled(info); setSaved(true); setError(''); refresh()
    } catch { setError('Could not remember this board. Your active board is unchanged.') }
    finally { setBusy(false) }
  }
  return <dialog ref={dialog} className="dialog" aria-labelledby="recovery-title" onCancel={event => { if (busy) event.preventDefault(); else onClose() }}>
    <h2 id="recovery-title">Saved boards on this device</h2>
    <p>Recovery is off by default. Remembering stores the board and its invitation secret in this browser on this device. Anyone with access to this browser can resume it. Nothing is stored on a server.</p>
    <p>Resume reconnects to the original session. Export/import creates a separate session.</p>
    {error && <p role="alert">{error}</p>}
    <button className="primary-button" disabled={!store || busy} onClick={remember}>{enabled && saved ? 'Saved · save again' : 'Remember this board on this device'}</button>
    {entries.map(entry => <div key={entry.id} className="recovery-entry">
      {entry.record ? <>
        <p className="recovery-name"><strong>{entry.name}</strong></p>
        <p>Saved {new Date(entry.record.savedAt).toLocaleString()}</p>
      </> : <p>Damaged saved board</p>}
      {entry.record && <button className="quiet-button" disabled={busy} onClick={async () => {
        const sourceRoom = roomRef.current
        setBusy(true)
        try {
          await recoveryTransaction(entry.record!.room, async () => {
            // The displayed row can be stale: validate the latest complete record under the same lock as saves/deletion.
            const record = store!.load(entry.id)
            const next = recoveryDocument(record)
            let resumed = false
            try {
              for (const data of new Set(next.getElements().filter(element => element.type === 'image').map(element => element.image!))) {
                const bytes = Uint8Array.from(atob(data.slice(data.indexOf(',') + 1)), char => char.charCodeAt(0))
                const bitmap = await createImageBitmap(new Blob([bytes]))
                bitmap.close()
              }
              if (documentRef.current !== document || roomRef.current !== sourceRoom) throw new Error('The active board changed.')
              enabledRef.current = record; setEnabled(record); setSaved(true); onResume(next, record); resumed = true
            } finally { if (!resumed) next.ydoc.destroy() }
          })
        } catch { refresh(); setError('This saved board was deleted or is damaged. Your active board is unchanged.') }
        finally { setBusy(false) }
      }}>Resume</button>}
      <button className="danger-button" disabled={busy} onClick={async () => {
        setBusy(true)
        try {
          // Disable autosave before deletion; drawing continues in memory.
          if (entry.record?.room === enabled?.room) { enabledRef.current = null; setEnabled(null); setSaved(false) }
          const room = entry.id.slice('meshboard.recovery.v1.'.length)
          if (/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(room)) await recoveryTransaction(room, () => store!.delete(entry.id))
          else store!.delete(entry.id)
          refresh(); setError('')
        } catch { setError('Could not delete this saved copy. Your active board is unchanged.') }
        finally { setBusy(false) }
      }}>Delete saved copy</button>
    </div>)}
    <p>Deleting a saved copy stops recovery for that board here. It keeps the active board and other participants intact.</p>
    <div className="dialog-actions"><button className="quiet-button" disabled={busy} onClick={onClose}>Keep drawing</button></div>
  </dialog>
}
