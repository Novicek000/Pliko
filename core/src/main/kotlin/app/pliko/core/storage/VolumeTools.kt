package app.pliko.core.storage

/** File systems Pliko can format a USB drive or memory card to. */
enum class FileSystem(val label: String, val tool: List<String>) {
    FAT32("FAT32", listOf("newfs_msdos", "mkfs.vfat", "mkfs.fat", "mkdosfs")),
    EXFAT("exFAT", listOf("mkfs.exfat", "mkexfatfs")),
    NTFS("NTFS", listOf("mkntfs", "mkfs.ntfs")),
    EXT4("ext4", listOf("mke2fs", "mkfs.ext4")),
}

/** A removable volume as `sm list-volumes public` reports it. */
data class PublicVolume(val id: String, val state: String, val uuid: String?) {
    /** vold's block device for the volume, e.g. /dev/block/vold/public:8,1. */
    val device: String get() = "/dev/block/vold/$id"
    val mounted: Boolean get() = state == "mounted" || state == "mounted_read_only"
}

object VolumeTools {
    fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** Parses `sm list-volumes public` ("public:8,1 mounted 1234-ABCD", "public:179,65 unmountable null"). */
    fun parseVolumes(output: String): List<PublicVolume> = output.lines().mapNotNull { line ->
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size < 2 || !parts[0].startsWith("public:")) return@mapNotNull null
        PublicVolume(parts[0], parts[1], parts.getOrNull(2)?.takeIf { it != "null" && it.isNotBlank() })
    }

    /** Volume label rules: FAT32 11 chars upper-case, others up to 15-32; only safe characters. */
    fun cleanLabel(label: String, fs: FileSystem): String {
        val safe = label.filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == ' ' }.trim()
        return when (fs) {
            FileSystem.FAT32 -> java.text.Normalizer.normalize(safe, java.text.Normalizer.Form.NFD)
                .replace("ł", "l").replace("Ł", "L")
                .filter { it.code < 128 }.uppercase().take(11)
            FileSystem.EXFAT -> safe.take(15)
            FileSystem.NTFS -> safe.take(32)
            FileSystem.EXT4 -> safe.take(16)
        }
    }

    /** Shell snippet that prints the first available tool for [fs], or nothing. */
    fun findToolScript(fs: FileSystem): String =
        fs.tool.joinToString(" || ") { "command -v $it" } + " || true"

    /**
     * Root script: unmount, make the file system with [tool] (path from [findToolScript]), mount again.
     * Exit code 0 on success.
     */
    fun formatScript(volume: PublicVolume, fs: FileSystem, tool: String, label: String): String {
        val dev = quote(volume.device)
        val name = cleanLabel(label, fs)
        val toolName = tool.substringAfterLast('/')
        val mkfs = when (fs) {
            FileSystem.FAT32 -> when (toolName) {
                "newfs_msdos" -> "$tool -F 32 -O android -c \$spc" + (if (name.isEmpty()) "" else " -L ${quote(name)}") + " $dev"
                else -> "$tool -F 32 -s \$spc" + (if (name.isEmpty()) "" else " -n ${quote(name)}") + " $dev"
            }
            FileSystem.EXFAT -> "$tool" + (if (name.isEmpty()) "" else " -n ${quote(name)}") + " $dev"
            FileSystem.NTFS -> "$tool -f -F" + (if (name.isEmpty()) "" else " -L ${quote(name)}") + " $dev"
            FileSystem.EXT4 -> (if (toolName == "mke2fs") "$tool -F -t ext4" else "$tool -F") + (if (name.isEmpty()) "" else " -L ${quote(name)}") + " $dev"
        }
        // FAT32 needs at least 65525 clusters: pick the cluster size (sectors per cluster) from the device size
        // like Windows does (4 KB up to 8 GB ... 32 KB above 32 GB), smaller for tiny cards.
        val clusterSize = if (fs != FileSystem.FAT32) emptyList() else listOf(
            "sz=\$(blockdev --getsize64 $dev 2>/dev/null || echo 0)",
            "spc=64",
            "if [ \"\$sz\" -lt 34359738368 ]; then spc=32; fi",
            "if [ \"\$sz\" -lt 17179869184 ]; then spc=16; fi",
            "if [ \"\$sz\" -lt 8589934592 ]; then spc=8; fi",
            "if [ \"\$sz\" -lt 536870912 ]; then spc=1; fi",
            "if [ \"\$sz\" -eq 0 ]; then spc=8; fi",
        )
        return (listOf(
            "sm unmount ${volume.id} >/dev/null 2>&1",
            "sleep 1",
        ) + clusterSize + listOf(
            "$mkfs || exit 1",
            "sync",
            "sleep 1",
            // vold may need a moment before it accepts the freshly formatted volume.
            "for i in 1 2 3 4 5 6; do sm mount ${volume.id} >/dev/null 2>&1 && break; sleep 2; done",
        )).joinToString("\n")
    }

    /** Shizuku (shell) can only ask vold to format: FAT32 up to ~32 GB, exFAT above, chosen by vold. */
    fun systemFormatScript(volume: PublicVolume): String =
        "sm unmount ${volume.id} >/dev/null 2>&1; sm format ${volume.id} || exit 1; " +
            "for i in 1 2 3 4 5 6; do sm mount ${volume.id} >/dev/null 2>&1 && break; sleep 2; done"

    /**
     * Runs [script] and, should Android end the app (process [pid]) meanwhile or up to 3 s later, starts
     * [component] again. The watcher runs apart from the shell, so it outlives both the app and the script.
     */
    fun keepAppOpen(script: String, pid: Int, component: String): String = listOf(
        "(",
        "trap '' HUP INT TERM",
        "after=6; all=240",
        "while [ \$after -gt 0 ] && [ \$all -gt 0 ]; do",
        "  sleep 0.5; all=\$((all-1))",
        "  [ -d /proc/\$\$ ] || after=\$((after-1))",
        "  if [ ! -d /proc/$pid ]; then sleep 1; am start -n $component; break; fi",
        "done",
        ") </dev/null >/dev/null 2>&1 &",
        script,
    ).joinToString("\n")

    fun unmountScript(volume: PublicVolume): String = "sm unmount ${volume.id}"
}
