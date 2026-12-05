package app.pliko.core.fs

/**
 * Translates the paths apps see for shared storage into the real paths root sees, and back.
 * Root shells often run in a mount namespace without /storage/emulated, while /data/media
 * (internal) and /mnt/media_rw (SD cards, USB) are always there.
 */
object RootPaths {
    private val emulated = Regex("^/storage/emulated/(\\d+)(/.*)?$")
    private val sdcard = Regex("^/sdcard(/.*)?$")
    private val volume = Regex("^/storage/([0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}|[0-9A-Fa-f]{8,16})(/.*)?$")
    private val dataMedia = Regex("^/data/media/(\\d+)(/.*)?$")
    private val mediaRw = Regex("^/mnt/media_rw/([^/]+)(/.*)?$")

    fun toRoot(path: String): String {
        val p = PathUtils.normalize(path)
        emulated.matchEntire(p)?.let { return "/data/media/${it.groupValues[1]}${it.groupValues[2]}" }
        sdcard.matchEntire(p)?.let { return "/data/media/0${it.groupValues[1]}" }
        volume.matchEntire(p)?.let { return "/mnt/media_rw/${it.groupValues[1]}${it.groupValues[2]}" }
        return p
    }

    fun fromRoot(path: String): String {
        val p = PathUtils.normalize(path)
        dataMedia.matchEntire(p)?.let { return "/storage/emulated/${it.groupValues[1]}${it.groupValues[2]}" }
        mediaRw.matchEntire(p)?.let { return "/storage/${it.groupValues[1]}${it.groupValues[2]}" }
        return p
    }
}
