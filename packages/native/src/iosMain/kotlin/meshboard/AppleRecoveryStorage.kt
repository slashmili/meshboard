package meshboard

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.*

/** App-private, excluded from backup. All Apple controller calls use the main thread. */
@OptIn(ExperimentalForeignApi::class)
class AppleRecoveryStorage : RecoveryStorage {
    private val files = NSFileManager.defaultManager
    private val directory get() = (NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String) + "/Meshboard/recovery"
    private fun path(id: String): String { require(SecureWire.validId(id)); return "$directory/$id.json" }
    override fun ids(): List<String> {
        check(NSThread.isMainThread)
        if (!files.fileExistsAtPath(directory)) return emptyList()
        return (files.contentsOfDirectoryAtPath(directory, null) ?: error("Storage unavailable")).filterIsInstance<String>()
            .filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.filter(SecureWire::validId)
    }
    override fun read(id: String): String? {
        check(NSThread.isMainThread)
        val file = path(id)
        if (!files.fileExistsAtPath(file)) return null
        val attributes = files.attributesOfItemAtPath(file, null) ?: error("Storage unavailable")
        require((attributes[NSFileSize] as? NSNumber)?.longLongValue?.let { it <= MAX_RECOVERY_RECORD } == true)
        return NSString.create(contentsOfFile = file, encoding = NSUTF8StringEncoding, error = null)?.toString() ?: error("Storage unavailable")
    }
    override fun update(id: String, change: (String?) -> String?) {
        check(NSThread.isMainThread)
        val file = path(id)
        val updated = change(read(id))
        if (updated == null) {
            if (files.fileExistsAtPath(file)) check(files.removeItemAtPath(file, null))
            return
        }
        require(updated.encodeToByteArray().size <= MAX_RECOVERY_RECORD)
        check(files.createDirectoryAtPath(directory, true, mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication), null))
        check(NSURL.fileURLWithPath(directory).setResourceValue(true, NSURLIsExcludedFromBackupKey, null))
        check(NSString.create(string = updated).writeToFile(file, true, NSUTF8StringEncoding, null))
    }
}
