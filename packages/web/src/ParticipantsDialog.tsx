import { useEffect, useRef, useState } from 'react'
import { Users, X } from 'lucide-react'
import { presenceColor, type PeerPresence } from '@meshboard/shared-protocol'
import { displayColor } from './appearance'

export function ParticipantsDialog({ open, displayName, peers, dark, onRename, onClose }: {
  open: boolean; displayName: string; peers: PeerPresence[]; dark: boolean;
  onRename: (name: string) => boolean; onClose: () => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const input = useRef<HTMLInputElement>(null)
  const [name, setName] = useState(displayName)
  const [error, setError] = useState(false)
  const [saved, setSaved] = useState(false)

  useEffect(() => {
    if (open && !dialog.current?.open) {
      setName(displayName); setError(false); setSaved(false)
      dialog.current?.showModal()
      input.current?.focus()
    } else if (!open && dialog.current?.open) dialog.current.close()
  }, [open, displayName])

  return <dialog ref={dialog} id="participants-dialog" className="dialog participants-dialog" aria-labelledby="participants-title" onCancel={onClose} onClose={event => { if (!event.currentTarget.open) onClose() }}>
    <button className="dialog-close" aria-label="Close participants" onClick={onClose}><X size={20} /></button>
    <span className="eyebrow">DRAW TOGETHER</span>
    <h2 id="participants-title">Participants</h2>
    <p className="participants-intro">Choose the name others see beside your cursor.</p>
    <form className="participant-name-form" onSubmit={event => {
      event.preventDefault()
      if (onRename(name)) { setName(name.trim()); setError(false); setSaved(true) }
      else { setError(true); setSaved(false); input.current?.focus() }
    }}>
      <label className="invite-label" htmlFor="participant-name">Your name for this session</label>
      <div className="participant-name-row">
        <input ref={input} id="participant-name" className="participant-name-input" maxLength={32} value={name} autoComplete="off" aria-invalid={error} aria-describedby={error ? 'participant-name-error' : undefined} onChange={event => { setName(event.target.value); setError(false); setSaved(false) }} />
        <button className="primary-button" type="submit">Use name</button>
      </div>
      {error && <p id="participant-name-error" role="alert">Enter a nonempty name of up to 32 characters.</p>}
      <p className="participant-save-status" role="status">{saved ? 'Name updated for this session.' : 'Your name is kept only for this session.'}</p>
    </form>
    <div className="participants-heading"><Users size={16} aria-hidden="true" /><h3>Other participants <span>{peers.length}</span></h3></div>
    {peers.length === 0 && <p className="participants-empty">No one else is connected yet. Use Share to invite someone.</p>}
    <ul className="participants-list" aria-label="Connected participants">{peers.map(peer => <li key={peer.peerId}>
      <span className="participant-color" aria-hidden="true" style={{ backgroundColor: displayColor(presenceColor(peer.peerId), dark) }} />
      <span>{peer.name}</span>
    </li>)}</ul>
    <p className="participants-trust">Names are labels, not verified identities. Everyone with the invite has equal access.</p>
    <div className="dialog-actions"><button className="quiet-button" onClick={onClose}>Back to the board</button></div>
  </dialog>
}
