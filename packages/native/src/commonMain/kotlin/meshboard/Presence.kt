package meshboard

import kotlinx.serialization.json.*

data class PeerPresence(val peerId: String, val name: String, val cursor: Point?)

private val PresencePalette = listOf("#007a8a", "#8951c7", "#c35121", "#2c7a37", "#b13e75", "#5864c9", "#8b6500", "#42718b")
internal fun presenceColor(peerId: String): String {
    var hash = 0u
    peerId.forEach { hash = hash * 31u + it.code.toUInt() }
    return PresencePalette[(hash % PresencePalette.size.toUInt()).toInt()]
}
internal fun trimPresenceName(value: String) = value.trim { it in '\u0009'..'\u000d' || it in '\u2000'..'\u200a' || it.code in setOf(0x20, 0xa0, 0x1680, 0x2028, 0x2029, 0x202f, 0x205f, 0x3000, 0xfeff) }
internal fun validPresenceName(value: String): Boolean = try {
    presence(buildJsonObject { put("peerId", "local"); put("name", value) }); true
} catch (_: IllegalArgumentException) { false }

/** Owned by each controller's serialized session executor, never persisted. */
class LocalPresence {
    var name: String = "Guest"
        private set
    var cursor: Point? = null
        private set
    fun rename(value: String): Boolean {
        val next = trimPresenceName(value)
        if (!validPresenceName(next) || next == name) return false
        name = next; return true
    }
    fun move(point: Point?): Boolean {
        val next = point?.takeIf { it.x.isFinite() && it.y.isFinite() && it.x in -1e7..1e7 && it.y in -1e7..1e7 }
        if (next == cursor) return false
        cursor = next; return true
    }
    fun clear() { cursor = null }
    fun reset() { name = "Guest"; cursor = null }
    fun frame(awareness: YAwareness, peer: String, preview: BoardElement?) =
        awareness.local(peer, preview, name, cursor ?: preview?.points?.lastOrNull())
}

/** Session labels only, never authenticated personal identities or CRDT state. */
internal fun presence(value: JsonObject): PeerPresence {
    val peer = value.text("peerId")
    require(peer.length in 1..80 && peer.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' })
    val name = if ("name" in value) value.text("name") else "Guest ${peer.takeLast(4).uppercase()}"
    require(name.length in 1..32 && name == trimPresenceName(name) && name.none { it.code in 0..31 || it.code in 127..159 })
    var i = 0
    while (i < name.length) {
        val c = name[i++]
        if (c.isHighSurrogate()) require(i < name.length && name[i++].isLowSurrogate())
        else require(!c.isLowSurrogate())
    }
    val cursor = value["cursor"]?.takeUnless { it == JsonNull }?.jsonObject?.let {
        it.exact("x", "y")
        val x = it.number("x"); val y = it.number("y")
        require(x in -1e7..1e7 && y in -1e7..1e7)
        Point(x, y)
    }
    return PeerPresence(peer, name, cursor)
}
