package meshboard

import kotlinx.serialization.json.*

data class BoardSnapshot(val name: String, val elements: List<BoardElement>)

/** Portable visible content only. Never serialize controllers, invitations or cipher state. */
object BoardSnapshots {
    const val MAX_BYTES = 2 * 1024 * 1024
    const val VERSION = 1

    private fun validName(name: String): Boolean {
        if (name.isEmpty() || name.length > 60 || name != name.trim()) return false
        if (name.any { it.code in 0..31 || it.code in 127..159 }) return false
        var i = 0
        while (i < name.length) {
            val c = name[i++]
            if (c.isHighSurrogate()) { if (i >= name.length || !name[i++].isLowSurrogate()) return false }
            else if (c.isLowSurrogate()) return false
        }
        return true
    }

    fun decode(bytes: ByteArray): BoardSnapshot {
        require(bytes.size in 1..MAX_BYTES) { "Snapshot exceeds the 2 MiB file limit." }
        val value = Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
        value.exact("format", "version", "name", "elements")
        require(value.text("format") == "meshboard")
        require(value.number("version") == VERSION.toDouble()) { "Unsupported snapshot version." }
        val name = value.text("name"); require(validName(name)) { "Invalid board name." }
        val raw = value.getValue("elements").jsonArray
        require(raw.size <= Wire.MAX_ELEMENTS)
        val elements = raw.map(Wire::element)
        require(elements.map { it.id }.toSet().size == elements.size) { "Duplicate board element IDs." }
        require(elements.count { it.type == "image" } <= 8)
        return BoardSnapshot(name, elements)
    }

    fun encode(snapshot: BoardSnapshot): ByteArray {
        val bytes = buildJsonObject {
            put("format", "meshboard"); put("version", VERSION); put("name", snapshot.name)
            putJsonArray("elements") { snapshot.elements.forEach { add(Wire.elementJson(it)) } }
        }.toString().encodeToByteArray()
        decode(bytes)
        return bytes
    }

    fun filename(name: String): String {
        val safe = name.replace(Regex("[^a-zA-Z0-9_-]+"), "-").trim('-').take(60)
        val portable = if (Regex("^(con|prn|aux|nul|com[1-9]|lpt[1-9])$", RegexOption.IGNORE_CASE).matches(safe)) "Meshboard-$safe" else safe
        return "${portable.ifEmpty { "Meshboard" }}.meshboard"
    }
}
