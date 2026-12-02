package meshboard

import java.nio.file.Path

fun desktopRecoveryStorage(): RecoveryStorage {
    val home = System.getProperty("user.home")
    val base = when {
        System.getProperty("os.name").startsWith("Mac") -> Path.of(home, "Library", "Application Support")
        System.getProperty("os.name").startsWith("Windows") -> System.getenv("LOCALAPPDATA")?.let(Path::of) ?: Path.of(home, "AppData", "Local")
        else -> System.getenv("XDG_DATA_HOME")?.takeIf { Path.of(it).isAbsolute }?.let(Path::of) ?: Path.of(home, ".local", "share")
    }
    return FileRecoveryStorage(base.resolve("Meshboard").resolve("recovery"))
}
