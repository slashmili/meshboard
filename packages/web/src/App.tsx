import { presenceColor, trimBoardName, generateBoardName, DEFAULT_BOARD_NAME, boardNameSchema } from '@meshboard/shared-protocol'
import { resolveConnector } from './connectors'
import { importImage } from './images'
import { marquee, selectionBounds } from './selection'
import { useEffect, useRef, useState, useSyncExternalStore, type CSSProperties } from 'react'
import { FileDown, MoreHorizontal, ImagePlus, Undo2, Redo2, ArrowDownLeft, ArrowUpRight, Circle, CircleHelp, Eraser, Hand, Minus, Monitor, Moon, Sun, MousePointer2, Type, StickyNote, Pencil, Plus, RotateCcw, Share2, Slash, Square, Trash2, Users, X, type LucideIcon } from 'lucide-react'
import { Element } from './Element'
import { MAX_ZOOM, MIN_ZOOM, hitsElement, type Point, type BoardElement, type Tool } from './board'
import { textElement } from './textElements'
import { useBoard } from './useBoard'
import { CrdtDocument } from './sync/CrdtDocument'
import { useSession } from './sync/useSession'
import { ShareDialog } from './ShareDialog'
import { ParticipantsDialog } from './ParticipantsDialog'
import { SnapshotActions } from './SnapshotActions'
import { newSessionKey } from './sync/FrameCipher'
import { RecoveryDialog } from './RecoveryDialog'
import { THEME_MODES, useTheme, type ThemeMode } from './useTheme'
import { CANVAS, displayColor } from './appearance'
import { choosePdfFile, savePdf } from './savePdf'
import { pdfFilename } from './pdfLayout'

const TOOLS: { id: Tool; label: string; key: string; icon: LucideIcon }[] = [
  { id: 'select', label: 'Select', key: 'V', icon: MousePointer2 },
  { id: 'pen', label: 'Pen', key: 'P', icon: Pencil },
  { id: 'eraser', label: 'Eraser', key: 'E', icon: Eraser },
  { id: 'rectangle', label: 'Rectangle', key: 'R', icon: Square },
  { id: 'ellipse', label: 'Ellipse', key: 'O', icon: Circle },
  { id: 'arrow', label: 'Arrow', key: 'A', icon: ArrowUpRight },
  { id: 'line', label: 'Line', key: 'L', icon: Slash },
  { id: 'text', label: 'Text', key: 'T', icon: Type },
  { id: 'sticky', label: 'Sticky note', key: 'N', icon: StickyNote },
  { id: 'hand', label: 'Pan', key: 'H', icon: Hand },
]
const COLORS = [
  { name: 'Ink', value: '#293b36' },
  { name: 'Fern', value: '#387c59' },
  { name: 'Blue', value: '#4878c8' },
  { name: 'Violet', value: '#9563be' },
  { name: 'Coral', value: '#d76857' },
  { name: 'Amber', value: '#c49226' },
]
const HINTS: Record<Tool, string> = {
  select: 'Click an object or drag a box around several, then drag to move. Shift-click toggles objects. Escape cancels.',
  pen: 'Click and drag to draw. A single click makes a dot.',
  eraser: 'Click or drag across a stroke to erase the whole object.',
  rectangle: 'Drag to draw a rectangle. Hold Shift for a square.',
  ellipse: 'Drag to draw an ellipse. Hold Shift for a circle.',
  arrow: 'Draw from/to an object to attach. Drag an endpoint with Arrow to reconnect or detach. Drag from the tail to the arrowhead. Hold Shift to snap the angle.',
  line: 'Drag to draw a line. Hold Shift to snap the angle.',
  text: 'Click to add text. Click existing text or a note to edit it.',
  sticky: 'Click to add a note. Click existing text or a note to edit it.',
  hand: 'Drag to move around. Pinch with two fingers to zoom.',
}

const THEME_LABELS: Record<ThemeMode, { label: string; icon: LucideIcon }> = {
  system: { label: 'System', icon: Monitor },
  light: { label: 'Light', icon: Sun },
  dark: { label: 'Dark', icon: Moon },
}

export function App() {
  const theme = useTheme()
  const canvas = theme.dark ? CANVAS.dark : CANVAS.light
  const nextTheme = THEME_MODES[(THEME_MODES.indexOf(theme.mode) + 1) % THEME_MODES.length]
  const ThemeIcon = THEME_LABELS[theme.mode].icon
  const [tool, setTool] = useState<Tool>('pen')
  const [color, setColor] = useState(COLORS[0].value)
  const [width, setWidth] = useState(3)
  const [document, setDocument] = useState(() => {
    const next = new CrdtDocument()
    // A loaded invitation is always a join: never compete with its creator's name.
    if (!location.hash) next.initializeName(generateBoardName())
    return next
  })
  const boardName = useSyncExternalStore(document.subscribe, () => document.getMetadata().name ?? DEFAULT_BOARD_NAME)
  const [nameValue, setNameValue] = useState('')
  const [nameError, setNameError] = useState('')
  const nameDialog = useRef<HTMLDialogElement>(null)
  const optionsMenu = useRef<HTMLDetailsElement>(null)
  function editName() {
    setNameValue(boardName); setNameError(''); if (optionsMenu.current) optionsMenu.current.open = false
    nameDialog.current?.showModal()
  }
  function saveName() {
    if (document.rename(nameValue)) nameDialog.current?.close()
    else setNameError('Use a name of 1–60 characters without control characters.')
  }
  const session = useSession(document)
  const previousDocument = useRef(document)
  useEffect(() => {
    const previous = previousDocument.current
    previousDocument.current = document
    if (previous !== document) previous.dispose()
  }, [document])
  const [textEdit, setTextEdit] = useState<{ element: BoardElement; existing: boolean } | null>(null)
  const [textValue, setTextValue] = useState('')
  const [textError, setTextError] = useState('')
  const textDialog = useRef<HTMLDialogElement>(null)
  function editText(at: Point, kind: 'text' | 'sticky') {
    const existing = [...document.getElements()].reverse().find(e => e.text !== undefined && hitsElement(e, at, at, 0))
    setTextEdit({ element: existing ?? textElement(crypto.randomUUID(), kind, at, color, ''), existing: !!existing })
    setTextValue(existing?.text ?? ''); setTextError('')
    textDialog.current?.showModal()
  }
  function saveText() {
    if (!textEdit || !textValue.trim()) return
    if (textEdit.existing && !document.getElements().some(e => e.id === textEdit.element.id)) {
      setTextError('This object was deleted by another participant. Cancel to close.'); return
    }
    const original = textEdit.element
    if (document.put(textElement(original.id, original.type as 'text' | 'sticky', original.points[0], original.color, textValue))) {
      textDialog.current?.close(); setTextEdit(null)
    } else setTextError('Could not save this text. The board may have reached its size limit.')
  }
  const board = useBoard(tool, color, width, document, session.preview, editText)
  const imageInput = useRef<HTMLInputElement>(null)
  const [imageError, setImageError] = useState('')
  const [imageBusy, setImageBusy] = useState(false)
  const [sharing, setSharing] = useState(false)
  const [participantsOpen, setParticipantsOpen] = useState(false)
  const [recovering, setRecovering] = useState(false)
  const [inputCopyStatus, setInputCopyStatus] = useState('')
  const helpDialog = useRef<HTMLDialogElement>(null)
  const clearDialog = useRef<HTMLDialogElement>(null)
  const leaveDialog = useRef<HTMLDialogElement>(null)
  const pdfDialog = useRef<HTMLDialogElement>(null)
  const pdfAbort = useRef<AbortController | null>(null)
  const [pdfBusy, setPdfBusy] = useState(false)
  const [pdfError, setPdfError] = useState('')
  useEffect(() => () => pdfAbort.current?.abort(), [])
  async function downloadPdf() {
    const abort = new AbortController(); pdfAbort.current = abort
    const elements = document.getElements()
    const exportDark = theme.dark
    const filename = pdfFilename(document.getMetadata().name ?? DEFAULT_BOARD_NAME)
    setPdfBusy(true); setPdfError('')
    try {
      const handle = await choosePdfFile(filename)
      const { exportPdf } = await import('./PdfExport')
      const bytes = await exportPdf(elements, abort.signal, exportDark)
      await savePdf(bytes, filename, handle, abort.signal)
      pdfDialog.current?.close()
    } catch (error) {
      if (!abort.signal.aborted && !(error instanceof DOMException && error.name === 'AbortError')) setPdfError(error instanceof Error ? error.message : 'Could not export this board. Try again.')
    } finally { setPdfBusy(false); if (pdfAbort.current === abort) pdfAbort.current = null }
  }

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.target instanceof HTMLElement && (event.target.closest('input, textarea, select, dialog') || event.target.isContentEditable)) return
      if ((event.ctrlKey || event.metaKey) && !event.altKey && ['z', 'y'].includes(event.key.toLowerCase())) {
        event.preventDefault(); board.cancelGesture()
        if (event.shiftKey || event.key.toLowerCase() === 'y') document.redo(); else document.undo()
        return
      }
      if (event.ctrlKey || event.metaKey || event.altKey) return
      const next = TOOLS.find(item => item.key.toLowerCase() === event.key.toLowerCase())
      if (next) {
        board.cancelGesture()
        setTool(next.id)
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [board.cancelGesture, document])

  const { x, y, zoom } = board.view
  const currentTool = TOOLS.find(item => item.id === tool)!
  const drawing = tool !== 'hand' && tool !== 'eraser'
  const remoteDrafts = session.drafts.map(e => resolveConnector(e, document.getElements())).filter((e): e is BoardElement => e !== null).filter(draft => !board.elements.some(element => element.id === draft.id))
  const empty = board.elements.length === 0 && !board.draft && remoteDrafts.length === 0
  const connectionLabel = !session.room ? 'Local only' : session.status.connected ? `${session.status.connected} peer${session.status.connected === 1 ? '' : 's'} connected` : session.status.connecting ? 'Connecting…' : session.status.signaling ? 'Waiting for a peer' : 'Joining…'

  return (
    <main className="app">
      <header className="header">
        <div className="brand" aria-label="Meshboard">
          <img className="brand-mark" src="/meshboard-icon.svg" alt="" data-testid="brand-logo" />
          <span>Meshboard</span>
        </div>
        <span className="header-divider" />
        <button className="board-title" aria-label="Rename board" title={boardName} onClick={editName}>{boardName}<span>A space for ideas</span></button>
        <div className="header-actions">
          <details className="board-options" ref={optionsMenu}>
            <summary aria-label="Board options" title="Board options"><MoreHorizontal size={20} /></summary>
            <div><strong>{boardName}</strong><button onClick={editName}>Rename board</button>
              <SnapshotActions document={document} onClose={() => optionsMenu.current?.querySelector('summary')?.focus()} onOpen={() => { board.cancelGesture(); if (optionsMenu.current) optionsMenu.current.open = false }} onImport={next => {
                // Generate all new session material before replacing any active state.
                const info = { room: crypto.randomUUID(), key: newSessionKey() }
                board.resetView(); textDialog.current?.close(); setTextEdit(null); setTextValue(''); setTextError(''); setImageError('')
                session.resume(info); setDocument(next); setRecovering(false)
              }} />
              <button className="compact-board-action" disabled={imageBusy} onClick={() => { if (optionsMenu.current) optionsMenu.current.open = false; board.cancelGesture(); setRecovering(true) }}>Saved boards</button>
              <button className="compact-board-action" disabled={document.getElements().length === 0} onClick={() => { if (optionsMenu.current) optionsMenu.current.open = false; clearDialog.current?.showModal() }}>Clear board</button>
            </div>
          </details>
          <button className="local-badge participants-button" aria-label="Participants" aria-describedby="participants-connection" aria-haspopup="dialog" aria-controls="participants-dialog" aria-expanded={participantsOpen} title={`Participants · ${connectionLabel}`} onClick={() => { board.cancelGesture(); session.cursor(null); setParticipantsOpen(true) }}>
            <Users size={16} aria-hidden="true" /><span id="participants-connection" className="participant-connection" role="status" data-testid="connection-status">{connectionLabel}</span>
          </button>
          <button className="quiet-button recovery-button" aria-label="Saved boards" disabled={imageBusy} onClick={() => { board.cancelGesture(); setRecovering(true) }}><RotateCcw size={16} /><span>Saved boards</span></button>
          <button className="primary-button share-button" aria-label="Share board" onClick={() => { session.share(); setSharing(true) }}><Share2 size={15} /><span>Share</span></button>
          <button className="quiet-button clear-button" aria-label="Clear board" disabled={document.getElements().length === 0} onClick={() => clearDialog.current?.showModal()}><Trash2 size={16} /><span>Clear board</span></button>
        </div>
      </header>

      {board.inputTrace && <details open className="input-diagnostics" data-testid="input-diagnostics">
        <summary>Input diagnostics</summary>
        <p>Event metadata only. Kept in memory until this page closes.</p>
        <pre>{board.inputTrace.join('\n') || 'Draw one stroke, then copy the trace.'}</pre>
        <button type="button" onClick={async () => {
          try { await navigator.clipboard.writeText(board.inputTrace!.join('\n')); setInputCopyStatus('Copied') }
          catch { setInputCopyStatus('Could not copy. Select the trace text to copy it.') }
        }}>Copy input trace</button>
        {inputCopyStatus && <p role="status">{inputCopyStatus}</p>}
      </details>}

      <section className="workspace" aria-label="Whiteboard workspace">
        <input ref={imageInput} type="file" accept="image/png,image/jpeg" aria-label="Image file" hidden onChange={async event => {
          const file = event.target.files?.[0]; event.target.value = ''
          if (!file) return
          setImageBusy(true); setImageError(''); board.cancelGesture()
          try {
            const canvas = window.document.querySelector('[aria-label="Drawing canvas"]')!.getBoundingClientRect()
            const element = await importImage(file, {x:(canvas.width/2-board.view.x)/board.view.zoom,y:(canvas.height/2-board.view.y)/board.view.zoom})
            if (!document.put(element)) setImageError('Could not insert image. This board has reached its size or image limit.')
          } catch { setImageError('Cannot insert this image. Choose a valid PNG or JPEG up to 512 KiB and 1024 × 1024 pixels.') }
          finally { setImageBusy(false) }
        }} />
        {imageError && <div className="connection-error" role="alert">{imageError}<button onClick={() => setImageError('')}>Dismiss</button></div>}
        {session.error && <div className="connection-error" role="alert"><span>{session.error}</span>{session.room && <button onClick={session.retry}>Retry</button>}</div>}
        <div className="canvas-surface">
          <svg ref={board.svgRef} className={`canvas ${board.spaceDown || tool === 'hand' ? 'canvas-pan' : tool === 'eraser' ? 'canvas-eraser' : ''}`} aria-label="Drawing canvas" aria-describedby="canvas-instructions" tabIndex={0} {...board.pointerHandlers} onPointerMove={event => {
            board.pointerHandlers.onPointerMove(event)
            if (event.pointerType === 'touch') { session.cursor(null); return }
            const bounds = event.currentTarget.getBoundingClientRect()
            session.cursor({ x: (event.clientX - bounds.left - x) / zoom, y: (event.clientY - bounds.top - y) / zoom })
          }} onPointerLeave={() => session.cursor(null)} onPointerCancel={event => { board.pointerHandlers.onPointerCancel(event); session.cursor(null) }} onContextMenu={event => event.preventDefault()}>
            <defs><pattern id="grid" width={24 * zoom} height={24 * zoom} patternUnits="userSpaceOnUse" x={x} y={y}><circle cx={1} cy={1} r={0.8} fill={canvas.grid} /></pattern></defs>
            <rect width="100%" height="100%" fill="url(#grid)" pointerEvents="none" />
            <g transform={`translate(${x} ${y}) scale(${zoom})`} pointerEvents="none" data-testid="drawing-elements">
              {board.elements.map(element => <Element key={element.id} element={element} dark={theme.dark} />)}
              {board.draft && <Element element={board.draft} dark={theme.dark} />}
            </g>
              {tool === 'arrow' && <g transform={`translate(${x} ${y}) scale(${zoom})`} pointerEvents="none" data-testid="connector-handles">{board.elements.filter(e=>e.type==='arrow').flatMap(e=>e.points.map((p,i)=><circle key={e.id+i} cx={p.x} cy={p.y} r={4/zoom} fill={canvas.paper} stroke={canvas.handle} strokeWidth={1/zoom}/>))}</g>}
            {tool === 'select' && <g transform={`translate(${x} ${y}) scale(${zoom})`} pointerEvents="none" data-testid="selection-overlay">
              {board.elements.filter(e => board.selection.ids.includes(e.id)).map(e => {
                const box = selectionBounds(e), padding = 4 / zoom
                return <rect key={e.id} x={box.x-padding} y={box.y-padding} width={box.width+2*padding} height={box.height+2*padding} fill="none" stroke={canvas.selection} strokeWidth={1.5 / zoom} strokeDasharray={`${5 / zoom} ${3 / zoom}`} />
              })}
              {marquee(board.selection) && <rect {...marquee(board.selection)!} fill={`${canvas.selection}15`} stroke={canvas.selection} strokeWidth={1 / zoom} />}
            </g>}
            <g transform={`translate(${x} ${y}) scale(${zoom})`} pointerEvents="none" opacity={0.65} data-testid="remote-drafts">{remoteDrafts.map(element => <Element key={element.id} element={element} dark={theme.dark} />)}</g>
            <g pointerEvents="none" data-testid="remote-cursors">{session.peers.filter(peer => peer.cursor).map(peer => <g key={peer.peerId} transform={`translate(${peer.cursor!.x * zoom + x} ${peer.cursor!.y * zoom + y})`}>
              <path d="M0 0L4 16L8 10L14 8Z" fill={displayColor(presenceColor(peer.peerId), theme.dark)} stroke={canvas.paper} strokeWidth={1.5} />
              <text x={13} y={23} fontSize={12} fontWeight={600} fill={displayColor(presenceColor(peer.peerId), theme.dark)} stroke={canvas.paper} strokeWidth={3} paintOrder="stroke">{peer.name}</text>
            </g>)}</g>
          </svg>
        </div>

        <div className="tool-panel" role="toolbar" aria-label="Drawing tools">
          {TOOLS.map(({ id, label, key, icon: Icon }) => <div key={id} className={id === 'hand' ? 'tool-item tool-item-separated' : 'tool-item'}>
            <button className={`tool-button ${tool === id ? 'selected' : ''}`} aria-label={`${label} (${key})`} aria-pressed={tool === id} title={`${label} (${key})`} onClick={() => { board.cancelGesture(); setTool(id) }}><Icon size={21} strokeWidth={1.7} /><span className="tool-key">{key}</span></button>
          </div>)}
        </div>

        <aside className="style-panel" aria-label="Stroke style">
          <div className="panel-caption">STROKE</div>
          <div className="color-options" role="radiogroup" aria-label="Stroke color">
            {COLORS.map(item => <button key={item.name} className={`color-button ${color === item.value ? 'active' : ''}`} role="radio" aria-checked={color === item.value} aria-label={item.name} title={item.name} disabled={!drawing} onClick={() => setColor(item.value)} style={{ '--swatch': displayColor(item.value, theme.dark) } as CSSProperties}><span /></button>)}
          </div>
          <div className="width-options" role="radiogroup" aria-label="Stroke width">
            {[{ value: 2, name: 'Fine' }, { value: 3, name: 'Medium' }, { value: 6, name: 'Bold' }].map(item => <button key={item.value} className={width === item.value ? 'active' : ''} role="radio" aria-checked={width === item.value} aria-label={`${item.name} stroke`} title={`${item.name} stroke`} disabled={!drawing || tool === 'text' || tool === 'sticky'} onClick={() => setWidth(item.value)}><span style={{ height: item.value }} /></button>)}
          </div>
        </aside>

        {empty && <div className="empty-state" aria-hidden="true">
          <div className="idea-sketch">
            <svg viewBox="0 0 180 116" fill="none"><path d="M35 37 94 26l10 62-61 8z" fill="#e3eddc" stroke="#77946d" strokeWidth="1.5" strokeLinejoin="round" /><path d="m67 18 62 8-8 64-62-8z" fill="#f8f9f2" stroke="#49745b" strokeWidth="1.8" strokeLinejoin="round" /><path d="m79 45 30 4M77 55l22 3M76 65l28 3" stroke="#7d9674" strokeWidth="2" strokeLinecap="round" /><path d="m133 67 14-12 5 7-13 12-9 3z" fill="#d6eca2" stroke="#49745b" strokeWidth="1.6" strokeLinejoin="round" /><path d="m143 31 4-7m5 13 8-1M36 70l-8 3M45 19l-5-6" stroke="#8ba273" strokeWidth="1.7" strokeLinecap="round" /></svg>
          </div>
          <span className="eyebrow">A LITTLE SPACE. ENDLESS POSSIBILITIES.</span>
          <h1>What’s on your mind?</h1>
          <p>A rough sketch. A big idea. A place to start.<br />Pick a tool and make it yours.</p>
          <span className="start-hint"><currentTool.icon size={14} /> {tool === 'pen' ? 'Your pen is ready' : `${currentTool.label} selected`}</span>
        </div>}

        <div className="session-note"><span className="note-dot" /><span>{session.room ? 'Shared live. Never saved.' : 'Just this tab, just for now.'}<br /><strong>{session.room ? 'Gone when everyone leaves.' : 'Refreshing clears your board.'}</strong></span></div>

        <div className="canvas-footer">
          <div className="zoom-panel" role="group" aria-label="Canvas view">
            <button aria-label="Zoom out" title="Zoom out" disabled={zoom <= MIN_ZOOM} onClick={() => board.zoomBy(1 / 1.2)}><Minus size={17} /></button>
            <span className="zoom-value" aria-live="polite">{Math.round(zoom * 100)}%</span>
            <button aria-label="Zoom in" title="Zoom in" disabled={zoom >= MAX_ZOOM} onClick={() => board.zoomBy(1.2)}><Plus size={17} /></button>
            <span className="zoom-divider" />
            <button aria-label="Reset view" title="Reset view to 100% and original position" onClick={board.resetView}><RotateCcw size={15} /></button>
          </div>
          <div className="zoom-panel" role="group" aria-label="Edit history">
            <button aria-label="Export PDF" title="Export board as PDF" disabled={imageBusy} onClick={() => { board.cancelGesture(); setPdfError(''); pdfDialog.current?.showModal() }}><FileDown size={17} /></button>
            <button aria-label="Insert image" title="Insert PNG or JPEG" disabled={imageBusy} onClick={() => imageInput.current?.click()}><ImagePlus size={17} /></button>
            <button className="quiet-button history-button" aria-label="Undo" title="Undo (Ctrl/⌘ Z)" disabled={!document.canUndo} onClick={() => { board.cancelGesture(); document.undo() }}><Undo2 size={17} /></button>
            <button className="quiet-button history-button" aria-label="Redo" title="Redo (Ctrl/⌘ Shift Z)" disabled={!document.canRedo} onClick={() => { board.cancelGesture(); document.redo() }}><Redo2 size={17} /></button>
          </div>
          <div className="footer-end">
            <button className="help-button" aria-label={`Appearance: ${THEME_LABELS[theme.mode].label}. Switch to ${THEME_LABELS[nextTheme].label}`} title={`Appearance: ${THEME_LABELS[theme.mode].label} (click for ${THEME_LABELS[nextTheme].label})`} data-testid="appearance-toggle" onClick={() => theme.setMode(nextTheme)}><ThemeIcon size={18} /></button>
            <button className="help-button" aria-label="Help and keyboard shortcuts" title="Help and keyboard shortcuts" onClick={() => helpDialog.current?.showModal()}><CircleHelp size={20} /></button>
          </div>
        </div>
      </section>

      <footer className="status-bar">
        <div id="canvas-instructions"><span className="active-tool">{board.spaceDown ? 'Pan' : currentTool.label}</span><span className="tool-hint">{board.spaceDown ? 'Drag to move around the board.' : HINTS[tool]}</span></div>
        <span className="checkpoint-label" data-testid="connection-route">{session.status.connected ? session.status.relay ? 'VIA RELAY' : 'DIRECT CONNECTION' : 'DRAW TOGETHER'} <span>/</span> 02</span>
      </footer>

      <dialog ref={nameDialog} className="dialog" aria-labelledby="board-name-title">
        <h2 id="board-name-title">Rename board</h2>
        <form onSubmit={event => { event.preventDefault(); saveName() }}>
          <label className="invite-label" htmlFor="board-name">Board name</label>
          <input id="board-name" autoFocus type="text" value={nameValue} onChange={event => { setNameValue(event.target.value); setNameError('') }} aria-describedby="board-name-help" />
          <p id="board-name-help">1–60 characters. Shared with everyone on this board.</p>
          {nameError && <p role="alert">{nameError}</p>}
          <div className="dialog-actions"><button type="button" className="quiet-button" onClick={() => nameDialog.current?.close()}>Cancel</button><button className="primary-button" disabled={!boardNameSchema.safeParse(trimBoardName(nameValue)).success}>Save name</button></div>
        </form>
      </dialog>
      <dialog ref={pdfDialog} className="dialog" aria-labelledby="pdf-title" onCancel={() => pdfAbort.current?.abort()}>
        <h2 id="pdf-title">Export board as PDF</h2>
        <p>Save the current board in your current appearance. A4 landscape pages keep text at its original size; larger boards continue across pages from left to right, then top to bottom.</p>
        <p>Includes committed drawings only. Text is a high-resolution image. Nothing is uploaded.</p>
        {pdfError && <p role="alert">{pdfError}</p>}
        {pdfBusy && <p role="status">Preparing PDF…</p>}
        <div className="dialog-actions"><button className="quiet-button" onClick={() => { pdfAbort.current?.abort(); pdfDialog.current?.close() }}>Cancel</button><button className="primary-button" disabled={pdfBusy} onClick={() => { void downloadPdf() }}>Save PDF</button></div>
      </dialog>
      {/* A delayed close event from the previous edit must not clear a newly opened editor. */}
      <dialog ref={textDialog} className="dialog" aria-labelledby="text-editor-title" onClose={event => { if (!event.currentTarget.open) setTextEdit(null) }}>
        <h2 id="text-editor-title">{textEdit?.element.type === 'sticky' ? 'Sticky note' : 'Text box'}</h2>
        <label className="invite-label" htmlFor="board-text">Text</label>
        <textarea id="board-text" autoFocus maxLength={500} rows={6} value={textValue} onChange={e => setTextValue(e.target.value)} />
        {textError && <p role="alert">{textError}</p>}
        <div className="dialog-actions"><button className="quiet-button" onClick={() => textDialog.current?.close()}>Cancel</button><button className="primary-button" disabled={!textValue.trim() || !!textError} onClick={saveText}>Save text</button></div>
      </dialog>
      <dialog ref={helpDialog} className="dialog help-dialog" aria-labelledby="help-title">
        <button className="dialog-close" aria-label="Close help" onClick={() => helpDialog.current?.close()}><X size={20} /></button>
        <span className="eyebrow">MAKE YOURSELF AT HOME</span>
        <h2 id="help-title">A few handy shortcuts</h2>
        <label className="theme-control">Appearance <select aria-label="Appearance" value={theme.mode} onChange={event => theme.setMode(event.target.value as ThemeMode)}><option value="system">System</option><option value="light">Light</option><option value="dark">Dark</option></select></label>
        <div className="shortcuts">{TOOLS.map(item => <div key={item.id}><span>{item.label}</span><kbd>{item.key}</kbd></div>)}<div><span>Undo / redo</span><kbd>Ctrl/⌘ Z / Shift Z</kbd></div><div><span>Temporary pan</span><kbd>Space + drag</kbd></div><div><span>Square, circle, snapped line</span><kbd>Shift + drag</kbd></div></div>
        <p>Scroll to pan. Use Ctrl/⌘ + scroll to zoom, or pinch with two fingers on a touch screen. The eraser removes whole strokes and shapes.</p>
        <div className="local-notice"><strong>A board that lives in the moment</strong><p>Use Share to invite another browser. Strokes and erasing sync live. Refreshing a shared board restores it from a connected participant; once everyone leaves, it is gone. Invites authenticate peers and board traffic is end-to-end encrypted. Anyone with the link can read and edit the board.</p></div>
        <button className="primary-button" onClick={() => helpDialog.current?.close()}>Back to the board <ArrowUpRight size={17} /></button>
      </dialog>

      <dialog ref={clearDialog} className="dialog" aria-labelledby="clear-title">
        <span className="eyebrow">A FRESH START</span>
        <h2 id="clear-title">Clear this board?</h2>
        <p>{session.room ? 'This removes the strokes and shapes you currently see for everyone on the board.' : 'This removes all your strokes and shapes.'} There’s no undo in this version.</p>
        <div className="dialog-actions"><button className="quiet-button" autoFocus onClick={() => clearDialog.current?.close()}><ArrowDownLeft size={16} /> Keep drawing</button><button className="danger-button" onClick={() => { board.clear(); clearDialog.current?.close() }}>Clear board</button></div>
      </dialog>
      <ParticipantsDialog open={participantsOpen} displayName={session.displayName} peers={session.peers} dark={theme.dark} onRename={session.renameParticipant} onClose={() => setParticipantsOpen(false)} />
      <RecoveryDialog open={recovering} onClose={() => setRecovering(false)} document={document} session={session} onResume={(next, info) => {
        board.resetView(); textDialog.current?.close(); setTextEdit(null); setTextValue(''); setTextError(''); setImageError('')
        setParticipantsOpen(false); setDocument(next); session.resume({room: info.room, key: info.key}); setRecovering(false)
      }} />
      <ShareDialog open={sharing} invite={session.invite} onClose={() => setSharing(false)} onLeave={() => { setSharing(false); leaveDialog.current?.showModal() }} />
      <dialog ref={leaveDialog} className="dialog" aria-labelledby="leave-title">
        <span className="eyebrow">UNTIL NEXT TIME</span><h2 id="leave-title">Leave this board?</h2>
        <p>Unsaved changes are discarded. A remembered board remains on this device until you delete its saved copy. Other participants can keep drawing.</p>
        <div className="dialog-actions"><button className="quiet-button" autoFocus onClick={() => leaveDialog.current?.close()}>Stay here</button><button className="danger-button" onClick={session.leave}>Leave board</button></div>
      </dialog>
    </main>
  )
}
