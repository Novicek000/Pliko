package app.pliko.storage

import app.pliko.AppContainer
import app.pliko.core.storage.FileSystem
import app.pliko.core.storage.PublicVolume
import app.pliko.core.storage.VolumeTools

/** How Pliko can manage a card or USB drive on this phone. */
enum class AdminMode {
    /** Root: any file system whose formatting tool exists on the phone. */
    ROOT,
    /** Shizuku (shell rights): the system's own formatting, FAT32 or exFAT chosen by size. */
    SHIZUKU,
    /** Neither: Android's storage settings do the formatting. */
    NONE,
}

/** Formatting and ejecting removable volumes through root or Shizuku. */
class VolumeAdmin(private val container: AppContainer) {
    fun mode(): AdminMode = when {
        container.settings.current.rootEnabled && app.pliko.root.RootShell.available() -> AdminMode.ROOT
        container.shizuku.ready() && container.shizuku.service() != null -> AdminMode.SHIZUKU
        else -> AdminMode.NONE
    }

    /** Runs [script] with the rights of [mode]; returns (exit code, output). */
    fun exec(mode: AdminMode, script: String, timeoutSec: Long = 600): Pair<Int, String> = when (mode) {
        AdminMode.ROOT -> app.pliko.root.RootShell.run("( $script\n) 2>&1", timeoutSec)
        AdminMode.SHIZUKU -> {
            val raw = container.shizuku.service()?.exec(script) ?: error("Shizuku")
            raw.substringBefore('\n').toIntOrNull()?.let { it to raw.substringAfter('\n') } ?: (-1 to raw)
        }
        AdminMode.NONE -> error("No root or Shizuku")
    }

    fun volumes(mode: AdminMode): List<PublicVolume> =
        VolumeTools.parseVolumes(exec(mode, "sm list-volumes public", 30).second)

    /**
     * The vold volume for a card or drive: matched by its UUID, or the only unreadable one
     * when it has no UUID (unsupported file system).
     */
    fun find(mode: AdminMode, uuid: String?): PublicVolume? {
        val all = volumes(mode)
        return all.firstOrNull { uuid != null && it.uuid.equals(uuid, ignoreCase = true) }
            ?: all.filter { !it.mounted }.singleOrNull()
            ?: all.singleOrNull()
    }

    /** File systems the phone has a formatting tool for (root only), with the tool's path. */
    fun availableFileSystems(): Map<FileSystem, String> = FileSystem.entries.mapNotNull { fs ->
        val path = runCatching { exec(AdminMode.ROOT, VolumeTools.findToolScript(fs), 20).second.lines().firstOrNull { it.startsWith("/") }?.trim() }.getOrNull()
        path?.let { fs to it }
    }.toMap()

    /** Formats [volume]. [fs] null = the system's automatic choice (Shizuku and root). */
    fun format(mode: AdminMode, volume: PublicVolume, fs: FileSystem?, tool: String?, label: String): Result<Unit> = runCatching {
        val script = if (fs == null || tool == null) VolumeTools.systemFormatScript(volume)
        else VolumeTools.formatScript(volume, fs, tool, label)
        val (code, out) = exec(mode, script)
        if (code != 0) error(out.lines().lastOrNull { it.isNotBlank() } ?: "exit $code")
    }

    fun eject(mode: AdminMode, volume: PublicVolume): Result<Unit> = runCatching {
        val (code, out) = exec(mode, VolumeTools.unmountScript(volume), 60)
        if (code != 0) error(out.lines().lastOrNull { it.isNotBlank() } ?: "exit $code")
    }
}
