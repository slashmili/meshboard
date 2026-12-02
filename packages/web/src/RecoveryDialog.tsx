import { useEffect, useRef, useState } from 'react'
import type { CrdtDocument } from './sync/CrdtDocument'
import { LocalRecovery, recoveryDocument, type RecoveryEntry } from './sync/LocalRecovery'
import type { useSession } from './sync/useSession'

type Invite = {room: string; key: string}
export function RecoveryDialog({ open, onClose, document, session, onResume }: {
  open: boolean; onClose: () => void; document: CrdtDocument; session: ReturnType<typeof useSession>;
  onResume: (document: CrdtDocument, invite: Invite) => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const openRef = useRef(open)
  openRef.current = open
  const [store] = useState(() => { try { return new LocalRecovery(localStorage) } catch { return null } })
  const [entries, setEntries] = useState<RecoveryEntry[]>([])
  const [enabled, setEnabled] = useState<Invite | null>(null)
  const enabledRef = useRef<Invite | null>(null)
  enabledRef.current = enabled
  const [error, setError] = useState('')
  const [saved, setSaved] = useState(false)
  function refresh() {
    try { setEntries(store?.entries() ?? []); if (!store) setError('Storage is unavailable on this device.') }
    catch { setError('Saved boards could not be read. Your active board is unchanged.') }
  }
  useEffect(() => {
    if (open) { refresh(); dialog.current?.showModal() } else dialog.current?.close()
  }, [open])
  useEffect(() => {
    if (!enabled || !store) return
    let pending: ReturnType<typeof setTimeout> | undefined
    const save = () => {
      clearTimeout(pending)
      if (enabledRef.current?.room !== enabled.room) return
      try { store.save(enabled.room, enabled.key, document); setSaved(true); setError(''); if (openRef.current) refresh() }
      catch { setSaved(false); setError('This board could not be saved. Your active board and previous saved copy are unchanged. Check available storage, then retry.') }
    }
    const unsubscribe = document.subscribe(() => { clearTimeout(pending); pending = setTimeout(save, 200) })
    window.addEventListener('pagehide', save)
    save()
    return () => { clearTimeout(pending); unsubscribe(); window.removeEventListener('pagehide', save); save() }
  }, [enabled, document, store])
  // Switching sessions never transfers one board's opt-in to another board.
  useEffect(() => { if (enabled && session.room !== enabled.room) { setEnabled(null); setSaved(false) } }, [session.room, enabled])
  useEffect(() => {
    const deleted = (event: StorageEvent) => {
      if (event.key === null || (enabledRef.current && event.key === 'meshboard.recovery.v1.' + enabledRef.current.room && event.newValue === null)) {
        enabledRef.current = null; setEnabled(null); setSaved(false)
      }
    }
    window.addEventListener('storage', deleted)
    return () => window.removeEventListener('storage', deleted)
  }, [])
  function remember() {
    if (!store) return
    try {
      const info = session.share()
      store.save(info.room, info.key, document)
      enabledRef.current = info; setEnabled(info); setSaved(true); setError(''); refresh()
    } catch { setError('Could not remember this board. Your active board is unchanged.') }
  }
  return <dialog ref={dialog} className="dialog" aria-labelledby="recovery-title" onCancel={onClose}>
    <h2 id="recovery-title">Saved boards on this device</h2>
    <p>Recovery is off by default. Remembering stores the board and its invitation secret in this browser on this device. Anyone with access to this browser can resume it. Nothing is stored on a server.</p>
    <p>Resume reconnects to the original session. Export/import creates a separate session.</p>
    {error && <p role="alert">{error}</p>}
    <button className="primary-button" disabled={!store} onClick={remember}>{enabled && saved ? 'Saved · save again' : 'Remember this board on this device'}</button>
    {entries.map(entry => <div key={entry.id} className="recovery-entry">
      {entry.record ? <>
        <p className="recovery-name"><strong>{entry.name}</strong></p>
        <p>Saved {new Date(entry.record.savedAt).toLocaleString()}</p>
      </> : <p>Damaged saved board</p>}
      {entry.record && <button className="quiet-button" onClick={() => {
        try {
          const next = recoveryDocument(entry.record!)
          enabledRef.current = entry.record; setEnabled(entry.record); setSaved(true); onResume(next, entry.record!)
        } catch { setError('This saved board is damaged. Your active board is unchanged.') }
      }}>Resume</button>}
      <button className="danger-button" onClick={() => {
        try {
          // Disable autosave before deletion; drawing continues in memory.
          if (entry.record?.room === enabled?.room) { enabledRef.current = null; setEnabled(null); setSaved(false) }
          store!.delete(entry.id); refresh(); setError('')
        } catch { setError('Could not delete this saved copy. Your active board is unchanged.') }
      }}>Delete saved copy</button>
    </div>)}
    <p>Deleting a saved copy stops recovery for that board here. It keeps the active board and other participants intact.</p>
    <div className="dialog-actions"><button className="quiet-button" onClick={onClose}>Keep drawing</button></div>
  </dialog>
}
