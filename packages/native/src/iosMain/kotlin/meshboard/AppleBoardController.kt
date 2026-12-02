package meshboard
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.io.encoding.Base64
import meshboard.crdt.CachedCrdtBoard
import meshboard.crdt.CrdtBoard
import platform.Foundation.NSUUID
import platform.Foundation.timeIntervalSince1970
/** Implemented by the Swift host. All calls and callbacks run on the main thread. */
interface AppleNetwork {
    fun listen(events: AppleNetworkEvents?)
    fun normalizeOrigin(value: String): String?
    fun start(origin: String, room: String, key: String)
    fun newKey(): String
    fun stop()
    fun reject(peer: String)
    fun qrPng(value: String): String
    fun peerId(): String = ""
    fun sendBinary(peer: String, base64: String): Boolean = false
}
interface AppleNetworkEvents {
    fun signaling(active: Boolean, error: String?)
    fun opened(peer: String)
    fun closed(peer: String)
    fun route(peer: String, relayed: Boolean)
    fun receivedBinary(peer: String, base64: String)
}
/** Shared wire codec/document, with Apple WebRTC and URLSession owned by Swift. */
class AppleBoardController(private val network: AppleNetwork, private val crdtFactory: () -> CrdtBoard = appleCrdtFactory(), recoveryStorage: RecoveryStorage = AppleRecoveryStorage()) : BoardController, AppleNetworkEvents {
    // Presence and connection reports reuse the decoded board until the document changes.
    private var crdt: CrdtBoard = CachedCrdtBoard(crdtFactory()).also { it.initializeName(generateBoardName()) }
    private val recoverySession = NativeRecoverySession(recoveryStorage, crdtFactory, ::parseInvite) { (platform.Foundation.NSDate().timeIntervalSince1970 * 1000).toLong() }
    private val elements get() = crdt.elements()
    private fun resetDocument() { crdt.close(); crdt = CachedCrdtBoard(crdtFactory()) }
    private val mutable = MutableStateFlow(BoardState())
    override val state = mutable.asStateFlow()
    private val yReceivers = mutableMapOf<String, YWire.Receiver>()
    private var awareness = YAwareness()
    private val localPresence = LocalPresence()
    private var awarenessJob: Job? = null
    private val previews = mutableMapOf<String, BoardElement>()
    private val relayed = mutableSetOf<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var previewJob: Job? = null
    private var pending: BoardElement? = null
    private var origin = ""
    private var room = ""
    private var sessionKey = ""
    init { mutable.value = BoardState(recovery = recoverySession.state, boardName = crdt.metadata().name ?: DEFAULT_BOARD_NAME); network.listen(this) }
    override fun refreshSavedBoards() { recoverySession.refresh(); report() }
    override fun rememberBoard(origin: String) { share(origin); recoverySession.remember(mutable.value.invite, crdt); report() }
    override fun deleteSavedBoard(id: String) { recoverySession.delete(id); report() }
    override fun stopRecovery() { recoverySession.stop() }
    override suspend fun resumeSavedBoard(id: String): Boolean {
        var prepared: CrdtBoard? = null
        var installed = false
        return try {
            val (record, next) = recoverySession.prepare(id); prepared = next
            val (base, roomId, key) = parseInvite(record.invite)
            currentCoroutineContext().ensureActive()
            recoverySession.stop(); disconnect()
            crdt.close(); crdt = next; prepared = null; installed = true; sessionKey = key
            recoverySession.resumed(record.invite, crdt)
            mutable.value = BoardState(invite = record.invite, recovery = recoverySession.state)
            begin(base, roomId, true); report(); true
        } catch (cancelled: CancellationException) { prepared?.close(); throw cancelled }
        catch (_: Exception) {
            prepared?.close()
            if (installed) report("Board restored. The connection could not start; retry from Session details.")
            else { recoverySession.failedResume(); report() }
            installed
        }
    }
    override fun rename(name: String) = attempt { local { rename(name) } }
    override fun newId() = NSUUID().UUIDString.lowercase()
    private fun report(error: String? = mutable.value.error) {
        recoverySession.checkpoint(mutable.value.invite, crdt)
        val history = crdt.history()
        mutable.value = mutable.value.copy(recovery = recoverySession.state, localName = localPresence.name, boardName = crdt.metadata().name ?: DEFAULT_BOARD_NAME, canUndo = history.first, canRedo = history.second, elements = elements, previews = previews.values.toList(),
        participants = awareness.participants().filter { it.peerId in yReceivers },
        connected = yReceivers.size, relayed = relayed.size, error = error)
    }
    private fun attempt(block: () -> Unit) {
        try { block() } catch (e: Exception) { report(e.message ?: "The connection could not complete.") }
    }
    override fun put(element: BoardElement) = attempt {
        Wire.element(Wire.elementJson(element)); local { put(element) }
    }
    override fun remove(ids: List<String>) = attempt { if (ids.isNotEmpty()) local { removeAll(ids) } }
    override fun move(ids: List<String>, delta: Point) = attempt {
        if (delta.x != 0.0 || delta.y != 0.0) {
            val before = crdt.stateVector()
            crdt.move(ids, delta)
            report(); broadcastY(YWire.sync(2, crdt.update(before)))
        }
    }
    override fun undo() = attempt {
        val before = crdt.stateVector(); crdt.undo()
        report(); broadcastY(YWire.sync(2, crdt.update(before)))
    }
    override fun redo() = attempt {
        val before = crdt.stateVector(); crdt.redo()
        report(); broadcastY(YWire.sync(2, crdt.update(before)))
    }
    private fun local(change: CrdtBoard.() -> Unit) {
        val board = crdt
        val before = board.stateVector()
        board.change()
        report(); broadcastY(YWire.sync(2, board.update(before)))
    }
    private fun publishPresence() {
        val peer = network.peerId()
        if (peer.isNotEmpty()) broadcastY(localPresence.frame(awareness, peer, pending))
    }
    private fun queuePresence(immediate: Boolean = false) {
        if (immediate) { previewJob?.cancel(); previewJob = null; publishPresence() }
        else if (previewJob == null) previewJob = scope.launch { delay(50); previewJob = null; publishPresence() }
    }
    override fun setDisplayName(name: String) {
        if (localPresence.rename(name)) { report(); queuePresence(immediate = true) }
    }
    override fun cursor(point: Point?) {
        if (localPresence.move(point)) queuePresence(immediate = point == null)
    }
    override fun preview(element: BoardElement?) {
        pending = element; queuePresence(immediate = element == null)
    }
    override fun share(origin: String) = attempt {
        if (room.isEmpty()) {
            val base = requireNotNull(network.normalizeOrigin(origin)) { "Enter an HTTPS app address (HTTP is allowed only for localhost)." }
            sessionKey = network.newKey(); SecureWire.decodeKey(sessionKey)
            begin(base, newId(), true)
        }
    }
    private fun parseInvite(invite: String) = parseEncryptedInvite(invite) {
        requireNotNull(network.normalizeOrigin(it)) { "Enter a valid HTTPS board invite." }
    }
    override suspend fun importSnapshot(snapshot: BoardSnapshot, origin: String): Boolean {
        var prepared: CrdtBoard? = null
        try {
            val base = requireNotNull(network.normalizeOrigin(origin))
            val key = network.newKey(); SecureWire.decodeKey(key)
            val id = newId()
            prepared = CachedCrdtBoard(snapshotDocument(snapshot, crdtFactory))
            kotlin.coroutines.coroutineContext.ensureActive()
            stopRecovery()
            disconnect()
            crdt.close(); crdt = prepared; prepared = null
            sessionKey = key
            try { begin(base, id, true) } catch (_: Exception) { report("The imported board is open, but its connection could not start. Retry sharing.") }
            return true
        } catch (e: CancellationException) { prepared?.close(); throw e }
        catch (_: Exception) { prepared?.close(); return false }
    }
    override fun validInvite(invite: String): Boolean = try { parseInvite(invite); true } catch (_: IllegalArgumentException) { false }
    override fun join(invite: String) = attempt {
        val (base, id, key) = parseInvite(invite)
        recoverySession.stop()
        sessionKey = key
        begin(base, id, false)
    }
    override fun retry() { if (room.isNotEmpty()) begin(origin, room, true) }
    private fun begin(base: String, id: String, keep: Boolean) {
        if (room != id && (!keep || room.isNotEmpty())) localPresence.reset()
        disconnect(); if (!keep) resetDocument()
        origin = base; room = id
        mutable.value = BoardState(recovery = recoverySession.state, localName = localPresence.name, boardName = crdt.metadata().name ?: DEFAULT_BOARD_NAME, elements = elements, canUndo = crdt.history().first, canRedo = crdt.history().second, invite = "$base/#crdt=$id&key=$sessionKey")
        network.start(base, id, sessionKey)
        awareness = YAwareness(); localPresence.frame(awareness, network.peerId(), null)
        awarenessJob = scope.launch {
            while (isActive) {
                delay(10_000)
                reconcile()
                awareness.expire()?.let(::broadcastY)
                previews.clear(); previews.putAll(awareness.previews()); report()
                publishPresence()
            }
        }
    }
    // Re-request missing state even when an authenticated channel stays open.
    internal fun reconcile() { broadcastY(YWire.sync(0, crdt.stateVector())) }
    override fun leave() { recoverySession.stop(); disconnect(); localPresence.reset(); room = ""; sessionKey = ""; resetDocument(); crdt.initializeName(generateBoardName()); mutable.value = BoardState(recovery = recoverySession.state, boardName = crdt.metadata().name ?: DEFAULT_BOARD_NAME) }
    private fun disconnect() {
        localPresence.clear()
        previewJob?.cancel(); previewJob = null; pending = null
        awarenessJob?.cancel(); awarenessJob = null
        network.stop(); yReceivers.clear(); previews.clear(); relayed.clear()
    }
    fun close() { disconnect(); crdt.close(); network.listen(null); scope.cancel() }
    override fun signaling(active: Boolean, error: String?) {
        mutable.value = mutable.value.copy(signaling = active); report(error)
    }
    override fun opened(peer: String) {
        if (peer in yReceivers) return
        val board = crdt
        run {
            yReceivers[peer] = YWire.Receiver()
            sendY(peer, YWire.sync(0, board.stateVector()))
            sendY(peer, awareness.all()); sendY(peer, byteArrayOf(3))
        }
        report(null)
    }
    override fun closed(peer: String) {
        yReceivers.remove(peer); previews.remove(peer); relayed.remove(peer)
        awareness.expire(peer)?.let(::broadcastY)
        previews.clear(); previews.putAll(awareness.previews())
        report()
    }
    override fun route(peer: String, relayed: Boolean) {
        if (peer !in yReceivers) return
        if (relayed) this.relayed.add(peer) else this.relayed.remove(peer)
        report()
    }
    override fun receivedBinary(peer: String, base64: String) {
        try {
            val board = crdt
            val receiver = yReceivers[peer] ?: return
            require(base64.length <= (YWire.MAX_MESSAGE + 2) / 3 * 4)
            val bytes = Base64.decode(base64)
            val message = receiver.accept(bytes) ?: return
            val reader = YWire.Reader(message)
            when (reader.uint()) {
                0L -> {
                    val step = reader.uint(); val update = reader.bytes(); reader.end()
                    when (step) {
                        0L -> sendY(peer, YWire.sync(1, board.update(update)))
                        1L, 2L -> { board.apply(update); report() }
                        else -> error("Invalid Yjs sync step")
                    }
                }
                1L -> {
                    val update = reader.bytes(); reader.end()
                    awareness.receive(update, peer)?.let(::broadcastY)
                    previews.clear(); previews.putAll(awareness.previews()); report()
                }
                3L -> { reader.end(); sendY(peer, awareness.all()) }
                else -> error("Unsupported y-webrtc message")
            }
        } catch (_: Exception) {
            network.reject(peer); closed(peer)
            report("A peer sent invalid or oversized drawing data. Its connection was closed.")
        }
    }
    private fun broadcastY(bytes: ByteArray) { yReceivers.keys.toList().forEach { sendY(it, bytes) } }
    private fun sendY(peer: String, bytes: ByteArray) {
        try {
            require(bytes.size <= YWire.MAX_MESSAGE)
            val frames = YWire.frames(bytes)
            for (frame in frames) check(network.sendBinary(peer, Base64.encode(frame)))
        } catch (_: Exception) { network.reject(peer); closed(peer); report("A peer could not keep up. Retry the connection.") }
    }
}
