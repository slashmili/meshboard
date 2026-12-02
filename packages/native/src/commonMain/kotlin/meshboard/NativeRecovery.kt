package meshboard

import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import meshboard.crdt.CachedCrdtBoard
import meshboard.crdt.CrdtBoard

private const val MAX_RECOVERY_STATE = 2 * 1024 * 1024
const val MAX_RECOVERY_RECORD = 3 * 1024 * 1024
private val recoveryId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")

data class SavedBoard(val id: String, val name: String, val savedAt: Long, val damaged: Boolean = false)
data class RecoveryState(val entries: List<SavedBoard> = emptyList(), val enabled: Boolean = false, val error: String? = null)
data class RecoveryCheckpoint(val invite: String, val state: ByteArray, val savedAt: Long)

/** Device-local only. update must serialize read/modify/atomic replacement for an id. */
interface RecoveryStorage {
    fun ids(): List<String>
    fun read(id: String): String?
    fun update(id: String, change: (String?) -> String?)
}

class MemoryRecoveryStorage : RecoveryStorage {
    private val values = mutableMapOf<String, String>()
    override fun ids() = values.keys.toList()
    override fun read(id: String) = values[id]
    override fun update(id: String, change: (String?) -> String?) { change(values[id])?.let { values[id] = it } ?: values.remove(id) }
}

/** Stores only the invite and full CRDT history; never transport/presence/cipher state. */
class NativeRecoverySession(
    private val storage: RecoveryStorage,
    private val factory: () -> CrdtBoard,
    private val parseInvite: (String) -> Triple<String, String, String>,
    private val now: () -> Long,
) {
    var state = RecoveryState(); private set
    private var enabledInvite: String? = null
    private var lastBoard: CrdtBoard? = null
    private var lastRevision: Long? = null
    fun stop() { enabledInvite = null; lastBoard = null; lastRevision = null; state = state.copy(enabled = false) }
    private fun decode(raw: String): RecoveryCheckpoint {
        require(raw.length <= MAX_RECOVERY_RECORD)
        val json = Json.parseToJsonElement(raw).jsonObject
        require(json.keys == setOf("version", "invite", "state", "savedAt"))
        val version = json.getValue("version").jsonPrimitive
        require(!version.isString && version.int == 1)
        val invite = json.getValue("invite").jsonPrimitive.let { require(it.isString); it.content }
        parseInvite(invite)
        val encoded = json.getValue("state").jsonPrimitive.let { require(it.isString); it.content }
        require(encoded.length <= (MAX_RECOVERY_STATE + 2) / 3 * 4)
        val bytes = Base64.decode(encoded)
        require(bytes.size <= MAX_RECOVERY_STATE && Base64.encode(bytes) == encoded)
        val timestamp = json.getValue("savedAt").jsonPrimitive
        require(!timestamp.isString)
        val time = timestamp.long.also { require(it >= 0) }
        return RecoveryCheckpoint(invite, bytes, time)
    }
    private fun encode(record: RecoveryCheckpoint): String {
        require(record.state.size <= MAX_RECOVERY_STATE)
        return buildJsonObject {
            put("version", 1); put("invite", record.invite); put("state", Base64.encode(record.state)); put("savedAt", record.savedAt)
        }.toString().also { require(it.length <= MAX_RECOVERY_RECORD) }
    }
    fun prepare(id: String): Pair<RecoveryCheckpoint, CrdtBoard> {
        require(recoveryId.matches(id))
        val record = decode(requireNotNull(storage.read(id)))
        require(parseInvite(record.invite).second == id)
        val board = CachedCrdtBoard(factory())
        try {
            board.apply(record.state)
            board.elements().mapNotNull { it.image }.distinct().forEach { decodeBoardImage(imageBytes(it)) }
            return record to board
        }
        catch (error: Exception) { board.close(); throw error }
    }
    fun refresh() {
        try {
            val entries = storage.ids().filter(recoveryId::matches).map { id ->
                try {
                    val (record, board) = prepare(id)
                    try { SavedBoard(id, board.metadata().name ?: DEFAULT_BOARD_NAME, record.savedAt) } finally { board.close() }
                } catch (_: Exception) { SavedBoard(id, "Damaged saved board", 0, true) }
            }.sortedByDescending { it.savedAt }
            state = state.copy(entries = entries, error = null)
        } catch (_: Exception) { state = state.copy(error = "Saved boards could not be read. Your active board is unchanged.") }
    }
    fun remember(invite: String, board: CrdtBoard) {
        try {
            save(invite, board, create = true)
            enabledInvite = invite; lastBoard = board; lastRevision = (board as? CachedCrdtBoard)?.revision
            state = state.copy(enabled = true, error = null); refresh()
        } catch (_: Exception) { state = state.copy(error = "This board could not be saved. Your active board and previous saved copy are unchanged.") }
    }
    fun resumed(invite: String, board: CrdtBoard) { enabledInvite = invite; lastBoard = board; lastRevision = (board as? CachedCrdtBoard)?.revision; state = state.copy(enabled = true, error = null); refresh() }
    fun checkpoint(invite: String, board: CrdtBoard) {
        if (enabledInvite != invite) return
        val revision = (board as? CachedCrdtBoard)?.revision
        if (lastBoard === board && revision != null && revision == lastRevision) return
        try {
            if (!save(invite, board, create = false)) { stop(); refresh(); return }
            lastBoard = board; lastRevision = revision
            state = state.copy(error = null)
        } catch (_: Exception) { state = state.copy(error = "This board could not be saved. Your active board and previous saved copy are unchanged.") }
    }
    private fun save(invite: String, board: CrdtBoard, create: Boolean): Boolean {
        val id = parseInvite(invite).second
        val update = board.update()
        var saved: SavedBoard? = null
        storage.update(id) { previous ->
            if (!create && previous == null) return@update null
            val candidate = factory()
            try {
                previous?.let { raw ->
                    val old = decode(raw); require(old.invite == invite)
                    candidate.apply(old.state)
                }
                candidate.apply(update)
                val time = now()
                val encoded = encode(RecoveryCheckpoint(invite, candidate.update(), time))
                saved = SavedBoard(id, candidate.metadata().name ?: DEFAULT_BOARD_NAME, time)
                encoded
            } finally { candidate.close() }
        }
        saved?.let { entry -> state = state.copy(entries = (state.entries.filterNot { it.id == id } + entry).sortedByDescending { it.savedAt }) }
        return saved != null
    }
    fun delete(id: String) {
        try {
            require(recoveryId.matches(id))
            storage.update(id) { null }
            if (enabledInvite?.let { parseInvite(it).second } == id) stop()
            refresh()
        } catch (_: Exception) { state = state.copy(error = "Could not delete this saved copy. Your active board is unchanged.") }
    }
    fun failedResume() { state = state.copy(error = "This saved board is damaged or unavailable. Your active board is unchanged.") }
}
