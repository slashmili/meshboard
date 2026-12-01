package meshboard

import kotlinx.serialization.json.*

data class BoardSnapshot(val name: String, val elements: List<BoardElement>)

/** Portable visible content only. Never serialize controllers, invitations or cipher state. */
object BoardSnapshots {
    const val MAX_BYTES = 2 * 1024 * 1024
    const val VERSION = 1
    const val MAX_DEPTH = 16

    /** Bound parser recursion before parsing untrusted JSON, ignoring escaped string content. */
    private fun validateDepth(json: String) {
        var depth = 0
        var inString = false
        var escaped = false
        for (character in json) {
            if (inString) {
                if (escaped) escaped = false
                else if (character == '\\') escaped = true
                else if (character == '"') inString = false
            } else if (character == '"') inString = true
            else if (character == '{' || character == '[') {
                depth++
                require(depth <= MAX_DEPTH) { "Snapshot nesting exceeds 16 containers." }
            } else if (character == '}' || character == ']') depth--
        }
    }

    fun decode(bytes: ByteArray): BoardSnapshot {
        require(bytes.size in 1..MAX_BYTES) { "Snapshot exceeds the 2 MiB file limit." }
        val json = bytes.decodeToString(throwOnInvalidSequence = true)
        validateDepth(json)
        val value = Json.parseToJsonElement(json).jsonObject
        value.exact("format", "version", "name", "elements")
        require(value.text("format") == "meshboard")
        require(value.number("version") == VERSION.toDouble()) { "Unsupported snapshot version." }
        val name = value.text("name"); require(validBoardName(name)) { "Invalid board name." }
        val raw = value.getValue("elements").jsonArray
        require(raw.size <= Wire.MAX_ELEMENTS)
        val elements = raw.map(Wire::element)
        require(elements.map { it.id }.toSet().size == elements.size) { "Duplicate board element IDs." }
        require(elements.count { it.type == "image" } <= 8)
        return BoardSnapshot(name, elements)
    }

    fun encode(snapshot: BoardSnapshot): ByteArray {
        // Validate UTF-16 before UTF-8 encoding can replace an unmatched surrogate.
        require(validBoardName(snapshot.name)) { "Invalid board name." }
        snapshot.elements.forEach { Wire.element(Wire.elementJson(it)) }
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
