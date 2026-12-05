package app.pliko.core.storage

/**
 * Formats a removable volume by running `sm` and mkfs commands through [exec]
 * (root shell, or Shizuku's shell). [exec] returns (exit code, output).
 */
class VolumeFormatter(
    private val exec: (String) -> Pair<Int, String>,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    fun volumes(): List<PublicVolume> = VolumeTools.parseVolumes(exec("sm list-volumes public").second)

    fun disks(): List<String> = exec("sm list-disks").second.lines().map { it.trim() }.filter { it.startsWith("disk:") }

    private fun waitFor(timeoutMs: Long, pick: (List<PublicVolume>) -> PublicVolume?): PublicVolume? {
        var waited = 0L
        while (waited <= timeoutMs) {
            pick(volumes())?.let { return it }
            sleep(1000)
            waited += 1000
        }
        return null
    }

    /**
     * Formats [volume] to [fs] with [tool] (null = the system's own format: FAT32/exFAT by size).
     * A drive without a partition table (file system on the whole disk) first gets one through
     * vold, because a raw file system written over the whole disk may not be recognised again.
     * Returns the volume as it is mounted afterwards.
     */
    fun format(volume: PublicVolume, fs: FileSystem?, tool: String?, label: String): PublicVolume {
        if (fs == null || tool == null) {
            val (code, out) = exec(VolumeTools.systemFormatScript(volume))
            if (code != 0) error(lastLine(out, code))
            return waitMounted(volume.id) ?: error("not mounted after format")
        }
        var target = volume
        val numbers = volume.id.removePrefix("public:")
        val diskId = "disk:$numbers"
        if (diskId in disks()) {
            val (code, out) = exec("sm unmount ${volume.id} >/dev/null 2>&1; sm partition $diskId public")
            if (code != 0) error(lastLine(out, code))
            val major = numbers.substringBefore(',')
            target = waitFor(90_000) { list -> list.firstOrNull { it.id.startsWith("public:$major,") && it.id != volume.id } }
                ?: waitFor(10_000) { list -> list.firstOrNull { it.id.startsWith("public:$major,") } }
                ?: error("no partition after repartitioning")
        }
        val (code, out) = exec(VolumeTools.formatScript(target, fs, tool, label))
        if (code != 0) error(lastLine(out, code))
        return waitMounted(target.id) ?: error("not mounted after format")
    }

    private fun waitMounted(id: String): PublicVolume? {
        waitFor(20_000) { list -> list.firstOrNull { it.id == id && it.mounted } }?.let { return it }
        repeat(5) {
            exec("sm mount $id")
            waitFor(4_000) { list -> list.firstOrNull { it.id == id && it.mounted } }?.let { return it }
        }
        return null
    }

    private fun lastLine(out: String, code: Int) = out.lines().lastOrNull { it.isNotBlank() } ?: "exit $code"
}
