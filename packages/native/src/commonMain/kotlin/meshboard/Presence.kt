package meshboard

import kotlinx.serialization.json.*

data class PeerPresence(val peerId: String, val name: String, val cursor: Point?)

/** Session labels only, never authenticated personal identities or CRDT state. */
internal fun presence(value: JsonObject): PeerPresence {
    val peer = value.text("peerId")
    require(peer.length in 1..80 && peer.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' })
    val name = if ("name" in value) value.text("name") else "Guest ${peer.takeLast(4).uppercase()}"
    require(name.length in 1..32 && name == name.trim { it in '\u0009'..'\u000d' || it in '\u2000'..'\u200a' || it.code in setOf(0x20, 0xa0, 0x1680, 0x2028, 0x2029, 0x202f, 0x205f, 0x3000, 0xfeff) } && name.none { it.code in 0..31 || it.code in 127..159 })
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
