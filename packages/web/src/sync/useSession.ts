import { useCallback, useEffect, useRef, useState } from 'react'
import { presenceNameSchema, type Cursor, type PeerPresence, type BoardElement } from '@meshboard/shared-protocol'
import { INITIAL_STATUS } from './SessionStatus'
import { CrdtDocument } from './CrdtDocument'
import { decodeSessionKey, newSessionKey } from './FrameCipher'
import type { YWebrtcSession } from './YWebrtcSession'

const ROOM_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i

function readInvite(): { room: string; key: string } | null {
  try {
    const params = new URLSearchParams(location.hash.slice(1))
    const room = params.get('crdt'), key = params.get('key')
    if (params.size !== 2 || !room || !ROOM_ID.test(room) || !key) return null
    decodeSessionKey(key)
    return { room: room.toLowerCase(), key }
  } catch { return null }
}

export function useSession(document: CrdtDocument) {
  const [inviteInfo, setInviteInfo] = useState(readInvite)
  const room = inviteInfo?.room ?? null
  const [revision, setRevision] = useState(0)
  const [status, setStatus] = useState(INITIAL_STATUS)
  const [peers, setPeers] = useState<PeerPresence[]>([])
  const [displayName, setDisplayName] = useState(() => `Guest ${crypto.randomUUID().slice(0, 4).toUpperCase()}`)
  const nameRef = useRef(displayName)
  const [drafts, setDrafts] = useState<Record<string, BoardElement>>({})
  const [error, setError] = useState<string | null>(() => location.hash && !readInvite() ? 'This invite belongs to another protocol or is invalid. Create a new board and share its invite.' : null)
  const session = useRef<YWebrtcSession | null>(null)

  useEffect(() => document.onError(setError), [document])
  useEffect(() => {
    setStatus(INITIAL_STATUS)
    setDrafts({}); setPeers([])
    if (!room) return
    let current: YWebrtcSession | null = null
    let disposed = false
    const onPreview = (id: string, element: BoardElement | null) => {
      if (disposed) return
      setDrafts(previous => {
        const next = { ...previous }
        if (element) next[id] = element
        else delete next[id]
        return next
      })
    }
    const start = async () => {
      // Load the provider when sharing begins.
      const { YWebrtcSession } = await import('./YWebrtcSession')
      if (disposed) return
      current = new YWebrtcSession(room, inviteInfo!.key, document, status => { if (!disposed) setStatus(status) }, onPreview, peers => { if (!disposed) setPeers(peers) }, nameRef.current)
      session.current = current
      await current.start()
    }
    const stop = () => current?.dispose()
    const restore = (event: PageTransitionEvent) => { if (event.persisted) location.reload() }
    window.addEventListener('pagehide', stop)
    window.addEventListener('pageshow', restore)
    void start().catch(() => { if (!disposed) setError('Could not start this session. Please retry.') })
    return () => { disposed = true; window.removeEventListener('pagehide', stop); window.removeEventListener('pageshow', restore); current?.dispose(); session.current = null }
  }, [room, inviteInfo, revision, document])

  useEffect(() => {
    // Navigating to another invite creates a new document, never merges rooms.
    const onHashChange = () => { if (JSON.stringify(readInvite()) !== JSON.stringify(inviteInfo)) location.reload() }
    window.addEventListener('hashchange', onHashChange)
    return () => window.removeEventListener('hashchange', onHashChange)
  }, [inviteInfo])

  const preview = useCallback((element: BoardElement | null) => session.current?.preview(element), [])
  const cursor = useCallback((cursor: Cursor | null) => session.current?.cursor(cursor), [])
  function renameParticipant(name: string) {
    const parsed = presenceNameSchema.safeParse(name.trim())
    if (!parsed.success) return false
    nameRef.current = parsed.data; setDisplayName(parsed.data); session.current?.name(parsed.data); return true
  }
  function share() {
    if (inviteInfo) return inviteInfo
    const id = crypto.randomUUID(), key = newSessionKey()
    const url = new URL(location.href)
    url.hash = new URLSearchParams({ crdt: id, key }).toString()
    history.replaceState(null, '', url)
    setError(null)
    setInviteInfo({ room: id, key })
    return { room: id, key }
  }
  function leave() {
    session.current?.dispose()
    const url = new URL(location.href)
    url.hash = ''
    location.replace(url)
  }
  const invite = room ? new URL(`/#${new URLSearchParams({ crdt: room, key: inviteInfo!.key })}`, location.origin).href : ''
  return { room, invite, inviteInfo, resume: (info: {room: string; key: string}) => {
    if (inviteInfo?.room && inviteInfo.room !== info.room) {
      const name = `Guest ${crypto.randomUUID().slice(0, 4).toUpperCase()}`
      nameRef.current = name; setDisplayName(name)
    }
    session.current?.dispose(); session.current = null
    setPeers([]); setDrafts({}); setStatus(INITIAL_STATUS)
    const url = new URL(location.href)
    url.hash = new URLSearchParams({ crdt: info.room, key: info.key }).toString()
    history.replaceState(null, '', url)
    setInviteInfo({ room: info.room, key: info.key }); setError(null); setRevision(value => value + 1)
  }, status, peers, cursor, displayName, renameParticipant, drafts: Object.values(drafts), preview, share, leave, error: error ?? status.error,
    retry: () => { setError(null); setRevision(value => value + 1) }, dismissError: () => setError(null) }
}
