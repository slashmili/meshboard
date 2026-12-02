package meshboard

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.ConcurrentHashMap

/** Atomic per-board replacements, serialized across windows and processes. */
class FileRecoveryStorage(private val directory: Path) : RecoveryStorage {
    private fun file(id: String): Path {
        require(SecureWire.validId(id))
        return directory.resolve("$id.json")
    }
    override fun ids(): List<String> = if (!Files.isDirectory(directory)) emptyList() else Files.list(directory).use { paths ->
        paths.map { it.fileName.toString() }.filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.filter(SecureWire::validId).collect(java.util.stream.Collectors.toList())
    }
    override fun read(id: String): String? {
        val path = file(id)
        if (!Files.exists(path)) return null
        Files.newInputStream(path).use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= MAX_RECOVERY_RECORD)
                output.write(buffer, 0, count)
            }
            return output.toByteArray().toString(Charsets.UTF_8)
        }
    }
    override fun update(id: String, change: (String?) -> String?) {
        val destination = file(id)
        Files.createDirectories(directory)
        if (directory.fileSystem.supportedFileAttributeViews().contains("posix")) Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"))
        synchronized(locks.computeIfAbsent(directory.toAbsolutePath().normalize().resolve(id).toString()) { Any() }) {
            FileChannel.open(directory.resolve("$id.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { lock ->
                lock.lock().use {
                    val updated = change(read(id))
                    if (updated == null) { Files.deleteIfExists(destination); return }
                    val bytes = updated.toByteArray(Charsets.UTF_8)
                    require(bytes.size <= MAX_RECOVERY_RECORD)
                    val temp = Files.createTempFile(directory, "checkpoint-", ".tmp")
                    try {
                        if (directory.fileSystem.supportedFileAttributeViews().contains("posix")) Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------"))
                        FileChannel.open(temp, StandardOpenOption.WRITE).use { output ->
                            val buffer = ByteBuffer.wrap(bytes)
                            while (buffer.hasRemaining()) output.write(buffer)
                            output.force(true)
                        }
                        // No non-atomic fallback: an unsupported replacement preserves the previous checkpoint.
                        Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } finally { Files.deleteIfExists(temp) }
                }
            }
        }
    }
    private companion object { val locks = ConcurrentHashMap<String, Any>() }
}
